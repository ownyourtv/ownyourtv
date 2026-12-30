"""The rule by which a rebuilt APK is compared with a signed one (tools/release/apkbytes.py).

A signed APK is the unsigned one with a signing block put in before the zip's directory, and the directory's place
in the end record moved by the block's length. The tests make small zip files, put a made-up block into them as
Android's signer does, and hold the rule to that: it fits exactly then, the block can be taken out and put back, and
any other difference is not a fit.
"""
import importlib.util
import io
import struct
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = importlib.util.spec_from_file_location("oytv_apkbytes", ROOT / "tools" / "release" / "apkbytes.py")
apkbytes = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(apkbytes)

MAGIC = b"APK Sig Block 42"


def unsigned_apk(files=None, comment=b""):
    """A small zip, as an unsigned APK is one: the files in the order given, at a fixed date."""
    files = files or [("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", bytes(range(256)) * 40),
                      ("res/raw/note.txt", b"stored as it is")]
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        for name, data in files:
            info = zipfile.ZipInfo(name, date_time=(1981, 1, 1, 1, 1, 2))
            info.compress_type = zipfile.ZIP_STORED if name.endswith(".txt") else zipfile.ZIP_DEFLATED
            z.writestr(info, data)
        z.comment = comment
    return out.getvalue()


def block_of(payload=b"\x07" * 4072):
    """A signing block as the format has it: its size, the content, the size again, the magic."""
    size = len(payload) + 8 + len(MAGIC)
    return struct.pack("<Q", size) + payload + struct.pack("<Q", size) + MAGIC


def signed_as_android_does(unsigned, block):
    """The unsigned zip with the block put in before the directory, and the end record's directory offset moved."""
    end, directory, _ = apkbytes.end_record(unsigned)
    out = bytearray(unsigned[:directory] + block + unsigned[directory:])
    struct.pack_into("<I", out, end + len(block) + 16, directory + len(block))
    return bytes(out)


class EndRecordTest(unittest.TestCase):
    def test_the_end_record_names_where_the_directory_is(self):
        data = unsigned_apk()
        end, directory, size = apkbytes.end_record(data)
        self.assertEqual(data[end:end + 4], b"PK\x05\x06")
        self.assertEqual(data[directory:directory + 4], b"PK\x01\x02")
        self.assertEqual(directory + size, end)

    def test_a_comment_that_holds_the_end_record_s_mark_does_not_mislead(self):
        data = unsigned_apk(comment=b"x" * 10 + b"PK\x05\x06" + b"y" * 30)
        end, directory, size = apkbytes.end_record(data)
        self.assertEqual(directory + size, end)

    def test_bytes_that_are_no_zip_are_not_an_apk(self):
        for data in (b"", b"not a zip at all", unsigned_apk()[:-5]):
            with self.assertRaises(apkbytes.NotAnApk):
                apkbytes.end_record(data)


class SigningBlockTest(unittest.TestCase):
    def test_an_unsigned_apk_has_no_block(self):
        self.assertIsNone(apkbytes.signing_block(unsigned_apk()))

    def test_the_block_is_found_where_the_signer_put_it(self):
        unsigned, block = unsigned_apk(), block_of()
        _, directory, _ = apkbytes.end_record(unsigned)
        self.assertEqual(apkbytes.signing_block(signed_as_android_does(unsigned, block)), (directory, block))

    def test_a_block_whose_two_sizes_differ_is_not_read(self):
        unsigned, block = unsigned_apk(), bytearray(block_of())
        struct.pack_into("<Q", block, 0, 99)
        with self.assertRaises(apkbytes.NotAnApk):
            apkbytes.signing_block(signed_as_android_does(unsigned, bytes(block)))

    def test_a_block_larger_than_the_file_is_not_read(self):
        unsigned = unsigned_apk()
        block = struct.pack("<Q", 10 ** 9) + b"\x00" * 8 + struct.pack("<Q", 10 ** 9) + MAGIC
        with self.assertRaises(apkbytes.NotAnApk):
            apkbytes.signing_block(signed_as_android_does(unsigned, block))


class FitsTest(unittest.TestCase):
    def setUp(self):
        self.unsigned = unsigned_apk()
        self.signed = signed_as_android_does(self.unsigned, block_of())

    def test_a_signed_apk_fits_the_unsigned_one_it_was_made_from(self):
        self.assertTrue(apkbytes.fits(self.signed, self.unsigned))

    def test_the_block_taken_out_gives_the_unsigned_bytes_back(self):
        self.assertEqual(apkbytes.without_signature(self.signed), self.unsigned)
        self.assertEqual(apkbytes.without_signature(self.unsigned), self.unsigned)

    def test_the_block_put_in_gives_the_signed_bytes_back(self):
        self.assertEqual(apkbytes.with_signature_of(self.unsigned, self.signed), self.signed)

    def test_the_put_together_file_is_still_a_zip_with_the_same_files(self):
        rebuilt = apkbytes.with_signature_of(self.unsigned, self.signed)
        with zipfile.ZipFile(io.BytesIO(rebuilt)) as z:
            self.assertIsNone(z.testzip())
            self.assertEqual(z.namelist(), ["AndroidManifest.xml", "classes.dex", "res/raw/note.txt"])

    def test_one_byte_changed_in_a_file_is_not_a_fit(self):
        changed = bytearray(self.unsigned)
        changed[40] ^= 1
        self.assertFalse(apkbytes.fits(self.signed, bytes(changed)))

    def test_another_build_s_files_are_not_a_fit(self):
        other = unsigned_apk([("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", b"other code" * 900),
                              ("res/raw/note.txt", b"stored as it is")])
        self.assertFalse(apkbytes.fits(self.signed, other))

    def test_zero_bytes_before_the_block_are_not_a_fit(self):
        _, directory, _ = apkbytes.end_record(self.unsigned)
        padded = signed_as_android_does(self.unsigned[:directory] + b"\x00" * 8 + self.unsigned[directory:], block_of())
        self.assertFalse(apkbytes.fits(padded, self.unsigned))

    def test_two_unsigned_files_do_not_fit_even_when_equal(self):
        self.assertFalse(apkbytes.fits(self.unsigned, self.unsigned))

    def test_a_block_in_the_file_given_as_unsigned_is_not_a_fit(self):
        self.assertFalse(apkbytes.fits(self.signed, self.signed))

    def test_another_signature_on_the_same_files_fits_too(self):
        other_key = signed_as_android_does(self.unsigned, block_of(b"\x09" * 8168))
        self.assertTrue(apkbytes.fits(other_key, self.unsigned))
        self.assertNotEqual(other_key, self.signed)

    def test_a_signature_is_not_put_on_a_signed_file_or_taken_from_an_unsigned_one(self):
        with self.assertRaises(apkbytes.NotAnApk):
            apkbytes.with_signature_of(self.signed, self.signed)
        with self.assertRaises(apkbytes.NotAnApk):
            apkbytes.with_signature_of(self.unsigned, self.unsigned)


class DifferingEntriesTest(unittest.TestCase):
    def test_equal_files_have_no_differing_entry(self):
        self.assertEqual(apkbytes.differing_entries(unsigned_apk(), unsigned_apk()), [])

    def test_a_changed_file_is_named_with_both_sizes(self):
        other = unsigned_apk([("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", b"other code" * 900),
                              ("res/raw/note.txt", b"stored as it is")])
        self.assertEqual(apkbytes.differing_entries(unsigned_apk(), other),
                         ["classes.dex: differs (10240 and 9000 bytes)"])

    def test_a_file_only_one_has_is_named(self):
        more = unsigned_apk([("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", bytes(range(256)) * 40),
                             ("res/raw/note.txt", b"stored as it is"), ("assets/extra.bin", b"more")])
        self.assertEqual(apkbytes.differing_entries(unsigned_apk(), more), ["assets/extra.bin: only in the second"])
        self.assertEqual(apkbytes.differing_entries(more, unsigned_apk()), ["assets/extra.bin: only in the first"])

    def test_the_same_files_in_another_order_are_said_so(self):
        files = [("AndroidManifest.xml", b"<manifest/>" * 30), ("classes.dex", bytes(range(256)) * 40)]
        self.assertEqual(apkbytes.differing_entries(unsigned_apk(files), unsigned_apk(files[::-1])),
                         ["the same files, in another order"])

    def test_bytes_that_are_no_zip_are_said_so(self):
        lines = apkbytes.differing_entries(b"no zip", unsigned_apk())
        self.assertEqual(len(lines), 1)
        self.assertIn("could not be read", lines[0])

    def test_a_damaged_file_never_gets_past_as_an_error_of_another_kind(self):
        # One byte changed anywhere in the zip: the answer is always lines for a person, whatever the damage hit
        # (compressed data, a length, a flag).
        good = unsigned_apk()
        signed = signed_as_android_does(good, block_of())
        for at in range(len(good)):
            damaged = bytearray(good)
            damaged[at] ^= 0xFF
            damaged = bytes(damaged)
            self.assertIsInstance(apkbytes.differing_entries(good, damaged), list, at)
            try:
                self.assertFalse(apkbytes.fits(signed, damaged), at)
            except apkbytes.NotAnApk:
                pass    # the damage hit the zip's end record: not an APK at all, which is said as such


if __name__ == "__main__":
    unittest.main()

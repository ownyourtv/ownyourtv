"""tools/apk_package.py reads the application ID out of an APK's own binary AndroidManifest.xml.

OwnYourTV: the install scripts take the id of the APK they install from the APK itself (not from the build's
output-metadata.json, which can be left over from another build), so this reader decides which app is
granted, started and made Home. The repo holds no prebuilt binaries, so the manifests here are written by
binary_manifest() below, in Android's binary XML as aapt2 lays it out (a string pool, the resource map, the
namespace, then <manifest>), in both of the pool's encodings: aapt2 writes UTF-16, older tools UTF-8.
write_apk() is also what the install scripts' tests build their stand-in APK with.

Checked by hand once against aapt2 (`aapt2 dump badging`) on every release APK on the build PC.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools" / "apk_package.py"
sys.path.insert(0, str(ROOT / "tools"))
import apk_package  # noqa: E402

NO_ENTRY = 0xFFFFFFFF
ANDROID_NS = "http://schemas.android.com/apk/res/android"


def _length8(n):
    return bytes([n]) if n < 0x80 else bytes([0x80 | (n >> 8), n & 0xFF])


def _length16(n):
    return struct.pack("<H", n) if n < 0x8000 else struct.pack("<HH", 0x8000 | (n >> 16), n & 0xFFFF)


def string_pool(strings, utf8):
    body, offsets = b"", []
    for text in strings:
        offsets.append(len(body))
        if utf8:
            raw = text.encode("utf-8")
            body += _length8(len(text)) + _length8(len(raw)) + raw + b"\x00"
        else:
            raw = text.encode("utf-16-le")
            body += _length16(len(text)) + raw + b"\x00\x00"
    body += b"\x00" * (-len(body) % 4)
    start = 28 + 4 * len(strings)
    header = struct.pack("<HHIIIIII", 0x0001, 28, start + len(body), len(strings), 0,
                         0x100 if utf8 else 0, start, 0)
    return header + b"".join(struct.pack("<I", o) for o in offsets) + body


def attribute(ns, name, raw, data_type, data):
    return struct.pack("<IIIHBBI", ns, name, raw, 8, 0, data_type, data)


def binary_manifest(package="com.ownyourtv.launcher", utf8=False, element="manifest", with_package=True,
                    typed_only=False):
    """A binary AndroidManifest.xml whose first element is `element`, with `package` as aapt2 writes it."""
    strings = ["versionCode", "package", element, "android", ANDROID_NS, package]
    VERSION, PACKAGE, ELEMENT, PREFIX, URI, VALUE = range(6)
    pool = string_pool(strings, utf8)
    resource_map = struct.pack("<HHII", 0x0180, 8, 12, 0x0101021B)
    namespace = struct.pack("<HHIIIII", 0x0100, 16, 24, 1, NO_ENTRY, PREFIX, URI)
    attrs = [attribute(URI, VERSION, NO_ENTRY, 0x10, 133)]   # android:versionCode, an int
    if with_package:
        attrs.append(attribute(NO_ENTRY, PACKAGE, NO_ENTRY if typed_only else VALUE, 0x03, VALUE))
    ext = struct.pack("<IIHHHHHH", NO_ENTRY, ELEMENT, 20, 20, len(attrs), 0, 0, 0)
    body = ext + b"".join(attrs)
    element_chunk = struct.pack("<HHIII", 0x0102, 16, 16 + len(body), 2, NO_ENTRY) + body
    inner = pool + resource_map + namespace + element_chunk
    return struct.pack("<HHI", 0x0003, 8, 8 + len(inner)) + inner


def write_apk(path, package="com.ownyourtv.launcher", utf8=False, manifest=None):
    """An APK as far as the install scripts look into one: a zip holding a binary manifest naming `package`."""
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as apk:
        apk.writestr("AndroidManifest.xml", binary_manifest(package, utf8) if manifest is None else manifest)
        apk.writestr("classes.dex", b"dex\n035\x00")
    return path


class ReaderTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def apk(self, name="app.apk", **kwargs):
        return write_apk(self.dir / name, **kwargs)

    def test_both_string_encodings(self):
        for utf8 in (False, True):
            for package in ("com.ownyourtv.launcher", "com.ownyourtv.launcher.community", "com.gathin.tvhome"):
                with self.subTest(utf8=utf8, package=package):
                    self.assertEqual(apk_package.apk_package(self.apk(package=package, utf8=utf8)), package)

    def test_a_long_name_takes_the_two_byte_lengths(self):
        package = "com.example." + "a" * 150
        for utf8 in (False, True):
            with self.subTest(utf8=utf8):
                self.assertEqual(apk_package.apk_package(self.apk(package=package, utf8=utf8)), package)

    def test_a_package_given_only_as_a_typed_value(self):
        apk = self.apk(manifest=binary_manifest("com.ownyourtv.launcher.community", typed_only=True))
        self.assertEqual(apk_package.apk_package(apk), "com.ownyourtv.launcher.community")

    def test_what_is_not_an_apk_it_can_read(self):
        stand_in = self.dir / "printf.apk"
        stand_in.write_bytes(b"apk")
        no_manifest = self.dir / "empty.apk"
        with zipfile.ZipFile(no_manifest, "w") as apk:
            apk.writestr("classes.dex", b"dex")
        whole = binary_manifest("com.ownyourtv.launcher")
        cases = {
            "a file that is not a zip": (stand_in, "not a zip"),
            "a zip with no manifest": (no_manifest, "no AndroidManifest.xml"),
            "a text manifest": (self.apk("text.apk", manifest=b'<manifest package="com.ownyourtv.launcher"/>'),
                                "not Android's binary XML"),
            "a cut manifest": (self.apk("cut.apk", manifest=whole[:len(whole) - 30]), "shorter than its header says"),
            "another first element": (self.apk("other.apk", manifest=binary_manifest(element="application")),
                                      "not <manifest>"),
            "no package attribute": (self.apk("none.apk", manifest=binary_manifest(with_package=False)),
                                     "no package attribute"),
            "a package that is no package name": (self.apk("shell.apk", package="x; reboot"),
                                                  "not a package name"),
            "a file that is not there": (self.dir / "missing.apk", ""),
        }
        for what, (path, words) in cases.items():
            with self.subTest(what):
                with self.assertRaises(apk_package.NotReadable) as caught:
                    apk_package.apk_package(path)
                self.assertIn(words, str(caught.exception))

    def test_a_damaged_manifest_is_refused_not_misread(self):
        """Each manifest below holds a well-formed name where a damaged offset points: an outside read would print it."""
        whole = binary_manifest("com.ownyourtv.launcher")
        u32 = lambda data, at: struct.unpack_from("<I", data, at)[0]
        pool_end = 8 + u32(whole, 12)
        strings = 8 + u32(whole, 8 + 20)
        # A string offset that points past its pool, at a name in the chunk after it.
        name = "com.evil.app"
        body = struct.pack("<H", len(name)) + name.encode("utf-16-le") + b"\x00\x00"
        body += b"\x00" * (-len(body) % 4)
        chunk = struct.pack("<HHI", 0x0180, 8, 8 + len(body)) + body
        outside = bytearray(whole[:pool_end] + chunk + whole[pool_end:])
        struct.pack_into("<I", outside, 4, len(outside))
        struct.pack_into("<I", outside, 8 + 28 + 4 * 5, pool_end + 8 - strings)
        # An element chunk that ends after its first attribute, with the package attribute lying past its end.
        element = whole.index(struct.pack("<HH", 0x0102, 16))
        short = bytearray(whole)
        struct.pack_into("<I", short, element + 4, 16 + 20 + 20)
        # A chunk whose header is longer than the chunk.
        long_header = bytearray(whole)
        struct.pack_into("<H", long_header, element + 2, 4000)
        for what, manifest, words in (("string outside its pool", outside, "outside its string pool"),
                                      ("attribute outside its element", short, "do not fit in its chunk"),
                                      ("header longer than its chunk", long_header, "does not fit in the file")):
            with self.subTest(what), self.assertRaises(apk_package.NotReadable) as caught:
                apk_package.apk_package(self.apk(f"{what}.apk", manifest=bytes(manifest)))
            self.assertIn(words, str(caught.exception))
        self.assertEqual(apk_package.apk_package(self.apk(manifest=whole)), "com.ownyourtv.launcher")

    def test_a_manifest_the_zip_cannot_hand_over(self):
        """A bad checksum, a damaged deflate stream, an unknown method, an encrypted entry: exit 1 and a reason."""
        def stored(path, manifest=binary_manifest()):
            with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as apk:
                apk.writestr("AndroidManifest.xml", manifest)
            return bytearray(Path(path).read_bytes())

        def both_headers(data, offset, value):
            struct.pack_into("<H", data, offset, value)                       # local header
            struct.pack_into("<H", data, data.index(b"PK\x01\x02") + offset + 2, value)   # central directory

        cases = {}
        bad_crc = stored(self.dir / "crc.apk")
        bad_crc[60] ^= 0xFF
        cases["bad checksum"] = (bad_crc, "CRC")
        method = stored(self.dir / "method.apk")
        both_headers(method, 8, 99)
        cases["unknown compression method"] = (method, "compression method")
        encrypted = stored(self.dir / "encrypted.apk")
        both_headers(encrypted, 6, 1)
        cases["encrypted entry"] = (encrypted, "encrypted")
        with zipfile.ZipFile(self.dir / "deflate.apk", "w", zipfile.ZIP_DEFLATED) as apk:
            apk.writestr("AndroidManifest.xml", binary_manifest())
        deflate = bytearray((self.dir / "deflate.apk").read_bytes())
        start = 30 + len("AndroidManifest.xml")
        deflate[start:start + 4] = b"\xff\xff\xff\xff"   # an invalid block type
        cases["damaged deflate stream"] = (deflate, "")
        for what, (data, words) in cases.items():
            with self.subTest(what):
                path = self.dir / f"case-{len(words)}-{what.split()[0]}.apk"
                path.write_bytes(bytes(data))
                result = subprocess.run([sys.executable, "-I", str(TOOL), str(path)], capture_output=True,
                                        text=True, timeout=60)
                self.assertEqual((result.returncode, result.stdout), (1, ""), result.stderr)
                self.assertNotIn("Traceback", result.stderr)
                self.assertIn("its AndroidManifest.xml cannot be read", result.stderr)
                self.assertIn(words, result.stderr)

    def test_the_command(self):
        apk = self.apk(package="com.ownyourtv.launcher.community")
        run = lambda *words: subprocess.run([sys.executable, "-I", str(TOOL), *words], capture_output=True,
                                            text=True, timeout=60)
        result = run(str(apk))
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (0, "com.ownyourtv.launcher.community\n", ""))
        stand_in = self.dir / "printf.apk"
        stand_in.write_bytes(b"apk")
        result = run(str(stand_in))
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stdout, "", "nothing on stdout, so a script's $(...) cannot take it for an id")
        self.assertIn(f"cannot read the application ID out of {stand_in}", result.stderr)
        for words in ((), (str(apk), str(apk)), ("--package",)):
            with self.subTest(words=words):
                result = run(*words)
                self.assertEqual(result.returncode, 2, result.stderr)
                self.assertEqual(result.stdout, "")


class InstallScriptsTest(unittest.TestCase):
    """build-and-install.sh and .ps1 take the ID from the APK they install, after the build and before the TV.

    Read as text, so that it holds on Windows too, where the suites that run the .sh against a fake TV
    (tests/test_launcher_min_sdk.py, test_launcher_handover.py) are skipped."""

    def lines(self, name):
        return (ROOT / "launcher" / name).read_text(encoding="utf-8").splitlines()

    def index(self, lines, start):
        found = [i for i, line in enumerate(lines) if line.lstrip().startswith(start)]
        self.assertEqual(len(found), 1, f"one line starting {start!r}: {found}")
        return found[0]

    def test_the_bash_script_reads_the_apk_it_installs(self):
        lines = self.lines("build-and-install.sh")
        read = self.index(lines, 'LAUNCHER_PKG=$("$PY" -I ../tools/apk_package.py "$APK") || {')
        self.assertEqual(lines[self.index(lines, "APK=")], "APK=app/build/outputs/apk/release/app-release.apk")
        self.assertLess(self.index(lines, "APK="), read)
        self.assertLess(self.index(lines, "./gradlew assembleRelease"), read, "the APK is read after the build")
        self.assertEqual(lines[read + 3], "LAUNCHER_HOME=$LAUNCHER_PKG/com.gathin.tvhome.MainActivity")
        for later in ("HOME_PKG=$(", '"$PY" -I ../tools/b64push.py "$APK"'):
            self.assertLess(read, self.index(lines, later), f"read before {later}")
        stop = " ".join(lines[read:read + 3])
        self.assertIn("exit 1", stop)
        self.assertIn("Nothing was installed or changed on the TV", stop)
        self.assertFalse([line for line in lines if re.match(r"\s*LAUNCHER_PKG=[a-z]", line)],
                         "no ID is assumed any more")

    def test_the_powershell_script_reads_the_apk_it_installs(self):
        lines = self.lines("build-and-install.ps1")
        read = self.index(lines, "$launcherPkg = & $py -I ..\\tools\\apk_package.py $apk")
        self.assertLess(self.index(lines, "$apk = "), read)
        self.assertLess(self.index(lines, ".\\gradlew.bat assembleRelease"), read)
        self.assertIn("throw", lines[read + 1])
        self.assertIn("Nothing was installed or changed on the TV", lines[read + 1])
        for later in ("$homePkg = & $py", "& $py -I ..\\tools\\b64push.py $apk"):
            self.assertLess(read, self.index(lines, later), f"read before {later}")
        self.assertFalse([line for line in lines if re.match(r"\s*\$launcherPkg = '", line)])

    def test_the_key_helper_warning_is_the_same_in_both_and_names_no_app(self):
        # A same-named helper of any other package stops the step; the scripts no longer know any ID of their own.
        said = []
        for name, variables in (("build-and-install.sh", (("$1", "NAME"), ("$mark", "MARK"))),
                                ("build-and-install.ps1", (("$Name", "NAME"), ("$helperMark", "MARK")))):
            text = (ROOT / "launcher" / name).read_text(encoding="utf-8")
            found = re.findall(r"WARNING: (\$\w+ was not switched on \(\$\w+ missing\)\. [^\"]*)\"", text)
            if name.endswith(".ps1"):
                found = re.findall(r'Write-Warning "(\$\w+ was not switched on \(\$\w+ missing\)\. [^"]*)"', text)
            self.assertEqual(len(found), 1, name)
            sentence = found[0]
            for variable, word in variables:
                sentence = sentence.replace(variable, word)
            said.append(sentence)
            # The word the start check says to the launcher holds our name whatever the app's ID is.
            self.assertEqual(text.count("com.ownyourtv.launcher.COMPUTER_INSTALL"), 1, name)
            self.assertNotIn("com.ownyourtv.launcher", text.replace("com.ownyourtv.launcher.COMPUTER_INSTALL", ""),
                             f"{name} assumes no ID")
        self.assertEqual(said[0], said[1])
        self.assertIn("Another app's NAME", said[0])
        self.assertIn("has to be switched off first", said[0])

if __name__ == "__main__":
    unittest.main()

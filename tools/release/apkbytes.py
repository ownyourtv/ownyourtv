#!/usr/bin/env python3
"""An APK's bytes with and without its signature: the rule by which a rebuilt APK is compared with a signed one.

An APK is a zip file. Android's signature (APK Signature Scheme v2 and later) is one block of bytes that sits
between the last file's data and the zip's directory, and the zip's end record says where the directory starts:

    [the files' data] [the signing block] [the directory] [the end record]

Signing a file therefore changes two things and nothing else: the block is put in, and the one number in the end
record that says where the directory starts grows by the block's length. So

    a signed APK fits an unsigned one   when the signed one, with its block taken out and that number put back,
                                        is the unsigned one byte for byte;
    the unsigned one, given the block,  is the signed one byte for byte.

That is all this file knows. It reads no certificate and judges no signature: Android does that when the file is
installed, and tools/release/release.py with apksigner. An APK signed with the old scheme (v1, files under
META-INF/ inside the zip) does not fit an unsigned build by this rule and is reported as not fitting; the launcher's
releases carry none (minSdk 26).

Used by tools/release/rebuild.py and tools/release/release.py. Standard library only.
"""
import hashlib
import io
import struct
import zipfile
import zlib

END_RECORD = b"PK\x05\x06"
END_RECORD_FIXED = 22            # the end record without its comment
BLOCK_MAGIC = b"APK Sig Block 42"
BLOCK_FOOTER = 8 + len(BLOCK_MAGIC)   # the block's last 24 bytes: its size again, then the magic
BLOCK_SMALLEST = 8 + BLOCK_FOOTER     # a block with nothing in it


class NotAnApk(Exception):
    """The bytes are not a zip file this rule can read. The message says what is wrong."""


def end_record(data):
    """(where the end record starts, where the directory starts, the directory's length) of the zip `data`.

    The end record is the last thing in the file: the one whose comment ends exactly at the file's end."""
    lowest = max(0, len(data) - END_RECORD_FIXED - 0xFFFF)
    at = len(data) - END_RECORD_FIXED
    while at >= lowest:
        at = data.rfind(END_RECORD, lowest, at + len(END_RECORD))
        if at < 0:
            break
        (comment,) = struct.unpack_from("<H", data, at + 20)
        if at + END_RECORD_FIXED + comment == len(data):
            size, offset = struct.unpack_from("<II", data, at + 12)
            if offset == 0xFFFFFFFF or size == 0xFFFFFFFF:
                raise NotAnApk("the zip is in the 64-bit form, which an APK never is")
            if offset + size > at:
                raise NotAnApk("the zip's directory does not end before its end record")
            return at, offset, size
        at -= 1
    raise NotAnApk("no zip end record: the file is not an APK, or it is cut off")


def signing_block(data):
    """(where the signing block starts, the block's bytes), or None when the APK has none."""
    _, directory, _ = end_record(data)
    if directory < BLOCK_SMALLEST or data[directory - len(BLOCK_MAGIC):directory] != BLOCK_MAGIC:
        return None
    (size,) = struct.unpack_from("<Q", data, directory - BLOCK_FOOTER)
    start = directory - size - 8
    if size < BLOCK_FOOTER or start < 0:
        raise NotAnApk("the APK's signing block names a size that does not fit the file")
    (size_again,) = struct.unpack_from("<Q", data, start)
    if size_again != size:
        raise NotAnApk("the APK's signing block names two different sizes")
    return start, bytes(data[start:directory])


def without_signature(data):
    """The APK's bytes with its signing block taken out and the directory's place put back; `data` itself, as
    bytes, when it has no block."""
    found = signing_block(data)
    if found is None:
        return bytes(data)
    start, block = found
    end, directory, _ = end_record(data)
    out = bytearray(data[:start] + data[directory:])
    struct.pack_into("<I", out, end - len(block) + 16, start)
    return bytes(out)


def fits(signed, unsigned):
    """True when `signed` is `unsigned` with a signing block put in and nothing else changed."""
    return signing_block(signed) is not None and signing_block(unsigned) is None \
        and without_signature(signed) == bytes(unsigned)


def with_signature_of(unsigned, signed):
    """`unsigned` with the signing block of `signed` put in: the bytes Android would install.

    NotAnApk when `signed` has no block or `unsigned` already has one. Whether the result is `signed` is the
    caller's to compare (it is, exactly when the two fit)."""
    found = signing_block(signed)
    if found is None:
        raise NotAnApk("the signed APK has no signing block (it is not signed, or signed with the old scheme only)")
    if signing_block(unsigned) is not None:
        raise NotAnApk("the APK to put the signature on already has a signing block")
    _, block = found
    end, directory, _ = end_record(unsigned)
    out = bytearray(unsigned[:directory] + block + unsigned[directory:])
    struct.pack_into("<I", out, end + len(block) + 16, directory + len(block))
    return bytes(out)


def differing_entries(a, b):
    """What differs between the files inside two APKs, as lines for a person; empty when every file inside is the
    same in name, order and content (the APKs may still differ in how the files are packed)."""
    def entries(data):
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            return [(i.filename, hashlib.sha256(z.read(i)).hexdigest(), i.file_size) for i in z.infolist()]

    try:
        in_a, in_b = entries(a), entries(b)
    except (zipfile.BadZipFile, zlib.error, EOFError, OSError, ValueError, NotImplementedError, RuntimeError) as e:
        return [f"the files inside could not be read ({e})"]
    of_a, of_b = {n: (h, s) for n, h, s in in_a}, {n: (h, s) for n, h, s in in_b}
    lines = [f"{name}: only in the first" for name, _, _ in in_a if name not in of_b]
    lines += [f"{name}: only in the second" for name, _, _ in in_b if name not in of_a]
    lines += [f"{name}: differs ({of_a[name][1]} and {of_b[name][1]} bytes)"
              for name, _, _ in in_a if name in of_b and of_a[name] != of_b[name]]
    if not lines and [n for n, _, _ in in_a] != [n for n, _, _ in in_b]:
        lines.append("the same files, in another order")
    return lines

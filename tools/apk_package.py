#!/usr/bin/env python3
"""Print the application ID an APK installs as: the package name in the APK's own AndroidManifest.xml.

Usage: apk_package.py <apk>

OwnYourTV (launcher/build-and-install.sh and .ps1): the install scripts read the application ID out of the
APK they are about to install, so they address the app that is really in the file, whichever build made it.
Not from the build's output-metadata.json: a file beside the APK can be left over from another build. Nothing
but the Python standard library is needed, so it works after a build in Docker, with no Android SDK here.

An APK is a zip, and its AndroidManifest.xml is Android's binary XML: a string pool (UTF-8 or UTF-16), then
the elements. The package name is the `package` attribute of the first element, `manifest`.

Every offset is held to the chunk it belongs to (a string to its string pool, an attribute to its element,
a chunk to the file), so a damaged manifest is refused rather than read as some other name.

Exit status: 0 the package name is printed; 1 the file is not an APK this can read (not a zip, no manifest, a
manifest that cannot be unpacked or does not match its checksum, one that is not binary XML or does not hold
together, no package attribute, or one that is not a package name), with the reason on stderr; 2 the command
line is not one file.
"""
import re
import struct
import sys
import zipfile
import zlib

MANIFEST = "AndroidManifest.xml"
PACKAGE_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)+")

# Chunk types of Android's binary XML (frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h).
XML = 0x0003
STRING_POOL = 0x0001
START_ELEMENT = 0x0102
UTF8_FLAG = 0x100
NO_ENTRY = 0xFFFFFFFF
TYPE_STRING = 0x03


class NotReadable(Exception):
    """The file is not an APK whose package name can be read; the message says why."""


def _u16(data, at):
    if at + 2 > len(data):
        raise NotReadable("the manifest ends in the middle of a value")
    return struct.unpack_from("<H", data, at)[0]


def _u32(data, at):
    if at + 4 > len(data):
        raise NotReadable("the manifest ends in the middle of a value")
    return struct.unpack_from("<I", data, at)[0]


def _string(data, pool, index):
    """String `index` of the string pool chunk that starts at `pool`, read inside that chunk only."""
    header_size = _u16(data, pool + 2)
    end = pool + _u32(data, pool + 4)
    count = _u32(data, pool + 8)
    flags = _u32(data, pool + 16)
    strings = pool + _u32(data, pool + 20)
    if index >= count:
        raise NotReadable(f"the manifest names string {index}, and its pool has {count}")
    if header_size < 28 or pool + header_size + 4 * count > end or strings > end:
        raise NotReadable("the manifest's string pool does not fit in its chunk")
    data = data[:end]
    at = strings + _u32(data, pool + header_size + 4 * index)
    if at >= end:
        raise NotReadable("a string of the manifest lies outside its string pool")
    if flags & UTF8_FLAG:
        # Two lengths, each one byte or two: characters in UTF-16, then bytes in UTF-8.
        for _ in range(2):
            if at >= len(data):
                raise NotReadable("the manifest ends inside a string")
            length = data[at]
            at += 1
            if length & 0x80:
                if at >= len(data):
                    raise NotReadable("the manifest ends inside a string")
                length = ((length & 0x7F) << 8) | data[at]
                at += 1
        raw, encoding = data[at:at + length], "utf-8"
    else:
        # One length in UTF-16 units, one unit or two.
        length = _u16(data, at)
        at += 2
        if length & 0x8000:
            length = ((length & 0x7FFF) << 16) | _u16(data, at)
            at += 2
        raw, encoding = data[at:at + 2 * length], "utf-16-le"
        length *= 2
    if len(raw) != length:
        raise NotReadable("the manifest ends inside a string")
    try:
        return raw.decode(encoding)
    except UnicodeDecodeError as error:
        raise NotReadable(f"a string of the manifest is not {encoding}: {error}") from None


def manifest_package(data):
    """The `package` attribute of the first element of a binary AndroidManifest.xml."""
    if len(data) < 8 or _u16(data, 0) != XML:
        raise NotReadable(f"{MANIFEST} is not Android's binary XML")
    if _u32(data, 4) > len(data):
        raise NotReadable(f"{MANIFEST} is shorter than its header says")
    data = data[:_u32(data, 4)]
    at = _u16(data, 2)
    pool = None
    while at + 8 <= len(data):
        kind, header_size, size = _u16(data, at), _u16(data, at + 2), _u32(data, at + 4)
        if size < 8 or header_size < 8 or header_size > size or at + size > len(data):
            raise NotReadable(f"{MANIFEST} has a chunk that does not fit in the file")
        if kind == STRING_POOL and pool is None:
            pool = at
        elif kind == START_ELEMENT:
            if pool is None:
                raise NotReadable(f"{MANIFEST} has an element before its string pool")
            ext = at + header_size
            element = data[:at + size]   # the element's own fields and attributes stay inside its chunk
            if _string(data, pool, _u32(element, ext + 4)) != "manifest":
                raise NotReadable(f"the first element of {MANIFEST} is not <manifest>")
            first = ext + _u16(element, ext + 8)
            step, count = _u16(element, ext + 10), _u16(element, ext + 12)
            if step < 20 or first + step * count > at + size:
                raise NotReadable("the attributes of <manifest> do not fit in its chunk")
            for n in range(count):
                attr = first + n * step
                if _u32(element, attr) != NO_ENTRY or _string(data, pool, _u32(element, attr + 4)) != "package":
                    continue
                raw = _u32(element, attr + 8)
                if raw == NO_ENTRY and element[attr + 15:attr + 16] == bytes([TYPE_STRING]):
                    raw = _u32(element, attr + 16)
                if raw == NO_ENTRY:
                    raise NotReadable(f"the package attribute of {MANIFEST} is not a string")
                return _string(data, pool, raw)
            raise NotReadable(f"<manifest> in {MANIFEST} has no package attribute")
        at += size
    raise NotReadable(f"{MANIFEST} has no <manifest> element")


def apk_package(path):
    """The package name the APK at `path` installs as, or NotReadable."""
    try:
        with zipfile.ZipFile(path) as apk:
            try:
                data = apk.read(MANIFEST)
            except KeyError:
                raise NotReadable(f"it holds no {MANIFEST}") from None
            except (zipfile.BadZipFile, zlib.error, EOFError, NotImplementedError, RuntimeError) as error:
                # A wrong checksum, a damaged or cut deflate stream, a compression method Python does not
                # unpack, an encrypted entry: the zip is there but its manifest cannot be read.
                raise NotReadable(f"its {MANIFEST} cannot be read ({error})") from None
    except zipfile.BadZipFile:
        raise NotReadable("it is not a zip file, so not an APK") from None
    except OSError as error:
        raise NotReadable(error.strerror or str(error)) from None
    package = manifest_package(data)
    if not PACKAGE_RE.fullmatch(package):
        raise NotReadable(f"its manifest names {package!r}, which is not a package name")
    return package


def main(argv=None):
    words = list(sys.argv[1:] if argv is None else argv)
    if words[:1] in (["-h"], ["--help"]):
        print(__doc__.strip())
        return 0
    if len(words) != 1 or words[0].startswith("-"):
        print("usage: apk_package.py <apk>", file=sys.stderr)
        return 2
    try:
        print(apk_package(words[0]))
    except NotReadable as error:
        print(f"cannot read the application ID out of {words[0]}: {error}.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

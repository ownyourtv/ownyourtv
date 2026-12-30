"""tools/release/release.py lets only a production release through, says what it wrote, and checks releases again.

The tool stands between a built APK and a TV that will install it by itself. What it has to refuse: an APK
under any application id but the official one (a build that is not ours), one that is not signed with the
release key (launcher/release-cert.sha256; a build without -PoytvOfficial=true is signed with the debug key), a
version code that is not above every release already made (a TV installs the same code again and again, and refuses a
lower one), an APK without every built-in setting or without the mapping id R8 writes into its code, a
mapping file that is missing, cut off or of other code, and, for a release that leaves the company, anything that may
not be a production release today: the test flag, cleartext, a platform or screensaver switch other than the live files
in launcher/ say (release-platform.txt, release-ad-screensaver.txt), or an ad server or channel other than the ad SDK's
own, as the publication record of its version states them. Both are checked themselves first: a missing or
malformed one refuses every production release. A TV whose launcher has an empty or wrong platform address never
hears of an update again; nothing later can repair that. And every release, --dev too, must carry the
third-party notices: assets/oytv-notices.txt in the APK equal to the committed asset, which must be what
tools/oytv_notices_asset.py writes from launcher/oytv-notices.json.

--verify reads every record and the APK beside it again and refuses what no longer belongs together; --live
also holds every production release a TV can still be offered to the live values, the ad server and channel being those
of the SDK version this tree builds with.

Since the ad SDK is renamed in its own build, an APK's code carries two mapping ids: the launcher's build marks
its code "dex", the SDK's build its own "cf". The tool asks for one launcher id and allows one library id, keeps the
SDK's mapping file beside the launcher's, and records both files' SHA-256, which --verify computes again.

Since the launcher takes the SDK as a published file, every APK says in its manifest where its SDK came from
(BUILD_SDK: published:<version> or unverified:<version>) and which commit built it (BUILD_COMMIT: commit:<id>,
commit:<id>+changes or commit:none). No release is made below version code 135 (the releases up to 134 were made
before the stamps), --dev or not. A production release must say published and a clean commit, and at that commit the
version named in launcher/sdk-version.txt, the three fingerprints pinned in launcher/gradle/verification-metadata.xml
and the SDK's mapping must all be the ones the version's publication record holds, in the publications folder named
by --sdk-publications or OYTV_SDK_PUBLICATIONS (with neither, a production release and --verify --live are refused).
--verify compares the two stamps with the APK, and --live holds a production release from 135 on to the publication, as
when it was made.

A production release is compared with its rebuild: the APK must be the unsigned file --rebuilt names with a signature
put in, by the rule of tools/release/apkbytes.py (tests/test_apkbytes.py holds the rule itself), or --no-rebuild says
that it is made without that check. The record says which it was, and --verify names a production release from 157 on
that was not compared, without refusing it.

apksigner and aapt2 are not run here (the Python job in CI has no Android SDK): the tool takes them as one
object, and these tests hand it one that answers what the real ones print. The printed forms are copied from
build-tools 34.0.0 and 35.0.0, which name the minimum SDK line differently. The APK is a small zip with what
the tool reads itself: the notices and the dex files that carry R8's marker. Git is not run either: the tool reads
the repository through one object too, and these tests hand it one that holds a commit's files in memory. The
publication records are written into the test's own folder.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import contextlib
import hashlib
import importlib.util
import io
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import unittest
import zipfile
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / "tools" / "release" / "release.py"
_spec = importlib.util.spec_from_file_location("oytv_release", TOOL)
release = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(release)

RELEASE_KEY = "7f7b3ba0" * 8
DEBUG_KEY = "0123abcd" * 8
PRODUCTION = "https://platform.example.com"
AD_SERVER = "https://ads.example.com"
CHANNEL = "0a1b2c3d"
OTHER_CHANNEL = "4e5f6a7b"
STUB = "http://192.168.1.50:8787"
NOTICES = b"Third-party notices\n\n==== Licence text: Example ====\n\nThe text.\n"
SDK_NOTICES = b"QR Code generator library (Java)\n\nCopyright (c) Project Nayuki. (MIT License)\n"

# The published SDK the APKs below were built with, and the commit that built them.
SDK_VERSION = "0.1.0"
COMMIT = "c0ffee" + "0123456789" * 3 + "abcd"
OTHER_COMMIT = "beef" + "9876543210" * 3 + "abcdef"
SOURCE_TREE = "5d" * 20
PUBLISHED = f"published:{SDK_VERSION}"
BUILT_AT = f"commit:{COMMIT}"
SDK_FILES = {f"sdk-{SDK_VERSION}.aar": "a1" * 32, f"sdk-{SDK_VERSION}.module": "b2" * 32,
             f"sdk-{SDK_VERSION}.pom": "c3" * 32}


def mapping_body(label):
    """The body of a mapping file, below its header: different code for each label."""
    return ("android.app.AppComponentFactory -> android.app.AppComponentFactory:\n"
            "# pg_map_id: ffffff0\n    void <clinit>() -> <clinit>\n"
            f"com.ownyourtv.Example{label} -> a:\n").encode("utf-8")


def derived_id(label):
    """The id R8 gives that code's mapping file: the first seven digits of the body's SHA-256."""
    return hashlib.sha256(mapping_body(label)).hexdigest()[:7]


MAP_ID = derived_id("launcher")
OTHER_MAP_ID = derived_id("other launcher")
SDK_MAP_ID = derived_id("sdk")
OTHER_SDK_MAP_ID = derived_id("other sdk")
LABELS = {MAP_ID: "launcher", OTHER_MAP_ID: "other launcher", SDK_MAP_ID: "sdk", OTHER_SDK_MAP_ID: "other sdk"}


def r8_marker(map_id, backend="dex"):
    """The marker R8 writes into the code it makes, as the release build's classes.dex holds it: "dex" from the
    launcher's own build, "cf" from the SDK's (the launcher's build carries that one over unchanged)."""
    if backend == "cf":
        return ('~~R8{"backend":"cf","compilation-mode":"release","has-checksums":false,'
                f'"pg-map-id":"{map_id}","r8-mode":"full","version":"8.5.35"}}').encode("ascii")
    return (f'~~R8{{"backend":"{backend}","compilation-mode":"release","has-checksums":false,"min-api":26,'
            f'"pg-map-id":"{map_id}","r8-mode":"full","version":"8.5.35"}}').encode("ascii")


def dex(map_id):
    """A dex file's bytes around R8's markers. map_id is None (a dex file R8 did not make), a launcher id, or a
    list of (backend, id) for each marker the file carries."""
    markers = [] if map_id is None else [("dex", map_id)] if isinstance(map_id, str) else map_id
    return (b"dex\n035\x00" + b"\x00" * 64
            + b"".join(b"\x8a\x01" + r8_marker(i, backend) + b"\x00" for backend, i in markers) + b"\x00" * 64)


# An APK built with the renamed SDK, as every APK from 135 on is: its one dex file carries the SDK's marker and the
# launcher's. PLAIN: an APK built before the SDK was renamed, with the launcher's alone.
WITH_SDK = ([("cf", SDK_MAP_ID), ("dex", MAP_ID)],)
PLAIN = (MAP_ID,)


def write_apk(path, notices=NOTICES, dexes=WITH_SDK, sdk_notices=SDK_NOTICES):
    """A zip with what the tool reads itself: the notices asset and the SDK's (None leaves one out) and one dex file
    per entry of `dexes` (classes.dex, classes2.dex, ...), each carrying R8's markers as `dex` makes them. The dex
    files are deflated, as in a real APK."""
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("AndroidManifest.xml", b"not really a manifest")
        if notices is not None:
            archive.writestr("assets/oytv-notices.txt", notices)
        if sdk_notices is not None:
            archive.writestr("assets/oytv-sdk-notices.txt", sdk_notices)
        for index, map_id in enumerate(dexes):
            archive.writestr(f"classes{index + 1 if index else ''}.dex", dex(map_id))


# A signature as Android's signer puts it into an APK (as in tests/test_apkbytes.py): the zip `write_apk` makes is the
# unsigned file.
BLOCK_MAGIC = b"APK Sig Block 42"


def block_of(payload=b"\x07" * 4072):
    """A signing block as the format has it: its size, the content, the size again, the magic."""
    size = len(payload) + 8 + len(BLOCK_MAGIC)
    return struct.pack("<Q", size) + payload + struct.pack("<Q", size) + BLOCK_MAGIC


def signed_as_android_does(unsigned, block):
    """The unsigned zip with the block put in before the directory, and the end record's directory offset moved."""
    end, directory, _ = release.apkbytes.end_record(unsigned)
    out = bytearray(unsigned[:directory] + block + unsigned[directory:])
    struct.pack_into("<I", out, end + len(block) + 16, directory + len(block))
    return bytes(out)


def write_mapping(path, map_id=MAP_ID, header_id=None, extra_header=()):
    """A mapping file as R8 writes it: a header of comments naming the id and the SHA-256 of the body below it,
    then the classes. `map_id` picks the code (one of the ids above; None writes neither id nor hash);
    `header_id` names another id in the header than R8 would; `extra_header` adds header lines."""
    body_bytes = mapping_body(LABELS.get(map_id, "launcher"))
    header = ["# compiler: R8", "# compiler_version: 8.5.35", "# min_api: 26", "# common_typos_disable",
              '# {"id":"com.android.tools.r8.mapping","version":"2.2"}']
    if map_id is not None:
        header += [f"# pg_map_id: {header_id or map_id}",
                   f"# pg_map_hash: SHA-256 {hashlib.sha256(body_bytes).hexdigest()}"]
    header += list(extra_header)
    Path(path).write_bytes(("\n".join(header) + "\n").encode("utf-8") + body_bytes)


def cut_off(path):
    """The mapping file with its body's last lines gone, the header as it was."""
    lines = Path(path).read_bytes().splitlines(keepends=True)
    Path(path).write_bytes(b"".join(lines[:-2]))


class FakeTools:
    """Answers as apksigner and aapt2 print, for an APK with these properties. A setting or a stamp given as None is
    not in the APK at all, as in an APK from an older tree."""

    def __init__(self, certificate=RELEASE_KEY, signer_count=1, verifies=True, code=200, name="0.1.0",
                 app="com.ownyourtv.launcher", platform=PRODUCTION, ad_server=AD_SERVER, test=False,
                 cleartext=False, min_sdk_word="sdkVersion", cleartext_attribute=True, ad_channel=CHANNEL,
                 ad_screensaver=False, min_sdk=26, sdk=PUBLISHED, commit=BUILT_AT):
        vars(self).update({key: value for key, value in locals().items() if key != "self"})

    def signers(self, apk):
        if not self.verifies:
            return 1, "DOES NOT VERIFY\n"
        return 0, ("Verifies\n"
                   "Verified using v2 scheme (APK Signature Scheme v2): true\n"
                   f"Number of signers: {self.signer_count}\n"
                   "Signer #1 certificate DN: CN=OwnYourTV\n"
                   f"Signer #1 certificate SHA-256 digest: {self.certificate}\n"
                   "Signer #1 certificate SHA-1 digest: 6463ddfb50db12ecdd7582eccbd15fc77e0b66ed\n")

    def badging(self, apk):
        return 0, (f"package: name='{self.app}' versionCode='{self.code}' versionName='{self.name}' "
                   "platformBuildVersionName='14' platformBuildVersionCode='34' compileSdkVersion='34'\n"
                   f"{self.min_sdk_word}:'{self.min_sdk}'\n"
                   "targetSdkVersion:'34'\n")

    def resources(self, apk):
        screensaver = "" if self.ad_screensaver is None else (
            "    resource 0x7f04002d bool/oytv_ad_screensaver\n"
            f"      () {'true' if self.ad_screensaver else 'false'}\n")
        channel = "" if self.ad_channel is None else (
            "    resource 0x7f100068 string/oytv_ad_channel\n"
            f'      () "{self.ad_channel}"\n')
        return 0, ("  type bool id=04 entryCount=3\n"
                   + screensaver +
                   "    resource 0x7f04002e bool/oytv_ad_test\n"
                   f"      () {'true' if self.test else 'false'}\n"
                   "    resource 0x7f04002f bool/power_on_home\n"
                   "      () false\n"
                   "  type string id=10 entryCount=4\n"
                   + channel +
                   "    resource 0x7f100084 string/oytv_ad_server\n"
                   f'      () "{self.ad_server}"\n'
                   "    resource 0x7f100085 string/oytv_ad_sponsored\n"
                   '      () "Sponsored"\n'
                   "    resource 0x7f1000ce string/oytv_platform\n"
                   f'      () "{self.platform}"\n'
                   "    resource 0x7f1000cf string/oytv_platform_note\n"
                   '      () "https://not-this-one.example.com"\n')

    def manifest(self, apk):
        attribute = ("        A: http://schemas.android.com/apk/res/android:usesCleartextTraffic(0x010104ec)="
                     f"{'true' if self.cleartext else 'false'}\n") if self.cleartext_attribute else ""
        stamps = "".join(meta_data(name, value) for name, value in ((release.SDK_STAMP, self.sdk),
                                                                     (release.COMMIT_STAMP, self.commit))
                         if value is not None)
        return 0, ("N: android=http://schemas.android.com/apk/res/android (line=2)\n"
                   "  E: manifest (line=2)\n"
                   "      E: application (line=77)\n"
                   "        A: http://schemas.android.com/apk/res/android:allowBackup(0x01010280)=false\n"
                   + attribute
                   + meta_data("com.ownyourtv.sdk.HOST", "com.ownyourtv.launcher.LauncherHost")
                   + stamps
                   + "          E: activity (line=144)\n"
                   "            A: http://schemas.android.com/apk/res/android:name(0x01010003)="
                   '"com.gathin.tvhome.MainActivity" (Raw: "com.gathin.tvhome.MainActivity")\n')


def meta_data(name, value, indent=10):
    """A meta-data element as aapt2 dump xmltree prints it (build-tools 35.0.0), at `indent` spaces: directly under
    <application> by default."""
    pad, attr = " " * indent, " " * (indent + 2)
    return (f"{pad}E: meta-data (line=140)\n"
            f'{attr}A: http://schemas.android.com/apk/res/android:name(0x01010003)="{name}" (Raw: "{name}")\n'
            f'{attr}A: http://schemas.android.com/apk/res/android:value(0x01010024)="{value}" (Raw: "{value}")\n')


def verification_xml(version=SDK_VERSION, files=None, extra=""):
    """Gradle's launcher/gradle/verification-metadata.xml as it pins our library: one component, three artifacts with
    one SHA-256 each (`files`: {name: SHA-256}); `extra` is put into the components as it stands."""
    files = SDK_FILES if files is None else files
    artifacts = "".join(f'         <artifact name="{name}">\n'
                        f'            <sha256 value="{sha}" origin="our own published file"/>\n'
                        "         </artifact>\n" for name, sha in files.items())
    return ('<?xml version="1.0" encoding="UTF-8"?>\n'
            '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification" '
            'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" '
            'xsi:schemaLocation="https://schema.gradle.org/dependency-verification '
            'https://schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd">\n'
            "   <configuration>\n"
            "      <verify-metadata>true</verify-metadata>\n"
            "      <verify-signatures>false</verify-signatures>\n"
            "      <trusted-artifacts>\n"
            '         <trust group="^(?!com[.]ownyourtv$).*$" regex="true"/>\n'
            "      </trusted-artifacts>\n"
            "   </configuration>\n"
            "   <components>\n"
            f'      <component group="com.ownyourtv" name="sdk" version="{version}">\n'
            + artifacts +
            "      </component>\n"
            + extra +
            "   </components>\n"
            "</verification-metadata>\n").encode("utf-8")


class FakeRepo:
    """The repository as the tool's Repo reads it, in memory: {commit: {path: bytes}} for the files. A commit not in
    `files` is one git does not know."""

    def __init__(self, files):
        self.files = files

    def knows(self, commit):
        return commit in self.files

    def file_at(self, commit, path):
        return self.files[commit].get(path)


class ReleaseCase(unittest.TestCase):
    """A folder of the test's own: the APK, its mapping file, the notices, the key's fingerprint, the two live
    files, the version file of the tree the tool runs in, the releases folder the tool writes into, and the SDK's
    publications folder as its publication keeps it (its record and its mapping); and a repository whose commit COMMIT takes that SDK."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.apk = self.base / "app-release.apk"
        write_apk(self.apk)
        self.notices = self.base / "oytv-notices.txt"
        self.notices.write_bytes(NOTICES)
        self.out = self.base / "releases"
        self.cert = self.base / "release-cert.sha256"
        self.cert.write_text(RELEASE_KEY + "\n")
        self.mapping = self.base / "mapping.txt"
        write_mapping(self.mapping)
        self.sdk_mapping = self.base / "sdk-mapping.txt"
        write_mapping(self.sdk_mapping, SDK_MAP_ID)
        self.platform = self.base / "release-platform.txt"
        self.platform.write_text(PRODUCTION + "\n")
        self.screensaver = self.base / "release-ad-screensaver.txt"
        self.screensaver.write_text("false\n")
        self.live = release.LiveFiles(self.platform, self.screensaver)
        self.tree_sdk = self.base / "sdk-version.txt"
        self.tree_sdk.write_text(SDK_VERSION + "\n")
        # A --dev release takes the SDK's mapping from the publications folder unless one is named: there it is a copy
        # of the test's own.
        self.publications = self.base / "sdk"
        self.publication_record = self.publications / "records" / f"sdk-{SDK_VERSION}.json"
        self.publication_mapping = self.publications / "mappings" / f"sdk-{SDK_VERSION}.txt"
        self.publication_mapping.parent.mkdir(parents=True)
        shutil.copyfile(self.sdk_mapping, self.publication_mapping)
        self.publication_record.parent.mkdir(parents=True)
        self.publish()
        self.repo = FakeRepo({COMMIT: {release.SDK_VERSION_FILE: f"{SDK_VERSION}\n".encode("ascii"),
                                       release.VERIFICATION_FILE: verification_xml()}})
        self.rebuilt = self.base / "rebuilt-unsigned.apk"

    def sign(self):
        """Make the test's APK a signed one, and `rebuilt` the unsigned file it was made from: the two fit."""
        shutil.copyfile(self.apk, self.rebuilt)
        self.apk.write_bytes(signed_as_android_does(self.rebuilt.read_bytes(), block_of()))

    def publish(self, **changes):
        """Write the publication record of SDK_VERSION as the SDK's publication does, with `changes` (a value None
        leaves its field out)."""
        record = {"group": "com.ownyourtv", "name": "sdk", "version": SDK_VERSION, "commit": OTHER_COMMIT,
                  "source_tree": SOURCE_TREE, "files": dict(SDK_FILES), "mapping_id": SDK_MAP_ID,
                  "mapping_sha256": release.sha256_of(self.publication_mapping),
                  "ad_server": AD_SERVER, "ad_channel": CHANNEL}
        record.update(changes)
        record = {key: value for key, value in record.items() if value is not None}
        self.publication_record.write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8")

    def tree_takes(self, version, **changes):
        """The tree now builds with the SDK `version`, another than the APKs carry, published with `changes`."""
        self.tree_sdk.write_text(version + "\n")
        record = json.loads(self.publication_record.read_text(encoding="utf-8"))
        record.update({"version": version, "files": {f"sdk-{version}.{kind}": "d4" * 32
                                                     for kind in ("aar", "module", "pom")},
                       "ad_server": AD_SERVER, "ad_channel": CHANNEL}, **changes)
        record = {key: value for key, value in record.items() if value is not None}
        (self.publication_record.parent / f"sdk-{version}.json").write_text(json.dumps(record), encoding="utf-8")

    def make(self, dev=False, sdk_mapping=None, rebuilt=None, **apk):
        return release.make_release(self.apk, self.out, dev, FakeTools(**apk), mapping=self.mapping,
                                    cert_file=self.cert, live_files=self.live, notices_file=self.notices,
                                    notices=NOTICES, sdk_mapping=sdk_mapping, publications=self.publications,
                                    repo=self.repo, rebuilt=rebuilt)

    def refused(self, *words, dev=False, sdk_mapping=None, **apk):
        with self.assertRaises(release.Refused) as raised:
            self.make(dev=dev, sdk_mapping=sdk_mapping, **apk)
        for word in words:
            self.assertIn(word, str(raised.exception))
        self.assertFalse(self.out.exists() and any(self.out.iterdir()), "a refused APK must leave nothing behind")


class ReleaseToolTest(ReleaseCase):
    # What a release is.

    def test_a_production_build_becomes_a_release(self):
        made = self.make()
        self.assertEqual(made["file"], "ownyourtv-200.apk")
        self.assertEqual((self.out / "ownyourtv-200.apk").read_bytes(), self.apk.read_bytes())
        written = json.loads((self.out / "ownyourtv-200.json").read_text(encoding="utf-8"))
        self.assertEqual(written, made)
        self.assertEqual(written, {
            "app": "com.ownyourtv.launcher", "code": 200, "name": "0.1.0", "min_sdk": 26,
            "file": "ownyourtv-200.apk", "sha256": release.sha256_of(self.apk), "cert_sha256": RELEASE_KEY,
            "dev": False, "rebuilt": False,
            "settings": {"platform": PRODUCTION, "ad_server": AD_SERVER, "ad_channel": CHANNEL,
                         "ad_screensaver": False, "test": False, "cleartext": False},
            "mapping_id": MAP_ID, "mapping_sha256": release.sha256_of(self.mapping),
            "sdk_mapping_id": SDK_MAP_ID, "sdk_mapping_sha256": release.sha256_of(self.publication_mapping),
            "sdk": PUBLISHED, "commit": BUILT_AT,
        })
        # The SDK's mapping is the one published with its version, not the SDK build folder's.
        self.assertEqual((self.out / "mappings" / "ownyourtv-200-sdk.txt").read_bytes(),
                         self.publication_mapping.read_bytes())

    def test_a_real_release_takes_the_sdks_mapping_from_its_publication_never_from_a_build_folder(self):
        # Another file holds a mapping of another SDK build: a production release never reads it.
        write_mapping(self.sdk_mapping, OTHER_SDK_MAP_ID)
        made = self.make()
        self.assertEqual(made["sdk_mapping_sha256"], release.sha256_of(self.publication_mapping))
        self.assertEqual((self.out / "mappings" / "ownyourtv-200-sdk.txt").read_bytes(),
                         self.publication_mapping.read_bytes())

    def test_a_real_release_refuses_an_sdk_mapping_named_on_the_command_line(self):
        self.refused("--sdk-mapping is for --dev", "mappings/sdk-<version>.txt in the publications folder",
                     sdk_mapping=self.publication_mapping)

    def test_the_mapping_file_is_kept_in_a_folder_of_its_own(self):
        # Copying ownyourtv-<code>.* to the server must never take the mapping file along.
        self.make()
        self.assertEqual((self.out / "mappings" / "ownyourtv-200.txt").read_bytes(), self.mapping.read_bytes())
        self.assertEqual(sorted(p.name for p in self.out.glob("ownyourtv-200.*")),
                         ["ownyourtv-200.apk", "ownyourtv-200.json"])

    def test_a_screensaver_switched_on_in_the_file_and_the_apk_is_a_release(self):
        self.screensaver.write_text("true\n")
        self.assertTrue(self.make(ad_screensaver=True)["settings"]["ad_screensaver"])

    def test_the_mapping_id_is_read_from_every_dex_file(self):
        # A large app is split into classes.dex, classes2.dex, ...; R8 marks each of them.
        write_apk(self.apk, dexes=(WITH_SDK[0], MAP_ID))
        self.assertEqual(self.make()["mapping_id"], MAP_ID)
        write_apk(self.apk, dexes=(None, WITH_SDK[0]))
        self.assertEqual(self.make(code=201)["mapping_id"], MAP_ID)

    def test_the_minimum_sdk_is_read_from_either_build_tools(self):
        self.assertEqual(self.make(min_sdk_word="minSdkVersion")["min_sdk"], 26)

    def test_a_manifest_that_does_not_mention_cleartext_forbids_it(self):
        self.assertFalse(self.make(cleartext_attribute=False)["settings"]["cleartext"])

    def test_a_dev_build_for_a_local_server_becomes_a_dev_release(self):
        # The ad server, the channel and the screensaver switch are not compared for a test release.
        made = self.make(dev=True, platform=STUB, ad_server=STUB, test=True, cleartext=True, ad_channel=OTHER_CHANNEL,
                         ad_screensaver=True)
        self.assertTrue(made["dev"])
        self.assertEqual(made["settings"], {"platform": STUB, "ad_server": STUB, "ad_channel": OTHER_CHANNEL,
                                            "ad_screensaver": True, "test": True, "cleartext": True})
        self.assertTrue((self.out / "mappings" / "ownyourtv-200.txt").is_file())

    def test_the_record_names_the_signer_certificate_it_checked(self):
        # The platform compares cert_sha256 with its own trusted setting before it offers a release, so the
        # record carries the one signer's certificate, exactly the value checked against release-cert.sha256,
        # in lower case even when that file is written in upper case.
        self.cert.write_text(RELEASE_KEY.upper() + "\n")
        for dev in (False, True):
            with self.subTest(dev=dev):
                made = self.make(dev=dev, code=200 + dev)
                written = json.loads((self.out / f"ownyourtv-{200 + dev}.json").read_text(encoding="utf-8"))
                self.assertEqual(written["cert_sha256"], RELEASE_KEY)
                self.assertEqual(made["cert_sha256"], RELEASE_KEY)
                self.assertRegex(written["cert_sha256"], r"\A[0-9a-f]{64}\Z")

    # Whose build it is.

    def test_a_build_under_another_id_is_refused_also_with_dev(self):
        for app in ("com.ownyourtv.launcher.community", "com.example.launcher"):
            for dev in (False, True):
                with self.subTest(app=app, dev=dev):
                    self.refused(f"application id is {app}", "com.ownyourtv.launcher", dev=dev, app=app)

    def test_the_official_id_is_the_one_constant(self):
        self.assertEqual(release.OFFICIAL_APP, "com.ownyourtv.launcher")

    # The key.

    def test_the_debug_key_is_refused_also_with_dev(self):
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("not signed with the release key", DEBUG_KEY, dev=dev, certificate=DEBUG_KEY)

    def test_an_apk_that_does_not_verify_is_refused(self):
        self.refused("does not verify", verifies=False)

    def test_two_signers_are_refused(self):
        self.refused("2 signers", signer_count=2)

    def test_without_the_fingerprint_file_nothing_is_a_release(self):
        self.cert.unlink()
        with self.assertRaises(release.CannotRun):
            self.make()

    # The number.

    def test_a_code_already_used_is_refused_also_with_dev(self):
        self.make(code=201)
        for dev in (False, True):
            for code in (200, 201):
                with self.subTest(dev=dev, code=code), self.assertRaises(release.Refused) as raised:
                    self.make(dev=dev, code=code)
                self.assertIn("not above 201", str(raised.exception))
        self.assertEqual(sorted(p.name for p in self.out.iterdir()),
                         [".lock", "mappings", "ownyourtv-201.apk", "ownyourtv-201.json"])
        self.assertEqual(sorted(p.name for p in (self.out / "mappings").iterdir()),
                         ["ownyourtv-201-sdk.txt", "ownyourtv-201.txt"])

    def test_the_next_code_is_taken(self):
        self.make(code=200)
        self.assertEqual(self.make(code=201)["code"], 201)

    def test_a_code_below_135_is_refused_also_with_dev(self):
        # The releases up to 134 were made before the stamps; a 134 would slip under their rules.
        for code in (1, 118, 133, 134):
            for dev in (False, True):
                with self.subTest(code=code, dev=dev):
                    self.refused(f"version code {code} is below 135", "raise versionCode", dev=dev, code=code)
        self.assertEqual(self.make(code=135)["code"], 135)
        self.assertEqual(self.make(code=136, dev=True)["code"], 136)

    # The two stamps: where the SDK came from and which commit built the APK.

    def test_a_real_release_needs_the_published_file_with_its_fingerprint_checked(self):
        for sdk, words in (("source", ("not published:<version>",)),   # the label of a build that no longer exists
                           (f"unverified:{SDK_VERSION}", ("without its fingerprint being checked",
                                                          f"unverified:{SDK_VERSION}")),
                           (None, ("does not say where its ad SDK came from", release.SDK_STAMP)),
                           ("published:", ("not published:<version>",)),
                           ("published:0.1", ("not published:<version>",)),
                           ("published:0.1.0 ", ("not published:<version>",)),
                           ("Published:0.1.0", ("not published:<version>",))):
            with self.subTest(sdk=sdk):
                self.refused(*words, sdk=sdk)

    def test_a_real_release_needs_a_commit_with_nothing_changed(self):
        for commit, words in ((f"commit:{COMMIT}+changes", ("built from a tree with changes", "+changes")),
                              ("commit:none", ("found no git repository of its own", "commit:none")),
                              (None, ("does not say which commit built it", release.COMMIT_STAMP)),
                              (f"commit:{COMMIT.upper()}", ("not commit:<40 hexadecimal digits>",)),
                              (f"commit:{COMMIT[:39]}", ("not commit:<40 hexadecimal digits>",)),
                              (f"commit:{COMMIT}+other", ("not commit:<40 hexadecimal digits>",)),
                              (COMMIT, ("not commit:<40 hexadecimal digits>",))):
            with self.subTest(commit=commit):
                self.refused(*words, commit=commit)

    def test_a_real_release_without_any_stamp_is_refused(self):
        # An APK built from a tree before the stamps (the official build of commit 2's tree, numbered 135).
        self.refused("does not say where its ad SDK came from", "before the stamps", sdk=None, commit=None)

    def test_a_dev_release_records_the_stamps_as_they_are(self):
        for code, sdk, commit in ((200, "source", "commit:none"),
                                  (201, f"unverified:{SDK_VERSION}", f"commit:{COMMIT}+changes"),
                                  (202, "anything", "else")):
            with self.subTest(sdk=sdk, commit=commit):
                made = self.make(dev=True, code=code, sdk=sdk, commit=commit, sdk_mapping=self.sdk_mapping)
                self.assertEqual((made["sdk"], made["commit"]), (sdk, commit))
                written = json.loads((self.out / f"ownyourtv-{code}.json").read_text(encoding="utf-8"))
                self.assertEqual((written["sdk"], written["commit"]), (sdk, commit))

    def test_a_dev_release_of_an_apk_without_stamps_leaves_the_fields_out(self):
        made = self.make(dev=True, sdk=None, commit=None, sdk_mapping=self.sdk_mapping)
        self.assertNotIn("sdk", made)
        self.assertNotIn("commit", made)
        made = self.make(dev=True, code=201, sdk="source", commit=None, sdk_mapping=self.sdk_mapping)
        self.assertEqual(made["sdk"], "source")
        self.assertNotIn("commit", made)

    def test_a_dev_release_reads_neither_the_publications_nor_git(self):
        shutil.rmtree(self.publications)
        self.repo = FakeRepo({})
        self.assertEqual(self.make(dev=True, sdk_mapping=self.sdk_mapping)["sdk"], PUBLISHED)

    # The publications folder: named, or a production release is refused.

    def test_without_a_publications_folder_a_real_release_is_refused(self):
        with self.assertRaises(release.Refused) as raised:
            release.make_release(self.apk, self.out, False, FakeTools(), mapping=self.mapping, cert_file=self.cert,
                                 live_files=self.live, notices_file=self.notices, notices=NOTICES, repo=self.repo)
        self.assertIn("no folder of the SDK's publications is named", str(raised.exception))
        self.assertIn("--sdk-publications", str(raised.exception))
        self.assertIn(release.PUBLICATIONS_VARIABLE, str(raised.exception))
        self.assertFalse(self.out.exists() and any(self.out.iterdir()))

    def test_a_dev_release_takes_the_sdks_mapping_from_the_publications_folder_by_its_stamp(self):
        # A scratch publication's folder holds its own version's mapping, under the version the APK was stamped with.
        scratch = self.base / "scratch"
        (scratch / "mappings").mkdir(parents=True)
        shutil.copyfile(self.sdk_mapping, scratch / "mappings" / "sdk-0.3.0-try1.txt")
        for code, sdk in ((200, "published:0.3.0-try1"), (201, "unverified:0.3.0-try1")):
            with self.subTest(sdk=sdk):
                made = release.make_release(self.apk, self.out, True, FakeTools(code=code, sdk=sdk),
                                            mapping=self.mapping, cert_file=self.cert, live_files=self.live,
                                            notices_file=self.notices, notices=NOTICES, publications=scratch,
                                            repo=self.repo)
                self.assertEqual(made["sdk_mapping_id"], SDK_MAP_ID)
                self.assertEqual((self.out / "mappings" / f"ownyourtv-{code}-sdk.txt").read_bytes(),
                                 self.sdk_mapping.read_bytes())

    def test_a_dev_release_with_no_sdk_mapping_to_take_is_refused(self):
        # No folder named, or a stamp that names no version: an APK with the renamed SDK has no mapping to keep.
        for publications, sdk in ((None, PUBLISHED), (self.publications, "source"), (self.publications, None)):
            with self.subTest(publications=publications, sdk=sdk), self.assertRaises(release.Refused) as raised:
                release.make_release(self.apk, self.out, True, FakeTools(sdk=sdk), mapping=self.mapping,
                                     cert_file=self.cert, live_files=self.live, notices_file=self.notices,
                                     notices=NOTICES, publications=publications, repo=self.repo)
            self.assertIn("no mapping file", str(raised.exception))
            self.assertIn("--sdk-mapping", str(raised.exception))

    # The published SDK: the right file was pinned at the stamped commit.

    def test_no_publication_record_is_refused(self):
        self.publication_record.unlink()
        self.refused(f"no publication record of SDK {SDK_VERSION}", "name the folder that holds it")
        self.refused(f"no publication record of SDK 0.2.0", sdk="published:0.2.0")

    def test_an_unreadable_publication_record_is_refused(self):
        for content in (b"{not json", b"\xff\xfe", b"[]"):
            with self.subTest(content=content):
                self.publication_record.write_bytes(content)
                self.refused(f"publication record of SDK {SDK_VERSION}")
        self.publication_record.unlink()
        self.publication_record.mkdir()
        self.refused(f"publication record of SDK {SDK_VERSION}", "cannot be read")

    def test_a_scratch_publication_record_is_refused(self):
        self.publish(commit=None, scratch=True)
        self.refused("a scratch one", "never released")
        self.publish(scratch=True)      # with a commit beside it: still a scratch one
        self.refused("a scratch one")

    def test_a_publication_record_without_a_commit_is_refused(self):
        for commit in (None, "", "e72cec2", COMMIT.upper()):
            with self.subTest(commit=commit):
                self.publish(commit=commit)
                self.refused("names no commit it was published from")

    def test_a_publication_record_of_another_form_is_refused(self):
        for field, value in (("source_tree", None), ("source_tree", "abc"), ("files", None),
                             ("files", {f"sdk-{SDK_VERSION}.aar": "a1" * 32}), ("mapping_id", None),
                             ("mapping_sha256", "0" * 63), ("version", "0.2.0"), ("group", "com.example")):
            with self.subTest(field=field, value=value):
                self.publish(**{field: value})
                self.refused("not of a real record's form", field.split("_")[0])

    def test_a_commit_git_does_not_know_is_refused(self):
        self.refused("git does not know the commit", OTHER_COMMIT, commit=f"commit:{OTHER_COMMIT}")

    def test_a_commit_without_the_sdk_version_file_is_refused(self):
        del self.repo.files[COMMIT][release.SDK_VERSION_FILE]
        self.refused(f"commit {COMMIT} has no launcher/sdk-version.txt")

    def test_a_version_the_commit_does_not_name_is_refused(self):
        self.repo.files[COMMIT][release.SDK_VERSION_FILE] = b"0.2.0\n"
        self.refused("launcher/sdk-version.txt names the SDK '0.2.0'", f"the APK says it took {SDK_VERSION}")

    def test_a_commit_without_the_verification_file_is_refused(self):
        del self.repo.files[COMMIT][release.VERIFICATION_FILE]
        self.refused(f"commit {COMMIT} has no launcher/gradle/verification-metadata.xml")

    def test_each_pinned_fingerprint_that_is_not_the_records_is_refused(self):
        for name in SDK_FILES:
            with self.subTest(file=name):
                pinned = dict(SDK_FILES, **{name: "0" * 64})
                self.repo.files[COMMIT][release.VERIFICATION_FILE] = verification_xml(files=pinned)
                self.refused(f'holds \'            <sha256 value="{"0" * 64}"', f'must hold \'            <sha256 '
                             f'value="{SDK_FILES[name]}"', "may not have checked the SDK's file")

    def test_a_pinned_list_that_is_not_the_three_files_is_refused(self):
        name = f"sdk-{SDK_VERSION}.pom"
        fewer = {key: value for key, value in SDK_FILES.items() if key != name}
        more = dict(SDK_FILES, **{f"sdk-{SDK_VERSION}.jar": "d4" * 32})
        for pinned, word in ((fewer, f'must hold \'         <artifact name="{name}">'),
                             (more, f'holds \'         <artifact name="sdk-{SDK_VERSION}.jar">')):
            with self.subTest(word=word):
                self.repo.files[COMMIT][release.VERIFICATION_FILE] = verification_xml(files=pinned)
                self.refused(word)

    def test_a_verification_file_that_does_not_pin_the_version_once_is_refused(self):
        twice = ('      <component group="com.ownyourtv" name="sdk" version="0.1.0">\n'
                 '         <artifact name="sdk-0.1.0.aar"><sha256 value="' + "a1" * 32 + '"/></artifact>\n'
                 "      </component>\n")
        for data, word in ((verification_xml(version="0.0.9"), 'version="0.0.9"'),
                           (verification_xml(extra=twice), "must hold '   </components>'"),
                           (b"<verification-metadata>", "does not begin with the XML line"),
                           (verification_xml()[:-len(b"</verification-metadata>\n")], "</verification-metadata>"),
                           (b"", "does not begin with the XML line")):
            with self.subTest(word=word):
                self.repo.files[COMMIT][release.VERIFICATION_FILE] = data
                self.refused(word)

    def test_a_file_pinned_by_more_than_one_sha256_is_refused(self):
        # Gradle checks the strongest checksum it is given and trusts also-trust: either would let another file in.
        sha = SDK_FILES[f"sdk-{SDK_VERSION}.aar"]
        for inner in (f'<sha256 value="{sha}"><also-trust value="{"0" * 64}"/></sha256>',
                      f'<sha256 value="{sha}"/><sha256 value="{"0" * 64}"/>',
                      f'<sha256 value="{sha}"/><sha512 value="{"0" * 128}"/>'):
            with self.subTest(inner=inner):
                data = verification_xml().replace(
                    f'<sha256 value="{sha}" origin="our own published file"/>'.encode("ascii"), inner.encode("ascii"))
                self.assertNotEqual(data, verification_xml())
                self.repo.files[COMMIT][release.VERIFICATION_FILE] = data
                self.refused("may not have checked the SDK's file")

    def test_an_sdk_mapping_id_that_is_not_the_publications_is_refused(self):
        write_apk(self.apk, dexes=([("cf", OTHER_SDK_MAP_ID), ("dex", MAP_ID)],))
        self.refused(f"SDK code has the mapping id {OTHER_SDK_MAP_ID}", SDK_MAP_ID, "another build of the SDK")
        write_apk(self.apk, dexes=PLAIN)
        self.refused("carries no mapping id of the renamed SDK")

    def test_an_sdk_mapping_file_that_is_not_the_publications_is_refused(self):
        # Another whole mapping in the publication's place: not the hash its record holds.
        write_mapping(self.publication_mapping, OTHER_SDK_MAP_ID)
        self.refused("is not the one published with SDK", "mapping_sha256")
        # The publication's mapping cut off, and a record that names the cut file's hash: not whole.
        write_mapping(self.publication_mapping, SDK_MAP_ID)
        cut_off(self.publication_mapping)
        self.publish()
        self.refused("not a whole mapping file", "cut off")
        # Gone.
        self.publication_mapping.unlink()
        self.refused("is not there", "mappings/sdk-0.1.0.txt in the publications folder")

    def test_a_record_whose_mapping_names_another_id_than_it_says_is_refused(self):
        # A record whose mapping_id is the APK's, kept with a mapping file of other code whose hash it names.
        write_mapping(self.publication_mapping, OTHER_SDK_MAP_ID)
        self.publish()
        self.refused("names the id", OTHER_SDK_MAP_ID)

    def test_a_good_release_passes_every_comparison(self):
        made = self.make()
        self.assertEqual((made["sdk"], made["commit"], made["sdk_mapping_id"]), (PUBLISHED, BUILT_AT, SDK_MAP_ID))

    # What only a --dev release may have.

    def test_the_test_flag_is_refused(self):
        self.refused("test flag", test=True)

    def test_cleartext_is_refused(self):
        self.refused("cleartext", cleartext=True)

    def test_an_empty_platform_address_is_refused(self):
        self.refused("platform address is ''", "never hear of an update", platform="")

    def test_another_platform_address_is_refused(self):
        for other in (STUB, "https://platform.example.org", PRODUCTION + "/"):
            with self.subTest(platform=other):
                self.refused(f"'{other}'", PRODUCTION, platform=other)

    def test_without_a_production_address_only_dev_releases_exist(self):
        self.platform.unlink()
        self.refused("release-platform.txt does not exist")
        self.assertTrue(self.make(dev=True, platform=STUB, test=True, cleartext=True)["dev"])

    def test_a_production_address_must_be_https(self):
        self.platform.write_text("http://platform.example.com\n")
        self.refused("https", platform="http://platform.example.com")

    def test_another_ad_server_is_refused(self):
        for other in (STUB, "", "https://ads.example.org", AD_SERVER + "/"):
            with self.subTest(ad_server=other):
                self.refused(f"ad server is '{other}'", f"the one of SDK {SDK_VERSION}", ad_server=other)

    def test_another_channel_is_refused(self):
        for other in (OTHER_CHANNEL, "", CHANNEL.upper()):
            with self.subTest(ad_channel=other):
                self.refused(f"channel is '{other}'", f"the one of SDK {SDK_VERSION}", ad_channel=other)

    # The live ad server and channel are the SDK's own: the publication record of the version the APK carries.

    def test_a_real_release_is_held_to_the_ad_server_and_channel_its_sdks_record_states(self):
        self.publish(ad_server="https://ads.example.net", ad_channel=OTHER_CHANNEL)
        self.refused("ad server is 'https://ads.example.com', not 'https://ads.example.net'")
        self.refused(f"channel is '{CHANNEL}', not '{OTHER_CHANNEL}'", ad_server="https://ads.example.net")
        made = self.make(ad_server="https://ads.example.net", ad_channel=OTHER_CHANNEL)
        self.assertEqual((made["settings"]["ad_server"], made["settings"]["ad_channel"]),
                         ("https://ads.example.net", OTHER_CHANNEL))

    def test_the_tree_s_own_sdk_version_does_not_decide_a_release_being_made(self):
        self.tree_takes("0.3.0", ad_server="https://ads.example.net")
        self.assertEqual(self.make()["settings"]["ad_server"], AD_SERVER)

    def test_a_publication_record_that_states_no_ad_server_or_channel_refuses_a_real_release(self):
        # As the records before 0.2.4, also when the APK has none either; a --dev release reads no record.
        for field in ("ad_server", "ad_channel"):
            for value in (AD_SERVER if field == "ad_server" else CHANNEL, ""):
                with self.subTest(field=field, value=value):
                    self.publish(**{field: None})
                    self.refused(f"states no {field}", f"SDK {SDK_VERSION}", **{field: value})
        self.assertTrue(self.make(dev=True)["dev"])

    def test_a_record_s_ad_server_or_channel_of_another_form_is_refused_even_when_the_apk_agrees(self):
        cases = [("ad_server", value, "one https address")
                 for value in ("", "http://ads.example.com", STUB, AD_SERVER + "/", AD_SERVER + "\n",
                               "\ufeff" + AD_SERVER, *self.MALFORMED_ADDRESSES)]
        cases += [("ad_channel", value, "eight characters of 0-9a-f")
                  for value in ("", "0a1b2c3", "0a1b2c3d4", "0A1B2C3D", "0a1b2c3g", " 0a1b2c3d")]
        for field, value, form in cases:
            with self.subTest(field=field, value=value):
                self.publish(**{field: value})
                self.refused(f"its {field} must be {form}", ascii(value), **{field: value})
        for field, value in (("ad_server", 1), ("ad_server", [AD_SERVER]), ("ad_channel", 12345678),
                             ("ad_channel", True)):
            with self.subTest(field=field, value=value):
                self.publish(**{field: value})
                self.refused(f"its {field} must be")

    def test_a_record_s_ad_server_may_be_any_address_of_the_form(self):
        for line in self.GOOD_ADDRESSES:
            with self.subTest(line=line):
                self.publish(ad_server=line)
                values, _ = release.live_ad_values(self.publications, SDK_VERSION)
                self.assertEqual(values, {"ad_server": line, "ad_channel": CHANNEL})

    def test_a_screensaver_switch_other_than_the_file_says_is_refused(self):
        self.refused("screensaver is on", "says off", ad_screensaver=True)
        self.screensaver.write_text("true\n")
        self.refused("screensaver is off", "says on", ad_screensaver=False)

    # The live files are checked themselves, before anything is compared with them.

    def live_file_refused(self, live_file, content, *words, **apk):
        """With live_file holding content (None: no file), a production release is refused, also when the APK has
        exactly that value; a --dev release does not read the live files."""
        if content is None:
            live_file.unlink()
        else:
            live_file.write_text(content)
        self.refused(live_file.name, *words, **apk)
        self.assertTrue(self.make(dev=True)["dev"])
        shutil.rmtree(self.out)

    def test_a_missing_live_file_refuses_every_real_release(self):
        for live_file in self.live:
            with self.subTest(live_file=live_file.name):
                saved = live_file.read_text()
                self.live_file_refused(live_file, None, "does not exist")
                live_file.write_text(saved)

    def test_an_empty_or_malformed_live_file_is_refused_even_when_the_apk_agrees(self):
        cases = [
            (self.platform, "", {"platform": ""}),
            (self.platform, "https://", {"platform": "https://"}),
            (self.platform, "tv.example.com", {"platform": "tv.example.com"}),
            (self.platform, PRODUCTION + "/path", {"platform": PRODUCTION + "/path"}),
            (self.platform, PRODUCTION + " " + PRODUCTION, {"platform": PRODUCTION + " " + PRODUCTION}),
            (self.platform, f"{PRODUCTION}\n{PRODUCTION}\n", {"platform": PRODUCTION}),
            (self.screensaver, "", {}),
            (self.screensaver, "yes", {}),
            (self.screensaver, "False", {"ad_screensaver": False}),
            (self.screensaver, "1", {"ad_screensaver": True}),
        ]
        for live_file, content, apk in cases:
            with self.subTest(live_file=live_file.name, content=content):
                saved = live_file.read_text()
                self.live_file_refused(live_file, content, "must hold", **apk)
                live_file.write_text(saved)

    # The form of an address, as launcher/app/oytv-whose-build.gradle holds it too (tests/test_whose_build.py
    # compares the two on these lines and more).
    GOOD_ADDRESSES = ["https://tv.ownyourtv.com", "https://ownyourtv", "https://tv.ownyourtv.com:443",
                      "https://tv.ownyourtv.com:65535", "https://tv.ownyourtv.com:1", "https://192.168.1.50",
                      "https://x-1.example.com", "https://" + "a" * 63 + ".example.com"]
    MALFORMED_ADDRESSES = ["https://tv..ownyourtv.com", "https://.tv.ownyourtv.com", "https://tv.ownyourtv.com.",
                           "https://-tv.ownyourtv.com", "https://tv-.ownyourtv.com", "https://tv.-ownyourtv.com",
                           "https://tv.ownyourtv-.com", "https://tv.ownyourtv.com:0", "https://tv.ownyourtv.com:65536",
                           "https://tv.ownyourtv.com:00080", "https://tv.ownyourtv.com:",
                           "https://" + "a" * 64 + ".example.com"]

    def test_an_address_is_labels_between_single_dots_and_perhaps_a_port_from_1_to_65535(self):
        for line in self.GOOD_ADDRESSES:
            with self.subTest(line=line):
                self.platform.write_text(line + "\n")
                self.assertEqual(release.live_values(self.live)["platform"], line)
        for line in self.MALFORMED_ADDRESSES:
            with self.subTest(line=line):
                self.platform.write_text(line + "\n")
                with self.assertRaises(release.Refused) as raised:
                    release.live_values(self.live)
                self.assertIn("launcher/release-platform.txt must hold one https address", str(raised.exception))

    def test_a_live_file_with_a_byte_order_mark_is_refused_in_words_any_console_can_print(self):
        # Notepad writes a BOM; the line is then not an address, and echoing it raw fails on a Windows pipe.
        self.platform.write_text("\ufeff" + PRODUCTION + "\n", encoding="utf-8")
        with self.assertRaises(release.Refused) as raised:
            self.make()
        message = str(raised.exception)
        self.assertIn("release-platform.txt must hold", message)
        self.assertIn("\\ufeff", message)
        message.encode("cp1252")   # no UnicodeEncodeError

    # Every setting and the mapping file, --dev or not.

    def test_a_mapping_path_that_is_a_folder_cannot_run(self):
        with self.assertRaises(release.CannotRun) as raised:
            release.make_release(self.apk, self.out, False, FakeTools(), mapping=self.base, cert_file=self.cert,
                                 live_files=self.live, notices_file=self.notices, notices=NOTICES)
        self.assertIn("cannot be read", str(raised.exception))
        self.assertFalse(self.out.exists())
        status, out, err = self.run_main(FakeTools(), "--no-rebuild", "--mapping", str(self.base))
        self.assertEqual((status, out), (2, ""))
        self.assertIn("ERROR: the mapping file", err)

    def test_an_apk_without_a_setting_is_refused_also_with_dev(self):
        for missing in ("ad_channel", "ad_screensaver"):
            for dev in (False, True):
                with self.subTest(missing=missing, dev=dev):
                    self.refused(f"has no {missing}", "not built from this tree", dev=dev, **{missing: None})

    def test_an_apk_without_a_mapping_id_is_refused_also_with_dev(self):
        write_apk(self.apk, dexes=(None,))
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("carries no mapping id", dev=dev)

    def test_an_apk_with_two_mapping_ids_is_refused(self):
        write_apk(self.apk, dexes=(MAP_ID, OTHER_MAP_ID))
        self.refused("more than one mapping id", MAP_ID, OTHER_MAP_ID)

    def test_no_mapping_file_is_refused_also_with_dev(self):
        self.mapping.unlink()
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("no mapping file", "--mapping", dev=dev)

    def test_a_mapping_file_that_names_no_id_is_refused(self):
        write_mapping(self.mapping, map_id=None)
        self.refused("names no id")

    def test_a_mapping_file_of_other_code_is_refused_also_with_dev(self):
        write_mapping(self.mapping, map_id=OTHER_MAP_ID)
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("of other code", OTHER_MAP_ID, MAP_ID, dev=dev)

    def test_a_cut_off_mapping_file_is_refused_also_with_dev(self):
        # Its header alone names the right id; the hash in the header shows the body is not all there.
        cut_off(self.mapping)
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("cut off", dev=dev)

    def test_a_mapping_file_whose_id_was_edited_is_refused(self):
        # R8 makes the id from the hash; a header id written over by hand no longer starts it.
        write_apk(self.apk, dexes=([("cf", SDK_MAP_ID), ("dex", OTHER_MAP_ID)],))
        write_mapping(self.mapping, MAP_ID, header_id=OTHER_MAP_ID)
        self.refused(f"names the id {OTHER_MAP_ID}, which is not the start of its hash")

    def test_a_mapping_file_naming_an_id_or_a_hash_twice_is_refused(self):
        for extra in ([f"# pg_map_id: {OTHER_MAP_ID}"], [f"# pg_map_id: {MAP_ID}"],
                      ["# pg_map_hash: SHA-256 " + "0" * 64]):
            with self.subTest(extra=extra):
                write_mapping(self.mapping, extra_header=extra)
                self.refused("R8 writes one of each")

    def test_the_files_checked_are_the_files_kept_even_if_a_build_rewrites_them_meanwhile(self):
        # The release build writes its APK and mapping files again while the tool runs: the tool read its own
        # copies first, and keeps exactly those. (A production release's SDK mapping is its publication's, which no
        # build writes; a --dev release's is the SDK build folder's.)
        tests = self

        class RebuiltMeanwhile(FakeTools):
            def signers(self, apk):
                write_apk(tests.apk, dexes=([("cf", OTHER_SDK_MAP_ID), ("dex", OTHER_MAP_ID)],))
                write_mapping(tests.mapping, OTHER_MAP_ID)
                write_mapping(tests.sdk_mapping, OTHER_SDK_MAP_ID)
                return super().signers(apk)
        for code, dev in ((200, True), (201, False)):
            with self.subTest(dev=dev):
                write_apk(self.apk)
                write_mapping(self.mapping)
                write_mapping(self.sdk_mapping, SDK_MAP_ID)
                checked = {path: path.read_bytes() for path in (self.apk, self.mapping, self.sdk_mapping)}
                made = release.make_release(self.apk, self.out, dev, RebuiltMeanwhile(code=code),
                                            mapping=self.mapping, cert_file=self.cert, live_files=self.live,
                                            notices_file=self.notices, notices=NOTICES,
                                            sdk_mapping=self.sdk_mapping if dev else None,
                                            publications=self.publications, repo=self.repo)
                self.assertEqual((made["mapping_id"], made["sdk_mapping_id"]), (MAP_ID, SDK_MAP_ID))
                self.assertEqual((self.out / f"ownyourtv-{code}.apk").read_bytes(), checked[self.apk])
                self.assertEqual((self.out / "mappings" / f"ownyourtv-{code}.txt").read_bytes(), checked[self.mapping])
                self.assertEqual((self.out / "mappings" / f"ownyourtv-{code}-sdk.txt").read_bytes(),
                                 checked[self.sdk_mapping])
                self.assertNotEqual(self.mapping.read_bytes(), checked[self.mapping], "the build did write again")
        verdicts = release.verify_releases(self.out, [], PerApk({200: FakeTools(), 201: FakeTools(code=201)}),
                                           False, cert_file=self.cert, live_files=self.live)
        for verdict in verdicts:
            self.assertFalse(verdict.refused or verdict.error, verdict.line)

    def test_no_copy_of_this_run_is_left_after_a_refusal(self):
        left = lambda: {p.name for p in Path(tempfile.gettempdir()).glob("oytv-release-*")}
        before = left()
        self.refused("test flag", test=True)
        self.assertEqual(left(), before)

    def test_a_mapping_file_without_its_hash_is_refused(self):
        self.mapping.write_text(self.mapping.read_text(encoding="utf-8").replace("# pg_map_hash", "# pg_map_has"),
                                encoding="utf-8")
        self.refused("names no hash")

    # The renamed SDK: its code carries the SDK build's own mapping id, and its mapping file is kept too.

    def test_an_apk_with_the_launchers_and_the_sdks_mapping_ids_becomes_a_release(self):
        write_apk(self.apk, dexes=WITH_SDK)
        for dev in (False, True):
            with self.subTest(dev=dev):
                code = 200 + dev
                # A --dev release takes the SDK's mapping named, a production one its publication's.
                made = self.make(dev=dev, code=code, sdk_mapping=self.sdk_mapping if dev else None)
                source = self.sdk_mapping if dev else self.publication_mapping
                self.assertEqual((made["mapping_id"], made["sdk_mapping_id"]), (MAP_ID, SDK_MAP_ID))
                kept = self.out / "mappings" / f"ownyourtv-{code}-sdk.txt"
                self.assertEqual(kept.read_bytes(), source.read_bytes())
                self.assertEqual(made["sdk_mapping_sha256"], release.sha256_of(source))
                self.assertEqual(made["mapping_sha256"], release.sha256_of(self.mapping))
                self.assertEqual(json.loads((self.out / f"ownyourtv-{code}.json").read_text(encoding="utf-8")),
                                 made)
        self.assertEqual(sorted(p.name for p in self.out.glob("ownyourtv-201.*")),
                         ["ownyourtv-201.apk", "ownyourtv-201.json"])

    def test_the_markers_as_the_split_probes_apks_carry_them_pass(self):
        # An APK with the renamed SDK carries these two markers in one classes.dex; the tool before the renamed SDK
        # refused such an APK ("more than one mapping id").
        probe = (b'~~R8{"backend":"cf","compilation-mode":"release","has-checksums":false,"pg-map-id":"f765f6d",'
                 b'"r8-mode":"full","version":"8.5.35"}'
                 b'\x00~~R8{"backend":"dex","compilation-mode":"release","has-checksums":false,"min-api":26,'
                 b'"pg-map-id":"f4a95f5","r8-mode":"full","version":"8.5.35"}')
        with zipfile.ZipFile(self.apk, "w") as archive:
            archive.writestr("classes.dex", b"dex\n035\x00" + probe)
        self.assertEqual(release.mapping_ids_in_apk(self.apk), ("f4a95f5", "f765f6d"))

    def test_the_sdks_mapping_file_is_taken_from_the_publications_folder_by_default_with_dev(self):
        write_apk(self.apk, dexes=WITH_SDK)
        made = self.make(dev=True)
        self.assertEqual(made["sdk_mapping_id"], SDK_MAP_ID)
        self.assertEqual(made["sdk_mapping_sha256"], release.sha256_of(self.publication_mapping))

    def test_two_library_ids_are_refused_also_with_dev(self):
        write_apk(self.apk, dexes=([("cf", SDK_MAP_ID), ("dex", MAP_ID)], [("cf", OTHER_SDK_MAP_ID)]))
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("more than one library's mapping id", SDK_MAP_ID, OTHER_SDK_MAP_ID, dev=dev,
                             sdk_mapping=self.sdk_mapping if dev else None)

    def test_two_launcher_ids_beside_a_library_id_are_still_refused(self):
        write_apk(self.apk, dexes=([("cf", SDK_MAP_ID), ("dex", MAP_ID)], [("dex", OTHER_MAP_ID)]))
        self.refused("more than one mapping id", MAP_ID, OTHER_MAP_ID)

    def test_a_library_id_alone_is_not_a_launcher_build(self):
        write_apk(self.apk, dexes=([("cf", SDK_MAP_ID)],))
        self.refused("carries no mapping id")

    def test_a_marker_of_another_kind_is_refused(self):
        write_apk(self.apk, dexes=([("dex", MAP_ID), ("class", SDK_MAP_ID)],))
        self.refused("a kind this tool does not know", "class")

    def test_an_unreadable_marker_or_an_id_of_another_form_is_refused(self):
        with zipfile.ZipFile(self.apk, "w") as archive:
            archive.writestr("classes.dex", b"dex\n035\x00" + r8_marker(MAP_ID) + b"\x00~~R8{not json}")
            archive.writestr("assets/oytv-notices.txt", NOTICES)
        self.refused("an R8 marker that is not readable")
        write_apk(self.apk, dexes=([("dex", MAP_ID), ("cf", "XYZ-1")],))
        self.refused("a kind this tool does not know", "XYZ-1")

    def test_no_sdk_mapping_file_is_refused_also_with_dev(self):
        write_apk(self.apk, dexes=WITH_SDK)
        # --dev: the file named is not there. A production release: its publication's is not there.
        self.refused("no mapping file", "--sdk-mapping", dev=True, sdk_mapping=self.base / "none.txt")
        self.publication_mapping.unlink()
        self.refused("is not there", f"mappings/sdk-{SDK_VERSION}.txt in the publications folder")

    def test_an_sdk_mapping_file_of_other_code_is_refused_with_dev(self):
        # A production release's is held to its publication record
        # (test_an_sdk_mapping_file_that_is_not_the_publications_is_refused).
        write_apk(self.apk, dexes=WITH_SDK)
        # The launcher's own mapping file in the SDK's place, and another SDK build's.
        self.refused("of other code", MAP_ID, SDK_MAP_ID, "--sdk-mapping", dev=True, sdk_mapping=self.mapping)
        write_mapping(self.base / "other-sdk.txt", OTHER_SDK_MAP_ID)
        self.refused("of other code", OTHER_SDK_MAP_ID, dev=True, sdk_mapping=self.base / "other-sdk.txt")

    def test_a_cut_off_sdk_mapping_file_is_refused_with_dev(self):
        write_apk(self.apk, dexes=WITH_SDK)
        cut_off(self.sdk_mapping)
        self.refused("cut off", str(self.sdk_mapping), dev=True, sdk_mapping=self.sdk_mapping)

    def test_an_sdk_mapping_file_named_for_an_apk_without_the_sdk_is_refused(self):
        write_apk(self.apk, dexes=PLAIN)
        self.refused("carries no library id", dev=True, sdk_mapping=self.sdk_mapping)

    # The third-party notices, --dev or not.

    def test_an_apk_without_the_notices_is_refused(self):
        write_apk(self.apk, notices=None)
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("carries no third-party notices", dev=dev)

    def test_an_apk_whose_notices_differ_from_the_committed_ones_is_refused(self):
        write_apk(self.apk, notices=NOTICES + b"one more line\n")
        for dev in (False, True):
            with self.subTest(dev=dev):
                self.refused("differs from the committed one", dev=dev)

    def test_an_apk_without_the_sdks_notices_is_refused_also_with_dev(self):
        # Since the SDK carries the QR encoder's notice itself, the launcher's asset no longer has it.
        for sdk_notices in (None, b"", b"\n"):
            write_apk(self.apk, sdk_notices=sdk_notices)
            for dev in (False, True):
                with self.subTest(sdk_notices=sdk_notices, dev=dev):
                    self.refused("carries no notices of the ad SDK", "oytv-sdk-notices.txt", dev=dev)

    def test_verify_does_not_ask_an_older_apk_for_the_sdks_notices(self):
        self.make()
        write_apk(self.out / "ownyourtv-200.apk", sdk_notices=None)
        record = json.loads((self.out / "ownyourtv-200.json").read_text(encoding="utf-8"))
        record["sha256"] = release.sha256_of(self.out / "ownyourtv-200.apk")
        (self.out / "ownyourtv-200.json").write_text(json.dumps(record), encoding="utf-8")
        (verdict,) = release.verify_releases(self.out, [], PerApk({200: FakeTools()}), False, cert_file=self.cert,
                                             live_files=self.live)
        self.assertFalse(verdict.refused or verdict.error, verdict.line)

    def test_a_committed_asset_the_generator_would_not_write_is_refused(self):
        stale = NOTICES.replace(b"The text.", b"An older text.")
        self.notices.write_bytes(stale)
        write_apk(self.apk, notices=stale)
        self.refused("not what tools/oytv_notices_asset.py writes")

    def test_a_file_that_is_not_a_zip_is_refused(self):
        self.apk.write_bytes(b"not a zip at all")
        self.refused("not a zip archive")

    def test_without_the_committed_asset_the_check_cannot_run(self):
        self.notices.unlink()
        with self.assertRaises(release.CannotRun):
            self.make()

    # The repository's own files.

    def test_the_committed_notices_are_what_the_generator_writes(self):
        self.assertEqual(release.fresh_notices(), release.NOTICES_FILE.read_bytes())

    def test_the_fingerprint_in_the_repo_is_one_sha256(self):
        self.assertRegex(release.CERT_FILE.read_text(encoding="utf-8"), r"\A[0-9a-f]{64}\n\Z")

    def test_the_production_address_in_the_repo_is_the_live_platform(self):
        # The platform is live since 7 Dec 2026: the file holds its one https address, nothing else.
        self.assertEqual(release.PLATFORM_FILE.read_text(encoding="utf-8"), "https://tv.ownyourtv.com\n")

    def test_the_sdk_version_in_the_repo_is_a_published_one(self):
        # Its publication record states the live ad server and channel --verify --live holds a folder to.
        self.assertRegex(release.tree_sdk_version(), release.SDK_VERSION_FORM)

    def test_the_live_screensaver_switch_in_the_repo(self):
        # On since the commit that first releases the sponsored screensaver (release 148).
        self.assertEqual(release.AD_SCREENSAVER_FILE.read_text(encoding="utf-8"), "true\n")

    def test_the_live_files_in_the_repo_pass_their_own_check(self):
        self.assertEqual(release.live_values(), {"platform": "https://tv.ownyourtv.com",
                                                 "ad_screensaver": True})

    # The command line.

    def run_main(self, tools, *argv, apk=True, publications=True):
        """main() with the test's files; `publications` is what OYTV_SDK_PUBLICATIONS names (True: the test's folder,
        None: the variable is not set)."""
        publications = self.publications if publications is True else publications
        out, err = io.StringIO(), io.StringIO()
        environment = {k: v for k, v in os.environ.items() if k != release.PUBLICATIONS_VARIABLE}
        if publications is not None:
            environment[release.PUBLICATIONS_VARIABLE] = str(publications)
        with mock.patch.object(release.Tools, "find", staticmethod(lambda: tools)), \
                mock.patch.dict("os.environ", environment, clear=True), \
                mock.patch.object(release, "DEFAULT_MAPPING", self.mapping), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            # The defaults were bound when the module loaded: hand the test's files over.
            with mock.patch.object(release.make_release, "__defaults__",
                                   (self.mapping, self.cert, self.live, self.notices, NOTICES, None, None,
                                    self.repo)), \
                    mock.patch.object(release.verify_releases, "__defaults__",
                                      (self.cert, self.live, None, self.repo, self.tree_sdk)):
                status = release.main([*(["--apk", str(self.apk)] if apk else []), "--out", str(self.out), *argv])
        return status, out.getvalue(), err.getvalue()

    def test_the_exit_status_tells_written_from_refused_from_could_not_run(self):
        status, out, _ = self.run_main(FakeTools(), "--no-rebuild")
        self.assertEqual(status, 0)
        self.assertIn("Release 0.1.0 (code 200)", out)
        self.assertIn(PRODUCTION, out)
        self.assertIn(f"signer       {RELEASE_KEY}", out)
        self.assertIn(f"mapping id   {MAP_ID}", out)
        self.assertIn(f"sdk mapping  {SDK_MAP_ID}", out)
        self.assertIn(f"sdk          {PUBLISHED}", out)
        self.assertIn(f"commit       {BUILT_AT}", out)
        self.assertIn(str(Path("mappings") / "ownyourtv-200.txt"), out)
        self.assertIn("ownyourtv-200-sdk.txt", out)

        status, out, err = self.run_main(FakeTools(code=201, test=True), "--no-rebuild")
        self.assertEqual((status, out), (1, ""))
        self.assertIn("REFUSED", err)

        write_apk(self.apk, dexes=PLAIN)
        status, out, err = self.run_main(FakeTools(code=201, test=True, sdk=None, commit=None), "--dev")
        self.assertEqual(status, 0)
        self.assertIn("DEV release", out)
        self.assertNotIn("sdk mapping", out)
        self.assertIn("sdk          (not stamped in this APK)", out)

        write_apk(self.apk, dexes=WITH_SDK)
        status, out, err = self.run_main(FakeTools(code=203), "--dev", "--sdk-mapping", str(self.sdk_mapping))
        self.assertEqual(status, 0, err)
        self.assertIn(f"sdk mapping  {SDK_MAP_ID}", out)
        self.assertIn("ownyourtv-203-sdk.txt", out)
        status, out, err = self.run_main(FakeTools(code=204), "--dev")   # the publications folder's, by default
        self.assertEqual(status, 0, err)
        status, out, err = self.run_main(FakeTools(code=205), "--no-rebuild", "--sdk-mapping", str(self.sdk_mapping))
        self.assertEqual((status, out), (1, ""))
        self.assertIn("--sdk-mapping is for --dev", err)

        status, _, err = self.run_main(FakeTools(code=205), "--no-rebuild", "--mapping",
                                       str(self.base / "elsewhere.txt"))
        self.assertEqual(status, 1)
        self.assertIn("no mapping file", err)

        self.apk.unlink()
        status, _, err = self.run_main(FakeTools(code=205), "--no-rebuild")
        self.assertEqual(status, 2)
        self.assertIn("no such APK", err)

    def test_the_verify_mode_says_one_line_per_record_and_exits_1_on_a_refusal(self):
        self.make(code=200)
        self.make(code=201)
        status, out, _ = self.run_main(FakeTools(code=200), "--verify", "200", apk=False)
        self.assertEqual(status, 0)
        self.assertIn("ownyourtv-200: passes: production release", out)
        self.assertIn("1 checked, 0 refused", out)

        status, out, _ = self.run_main(FakeTools(code=200), "--verify", apk=False)   # 201's APK says 200
        self.assertEqual(status, 1)
        self.assertIn("ownyourtv-201: REFUSED", out)
        self.assertIn("2 checked, 1 refused", out)

        # With --live every record is checked, so each APK answers as itself.
        both = PerApk({200: FakeTools(code=200), 201: FakeTools(code=201)})
        status, out, _ = self.run_main(both, "--verify", "201", "--live", apk=False)
        self.assertEqual((status, "held to today's live values" in out), (0, True), out)
        status, out, _ = self.run_main(both, "--verify", "200", "--live", apk=False)
        self.assertEqual((status, "history" in out, "ownyourtv-201" in out), (0, True, False), out)

    def test_the_publications_folder_is_named_on_the_command_line_or_by_the_variable(self):
        # Neither: a production release and --verify --live are refused before anything is read; --dev and --verify run.
        status, out, err = self.run_main(FakeTools(), publications=None)
        self.assertEqual((status, out), (1, ""))
        self.assertIn("no folder of the SDK's publications is named", err)
        status, out, err = self.run_main(FakeTools(code=201), "--dev", "--sdk-mapping", str(self.sdk_mapping),
                                         publications=None)
        self.assertEqual(status, 0, err)
        status, out, err = self.run_main(FakeTools(code=201), "--verify", apk=False, publications=None)
        self.assertEqual(status, 0, out + err)
        status, out, err = self.run_main(FakeTools(code=201), "--verify", "--live", apk=False, publications=None)
        self.assertEqual((status, out), (1, ""))
        self.assertIn("no folder of the SDK's publications is named", err)
        # The option, with no variable; and the option before the variable.
        status, out, err = self.run_main(FakeTools(code=202), "--no-rebuild", "--sdk-publications",
                                         str(self.publications), publications=None)
        self.assertEqual(status, 0, err)
        status, out, err = self.run_main(FakeTools(code=203), "--no-rebuild", "--sdk-publications",
                                         str(self.publications), publications=self.base / "elsewhere")
        self.assertEqual(status, 0, err)
        status, out, err = self.run_main(FakeTools(code=204), "--no-rebuild", publications=self.base / "elsewhere")
        self.assertEqual(status, 1)
        self.assertIn("no publication record of SDK", err)

    def test_the_verify_mode_cannot_run_without_a_folder_or_records(self):
        status, _, err = self.run_main(FakeTools(), "--verify", apk=False)
        self.assertEqual(status, 2)
        self.assertIn("no such releases folder", err)
        self.out.mkdir()
        status, _, err = self.run_main(FakeTools(), "--verify", apk=False)
        self.assertEqual(status, 2)
        self.assertIn("no release records", err)

    def test_live_goes_with_verify_and_verify_takes_no_apk(self):
        for argv, apk in ((["--live"], False), (["--verify"], True), (["--verify", "--dev"], False),
                          (["--verify", "--mapping", "m.txt"], False), (["--verify", "--sdk-mapping", "m.txt"], False)):
            with self.subTest(argv=argv), self.assertRaises(SystemExit) as raised:
                self.run_main(FakeTools(), *argv, apk=apk)
            self.assertEqual(raised.exception.code, 2)

    # Compared with its rebuild.

    def written(self, code=200):
        return json.loads((self.out / f"ownyourtv-{code}.json").read_text(encoding="utf-8"))

    def test_a_real_release_with_neither_rebuilt_nor_no_rebuild_is_refused(self):
        self.sign()
        status, out, err = self.run_main(FakeTools())
        self.assertEqual((status, out), (1, ""))
        self.assertIn("REFUSED: a production release is compared with its rebuild first", err)
        self.assertIn("tools/release/rebuild.py --apk <the APK>", err)
        self.assertIn("give the unsigned file it writes with --rebuilt", err)
        self.assertIn("give --no-rebuild to make the release without the check", err)
        self.assertFalse(self.out.exists())

    def test_a_release_that_is_the_rebuilt_file_with_a_signature_put_in_says_so(self):
        self.sign()
        status, out, err = self.run_main(FakeTools(), "--rebuilt", str(self.rebuilt))
        self.assertEqual(status, 0, err)
        self.assertIn("\n  rebuilt      yes (the APK is the rebuilt file with the signature put in)\n", out)
        record = self.written()
        self.assertIs(record["rebuilt"], True)
        fields = list(record)
        self.assertEqual(fields[fields.index("dev") + 1], "rebuilt")
        # The signed APK is what is released; the rebuilt file is only compared.
        self.assertEqual((self.out / "ownyourtv-200.apk").read_bytes(), self.apk.read_bytes())
        self.assertEqual(sorted(p.relative_to(self.out).as_posix() for p in self.out.rglob("*") if p.is_file()),
                         [".lock", "mappings/ownyourtv-200-sdk.txt", "mappings/ownyourtv-200.txt",
                          "ownyourtv-200.apk", "ownyourtv-200.json"])

    def test_one_byte_changed_in_a_file_inside_is_refused_and_the_file_is_named(self):
        self.sign()
        changed = SDK_NOTICES.replace(b"MIT", b"MIt")
        self.assertEqual(sum(a != b for a, b in zip(SDK_NOTICES, changed)), 1)
        write_apk(self.rebuilt, sdk_notices=changed)
        for dev in ([], ["--dev"]):
            with self.subTest(dev=dev):
                status, out, err = self.run_main(FakeTools(), *dev, "--rebuilt", str(self.rebuilt))
                self.assertEqual((status, out), (1, ""))
                self.assertIn("REFUSED: the APK is not the rebuilt file with a signature put in", err)
                size = len(SDK_NOTICES)
                self.assertIn(f"\n  assets/oytv-sdk-notices.txt: differs ({size} and {size} bytes)\n", err)
                self.assertNotIn("classes.dex", err)
                self.assertFalse(self.out.exists())

    def test_a_long_list_of_what_differs_is_cut_short(self):
        self.sign()
        with zipfile.ZipFile(self.rebuilt, "a") as archive:
            for number in range(release.DIFFERING_SHOWN + 5):
                archive.writestr(f"assets/more-{number:02}.txt", b"only here")
        self.refused("assets/more-00.txt: only in the second",
                     f"assets/more-{release.DIFFERING_SHOWN - 1:02}.txt: only in the second\n  and 5 more",
                     rebuilt=self.rebuilt)

    def test_the_same_files_packed_in_another_way_are_refused_and_said_so(self):
        self.sign()
        with zipfile.ZipFile(self.rebuilt) as archive:
            files = [(name, archive.read(name)) for name in archive.namelist()]
        with zipfile.ZipFile(self.rebuilt, "w", compression=zipfile.ZIP_STORED) as archive:
            for name, data in files:
                archive.writestr(name, data)
        self.refused("not the rebuilt file with a signature put in", "the files inside are the same",
                     "only their packing differs", rebuilt=self.rebuilt)
        # The signed APK itself in the rebuilt file's place compares nothing: refused, with what --rebuilt takes.
        self.refused("--rebuilt takes the unsigned file", "a signed one never fits", rebuilt=self.apk)

    def test_a_rebuilt_file_that_is_no_apk_is_refused_and_one_that_is_not_there_cannot_run(self):
        self.sign()
        self.rebuilt.write_bytes(b"not a zip at all")
        status, out, err = self.run_main(FakeTools(), "--rebuilt", str(self.rebuilt))
        self.assertEqual((status, out), (1, ""))
        self.assertIn("REFUSED: the APK cannot be compared with the rebuilt file: no zip end record", err)
        self.rebuilt.unlink()
        for missing in (self.rebuilt, self.base):      # nothing there, and a folder
            with self.subTest(missing=missing):
                status, out, err = self.run_main(FakeTools(), "--rebuilt", str(missing))
                self.assertEqual((status, out), (2, ""))
                self.assertIn(f"ERROR: no such rebuilt APK: {missing}", err)
        self.assertFalse(self.out.exists())

    def test_a_release_made_with_no_rebuild_says_so(self):
        status, out, err = self.run_main(FakeTools(), "--no-rebuild")
        self.assertEqual(status, 0, err)
        self.assertIn("\n  rebuilt      no (made without a rebuild check)\n", out)
        self.assertIs(self.written()["rebuilt"], False)

    def test_a_dev_release_needs_neither_and_is_compared_when_a_rebuilt_file_is_given(self):
        self.sign()
        for code, argv, rebuilt in ((200, [], False), (201, ["--no-rebuild"], False),
                                    (202, ["--rebuilt", str(self.rebuilt)], True)):
            with self.subTest(argv=argv):
                status, out, err = self.run_main(FakeTools(code=code), "--dev", *argv)
                self.assertEqual(status, 0, err)
                self.assertIs(self.written(code)["rebuilt"], rebuilt)
                self.assertIn(f"\n  rebuilt      {'yes' if rebuilt else 'no'} (", out)

    def test_rebuilt_and_no_rebuild_exclude_each_other_and_verify_takes_neither(self):
        for argv, words in ((["--rebuilt", "x.apk", "--no-rebuild"], "do not go together"),
                            (["--dev", "--rebuilt", "x.apk", "--no-rebuild"], "do not go together"),
                            (["--verify", "--rebuilt", "x.apk"], "--verify takes no"),
                            (["--verify", "--no-rebuild"], "--verify takes no")):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()) as err:
                with self.assertRaises(SystemExit) as raised:
                    release.main(["--out", str(self.out), *argv])
                self.assertEqual(raised.exception.code, 2)
                self.assertIn(words, err.getvalue())

    def test_the_verify_mode_names_a_real_release_made_without_a_rebuild_check_and_exits_0(self):
        self.sign()
        self.make(code=200)
        self.make(code=201, rebuilt=self.rebuilt)
        both = PerApk({200: FakeTools(code=200), 201: FakeTools(code=201)})
        status, out, err = self.run_main(both, "--verify", apk=False)
        self.assertEqual(status, 0, out + err)
        self.assertEqual(out.splitlines(), ["ownyourtv-200: passes: production release, made without a rebuild check",
                                            "ownyourtv-201: passes: production release", "2 checked, 0 refused"])

    def test_the_two_functions_the_tests_give_their_files_to_by_position_keep_their_defaults(self):
        # run_main puts the test's own files in the place of these defaults, by position: one more would move them.
        self.assertEqual(len(release.make_release.__defaults__), 8)
        self.assertEqual(len(release.verify_releases.__defaults__), 5)
        self.assertEqual(release.make_release.__kwdefaults__, {"rebuilt": None})

    def test_the_tool_runs_as_a_script_from_any_folder(self):
        # It loads the rule beside it by its own place, not by the folder it is run from.
        done = subprocess.run([sys.executable, str(TOOL), "--help"], cwd=self.base, capture_output=True, text=True,
                              encoding="utf-8", timeout=60)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("--rebuilt FILE", done.stdout)
        self.assertIn("--no-rebuild", done.stdout)


class PerApk:
    """The stand-in tools for a releases folder: each APK answers as its own FakeTools."""

    def __init__(self, by_code):
        self.by_code = by_code

    def __getattr__(self, name):
        return lambda apk: getattr(self.by_code[int(Path(apk).stem.split("-")[-1])], name)(apk)


class VerifyTest(ReleaseCase):
    """--verify and --verify --live over a releases folder the tool wrote, with records changed by hand."""

    def setUp(self):
        super().setUp()
        self.tools = {}

    def release_of(self, code, dev=False, sdk_mapping=None, **apk):
        """Make release `code` through the tool, as an APK with these properties would be. A --dev one names the
        test's SDK mapping unless another is given."""
        self.tools[code] = FakeTools(code=code, **apk)
        if dev and sdk_mapping is None:
            sdk_mapping = self.sdk_mapping
        self.make(dev=dev, code=code, sdk_mapping=sdk_mapping, **apk)

    def release_of_sdk(self, code, dev=False, **apk):
        """Make release `code` from an APK that holds the renamed SDK (as every APK from 135 on does): a --dev one
        names the SDK build's mapping, a production one keeps its publication's."""
        write_apk(self.apk, dexes=WITH_SDK)
        self.release_of(code, dev=dev, sdk_mapping=self.sdk_mapping if dev else None, **apk)

    def old_release_of(self, code, dev=False, **apk):
        """Write release `code` (up to 134) as the tool made it before the stamps: an APK built before the renamed
        SDK and the stamps, its mapping kept, a record without the SDK mapping's fields, sdk or commit."""
        self.tools[code] = FakeTools(code=code, **dict(dict(sdk=None, commit=None), **apk))
        path, kept = self.out / f"ownyourtv-{code}.apk", self.out / "mappings" / f"ownyourtv-{code}.txt"
        kept.parent.mkdir(parents=True, exist_ok=True)
        write_apk(path, dexes=PLAIN)
        shutil.copyfile(self.mapping, kept)
        found = release.inspect(path, self.tools[code])
        record = {"app": found["app"], "code": code, "name": found["name"], "min_sdk": found["min_sdk"],
                  "file": path.name, "sha256": release.sha256_of(path), "cert_sha256": found["certificate"],
                  "dev": dev, "settings": {key: found[key] for key in release.SETTINGS},
                  "mapping_id": found["mapping_id"], "mapping_sha256": release.sha256_of(kept)}
        (self.out / f"ownyourtv-{code}.json").write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8")

    def record(self, code):
        return json.loads((self.out / f"ownyourtv-{code}.json").read_text(encoding="utf-8"))

    def rewrite(self, code, change):
        """Change the record of `code` by hand: `change` edits the dict."""
        record = self.record(code)
        change(record)
        (self.out / f"ownyourtv-{code}.json").write_text(json.dumps(record, indent=2) + "\n", encoding="utf-8")

    def verify(self, *codes, live=False):
        verdicts = release.verify_releases(self.out, codes, PerApk(self.tools), live, cert_file=self.cert,
                                           live_files=self.live, publications=self.publications, repo=self.repo,
                                           sdk_version_file=self.tree_sdk)
        return {v.code: v for v in verdicts}

    def assert_passes(self, verdict, *words):
        self.assertFalse(verdict.refused or verdict.error, verdict.line)
        for word in words:
            self.assertIn(word, verdict.line)

    def assert_refused(self, verdict, *words):
        self.assertTrue(verdict.refused, verdict.line)
        for word in words:
            self.assertIn(word, verdict.line)

    # --verify

    def test_a_record_whose_code_or_dev_has_the_wrong_type_is_refused(self):
        # In Python 200.0 == 200 and 1 == True; in a record they are not the same.
        self.release_of(200)
        self.rewrite(200, lambda record: record.update(code=200.0))
        self.assert_refused(self.verify()[200], "not a whole number")
        self.release_of(201)
        self.rewrite(201, lambda record: record.update(dev=1))
        self.assert_refused(self.verify()[201], "dev is not true or false")

    def test_settings_must_match_in_type_as_well_as_value(self):
        self.release_of(200)
        self.rewrite(200, lambda record: record["settings"].update(test=0, cleartext=0, ad_screensaver=0))
        self.assert_refused(self.verify()[200], "is 0, the APK's False")

    def test_a_record_whose_apk_cannot_be_read_gets_its_own_line_and_the_run_goes_on(self):
        class NoSettings(FakeTools):
            def resources(self, apk):
                return 0, "  type string id=10 entryCount=0\n"
        self.release_of(200)
        self.release_of(201)
        self.tools[200] = NoSettings(code=200)
        verdicts = self.verify()
        self.assertTrue(verdicts[200].error, verdicts[200].line)
        self.assertFalse(verdicts[200].refused)
        self.assertIn("ownyourtv-200: ERROR: could not be checked", verdicts[200].line)
        self.assertIn("built-in settings were not found", verdicts[200].line)
        self.assert_passes(verdicts[201])
        # Exit 2 when a record could not be checked and none is refused; 1 as soon as one is refused.
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            self.assertEqual(release.report_verdicts(list(verdicts.values())), 2)
        self.assertIn("2 checked, 0 refused, 1 could not be checked", printed.getvalue())
        refused = release.Verdict(202, "ownyourtv-202: REFUSED: x", True)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(release.report_verdicts([*verdicts.values(), refused]), 1)

    def test_records_that_match_their_apks_pass_and_nothing_is_written(self):
        self.release_of(200)
        self.release_of(201, dev=True, platform=STUB, ad_server=STUB, test=True, cleartext=True)
        before = {p: p.read_bytes() for p in self.out.rglob("*") if p.is_file()}
        verdicts = self.verify()
        self.assertEqual(sorted(verdicts), [200, 201])
        self.assert_passes(verdicts[200], "production release")
        self.assert_passes(verdicts[201], "test release")
        self.assertNotIn("not compared", verdicts[200].line)
        self.assertEqual({p: p.read_bytes() for p in self.out.rglob("*") if p.is_file()}, before)

    def test_only_the_codes_named_are_checked(self):
        self.release_of(200)
        self.release_of(201)
        self.assertEqual(sorted(self.verify(201)), [201])
        self.assert_refused(self.verify(202)[202], "no such record")

    def test_an_apk_replaced_under_its_record_is_refused(self):
        self.release_of(200)
        write_apk(self.out / "ownyourtv-200.apk", notices=NOTICES + b"changed\n")
        self.assert_refused(self.verify()[200], "SHA-256", "replaced")

    def test_a_missing_apk_is_refused(self):
        self.release_of(200)
        (self.out / "ownyourtv-200.apk").unlink()
        self.assert_refused(self.verify()[200], "not in the folder")

    def test_a_record_with_one_field_changed_is_refused(self):
        changes = {
            "app": "com.ownyourtv.launcher.other", "code": 99, "name": "0.1.1", "min_sdk": 28,
            "file": "ownyourtv-99.apk", "sha256": "0" * 64, "cert_sha256": DEBUG_KEY, "mapping_id": OTHER_MAP_ID,
            "mapping_sha256": "0" * 64, "sdk_mapping_id": OTHER_SDK_MAP_ID, "sdk_mapping_sha256": "0" * 64,
            "sdk": "source", "commit": f"commit:{OTHER_COMMIT}",
        }
        settings = {"platform": STUB, "ad_server": STUB, "ad_channel": OTHER_CHANNEL, "ad_screensaver": True,
                    "test": True, "cleartext": True}
        self.release_of(200)
        for key, value in [*changes.items(), *(("settings." + k, v) for k, v in settings.items())]:
            with self.subTest(field=key):
                saved = self.record(200)

                def change(record):
                    if key.startswith("settings."):
                        record["settings"][key.split(".")[1]] = value
                    else:
                        record[key] = value
                self.rewrite(200, change)
                self.assert_refused(self.verify()[200])
                (self.out / "ownyourtv-200.json").write_text(json.dumps(saved), encoding="utf-8")
        self.assert_passes(self.verify()[200])

    def test_an_old_record_with_fewer_fields_passes_and_says_what_was_not_compared(self):
        # Records up to 112 have no cert_sha256; no record before this tool has a channel, a screensaver switch
        # or a mapping id; APKs up to 115 have no screensaver switch at all.
        self.old_release_of(112)
        self.tools[112] = FakeTools(code=112, ad_screensaver=None, sdk=None, commit=None)

        def old_form(record):
            del record["cert_sha256"], record["mapping_id"], record["mapping_sha256"]
            del record["settings"]["ad_channel"], record["settings"]["ad_screensaver"]
        self.rewrite(112, old_form)
        self.assert_passes(self.verify()[112], "cert_sha256", "mapping_id", "mapping_sha256", "ad_channel",
                           "ad_screensaver")
        for stamp in ("sdk", "commit"):    # an APK without stamps has none to compare
            self.assertNotIn(stamp, self.verify()[112].line)

    def test_a_record_below_135_needs_no_stamps(self):
        # The releases up to 134 were made before the stamps: neither their APKs nor their records name them.
        for code, dev in ((118, False), (133, True)):
            with self.subTest(code=code):
                self.old_release_of(code, dev=dev)
                verdict = self.verify(code)[code]
                self.assert_passes(verdict)
                self.assertNotIn("not compared", verdict.line)

    def test_a_record_with_a_stamp_changed_is_refused(self):
        self.release_of(200)
        for field, value in (("sdk", "source"), ("sdk", "published:0.1.1"), ("sdk", f"unverified:{SDK_VERSION}"),
                             ("commit", f"commit:{OTHER_COMMIT}"), ("commit", f"commit:{COMMIT}+changes"),
                             ("commit", "commit:none"), ("sdk", None), ("commit", None)):
            with self.subTest(field=field, value=value):
                saved = self.record(200)
                self.rewrite(200, lambda record: record.update({field: value}))
                self.assert_refused(self.verify()[200], f"record's {field}")
                (self.out / "ownyourtv-200.json").write_text(json.dumps(saved), encoding="utf-8")
        self.assert_passes(self.verify()[200])

    def test_a_stamp_deleted_from_a_record_of_135_or_more_is_refused(self):
        # Taken out of the record, a field's comparison with the APK would be switched off.
        for code, dev in ((200, False), (201, True)):
            self.release_of(code, dev=dev)
            for field, stamp in (("sdk", release.SDK_STAMP), ("commit", release.COMMIT_STAMP)):
                with self.subTest(code=code, field=field):
                    saved = self.record(code)
                    self.rewrite(code, lambda record: record.pop(field))
                    self.assert_refused(self.verify()[code], f"the APK carries {stamp}", f"record has no {field}")
                    (self.out / f"ownyourtv-{code}.json").write_text(json.dumps(saved), encoding="utf-8")
            self.assert_passes(self.verify()[code])

    def test_a_record_naming_a_stamp_its_apk_lacks_is_refused(self):
        self.release_of(200, dev=True, sdk=None, commit=None)
        self.assert_passes(self.verify()[200], "not compared: sdk, commit")
        for field, value in (("sdk", PUBLISHED), ("commit", BUILT_AT)):
            with self.subTest(field=field):
                saved = self.record(200)
                self.rewrite(200, lambda record: record.update({field: value}))
                self.assert_refused(self.verify()[200], f"record's {field}", "None")
                (self.out / "ownyourtv-200.json").write_text(json.dumps(saved), encoding="utf-8")

    def test_a_record_of_an_apk_with_the_sdk_must_name_the_mapping_files(self):
        self.release_of_sdk(200)
        self.assert_passes(self.verify()[200])
        self.assertNotIn("not compared", self.verify()[200].line)
        for field in ("mapping_sha256", "sdk_mapping_id", "sdk_mapping_sha256"):
            with self.subTest(deleted=field):
                saved = self.record(200)
                self.rewrite(200, lambda record: record.pop(field))
                self.assert_refused(self.verify()[200], "holds the renamed SDK", field)
                (self.out / "ownyourtv-200.json").write_text(json.dumps(saved), encoding="utf-8")
        self.assert_passes(self.verify()[200])

    def test_a_changed_sdk_field_is_refused(self):
        self.release_of_sdk(200)
        for field, value in (("sdk_mapping_id", OTHER_SDK_MAP_ID), ("sdk_mapping_sha256", "0" * 64),
                             ("mapping_sha256", "0" * 64)):
            with self.subTest(field=field):
                saved = self.record(200)
                self.rewrite(200, lambda record: record.update({field: value}))
                self.assert_refused(self.verify()[200], field)
                (self.out / "ownyourtv-200.json").write_text(json.dumps(saved), encoding="utf-8")

    def test_a_kept_mapping_file_cut_off_or_gone_is_refused(self):
        for kept, field in (("ownyourtv-200.txt", "mapping_sha256"), ("ownyourtv-200-sdk.txt", "sdk_mapping_sha256")):
            with self.subTest(kept=kept):
                self.release_of_sdk(200)
                path = self.out / "mappings" / kept
                whole = path.read_bytes()
                path.write_bytes(whole[:200])     # the header and its id are still there
                self.assert_refused(self.verify()[200], kept, field, "cut off")
                path.unlink()
                self.assert_refused(self.verify()[200], kept, "not there")
                shutil.rmtree(self.out)

    def test_a_kept_mapping_cut_off_with_its_hash_in_the_record_is_refused(self):
        # The record's hash says which file was kept; the file's own header says whether it is whole.
        for kept, field in (("ownyourtv-200.txt", "mapping_sha256"), ("ownyourtv-200-sdk.txt", "sdk_mapping_sha256")):
            with self.subTest(kept=kept):
                self.release_of_sdk(200)
                path = self.out / "mappings" / kept
                path.write_bytes(path.read_bytes()[:-40])
                self.rewrite(200, lambda record: record.update({field: release.sha256_of(path)}))
                self.assert_refused(self.verify()[200], f"the kept mappings/{kept} is not a whole mapping file",
                                    "cut off")
                shutil.rmtree(self.out)

    def test_a_kept_mapping_of_other_code_with_its_hash_in_the_record_is_refused(self):
        for kept, field, other in (("ownyourtv-200.txt", "mapping_sha256", OTHER_MAP_ID),
                                   ("ownyourtv-200-sdk.txt", "sdk_mapping_sha256", OTHER_SDK_MAP_ID)):
            with self.subTest(kept=kept):
                self.release_of_sdk(200)
                path = self.out / "mappings" / kept
                write_mapping(path, other)
                self.rewrite(200, lambda record: record.update({field: release.sha256_of(path)}))
                self.assert_refused(self.verify()[200], f"the kept mappings/{kept} is of other code", other)
                shutil.rmtree(self.out)

    def test_a_file_that_cannot_be_read_fails_that_release_only(self):
        self.release_of(200)
        self.release_of(201)
        real = release.sha256_of

        def no_permission_for_200s_mapping(path):
            if Path(path).name == "ownyourtv-200.txt":
                raise PermissionError(13, "Permission denied", str(path))
            return real(path)
        with mock.patch.object(release, "sha256_of", no_permission_for_200s_mapping):
            verdicts = self.verify()
        self.assertTrue(verdicts[200].error, verdicts[200].line)
        self.assertIn("ownyourtv-200: ERROR: could not be checked: a file of it cannot be read", verdicts[200].line)
        self.assert_passes(verdicts[201])

    def test_a_record_naming_an_sdk_mapping_the_apk_does_not_carry_is_refused(self):
        self.old_release_of(118)
        self.rewrite(118, lambda record: record.update(sdk_mapping_id=SDK_MAP_ID))
        self.assert_refused(self.verify()[118], "sdk_mapping_id", SDK_MAP_ID)

    def test_a_record_naming_a_setting_the_apk_lacks_is_refused(self):
        self.release_of(200)
        self.tools[200] = FakeTools(code=200, ad_screensaver=None)
        self.assert_refused(self.verify()[200], "names ad_screensaver", "no such setting")

    def test_a_record_with_a_field_the_tool_does_not_know_is_refused(self):
        self.release_of(200)
        self.rewrite(200, lambda record: record.update(signed_by="someone"))
        self.assert_refused(self.verify()[200], "does not know", "signed_by")
        self.release_of(201)
        self.rewrite(201, lambda record: record["settings"].update(extra=1))
        self.assert_refused(self.verify()[201], "does not know", "extra")

    def test_a_record_under_the_community_id_is_refused(self):
        self.release_of(200)
        self.tools[200] = FakeTools(code=200, app="com.ownyourtv.launcher.community")
        self.rewrite(200, lambda record: record.update(app="com.ownyourtv.launcher.community"))
        self.assert_refused(self.verify()[200], "application id is com.ownyourtv.launcher.community")

    def test_the_signer_is_read_from_the_apk_also_when_the_record_names_none(self):
        self.release_of(200)
        self.tools[200] = FakeTools(code=200, certificate=DEBUG_KEY)
        self.rewrite(200, lambda record: record.pop("cert_sha256"))
        self.assert_refused(self.verify()[200], "not signed with the release key")

    def test_a_test_build_whose_record_says_real_is_refused(self):
        for code, apk, word in ((200, {"test": True}, "test flag"), (201, {"cleartext": True}, "cleartext")):
            with self.subTest(apk=apk):
                self.release_of(code, dev=True, **apk)
                self.assert_passes(self.verify(code)[code], "test release")
                self.rewrite(code, lambda record: record.update(dev=False))
                self.assert_refused(self.verify(code)[code], "says production release", word)

    # The record's rebuilt: whether the release was compared with its rebuild.

    def test_a_record_whose_rebuilt_is_not_true_or_false_is_refused(self):
        self.release_of(200)
        path = self.out / "ownyourtv-200.json"
        for value in (0, 1, "true", None, []):
            with self.subTest(value=value):
                self.rewrite(200, lambda record: record.update(rebuilt=value))
                with self.assertRaises(release.Refused) as raised:
                    release.read_record(path)
                self.assertIn("rebuilt is not true or false", str(raised.exception))
                self.assert_refused(self.verify()[200], "rebuilt is not true or false")
        self.rewrite(200, lambda record: record.pop("rebuilt"))
        self.assertNotIn("rebuilt", release.read_record(path))

    def test_the_line_of_a_release_made_before_the_field_is_the_one_it_always_was(self):
        def before_the_field(record):
            record.pop("rebuilt", None)
        self.old_release_of(112)
        self.rewrite(112, lambda record: [record.pop("cert_sha256"), record["settings"].pop("ad_channel")])
        self.old_release_of(118)
        self.release_of(155, dev=True)
        self.release_of(156)
        for code in (155, 156):
            self.rewrite(code, before_the_field)
        self.assertEqual({code: verdict.line for code, verdict in self.verify().items()}, {
            112: "ownyourtv-112: passes: production release (not in its record, not compared: cert_sha256, ad_channel)",
            118: "ownyourtv-118: passes: production release",
            155: "ownyourtv-155: passes: test release",
            156: "ownyourtv-156: passes: production release",
        })
        self.assertEqual(self.verify(156, live=True)[156].line,
                         "ownyourtv-156: passes: production release; held to today's live values and to the published "
                         f"SDK {SDK_VERSION}")

    def test_a_real_release_from_157_on_made_without_a_rebuild_check_is_named_and_passes(self):
        self.release_of(157)
        for rebuilt, line in ((False, "production release, made without a rebuild check"), (True, "production release"),
                              (None, "production release, made without a rebuild check (not in its record, not "
                                     "compared: rebuilt)")):
            with self.subTest(rebuilt=rebuilt):
                if rebuilt is None:
                    self.rewrite(157, lambda record: record.pop("rebuilt"))
                else:
                    self.rewrite(157, lambda record: record.update(rebuilt=rebuilt))
                verdict = self.verify()[157]
                self.assert_passes(verdict)
                self.assertEqual(verdict.line, f"ownyourtv-157: passes: {line}")
                live = self.verify(live=True)[157]
                self.assert_passes(live)
                self.assertEqual(live.line, f"ownyourtv-157: passes: {line}; held to today's live values and to the "
                                            f"published SDK {SDK_VERSION}")
                # The production Platform does not read the field.
                self.assertIsNone(release.platform_refusal(self.out, 157, self.record(157), RELEASE_KEY))

    def test_a_test_release_made_without_a_rebuild_check_is_not_named_as_such(self):
        self.release_of(157, dev=True)
        self.assertIs(self.record(157)["rebuilt"], False)
        self.assertEqual(self.verify()[157].line, "ownyourtv-157: passes: test release")

    def test_verify_does_not_read_the_live_files(self):
        # An old release must not start failing because an address moved later.
        self.release_of(200)
        for live_file in self.live:
            live_file.unlink()
        self.assert_passes(self.verify()[200])

    # --verify --live

    def test_a_real_release_with_todays_values_passes_live(self):
        self.release_of(200)
        self.assert_passes(self.verify(live=True)[200], "held to today's live values")

    def test_a_signed_build_with_no_addresses_whose_record_says_real_is_refused_live(self):
        self.release_of(200, dev=True, platform="", ad_server="", ad_channel="")
        self.rewrite(200, lambda record: record.update(dev=False))
        self.assert_passes(self.verify()[200], "production release")
        self.assert_refused(self.verify(live=True)[200], "platform address is ''")

    def test_a_screensaver_switched_on_against_its_file_is_refused_live(self):
        self.release_of(200, dev=True, ad_screensaver=True)
        self.rewrite(200, lambda record: record.update(dev=False))
        self.assert_passes(self.verify()[200])
        self.assert_refused(self.verify(live=True)[200], "screensaver is on", "says off")

    def test_an_older_real_release_under_a_newer_right_one_is_history(self):
        self.release_of(200, dev=True, ad_server="https://ads.example.org")
        self.rewrite(200, lambda record: record.update(dev=False))
        self.release_of(201)
        verdicts = self.verify(live=True)
        self.assert_passes(verdicts[200], "history")
        self.assert_passes(verdicts[201], "held to today's live values")
        # Held again as soon as the newer one no longer runs on every Android it runs on.
        self.rewrite(201, lambda record: record.update(min_sdk=28))
        self.tools[201] = FakeTools(code=201, min_sdk=28)
        self.assert_refused(self.verify(live=True)[200], "ad server is 'https://ads.example.org'")

    def test_a_newer_release_that_fails_its_check_does_not_make_an_older_one_history(self):
        # The Platform leaves out a release whose file does not match its record and offers the older one, so
        # the older one is held to the live values, also when only its own code is named.
        self.release_of(200)
        self.release_of(201)
        self.rewrite(201, lambda record: record.update(sha256="0" * 64))
        self.tree_takes("0.3.0", ad_server="https://ads.example.net")   # the live ad server moved
        self.assert_refused(self.verify(200, live=True)[200], "ad server is 'https://ads.example.com'")
        verdicts = self.verify(live=True)
        self.assert_refused(verdicts[200], "ad server is 'https://ads.example.com'")
        self.assert_refused(verdicts[201], "SHA-256")
        self.assertEqual(sorted(self.verify(200, live=True)), [200])   # only the named code is printed

    def test_a_newer_release_the_platform_would_leave_out_does_not_make_an_older_one_history(self):
        # Plain --verify lets a record lack cert_sha256 (records up to 112 do; the signer is read from the APK).
        # The production Platform refuses such a record (catalog.ts:53) and offers the older release in its place, so
        # under --live the newer one is refused and the older one is held to today's values.
        self.release_of(200)
        self.release_of(201)
        self.rewrite(201, lambda record: record.pop("cert_sha256"))
        plain = self.verify()
        self.assert_passes(plain[200])
        self.assert_passes(plain[201], "not compared: cert_sha256")
        verdicts = self.verify(live=True)
        self.assert_refused(verdicts[201], "the platform would leave this production release out", "cert_sha256")
        self.assert_passes(verdicts[200], "held to today's live values")
        self.tree_takes("0.3.0", ad_server="https://ads.example.net")   # the live ad server moved
        self.assert_refused(self.verify(200, live=True)[200], "ad server is 'https://ads.example.com'")
        verdicts = self.verify(live=True)
        self.assert_refused(verdicts[200], "ad server is 'https://ads.example.com'")
        self.assert_refused(verdicts[201], "the platform would leave this production release out")

    def test_a_real_release_the_platform_would_leave_out_is_refused_live(self):
        # What a record that plain --verify passes can still lack, by the Platform's own rules (catalog.ts:46-55,
        # :126-190): cert_sha256, a name of 1 to 64 printable characters without a space, an APK of at most 32 MB.
        big = 32 * 1024 * 1024 + 1
        cases = (("no cert_sha256", {}, lambda record: record.pop("cert_sha256"), None, "cert_sha256"),
                 ("a name with a space", {"name": "0.1.0 beta"}, None, None, "name"),
                 ("a name of 65 characters", {"name": "1" * 65}, None, None, "name"),
                 ("an APK over 32 MB", {}, None, big, "larger than 32 MB"))
        for index, (name, apk, change, size, word) in enumerate(cases):
            code = 200 + index
            with self.subTest(name):
                if size is not None:
                    with zipfile.ZipFile(self.apk, "a", compression=zipfile.ZIP_STORED) as archive:
                        archive.writestr("assets/padding", b"\0" * size)
                self.release_of(code, **apk)
                if size is not None:
                    write_apk(self.apk)
                if change is not None:
                    self.rewrite(code, change)
                self.assert_passes(self.verify(code)[code], "production release")
                verdict = self.verify(code, live=True)[code]
                self.assert_refused(verdict, "the platform would leave this production release out", word)
                (self.out / f"ownyourtv-{code}.json").unlink()   # out of the way of the next case
                (self.out / f"ownyourtv-{code}.apk").unlink()

    def test_the_platform_s_rules_are_mirrored_and_made_no_stricter(self):
        self.release_of(200)
        record = self.record(200)
        self.assertIsNone(release.platform_refusal(self.out, 200, record, RELEASE_KEY))
        # JSON has one kind of number: the Platform takes 200.0 for 200 (zod's int()), not true.
        self.assertIsNone(release.platform_refusal(self.out, 200, dict(record, code=200.0), RELEASE_KEY))
        self.assertIsNone(release.platform_refusal(self.out, 200, dict(record, name="!" * 64), RELEASE_KEY))
        for change, word in ((dict(code=True), "code"), (dict(min_sdk=1000), "min_sdk"), (dict(min_sdk=0), "min_sdk"),
                             (dict(sha256="A" * 64), "sha256"), (dict(cert_sha256=RELEASE_KEY.upper()), "cert_sha256"),
                             (dict(dev="false"), "dev"), (dict(app=None), "app"), (dict(file=None), "file"),
                             (dict(code=201), "its code is not the one in its file name"),
                             (dict(file="ownyourtv-201.apk"), "its file must be ownyourtv-200.apk"),
                             (dict(app="com.ownyourtv.launcher.community"), "not a release of"),
                             (dict(dev=True), "a dev release"), (dict(cert_sha256=DEBUG_KEY), "another key"),
                             (dict(sha256="0" * 64), "SHA-256")):
            with self.subTest(change=change):
                self.assertIn(word, release.platform_refusal(self.out, 200, dict(record, **change), RELEASE_KEY))
        (self.out / "ownyourtv-200.apk").write_bytes(b"")
        self.assertIn("is empty", release.platform_refusal(self.out, 200, record, RELEASE_KEY))
        (self.out / "ownyourtv-200.apk").unlink()
        self.assertIn("not in the folder", release.platform_refusal(self.out, 200, record, RELEASE_KEY))
        (self.out / "ownyourtv-200.apk").mkdir()
        self.assertIn("not a plain file", release.platform_refusal(self.out, 200, record, RELEASE_KEY))

    def test_a_newer_test_release_does_not_make_a_real_one_history(self):
        self.release_of(200)
        self.release_of(201, dev=True, platform=STUB, ad_server=STUB, test=True, cleartext=True)
        self.screensaver.write_text("true\n")   # the live switch moved after 200 was made
        verdicts = self.verify(live=True)
        self.assert_refused(verdicts[200], "screensaver is off", "says on")
        self.assert_passes(verdicts[201], "test release", "not held to the live values")

    def test_live_with_a_broken_live_file_refuses_the_release_tvs_get(self):
        self.release_of(200)
        self.platform.write_text("\n")
        self.assert_refused(self.verify(live=True)[200], "release-platform.txt must hold")

    def test_live_holds_a_release_of_an_older_sdk_to_the_ad_server_and_channel_of_the_trees(self):
        # 200 carries an SDK whose record states neither (as every one before 0.2.4); the tree builds with a later one.
        self.release_of(200)
        self.publish(ad_server=None, ad_channel=None)
        self.tree_takes("0.3.0")
        self.assert_passes(self.verify(live=True)[200], "held to today's live values",
                           f"published SDK {SDK_VERSION}")
        self.tree_takes("0.3.0", ad_channel=OTHER_CHANNEL)
        self.assert_refused(self.verify(live=True)[200], f"channel is '{CHANNEL}', not '{OTHER_CHANNEL}'",
                            "the one of SDK 0.3.0")
        self.assert_passes(self.verify()[200])       # plain --verify reads none of it

    def test_live_is_refused_when_the_trees_sdk_states_no_live_ad_server_or_channel(self):
        self.release_of(200)
        for field in ("ad_server", "ad_channel"):
            with self.subTest(field=field):
                self.tree_takes("0.3.0", **{field: None})
                self.assert_refused(self.verify(live=True)[200], "SDK 0.3.0", f"states no {field}")
        (self.publication_record.parent / "sdk-0.3.0.json").unlink()
        self.assert_refused(self.verify(live=True)[200], "no publication record of SDK 0.3.0")

    def test_live_is_refused_when_the_tree_names_no_published_sdk_version(self):
        self.release_of(200)
        for content in ("", "0.3.0-try1\n", "../0.1.0\n"):
            with self.subTest(content=content):
                self.tree_sdk.write_text(content)
                self.assert_refused(self.verify(live=True)[200], "launcher/sdk-version.txt must name")
        self.tree_sdk.unlink()
        self.assert_refused(self.verify(live=True)[200], "launcher/sdk-version.txt must name", "does not exist")

    # --verify --live and the published SDK, from 135 on.

    def test_a_real_release_from_135_on_is_held_to_the_published_sdk_live(self):
        self.release_of(200)
        self.assert_passes(self.verify(live=True)[200], f"held to today's live values and to the published SDK "
                                                         f"{SDK_VERSION}")

    def test_a_real_release_below_135_without_stamps_passes_live_as_before(self):
        # As 118: no stamps, no renamed SDK. Git is not read, and of the publications only the tree's own SDK version's
        # record, for the live ad server and channel.
        self.old_release_of(118)
        self.tree_takes("0.3.0")
        self.publication_record.unlink()
        self.repo = FakeRepo({})
        verdict = self.verify(live=True)[118]
        self.assert_passes(verdict, "production release; held to today's live values")
        self.assertNotIn("published SDK", verdict.line)

    def test_a_stamped_real_release_not_of_the_published_file_is_refused_live(self):
        # Made as a test release, its record then said real: plain --verify cannot tell, --live holds it to the SDK.
        for code, apk, words in ((200, {"sdk": "source"}, ("not published:<version>",)),
                                 (201, {"sdk": f"unverified:{SDK_VERSION}"}, ("without its fingerprint",)),
                                 (202, {"commit": f"commit:{COMMIT}+changes"}, ("tree with changes",)),
                                 (203, {"commit": "commit:none"}, ("no git repository of its own",)),
                                 (204, {"sdk": None, "commit": None}, ("does not say where its ad SDK came from",))):
            with self.subTest(apk=apk):
                self.release_of(code, dev=True, **apk)
                self.rewrite(code, lambda record: record.update(dev=False))
                self.assert_passes(self.verify(code)[code], "production release")
                self.assert_refused(self.verify(code, live=True)[code], *words)
                for suffix in ("json", "apk"):     # out of the way of the next case: it would make this one history
                    (self.out / f"ownyourtv-{code}.{suffix}").unlink()

    def test_a_real_release_whose_publication_record_is_missing_is_refused_live_and_the_others_are_checked(self):
        # 118 (min_sdk 24) is still offered to TVs on Android 7, which 200 (min_sdk 26) does not run on.
        self.old_release_of(118, min_sdk=24)
        self.release_of(200)
        self.tree_takes("0.3.0")
        self.publication_record.unlink()
        verdicts = self.verify(live=True)
        self.assert_refused(verdicts[200], f"no publication record of SDK {SDK_VERSION}")
        self.assert_passes(verdicts[118], "held to today's live values")

    def test_a_repository_that_cannot_be_read_refuses_that_release_live_and_the_others_are_checked(self):
        class NoGit(FakeRepo):
            def knows(self, commit):
                raise release.CannotRun("could not run git: [WinError 2] The system cannot find the file specified")
        self.old_release_of(118, min_sdk=24)
        self.release_of(200)
        self.release_of(201, min_sdk=28)
        self.repo = NoGit(self.repo.files)
        verdicts = self.verify(live=True)
        for code in (200, 201):
            self.assert_refused(verdicts[code], "cannot be held to the published SDK", "could not run git")
        self.assert_passes(verdicts[118], "held to today's live values")

    def test_a_real_release_whose_sdk_changed_after_it_was_made_is_refused_live(self):
        # The publication record moved under it (a record replaced by hand).
        self.release_of(200)
        self.publish(mapping_sha256="0" * 64)
        self.assert_refused(self.verify(live=True)[200], "mapping_sha256")
        self.publish(scratch=True)
        self.assert_refused(self.verify(live=True)[200], "a scratch one")

    def test_live_holds_the_kept_sdk_mapping_to_the_publications(self):
        # The release's own record names the kept file's hash; under --live that file must be the publication's. Here
        # another whole mapping of the same code was kept, and the record rewritten to its hash.
        self.release_of(200)
        kept = self.out / "mappings" / "ownyourtv-200-sdk.txt"
        write_mapping(kept, SDK_MAP_ID, extra_header=["# another build's header"])
        self.rewrite(200, lambda record: record.update(sdk_mapping_sha256=release.sha256_of(kept)))
        self.assert_passes(self.verify()[200])
        self.assert_refused(self.verify(live=True)[200], "ownyourtv-200-sdk.txt is not the one published with SDK",
                            "mapping_sha256")
        # And an SDK built again under the same version: its code's id is not the publication's.
        self.publish(mapping_id=OTHER_SDK_MAP_ID)
        self.assert_refused(self.verify(live=True)[200], f"mapping id {SDK_MAP_ID}", "another build of the SDK")

    def test_a_history_release_from_135_on_is_not_held_to_the_published_sdk(self):
        # A newer production release runs on the same TVs: the older one is offered to none, and is history.
        self.release_of(200)
        self.release_of(201)
        self.publication_record.unlink()
        verdicts = self.verify(live=True)
        self.assert_passes(verdicts[200], "history")
        self.assert_refused(verdicts[201], "no publication record")


class StampsTest(unittest.TestCase):
    """The two stamps as aapt2 prints the manifest."""

    HEAD = ("N: android=http://schemas.android.com/apk/res/android (line=2)\n"
            "  E: manifest (line=2)\n"
            "      E: application (line=77)\n")

    def test_the_stamps_are_read_directly_under_the_application(self):
        dump = (self.HEAD + meta_data("com.ownyourtv.sdk.HOST", "x") + meta_data(release.SDK_STAMP, PUBLISHED)
                + meta_data(release.COMMIT_STAMP, BUILT_AT))
        self.assertEqual(release.stamps_in_manifest(dump), {"sdk": PUBLISHED, "commit": BUILT_AT})
        self.assertEqual(release.stamps_in_manifest(self.HEAD), {"sdk": None, "commit": None})

    def test_a_stamp_inside_another_element_is_not_the_apks(self):
        dump = (self.HEAD + "          E: service (line=200)\n"
                + meta_data(release.SDK_STAMP, PUBLISHED, indent=14) + meta_data(release.COMMIT_STAMP, BUILT_AT, 14)
                + "          E: activity (line=210)\n")
        self.assertEqual(release.stamps_in_manifest(dump), {"sdk": None, "commit": None})
        # And one back under the application after a nested one counts.
        dump += meta_data(release.SDK_STAMP, "source")
        self.assertEqual(release.stamps_in_manifest(dump), {"sdk": "source", "commit": None})

    def test_a_stamp_twice_or_without_a_text_is_refused(self):
        with self.assertRaises(release.Refused) as raised:
            release.stamps_in_manifest(self.HEAD + meta_data(release.SDK_STAMP, PUBLISHED)
                                       + meta_data(release.SDK_STAMP, "source"))
        self.assertIn("2 times", str(raised.exception))
        number = ("          E: meta-data (line=140)\n"
                  f'            A: http://schemas.android.com/apk/res/android:name(0x01010003)="{release.COMMIT_STAMP}"'
                  f' (Raw: "{release.COMMIT_STAMP}")\n'
                  "            A: http://schemas.android.com/apk/res/android:value(0x01010024)=(type 0x10)0x87\n")
        with self.assertRaises(release.Refused) as raised:
            release.stamps_in_manifest(self.HEAD + number)
        self.assertIn("without a text value", str(raised.exception))


@unittest.skipUnless(shutil.which("git"), "git is not installed")
class RepoTest(unittest.TestCase):
    """The tool's own Repo, against a small repository made here with git."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        (self.root / "launcher").mkdir(parents=True)
        (self.root / "launcher" / "release-platform.txt").write_bytes(b"https://platform.example.com\r\n")
        (self.root / "launcher" / "sdk-version.txt").write_bytes(b"0.1.0\n")
        for args in (["init", "-q"], ["-c", "core.autocrlf=false", "add", "-A"],
                     ["-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false",
                      "commit", "-q", "-m", "one"]):
            subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True)
        self.commit = subprocess.run(["git", "-C", str(self.root), "rev-parse", "HEAD"], check=True,
                                     capture_output=True, text=True).stdout.strip()
        self.repo = release.Repo(self.root)

    def test_it_reads_a_commit_and_its_files(self):
        self.assertTrue(self.repo.knows(self.commit))
        self.assertFalse(self.repo.knows("0" * 40))
        self.assertEqual(self.repo.file_at(self.commit, "launcher/sdk-version.txt"), b"0.1.0\n")
        # The bytes as committed, an end of line included.
        self.assertEqual(self.repo.file_at(self.commit, "launcher/release-platform.txt"),
                         b"https://platform.example.com\r\n")
        self.assertIsNone(self.repo.file_at(self.commit, "launcher/gradle/verification-metadata.xml"))

    def test_a_replaced_object_is_not_believed(self):
        git = lambda *args, **kw: subprocess.run(["git", "-C", str(self.root), *args], check=True, capture_output=True,
                                                 **kw).stdout
        committed = git("rev-parse", f"{self.commit}:launcher/sdk-version.txt").decode("ascii").strip()
        other = git("hash-object", "-w", "--stdin", input=b"9.9.9\n").decode("ascii").strip()
        git("replace", committed, other)
        self.assertEqual(git("show", f"{self.commit}:launcher/sdk-version.txt"), b"9.9.9\n", "the replacement is on")
        self.assertEqual(self.repo.file_at(self.commit, "launcher/sdk-version.txt"), b"0.1.0\n")

    def test_a_folder_that_is_not_a_repository_cannot_run(self):
        with tempfile.TemporaryDirectory() as other:
            # A folder inside no repository: git would look upwards, so it is told where to stop.
            with mock.patch.dict("os.environ", {"GIT_CEILING_DIRECTORIES": str(Path(other).parent)}):
                with self.assertRaises(release.CannotRun) as raised:
                    release.Repo(other).knows("0" * 40)
        self.assertIn("is not a git repository", str(raised.exception))


RULE = '<trust group="^(?!com[.]ownyourtv$).*$" regex="true"/>'


class TrustRuleTest(ReleaseCase):
    """At the stamped commit the verification file must check every file of com.ownyourtv and trust nothing more than
    before: three fingerprints that Gradle was told to ignore are not "the right file pinned"."""

    def pin(self, data):
        self.repo.files[COMMIT][release.VERIFICATION_FILE] = data

    def loosened(self, old, new):
        data = verification_xml()
        self.assertEqual(1, data.count(old.encode("utf-8")), old)
        return data.replace(old.encode("utf-8"), new.encode("utf-8"))

    def test_the_form_our_build_writes_passes(self):
        self.assertEqual(self.make()["sdk"], PUBLISHED)

    def test_the_comment_at_the_top_is_free_and_nothing_else_there_is(self):
        line = b'<?xml version="1.0" encoding="UTF-8"?>\n'
        comment = "<!-- what this file is for,\n     in <any> words: \u00e9 -->\n".encode("utf-8")
        data = verification_xml()
        self.assertTrue(data.startswith(line))
        body = data[len(line):]
        self.pin(line + comment + body)
        self.assertEqual(self.make()["sdk"], PUBLISHED)
        shutil.rmtree(self.out)
        for case, changed in {"two comments": line + comment + comment + body,
                              "a doctype": line + b'<!DOCTYPE x [<!ENTITY t "true">]>\n' + body,
                              "a comment that ends early": line + b"<!-- a --> <x/> <!-- b -->\n" + body,
                              "a comment after the end": data + comment,
                              "another encoding": data.replace(b"UTF-8", b"UTF-7", 1),
                              "a byte-order mark": b"\xef\xbb\xbf" + data,
                              "Windows line ends": data.replace(b"\n", b"\r\n")}.items():
            with self.subTest(case):
                self.pin(changed)
                self.refused(f"at commit {COMMIT}", "may not have checked the SDK's file")

    def test_the_launchers_own_file_is_of_that_form_where_it_is_in_the_tree(self):
        # With the fingerprints it holds itself: whether they are the publication's is another test's
        # (tests/test_sdk_verification_file.py, where the record is kept).
        own = ROOT / "launcher" / "gradle" / "verification-metadata.xml"
        if not own.is_file():
            self.skipTest("launcher/gradle/verification-metadata.xml is not in this tree")
        version = (ROOT / release.SDK_VERSION_FILE).read_text(encoding="utf-8").strip()
        data = own.read_bytes()
        files = dict(re.findall(r'<artifact name="([^"]+)">\s*<sha256 value="([0-9a-f]{64})"', data.decode("utf-8")))
        release.check_verification_file(data, COMMIT, version, files, "the record")

    LOOSENED = {
        "our group trusted": (RULE, RULE + '<trust group="com.ownyourtv"/>'),
        "our group alone trusted": (RULE, '<trust group="com.ownyourtv"/>'),
        "everything trusted": (RULE, '<trust group="^.*$" regex="true"/>'),
        "a second trust rule": (RULE, RULE + '<trust group="org.example"/>'),
        "a rule by file name": (RULE, RULE + '<trust file=".*[.]aar" regex="true"/>'),
        "a rule by artifact name": (RULE, RULE + '<trust name="sdk"/>'),
        "the rule narrowed by a file attribute": (RULE, RULE.replace("/>", ' file="x.jar"/>')),
        "the rule narrowed by a version": (RULE, RULE.replace("/>", ' version="1"/>')),
        "the rule with something inside": (RULE, RULE.replace("/>", '><x/></trust>')),
        "no trust rule": (RULE, ""),
        "verify-metadata false": ("<verify-metadata>true", "<verify-metadata>false"),
        "verify-signatures true": ("<verify-signatures>false", "<verify-signatures>true"),
        "a trusted key": ("</trusted-artifacts>", '</trusted-artifacts><trusted-keys><trusted-key id="0123456789ABCDEF"'
                                                  ' group="com.ownyourtv"/></trusted-keys>'),
        "an ignored key": ("</trusted-artifacts>", '</trusted-artifacts><ignored-keys><ignored-key '
                                                   'id="0123456789ABCDEF"/></ignored-keys>'),
        "a key server": ("</trusted-artifacts>", '</trusted-artifacts><key-servers><key-server '
                                                 'uri="https://keys.example.com"/></key-servers>'),
        "a keyring setting": ("</trusted-artifacts>", "</trusted-artifacts><keyring-format>armored</keyring-format>"),
        "verify-metadata twice": ("<verify-signatures>", "<verify-metadata>true</verify-metadata><verify-signatures>"),
        "no trusted-artifacts": ("      <trusted-artifacts>\n         " + RULE + "\n      </trusted-artifacts>\n", ""),
        "another part of the file": ("   <components>", "   <other/>\n   <components>"),
        # Gradle 8.9 reads the next three otherwise than an XML reader does: it switches the check of the
        # descriptions off for the first two, and trusts our group for the third.
        "verify-metadata with spaces": ("<verify-metadata>true<", "<verify-metadata> true <"),
        "verify-metadata with a comment inside": ("<verify-metadata>true<", "<verify-metadata>tr<!--x-->ue<"),
        "a configuration among the components": (
            "   <components>", '   <components><configuration><trusted-artifacts><trust group="com.ownyourtv"/>'
                               "</trusted-artifacts></configuration>"),
    }

    def test_each_loosening_of_the_trust_rule_is_refused(self):
        for case, (old, new) in self.LOOSENED.items():
            with self.subTest(case):
                self.pin(self.loosened(old, new))
                self.refused(f"at commit {COMMIT}", "may not have checked the SDK's file", "trusts nothing more")

    def test_each_loosening_is_refused_under_live_for_a_release_tvs_can_be_offered(self):
        made = PerApk({200: FakeTools()})
        self.make()
        for case in ("our group trusted", "verify-metadata false", "a trusted key", "verify-metadata with spaces",
                     "verify-metadata with a comment inside", "a configuration among the components"):
            with self.subTest(case):
                self.pin(self.loosened(*self.LOOSENED[case]))
                verdict = release.verify_releases(self.out, [], made, True, cert_file=self.cert, live_files=self.live,
                                                  publications=self.publications, repo=self.repo,
                                                  sdk_version_file=self.tree_sdk)[0]
                self.assertTrue(verdict.refused, verdict.line)
                self.assertIn("may not have checked the SDK's file", verdict.line)

    def test_a_fingerprint_not_of_64_hexadecimal_digits_is_refused_also_when_pinned_alike(self):
        name = f"sdk-{SDK_VERSION}.aar"
        for bad in (SDK_FILES[name].upper(), SDK_FILES[name][:63]):
            with self.subTest(bad=bad):
                files = dict(SDK_FILES, **{name: bad})
                self.publish(files=files)
                self.pin(verification_xml(files=files))
                self.refused("not of a real record's form", "files")

    def test_a_file_pinned_twice_is_refused(self):
        name = f"sdk-{SDK_VERSION}.aar"
        wrong_then_right = (f'      <component group="com.ownyourtv" name="sdk" version="{SDK_VERSION}">\n'
                            f'         <artifact name="{name}"><sha256 value="{"0" * 64}"/></artifact>\n')
        data = verification_xml().replace(
            f'      <component group="com.ownyourtv" name="sdk" version="{SDK_VERSION}">\n'.encode("utf-8"),
            wrong_then_right.encode("utf-8"))
        self.assertEqual(2, data.count(f'<artifact name="{name}">'.encode("utf-8")))
        self.pin(data)
        self.refused("may not have checked the SDK's file", "0" * 64)


class TheCheckedCopiesAreKeptTest(ReleaseCase):
    def test_a_real_release_keeps_this_runs_copy_of_the_publications_mapping(self):
        # The publication's mapping replaced right after this run copied it: the run keeps and hashes what it checked.
        checked = self.publication_mapping.read_bytes()
        real = release.snapshot
        tests = self

        def then_replaced(source, copy, what):
            done = real(source, copy, what)
            if Path(source) == tests.publication_mapping:
                write_mapping(tests.publication_mapping, OTHER_SDK_MAP_ID)
            return done
        with mock.patch.object(release, "snapshot", then_replaced):
            made = self.make()
        self.assertNotEqual(self.publication_mapping.read_bytes(), checked, "it was replaced")
        self.assertEqual((self.out / "mappings" / "ownyourtv-200-sdk.txt").read_bytes(), checked)
        self.assertEqual(made["sdk_mapping_sha256"], hashlib.sha256(checked).hexdigest())

    def test_the_comparison_is_of_this_runs_copies_of_the_apk_and_the_rebuilt_file(self):
        # Both are written again right after this run copied them, and no longer fit: what was copied is compared.
        self.sign()
        checked, tests = self.apk.read_bytes(), self

        class BuiltMeanwhile(FakeTools):
            def signers(self, apk):
                write_apk(tests.apk, notices=NOTICES + b"another build")
                tests.rebuilt.write_bytes(b"half a file")
                return super().signers(apk)
        made = release.make_release(self.apk, self.out, False, BuiltMeanwhile(), mapping=self.mapping,
                                    cert_file=self.cert, live_files=self.live, notices_file=self.notices,
                                    notices=NOTICES, publications=self.publications, repo=self.repo,
                                    rebuilt=self.rebuilt)
        self.assertIs(made["rebuilt"], True)
        self.assertEqual((self.out / "ownyourtv-200.apk").read_bytes(), checked)
        self.assertNotEqual(self.apk.read_bytes(), checked, "it was written again")

    def test_the_record_hashes_this_runs_copy_of_the_apk(self):
        made = self.make()
        self.assertEqual(made["sha256"], hashlib.sha256(self.apk.read_bytes()).hexdigest())
        self.assertEqual(made["sha256"], release.sha256_of(self.out / "ownyourtv-200.apk"))


class TwoRunsAtOnceTest(ReleaseCase):
    """A run holds the whole releases folder while it checks its code again and writes; the operating system lets go
    of it when the run ends, however it ends."""

    def make_named(self, name, code=200):
        return self.make(dev=True, name=name, code=code)

    def records(self):
        return sorted(p.name for p in self.out.glob("ownyourtv-*.json"))

    def test_a_run_that_finishes_before_the_other_writes_wins_and_the_other_changes_nothing(self):
        # The same code, and a higher one: a release is never finished after one with a higher code.
        for other_code in (200, 201):
            with self.subTest(other=other_code):
                shutil.rmtree(self.out, ignore_errors=True)
                real, tests, seen = release.keep, self, []

                def other_run_first(*args):
                    if not seen:
                        seen.append("B")        # B's own writing goes straight through
                        tests.make_named("B", other_code)
                    return real(*args)
                with mock.patch.object(release, "keep", other_run_first):
                    with self.assertRaises(release.Refused) as raised:
                        self.make_named("A")
                self.assertIn(f"not above {other_code}", str(raised.exception))
                self.assertIn("another run made it meanwhile", str(raised.exception))
                self.assertEqual(self.records(), [f"ownyourtv-{other_code}.json"])
                record = json.loads((self.out / f"ownyourtv-{other_code}.json").read_text(encoding="utf-8"))
                self.assertEqual(record["name"], "B")
                self.assertEqual(sorted(p.name for p in (self.out / "mappings").iterdir()),
                                 [f"ownyourtv-{other_code}-sdk.txt", f"ownyourtv-{other_code}.txt"])

    def test_a_run_while_the_other_writes_is_refused_whatever_its_code_and_the_first_one_wins(self):
        # At each file of the writing, the record included; 201 would otherwise be finished before 200.
        for at in range(4):
            for other_code in (200, 201):
                with self.subTest(at=at, other=other_code):
                    shutil.rmtree(self.out, ignore_errors=True)
                    real, tests, calls, other = release.write_new, self, [], []

                    def other_run_meanwhile(path, data):
                        calls.append(path.name)
                        if len(calls) == at + 1:
                            with tests.assertRaises(release.Refused) as raised:
                                tests.make_named("B", other_code)
                            other.append(str(raised.exception))
                        return real(path, data)
                    with mock.patch.object(release, "write_new", other_run_meanwhile):
                        made = self.make_named("A")
                    self.assertEqual(4, len(calls), calls)
                    self.assertIn("another run of this tool is writing a release", other[0])
                    self.assertEqual(made["name"], "A")
                    self.assertEqual(self.records(), ["ownyourtv-200.json"])
                    self.assertEqual(release.sha256_of(self.out / "ownyourtv-200.apk"), made["sha256"])
                    self.make_named("B", 201)           # and goes through once the first has ended
                    self.assertEqual(self.records(), ["ownyourtv-200.json", "ownyourtv-201.json"])

    def test_a_killed_run_holds_nothing(self):
        # Another process holds the folder as a run does, is killed, and the next run goes through.
        self.out.mkdir()
        holder = subprocess.Popen(
            [sys.executable, "-c",
             "import importlib.util, pathlib, sys, time\n"
             "spec = importlib.util.spec_from_file_location('release', sys.argv[1])\n"
             "release = importlib.util.module_from_spec(spec)\n"
             "spec.loader.exec_module(release)\n"
             "with release.folder_to_itself(pathlib.Path(sys.argv[2])):\n"
             "    print('held', flush=True)\n"
             "    time.sleep(120)\n", str(ROOT / "tools" / "release" / "release.py"), str(self.out)],
            stdout=subprocess.PIPE)
        try:
            self.assertEqual(holder.stdout.readline().strip(), b"held")
            with self.assertRaises(release.Refused) as raised:
                self.make_named("A")
            self.assertIn("another run of this tool is writing a release", str(raised.exception))
            self.assertEqual(self.records(), [])
        finally:
            holder.kill()
            holder.wait(timeout=60)
            holder.stdout.close()
        # Windows lets go of a killed process's lock a moment after the process is gone.
        for attempt in range(50):
            try:
                self.make_named("A")
                break
            except release.Refused as e:
                self.assertIn("another run of this tool is writing a release", str(e))
                time.sleep(0.1)
        self.assertEqual(self.records(), ["ownyourtv-200.json"])

    def test_the_lock_file_is_empty_stays_and_is_no_part_of_a_release(self):
        self.make_named("A")
        self.assertEqual((self.out / ".lock").read_bytes(), b"")
        verdicts = release.verify_releases(self.out, [], PerApk({200: FakeTools(name="A")}), False,
                                           cert_file=self.cert, live_files=self.live)
        self.assertEqual([(200, False)], [(v.code, v.refused) for v in verdicts], [v.line for v in verdicts])

    def test_a_folder_that_cannot_be_locked_cannot_run_and_nothing_is_written(self):
        (self.out / ".lock").mkdir(parents=True)        # cannot be opened as a file
        with self.assertRaises(release.CannotRun) as raised:
            self.make_named("A")
        self.assertIn("cannot be opened", str(raised.exception))
        self.assertEqual([p for p in self.out.rglob("*") if p.is_file()], [])

    def test_files_left_without_a_record_are_never_written_over(self):
        self.out.mkdir()
        (self.out / "ownyourtv-200.apk").write_bytes(b"left by a run that stopped")
        with self.assertRaises(release.Refused) as raised:
            self.make_named("A")
        self.assertIn("ownyourtv-200.apk of version code 200 are in the folder already, without a record",
                      str(raised.exception))
        self.assertEqual((self.out / "ownyourtv-200.apk").read_bytes(), b"left by a run that stopped")
        self.assertFalse((self.out / "mappings").exists())

    def test_a_file_that_appears_after_the_check_is_still_never_written_over(self):
        # Written by something else between the check and the write: the exclusive create holds.
        real, tests = release.write_new, self

        def appears_first(path, data):
            if path.suffix == ".apk" and not path.exists():
                path.write_bytes(b"written meanwhile")
            return real(path, data)
        with mock.patch.object(release, "write_new", appears_first), self.assertRaises(release.Refused) as raised:
            self.make_named("A")
        self.assertIn("exists already", str(raised.exception))
        self.assertEqual((self.out / "ownyourtv-200.apk").read_bytes(), b"written meanwhile")
        self.assertEqual(self.records(), [])

    def test_a_write_that_fails_takes_back_what_this_run_wrote(self):
        real, calls = release.write_new, []

        def fails_on_the_apk(path, data):
            calls.append(path.name)
            if path.suffix == ".apk":
                raise OSError(28, "No space left on device")
            return real(path, data)
        with mock.patch.object(release, "write_new", fails_on_the_apk), self.assertRaises(OSError):
            self.make_named("A")
        self.assertIn("ownyourtv-200.apk", calls)
        self.assertEqual([p.name for p in self.out.rglob("*") if p.is_file()], [".lock"])
        self.make_named("A")                            # and the next run is not held up by it
        self.assertEqual(self.records(), ["ownyourtv-200.json"])


class AfterTheReviewTest(unittest.TestCase):
    def test_git_is_run_without_replace_objects(self):
        with mock.patch.object(release.subprocess, "run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, b"", b"")
            release.Repo(Path("somewhere")).file_at(COMMIT, "launcher/sdk-version.txt")
        for call in run.call_args_list:
            argv = call.args[0]
            self.assertEqual(argv[:3], ["git", "--no-replace-objects", "--no-optional-locks"])

    def test_a_stamp_is_taken_only_at_the_whole_path_from_the_root(self):
        dump = ("  E: foo (line=1)\n"
                "    E: manifest (line=2)\n"
                "      E: application (line=3)\n"
                + meta_data(release.SDK_STAMP, "published:9.9.9", indent=8))
        self.assertEqual(release.stamps_in_manifest(dump), {"sdk": None, "commit": None})


if __name__ == "__main__":
    unittest.main()

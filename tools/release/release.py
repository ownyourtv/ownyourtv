#!/usr/bin/env python3
"""Turn a built launcher APK into a release: check it, copy it under its number, describe it. Or check the
releases already made, again.

    python tools/release/release.py [--dev] [--apk <file>] [--mapping <file>] [--sdk-mapping <file>]
                                    [--sdk-publications <folder>] [--out <folder>]
                                    [--rebuilt <file> | --no-rebuild]
    python tools/release/release.py --verify [<code> ...] [--live [--sdk-publications <folder>]] [--out <folder>]

Making a release. Without --apk and --mapping it takes launcher/app/build/outputs/apk/release/app-release.apk and
the mapping file the same build wrote, launcher/app/build/outputs/mapping/release/mapping.txt, and writes into
work/releases/ (git-ignored):

    ownyourtv-<code>.apk           the checked APK, unchanged
    ownyourtv-<code>.json          what it is: application id, version code and name, minimum Android, the
                                   file's name and SHA-256, its signer certificate's SHA-256 (cert_sha256, the
                                   one checked against launcher/release-cert.sha256), dev (true for a test
                                   release), rebuilt (true when the APK is the rebuilt file with the signature
                                   put in, false when it was made without that check), the settings built into
                                   it (platform, ad_server, ad_channel, ad_screensaver, test, cleartext),
                                   mapping_id, the id R8 gave its code, and mapping_sha256, the whole mapping
                                   file's SHA-256; when the APK holds the renamed ad SDK, sdk_mapping_id and
                                   sdk_mapping_sha256, the same of the SDK's own mapping file; and sdk and
                                   commit, the two stamps below as the APK carries them (a field is left out
                                   when the APK has no such stamp)
    mappings/ownyourtv-<code>.txt  the build's mapping file, to read a crash report of this release; in a
                                   folder of its own, so that copying ownyourtv-<code>.* never takes it along
    mappings/ownyourtv-<code>-sdk.txt
                                   the ad SDK's mapping file, when the APK holds the renamed SDK: its classes
                                   were renamed by the SDK's own build, so a crash in them is read with both

A production release is compared with its rebuild, so that what a TV installs is what anybody can build from the
release's commit. --rebuilt names the unsigned APK that tools/release/rebuild.py built from that commit, and the APK
must be that file with a signature put in and nothing else changed, byte for byte (tools/release/apkbytes.py holds the
rule). --no-rebuild makes the release without that check, and its record says so. A production release needs exactly one
of the two; a --dev release needs neither, and is compared in the same way when --rebuilt is given.

R8 writes a marker into the code it makes, naming the id of its mapping file and the kind of build: "dex" for the
launcher's own build, which makes the APK's code, and "cf" for a library renamed in its own build, the ad SDK. An
APK carries exactly one launcher id and at most one library id. For a --dev release the SDK's mapping file is
--sdk-mapping, or else the one kept with the SDK version the APK's BUILD_SDK names in the publications folder (below),
mappings/sdk-<version>.txt (a scratch publication's folder holds its own). A production release keeps the one published
with the SDK's version, mappings/sdk-<version>.txt in the publications folder, and nothing else: --sdk-mapping is
refused for it.

The publications folder holds what the SDK's publication keeps of every version it published: records/sdk-<version>.json
and mappings/sdk-<version>.txt. It is not part of this repository: --sdk-publications names it, or else the
environment variable OYTV_SDK_PUBLICATIONS. With neither, a production release and --verify --live are refused.

The two stamps are lines the launcher's build writes into the app's manifest (launcher/app/oytv-stamp.gradle),
read here with aapt2:

    com.ownyourtv.launcher.BUILD_SDK     published:<version>   the published SDK file, its fingerprint checked
                                         unverified:<version>  the published file, its fingerprint not checked
    com.ownyourtv.launcher.BUILD_COMMIT  commit:<40 hex>       the commit the tree was at, nothing changed
                                         commit:<40 hex>+changes   the same, with changes or ignored files
                                         commit:none           no git repository of the tree's own

No release is made below version code 135, --dev or not: the releases up to 134 were made before the stamps.

The JSON file is what the platform takes in, and what a local test server answers the launcher's update call from.
Nothing is uploaded or sent anywhere.

An APK is refused, and nothing is written, when

  * its application id is not com.ownyourtv.launcher, the official one (also with --dev);
  * it does not verify, has more than one signer, or its certificate is not the one in
    launcher/release-cert.sha256 (a build without -PoytvOfficial=true is signed with the debug key);
  * its version code is below 135 (also with --dev), or not above every release already in the folder (the code
    only goes up; a TV refuses an older one and installs the same one again and again);
  * it lacks one of the settings above, or the mapping id R8 writes into its code (an APK from an older tree);
  * its code carries two launcher ids or two library ids (it is not one build's code);
  * the mapping file is missing, names no id or no hash or either twice, is cut off (its body is not the one
    the SHA-256 in its header names), names an id that is not the start of that hash (R8 makes the id from it), or
    its id is not the one in the APK's code (--mapping names the file when the APK is not the build
    folder's own); and the same of the SDK's mapping file when the APK carries a library id (--sdk-mapping);
  * it does not carry the third-party notices: assets/oytv-notices.txt is missing from it or differs from the
    committed launcher/app/src/main/assets/oytv-notices.txt, or that file is not what tools/oytv_notices_asset.py
    writes from launcher/oytv-notices.json (Apache-2.0 and the other licences ask for their text with every copy),
    or the ad SDK's own notices, assets/oytv-sdk-notices.txt, are missing or empty (--verify does not ask for them:
    releases made before the SDK carried its own have that notice inside assets/oytv-notices.txt);
  * it is not the file --rebuilt names with a signature put in, or that file is not an APK (the refusal lists the
    files inside that differ); or, without --dev, neither --rebuilt nor --no-rebuild was given;
  * and, without --dev: it may not be a production release today. The live values are four, each checked itself before
    anything is compared with it. Two are files of one line: launcher/release-platform.txt one https address
    (https://, a host of dot-separated labels, perhaps a port from 1 to 65535, no path) and
    launcher/release-ad-screensaver.txt true or false. The other two, the ad server and the channel, are the ad
    SDK's own: a release build names neither, and the publication record of the SDK version the APK carries states
    them (below), ad_server an address of the same form and ad_channel eight characters of 0-9a-f. The APK must
    have exactly those four, and the test flag and cleartext off. A missing or malformed file, or a record that
    does not state the two (no version before 0.2.4 does), refuses every production release. (A TV whose launcher has an
    empty or wrong platform address never hears of an update again.) And it must carry the published SDK, built
    from a commit as it is:
      - BUILD_SDK is published:<version> and BUILD_COMMIT commit:<40 hex>, nothing after it;
      - the version's publication record, records/sdk-<version>.json in the publications folder, is there,
        readable, not a scratch one, and names the commit it was published from (the record is what binds the file
        to the SDK's source: the SDK's publication makes it from a commit of the SDK's own repository);
      - git knows the stamped commit, and at it launcher/sdk-version.txt names that version and
        launcher/gradle/verification-metadata.xml is, character for character, the one text that pins exactly the
        three fingerprints the record holds and trusts nothing more than every group but com.ownyourtv (below), so
        the build really checked the right file;
      - the APK's library mapping id is the record's mapping_id, and the SDK mapping kept with the release,
        mappings/sdk-<version>.txt in the publications folder, has the record's mapping_sha256 and is whole.
    The repository read is the one this tool belongs to, through git (git show, git rev-parse, git cat-file -e),
    without git's replace objects: what is read is what the commit holds.
    The verification file is compared as text, not read as XML: Gradle's own reader takes
    "<verify-metadata> true </verify-metadata>" for false and a second <configuration> inside <components> for a
    real one, so a file can look right to another reader and still switch the check off. Only the comment at its top
    is free.

--dev is for builds that stay in the company and talk to a local test server. Their stamps are recorded as they
are.

The APK, the mapping files and the rebuilt file are copied into a temporary folder first; only those copies are
checked, compared and hashed, and the release folder gets the copies of the APK and the mapping files, so a build that
runs again meanwhile cannot put other bytes into a release.

Two runs at once. A run holds the whole releases folder while it checks the code once more against every release
there and writes its files, so releases are always finished in the order of their codes; a second run meanwhile is
refused and changes nothing. What holds the folder is the operating system's own lock on the empty file .lock in it,
and the system lets go of it when the run ends, however it ends: a run that is killed leaves nothing to clear. The
file itself stays and is no part of any release. No file of a release is ever written over.

Checking again (--verify). For every release record in the folder, or the codes named, the APK beside it is
read again: it must be there with the record's SHA-256, every field the record has must be what the APK
says, its id must be the official one, its signer the release key, and a record that says it is a production
release (dev false) must not have the test flag or cleartext. The mapping files kept with it must have the
SHA-256 the record names, be whole and carry the APK's ids. A value must match in type as well as in value (false is not 0). --verify compares
the fields a record has, so that the records made before this tool knew a field still verify: a setting the APK
does not have and the record does not name is skipped (releases up to 115 have no screensaver switch; records
up to 112 have no cert_sha256, no record before this tool had a channel or a mapping id, and none before the
renamed SDK a mapping_sha256). A record whose APK carries a library id must have mapping_sha256,
sdk_mapping_id and sdk_mapping_sha256: no APK before the renamed SDK carries one, so a record without them is
never an old one. In the same way a record must name sdk and commit whenever its APK carries those stamps (a production
release from 135 on always does; a test release carries what its tree's build wrote, none for a tree before the
stamps; releases up to 134 have neither), and both are compared with the APK. rebuilt is a field of the record
alone, as dev is: the APK holds nothing to compare it with, and no release is refused for it. A production release from
157 on whose record says false, or does not name it, is printed as made without a rebuild check; the releases up to 156
were made before the field, and nothing is said of them. The live files, the publication records and git are not read:
an old release does not start failing because an address moved later.
Nothing is written. A record whose APK cannot be read gets its own ERROR line and the run goes on to the others.

With --live, before a releases folder is published to production, every production release must also be one the
Platform would serve there: its record must have every field the Platform reads, each of its form (cert_sha256
among them, which plain --verify lets an old record lack), cert_sha256 must be the release key's, and the APK
a plain file of at most 32 MB (OwnYourTV-Platform, server/release/catalog.ts). A production release it would leave
out is refused, and says so. And every production release a TV can still be offered is held to the live values, by
the same check that decides it when a release is made; but the live ad server and channel are here those of the
publication record of the SDK version this tree builds with (launcher/sdk-version.txt), for every release in the
folder, whichever SDK it carries: an older version's record may state none. A production release is history, and only
compared with its APK, when a newer production release that itself passes both checks above runs on every Android it
runs on (the Platform offers a TV the newest release whose min_sdk is at most the TV's, among those it did not leave
out). So with --live every record in the folder is checked, also when codes are named; only the named ones
are printed. Test releases are named as such and not refused: the production Platform leaves them out by itself.
A production release from code 135 on that a TV can still be offered is also held to the published SDK, as when it is
made (the stamps, the publication record, git, and the SDK mapping kept with it); one whose publication record or
repository cannot be read is refused with the reason, and the others are still checked. A production release below 135
(118, say) carries no stamps and is not held to them.

The tool runs apksigner (with a JDK's java) and aapt2 from the Android SDK's build-tools. JAVA_HOME and
ANDROID_HOME say where they are; without them Android Studio's own JDK and the SDK's usual folder are tried.

Exit status: 0 written (or every record checked passes), 1 refused (one record or more), 2 the check could not
run (a tool or a file is missing; with --verify, one record or more could not be checked and none is refused).
"""
import argparse
import contextlib
import hashlib
import importlib.util
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path
from typing import NamedTuple

if os.name == "nt":
    import msvcrt
else:
    import fcntl

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_APK = ROOT / "launcher" / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
DEFAULT_MAPPING = ROOT / "launcher" / "app" / "build" / "outputs" / "mapping" / "release" / "mapping.txt"
DEFAULT_OUT = ROOT / "work" / "releases"
MAPPINGS = "mappings"
CERT_FILE = ROOT / "launcher" / "release-cert.sha256"
PLATFORM_FILE = ROOT / "launcher" / "release-platform.txt"
AD_SCREENSAVER_FILE = ROOT / "launcher" / "release-ad-screensaver.txt"
NOTICES_FILE = ROOT / "launcher" / "app" / "src" / "main" / "assets" / "oytv-notices.txt"
NOTICES_TOOL = ROOT / "tools" / "oytv_notices_asset.py"
NOTICES_IN_APK = "assets/oytv-notices.txt"
# The ad SDK's own notices (the QR encoder's), which it carries into the APK beside the launcher's.
SDK_NOTICES_IN_APK = "assets/oytv-sdk-notices.txt"

# The rule by which the APK is compared with a rebuilt one. Loaded by its path, as the notices tool is, so that it is
# found whichever folder this tool is run from and however it is loaded.
APKBYTES_FILE = ROOT / "tools" / "release" / "apkbytes.py"
_apkbytes_spec = importlib.util.spec_from_file_location("oytv_apkbytes", APKBYTES_FILE)
apkbytes = importlib.util.module_from_spec(_apkbytes_spec)
_apkbytes_spec.loader.exec_module(apkbytes)

# The official build's application id: the only one ever released. A build that is not ours has another.
OFFICIAL_APP = "com.ownyourtv.launcher"

RELEASE_JSON = re.compile(r"ownyourtv-(\d+)\.json")
SIGNER_COUNT = re.compile(r"^Number of signers: (\d+)\s*$", re.M)
SIGNER_DIGEST = re.compile(r"^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})\s*$", re.M)
PACKAGE_LINE = re.compile(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", re.M)
MIN_SDK_LINE = re.compile(r"^(?:minS|s)dkVersion:'(\d+)'", re.M)   # build-tools 35 says minSdkVersion, 34 sdkVersion
CLEARTEXT = re.compile(r"usesCleartextTraffic\([^)]*\)=(\w+)")
DEX_ENTRY = re.compile(r"classes\d*\.dex")
# R8 writes a marker string into the code it makes: ~~R8{"backend":"dex",…,"pg-map-id":"d23f053",…}. The
# backend says which build: "dex" the launcher's own (the APK's code), "cf" a library renamed in its own build (the
# ad SDK, whose marker the launcher's build carries over into the dex file).
R8_MARKER = re.compile(rb'~~R8(\{[^{}]*\})')
LAUNCHER_BACKEND, LIBRARY_BACKEND = "dex", "cf"
# The mapping file's header names the same id, and the SHA-256 of the body below it:
# "# pg_map_id: d23f053", "# pg_map_hash: SHA-256 d23f053…".
MAPPING_ID_LINE = re.compile(r"#\s*pg_map_id:\s*([0-9a-f]+)\s*")
MAPPING_HASH_LINE = re.compile(r"#\s*pg_map_hash:\s*SHA-256\s+([0-9a-f]{64})\s*")
# A live address is an origin: https://, a host of labels joined by single dots (each 1 to 63 letters, digits and
# hyphens, no hyphen at either end), perhaps a port from 1 to 65535 with no leading zero; no path, nothing else.
# launcher/app/oytv-whose-build.gradle holds the same pattern (tests/test_whose_build.py holds the two equal).
LIVE_ADDRESS = re.compile(r"https://[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*(?::(?:[1-9][0-9]{0,3}|[1-5][0-9]{4}|6[0-4][0-9]{3}|65[0-4][0-9]{2}|655[0-2][0-9]|6553[0-5]))?")
ADDRESS_WORDS = "one https address (https://host, no path)"
LIVE_CHANNEL = re.compile(r"[0-9a-f]{8}")   # the form of every channel

# The two stamps the launcher's build writes into the app's manifest (launcher/app/oytv-stamp.gradle), as meta-data
# directly under <application>, by the record's field that holds each.
SDK_STAMP = "com.ownyourtv.launcher.BUILD_SDK"
COMMIT_STAMP = "com.ownyourtv.launcher.BUILD_COMMIT"
STAMPS = {"sdk": SDK_STAMP, "commit": COMMIT_STAMP}
# The releases up to 134 were made before the stamps: none is made below this code, and a production release from it on
# is held to them.
STAMPS_FROM = 135
# The releases up to 156 were made before a release was compared with its rebuild, and their records do not say so: a
# production release from this code on that was made without the check is named as such by --verify.
REBUILT_FROM = 157
# What a production release that is given neither --rebuilt nor --no-rebuild is told.
REBUILD_FIRST = ("a production release is compared with its rebuild first: rebuild it with tools/release/rebuild.py "
                 "--apk <the APK> and give the unsigned file it writes with --rebuilt, or give --no-rebuild to make "
                 "the release without the check, which its record then says")
# How many of the files that differ a refusal lists: an APK of another commit can differ in hundreds.
DIFFERING_SHOWN = 20
# A published version's form, as the SDK's publication names a real version.
SDK_VERSION_FORM = re.compile(r"(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})")
PUBLISHED_STAMP = re.compile(r"published:(" + SDK_VERSION_FORM.pattern + ")")
# Any version the build stamps, a scratch one included (launcher/app/oytv-stamp.gradle's SDK_VERSION): a --dev
# release's SDK mapping is looked up by it.
ANY_SDK_STAMP = re.compile(r"(?:published|unverified):([0-9a-z][0-9a-z.+-]{0,63})")
CLEAN_COMMIT_STAMP = re.compile(r"commit:([0-9a-f]{40})")
CHANGED_COMMIT_STAMP = re.compile(r"commit:[0-9a-f]{40}\+changes")
# The folder where the SDK's publication keeps what it published: records/sdk-<version>.json and
# mappings/sdk-<version>.txt. Not part of this repository: --sdk-publications names it, or this variable.
PUBLICATIONS_VARIABLE = "OYTV_SDK_PUBLICATIONS"
NO_PUBLICATIONS = ("no folder of the SDK's publications is named: give --sdk-publications <folder>, or set "
                   f"{PUBLICATIONS_VARIABLE} to it (the folder that holds records/sdk-<version>.json and "
                   "mappings/sdk-<version>.txt)")
SDK_GROUP, SDK_NAME = "com.ownyourtv", "sdk"
# What a commit holds, by its path in the repository: the version the launcher takes and the fingerprints its build
# checks.
SDK_VERSION_FILE = "launcher/sdk-version.txt"
VERIFICATION_FILE = "launcher/gradle/verification-metadata.xml"
# The version this tree builds with, as the file stands: its publication record states the live ad server and channel
# that --verify --live holds a releases folder to.
TREE_SDK_VERSION_FILE = ROOT / SDK_VERSION_FILE
# The verification file as a production release's commit holds it, whole: check the descriptions, no signatures in place
# of fingerprints, trust every group but com.ownyourtv, and pin the one SDK version's three files. Before it come the
# XML line and at most one comment, whose words are free.
VERIFICATION_HEAD = re.compile(r'<\?xml version="1\.0" encoding="UTF-8"\?>\n(?:<!--(?:(?!--).)*-->\n)?', re.S)
VERIFICATION_FORM = """\
<verification-metadata xmlns="https://schema.gradle.org/dependency-verification" \
xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" \
xsi:schemaLocation="https://schema.gradle.org/dependency-verification \
https://schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd">
   <configuration>
      <verify-metadata>true</verify-metadata>
      <verify-signatures>false</verify-signatures>
      <trusted-artifacts>
         <trust group="^(?!com[.]ownyourtv$).*$" regex="true"/>
      </trusted-artifacts>
   </configuration>
   <components>
      <component group="com.ownyourtv" name="sdk" version="{version}">
         <artifact name="sdk-{version}.aar">
            <sha256 value="{aar}" origin="our own published file"/>
         </artifact>
         <artifact name="sdk-{version}.module">
            <sha256 value="{module}" origin="our own published file"/>
         </artifact>
         <artifact name="sdk-{version}.pom">
            <sha256 value="{pom}" origin="our own published file"/>
         </artifact>
      </component>
   </components>
</verification-metadata>
"""
GIT_ID = re.compile(r"[0-9a-f]{40}")
SHA256_FORM = re.compile(r"[0-9a-f]{64}")
# aapt2 dump xmltree: "  E: meta-data (line=140)", then its attributes one level deeper, "A: ...:name(0x01010003)=
# "com.ownyourtv.sdk.HOST" (Raw: ...)".
XML_ELEMENT = re.compile(r"(\s*)E: (\S+)")
XML_NAME = re.compile(r'\s*A: http://schemas\.android\.com/apk/res/android:name\([^)]*\)="([^"]*)"')
XML_VALUE = re.compile(r'\s*A: http://schemas\.android\.com/apk/res/android:value\([^)]*\)=(?:"([^"]*)")?')


class LiveFiles(NamedTuple):
    """The two files that hold what a production release must carry today, one line each. The ad server and the channel
    are the SDK's own (`live_ad_values`)."""
    platform: Path
    ad_screensaver: Path


LIVE_FILES = LiveFiles(PLATFORM_FILE, AD_SCREENSAVER_FILE)

# The settings a record names, as `inspect` calls them. The first three are in every APK ever released;
# ad_channel, ad_screensaver and the mapping id are not in some older ones.
SETTINGS = ("platform", "ad_server", "ad_channel", "ad_screensaver", "test", "cleartext")


class Refused(Exception):
    """The APK is not a release. The message says why, in words for the person at the keyboard."""


class CannotRun(Exception):
    """The check itself could not be made: a tool or a file is not there."""


class Tools:
    """Where java, apksigner and aapt2 are, and the one way they are run."""

    def __init__(self, java, apksigner_jar, aapt2):
        self.java, self.apksigner_jar, self.aapt2 = str(java), str(apksigner_jar), str(aapt2)

    @staticmethod
    def find(env=os.environ):
        java = _find_java(env)
        build_tools = _find_build_tools(env)
        if java is None:
            raise CannotRun("no java found: set JAVA_HOME to a JDK 17 or newer (Android Studio ships one in jbr)")
        if build_tools is None:
            raise CannotRun("no Android build-tools with aapt2 and apksigner found: set ANDROID_HOME to the SDK")
        return Tools(java, build_tools / "lib" / "apksigner.jar", _exe(build_tools / "aapt2"))

    def signers(self, apk):
        return self._run([self.java, "-jar", self.apksigner_jar, "verify", "--verbose", "--print-certs", str(apk)])

    def badging(self, apk):
        return self._run([self.aapt2, "dump", "badging", str(apk)])

    def resources(self, apk):
        return self._run([self.aapt2, "dump", "resources", str(apk)])

    def manifest(self, apk):
        return self._run([self.aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)])

    @staticmethod
    def _run(argv):
        """(exit status, standard output). The tools' warnings on standard error are not part of the answer."""
        try:
            done = subprocess.run(argv, capture_output=True, text=True, encoding="utf-8", errors="replace",
                                  timeout=120)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise CannotRun(f"could not run {Path(argv[0]).name}: {e}") from e
        return done.returncode, done.stdout


class Repo:
    """The git repository this tool belongs to: which commits it knows and what a commit holds. The one way the tool
    reads it; tests hand in their own. Git is asked without the locks other sessions in the repository wait for."""

    def __init__(self, root=ROOT):
        self.root = Path(root)

    def knows(self, commit):
        """True when `commit` (40 hexadecimal digits) is a commit of the repository. CannotRun when the folder is
        not a git repository at all, or git cannot be run."""
        status, _ = self._git("rev-parse", "--verify", "--quiet", f"{commit}^{{commit}}")
        if status == 0:
            return True
        status, _ = self._git("rev-parse", "--git-dir")
        if status != 0:
            raise CannotRun(f"{self.root} is not a git repository, so the commit an APK was built from cannot be "
                            "read: run the tool in a clone of the launcher's repository")
        return False

    def file_at(self, commit, path):
        """The bytes of the file at `path` in `commit`, exactly as committed; None when the commit has no such file."""
        status, _ = self._git("cat-file", "-e", f"{commit}:{path}")
        if status != 0:
            return None
        status, data = self._git("show", f"{commit}:{path}")
        if status != 0:
            raise CannotRun(f"git show {commit}:{path} failed")
        return data

    def _git(self, *args):
        """(exit status, standard output as bytes) of git in the repository. Git's replace objects are not honoured:
        what is read is what the commit holds, as the build saw it, never a replacement a clone was given."""
        try:
            done = subprocess.run(["git", "--no-replace-objects", "--no-optional-locks", "-C", str(self.root), *args],
                                  capture_output=True, timeout=60)
        except (OSError, subprocess.TimeoutExpired) as e:
            raise CannotRun(f"could not run git: {e}") from e
        return done.returncode, done.stdout


def _exe(path):
    windows = path.with_suffix(".exe")
    return windows if windows.is_file() else path


def _find_java(env):
    homes = [env.get("JAVA_HOME")]
    studio = Path(env.get("ProgramFiles", r"C:\Program Files")) / "Android"
    if studio.is_dir():
        homes += [str(d / "jbr") for d in sorted(studio.iterdir())]
    for home in filter(None, homes):
        java = _exe(Path(home) / "bin" / "java")
        if java.is_file():
            return java
    on_path = shutil.which("java")
    return Path(on_path) if on_path else None


def _find_build_tools(env):
    sdks = [env.get("ANDROID_HOME"), env.get("ANDROID_SDK_ROOT")]
    if env.get("LOCALAPPDATA"):
        sdks.append(str(Path(env["LOCALAPPDATA"]) / "Android" / "Sdk"))
    sdks += [str(Path.home() / "Android" / "Sdk"), str(Path.home() / "Library" / "Android" / "sdk")]
    for sdk in filter(None, sdks):
        folder = Path(sdk) / "build-tools"
        if not folder.is_dir():
            continue
        usable = [d for d in folder.iterdir()
                  if _exe(d / "aapt2").is_file() and (d / "lib" / "apksigner.jar").is_file()]
        if usable:
            return max(usable, key=lambda d: [int(n) if n.isdigit() else 0 for n in re.split(r"[.-]", d.name)])
    return None


def resource_value(dump, kind, name):
    """The value `aapt2 dump resources` prints under `resource 0x… <kind>/<name>`, or None when it is not there."""
    lines = dump.splitlines()
    wanted = re.compile(r"\s*resource 0x[0-9a-f]+ " + re.escape(f"{kind}/{name}") + r"\s*$")
    for i, line in enumerate(lines[:-1]):
        if wanted.match(line):
            value = re.match(r'\s*\([^)]*\)\s*(.*?)\s*$', lines[i + 1])
            if value is None:
                return None
            text = value.group(1)
            return text[1:-1] if len(text) >= 2 and text[0] == text[-1] == '"' else text
    return None


def mapping_ids_in_apk(apk):
    """(launcher id, library id): the mapping ids R8 wrote into the APK's code, each None when no marker of its
    kind is there. Every classes*.dex at the top of the zip is read (they are deflated inside it), and every R8
    marker in each. A dex file without a marker beside one with it is accepted on purpose: the APK is signed by our
    key and its code is still named by its ids. Two different ids of one kind, across all the dex files, refuse the
    APK: it is not one build's code. A marker of a kind this tool does not know refuses it too."""
    try:
        with zipfile.ZipFile(apk) as archive:
            markers = [m.group(1) for name in archive.namelist() if DEX_ENTRY.fullmatch(name)
                       for m in R8_MARKER.finditer(archive.read(name))]
    except zipfile.BadZipFile:
        raise Refused("the APK is not a zip archive") from None
    ids = {LAUNCHER_BACKEND: set(), LIBRARY_BACKEND: set()}
    for marker in markers:
        try:
            fields = json.loads(marker.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            raise Refused("the APK's code carries an R8 marker that is not readable") from None
        map_id = fields.get("pg-map-id")
        if map_id is None:
            continue
        if fields.get("backend") not in ids or not isinstance(map_id, str) or not re.fullmatch(r"[0-9a-f]+", map_id):
            raise Refused(f"the APK's code carries an R8 marker of a kind this tool does not know "
                          f"(backend {fields.get('backend')!a}, id {map_id!a})")
        ids[fields["backend"]].add(map_id)
    if len(ids[LAUNCHER_BACKEND]) > 1:
        raise Refused(f"the APK's code carries more than one mapping id ({', '.join(sorted(ids[LAUNCHER_BACKEND]))}): "
                      "it is not one build's")
    if len(ids[LIBRARY_BACKEND]) > 1:
        raise Refused(f"the APK's code carries more than one library's mapping id "
                      f"({', '.join(sorted(ids[LIBRARY_BACKEND]))}): it is not one build's")
    return next(iter(ids[LAUNCHER_BACKEND]), None), next(iter(ids[LIBRARY_BACKEND]), None)


def mapping_id_in_file(mapping, option="--mapping", shown=None):
    """The id the mapping file's header names, once the file is whole. Refused when the file is not there, names
    no id or no hash or either twice, names an id that is not the start of the hash (R8 makes the id from it), or
    is cut off (its body is not the one the SHA-256 in its header names); CannotRun when it is there and cannot be
    read (a folder, no permission). `option` is how the command line names the file, `shown` how messages name it
    (the file given, when `mapping` is this run's copy of it)."""
    shown = mapping if shown is None else shown
    try:
        data = Path(mapping).read_bytes()
    except FileNotFoundError:
        raise Refused(f"there is no mapping file at {shown}: the release build writes it beside its APK; "
                      f"name another with {option}") from None
    except OSError as e:
        raise CannotRun(f"the mapping file {shown} cannot be read ({e.strerror or e}): name the file itself "
                        f"with {option}") from None
    mapping = shown
    lines = data.splitlines(keepends=True)
    header = 0
    while header < len(lines) and lines[header].startswith(b"#"):
        header += 1
    head = [line.decode("utf-8", errors="replace").rstrip("\r\n") for line in lines[:header]]
    ids = [m.group(1) for m in map(MAPPING_ID_LINE.fullmatch, head) if m]
    if not ids:
        raise Refused(f"the mapping file {mapping} names no id (no '# pg_map_id:' line in its header)")
    hashes = [m.group(1) for m in map(MAPPING_HASH_LINE.fullmatch, head) if m]
    if not hashes:
        raise Refused(f"the mapping file {mapping} names no hash (no '# pg_map_hash:' line in its header), so it "
                      "cannot be shown whole")
    if len(ids) > 1 or len(hashes) > 1:
        raise Refused(f"the mapping file {mapping} names {len(ids)} ids and {len(hashes)} hashes in its header: "
                      "R8 writes one of each")
    if hashlib.sha256(b"".join(lines[header:])).hexdigest() != hashes[0]:
        raise Refused(f"the mapping file {mapping} is cut off or changed: its body is not the one the hash in its "
                      "header names")
    # R8 (8.5.35, which the plugin pins) makes the id from the hash: its first seven digits.
    if not hashes[0].startswith(ids[0]):
        raise Refused(f"the mapping file {mapping} names the id {ids[0]}, which is not the start of its hash: the "
                      "header was edited")
    return ids[0]


def stamps_in_manifest(dump):
    """{"sdk": value, "commit": value}: the two stamps among the meta-data elements directly under <application> in
    `aapt2 dump xmltree` of the manifest, each None when the APK has no such line (it was built before them). Refused
    when a stamp is there twice or has no text value."""
    elements, path = [], []
    for line in dump.splitlines():
        element = XML_ELEMENT.match(line)
        if element:
            indent = len(element.group(1))
            while path and path[-1][0] >= indent:
                path.pop()
            path.append((indent, element.group(2)))
            elements.append({"path": [tag for _, tag in path], "name": None, "value": None})
            continue
        if not elements:
            continue
        # An attribute line belongs to the element printed last: aapt2 prints them before the element's children.
        name, value = XML_NAME.match(line), XML_VALUE.match(line)
        if name:
            elements[-1]["name"] = name.group(1)
        elif value:
            elements[-1]["value"] = value.group(1)
    stamps = {field: None for field in STAMPS}
    for field, stamp in STAMPS.items():
        # The whole path from the root: <manifest><application><meta-data>, nothing above or between.
        found = [e for e in elements if e["path"] == ["manifest", "application", "meta-data"] and e["name"] == stamp]
        if len(found) > 1:
            raise Refused(f"the APK's manifest names {stamp} {len(found)} times: its build writes it once")
        if found:
            if found[0]["value"] is None:
                raise Refused(f"the APK's manifest has {stamp} without a text value")
            stamps[field] = found[0]["value"]
    return stamps


def inspect(apk, tools):
    """What the APK is: who signed it, which version, the settings it was built with, the mapping ids of its
    code (the launcher's, and the renamed SDK's) and its two stamps. A setting an older APK does not have, a missing
    mapping id and a missing stamp are None."""
    status, out = tools.signers(apk)
    if status != 0:
        raise Refused("the APK does not verify (apksigner): it is not signed, or it was changed after signing")
    count, digest = SIGNER_COUNT.search(out), SIGNER_DIGEST.search(out)
    if count is None or digest is None:
        raise CannotRun("apksigner's answer was not understood (no signer line)")
    if count.group(1) != "1":
        raise Refused(f"the APK has {count.group(1)} signers; a release has exactly one")

    status, out = tools.badging(apk)
    package, min_sdk = PACKAGE_LINE.search(out), MIN_SDK_LINE.search(out)
    if status != 0 or package is None or min_sdk is None:
        raise CannotRun("aapt2 could not read the APK's package line")

    status, resources = tools.resources(apk)
    if status != 0:
        raise CannotRun("aapt2 could not read the APK's resources")
    platform = resource_value(resources, "string", "oytv_platform")
    ad_server = resource_value(resources, "string", "oytv_ad_server")
    test = resource_value(resources, "bool", "oytv_ad_test")
    if platform is None or ad_server is None or test not in ("true", "false"):
        raise CannotRun("the APK's built-in settings were not found (oytv_platform, oytv_ad_server, oytv_ad_test)")
    channel = resource_value(resources, "string", "oytv_ad_channel")
    screensaver = resource_value(resources, "bool", "oytv_ad_screensaver")
    if screensaver not in (None, "true", "false"):
        raise CannotRun(f"the APK's oytv_ad_screensaver is '{screensaver}', not true or false")

    status, manifest = tools.manifest(apk)
    cleartext = CLEARTEXT.search(manifest)
    if status != 0:
        raise CannotRun("aapt2 could not read the APK's manifest")
    stamps = stamps_in_manifest(manifest)
    launcher_id, library_id = mapping_ids_in_apk(apk)

    return {
        "certificate": digest.group(1),
        "app": package.group(1),
        "code": int(package.group(2)),
        "name": package.group(3),
        "min_sdk": int(min_sdk.group(1)),
        "platform": platform,
        "ad_server": ad_server,
        "ad_channel": channel,
        "ad_screensaver": None if screensaver is None else screensaver == "true",
        "test": test == "true",
        # Android's own default for an app that targets API 28 or newer is "no cleartext".
        "cleartext": cleartext is not None and cleartext.group(1) == "true",
        "mapping_id": launcher_id,
        "sdk_mapping_id": library_id,
        "sdk": stamps["sdk"],
        "commit": stamps["commit"],
    }


def one_line(path):
    """The file's one line, or None when the file is not there."""
    try:
        return path.read_text(encoding="utf-8").strip()
    except FileNotFoundError:
        return None


def highest_code(out):
    codes = [int(m.group(1)) for m in map(RELEASE_JSON.fullmatch, (p.name for p in out.glob("ownyourtv-*.json"))) if m]
    return max(codes, default=None)


def check_official(found, expected_certificate):
    """Raise Refused unless the APK is the official application, signed with the release key."""
    if expected_certificate is None:
        raise CannotRun("launcher/release-cert.sha256 is missing: there is no release key to compare with")
    if found["app"] != OFFICIAL_APP:
        raise Refused(f"the APK's application id is {found['app']}, not {OFFICIAL_APP}: only the official build "
                      "is ever released")
    if found["certificate"] != expected_certificate.lower():
        raise Refused("the APK is not signed with the release key (its certificate is "
                      f"{found['certificate']}). A build without -PoytvOfficial=true is signed with the debug key.")


def live_values(files=LIVE_FILES):
    """What a production release must carry today, from the two live files, each checked itself first. Refused when
    one is missing or not of its form: an empty or broken file would otherwise agree with an APK built from it."""
    return {
        "platform": _live_line(files.platform, "platform address", LIVE_ADDRESS.fullmatch, ADDRESS_WORDS),
        "ad_screensaver": _live_line(files.ad_screensaver, "screensaver switch", lambda line: line in ("true", "false"),
                                     "true or false") == "true",
    }


def _live_line(path, what, fits, form):
    """The live file's one line, once it is there and of its form."""
    line = one_line(path)
    name = f"launcher/{Path(path).name}"
    if line is None:
        raise Refused(f"{name} does not exist, so there is no live {what} to check against: only --dev "
                      "releases can be made until there is one")
    if not fits(line):
        # Shown escaped: a byte-order mark or another unseen character is what is wrong, and must print anywhere.
        raise Refused(f"{name} must hold {form}, and holds {line!a}")
    return line


def live_ad_values(publications, version):
    """({"ad_server": ..., "ad_channel": ...}, how messages name the record): the live ad server and channel, as the
    publication record of the SDK `version` states them. Refused when there is no such record, or it states one of
    them not at all (no version before 0.2.4 does) or not in its form."""
    record, record_shown = publication_record(publications, version)
    values = {}
    for field, fits, form in (("ad_server", LIVE_ADDRESS.fullmatch, ADDRESS_WORDS),
                              ("ad_channel", LIVE_CHANNEL.fullmatch, "eight characters of 0-9a-f")):
        if field not in record:
            raise Refused(f"the publication record of SDK {version} ({record_shown}) states no {field}: the live ad "
                          "server and channel are the SDK's own, stated from 0.2.4 on, and a production release is "
                          "held to them; take a version whose record states them")
        value = record[field]
        if not isinstance(value, str) or not fits(value):
            raise Refused(f"the publication record of SDK {version} ({record_shown}): its {field} must be {form}, and "
                          f"is {value!a}")
        values[field] = value
    return values, record_shown


def tree_sdk_version(version_file=TREE_SDK_VERSION_FILE):
    """The published SDK version this tree builds with. Refused when its file names none."""
    line = one_line(Path(version_file))
    if line is None or not SDK_VERSION_FORM.fullmatch(line):
        holds = "does not exist" if line is None else f"holds {line!a}"
        raise Refused(f"{SDK_VERSION_FILE} must name the published SDK version this tree builds with, and {holds}: "
                      "without it there is no live ad server and channel to check against")
    return line


def check_real_release_today(found, live_files=LIVE_FILES, sdk_mapping=None, publications=None, repo=None,
                             sdk_mapping_shown=None, live_sdk=None):
    """Raise Refused unless an APK that `inspect` describes this way may be a production release today: the live
    platform, ad server and channel, the screensaver switch as its file says, the test flag and cleartext off; and
    from code 135 on the published SDK, as `check_published_sdk` says, with `sdk_mapping` the SDK mapping file kept
    (or to be kept) with the release. The one place this is decided, for a release being made and for --verify
    --live. `publications` is the publications folder (None: not named, which refuses). `live_sdk` is the SDK version
    whose publication record states the live ad server and channel; None: the one the APK carries. Returns the
    SDK's publication record, None below 135."""
    live = live_values(live_files)
    if found["test"]:
        raise Refused("the APK was built with the test flag (-PoytvAdTest=true); only --dev releases may be")
    if found["cleartext"]:
        raise Refused("the APK allows cleartext (-PoytvAllowCleartext=true); only --dev releases may")
    if found["platform"] != live["platform"]:
        raise Refused(f"the APK's platform address is '{found['platform']}', not '{live['platform']}' "
                      "(launcher/release-platform.txt): a TV with this build would never hear of an update")
    if found["ad_screensaver"] != live["ad_screensaver"]:
        raise Refused(f"the APK's sponsored screensaver is {switch(found['ad_screensaver'])}, and "
                      f"launcher/release-ad-screensaver.txt says {switch(live['ad_screensaver'])}")
    published = None
    if found["code"] >= STAMPS_FROM:
        published = check_published_sdk(found, sdk_mapping, publications, Repo() if repo is None else repo,
                                        sdk_mapping_shown)
    version = stamped_version(found) if live_sdk is None else live_sdk
    if version is None:
        raise Refused("the APK does not say which published SDK it carries, so there is no live ad server and "
                      "channel to check against")
    ads, record_shown = live_ad_values(publications, version)
    if found["ad_server"] != ads["ad_server"]:
        raise Refused(f"the APK's ad server is '{found['ad_server']}', not '{ads['ad_server']}', the one of SDK "
                      f"{version} ({record_shown}): a TV with this build would show no ad")
    if found["ad_channel"] != ads["ad_channel"]:
        raise Refused(f"the APK's channel is '{shown(found['ad_channel'])}', not '{ads['ad_channel']}', the one of SDK "
                      f"{version} ({record_shown}): a TV with this build would show no ad")
    return published


def stamped_version(found):
    """The SDK version the APK's BUILD_SDK says it took, published and checked; None for any other stamp."""
    published = PUBLISHED_STAMP.fullmatch(found["sdk"] or "")
    return published.group(1) if published else None


def publication_mapping(publications, version):
    """The SDK mapping file the SDK's publication kept with `version` in the publications folder."""
    return Path(publications) / "mappings" / f"sdk-{version}.txt"


def check_published_sdk(found, sdk_mapping, publications, repo, sdk_mapping_shown=None):
    """Raise Refused unless the APK, a production release, took the published SDK file with its fingerprint checked, was
    built from a commit with nothing changed, and at that commit pinned exactly the published file its publication
    record names; and unless `sdk_mapping` is the mapping published with that file. Returns the publication
    record."""
    sdk, commit = found["sdk"], found["commit"]
    if sdk is None:
        raise Refused(f"the APK does not say where its ad SDK came from (no {SDK_STAMP} in its manifest): it was "
                      "built from a tree before the stamps; build it again from this one")
    version = stamped_version(found)
    if version is None:
        if sdk.startswith("unverified:"):
            raise Refused(f"the APK took the ad SDK's file without its fingerprint being checked (BUILD_SDK says "
                          f"{sdk}): build it again with Gradle's dependency verification strict, and without "
                          "--write-verification-metadata or --export-keys")
        raise Refused(f"the APK's {SDK_STAMP} is {sdk!a}, not published:<version>")
    if commit is None:
        raise Refused(f"the APK does not say which commit built it (no {COMMIT_STAMP} in its manifest): it was "
                      "built from a tree before the stamps; build it again from this one")
    clean = CLEAN_COMMIT_STAMP.fullmatch(commit)
    if clean is None:
        if CHANGED_COMMIT_STAMP.fullmatch(commit):
            raise Refused(f"the APK was built from a tree with changes (BUILD_COMMIT says {commit}): something was "
                          "not committed, or git ignores a file under a module's source folder; a production release "
                          "is built from a commit as it is")
        if commit == "commit:none":
            raise Refused("the APK's build found no git repository of its own (BUILD_COMMIT says commit:none): a "
                          "production release is built in a clone of the launcher's repository, at a commit")
        raise Refused(f"the APK's {COMMIT_STAMP} is {commit!a}, not commit:<40 hexadecimal digits>")
    commit = clean.group(1)
    record, record_shown = publication_record(publications, version)

    if not repo.knows(commit):
        raise Refused(f"git does not know the commit {commit} the APK says it was built from: the tool reads the "
                      "repository it belongs to; fetch that commit into it, or build the release from one of its "
                      "commits")
    named = repo.file_at(commit, SDK_VERSION_FILE)
    if named is None:
        raise Refused(f"commit {commit} has no {SDK_VERSION_FILE}, so it names no SDK version to take: a production "
                      "release is built from a commit that takes the published file")
    named = named.decode("utf-8", errors="replace").strip()
    if named != version:
        raise Refused(f"at commit {commit}, {SDK_VERSION_FILE} names the SDK {named!a}, and the APK says it took "
                      f"{version}")
    check_verification_file(repo.file_at(commit, VERIFICATION_FILE), commit, version, record["files"], record_shown)

    if found["sdk_mapping_id"] is None:
        raise Refused(f"the APK's code carries no mapping id of the renamed SDK, and SDK {version} is renamed: it does "
                      "not hold the published file")
    if found["sdk_mapping_id"] != record["mapping_id"]:
        raise Refused(f"the APK's SDK code has the mapping id {found['sdk_mapping_id']}, the published SDK {version}'s "
                      f"is {record['mapping_id']} ({record_shown}): it holds another build of the SDK")
    shown_mapping = sdk_mapping if sdk_mapping_shown is None else sdk_mapping_shown
    if sdk_mapping is None or not Path(sdk_mapping).is_file():
        raise Refused(f"the SDK's mapping file {shown_mapping} is not there: a production release keeps the one "
                      f"published with SDK {version}, mappings/sdk-{version}.txt in the publications folder")
    if sha256_of(sdk_mapping) != record["mapping_sha256"]:
        raise Refused(f"the SDK's mapping file {shown_mapping} is not the one published with SDK {version}: its "
                      f"SHA-256 is not the mapping_sha256 of {record_shown}")
    try:
        kept_id = mapping_id_in_file(sdk_mapping, shown=shown_mapping)
    except Refused as e:
        raise Refused(f"the SDK's mapping file is not a whole mapping file: {e}") from None
    if kept_id != record["mapping_id"]:
        raise Refused(f"the SDK's mapping file {shown_mapping} names the id {kept_id}, and {record_shown} "
                      f"{record['mapping_id']}")
    return record


def publication_record(publications, version):
    """(record, how messages name it) of the SDK `version` as the SDK's publication published it from a commit, in
    the publications folder `publications` (None: not named). Refused when no folder is named, or the record is not
    there, cannot be read, is a scratch one or is not of a real record's form."""
    if publications is None:
        raise Refused(NO_PUBLICATIONS)
    path = Path(publications) / "records" / f"sdk-{version}.json"
    shown = str(path)
    try:
        record = json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        raise Refused(f"there is no publication record of SDK {version} ({shown}): that version was never published "
                      "into this folder; name the folder that holds it, or build with a version that was") from None
    except (OSError, UnicodeDecodeError, ValueError) as e:
        reason = getattr(e, "strerror", None) or "not readable JSON"
        raise Refused(f"the publication record of SDK {version} ({shown}) cannot be read ({reason}): put the one "
                      "the SDK's publication wrote back") from None
    if not isinstance(record, dict):
        raise Refused(f"the publication record of SDK {version} ({shown}) is not a JSON object")
    if "scratch" in record:
        raise Refused(f"the publication record of SDK {version} ({shown}) is a scratch one: a scratch version is "
                      "never released, only one published from a commit")
    if not (isinstance(record.get("commit"), str) and GIT_ID.fullmatch(record["commit"])):
        raise Refused(f"the publication record of SDK {version} ({shown}) names no commit it was published from: "
                      "only a version published from a commit is released")
    files = record.get("files")
    forms = {
        "group, name and version": (record.get("group"), record.get("name"), record.get("version"))
                                   == (SDK_GROUP, SDK_NAME, version),
        "source_tree": isinstance(record.get("source_tree"), str) and GIT_ID.fullmatch(record["source_tree"]),
        "files": isinstance(files, dict) and sorted(files) == sorted(f"sdk-{version}.{kind}"
                                                                     for kind in ("aar", "module", "pom"))
                 and all(isinstance(sha, str) and SHA256_FORM.fullmatch(sha) for sha in files.values()),
        "mapping_id": isinstance(record.get("mapping_id"), str) and re.fullmatch(r"[0-9a-f]+", record["mapping_id"]),
        "mapping_sha256": isinstance(record.get("mapping_sha256"), str)
                          and SHA256_FORM.fullmatch(record["mapping_sha256"]),
    }
    bad = [key for key, fits in forms.items() if not fits]
    if bad:
        raise Refused(f"the publication record of SDK {version} ({shown}) is not of a real record's form "
                      f"({', '.join(bad)}): put the one the SDK's publication wrote back")
    return record, shown


def check_verification_file(data, commit, version, files, record_shown):
    """Raise Refused unless `data`, the bytes of launcher/gradle/verification-metadata.xml at `commit`, is exactly the
    text that makes Gradle check the SDK `version` against `files` ({name: SHA-256}, the publication record's) and
    trust nothing more: VERIFICATION_FORM with that version and those fingerprints, below the XML line and perhaps one
    comment. Compared as text, so that no reader's view of the XML matters but Gradle's of this one text."""
    if data is None:
        raise Refused(f"commit {commit} has no {VERIFICATION_FILE}: its build checked no fingerprint of the SDK's "
                      "file")
    expected = VERIFICATION_FORM.format(version=version, **{kind: files[f"sdk-{version}.{kind}"]
                                                            for kind in ("aar", "module", "pom")})
    text = data.decode("utf-8", errors="backslashreplace")
    head = VERIFICATION_HEAD.match(text)
    if head is None:
        raise Refused(f"at commit {commit}, {VERIFICATION_FILE} does not begin with the XML line and at most one "
                      f"comment, each with its line's end (it begins {text[:60]!a}): its build may not have checked "
                      "the SDK's file")
    if text[head.end():] == expected:
        return
    wanted, found = expected.split("\n"), text[head.end():].split("\n")
    at = next((i for i, (a, b) in enumerate(zip(wanted, found)) if a != b), min(len(wanted), len(found)))
    line = text[:head.end()].count("\n") + at + 1
    holds = f"holds {found[at]!a}" if at < len(found) else "ends"
    needs = f"must hold {wanted[at]!a}" if at < len(wanted) else "must have ended"
    raise Refused(f"at commit {commit}, line {line} of {VERIFICATION_FILE} {holds} and {needs}: its build may not "
                  f"have checked the SDK's file against the one published. A production release is built from a commit "
                  f"whose file is, below its comment, character for character the one that pins SDK {version}'s "
                  f"three fingerprints as {record_shown} holds them and trusts nothing more: put it right, commit and "
                  "build again")


def shown(value):
    return "(not in this APK)" if value is None else value


def switch(value):
    return "not in this APK" if value is None else "on" if value else "off"


def check_complete(found):
    """Raise Refused unless the APK has every setting a record names and its code's mapping id: a release made
    now names them all."""
    missing = [key for key in SETTINGS if found[key] is None]
    if missing:
        raise Refused(f"the APK has no {', '.join(missing)}: it was not built from this tree")
    if found["mapping_id"] is None:
        raise Refused("the APK's code carries no mapping id (R8's ~~R8 marker): it was not made by the release "
                      "build, so a crash in it could not be read")


def check_mapping(found, mapping, key="mapping_id", option="--mapping", shown=None):
    """Raise Refused unless the mapping file is whole and belongs to the APK's code: the launcher's, or with
    key "sdk_mapping_id" the renamed SDK's. Returns its id."""
    mapping_id = mapping_id_in_file(mapping, option, shown)
    mapping = mapping if shown is None else shown
    if mapping_id != found[key]:
        raise Refused(f"the mapping file {mapping} is of other code (id {mapping_id}; the APK's is "
                      f"{found[key]}): name the one its build wrote with {option}")
    return mapping_id


def check(found, dev, expected_certificate, highest, live_files=LIVE_FILES, sdk_mapping=None,
          publications=None, repo=None, sdk_mapping_shown=None):
    """Raise Refused unless an APK that `inspect` describes this way may be a release. `sdk_mapping` is the SDK
    mapping file a production release would keep (its publication's)."""
    check_official(found, expected_certificate)
    if found["code"] < STAMPS_FROM:
        raise Refused(f"version code {found['code']} is below {STAMPS_FROM}: the releases up to {STAMPS_FROM - 1} were "
                      "made before the build said where its ad SDK came from and which commit built it; raise "
                      f"versionCode in launcher/app/build.gradle to {STAMPS_FROM} or more and build again")
    if highest is not None and found["code"] <= highest:
        raise Refused(f"version code {found['code']} is not above {highest}, the highest release already made: "
                      "raise versionCode in launcher/app/build.gradle and build again")
    check_complete(found)
    if not dev:
        check_real_release_today(found, live_files, sdk_mapping, publications, repo, sdk_mapping_shown)


def fresh_notices(tool=NOTICES_TOOL):
    """The notices asset as tools/oytv_notices_asset.py writes it now from launcher/oytv-notices.json."""
    spec = importlib.util.spec_from_file_location("oytv_notices_asset", tool)
    generator = importlib.util.module_from_spec(spec)
    try:
        spec.loader.exec_module(generator)
        return generator.render(generator.load()).encode("utf-8")
    except OSError as e:
        raise CannotRun(f"tools/oytv_notices_asset.py could not run: {e}") from e
    except generator.Refused as e:
        raise Refused(f"tools/oytv_notices_asset.py refuses launcher/oytv-notices.json: {e}") from e


def check_notices(apk, notices_file, fresh):
    """Raise Refused unless the APK carries the committed notices and those are the generator's."""
    try:
        committed = Path(notices_file).read_bytes()
    except FileNotFoundError:
        raise CannotRun(f"no committed notices asset: {notices_file}") from None
    if committed != fresh:
        raise Refused("the committed notices asset is not what tools/oytv_notices_asset.py writes from "
                      "launcher/oytv-notices.json: run it, commit the result and build again")
    try:
        with zipfile.ZipFile(apk) as archive:
            carried = archive.read(NOTICES_IN_APK) if NOTICES_IN_APK in archive.namelist() else None
    except zipfile.BadZipFile:
        raise Refused("the APK is not a zip archive") from None
    if carried is None:
        raise Refused(f"the APK carries no third-party notices ({NOTICES_IN_APK}): build it from this tree")
    if carried != committed:
        raise Refused(f"the APK's {NOTICES_IN_APK} differs from the committed one: build it from this tree")


def check_sdk_notices(apk):
    """Raise Refused unless the APK carries the ad SDK's own notices, not empty. Its content is the SDK's to hold
    (its publication checks it); a release only has to carry it."""
    try:
        with zipfile.ZipFile(apk) as archive:
            carried = archive.read(SDK_NOTICES_IN_APK) if SDK_NOTICES_IN_APK in archive.namelist() else b""
    except zipfile.BadZipFile:
        raise Refused("the APK is not a zip archive") from None
    if not carried.strip():
        raise Refused(f"the APK carries no notices of the ad SDK ({SDK_NOTICES_IN_APK} is missing or empty): the "
                      "SDK's third-party code needs its notice in every copy")


def check_rebuilt(apk, rebuilt):
    """Raise Refused unless the APK is the rebuilt file with a signature put in and nothing else changed, byte for
    byte (tools/release/apkbytes.py). The refusal lists the files inside that differ."""
    signed, unsigned = Path(apk).read_bytes(), Path(rebuilt).read_bytes()
    try:
        if apkbytes.fits(signed, unsigned):
            return
        differing = apkbytes.differing_entries(apkbytes.without_signature(signed), unsigned)
    except apkbytes.NotAnApk as e:
        raise Refused(f"the APK cannot be compared with the rebuilt file: {e}") from None
    if not differing:
        raise Refused("the APK is not the rebuilt file with a signature put in: the files inside are the same, and "
                      "only their packing differs (--rebuilt takes the unsigned file tools/release/rebuild.py "
                      "writes; a signed one never fits)")
    more = len(differing) - DIFFERING_SHOWN
    listed = differing[:DIFFERING_SHOWN] + ([f"and {more} more"] if more > 0 else [])
    raise Refused("the APK is not the rebuilt file with a signature put in. What differs inside (the first is the "
                  "APK, the second the rebuilt file):" + "".join(f"\n  {line}" for line in listed))


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def make_release(apk, out, dev, tools, mapping=DEFAULT_MAPPING, cert_file=CERT_FILE, live_files=LIVE_FILES,
                 notices_file=NOTICES_FILE, notices=None, sdk_mapping=None, publications=None, repo=None, *,
                 rebuilt=None):
    """Check the APK and its mapping files and write the release's files. Returns the description that was
    written. `notices` is the notices asset as the generator writes it now; None runs
    tools/oytv_notices_asset.py. For a --dev release `sdk_mapping` names the SDK's mapping file; None takes the one
    kept with the version BUILD_SDK names in `publications`, the publications folder (when one is named), and it is
    read only when the APK's code carries a library id. A production release takes the one published with its SDK's
    version from `publications` (None: not named, which refuses it) and refuses `sdk_mapping`. `repo` is the repository
    the stamped commit is read from (None: this tool's own, through git). `rebuilt` is the unsigned APK rebuilt from the
    release's commit, which the APK must be with a signature put in; None: not compared, and the record says so."""
    apk, out = Path(apk), Path(out)
    if not apk.is_file():
        raise CannotRun(f"no such APK: {apk}")
    if rebuilt is not None and not Path(rebuilt).is_file():
        raise CannotRun(f"no such rebuilt APK: {rebuilt}")
    if not dev and sdk_mapping is not None:
        raise Refused(f"an SDK mapping file was named ({sdk_mapping}) for a production release: it keeps the one "
                      "published with its SDK's version, mappings/sdk-<version>.txt in the publications folder, and "
                      "nothing else; --sdk-mapping is for --dev")
    named_sdk_mapping = sdk_mapping
    # The APK and the mapping files are copied once, first, and only the copies are read, checked and kept: a build
    # that writes its outputs again meanwhile cannot put other bytes into the release than those checked. The rebuilt
    # file is copied with them, and the APK's copy, the bytes released, is what is compared with its copy. A
    # production release's SDK mapping is the publication's, which never changes; it is known once the APK's stamp is
    # read.
    snapshots = Path(tempfile.mkdtemp(prefix="oytv-release-"))
    try:
        apk_copy = snapshot(apk, snapshots / "app.apk", "the APK")
        mapping_copy = snapshot(mapping, snapshots / "mapping.txt", "the mapping file")
        rebuilt_copy = (None if rebuilt is None
                        else snapshot(rebuilt, snapshots / "rebuilt.apk", "the rebuilt APK"))
        sdk_copy = snapshots / "sdk-mapping.txt"
        if sdk_mapping is not None:
            sdk_mapping = Path(sdk_mapping)
            snapshot(sdk_mapping, sdk_copy, "the SDK's mapping file")
        found = inspect(apk_copy, tools)
        if sdk_mapping is None:
            if dev:
                stamp = ANY_SDK_STAMP.fullmatch(found["sdk"] or "")
                version = stamp.group(1) if stamp else None
            else:
                version = stamped_version(found)
            sdk_mapping = (None if version is None or publications is None
                           else publication_mapping(publications, version))
            if sdk_mapping is not None:
                snapshot(sdk_mapping, sdk_copy, "the published SDK's mapping file")
            elif dev:
                sdk_mapping = ("(none: name it with --sdk-mapping, or the publications folder that holds the "
                               "APK's SDK version)")
        return write_release(found, apk_copy, mapping_copy, sdk_copy, out, dev, mapping, sdk_mapping,
                             named_sdk_mapping, cert_file, live_files, notices_file, notices, publications, repo,
                             rebuilt=rebuilt_copy)
    finally:
        shutil.rmtree(snapshots, ignore_errors=True)


def snapshot(source, copy, what):
    """Copy `source` to `copy` and return the copy; a missing source gives the copy's path, which does not exist.
    CannotRun when the source is there and cannot be read."""
    try:
        shutil.copyfile(source, copy)
    except FileNotFoundError:
        pass
    except OSError as e:
        raise CannotRun(f"{what} {source} cannot be read ({e.strerror or e}): name the file itself") from None
    return copy


def write_release(found, apk, mapping, sdk_mapping, out, dev, mapping_shown, sdk_mapping_shown, named_sdk_mapping,
                  cert_file, live_files, notices_file, notices, publications, repo, *, rebuilt=None):
    """Check this run's copies of the APK and its mapping files (`found` is what `inspect` read in the APK's copy)
    and write them out as the release. `rebuilt` is this run's copy of the rebuilt APK, None when there is none to
    compare with."""
    check(found, dev, one_line(cert_file), highest_code(out) if out.is_dir() else None, live_files, sdk_mapping,
          publications, repo, sdk_mapping_shown)
    check_mapping(found, mapping, shown=mapping_shown)
    if found["sdk_mapping_id"] is not None:
        # A production release's SDK mapping was held to its publication record by check_real_release_today, as a whole
        # file with the APK's id among the rest.
        if dev:
            check_mapping(found, sdk_mapping, "sdk_mapping_id", "--sdk-mapping", shown=sdk_mapping_shown)
    elif named_sdk_mapping is not None:
        raise Refused(f"an SDK mapping file was named ({named_sdk_mapping}), and the APK's code carries no library "
                      "id: it holds no renamed SDK")
    check_notices(apk, notices_file, fresh_notices() if notices is None else notices)
    check_sdk_notices(apk)
    if rebuilt is not None:
        check_rebuilt(apk, rebuilt)

    name = f"ownyourtv-{found['code']}"
    # Every hash is taken from this run's own copies, the ones checked, and those are what the folder gets.
    release = {
        "app": found["app"],
        "code": found["code"],
        "name": found["name"],
        "min_sdk": found["min_sdk"],
        "file": f"{name}.apk",
        "sha256": sha256_of(apk),
        "cert_sha256": found["certificate"],
        "dev": dev,
        "rebuilt": rebuilt is not None,     # compared above: one that does not fit never gets here
        "settings": {key: found[key] for key in SETTINGS},
        "mapping_id": found["mapping_id"],
        "mapping_sha256": sha256_of(mapping),
    }
    files = [(mapping, out / MAPPINGS / f"{name}.txt")]
    if found["sdk_mapping_id"] is not None:
        release["sdk_mapping_id"] = found["sdk_mapping_id"]
        release["sdk_mapping_sha256"] = sha256_of(sdk_mapping)
        files.append((sdk_mapping, out / MAPPINGS / f"{name}-sdk.txt"))
    # The stamps as the APK carries them; a --dev release of an APK without one leaves its field out.
    release.update({field: found[field] for field in STAMPS if found[field] is not None})
    files.append((apk, out / release["file"]))
    # The record last: it is what makes the files a release (and what the next code is compared with).
    record = (json.dumps(release, indent=2) + "\n").encode("utf-8")
    keep(out, found["code"], files, record)
    return release


# The empty file in the releases folder that a run holds locked while it writes. It is no part of any release.
LOCK = ".lock"


def keep(out, code, files, record):
    """Write the release `code` into `out`: each (this run's copy, place) of `files`, then the record. The folder is
    this run's alone meanwhile: the code is checked again to be above every release in it, and no file is ever
    written over an existing one. A failed write takes back what this run wrote."""
    out.mkdir(parents=True, exist_ok=True)
    with folder_to_itself(out):
        # Again, now that no other run can write: another run may have made this code, or a higher one, since the
        # first check.
        highest = highest_code(out)
        if highest is not None and code <= highest:
            raise Refused(f"version code {code} is not above {highest}, the highest release already made (another "
                          "run made it meanwhile): raise versionCode in launcher/app/build.gradle and build again")
        targets = [place for _, place in files] + [out / f"ownyourtv-{code}.json"]
        there = [place for place in targets if os.path.lexists(place)]
        if there:
            raise Refused(f"{', '.join(p.name for p in there)} of version code {code} are in the folder already, "
                          "without a record: a run that stopped half-way left them; a release's files are never "
                          "written over, so remove them by hand")
        written = []
        try:
            for source, place in files:
                write_new(place, Path(source).read_bytes())
                written.append(place)
            write_new(out / f"ownyourtv-{code}.json", record)
        except BaseException:
            for place in written:
                try:
                    place.unlink()
                except OSError:
                    pass
            raise


@contextlib.contextmanager
def folder_to_itself(out):
    """Hold the releases folder for this run alone, by the operating system's lock on its file .lock, which the
    system lets go of when the process ends, however it ends. Refused at once while another run holds it."""
    try:
        f = open(out / LOCK, "ab")
    except OSError as e:
        raise CannotRun(f"{out / LOCK} cannot be opened ({e.strerror or e}): no release can be written there") from None
    with f:
        try:
            if os.name == "nt":
                f.seek(0)
                msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                fcntl.flock(f.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except (BlockingIOError, PermissionError):
            raise Refused(f"another run of this tool is writing a release into {out} right now: nothing was changed; "
                          "run this again once it has ended") from None
        except OSError as e:
            raise CannotRun(f"{out / LOCK} cannot be locked ({e.strerror or e}): no release can be written "
                            "there") from None
        try:
            yield
        finally:
            if os.name == "nt":
                f.seek(0)
                msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                fcntl.flock(f.fileno(), fcntl.LOCK_UN)


def write_new(path, data):
    """Write a file that must not exist yet: an existing one is never written over."""
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        f = open(path, "xb")
    except FileExistsError:
        raise Refused(f"{path} exists already: a release's files are never written over") from None
    try:
        with f:
            f.write(data)
    except BaseException:
        path.unlink()       # this run's own, made a moment ago: not left half-written
        raise


# --verify: the releases already made, checked again.

# The fields a record must have, and the ones an older tool did not write.
RECORD_FIELDS = ("app", "code", "name", "min_sdk", "file", "sha256", "dev", "settings")
RECORD_OPTIONAL = ("cert_sha256", "mapping_id", "mapping_sha256", "rebuilt")
# What a record must have when its APK's code carries a library id (the renamed SDK): no APK before it carries one.
RECORD_WITH_SDK = ("mapping_sha256", "sdk_mapping_id", "sdk_mapping_sha256")
# The stamps (STAMPS): a record must name each one its APK carries. A production release from 135 on carries both; a
# test release what its tree's build wrote; the releases up to 134 have neither.
RECORD_STAMPS = tuple(STAMPS)


class Verdict(NamedTuple):
    code: int
    line: str              # what is printed for the record
    refused: bool
    error: bool = False    # the record could not be checked


def read_record(path):
    """The record at path as a dict; Refused when it cannot be read or lacks a field every record has."""
    try:
        record = json.loads(Path(path).read_text(encoding="utf-8"))
    except FileNotFoundError:
        raise Refused("there is no such record") from None
    except (OSError, UnicodeDecodeError, json.JSONDecodeError):
        raise Refused("the record is not readable JSON") from None
    if not isinstance(record, dict):
        raise Refused("the record is not a JSON object")
    missing = [key for key in RECORD_FIELDS if key not in record]
    if missing:
        raise Refused(f"the record has no {', '.join(missing)}")
    unknown = sorted(set(record) - set(RECORD_FIELDS) - set(RECORD_OPTIONAL) - set(RECORD_WITH_SDK)
                     - set(RECORD_STAMPS))
    if unknown:
        raise Refused(f"the record has fields this tool does not know, so cannot check: {', '.join(unknown)}")
    if not isinstance(record["dev"], bool) or not isinstance(record["settings"], dict):
        raise Refused("the record's dev is not true or false, or its settings are not an object")
    if "rebuilt" in record and not isinstance(record["rebuilt"], bool):
        raise Refused("the record's rebuilt is not true or false")
    if any(type(record[key]) is not int for key in ("code", "min_sdk")):
        raise Refused("the record's code or min_sdk is not a whole number")
    unknown = sorted(set(record["settings"]) - set(SETTINGS))
    if unknown:
        raise Refused(f"the record names settings this tool does not know: {', '.join(unknown)}")
    return record


def verify_record(out, code, record, tools, expected_certificate):
    """Raise Refused unless the record and the APK beside it still belong together, to us, as the record says.
    Returns what `inspect` found and the names of what the record does not hold and so was not compared."""
    apk_name = f"ownyourtv-{code}.apk"
    if record["file"] != apk_name or record["code"] != code:
        raise Refused(f"the record's code and file are not {code} and {apk_name}, its own name's")
    apk = out / apk_name
    if not apk.is_file():
        raise Refused(f"its APK {apk_name} is not in the folder")
    if sha256_of(apk) != record["sha256"]:
        raise Refused(f"the SHA-256 of {apk_name} is not the record's: the APK was replaced or changed")
    found = inspect(apk, tools)
    check_official(found, expected_certificate)
    found_as_recorded = {"app": found["app"], "code": found["code"], "name": found["name"],
                         "min_sdk": found["min_sdk"], "cert_sha256": found["certificate"],
                         "mapping_id": found["mapping_id"], "sdk_mapping_id": found["sdk_mapping_id"],
                         "sdk": found["sdk"], "commit": found["commit"]}
    if found["sdk_mapping_id"] is not None:
        missing = [key for key in RECORD_WITH_SDK if key not in record]
        if missing:
            raise Refused(f"the APK holds the renamed SDK (library mapping id {found['sdk_mapping_id']}), and the "
                          f"record has no {', '.join(missing)}")
    # A stamp the APK carries is never left uncompared: taken out of the record, it would switch its check off.
    for field in RECORD_STAMPS:
        if found[field] is not None and field not in record:
            raise Refused(f"the APK carries {STAMPS[field]} ({found[field]!a}), and the record has no {field}")
    for key, value in found_as_recorded.items():
        if key in record and not same(record[key], value):
            raise Refused(f"the record's {key} is {record[key]!a}, the APK's {value!a}")
    for key, kept, id_key in (("mapping_sha256", f"ownyourtv-{code}.txt", "mapping_id"),
                              ("sdk_mapping_sha256", f"ownyourtv-{code}-sdk.txt", "sdk_mapping_id")):
        if key in record:
            path = out / MAPPINGS / kept
            if not path.is_file():
                raise Refused(f"the record names {key}, and its mapping file {MAPPINGS}/{kept} is not there")
            if sha256_of(path) != record[key]:
                raise Refused(f"the SHA-256 of {MAPPINGS}/{kept} is not the record's {key}: the mapping file was "
                              "cut off, changed or replaced")
            # The hash only says the file is the one recorded; whether that file is whole and of this code is the
            # file's own header's to say, as when the release was made.
            try:
                kept_id = mapping_id_in_file(path)
            except Refused as e:
                raise Refused(f"the kept {MAPPINGS}/{kept} is not a whole mapping file: {e}") from None
            if kept_id != found[id_key]:
                raise Refused(f"the kept {MAPPINGS}/{kept} is of other code (id {kept_id}; the APK's is "
                              f"{found[id_key]})")
    for key, value in record["settings"].items():
        if found[key] is None:
            raise Refused(f"the record names {key}, and the APK has no such setting")
        if not same(value, found[key]):
            raise Refused(f"the record's {key} is {value!a}, the APK's {found[key]!a}")
    if not record["dev"]:
        if found["test"]:
            raise Refused("the record says production release, and the APK was built with the test flag")
        if found["cleartext"]:
            raise Refused("the record says production release, and the APK allows cleartext")
    # The releases up to 156 were made before the record said rebuilt: nothing is missing from theirs.
    not_held = [key for key in RECORD_OPTIONAL if key not in record and (key != "rebuilt" or code >= REBUILT_FROM)]
    not_held += [key for key in SETTINGS if key not in record["settings"]]
    # A test release from 135 on of an APK built before the stamps has neither (its APK has none to compare): said.
    not_held += [key for key in RECORD_STAMPS if key not in record and code >= STAMPS_FROM]
    return found, not_held


def same(recorded, found):
    """Equal in type and value: in Python false == 0 and 100 == 100.0, in a record they are not the same."""
    return type(recorded) is type(found) and recorded == found


class Checked(NamedTuple):
    """One record checked without the live files: what was found, or why not."""
    record: dict = None
    found: dict = None
    not_held: list = None
    refused: str = None      # the record and its APK do not belong together, as the record says
    error: str = None        # the record could not be checked (its APK could not be read)


def check_record(out, code, tools, expected_certificate):
    try:
        record = read_record(out / f"ownyourtv-{code}.json")
        found, not_held = verify_record(out, code, record, tools, expected_certificate)
        return Checked(record, found, not_held)
    except Refused as e:
        return Checked(refused=str(e))
    except CannotRun as e:
        return Checked(error=str(e))
    except OSError as e:
        # A file of this one release cannot be read (no permission, a folder in its place): its own failure; the
        # other releases are still checked.
        return Checked(error=f"a file of it cannot be read ({e})")


# What the production Platform requires of a release record before it serves it, mirrored here and made no stricter
# (OwnYourTV-Platform, server/release/catalog.ts). Its record schema, catalog.ts:46-55:
#     app: z.string(),
#     code: z.number().int().min(1).max(VERSION_CODE_HIGHEST),     (2_100_000_000, server/tv/release.ts:36)
#     name: z.string().regex(/^[!-~]{1,64}$/),
#     min_sdk: z.number().int().min(1).max(SDK_HIGHEST),           (999, server/tv/release.ts:37)
#     file: z.string(),
#     sha256: z.string().regex(SHA256_HEX),                        (SHA256_HEX = /^[0-9a-f]{64}$/, :42)
#     cert_sha256: z.string().regex(SHA256_HEX),
#     dev: z.boolean(),
# and checkRelease, catalog.ts:126-190, in its order:
#     const RECORD_NAME = /^ownyourtv-([1-9][0-9]{0,9})\.json$/;                                  (:43)
#     if (String(r.code) !== named[1]) return "its code is not the one in its file name";
#     if (r.file !== file) return `its file must be ${file}`;                (file = `ownyourtv-${r.code}.apk`)
#     if (r.app !== LAUNCHER_APP_ID) return `not a release of ${LAUNCHER_APP_ID}`;
#     if (options.production && r.dev) return "a dev release (production serves none)";
#     if (r.cert_sha256 !== settings.certSha256) return "signed with another key: ...";
#     lstatSync(path) ... if (!stat.isFile()) ...; if (stat.size === 0) ...;
#     if (stat.size > APK_LARGEST_BYTES) ...;                                (32 * 1024 * 1024, :38)
#     if (sha256 !== r.sha256) return `the SHA-256 of its APK ${file} is not the record's`;
# Not mirrored: the file address's length (:176-177), which depends on the Platform's RELEASE_FILES_ADDRESS.
# z.number().int() takes 100.0 (JSON has one kind of number), and not true or false.
PLATFORM_RECORD_NAME = re.compile(r"ownyourtv-([1-9][0-9]{0,9})\.json")
PLATFORM_NAME = re.compile(r"[!-~]{1,64}")
PLATFORM_SHA256 = re.compile(r"[0-9a-f]{64}")
PLATFORM_CODE_HIGHEST = 2_100_000_000
PLATFORM_SDK_HIGHEST = 999
PLATFORM_APK_LARGEST = 32 * 1024 * 1024


def platform_refusal(out, code, record, expected_certificate):
    """Why the Platform would leave out the production release `code` whose record is `record`, in its own words; None
    when it would serve it."""
    def whole(value, highest):
        return (type(value) is int or (type(value) is float and value.is_integer())) and 1 <= value <= highest

    def text(value, form=None):
        return type(value) is str and (form is None or form.fullmatch(value) is not None)

    forms = {
        "app": text(record.get("app")),
        "code": whole(record.get("code"), PLATFORM_CODE_HIGHEST),
        "name": text(record.get("name"), PLATFORM_NAME),
        "min_sdk": whole(record.get("min_sdk"), PLATFORM_SDK_HIGHEST),
        "file": text(record.get("file")),
        "sha256": text(record.get("sha256"), PLATFORM_SHA256),
        "cert_sha256": text(record.get("cert_sha256"), PLATFORM_SHA256),
        "dev": type(record.get("dev")) is bool,
    }
    bad = [key for key, fits in forms.items() if not fits]
    if bad:
        hint = (" (a record without cert_sha256 was written by an older release tool)"
                if "cert_sha256" in bad else "")
        return f"missing or not valid: {', '.join(bad)}{hint}"
    named = PLATFORM_RECORD_NAME.fullmatch(f"ownyourtv-{code}.json")
    if named is None:
        return "not a release record's name (ownyourtv-<code>.json)"
    if str(int(record["code"])) != named.group(1):
        return "its code is not the one in its file name"
    apk_name = f"ownyourtv-{int(record['code'])}.apk"
    if record["file"] != apk_name:
        return f"its file must be {apk_name}"
    if record["app"] != OFFICIAL_APP:
        return f"not a release of {OFFICIAL_APP}"
    if record["dev"]:
        return "a dev release (production serves none)"
    if record["cert_sha256"] != expected_certificate:
        return "signed with another key: cert_sha256 is not the release key's (launcher/release-cert.sha256)"
    try:
        status = os.lstat(Path(out) / apk_name)
    except OSError:
        return f"its APK {apk_name} is not in the folder"
    if not stat.S_ISREG(status.st_mode):
        return f"its APK {apk_name} is not a plain file"
    if status.st_size == 0:
        return f"its APK {apk_name} is empty"
    if status.st_size > PLATFORM_APK_LARGEST:
        return f"its APK {apk_name} is larger than 32 MB, where the launcher stops a download"
    if sha256_of(Path(out) / apk_name) != record["sha256"]:
        return f"the SHA-256 of its APK {apk_name} is not the record's"
    return None


def still_offered(record, records):
    """True unless a newer production release runs on every Android this one runs on: the Platform offers a TV the
    newest release whose min_sdk is at most the TV's (OwnYourTV-Platform, server/release/catalog.ts)."""
    return not any(not other["dev"] and other["app"] == OFFICIAL_APP and other["code"] > record["code"]
                   and other["min_sdk"] <= record["min_sdk"] for other in records)


def verify_releases(out, codes, tools, live, cert_file=CERT_FILE, live_files=LIVE_FILES, publications=None,
                    repo=None, sdk_version_file=TREE_SDK_VERSION_FILE):
    """Check the releases in `out` again (all, or the codes named) and return one Verdict per record. Writes
    nothing. With `live`, every production release a TV can still be offered is also held to the live values (the ad
    server and channel are those of the SDK version `sdk_version_file` names, the one this tree builds with), and from
    code 135 on to the published SDK (`publications`, the publications folder, which `live` needs; and `repo`: None
    reads this tool's own repository through git)."""
    if live and publications is None:
        raise Refused(NO_PUBLICATIONS)
    out = Path(out)
    repo = Repo() if repo is None else repo
    if not out.is_dir():
        raise CannotRun(f"no such releases folder: {out}")
    expected_certificate = one_line(cert_file)
    if expected_certificate is None:
        raise CannotRun("launcher/release-cert.sha256 is missing: there is no release key to compare with")
    in_folder = sorted(int(m.group(1)) for m in map(RELEASE_JSON.fullmatch, (p.name for p in out.iterdir())) if m)
    wanted = sorted(set(codes)) if codes else in_folder
    if not wanted:
        raise CannotRun(f"there are no release records in {out}")

    # With --live, history is decided from the releases the Platform would really offer: every record in the
    # folder that passes the check itself, and that the Platform would not leave out, whichever codes were named.
    checked = {code: check_record(out, code, tools, expected_certificate)
               for code in sorted(set(wanted) | (set(in_folder) if live else set()))}
    left_out = {code: platform_refusal(out, code, c.record, expected_certificate.lower())
                for code, c in checked.items() if live and c.record is not None and not c.record["dev"]}
    passed = [c.record for code, c in checked.items() if c.record is not None and not left_out.get(code)]
    verdicts = []
    for code in wanted:
        result = checked[code]
        if result.error is not None:
            verdicts.append(Verdict(code, f"ownyourtv-{code}: ERROR: could not be checked: {result.error}", False,
                                    True))
            continue
        if result.refused is not None:
            verdicts.append(Verdict(code, f"ownyourtv-{code}: REFUSED: {result.refused}", True))
            continue
        record, line = result.record, describe(result.record, result.not_held)
        if live and not record["dev"]:
            if left_out[code]:
                verdicts.append(Verdict(code, f"ownyourtv-{code}: REFUSED: the platform would leave this "
                                              f"production release out ({left_out[code]}), and offer TVs an older "
                                              "release, or none, in its place", True))
                continue
            if still_offered(record, passed):
                try:
                    published = check_real_release_today(result.found, live_files,
                                                         out / MAPPINGS / f"ownyourtv-{code}-sdk.txt", publications,
                                                         repo, live_sdk=tree_sdk_version(sdk_version_file))
                except Refused as e:
                    verdicts.append(Verdict(code, f"ownyourtv-{code}: REFUSED: {e}", True))
                    continue
                except (CannotRun, OSError) as e:
                    # The publication record or the repository cannot be read: this release cannot be shown to be
                    # one a TV may be offered. Refused, and the others are still checked.
                    verdicts.append(Verdict(code, f"ownyourtv-{code}: REFUSED: it cannot be held to the published "
                                                  f"SDK: {e}", True))
                    continue
                line += "; held to today's live values"
                if published is not None:
                    line += f" and to the published SDK {published['version']}"
            else:
                line += "; history (a newer production release runs on the same TVs): not held to the live values"
        elif live:
            line += "; not held to the live values"
        verdicts.append(Verdict(code, f"ownyourtv-{code}: passes: {line}", False))
    return verdicts


def describe(record, not_held):
    kind = "test release" if record["dev"] else "production release"
    if not record["dev"] and record["code"] >= REBUILT_FROM and not record.get("rebuilt", False):
        kind += ", made without a rebuild check"
    return kind + (f" (not in its record, not compared: {', '.join(not_held)})" if not_held else "")


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Check a built launcher APK and write it out as a release, or (--verify) check the releases "
                    "already made again. A release without --dev is held to the live files "
                    "launcher/release-platform.txt and release-ad-screensaver.txt, and to the ad server and channel "
                    "its SDK's publication record states.")
    parser.add_argument("--dev", action="store_true",
                        help="a build that stays in the company: the test flag, cleartext and a local test "
                             "server's address are allowed")
    parser.add_argument("--apk", type=Path, help="the built APK (default: the release build's)")
    parser.add_argument("--mapping", type=Path,
                        help="the mapping file R8 wrote for that APK's code (default: the release build's)")
    parser.add_argument("--sdk-mapping", type=Path,
                        help="with --dev: the ad SDK's mapping file, for an APK that holds the renamed SDK (default: "
                             "the one kept with its SDK version in the publications folder). A production release "
                             "keeps the one published with its SDK's version, and nothing else")
    parser.add_argument("--sdk-publications", type=Path, metavar="FOLDER",
                        help="the folder of the SDK's publications (records/ and mappings/), which a production "
                             "release and --verify --live read (default: the environment variable "
                             f"{PUBLICATIONS_VARIABLE})")
    parser.add_argument("--rebuilt", type=Path, metavar="FILE",
                        help="the unsigned APK that tools/release/rebuild.py built from the release's commit: the "
                             "APK must be that file with a signature put in, byte for byte. A release without --dev "
                             "needs this or --no-rebuild")
    parser.add_argument("--no-rebuild", action="store_true",
                        help="make the release without comparing it with a rebuilt APK; its record then says so")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="the releases folder (default: work/releases)")
    parser.add_argument("--verify", type=int, nargs="*", metavar="CODE",
                        help="write nothing: check every release in the folder again, or the codes named")
    parser.add_argument("--live", action="store_true",
                        help="with --verify: also refuse a production release the platform would leave out, and "
                             "hold every production release a TV can still be offered to the live values (the ad "
                             "server and channel of the SDK version this tree builds with), before the folder is "
                             "published to production")
    args = parser.parse_args(argv)
    for stream in (sys.stdout, sys.stderr):   # a path or a value the console's code page lacks still prints
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(errors="backslashreplace")
    if args.verify is None and args.live:
        parser.error("--live goes with --verify")
    if args.verify is not None and (args.dev or args.apk or args.mapping or args.sdk_mapping or args.rebuilt
                                    or args.no_rebuild):
        parser.error("--verify takes no --dev, --apk, --mapping, --sdk-mapping, --rebuilt or --no-rebuild: it reads "
                     "the folder's records")
    if args.rebuilt and args.no_rebuild:
        parser.error("--rebuilt and --no-rebuild do not go together: a release is compared with its rebuild or not")
    publications = args.sdk_publications or (Path(os.environ[PUBLICATIONS_VARIABLE])
                                             if os.environ.get(PUBLICATIONS_VARIABLE) else None)
    try:
        if publications is None and (args.live if args.verify is not None else not args.dev):
            raise Refused(NO_PUBLICATIONS)
        if args.verify is not None:
            return report_verdicts(verify_releases(args.out, args.verify, Tools.find(), args.live,
                                                   publications=publications))
        if not (args.dev or args.rebuilt or args.no_rebuild):
            raise Refused(REBUILD_FIRST)
        release = make_release(args.apk or DEFAULT_APK, args.out, args.dev, Tools.find(),
                               args.mapping or DEFAULT_MAPPING, sdk_mapping=args.sdk_mapping,
                               publications=publications, rebuilt=args.rebuilt)
    except Refused as e:
        print(f"REFUSED: {e}", file=sys.stderr)
        return 1
    except CannotRun as e:
        print(f"ERROR: {e}", file=sys.stderr)
        return 2
    settings = release["settings"]
    print(f"{'DEV release' if release['dev'] else 'Release'} {release['name']} (code {release['code']}) of "
          f"{release['app']}, Android API {release['min_sdk']} and newer")
    print(f"  platform     {settings['platform'] or '(none: this build has no updater)'}")
    print(f"  ad server    {settings['ad_server'] or '(none)'}")
    print(f"  channel      {settings['ad_channel'] or '(none)'}")
    print(f"  screensaver  {'on' if settings['ad_screensaver'] else 'off'}")
    print(f"  test flag    {'on' if settings['test'] else 'off'}    cleartext  {'allowed' if settings['cleartext'] else 'off'}")
    print(f"  sha256       {release['sha256']}")
    print(f"  signer       {release['cert_sha256']}")
    print(f"  mapping id   {release['mapping_id']}")
    if "sdk_mapping_id" in release:
        print(f"  sdk mapping  {release['sdk_mapping_id']}")
    print(f"  sdk          {release.get('sdk', '(not stamped in this APK)')}")
    print(f"  commit       {release.get('commit', '(not stamped in this APK)')}")
    print("  rebuilt      " + ("yes (the APK is the rebuilt file with the signature put in)" if release["rebuilt"]
                               else "no (made without a rebuild check)"))
    print(f"  written      {args.out / release['file']}, its .json and {args.out / MAPPINGS / (Path(release['file']).stem + '.txt')}"
          + (f" and {Path(release['file']).stem}-sdk.txt beside it" if "sdk_mapping_id" in release else ""))
    return 0


def report_verdicts(verdicts):
    """One line per record; 1 when one is refused, else 2 when one could not be checked, else 0."""
    for verdict in verdicts:
        print(verdict.line)
    refused, errors = sum(v.refused for v in verdicts), sum(v.error for v in verdicts)
    print(f"{len(verdicts)} checked, {refused} refused" + (f", {errors} could not be checked" if errors else ""))
    return 1 if refused else 2 if errors else 0


if __name__ == "__main__":
    sys.exit(main())

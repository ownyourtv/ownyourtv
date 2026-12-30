"""The launcher names nothing of the ad SDK but its public face.

The SDK is a closed library the launcher takes as a published file (com.ownyourtv:sdk); what the launcher needs of it,
it asks the public face, the public classes of com.ownyourtv.sdk, and what the SDK needs of the launcher it asks the
interface com.ownyourtv.sdk.Host, which the launcher implements (LauncherHost) and names in its manifest
(com.ownyourtv.sdk.HOST). This test is written as an allow-list, so that it names nothing of the SDK's insides
itself: every name of the form com.ownyourtv.<package> in the launcher's files (its Java, its tests, its resources and
manifests, its Gradle and R8 files, in code, strings and comments alike, dotted or as a path) must be one of the
launcher's own packages (com.ownyourtv.launcher, its update and setup modules) or the face: com.ownyourtv.sdk followed
by one of the face's classes, or by the manifest key HOST; or the published file's place in a repository
(com/ownyourtv/sdk/<version>/...). The folder must hold files, so that a moved folder fails instead of passing on
nothing.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]
LAUNCHER = ROOT / "launcher"
APP_JAVA = LAUNCHER / "app/src/main/java"
# The launcher's own packages under com.ownyourtv: the app's, and its two modules'.
OWN_PACKAGES = frozenset(("launcher", "update", "setup"))
# The SDK's public face: the only SDK names the launcher may name (five classes, and Host), and the key
# under which the launcher's manifest names its Host.
SDK_FACE = frozenset(("Host", "HomePlacement", "HomeSlot", "OwnYourTvSdk", "AdvertisingRow", "SponsoredScreensaver"))
SDK_MANIFEST_KEYS = frozenset(("HOST",))
# A name under com.ownyourtv, dotted (Java, XML) or as a path (com/ownyourtv/...), with the part after it.
NAME = re.compile(r"\bcom([./])ownyourtv\1(\*|\w+)(?:\1(\*|\w+))?")
# The launcher's text files; build output and Gradle's own folders are not the launcher's.
TEXT = frozenset((".java", ".xml", ".gradle", ".pro", ".txt", ".json", ".properties", ".sh", ".ps1"))
SKIPPED = frozenset(("build", ".gradle"))


def launcher_files():
    files = sorted(path for path in LAUNCHER.rglob("*")
                   if path.is_file() and path.suffix in TEXT and not SKIPPED & set(path.relative_to(LAUNCHER).parts))
    if not any(path.suffix == ".java" for path in files):
        raise AssertionError("no Java file under launcher/")
    return files


def findings(text):
    """Each line of {text} that names something under com.ownyourtv that is neither the launcher's nor the SDK's
    face, as "line N: what"."""
    found = []
    for number, line in enumerate(text.splitlines(), 1):
        for match in NAME.finditer(line):
            package, inside = match.group(2), match.group(3)
            if package in OWN_PACKAGES:
                continue
            if package == "sdk" and inside in SDK_FACE | SDK_MANIFEST_KEYS:
                continue
            if package == "sdk" and match.group(1) == "/" and (inside is None or inside[0].isdigit()):
                continue                    # the published file's place: com/ownyourtv/sdk/<version>/...
            found.append("line %d: %s" % (number, match.group(0)))
    return found


class LauncherNamesOnlyTheFaceTest(unittest.TestCase):
    def test_the_launchers_files_are_read(self):
        files = {path.relative_to(LAUNCHER).as_posix() for path in launcher_files()}
        for name in ("app/src/main/java/com/ownyourtv/launcher/LauncherHost.java",
                     "app/src/main/java/com/ownyourtv/launcher/HomeAdHost.java",
                     "app/src/main/java/com/gathin/tvhome/MainActivity.java", "app/src/main/AndroidManifest.xml",
                     "app/build.gradle", "update/src/main/java/com/ownyourtv/update/Updater.java",
                     "setup/src/main/java/com/ownyourtv/setup/HomeSetupRun.java"):
            self.assertIn(name, files)
        # The app holds only the launcher's packages: none of the SDK's comes with its source.
        self.assertEqual({"com/ownyourtv/launcher", "com/gathin/tvhome"},
                         {path.parent.relative_to(APP_JAVA).as_posix() for path in APP_JAVA.rglob("*.java")})

    def test_no_launcher_file_names_the_sdk_but_its_face(self):
        problems = []
        for path in launcher_files():
            for finding in findings(path.read_text(encoding="utf-8", errors="replace")):
                problems.append("%s %s" % (path.relative_to(ROOT).as_posix(), finding))
        self.assertEqual([], problems)

    def test_the_face_is_named_where_the_launcher_uses_it(self):
        named = set()
        for path in launcher_files():
            for match in NAME.finditer(path.read_text(encoding="utf-8", errors="replace")):
                if match.group(2) == "sdk" and match.group(1) == ".":
                    named.add(match.group(3))
        self.assertEqual(SDK_FACE | SDK_MANIFEST_KEYS, named)

    def test_the_check_bites(self):
        for text in ("import com.ownyourtv.sdk.Inside;",
                     "import com.ownyourtv.sdk.*;",
                     "import com.ownyourtv.other.Thing;",
                     "        com.ownyourtv.sdk.inside.R.string.oytv_earnings",
                     " * see com.ownyourtv.elsewhere for the rest",
                     "    static final String EXTRA = \"com.ownyourtv.sdk.extra.LEVEL\";",
                     "        <activity android:name=\"com.ownyourtv.sdk.inside.SomePage\" />",
                     "// launcher/x/src/main/java/com/ownyourtv/other/Thing.java",
                     "// x/src/main/java/com/ownyourtv/sdk/inside/Thing.java",
                     "import com.ownyourtv.sdk;"):
            self.assertTrue(findings(text), text)
        for text in ("import com.ownyourtv.sdk.OwnYourTvSdk;", "        OwnYourTvSdk.settingsLeft(this);",
                     "        com.ownyourtv.sdk.SponsoredScreensaver.wanted(this)", "import com.ownyourtv.sdk.Host;",
                     "        <meta-data android:name=\"com.ownyourtv.sdk.HOST\" android:value=\"x\" />",
                     "import com.ownyourtv.launcher.HomeDialogs;", "import com.ownyourtv.setup.HomeSetupRun;",
                     "import com.ownyourtv.update.UpdateRules;", "package com.ownyourtv.launcher;",
                     "    applicationId 'com.ownyourtv.launcher.community'",
                     "    implementation 'com.ownyourtv:sdk:0.2.0'",
                     "    the SDK's published files (com/ownyourtv/sdk/<version>/...)",
                     "    https://sdk.ownyourtv.com/com/ownyourtv/sdk/0.2.0/sdk-0.2.0.aar",
                     " * the viewer's earnings, an ad in the tile"):
            self.assertEqual([], findings(text), text)


if __name__ == "__main__":
    unittest.main()

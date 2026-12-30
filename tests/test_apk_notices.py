"""The release APK carries the notices of everything third-party in it (OwnYourTV, go-live task C11).

launcher/oytv-notices.json lists every third-party component inside the APK; tools/oytv_notices_asset.py writes
the asset launcher/app/src/main/assets/oytv-notices.txt from it, with each licence's text taken from the
repository's own files. The release build fails when the list's Maven modules differ from what it links
(launcher/app/oytv-notices.gradle), and tools/release/release.py refuses an APK whose copy differs. These tests hold
the rest together: the asset is a fresh generation, every licence text is in it verbatim, the generator refuses what
it must, and the direct dependencies of the modules' build.gradle files, the list and THIRD_PARTY_NOTICES.md agree.
OwnYourTV's own ad SDK, com.ownyourtv:sdk, is not a third-party dependency: the app takes it as a published file,
the list does not name it and the build's check does not count it.

The ad SDK carries the notices of its own third-party parts itself, in an asset of its own that travels inside the
published library and reaches the APK beside the launcher's: the launcher's asset does not carry them again.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import contextlib
import copy
import io
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import oytv_notices_asset as gen  # noqa: E402

LAUNCHER = ROOT / "launcher"
NOTICES_MD = ROOT / "THIRD_PARTY_NOTICES.md"
BUILDS = ("app", "update", "setup")
# A dependency line of a build.gradle: its configuration and its quoted coordinates.
DEPENDENCY = re.compile(r"^\s*(\w+)\s*\(?\s*['\"]([^'\"]+:[^'\"]+:[^'\"]+)['\"]", re.M)
COORDINATES = re.compile(r"`([A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+)`")
MARKER = re.compile(r"^==== (Components|Licence text): (.+) ====$", re.M)


def the_list():
    return json.loads(gen.LIST.read_text(encoding="utf-8"))


def listed_maven():
    return [c["maven"] for c in the_list()["components"] if "maven" in c]


def direct_dependencies():
    """{coordinates: build file} of every non-test dependency the modules' build.gradle files declare."""
    found = {}
    for module in BUILDS:
        path = LAUNCHER / module / "build.gradle"
        for configuration, coordinates in DEPENDENCY.findall(path.read_text(encoding="utf-8")):
            if not configuration.startswith(("test", "androidTest")):
                found[coordinates] = path.relative_to(ROOT).as_posix()
    return found


class AssetIsGeneratedTest(unittest.TestCase):
    def setUp(self):
        self.text = gen.ASSET.read_bytes().decode("utf-8")

    def test_the_checked_in_asset_equals_a_fresh_generation(self):
        self.assertEqual(gen.ASSET.read_bytes(), gen.render(gen.load()).encode("utf-8"))

    def test_check_mode_passes_on_the_tree(self):
        result = subprocess.run([sys.executable, str(ROOT / "tools" / "oytv_notices_asset.py"), "--check"],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_lf_endings_and_one_final_newline(self):
        raw = gen.ASSET.read_bytes()
        self.assertNotIn(b"\r", raw)
        self.assertTrue(raw.endswith(b"\n") and not raw.endswith(b"\n\n"))

    def test_each_licence_file_is_in_it_verbatim(self):
        for relative in ("LICENSE", "launcher/LICENSE-APACHE-2.0.txt", "launcher/FONT-LICENSE-OFL.txt",
                         "launcher/ICONS-LICENSE-FLUENT-EMOJI.txt", "launcher/ICONS-LICENSE-MATERIAL.txt"):
            with self.subTest(file=relative):
                self.assertIn((ROOT / relative).read_text(encoding="utf-8"), self.text)

    def test_the_copyright_lines_are_there(self):
        for line in ("Copyright (c) 2026 Gathin", "Copyright (c) Microsoft Corporation.",
                     "Material Design icons by Google",
                     "Copyright 2021 The Outfit Project Authors (https://github.com/Outfitio/Outfit-Fonts)"):
            with self.subTest(line=line):
                self.assertIn(line, self.text)

    def test_one_section_per_licence_and_per_notice_in_order(self):
        data = the_list()
        expected = ([("Components", name) for name in data["licences"].values()]
                    + [("Licence text", n["title"]) for n in data["notices"].values()])
        self.assertEqual(MARKER.findall(self.text), expected)
        self.assertEqual(len(re.findall(r"^====", self.text, re.M)), len(expected))

    def test_every_maven_module_is_named_in_it(self):
        for coordinates in listed_maven():
            with self.subTest(module=coordinates):
                self.assertIn("\n  " + coordinates + "\n", self.text)


class SdkNoticesTest(unittest.TestCase):
    """The SDK's own notices travel in its published library, not in the launcher's asset."""

    def test_the_launcher_s_asset_does_not_carry_it_twice(self):
        # One home for each notice: the launcher's list does not name what the SDK carries (the QR encoder's).
        self.assertNotIn("Project Nayuki", gen.ASSET.read_text(encoding="utf-8"))
        self.assertNotIn("qrcodegen", gen.LIST.read_text(encoding="utf-8"))


class ListTest(unittest.TestCase):
    def test_copyright_lines_only_on_the_components_in_the_repository(self):
        # No POM in the release graph states a copyright line, so no Maven entry carries one.
        for component in the_list()["components"]:
            with self.subTest(component=component["name"]):
                self.assertEqual("copyright" in component, "paths" in component)

    def test_every_direct_dependency_is_listed_and_in_the_notices(self):
        md = NOTICES_MD.read_text(encoding="utf-8")
        direct = direct_dependencies()
        self.assertEqual(sorted(direct), ["androidx.dynamicanimation:dynamicanimation:1.0.0",
                                          "androidx.recyclerview:recyclerview:1.3.2", "dev.mobile:dadb:2.0.0"])
        for coordinates, build in direct.items():
            with self.subTest(dependency=coordinates, build=build):
                self.assertIn(coordinates, listed_maven())
                self.assertIn(f"`{coordinates}`", md)

    def test_our_own_sdk_is_not_a_third_party_dependency(self):
        build = (LAUNCHER / "app" / "build.gradle").read_text(encoding="utf-8")
        self.assertIn("implementation oytvSdk.module", build)
        self.assertEqual([], [m for m in listed_maven() if m.startswith("com.ownyourtv:")])
        self.assertNotIn("com.ownyourtv:", NOTICES_MD.read_text(encoding="utf-8"))
        guard = (LAUNCHER / "app" / "oytv-notices.gradle").read_text(encoding="utf-8")
        self.assertIn("&& !(id.group == 'com.ownyourtv' && id.module == 'sdk')", guard)

    def test_the_list_and_the_notices_name_the_same_modules(self):
        in_md = set(COORDINATES.findall(NOTICES_MD.read_text(encoding="utf-8")))
        self.assertEqual(sorted(in_md), sorted(listed_maven()))

    def test_the_release_build_applies_the_guard(self):
        build = (LAUNCHER / "app" / "build.gradle").read_text(encoding="utf-8")
        self.assertEqual(re.findall(r"^apply from: '([^']+)'$", build, re.M),
                         ["oytv-whose-build.gradle", "oytv-stamp.gradle", "oytv-notices.gradle"])
        guard = (LAUNCHER / "app" / "oytv-notices.gradle").read_text(encoding="utf-8")
        self.assertIn("releaseRuntimeClasspath", guard)
        self.assertIn("rootProject.file('oytv-notices.json')", guard)
        self.assertIn("it.name == 'preReleaseBuild'", guard)


class TempList:
    """A copy of the real list in a temporary directory, to break one thing at a time."""

    def __init__(self, test):
        self.dir = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.dir, ignore_errors=True)
        self.data = copy.deepcopy(the_list())
        self.path = self.dir / "oytv-notices.json"
        self.asset = self.dir / "assets" / "oytv-notices.txt"

    def component(self, name):
        return next(c for c in self.data["components"] if c["name"] == name)

    def run(self, *argv):
        self.path.write_text(json.dumps(self.data), encoding="utf-8")
        with contextlib.redirect_stderr(io.StringIO()):
            return gen.main(list(argv), list_path=self.path, root=ROOT, asset_path=self.asset)


class GeneratorTest(unittest.TestCase):
    def assertRefused(self, t, words):
        self.assertEqual(t.run(), 1)
        self.assertFalse(t.asset.exists(), "a refused generation wrote the asset")
        with self.assertRaises(gen.Refused) as caught:
            gen.load(t.path, ROOT)
        self.assertIn(words, str(caught.exception))

    def test_the_same_input_gives_the_same_bytes(self):
        t = TempList(self)
        self.assertEqual(t.run(), 0)
        self.assertEqual(t.asset.read_bytes(), gen.ASSET.read_bytes())

    def test_check_mode_fails_on_a_stale_asset(self):
        t = TempList(self)
        t.asset.parent.mkdir()
        t.asset.write_text("stale\n", encoding="utf-8")
        self.assertEqual(t.run("--check"), 1)
        self.assertEqual(t.asset.read_text(encoding="utf-8"), "stale\n")
        self.assertEqual(t.run(), 0)
        self.assertEqual(t.run("--check"), 0)

    def test_unknown_licence(self):
        t = TempList(self)
        t.component("dadb")["licence"] = "GPL-3.0"
        self.assertRefused(t, "unknown licence 'GPL-3.0'")

    def test_unknown_notice(self):
        t = TempList(self)
        t.component("dadb")["notice"] = "nowhere"
        self.assertRefused(t, "unknown notice 'nowhere'")

    def test_a_copyright_line_its_notice_does_not_hold(self):
        t = TempList(self)
        t.component("dadb")["copyright"] = "Copyright (c) Someone"
        self.assertRefused(t, "copyright line is not in the text of notice apache-2.0")

    def test_a_path_that_does_not_exist(self):
        t = TempList(self)
        t.component("Outfit")["paths"] = ["launcher/app/src/main/res/font/no-such.ttf"]
        self.assertRefused(t, "no such path")

    def test_a_module_listed_twice(self):
        t = TempList(self)
        twin = dict(t.component("dadb"), name="dadb again", maven="dev.mobile:dadb:1.0.0")
        t.data["components"].append(twin)
        self.assertRefused(t, "dev.mobile:dadb is listed twice")

    def test_maven_without_a_version(self):
        t = TempList(self)
        t.component("dadb")["maven"] = "dev.mobile:dadb"
        self.assertRefused(t, "group:artifact:version")

    def test_a_notice_no_component_uses(self):
        t = TempList(self)
        t.data["components"] = [c for c in t.data["components"] if c["notice"] != "fluent-emoji"]
        self.assertRefused(t, "notice fluent-emoji: no component uses it")

    def test_a_notice_file_that_is_missing(self):
        t = TempList(self)
        t.data["notices"]["outfit"]["file"] = "launcher/NO-SUCH-LICENSE.txt"
        self.assertRefused(t, "no file launcher/NO-SUCH-LICENSE.txt")

    def test_a_marker_line_inside_a_text(self):
        t = TempList(self)
        text = t.dir / "MARKED.txt"
        text.write_text("A licence.\n==== Licence text: forged ====\n", encoding="utf-8")
        t.data["notices"]["outfit"]["file"] = str(text)   # an absolute path: the root does not apply
        self.assertRefused(t, "section marker")


if __name__ == "__main__":
    unittest.main()

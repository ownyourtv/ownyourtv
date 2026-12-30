"""The TV's clean-up asset (OwnYourTV, D.b step 3): launcher/setup/src/main/assets/oytv-cleanup.json.

tools/oytv_cleanup_asset.py writes it from launcher/setup/cleanup-models.json and each tagged folder's
examples/<folder>/debloat.txt and config.json. On the TV there is no agent to judge an app, so the asset is
all the TV knows: these tests hold it equal to a fresh generation, check every refusal of the generator, pin the
test box's entry, and check that nothing the folder's README or list says is kept by choice is switched off
without the viewer ticking it.
"""
import contextlib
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
import oytv_cleanup_asset as gen  # noqa: E402

BOX = "xiaomi-mitv-afmu0"


def write_folder(examples, folder, debloat, readme=None, config=None):
    path = examples / folder
    path.mkdir(parents=True)
    (path / "debloat.txt").write_text(debloat, encoding="utf-8")
    if readme is not None:
        (path / "README.md").write_text(readme, encoding="utf-8")
    if config is not None:
        (path / "config.json").write_text(json.dumps(config), encoding="utf-8")


def model(folder="tv-a", device="dev", name="Model A", family=None):
    entry = {"folder": folder, "device": device, "model": name}
    if family is not None:
        entry["family"] = family
    return entry


class TempInput:
    """An examples folder and a models file in a temporary directory."""

    def __init__(self, test):
        self.dir = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.dir, ignore_errors=True)
        self.examples = self.dir / "examples"
        self.examples.mkdir()
        self.models = self.dir / "cleanup-models.json"
        self.asset = self.dir / "assets" / "oytv-cleanup.json"

    def tag(self, *entries):
        self.models.write_text(json.dumps({"models": list(entries)}), encoding="utf-8")

    def run(self, *argv):
        with contextlib.redirect_stderr(io.StringIO()):
            return gen.main(list(argv), models_path=self.models, examples=self.examples, asset_path=self.asset)


class AssetIsGeneratedTest(unittest.TestCase):
    def test_the_checked_in_asset_equals_a_fresh_generation(self):
        self.assertEqual(gen.ASSET.read_bytes(), gen.render(gen.generate()).encode("utf-8"))

    def test_check_mode_passes_on_the_tree(self):
        result = subprocess.run([sys.executable, str(ROOT / "tools" / "oytv_cleanup_asset.py"), "--check"],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_check_mode_fails_on_a_stale_asset(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n")
        t.tag(model())
        t.asset.parent.mkdir()
        t.asset.write_text("{}\n", encoding="utf-8")
        self.assertEqual(t.run("--check"), 1)
        self.assertEqual(t.asset.read_text(encoding="utf-8"), "{}\n")
        self.assertEqual(t.run(), 0)
        self.assertEqual(t.run("--check"), 0)

    def test_core_pattern_is_disable_sh_s(self):
        text = (ROOT / "tools" / "disable.sh").read_text(encoding="utf-8")
        self.assertEqual(re.search(r"^CORE_RE='([^']+)'$", text, re.M).group(1), gen.CORE_RE)
        self.assertEqual(re.search(r"^CORE_OK='([^']+)'$", text, re.M).group(1), gen.CORE_OK)

    def test_leave_outs_are_the_setup_module_s(self):
        java = (ROOT / "launcher" / "setup" / "src" / "main" / "java" / "com" / "ownyourtv" / "setup"
                / "StockLaunchers.java").read_text(encoding="utf-8")
        known = re.search(r"KNOWN = Collections\.unmodifiableList\(Arrays\.asList\((.*?)\)\);", java, re.S).group(1)
        self.assertEqual(tuple(re.findall(r'"([^"]+)"', known)), gen.STOCK_LAUNCHERS)
        self.assertEqual(re.search(r'SETUP_HELPER = "([^"]+)";', java).group(1), gen.SETUP_HELPER)


class GenerationTest(unittest.TestCase):
    def test_leave_outs_family_and_list_order(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "﻿# header\r\n"
                     "com.example.one    # a comment\r\n"
                     "com.ownyourtv.launcher\r\n"
                     "com.ownyourtv.launcher.community\r\n"
                     "com.google.android.tungsten.setupwraith\r\n"
                     "com.mitv.tvhome\r\n"
                     "# com.example.commented\r\n"
                     "com.example.cast\r\n"
                     "com.example.two\r\n",
                     config={"app_keys": ["KEYCODE_BUTTON_3:com.example.kept"], "dock_apps": []})
        t.tag(model(family=[{"group": "casting", "label": "Casting", "packages": ["com.example.cast"]}]))
        self.assertEqual(t.run(), 0)
        asset = json.loads(t.asset.read_text(encoding="utf-8"))
        self.assertEqual(asset["version"], 1)
        (entry,) = asset["models"]
        self.assertEqual(entry["packages"], ["com.example.one", "com.example.two"])
        self.assertEqual(entry["family"], [{"group": "casting", "label": "Casting", "packages": ["com.example.cast"]}])
        self.assertEqual(entry["app_keys"], ["KEYCODE_BUTTON_3:com.example.kept"])
        self.assertTrue(t.asset.read_bytes().endswith(b"}\n"))

    def test_theme_config_is_not_read(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n")
        theme = t.examples / "tv-a" / "theme"
        theme.mkdir()
        (theme / "config.json").write_text(json.dumps({"app_keys": ["KEYCODE_BUTTON_3:com.example.one"]}),
                                           encoding="utf-8")
        t.tag(model())
        self.assertEqual(t.run(), 0)
        self.assertEqual(json.loads(t.asset.read_text(encoding="utf-8"))["models"][0]["app_keys"], [])


class RefusalTest(unittest.TestCase):
    def assertRefused(self, t, words):
        self.assertEqual(t.run(), 1)
        self.assertFalse(t.asset.exists(), "a refused generation wrote the asset")
        with self.assertRaises(gen.Refused) as caught:
            gen.generate(t.models, t.examples)
        self.assertIn(words, str(caught.exception))

    def test_missing_folder(self):
        t = TempInput(self)
        t.tag(model(folder="no-such-tv"))
        self.assertRefused(t, "no folder examples/no-such-tv")

    def test_family_package_not_an_active_line(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n# com.example.cast\n")
        t.tag(model(family=[{"group": "casting", "label": "Casting", "packages": ["com.example.cast"]}]))
        self.assertRefused(t, "com.example.cast is not an active line")

    def test_core_package_in_the_list(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\ncom.android.permissioncontroller\n")
        t.tag(model())
        self.assertRefused(t, "com.android.permissioncontroller")

    def test_core_ok_providers_pass(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.android.providers.calendar\n")
        t.tag(model())
        self.assertEqual(t.run(), 0)

    def test_malformed_name_in_the_list(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\nnot-a-package\n")
        t.tag(model())
        self.assertRefused(t, "not a package name in its list: not-a-package")

    def test_malformed_name_in_a_family_group(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n")
        t.tag(model(family=[{"group": "g", "label": "G", "packages": ["com.example;reboot"]}]))
        self.assertRefused(t, "not a package name")

    def test_app_keys_target_switched_off_by_the_list(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n",
                     config={"app_keys": ["scan:425:com.example.one"]})
        t.tag(model())
        self.assertRefused(t, "opens com.example.one")

    def test_app_keys_target_switched_off_by_a_family_group(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\ncom.example.cast\n",
                     config={"app_keys": ["hold:KEYCODE_BUTTON_8:com.example.cast/.Main"]})
        t.tag(model(family=[{"group": "casting", "label": "Casting", "packages": ["com.example.cast"]}]))
        self.assertRefused(t, "opens com.example.cast")

    def test_cvte_package_in_the_list(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n# com.cvte.tv.launcher.app  # stock launcher\n")
        t.tag(model())
        self.assertRefused(t, "CVTE board")

    def test_cvte_package_in_the_readme(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n", readme="Its menu is `com.cvte.tv.setting`.\n")
        t.tag(model())
        self.assertRefused(t, "CVTE board")

    def test_duplicate_device_and_model(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n")
        write_folder(t.examples, "tv-b", "com.example.two\n")
        t.tag(model(folder="tv-a"), model(folder="tv-b"))
        self.assertRefused(t, "tagged twice")

    def test_same_device_other_model_passes(self):
        t = TempInput(self)
        write_folder(t.examples, "tv-a", "com.example.one\n")
        write_folder(t.examples, "tv-b", "com.example.two\n")
        t.tag(model(folder="tv-a"), model(folder="tv-b", name="Model B"))
        self.assertEqual(t.run(), 0)


class TestBoxEntryTest(unittest.TestCase):
    def setUp(self):
        (self.entry,) = [m for m in gen.generate()["models"] if m["folder"] == BOX]

    def test_identity(self):
        self.assertEqual((self.entry["device"], self.entry["model"]), ("twilight", "MiTV-AFMU0"))

    def test_fifteen_base_packages(self):
        self.assertEqual(len(self.entry["packages"]), 15, self.entry["packages"])
        for left_out in gen.LEAVE_OUT:
            self.assertNotIn(left_out, self.entry["packages"])

    def test_three_groups(self):
        self.assertEqual([g["group"] for g in self.entry["family"]], ["casting", "streaming", "usb_media"])
        self.assertEqual([g["packages"] for g in self.entry["family"]], [
            ["com.xiaomi.mitv.smartshare", "com.xiaomi.wfdsinkhelperservice", "com.xiaomi.mi_connect_service"],
            ["com.disney.disneyplus", "com.wbd.hbomax", "com.google.android.youtube.tvmusic"],
            ["com.mitv.gallery", "com.mitv.videoplayer", "com.xiaomi.mitv.mediaexplorer"],
        ])

    def test_three_app_keys(self):
        self.assertEqual(self.entry["app_keys"], [
            "KEYCODE_BUTTON_3:com.google.android.youtube.tv",
            "KEYCODE_BUTTON_7:com.amazon.amazonvideo.livingroom",
            "KEYCODE_ALL_APPS:home",
        ])


# Wording a README or list comment uses for a package someone keeps on purpose: "Kept by choice: ...",
# "comment out the lines for any of these you want to keep", "KEPT ON here", "kept enabled here",
# "the second unit kept it", "Personal choice: ...", "Leave alone: ...".
KEEP = re.compile(r"\b(kept|keep|keeps|keeping|personal choice|leave alone|left alone)\b", re.I)
NAME = re.compile(r"[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+")


def readme_units(text):
    """Paragraphs and bullets of a Markdown file, each as one string."""
    units, current = [], []
    for line in text.splitlines():
        starts = re.match(r"^\s*([-*]|\d+\.)\s", line) or line.startswith("#")
        if not line.strip() or starts:
            if current:
                units.append(" ".join(current))
            current = [line] if line.strip() else []
        else:
            current.append(line)
    if current:
        units.append(" ".join(current))
    return units


def list_named_as_kept(text):
    """Package names a debloat list's comments name as kept by choice: those in a comment paragraph (or a
    "# - " bullet) with keep wording, those on an active line whose own comment has it, and the active lines of
    a section whose heading says "Personal choice" (up to the next blank line)."""
    named = set()
    unit, section_kept = [], False

    def close():
        if unit and KEEP.search(" ".join(unit)):
            named.update(NAME.findall(" ".join(unit)))
        unit.clear()

    for raw in text.lstrip("﻿").splitlines():
        line = raw.rstrip("\r")
        stripped = line.strip()
        if not stripped:
            close()
            section_kept = False
        elif stripped.startswith("#"):
            body = stripped.lstrip("#").strip()
            if not body or body.startswith("- "):
                close()
            if body:
                unit.append(body)
            if re.search(r"personal choice", body, re.I):
                section_kept = True
        else:
            close()
            package = gen.active_lines(line)
            comment = line.split("#", 1)[1] if "#" in line else ""
            if package and (section_kept or KEEP.search(comment)):
                named.add(package[0])
    close()
    return named


class TaggingTest(unittest.TestCase):
    """Every package a tagged folder names as kept by choice is a family group (the viewer ticks it) or not an
    active line (the list never switches it off)."""

    def test_kept_by_choice_is_family_or_not_active(self):
        for entry in json.loads(gen.MODELS.read_text(encoding="utf-8"))["models"]:
            folder = ROOT / "examples" / entry["folder"]
            list_text = (folder / "debloat.txt").read_text(encoding="utf-8")
            readme = folder / "README.md"
            named = list_named_as_kept(list_text)
            if readme.is_file():
                for unit in readme_units(readme.read_text(encoding="utf-8")):
                    if KEEP.search(unit):
                        named.update(NAME.findall(unit))
            active = set(gen.active_lines(list_text))
            family = {p for g in entry.get("family", []) for p in g["packages"]}
            with self.subTest(folder=entry["folder"]):
                self.assertEqual(sorted(n for n in named if n in active and n not in family), [])

    def test_the_box_s_kept_wording_is_found(self):
        folder = ROOT / "examples" / BOX
        named = list_named_as_kept((folder / "debloat.txt").read_text(encoding="utf-8"))
        for unit in readme_units((folder / "README.md").read_text(encoding="utf-8")):
            if KEEP.search(unit):
                named.update(NAME.findall(unit))
        for package in ("com.google.android.katniss", "com.xiaomi.mitv.smartshare",
                        "com.google.android.youtube.tvmusic", "com.mitv.gallery", "com.mitv.videoplayer",
                        "com.xiaomi.mitv.mediaexplorer", "com.netflix.ninja", "com.truedmp.idtv"):
            self.assertIn(package, named)


if __name__ == "__main__":
    unittest.main()

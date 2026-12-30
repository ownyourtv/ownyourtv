"""The launcher's build is its own three modules, and no add-on folder is part of this repo.

CleanYourTV's add-ons live in its repository (FORK.md). Nothing here builds one, and a path under a folder that is
not in this repo leads nowhere.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LAUNCHER = ROOT / "launcher"
TEXT = {".gradle", ".kts", ".java", ".kt", ".xml", ".properties", ".sh", ".ps1", ".pro", ".md"}


class AddonIsolationTest(unittest.TestCase):
    def test_core_build_does_not_include_addons(self):
        read = 0
        for name in ("settings.gradle", "settings.gradle.kts"):
            settings = LAUNCHER / name
            if settings.is_file():
                read += 1
                text = settings.read_text(encoding="utf-8")
                self.assertNotIn("addons", text, f"launcher/{name} must not include add-ons")
                # OwnYourTV fork: the update module (launcher/update, P13) and the setup module (launcher/setup,
                # step D.b) are part of the core build, by design. The ad SDK is a published library file, never a
                # module of this build (tests/test_sdk_stamp.py runs the settings).
                self.assertEqual(re.findall(r"include\s*\(?\s*['\"]([^'\"]+)", text),
                                 [":app", ":update", ":setup"],
                                 "the core build is the launcher app and the OwnYourTV update and setup modules")
        self.assertEqual(1, read, "launcher/ has no settings file to read, or two")

    def test_launcher_never_references_addons(self):
        for path in LAUNCHER.rglob("*"):
            if not path.is_file() or path.suffix not in TEXT or "build" in path.relative_to(LAUNCHER).parts:
                continue
            text = path.read_text(encoding="utf-8", errors="ignore")
            self.assertNotRegex(text, r"(\.\./)+addons/|\baddons/", f"{path.relative_to(ROOT)} refers to addons/")

    def test_there_is_no_add_on_folder(self):
        self.assertFalse((ROOT / "addons").exists(), "add-ons live in CleanYourTV's repository, not here")


if __name__ == "__main__":
    unittest.main()

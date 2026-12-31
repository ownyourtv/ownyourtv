"""The setup assistant's module (launcher/setup) agrees with the computer route and stays apart.

The assistant on the TV and the computer route (launcher/build-and-install.sh, PROMPT.md) must treat a TV alike: the
same four stock launchers, the same setup helper, the same Home component. The module talks to the TV's ADB through
the library dadb, a Kotlin library whose class AdbConnection is not an API it promises to keep: so only DadbShell
may import it, the version is pinned exactly, and THIRD_PARTY_NOTICES.md names every library it links. The
OwnYourTV modules (update, setup) never import one another or the ad SDK's face; only the app depends on them and on
the SDK (a published library file). And Setup runs only with the viewer at its dialog: no boot receiver, and one job in
the app (SetupResumeJob), which only brings OwnYourTV to the front after the setup's own restart.

The module has no Home component of its own (the launcher passes its own); the component the script sets is held
equal to the app's Home activity here, and the module's JVM tests use that same component. The script reads the
application ID out of the APK it installs, so the official app's ID (tools/launcher_package.py) is put in for it.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
from pathlib import Path
import re
import sys
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from launcher_package import OFFICIAL  # noqa: E402

LAUNCHER = ROOT / "launcher"
MODULE = LAUNCHER / "setup"
JAVA = MODULE / "src/main/java/com/ownyourtv/setup"
SCRIPT = LAUNCHER / "build-and-install.sh"
NOTICES = ROOT / "THIRD_PARTY_NOTICES.md"
A = "{http://schemas.android.com/apk/res/android}"
# The app's one job for Setup.
RESUME_JOB = "com.ownyourtv.launcher.SetupResumeJob"
# The OwnYourTV modules and the Java packages of each.
MODULES = {"update": ("update",), "setup": ("setup",)}
# The ad SDK's face (com.ownyourtv.sdk), which only the app may import: the SDK is a library file, not a module here.
SDK_FACE = "sdk"
# Every library dadb 2.0.0 links into the APK (Gradle's releaseRuntimeClasspath for the module).
LINKED = (("dadb", "2.0.0"), ("okio", "2.10.0"), ("kotlin-stdlib", "1.9.20"), ("kotlin-stdlib-jdk7", "1.9.20"),
          ("kotlin-stdlib-jdk8", "1.9.20"), ("annotations", "13.0"))


def java_strings(path, name):
    """The string literals of the Java constant `name` (a single string or a list of them)."""
    text = path.read_text(encoding="utf-8")
    match = re.search(r"\b" + re.escape(name) + r"\s*=\s*(.*?);", text, re.DOTALL)
    if not match:
        raise AssertionError(f"{name} not found in {path.name}")
    return re.findall(r'"([^"]*)"', match.group(1))


def script_value(name):
    match = re.search(r"^" + re.escape(name) + r'="?([^"\n]*)"?$', SCRIPT.read_text(encoding="utf-8"), re.MULTILINE)
    if not match:
        raise AssertionError(f"{name} not found in {SCRIPT.name}")
    return match.group(1)


def java_files(root):
    return [p for p in root.rglob("*.java") if "build" not in p.relative_to(LAUNCHER).parts]


class HomeSetupModuleTest(unittest.TestCase):
    def test_the_stock_launchers_are_the_scripts(self):
        self.assertEqual(java_strings(JAVA / "StockLaunchers.java", "KNOWN"),
                         script_value("KNOWN_STOCK_LAUNCHERS").split())

    def test_the_refused_devices_are_the_scripts(self):
        refused = java_strings(JAVA / "StockLaunchers.java", "REFUSED_DEVICES")
        self.assertIn("R4_GTV", refused)
        self.assertEqual(refused, script_value("REFUSED_DEVICES").split())
        ps1 = (LAUNCHER / "build-and-install.ps1").read_text(encoding="utf-8-sig")
        listed = re.search(r"\$refusedDevices = @\((.*?)\)", ps1).group(1)
        self.assertEqual(refused, re.findall(r"'([^']+)'", listed))

    def test_the_setup_helper_is_the_scripts(self):
        helper = java_strings(JAVA / "StockLaunchers.java", "SETUP_HELPER")
        self.assertEqual(helper, ["com.google.android.tungsten.setupwraith"])
        self.assertIn(helper[0], SCRIPT.read_text(encoding="utf-8"))

    def test_the_home_component_is_the_scripts_and_the_apps(self):
        home = script_value("LAUNCHER_HOME").replace("$LAUNCHER_PKG", OFFICIAL)
        self.assertEqual(home, "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity")
        # The official build's applicationId: launcher/app/oytv-whose-build.gradle decides the id, and build.gradle
        # takes it from there (tests/test_whose_build.py holds that wiring).
        gradle = (LAUNCHER / "app/oytv-whose-build.gradle").read_text(encoding="utf-8")
        self.assertIn(f"def OFFICIAL_ID = '{OFFICIAL}'", gradle, "the official build's applicationId")
        root = ET.parse(LAUNCHER / "app/src/main/AndroidManifest.xml").getroot()
        main = [a for a in root.iter("activity") if a.get(A + "name") == ".MainActivity"]
        self.assertEqual(len(main), 1)
        categories = {c.get(A + "name") for c in main[0].iter("category")}
        self.assertIn("android.intent.category.HOME", categories, "MainActivity answers HOME")
        tests = MODULE / "src/test/java/com/ownyourtv/setup"
        for name in ("HomeSetupRunTest.java", "HomeSetupRulesTest.java", "HomeSetupCommandsTest.java"):
            with self.subTest(test=name):
                self.assertEqual(java_strings(tests / name, "OURS_HOME"), [home])

    def test_no_boot_receiver_for_setup_and_one_job_that_only_opens_ownyourtv(self):
        # The setup itself runs with the viewer at the dialog. The one thing done without: after the setup's restart
        # SetupResumeJob starts OwnYourTV once. The update process's receiver schedules it, so no process starts with
        # the TV for it.
        module_manifest = ET.parse(MODULE / "src/main/AndroidManifest.xml").getroot()
        self.assertIsNone(module_manifest.find("application"), "the module declares no component")
        for path in java_files(MODULE / "src/main"):
            with self.subTest(file=path.name):
                self.assertNotRegex(path.read_text(encoding="utf-8"),
                                    r"BOOT_COMPLETED|BroadcastReceiver|JobService|JobScheduler|WorkManager")
        app = ET.parse(LAUNCHER / "app/src/main/AndroidManifest.xml").getroot()
        for component in list(app.iter("receiver")) + list(app.iter("service")):
            name = component.get(A + "name") or ""
            with self.subTest(component=name):
                self.assertNotIn("HomeSetup", name)
                actions = {a.get(A + "name") for a in component.iter("action")}
                if "android.intent.action.BOOT_COMPLETED" in actions:
                    self.assertNotRegex(name, r"(?i)setup", "a boot receiver for Setup")

    def test_the_dialog_is_not_a_home_and_starts_nothing_by_itself(self):
        # The launcher side (D.b step 2) adds one dialog: it never answers Home. Setup has no receiver in the app, and
        # its one service is the job that opens OwnYourTV after the restart.
        app = ET.parse(LAUNCHER / "app/src/main/AndroidManifest.xml").getroot()
        dialogs = [a for a in app.iter("activity") if a.get(A + "name") == "com.ownyourtv.launcher.HomeSetupActivity"]
        self.assertEqual(len(dialogs), 1)
        self.assertEqual("false", dialogs[0].get(A + "exported"))
        self.assertEqual([], list(dialogs[0].iter("intent-filter")), "the dialog has no intent filter")
        categories = {c.get(A + "name") for c in dialogs[0].iter("category")}
        self.assertNotIn("android.intent.category.HOME", categories)
        names = [c.get(A + "name") or "" for c in list(app.iter("receiver")) + list(app.iter("service"))]
        self.assertEqual([RESUME_JOB], [n for n in names if "Setup" in n])
        job = [s for s in app.iter("service") if s.get(A + "name") == RESUME_JOB][0]
        self.assertEqual("false", job.get(A + "exported"))
        self.assertEqual("android.permission.BIND_JOB_SERVICE", job.get(A + "permission"))
        self.assertIsNone(job.get(A + "process"), "the main process knows whether the viewer opened the setup")
        self.assertEqual([], list(job.iter("intent-filter")))
        java = (LAUNCHER / "app/src/main/java/com/ownyourtv/launcher/SetupResumeJob.java").read_text(encoding="utf-8")
        self.assertIn("shell.openRemembered();", java, "the TV never asks with nobody at the screen")
        self.assertNotRegex(java, r"HomeSetupRun\b|startActivity|\.open\(\)", "it runs no part of the setup itself")
        app_java = LAUNCHER / "app/src/main/java/com/ownyourtv/launcher"
        for path in sorted(app_java.glob("HomeSetup*.java")):
            with self.subTest(file=path.name):
                self.assertNotRegex(path.read_text(encoding="utf-8"),
                                    r"BOOT_COMPLETED|BroadcastReceiver|JobService|JobScheduler|WorkManager")

    def test_the_core_build_includes_the_module(self):
        settings = (LAUNCHER / "settings.gradle").read_text(encoding="utf-8")
        self.assertIn("include ':setup'", settings)
        app = (LAUNCHER / "app/build.gradle").read_text(encoding="utf-8")
        self.assertIn("implementation project(':setup')", app)

    def test_only_dadb_shell_names_the_library(self):
        importers = sorted(p.relative_to(ROOT).as_posix() for p in java_files(LAUNCHER)
                           if re.search(r"^\s*import\s+(static\s+)?dadb\.", p.read_text(encoding="utf-8"),
                                        re.MULTILINE))
        self.assertEqual(importers, ["launcher/setup/src/main/java/com/ownyourtv/setup/DadbShell.java"])
        for path in java_files(LAUNCHER):
            if path.name == "DadbShell.java":
                continue
            with self.subTest(file=path.name):
                self.assertNotRegex(path.read_text(encoding="utf-8"), r"\bdadb\.[A-Z]",
                                    "a dadb class named outside DadbShell")

    def test_no_module_imports_another(self):
        for module in MODULES:
            others = "|".join(m for m in MODULES if m != module)
            packages = "|".join([p for m, ps in MODULES.items() if m != module for p in ps] + [SDK_FACE])
            pattern = re.compile(r"^\s*import\s+(static\s+)?com\.ownyourtv\.(" + packages + r")\b", re.MULTILINE)
            for path in java_files(LAUNCHER / module):
                with self.subTest(file=path.relative_to(ROOT).as_posix()):
                    self.assertNotRegex(path.read_text(encoding="utf-8"), pattern)
            gradle = (LAUNCHER / module / "build.gradle").read_text(encoding="utf-8")
            with self.subTest(build=module):
                self.assertNotRegex(gradle, r"project\(\s*['\"]:(app|" + others + r")['\"]")

    def test_dadb_is_pinned_exactly(self):
        gradle = (MODULE / "build.gradle").read_text(encoding="utf-8")
        self.assertEqual(re.findall(r"dev\.mobile:dadb:([^'\"]+)", gradle), ["2.0.0"])
        self.assertIn("implementation 'dev.mobile:dadb:2.0.0'", gradle)
        for path in LAUNCHER.rglob("build.gradle"):
            if path.parent == MODULE or "build" in path.relative_to(LAUNCHER).parts[:-1]:
                continue
            with self.subTest(file=path.relative_to(ROOT).as_posix()):
                self.assertNotIn("dadb", path.read_text(encoding="utf-8"))

    def test_the_notices_name_every_linked_library(self):
        text = NOTICES.read_text(encoding="utf-8")
        for artifact, version in LINKED:
            with self.subTest(library=artifact):
                self.assertRegex(text, r"`[\w.]+:" + re.escape(artifact) + ":" + re.escape(version) + "`")
        self.assertIn("Apache License", text)
        licence = LAUNCHER / "LICENSE-APACHE-2.0.txt"
        self.assertIn("(launcher/LICENSE-APACHE-2.0.txt)", text, "the notices link the full licence text")
        self.assertTrue(licence.is_file())
        full = licence.read_text(encoding="utf-8")
        self.assertIn("Version 2.0, January 2004", full)
        self.assertIn("END OF TERMS AND CONDITIONS", full)


if __name__ == "__main__":
    unittest.main()

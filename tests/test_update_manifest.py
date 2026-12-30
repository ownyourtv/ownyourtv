"""The launcher's updater keeps what it needs to install the next release (P13; contract section 8).

A release that lost any of these can never be replaced by a later one over the air: only ADB could fix the TVs that
installed it. So the release build must keep:

  * the permissions: INTERNET (the release call and the file), ACCESS_NETWORK_STATE (Android refuses to schedule a
    job with a network constraint without it), REQUEST_INSTALL_PACKAGES (to hand the file to the installer),
    UPDATE_PACKAGES_WITHOUT_USER_ACTION (to install without asking where Android allows it) and RECEIVE_BOOT_COMPLETED
    (the run at start-up of the TV, and the daily job kept across reboots);
  * the update job and its receiver, in their own process `:update` (Android starts it by itself, so a release whose
    Home fails to start still updates), not exported, the job bound only by the system, the receiver listening for
    start-up;
  * the R8 keep rule for the update module and the two components, so the updater stays whole and apart;
  * the `appops ... REQUEST_INSTALL_PACKAGES allow` line in both install scripts, without which Android 12+ asks the
    viewer for every update.

It reads the files as declared; the box checks prove what Android does with them.
"""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "launcher/app/src/main/AndroidManifest.xml"
MODULE_MANIFEST = ROOT / "launcher/update/src/main/AndroidManifest.xml"
PROGUARD = ROOT / "launcher/app/proguard-rules.pro"
SCRIPTS = (ROOT / "launcher/build-and-install.sh", ROOT / "launcher/build-and-install.ps1")
A = "{http://schemas.android.com/apk/res/android}"
PERMISSIONS = ("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
               "android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
               "android.permission.RECEIVE_BOOT_COMPLETED")
JOB = "com.ownyourtv.launcher.UpdateJob"
RECEIVER = "com.ownyourtv.launcher.UpdateReceiver"


def permissions():
    """The permissions the app's merged manifest gets from the app and from the update module."""
    names = set()
    for path in (MANIFEST, MODULE_MANIFEST):
        names |= {p.get(A + "name") for p in ET.parse(path).getroot().iter("uses-permission")}
    return names


def component(tag, name):
    found = [c for c in ET.parse(MANIFEST).getroot().iter(tag) if c.get(A + "name") == name]
    return found[0] if len(found) == 1 else None


class UpdateManifestTest(unittest.TestCase):
    def test_the_permissions_are_declared(self):
        declared = permissions()
        for name in PERMISSIONS:
            with self.subTest(permission=name):
                self.assertIn(name, declared)

    def test_the_job_runs_in_the_update_process_bound_only_by_the_system(self):
        job = component("service", JOB)
        self.assertIsNotNone(job, f"{JOB} is declared once")
        self.assertEqual(":update", job.get(A + "process"))
        self.assertEqual("false", job.get(A + "exported"))
        self.assertEqual("android.permission.BIND_JOB_SERVICE", job.get(A + "permission"))

    def test_the_receiver_runs_in_the_update_process_and_hears_start_up(self):
        receiver = component("receiver", RECEIVER)
        self.assertIsNotNone(receiver, f"{RECEIVER} is declared once")
        self.assertEqual(":update", receiver.get(A + "process"))
        self.assertEqual("false", receiver.get(A + "exported"))
        actions = {a.get(A + "name") for a in receiver.iter("action")}
        self.assertIn("android.intent.action.BOOT_COMPLETED", actions)

    def test_r8_keeps_the_updater_whole(self):
        rules = {line.strip() for line in PROGUARD.read_text(encoding="utf-8").splitlines()}
        for kept in ("com.ownyourtv.update.**", JOB, RECEIVER):
            with self.subTest(kept=kept):
                self.assertIn(f"-keep class {kept} {{ *; }}", rules)

    def test_both_install_scripts_allow_unknown_apps(self):
        line = re.compile(r"^\s*\"appops set \$(?:LAUNCHER_PKG|launcherPkg) REQUEST_INSTALL_PACKAGES allow\b",
                          re.MULTILINE)
        for script in SCRIPTS:
            with self.subTest(script=script.name):
                self.assertRegex(script.read_text(encoding="utf-8"), line)


if __name__ == "__main__":
    unittest.main()

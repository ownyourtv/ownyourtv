"""Run build-and-install.ps1 on Windows or build-and-install.sh on POSIX against a simulated TV.

The handover is the step that can leave a TV with no working Home, so the failures worth testing are
the ones no TV reproduces on demand: a launcher that does not start, and a connection that drops
between disabling the stock launcher and confirming the result (#239).

OwnYourTV: the script takes the application ID from the APK it installs (tools/apk_package.py), so the stand-in
build writes a stand-in APK that reader can read; the handover is also run with one under the community ID and
with one the reader cannot read.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_apk_package import write_apk  # noqa: E402
from test_ps1_twins_run import POWERSHELL, need_windows, tools_python  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
STOCK_HOME = "com.google.android.tvlauncher/.MainActivity"
NEW_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"

# What the TV answers when build-and-install reads the three permissions back: all given. What the scripts do with any
# other answer is tests/test_install_permissions.py's.
ALL_GIVEN = ("user0=1\nACCESS_FINE_LOCATION=1\nWRITE_SECURE_SETTINGS=1\n"
             "REQUEST_INSTALL_PACKAGES=REQUEST_INSTALL_PACKAGES: allow\n")

# Stands in for tools/tv.py: a TV that answers shell commands and keeps the state the script changes.
FAKE_TV = r'''
import json
import os
import sys


class LinkLost(Exception):
    pass


STATE_PATH = os.environ["FAKE_TV_STATE"]


def load():
    with open(STATE_PATH) as f:
        return json.load(f)


def save():
    with open(STATE_PATH, "w") as f:
        json.dump(state, f)


state = load()


def run(command):
    if command == "getprop ro.product.device":
        if state["device"] is None:
            raise LinkLost()
        return state["device"] + "\n"
    if "pm install" in command:
        return "Success\n"
    if "appops get" in command:
        return ALL_GIVEN
    if "am start" in command:
        if state["start_fails"]:
            return ("Starting: Intent { cmp=com.ownyourtv.launcher/com.gathin.tvhome.MainActivity }\n"
                    "Error: Activity not started, unable to resolve Intent\n")
        return ("Starting: Intent { cmp=com.ownyourtv.launcher/com.gathin.tvhome.MainActivity }\n"
                "Status: ok\nActivity: com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\n")
    if "pm disable-user" in command:
        if state["disable_fails"]:
            return "Error: java.lang.SecurityException\n"
        state["stock_disabled"] = True
        if state["drop_after_handover"]:
            state["link_lost"] = True
        return ""
    if "pm enable" in command:
        if state["enable_fails"]:
            return "Error: java.lang.SecurityException\n"
        state["stock_disabled"] = False
        return ""
    if "set-home-activity" in command:
        if not state["set_home_fails"]:
            state["home"] = STOCK if "resolve-activity" in command else command.split()[-1]
        return ""
    if "resolve-activity" in command:
        if state["link_lost"]:
            raise LinkLost()
        # A disabled package is not a HOME candidate, so the answer falls back to the chooser.
        if state["stock_disabled"] and state["home"] == STOCK:
            return "android\n"
        return state["home"] + "\n"
    return ""


def main():
    args = sys.argv[1:]
    if "--batch" in args:
        commands = [line.strip() for line in sys.stdin
                    if line.strip() and not line.strip().startswith("#")]
    elif args:
        commands = [args[-1]]
    else:
        commands = []
    for command in commands:
        state["commands"].append(command)
        try:
            sys.stdout.write(run(command))
        except LinkLost:
            save()
            sys.stderr.write("adb: connection reset by peer\n")
            return 2
        sys.stdout.flush()
    save()
    return 0


sys.exit(main())
'''.replace("STOCK", repr(STOCK_HOME)).replace("NEW", repr(NEW_HOME)).replace("ALL_GIVEN", repr(ALL_GIVEN))


class HandoverTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.launcher = self.base / "launcher"
        self.launcher.mkdir()
        self.apk = write_apk(self.base / "stand-in.apk")
        tools = self.base / "tools"
        tools.mkdir()
        (tools / "b64push.py").write_text('print("pushed")\n')
        shutil.copy2(ROOT / "tools" / "apk_package.py", tools)
        (tools / "tv.py").write_text(FAKE_TV)
        if os.name == "nt":
            need_windows()
            tools_python(tools)
            script = shutil.copy2(ROOT / "launcher" / "build-and-install.ps1", self.launcher)
            self.command = [POWERSHELL, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                            "-File", script, "-Apk", str(self.apk)]
        else:
            if os.name != "posix" or not shutil.which("bash"):
                raise unittest.SkipTest("build-and-install.sh needs bash")
            script = shutil.copy2(ROOT / "launcher" / "build-and-install.sh", self.launcher)
            self.command = ["bash", script]
            gradlew = self.launcher / "gradlew"
            gradlew.write_text('#!/bin/sh\n'
                               'mkdir -p app/build/outputs/apk/release\n'
                               f'cp "{self.apk}" app/build/outputs/apk/release/app-release.apk\n')
            gradlew.chmod(0o755)
            client = tools / "venv" / "bin" / "python"
            client.parent.mkdir(parents=True)
            client.write_text(f'#!/bin/sh\nexec "{sys.executable}" "$@"\n')
            client.chmod(0o755)
        self.state_path = self.base / "tv-state.json"
        self.home = self.base / "home"
        self.home.mkdir()

    def handover(self, stock=None, **overrides):
        state = {
            "device": "sample_tv",
            "stock_home": STOCK_HOME,
            "home": STOCK_HOME,
            "stock_disabled": False,
            "start_fails": False,
            "disable_fails": False,
            "set_home_fails": False,
            "enable_fails": False,
            "drop_after_handover": False,
            "link_lost": False,
            "commands": [],
        }
        state.update(overrides)
        self.state_path.write_text(json.dumps(state))
        env = {k: v for k, v in os.environ.items()
               if k not in ("STOCK_LAUNCHER", "INPUT_KEY_SERVICE", "HOME_KEY_SERVICE", "RESTORE_KEY_SERVICES",
                            "APK", "SKIP_BUILD")}
        env.update(TV_HOST="192.168.1.50", FAKE_TV_STATE=str(self.state_path),
                   HOME=str(self.home), USERPROFILE=str(self.home), JAVA_HOME=str(self.base / "java"),
                   ANDROID_HOME=str(self.base / "android-sdk"))
        command = self.command.copy()
        if stock is not None:
            if os.name == "nt":
                command.extend(["-StockLauncher", stock])
            else:
                env["STOCK_LAUNCHER"] = stock
        result = subprocess.run(command, cwd=self.launcher, env=env, capture_output=True, text=True, timeout=180)
        with open(self.state_path) as f:
            state = json.load(f)
        return result, state

    def record(self):
        files = list(self.home.glob("ownyourtv-handover-*.txt"))
        self.assertLessEqual(len(files), 1)
        return files[0].read_text() if files else None

    def test_success_hands_home_over(self):
        result, state = self.handover()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Installed.", result.stdout)
        self.assertNotIn("WARNING", result.stdout + result.stderr)
        commands = state["commands"]
        start = next(i for i, c in enumerate(commands) if "am start" in c)
        disable = next(i for i, c in enumerate(commands) if "pm disable-user" in c)
        self.assertLess(start, disable, "the launcher is started before the stock Home is disabled")
        self.assertEqual([i for i, c in enumerate(commands) if "set-home-activity" in c],
                         [disable + 1], "set Home once, immediately after disabling stock")
        self.assertTrue(state["stock_disabled"])
        self.assertEqual(state["home"], NEW_HOME)
        self.assertIsNone(self.record())

    def test_a_community_build_takes_home_under_its_own_id(self):
        community_home = "com.ownyourtv.launcher.community/com.gathin.tvhome.MainActivity"
        write_apk(self.apk, "com.ownyourtv.launcher.community")
        result, state = self.handover()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(f"Home now resolves to {community_home}", result.stdout)
        self.assertEqual(state["home"], community_home)
        self.assertTrue(state["stock_disabled"])
        self.assertIn(f"am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n {community_home} "
                      "--ez com.ownyourtv.launcher.COMPUTER_INSTALL true", state["commands"])

    def test_an_apk_the_reader_cannot_read_leaves_the_tv_alone(self):
        self.apk.write_bytes(b"apk")
        result, state = self.handover()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Nothing was installed or changed on the TV", result.stderr)
        self.assertEqual([c for c in state["commands"] if "getprop" not in c], [],
                         "nothing but the SDK probe may reach the TV")
        self.assertFalse(state["stock_disabled"])

    def test_launcher_that_does_not_start_leaves_stock_home_enabled(self):
        result, state = self.handover(start_fails=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("did not start", result.stderr)
        self.assertIn("was left enabled", result.stderr)
        self.assertNotIn("Installed.", result.stdout)
        self.assertFalse(any("pm disable-user" in c for c in state["commands"]))
        self.assertFalse(any("set-home-activity" in c for c in state["commands"]))
        self.assertEqual(state["home"], STOCK_HOME)
        self.assertFalse(state["stock_disabled"])

    def test_a_refused_or_unknown_device_stops_before_upload(self):
        for device, stock in [("R4_GTV", None), (" r4_gTv ", STOCK_HOME.split("/")[0]), ("R3_GTV", None),
                              ("R3GS", None), ("R10G", None), ("", None), (None, None),
                              ("Error: property unavailable", None)]:
            with self.subTest(device=device, stock=stock):
                result, state = self.handover(device=device, stock=stock)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("getprop ro.product.device", state["commands"])
                name = (device or "").strip().upper()
                if name in ("R4_GTV", "R3_GTV", "R3GS", "R10G"):
                    self.assertIn(f"({name})", result.stderr)
                self.assertNotIn("pushed", result.stdout)
                self.assertFalse(any("pm install" in c or "set-home-activity" in c or "pm disable-user" in c
                                     for c in state["commands"]))
                self.assertEqual(state["home"], STOCK_HOME)

    def test_r4_gtv_can_install_with_stock_left_enabled(self):
        result, state = self.handover(device="R4_GTV", stock="none")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(f"am start -W -n {NEW_HOME} --ez com.ownyourtv.launcher.COMPUTER_INSTALL true", state["commands"])
        self.assertFalse(any("pm disable-user" in c for c in state["commands"]))
        self.assertFalse(state["stock_disabled"])

    def test_lost_connection_reports_incomplete_recovery(self):
        result, state = self.handover(drop_after_handover=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("stopped answering", result.stderr)
        self.assertIn("recovery is incomplete", result.stdout + result.stderr)
        self.assertTrue(any("pm enable --user 0" in c for c in state["commands"]))
        text = self.record()
        self.assertIsNotNone(text, "an unreachable TV needs the recovery commands on disk")
        self.assertIn("pm enable --user 0 com.google.android.tvlauncher", text or "")

    def test_home_that_stays_on_another_launcher_is_rolled_back(self):
        result, state = self.handover(set_home_fails=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("owns Home again", result.stdout + result.stderr)
        self.assertIn("setupwraith", result.stderr)
        self.assertFalse(state["stock_disabled"])
        self.assertIsNone(self.record())

    def test_failed_rollback_is_not_reported_as_recovered(self):
        result, state = self.handover(set_home_fails=True, enable_fails=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("owns Home again", result.stdout + result.stderr)
        self.assertIn("recovery is incomplete", result.stdout + result.stderr)
        self.assertTrue(any("pm enable --user 0" in c for c in state["commands"]))
        self.assertIsNotNone(self.record())


if __name__ == "__main__":
    unittest.main()

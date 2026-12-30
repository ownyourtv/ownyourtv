"""The install script asks the TV's SDK level before it builds, and the docs answer #576.

A set older than the launcher's minSdk used to cost a gradle build, a push and a `pm install` that
answered INSTALL_FAILED_OLDER_SDK - a Failure line that reads like an ADB problem. The scripts now
read minSdk from launcher/app/build.gradle (so a lower-minSdk build follows without touching the
shell script) and stop before the build. Both halves are pinned here: the guard against a fake TV,
and the text that explains what is left to do on such a set (#576).

OwnYourTV: the script takes the application ID from the APK it installs (tools/apk_package.py), so the stand-in
build writes a stand-in APK that reader can read, and the cases at the end of MinSdkGuardTest install one under the
community ID, one the reader cannot read, and switch on a key helper while the other OwnYourTV's is on.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_apk_package import write_apk  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
STOCK_HOME = "com.google.android.tvlauncher/.MainActivity"
NEW_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"
COMMUNITY = "com.ownyourtv.launcher.community"
TROUBLE = ROOT / "docs" / "TROUBLESHOOTING.md"
BY_HAND = ROOT / "docs" / "by-hand.md"
EXAMPLES = ROOT / "examples" / "README.md"
PROMPT = ROOT / "PROMPT.md"

# Stands in for tools/tv.py: answers the SDK level, the Home query and pm install, and keeps the
# commands the script sent so a test can prove nothing reached the TV.
FAKE_TV = r'''
import json
import os
import subprocess
import sys


STATE_PATH = os.environ["FAKE_TV_STATE"]


def load():
    with open(STATE_PATH) as f:
        return json.load(f)


state = load()


def save():
    with open(STATE_PATH, "w") as f:
        json.dump(state, f)


def run(command):
    if "enabled_accessibility_services" in command:
        return accessibility_step(command)
    if "getprop ro.build.version.sdk" in command:
        return state["sdk"] + "\n"
    if "getprop ro.product.device" in command:
        return "sample_tv\n"
    if "pm install" in command:
        return state["install_output"]
    if "am start" in command:
        return "Status: ok\n"
    if "set-home-activity" in command:
        state["home"] = command.split()[-1]
        return ""
    if "resolve-activity" in command:
        return state["home"] + "\n"
    if "WRITE_SECURE_SETTINGS" in command:
        return secure_step(command)
    return ""


# The WRITE_SECURE_SETTINGS step decides its own marker on the TV, so it runs here as written,
# in sh, against a pm and a dumpsys that keep the grant in the state file.
# A refused grant prints pm's exception and exits non-zero. A revoke is recorded, so a test can see
# that the install never sends one.
PM = """#!/bin/sh
case "$1" in
  grant)
    if [ "$(cat "$FAKE_SECURE.grant")" != 1 ]; then
      echo "Exception occurred while executing 'grant':" >&2; exit 255
    fi
    echo granted > "$FAKE_SECURE" ;;
  revoke) echo denied > "$FAKE_SECURE" ;;
esac
exit 0
"""
# Laid out as Android 8 to 11 print it: the requested list always names the permission, and the
# install-permissions line is there only while it is granted. A failed readback stops after the requested
# list with a non-zero exit; a timed-out one stops there too, says so, and exits 0 as dumpsys does.
DUMPSYS = """#!/bin/sh
echo "  Package [com.ownyourtv.launcher] (1a2b3c):"
echo "    requested permissions:"
echo "      android.permission.WRITE_SECURE_SETTINGS"
case "$(cat "$FAKE_SECURE.readback")" in
  fail) exit 1 ;;
  timeout) echo "*** SERVICE 'package' DUMP TIMEOUT (10000ms) EXPIRED ***"; exit 0 ;;
esac
if [ "$(cat "$FAKE_SECURE")" = granted ]; then
  echo "    install permissions:"
  echo "      android.permission.WRITE_SECURE_SETTINGS: granted=true"
fi
echo "    User 0: ceDataInode=4242 installed=true hidden=false suspended=false stopped=false"
"""


def secure_step(command):
    shims = os.path.join(os.path.dirname(STATE_PATH), "tv-bin")
    os.makedirs(shims, exist_ok=True)
    for name, body in (("pm", PM), ("dumpsys", DUMPSYS)):
        path = os.path.join(shims, name)
        with open(path, "w") as f:
            f.write(body)
        os.chmod(path, 0o755)
    secure = shims + "/secure"
    with open(secure, "w") as f:
        f.write(state["secure"] + "\n")
    for suffix, value in ((".grant", "1" if state["grant_works"] else "0"),
                          (".readback", state["readback"])):
        with open(secure + suffix, "w") as f:
            f.write(value + "\n")
    env = dict(os.environ, PATH=shims + ":" + os.environ["PATH"], FAKE_SECURE=secure)
    out = subprocess.run(["sh", "-c", command], env=env, capture_output=True, text=True).stdout
    with open(secure) as f:
        state["secure"] = f.read().strip()
    return out


# The key helpers' step (and the force stop before it) runs here as written too, in sh, against a `settings` that
# keeps the accessibility list in the state file; appops, am and sleep do nothing.
SETTINGS = """#!/bin/sh
f="$FAKE_A11Y/$3"
case "$1" in
  get) if [ -f "$f" ]; then cat "$f"; else echo null; fi ;;
  put) [ -f "$FAKE_A11Y/frozen" ] || printf '%s' "$4" > "$f"; echo "$3=$4" >> "$FAKE_A11Y/writes" ;;
esac
"""


def accessibility_step(command):
    shims = os.path.join(os.path.dirname(STATE_PATH), "a11y-bin")
    store = os.path.join(os.path.dirname(STATE_PATH), "a11y")
    os.makedirs(shims, exist_ok=True)
    os.makedirs(store, exist_ok=True)
    for name, body in (("settings", SETTINGS), ("cmd", "#!/bin/sh\n"), ("appops", "#!/bin/sh\n"),
                       ("am", "#!/bin/sh\n"), ("sleep", "#!/bin/sh\n")):
        path = os.path.join(shims, name)
        with open(path, "w") as f:
            f.write(body)
        os.chmod(path, 0o755)
    services = os.path.join(store, "enabled_accessibility_services")
    if state.get("a11y") is None:
        if os.path.exists(services):
            os.remove(services)
    else:
        with open(services, "w") as f:
            f.write(state["a11y"])
    if state.get("a11y_frozen"):
        # A firmware that answers `settings put` and keeps the list as it was.
        open(os.path.join(store, "frozen"), "w").close()
    env = dict(os.environ, PATH=shims + ":" + os.environ["PATH"], FAKE_A11Y=store)
    out = subprocess.run(["sh", "-c", command], env=env, capture_output=True, text=True).stdout
    state["a11y"] = open(services).read() if os.path.exists(services) else None
    writes = os.path.join(store, "writes")
    state["a11y_writes"] = open(writes).read().splitlines() if os.path.exists(writes) else []
    return out


def main():
    args = [a for a in sys.argv[1:] if a != "-I"]
    if any(a.endswith("apk_package.py") for a in args):
        # The real reader, on the stand-in APK the stand-in gradlew left.
        return subprocess.run([sys.executable] + sys.argv[1:]).returncode
    if any(a.endswith("b64push.py") for a in args):
        print("pushed")
        return 0
    if "--batch" in args:
        commands = [line.strip() for line in sys.stdin
                    if line.strip() and not line.strip().startswith("#")]
    elif args:
        commands = [args[-1]]
    else:
        commands = []
    for command in commands:
        state["commands"].append(command)
        if state["link_fails"] and "WRITE_SECURE_SETTINGS" in command:
            save()
            sys.stderr.write("Error: could not reach the TV\n")
            return 2
        if "--batch" in args:
            # As tools/tv.py does: a batch echoes each command before its output.
            sys.stdout.write(f"$ {command}\n")
        sys.stdout.write(run(command))
        sys.stdout.flush()
    save()
    return 0


sys.exit(main())
'''.replace("NEW", repr(NEW_HOME))


class MinSdkGuardTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.launcher = self.base / "launcher"
        (self.launcher / "app").mkdir(parents=True)
        shutil.copy2(ROOT / "launcher" / "build-and-install.sh", self.launcher)
        self.gradle = self.launcher / "app" / "build.gradle"
        self.gradle.write_text("android {\n    defaultConfig {\n        minSdk 26\n    }\n}\n")
        # The build step only has to leave a marker and an APK the reader can read: no JDK or SDK is involved
        # here. The stand-in APK is written by the test (self.apk), under the official ID unless a test says.
        self.marker = self.base / "built"
        self.apk = write_apk(self.base / "stand-in.apk")
        gradlew = self.launcher / "gradlew"
        gradlew.write_text(f'#!/bin/sh\ntouch "{self.marker}"\n'
                           'mkdir -p app/build/outputs/apk/release\n'
                           f'cp "{self.apk}" app/build/outputs/apk/release/app-release.apk\n')
        gradlew.chmod(0o755)
        tools = self.base / "tools"
        (tools / "venv" / "bin").mkdir(parents=True)
        (tools / "b64push.py").write_text("")
        shutil.copy2(ROOT / "tools" / "apk_package.py", tools)
        fake = self.base / "fake_tv.py"
        fake.write_text(FAKE_TV)
        client = tools / "venv" / "bin" / "python"
        client.write_text(f'#!/bin/sh\nexec "{sys.executable}" "{fake}" "$@"\n')
        client.chmod(0o755)
        self.state_path = self.base / "tv-state.json"
        self.home = self.base / "home"
        self.home.mkdir()

    def install(self, restore=None, extra_env=None, **overrides):
        """Run the script; `restore` is the retired RESTORE_KEY_SERVICES value to pass, None for none."""
        state = {
            "a11y": None,
            "sdk": "34",
            "home": STOCK_HOME,
            "install_output": "Success\n",
            "secure": "denied",
            "grant_works": True,
            "readback": "ok",
            "link_fails": False,
            "commands": [],
        }
        state.update(overrides)
        self.state_path.write_text(json.dumps(state))
        shutil.rmtree(self.base / "a11y", ignore_errors=True)   # the key helpers' settings, per run
        env = {k: v for k, v in os.environ.items()
               if k not in ("STOCK_LAUNCHER", "INPUT_KEY_SERVICE", "HOME_KEY_SERVICE")}
        env.update(TV_HOST="192.168.1.50", FAKE_TV_STATE=str(self.state_path),
                   HOME=str(self.home), JAVA_HOME=str(self.base / "java"),
                   ANDROID_HOME=str(self.base / "android-sdk"))
        env.pop("RESTORE_KEY_SERVICES", None)
        if restore is not None:
            env["RESTORE_KEY_SERVICES"] = restore
        env.update(extra_env or {})
        if os.name != "posix" or not shutil.which("bash"):
            raise unittest.SkipTest("build-and-install.sh is a POSIX script; it needs bash")
        result = subprocess.run(
            ["bash", str(self.launcher / "build-and-install.sh")],
            cwd=self.launcher, env=env, capture_output=True, text=True, timeout=180,
        )
        with open(self.state_path) as f:
            state = json.load(f)
        return result, state

    def test_a_tv_below_min_sdk_is_stopped_before_the_build(self):
        result, state = self.install(sdk="25")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SDK 25", result.stderr)
        self.assertIn("minSdk 26", result.stderr)
        self.assertIn("INSTALL_FAILED_OLDER_SDK", result.stderr)
        self.assertIn("Nothing was built", result.stderr)
        self.assertFalse(self.marker.exists(), "the APK must not be built for a set that refuses it")
        self.assertEqual(state["commands"], ["getprop ro.build.version.sdk"],
                         "the SDK probe is all that may reach the TV")

    def test_a_tv_at_min_sdk_installs(self):
        result, state = self.install(sdk="26")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Installed.", result.stdout)
        self.assertTrue(self.marker.exists())
        self.assertTrue(any("pm install" in c for c in state["commands"]))

    def assertGrantedCleanly(self, result, state):
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("secure-settings-granted", result.stdout.splitlines())
        self.assertNotIn("WARNING", result.stderr)
        self.assertIn("Installed.", result.stdout)
        self.assertEqual(state["secure"], "granted")
        self.assertEqual(state["home"], NEW_HOME)
        self.assertFalse([c for c in state["commands"] if "pm revoke" in c])

    def assertWarnedAndFinished(self, result):
        # The launcher is installed and is Home by then: the install ends normally, with a warning.
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("WARNING: WRITE_SECURE_SETTINGS was not granted (secure-settings-granted missing)",
                      result.stderr)
        self.assertIn("cannot take over the TV's screensaver", result.stderr)
        self.assertIn("Check by hand", result.stderr)
        self.assertIn("Installed.", result.stdout)

    def test_a_tv_that_had_it_revoked_gets_it(self):
        result, state = self.install(secure="denied")
        self.assertGrantedCleanly(result, state)

    def test_a_tv_that_holds_it_keeps_it(self):
        result, state = self.install(secure="granted")
        self.assertGrantedCleanly(result, state)

    def test_the_retired_flag_is_accepted_and_ignored(self):
        # Old command lines still work, and change nothing: the same commands reach the TV with the flag
        # unset, 0 or 1, and the permission is granted each time.
        if os.name != "posix" or not shutil.which("bash"):
            raise unittest.SkipTest("build-and-install.sh is a POSIX script; it needs bash")
        sent = {}
        for value in (None, "0", "1"):
            with self.subTest(RESTORE_KEY_SERVICES=value):
                result, state = self.install(restore=value)
                self.assertGrantedCleanly(result, state)
                sent[value] = state["commands"]
        self.assertEqual(sent[None], sent["0"])
        self.assertEqual(sent[None], sent["1"])

    def test_the_grant_is_the_last_step_after_home_is_confirmed(self):
        # Nothing else about the install moved: the grant runs once, after the Home check, as the old step did.
        _, state = self.install()
        commands = state["commands"]
        grants = [i for i, c in enumerate(commands) if "WRITE_SECURE_SETTINGS" in c]
        self.assertEqual(len(grants), 1, commands)
        self.assertEqual(grants[0], len(commands) - 1, commands)
        self.assertTrue(commands[grants[0]].startswith(
            "pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS && "))
        last_home_check = max(i for i, c in enumerate(commands)
                              if "resolve-activity" in c and "set-home-activity" not in c)
        self.assertLess(last_home_check, grants[0])

    def test_a_refused_grant_warns_and_the_install_ends(self):
        result, state = self.install(grant_works=False)
        self.assertWarnedAndFinished(result)
        self.assertEqual(state["secure"], "denied")
        self.assertEqual(state["home"], NEW_HOME)

    def test_a_grant_whose_readback_fails_or_times_out_warns(self):
        for readback in ("fail", "timeout"):
            with self.subTest(readback=readback):
                result, _ = self.install(readback=readback)
                self.assertWarnedAndFinished(result)

    def test_a_tv_that_cannot_be_reached_gets_the_warning(self):
        # tv.py exits non-zero for this step only; set -e must not stop the script before the warning.
        result, _ = self.install(link_fails=True)
        self.assertWarnedAndFinished(result)

    def test_the_number_comes_from_the_build_file(self):
        # What #608 (minSdk 24) changes: the guard has to follow the build file, not a copy of it.
        self.gradle.write_text("android {\n    defaultConfig {\n        minSdk 24\n    }\n}\n")
        result, _ = self.install(sdk="25")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(self.marker.exists())

    def test_an_unanswered_getprop_does_not_block_the_install(self):
        result, _ = self.install(sdk="")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(self.marker.exists())

    def test_a_missing_build_file_does_not_block_the_install(self):
        self.gradle.unlink()
        result, _ = self.install(sdk="25")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_a_community_build_is_installed_under_its_own_id(self):
        # OwnYourTV: the ID comes out of the APK, so a build under the community ID is granted, started and made
        # Home as that app, with nothing sent for the official one.
        write_apk(self.apk, COMMUNITY)
        result, state = self.install()
        self.assertEqual(result.returncode, 0, result.stderr)
        community_home = f"{COMMUNITY}/com.gathin.tvhome.MainActivity"
        self.assertEqual(state["home"], community_home)
        commands = state["commands"]
        self.assertIn(f"cmd package set-home-activity --user 0 {community_home}", commands)
        self.assertTrue(any(c.startswith(f"pm grant {COMMUNITY} android.permission.WRITE_SECURE_SETTINGS && ")
                            for c in commands), commands)
        self.assertTrue(any(c.startswith(f"appops set {COMMUNITY} REQUEST_INSTALL_PACKAGES") for c in commands))
        self.assertFalse([c for c in commands if re.search(r"com\.ownyourtv\.launcher(?![.\w])", c)],
                         "nothing may name the official app when the APK is the community build")

    def test_an_apk_the_reader_cannot_read_stops_before_the_tv(self):
        self.apk.write_bytes(b"apk")
        result, state = self.install()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("could not be read out of", result.stderr)
        self.assertIn("Nothing was installed or changed on the TV", result.stderr)
        self.assertIn("not a zip file", result.stderr, "the reader's own reason is shown")
        self.assertTrue(self.marker.exists(), "it is the built APK that is read")
        self.assertEqual(state["commands"], ["getprop ro.build.version.sdk"],
                         "only the SDK probe, before the build, may have reached the TV")

    def test_a_key_helper_is_on_when_asked(self):
        own = "com.ownyourtv.launcher/com.gathin.tvhome.HomeKeyService"
        for before, after in ((None, own), ("com.example/.Reader", "com.example/.Reader:" + own), (own, own)):
            with self.subTest(before=before):
                result, state = self.install(extra_env={"HOME_KEY_SERVICE": "1"}, a11y=before)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("HomeKeyService-switched-on", result.stdout.splitlines())
                self.assertNotIn("WARNING: HomeKeyService", result.stderr)
                self.assertEqual(state["a11y"], after)

    def test_a_list_the_tv_does_not_keep_is_a_warning(self):
        # The marker comes from the list read back, not from the writes: a TV that keeps the old list gets the warning.
        result, state = self.install(extra_env={"HOME_KEY_SERVICE": "1"}, a11y="com.example/.Reader", a11y_frozen=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue([w for w in state["a11y_writes"] if "HomeKeyService" in w], "the helper was written")
        self.assertNotIn("HomeKeyService-switched-on", result.stdout.splitlines())
        self.assertIn("WARNING: HomeKeyService was not switched on", result.stderr)
        self.assertIn("Installed.", result.stdout)

    def test_another_apps_key_helper_of_the_same_name_switches_nothing_on(self):
        # OwnYourTV: "already on" was decided by the class name alone, so another app's helper of that name (the
        # other OwnYourTV, upstream's launcher, any rebuild) passed for this one's, and its Home key opened the other
        # app. Now nothing is switched on, and the PC warns; the install still ends as one that worked.
        official = "com.ownyourtv.launcher/com.gathin.tvhome.HomeKeyService"
        community = f"{COMMUNITY}/com.gathin.tvhome.HomeKeyService"
        for apk_id, other in (("com.ownyourtv.launcher", community), (COMMUNITY, official),
                              ("com.ownyourtv.launcher", "com.gathin.tvhome/com.gathin.tvhome.HomeKeyService"),
                              ("com.ownyourtv.launcher", "com.gathin.tvhome/.HomeKeyService"),
                              ("com.ownyourtv.launcher", "org.example.rebuild/com.gathin.tvhome.HomeKeyService")):
            with self.subTest(apk=apk_id, other=other):
                write_apk(self.apk, apk_id)
                before = "com.example/.Reader:" + other
                result, state = self.install(extra_env={"HOME_KEY_SERVICE": "1"}, a11y=before)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("Installed.", result.stdout)
                self.assertNotIn("HomeKeyService-switched-on", result.stdout.splitlines())
                self.assertIn("WARNING: HomeKeyService was not switched on (HomeKeyService-switched-on missing). "
                              "Another app's HomeKeyService", result.stderr)
                self.assertIn("has to be switched off first", result.stderr)
                self.assertEqual(state["a11y"], before, "the list is left as it was")
                self.assertEqual([w for w in state["a11y_writes"] if "HomeKeyService" in w and "Reader" not in w], [])
                self.assertFalse([w for w in state["a11y_writes"] if w.startswith("accessibility_enabled=")],
                                 "accessibility is not switched on or off for it")

    def test_install_refused_for_the_sdk_names_the_cause(self):
        result, state = self.install(
            sdk="34",
            install_output="Failure [INSTALL_FAILED_OLDER_SDK: Failed parse during installPackageLI: "
                           "requires newer sdk version]\n",
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("minSdk 26", result.stderr)
        self.assertIn("stock launcher was left untouched", result.stderr)
        self.assertFalse(any("pm disable-user" in c for c in state["commands"]))


class Android7DocsTest(unittest.TestCase):
    """The text #576 asked for: what an older set can and cannot do with this repo."""

    def setUp(self):
        self.trouble = re.sub(r"\s+", " ", TROUBLE.read_text(encoding="utf-8"))
        self.by_hand = re.sub(r"\s+", " ", BY_HAND.read_text(encoding="utf-8"))
        self.prompt = re.sub(r"\s+", " ", PROMPT.read_text(encoding="utf-8"))

    def test_troubleshooting_has_the_older_sdk_bullet(self):
        self.assertIn("INSTALL_FAILED_OLDER_SDK", self.trouble)
        start = self.trouble.index("INSTALL_FAILED_OLDER_SDK")
        bullet = self.trouble[max(0, start - 200):start + 2200]
        self.assertIn("getprop ro.build.version.sdk", bullet)
        self.assertIn("launcher/app/build.gradle", bullet)
        self.assertIn("#576", bullet)
        # The half that still works has to be named, and so does the one that does not.
        self.assertIn("debloat", bullet.lower())
        self.assertIn("minSdk", bullet)

    def test_troubleshooting_sends_a_rebuilt_apk_elsewhere(self):
        start = self.trouble.index("INSTALL_FAILED_OLDER_SDK")
        bullet = self.trouble[max(0, start - 200):start + 2600]
        self.assertIn("INSTALL_FAILED_VERIFICATION_FAILURE", bullet,
                      "the firmware-verifier case is the other reason an install fails")
        self.assertIn("build-and-install.sh", bullet)

    def test_the_by_hand_page_states_the_launcher_requirement_with_a_pointer(self):
        start = self.by_hand.index("## Doing it by hand")
        section = self.by_hand[start:start + 1600]
        self.assertIn("API 26", section)
        self.assertIn("launcher/app/build.gradle", section)
        self.assertIn("docs/TROUBLESHOOTING.md", section)

    @unittest.skip("OwnYourTV: PROMPT.md is our own install prompt, not the upstream procedure this pinned (FORK.md)")
    def test_prompt_tells_an_assistant_not_to_promise_it(self):
        self.assertIn("minSdk", self.prompt)
        self.assertIn("ro.build.version.sdk", self.prompt)

    def test_the_stale_min_sdk_24_row_is_gone(self):
        rows = [line for line in EXAMPLES.read_text(encoding="utf-8").split("\n")
                if line.startswith("| `sony-kd-55x8509c/`")]
        self.assertEqual(len(rows), 1)
        self.assertNotIn("minSdk 24", rows[0])
        self.assertIn("minSdk 26", rows[0])


if __name__ == "__main__":
    unittest.main()

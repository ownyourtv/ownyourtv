"""OwnYourTV: the PowerShell twins of the install and theme scripts are run, not only read.

The .sh scripts run against fake TVs in tests/test_launcher_min_sdk.py, test_launcher_handover.py and the theme
suites; their .ps1 twins were only read as text, so a change to the twin alone passed every test. Here:

  * build-and-install.ps1's Enable-Service step, built by the script's own function for an ID, and the same step
    from build-and-install.sh, both run through the same fake `settings` in sh, must leave the same list and the
    same marker for every case: nothing listed, this app's helper listed, another app's helper of the same name
    listed (switch nothing on), an unrelated service listed. Needs PowerShell and a POSIX sh.
  * build-and-install.ps1 itself, with SKIP_BUILD=1, on an APK that is not a zip: it stops before any TV command.
    With a readable APK the same fixture reaches the TV's Home question, so the silence means something.
  * theme.ps1 against a TV that refuses the connection: exit 2, "Nothing was sent to the TV.", no push.
  * theme.ps1 against a TV whose answer to "which OwnYourTV is here" failed, was refused or was cut off: exit 2,
    nothing pushed; and against one that answers, the push goes to the app it named (the official one for none).

PowerShell is `pwsh`, or Windows PowerShell on Windows; without either these skip, as test_install_permissions' twins do.
The two scripts themselves run on Windows only: their paths are Windows paths (`..\\tools\\apk_package.py`,
`venv\\Scripts\\python.exe`), which pwsh on Linux hands to Python unchanged. The Enable-Service step is only built
by PowerShell and runs in sh, so it runs wherever both exist (CI's Linux runner).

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

ROOT = Path(__file__).resolve().parents[1]
SH = ROOT / "launcher" / "build-and-install.sh"
PS1 = ROOT / "launcher" / "build-and-install.ps1"
THEME_PS1 = ROOT / "tools" / "theme.ps1"
POWERSHELL = shutil.which("pwsh") or (shutil.which("powershell") if os.name == "nt" else None)
OFFICIAL = "com.ownyourtv.launcher"
COMMUNITY = "com.ownyourtv.launcher.community"

# The fake TV's `settings` (as in test_launcher_min_sdk.py): the list lives in a file; appops, cmd, sleep are no-ops.
SETTINGS = """#!/bin/sh
f="$FAKE_A11Y/$3"
case "$1" in
  get) if [ -f "$f" ]; then cat "$f"; else echo null; fi ;;
  put) [ -f "$FAKE_A11Y/frozen" ] || printf '%s' "$4" > "$f" ;;
esac
"""


def need_powershell():
    if not POWERSHELL:
        raise unittest.SkipTest("needs PowerShell (pwsh, or Windows PowerShell on Windows)")


def need_windows():
    need_powershell()
    if os.name != "nt":
        raise unittest.SkipTest("a Windows script: its paths are Windows paths, which pwsh elsewhere passes on unchanged")


def local_bash():
    """For running the little scripts sent to the TV. Windows' System32 bash is a WSL launcher."""
    if os.name == "nt":
        git = shutil.which("git")
        if git:
            bash = Path(git).parent.parent / "bin" / "bash.exe"
            if bash.is_file():
                return str(bash)
    bash = shutil.which("bash")
    if not bash or (os.name == "nt" and Path(bash).parent.name.lower() == "system32"):
        raise unittest.SkipTest("needs a local bash, such as Git Bash on Windows")
    return bash


def block(path, first, last="}"):
    """The lines of `path` from the one starting with `first` to the next line that is exactly `last`."""
    lines = path.read_text(encoding="utf-8").splitlines()
    start = next(i for i, line in enumerate(lines) if line.startswith(first))
    end = next(i for i in range(start, len(lines)) if lines[i] == last)
    return "\n".join(lines[start:end + 1])


def tools_python(tools):
    """tools/venv/Scripts/python.exe, the path both .ps1 scripts call: a real interpreter there."""
    scripts = tools / "venv" / "Scripts"
    if os.name == "nt":
        subprocess.run([sys.executable, "-m", "venv", "--without-pip", str(tools / "venv")], check=True,
                       capture_output=True, timeout=300)
    else:
        scripts.mkdir(parents=True)
        (scripts / "python.exe").symlink_to(sys.executable)


class EnableServiceTwinsTest(unittest.TestCase):
    """The step each script sends for a key helper, run on one fake TV: the twins must do the same."""

    @classmethod
    def setUpClass(cls):
        need_powershell()
        if os.name != "posix" or not shutil.which("bash"):
            raise unittest.SkipTest("the step runs in the TV's shell; this test needs bash and sh")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.shims = self.base / "bin"
        self.shims.mkdir()
        for name, body in (("settings", SETTINGS), ("cmd", "#!/bin/sh\n"), ("appops", "#!/bin/sh\n"),
                           ("sleep", "#!/bin/sh\n")):
            (self.shims / name).write_text(body)
            (self.shims / name).chmod(0o755)

    def sh_step(self, package, name):
        capture = self.base / "sh-step"
        script = (f"LAUNCHER_PKG={package}\nPY=capture\ncapture() {{ printf '%s' \"$3\" > \"$CAPTURE\"; }}\n"
                  + block(SH, "enable_service() {") + f"\nenable_service {name} >/dev/null 2>&1\n")
        subprocess.run(["bash", "-c", script], env=dict(os.environ, CAPTURE=str(capture)), check=True,
                       capture_output=True, timeout=60)
        return capture.read_text()

    def ps1_step(self, package, name):
        capture = self.base / "ps1-step"
        script = (f"$launcherPkg = '{package}'\n$global:LASTEXITCODE = 0\n"
                  "function Capture-Tv { [IO.File]::WriteAllText($env:CAPTURE, (@($input) -join \"`n\")) }\n"
                  "$py = 'Capture-Tv'\n" + block(PS1, "function Enable-Service(") + f"\nEnable-Service '{name}' *> $null\n")
        subprocess.run([POWERSHELL, "-NoProfile", "-Command", script], env=dict(os.environ, CAPTURE=str(capture)),
                       check=True, capture_output=True, timeout=120)
        return capture.read_text()

    def on_tv(self, step, before, frozen=False):
        store = self.base / "a11y"
        shutil.rmtree(store, ignore_errors=True)
        store.mkdir()
        if frozen:
            (store / "frozen").write_text("")   # a TV that answers `settings put` and keeps the list
        if before is not None:
            (store / "enabled_accessibility_services").write_text(before)
        env = dict(os.environ, PATH=f"{self.shims}:{os.environ['PATH']}", FAKE_A11Y=str(store))
        out = subprocess.run(["sh", "-c", step], env=env, capture_output=True, text=True, timeout=60).stdout
        listed = store / "enabled_accessibility_services"
        return (listed.read_text() if listed.exists() else None), out.splitlines()

    def test_the_twins_leave_the_same_list_and_marker(self):
        for package in (OFFICIAL, COMMUNITY):
            own = f"{package}/com.gathin.tvhome.HomeKeyService"
            other_ownyourtv = f"{COMMUNITY if package == OFFICIAL else OFFICIAL}/com.gathin.tvhome.HomeKeyService"
            cases = [
                (None, own, True),
                (own, own, True),
                ("com.example/.Reader", "com.example/.Reader:" + own, True),
                ("com.example/.Reader:" + other_ownyourtv, "com.example/.Reader:" + other_ownyourtv, False),
                ("com.gathin.tvhome/com.gathin.tvhome.HomeKeyService", "com.gathin.tvhome/com.gathin.tvhome.HomeKeyService", False),
                ("com.gathin.tvhome/.HomeKeyService", "com.gathin.tvhome/.HomeKeyService", False),
                ("org.example.rebuild/com.gathin.tvhome.HomeKeyService:" + own,
                 "org.example.rebuild/com.gathin.tvhome.HomeKeyService:" + own, True),
            ]
            steps = {"sh": self.sh_step(package, "HomeKeyService"), "ps1": self.ps1_step(package, "HomeKeyService")}
            for before, after, switched_on in cases:
                for twin, step in steps.items():
                    with self.subTest(package=package, before=before, twin=twin):
                        listed, lines = self.on_tv(step, before)
                        self.assertEqual(listed, after)
                        self.assertEqual("HomeKeyService-switched-on" in lines, switched_on, lines)
            for twin, step in steps.items():
                with self.subTest(package=package, frozen=True, twin=twin):
                    listed, lines = self.on_tv(step, "com.example/.Reader", frozen=True)
                    self.assertEqual(listed, "com.example/.Reader")
                    self.assertNotIn("HomeKeyService-switched-on", lines, "the marker comes from the list read back")


class InstallPs1Test(unittest.TestCase):
    """build-and-install.ps1 itself, SKIP_BUILD=1, against a fake tools/tv.py that records every call."""

    FAKE_TV = (
        "import json, os, sys\n"
        "with open(os.environ['FAKE_LOG'], 'a') as log:\n"
        "    log.write(json.dumps(sys.argv[1:]) + '\\n')\n"
        "sys.stderr.write('fake tv.py: this TV does not answer\\n')\n"
        "sys.exit(1)\n")

    @classmethod
    def setUpClass(cls):
        need_windows()
        cls.tmp = tempfile.TemporaryDirectory()
        base = Path(cls.tmp.name)
        cls.launcher = base / "launcher"
        (cls.launcher / "app" / "build" / "outputs" / "apk" / "release").mkdir(parents=True)
        shutil.copy2(PS1, cls.launcher / PS1.name)
        tools = base / "tools"
        tools.mkdir()
        shutil.copy2(ROOT / "tools" / "apk_package.py", tools)
        (tools / "tv.py").write_text(cls.FAKE_TV)
        (tools / "b64push.py").write_text(cls.FAKE_TV)
        tools_python(tools)
        cls.apk = cls.launcher / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
        cls.log = base / "tv-calls.log"

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def install(self):
        if self.log.exists():
            self.log.unlink()
        env = dict(os.environ, SKIP_BUILD="1", FAKE_LOG=str(self.log))
        env.pop("TV_HOST", None)
        result = subprocess.run([POWERSHELL, "-NoProfile", "-NonInteractive", "-File", str(self.launcher / PS1.name),
                                 "-TvHost", "192.0.2.1"], cwd=self.launcher, env=env, capture_output=True,
                                text=True, timeout=300)
        calls = [json.loads(line) for line in self.log.read_text().splitlines()] if self.log.exists() else []
        return result, calls

    def test_an_apk_that_is_not_a_zip_stops_before_the_tv(self):
        self.apk.write_bytes(b"apk")
        result, calls = self.install()
        said = result.stdout + result.stderr
        self.assertNotEqual(result.returncode, 0, said)
        self.assertIn("it is not a zip file", said, "the reader's own reason comes first")
        self.assertIn("Nothing was installed or changed on the TV", said)
        self.assertEqual(calls, [], "nothing may be sent to the TV")

    def test_a_readable_apk_reaches_the_tv(self):
        write_apk(self.apk, COMMUNITY)
        result, calls = self.install()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("could not ask the TV which launcher owns Home", result.stdout + result.stderr)
        self.assertTrue(calls and "resolve-activity" in calls[0][-1], calls)


class ThemePs1Test(unittest.TestCase):
    """theme.ps1 against a TV that refuses the connection: its first question is which OwnYourTV the TV has."""

    STUB = (
        "import os, sys\n"
        "def connect():\n"
        "    raise ConnectionRefusedError(111, 'Connection refused')\n"
        "def connect_error(error):\n"
        "    return '192.0.2.10:5555 refused the connection: nothing listens for ADB there.'\n"
        "if __name__ == '__main__':\n"
        "    with open(os.environ['FAKE_LOG'], 'a') as log:\n"
        "        log.write(' '.join(sys.argv[1:]) + '\\n')\n")

    def test_a_tv_that_refuses_the_connection_gets_nothing(self):
        need_windows()
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            tools = base / "tools"
            tools.mkdir()
            for name in ("theme.ps1", "theme_restart.py", "launcher_package.py", "b64push.py"):
                shutil.copy2(ROOT / "tools" / name, tools / name)
            (tools / "tv.py").write_text(self.STUB)
            tools_python(tools)
            theme = base / "my-theme"
            theme.mkdir()
            (theme / "config.json").write_text('{"background_color": "#000000"}\n', encoding="utf-8")
            log = base / "tv-calls.log"
            env = {k: v for k, v in os.environ.items() if k not in ("TV_HOST", "LAUNCHER_PKG")}
            env["FAKE_LOG"] = str(log)
            result = subprocess.run([POWERSHELL, "-NoProfile", "-NonInteractive", "-File", str(tools / "theme.ps1"),
                                     "-TvHost", "192.0.2.10", str(theme)], env=env, capture_output=True, text=True,
                                    timeout=300)
            said = result.stdout + result.stderr
            self.assertEqual(result.returncode, 2, said)
            self.assertIn("refused the connection", said)
            self.assertIn("Nothing was sent to the TV.", said)
            self.assertFalse(log.exists() and log.read_text().strip(), "no call of tv.py, so no push")


class ThemePs1AnswerTest(unittest.TestCase):
    """theme.ps1 against a TV that answers the question which OwnYourTV it has: a failed, refused or cut-off answer
    sends nothing; an answer that lists one app, or none, names the app the push goes to."""

    STUB = (
        "import json, os, sys\n"
        "MARKER = \"; rc=$?; printf '\\\\n__CYT_THEME_RC__%s\\\\n' \\\"$rc\\\"\"\n"
        "def log(entry):\n"
        "    with open(os.environ['FAKE_LOG'], 'a') as f:\n"
        "        f.write(json.dumps(entry) + '\\n')\n"
        "class Device:\n"
        "    def shell(self, command, read_timeout_s=None):\n"
        "        log({'shell': command})\n"
        "        if not command.startswith('pm list packages'):\n"
        "            return ''\n"
        "        text, status = os.environ.get('FAKE_LISTING', ''), os.environ.get('FAKE_STATUS', '0')\n"
        "        if command.endswith(MARKER) and status != 'cut':\n"
        "            text += '\\n__CYT_THEME_RC__' + status + '\\n'\n"
        "        return text\n"
        "    def close(self):\n"
        "        pass\n"
        "def connect():\n"
        "    return Device()\n"
        "def connect_error(error):\n"
        "    return None\n"
        "if __name__ == '__main__':\n"
        "    log({'main': sys.argv[1:]})\n")

    @classmethod
    def setUpClass(cls):
        need_windows()
        cls.tmp = tempfile.TemporaryDirectory()
        base = Path(cls.tmp.name)
        cls.tools = base / "tools"
        cls.tools.mkdir()
        for name in ("theme.ps1", "theme_restart.py", "launcher_package.py", "b64push.py"):
            shutil.copy2(ROOT / "tools" / name, cls.tools / name)
        (cls.tools / "tv.py").write_text(cls.STUB)
        tools_python(cls.tools)
        cls.theme = base / "my-theme"
        cls.theme.mkdir()
        (cls.theme / "config.json").write_text('{"background_color": "#000000"}\n', encoding="utf-8")
        cls.log = base / "tv-calls.log"

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def theme_ps1(self, listing, status="0", *args):
        if self.log.exists():
            self.log.unlink()
        env = {k: v for k, v in os.environ.items() if k not in ("TV_HOST", "LAUNCHER_PKG")}
        env.update(FAKE_LOG=str(self.log), FAKE_LISTING=listing, FAKE_STATUS=status)
        result = subprocess.run([POWERSHELL, "-NoProfile", "-NonInteractive", "-File", str(self.tools / "theme.ps1"),
                                 "-TvHost", "192.0.2.10", *(args or (str(self.theme),))], env=env,
                                capture_output=True, text=True, timeout=300)
        calls = [json.loads(line) for line in self.log.read_text().splitlines()] if self.log.exists() else []
        return result, calls

    def test_an_answer_that_failed_was_refused_or_was_cut_off_sends_nothing(self):
        both = f"package:{OFFICIAL}\npackage:{COMMUNITY}\n"
        for name, listing, status in (
                ("an error with status 0, as Android 8's pm ends", "Error: the package service is not ready\n", "0"),
                ("an error that is not a refusal's word", "Exception occurred while executing:\n", "0"),
                ("a failed status", "cmd: Failure calling service package\n", "255"),
                ("cut off", both, "cut")):
            for args in ((), ("-Reset",)):
                with self.subTest(name, args=args):
                    result, calls = self.theme_ps1(listing, status, *args)
                    said = result.stdout + result.stderr
                    self.assertEqual(result.returncode, 2, said)
                    self.assertIn("could not ask the TV which OwnYourTV it has", said)
                    self.assertIn("Nothing was sent to the TV.", said)
                    self.assertEqual([c for c in calls if "shell" not in c or not c["shell"].startswith("pm list")],
                                     [], "only the question may reach the TV")

    def test_an_answer_names_the_app_the_push_goes_to(self):
        for listing, app in ((f"package:{COMMUNITY}\n", COMMUNITY), ("", OFFICIAL)):
            with self.subTest(listing=listing):
                result, calls = self.theme_ps1(listing)
                pushes = [c["main"] for c in calls if "main" in c]
                self.assertTrue(pushes, result.stdout + result.stderr)
                self.assertIn(f"/sdcard/Android/data/{app}/files", pushes[0][-1])


if __name__ == "__main__":
    unittest.main()

"""OwnYourTV: launcher/build-and-install.sh and .ps1 install the file named with APK=<file> / -Apk <file>.

A release rebuilt from source (tools/release/rebuild.py) ends as a file under work/rebuilt/, and the install scripts
only knew the file their own build leaves. Both change into launcher/ before they do anything, so a path typed in the
repo's folder has to be resolved before that: resolved late, `APK=work/rebuilt/x.apk` names launcher/work/rebuilt/x.apk.
Here the scripts themselves run against a fake TV that keeps the commands and the file it was handed:

  * a relative path means the folder the script is called from, also when launcher/ holds a file at the same path; an
    absolute path and a path with a space work;
  * nothing is built for a named file, whatever SKIP_BUILD says: no Gradle, no local.properties, no search for a JDK;
  * the application ID follows the named file. The stand-in build here is a community build and the named file is the
    official app, so a run that took the wrong one makes the wrong app Home;
  * a path that names no file stops the script before the TV is asked to install or change anything;
  * with no APK=, or an empty one, the script installs the file its build leaves, as before;
  * the line tools/release/rebuild.py prints for the file it wrote is run exactly as printed, from the repo's folder,
    and installs that file.

The .sh cases need a POSIX shell and skip on Windows; the .ps1 cases run on Windows only, as in test_ps1_twins_run.py
(its paths are Windows paths). What both scripts say about it is read as text, so that part holds everywhere.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import hashlib
import importlib.util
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
from test_ps1_twins_run import POWERSHELL, need_windows, tools_python  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
SH = ROOT / "launcher" / "build-and-install.sh"
# The rebuild tool, for the install line it prints.
_REBUILD = importlib.util.spec_from_file_location("oytv_rebuild_for_install", ROOT / "tools" / "release" / "rebuild.py")
rebuild = importlib.util.module_from_spec(_REBUILD)
_REBUILD.loader.exec_module(rebuild)
PS1 = ROOT / "launcher" / "build-and-install.ps1"
TV = "192.168.1.50"
STOCK_HOME = "com.google.android.tvlauncher/.MainActivity"
OFFICIAL = "com.ownyourtv.launcher"
COMMUNITY = "com.ownyourtv.launcher.community"
ACTIVITY = "/com.gathin.tvhome.MainActivity"
# A release rebuilt from source, as the usage comment of each script names it.
REBUILT = "work/rebuilt/ownyourtv-160-rebuilt.apk"
BUILT = "app/build/outputs/apk/release/app-release.apk"
SDK_QUESTION = "getprop ro.build.version.sdk"

# Stands in for tools/tv.py: a TV that takes every step of the install and keeps the commands it was sent.
FAKE_TV = r'''
import json
import os
import sys

STATE_PATH = os.environ["FAKE_TV_STATE"]
with open(STATE_PATH) as f:
    state = json.load(f)


def answer(command):
    if "getprop ro.build.version.sdk" in command:
        return state["sdk"] + "\n"
    if command == "getprop ro.product.device":
        return "sample_tv\n"
    if "pm install" in command:
        return "Success\n"
    if "pm grant" in command and "WRITE_SECURE_SETTINGS" in command:
        return "secure-settings-granted\n"
    if "am start" in command:
        return "Status: ok\n"
    if "set-home-activity" in command:
        state["home"] = command.split()[-1]
        return ""
    if "resolve-activity" in command:
        return state["home"] + "\n"
    return ""


if "--batch" in sys.argv[1:]:
    commands = [line.strip() for line in sys.stdin if line.strip()]
else:
    commands = sys.argv[-1:]
for command in commands:
    state["commands"].append(command)
    sys.stdout.write(answer(command))
with open(STATE_PATH, "w") as f:
    json.dump(state, f)
'''

# Stands in for tools/b64push.py: keeps which file was sent, by the path the script gave and by its content.
FAKE_PUSH = r'''
import hashlib
import json
import os
import sys

STATE_PATH = os.environ["FAKE_TV_STATE"]
with open(STATE_PATH) as f:
    state = json.load(f)
with open(sys.argv[1], "rb") as f:
    state["pushes"].append({"path": sys.argv[1], "sha256": hashlib.sha256(f.read()).hexdigest()})
with open(STATE_PATH, "w") as f:
    json.dump(state, f)
print("pushed")
'''

GRADLEW = f'''#!/bin/sh
touch ../built
mkdir -p "$(dirname {BUILT})"
cp ../stand-in.apk {BUILT}
'''
GRADLEW_BAT = f'''@echo off
type nul > ..\\built
if not exist app\\build\\outputs\\apk\\release mkdir app\\build\\outputs\\apk\\release
copy /y ..\\stand-in.apk {BUILT.replace("/", chr(92))} >nul
'''
JAVA = '''#!/bin/sh
touch "$FAKE_JAVA_ASKED"
echo "    java.home = /nowhere"
'''


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


class NamedApkCase(unittest.TestCase):
    """A copy of the script in a folder laid out as the repo, with a stand-in build, a rebuilt release and a fake TV.

    The two suites below run it, one per script; this class holds no test of its own."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name).resolve() / "repo"
        self.launcher = self.repo / "launcher"
        (self.launcher / "app").mkdir(parents=True)
        for script in (SH, PS1):
            shutil.copy2(script, self.launcher)
        (self.launcher / "build-and-install.sh").chmod(0o755)
        (self.launcher / "app" / "build.gradle").write_text(
            "android {\n    defaultConfig {\n        minSdk 26\n    }\n}\n")
        # The stand-in build leaves a community build, as a build of this repo does, and a mark that it ran.
        self.built = self.repo / "built"
        write_apk(self.repo / "stand-in.apk", COMMUNITY)
        (self.launcher / "gradlew").write_text(GRADLEW, newline="\n")
        (self.launcher / "gradlew").chmod(0o755)
        (self.launcher / "gradlew.bat").write_text(GRADLEW_BAT, newline="\r\n")
        tools = self.repo / "tools"
        tools.mkdir()
        shutil.copy2(ROOT / "tools" / "apk_package.py", tools)
        (tools / "tv.py").write_text(FAKE_TV)
        (tools / "b64push.py").write_text(FAKE_PUSH)
        self.make_python(tools)
        # The rebuilt release is the official app. Another file sits at the same path under launcher/, the folder the
        # scripts change into: a path resolved too late takes that one.
        self.rebuilt = self.apk_at(self.repo / REBUILT)
        self.apk_at(self.launcher / REBUILT, COMMUNITY)
        self.state_path = self.repo / "tv-state.json"
        self.java_asked = self.repo / "java-asked"

    def apk_at(self, path, package=OFFICIAL):
        path.parent.mkdir(parents=True, exist_ok=True)
        return write_apk(path, package)

    def leave_a_build(self):
        """The build folder as an earlier build left it, without running one."""
        (self.launcher / BUILT).parent.mkdir(parents=True)
        shutil.copy2(self.repo / "stand-in.apk", self.launcher / BUILT)

    def environment(self, extra):
        """The caller's environment without the scripts' own settings, and with `extra`."""
        env = {k: v for k, v in os.environ.items()
               if k.upper() not in ("APK", "TV_HOST", "SKIP_BUILD", "STOCK_LAUNCHER", "INPUT_KEY_SERVICE",
                                    "HOME_KEY_SERVICE", "RESTORE_KEY_SERVICES", "JAVA_HOME", "CDPATH")}
        env.update(FAKE_TV_STATE=str(self.state_path), FAKE_JAVA_ASKED=str(self.java_asked),
                   HOME=str(self.repo), USERPROFILE=str(self.repo), ANDROID_HOME=str(self.repo / "android-sdk"))
        env.update(extra)
        return env

    def run_words(self, words, cwd, env, sdk="34"):
        """Run one command line against a TV with its stock Home, and hand back what it said and the TV's state."""
        self.state_path.write_text(json.dumps({"sdk": sdk, "home": STOCK_HOME, "commands": [], "pushes": []}))
        for left in (self.built, self.java_asked, self.launcher / "local.properties"):
            left.unlink(missing_ok=True)
        result = subprocess.run(words, cwd=cwd, env=env, capture_output=True, text=True, timeout=300)
        return result, json.loads(self.state_path.read_text())

    def assertNothingBuilt(self):
        self.assertFalse(self.built.exists(), "Gradle was run")
        self.assertFalse((self.launcher / "local.properties").exists(), "local.properties was written")
        self.assertFalse(self.java_asked.exists(), "a JDK was looked for")

    def assertInstalled(self, result, state, apk, package):
        """The install ended well, the TV was handed exactly `apk`, and the app that became Home is `package`."""
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("Installed.", result.stdout)
        self.assertEqual([push["sha256"] for push in state["pushes"]], [sha256(apk)], state["pushes"])
        self.assertEqual(state["home"], package + ACTIVITY)

    def assertNamedFileInstalled(self, result, state, apk):
        self.assertInstalled(result, state, apk, OFFICIAL)
        self.assertEqual(Path(state["pushes"][0]["path"]), Path(apk), "the file is handed on by its absolute path")
        self.assertNothingBuilt()

    def assertBuildInstalled(self, result, state, built=True):
        self.assertInstalled(result, state, self.repo / "stand-in.apk", COMMUNITY)
        self.assertEqual(state["pushes"][0]["path"].replace("\\", "/"), BUILT, "the build folder's file, as before")
        self.assertEqual(self.built.exists(), built)

    def assertStoppedForThePath(self, result, state, given):
        said = result.stdout + result.stderr
        self.assertNotEqual(result.returncode, 0, said)
        # Windows PowerShell breaks a long message at the window's width, also inside a word, and PowerShell 7 puts
        # a bar in front of every line it wraps: neither is part of the message.
        flat = re.sub(r"[\s|]", "", said)
        for words in (f"{given} is not a file on this computer",
                      "Nothing was built, installed or changed on the TV. Check the path and run this again"):
            self.assertIn(re.sub(r"\s", "", words), flat, said)
        self.assertEqual([c for c in state["commands"] if c != SDK_QUESTION], [],
                         "nothing but the question for the TV's SDK may reach the TV")
        self.assertEqual(state["pushes"], [])
        self.assertEqual(state["home"], STOCK_HOME)
        self.assertNothingBuilt()


class NamedApkShTest(NamedApkCase):
    @classmethod
    def setUpClass(cls):
        # On Windows shutil.which finds System32\bash.exe, the WSL launcher, which fails when no distro is installed.
        if os.name != "posix" or not shutil.which("bash"):
            raise unittest.SkipTest("build-and-install.sh is a POSIX script; it needs bash")

    def make_python(self, tools):
        (tools / "venv" / "bin").mkdir(parents=True)
        client = tools / "venv" / "bin" / "python"
        client.write_text(f'#!/bin/sh\nexec "{sys.executable}" "$@"\n')
        client.chmod(0o755)
        # The JDK the script asks when JAVA_HOME is not set.
        self.shims = self.repo / "bin"
        self.shims.mkdir()
        (self.shims / "java").write_text(JAVA)
        (self.shims / "java").chmod(0o755)

    def typed(self, command, cwd=None, sdk="34", **extra):
        """Run a command line as it is typed in a shell, from the repo's folder unless `cwd` says another."""
        env = self.environment(dict(extra, PATH=f"{self.shims}:{os.environ['PATH']}"))
        return self.run_words(["bash", "-c", command], cwd or self.repo, env, sdk)

    def test_a_relative_path_means_the_folder_the_script_is_called_from(self):
        # The first is the usage comment's own command line, typed in the repo's folder.
        for command, cwd in ((f"APK={REBUILT} TV_HOST={TV} launcher/build-and-install.sh", self.repo),
                             (f"APK=./{REBUILT} TV_HOST={TV} ./launcher/build-and-install.sh", self.repo),
                             (f"APK=rebuilt/{self.rebuilt.name} TV_HOST={TV} ../launcher/build-and-install.sh",
                              self.repo / "work"),
                             (f"APK=../{REBUILT} TV_HOST={TV} ./build-and-install.sh", self.launcher)):
            with self.subTest(command=command):
                result, state = self.typed(command, cwd)
                self.assertInstalled(result, state, self.rebuilt, OFFICIAL)
                self.assertTrue(state["pushes"][0]["path"].startswith(f"{cwd}/"), state["pushes"])
                self.assertNothingBuilt()

    def test_the_line_the_rebuild_tool_prints_installs_the_file_it_names(self):
        # Exactly as printed, with a TV's address in the place of <tv ip>, typed in the repo's folder.
        spaced = self.apk_at(self.repo / "my files" / self.rebuilt.name)
        for apk in (self.rebuilt, spaced):
            with self.subTest(apk=apk):
                line = rebuild.install_line("posix", str(apk)).replace("<tv ip>", TV)
                result, state = self.typed(line)
                self.assertNamedFileInstalled(result, state, apk)

    def test_an_absolute_path_is_taken_as_it_is(self):
        elsewhere = self.repo.parent / "elsewhere"
        elsewhere.mkdir()
        result, state = self.typed(f"APK={self.rebuilt} TV_HOST={TV} {self.launcher}/build-and-install.sh", elsewhere)
        self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_a_path_with_a_space(self):
        spaced = self.apk_at(self.repo / "my files" / "own your tv.apk")
        for given in ("my files/own your tv.apk", str(spaced)):
            with self.subTest(given=given):
                result, state = self.typed(f"APK='{given}' TV_HOST={TV} launcher/build-and-install.sh")
                self.assertNamedFileInstalled(result, state, spaced)

    def test_nothing_is_built_whatever_skip_build_says(self):
        # A build of our own is there as well, and it is not the file that was asked for.
        self.leave_a_build()
        for skip in ("0", "1"):
            with self.subTest(SKIP_BUILD=skip):
                result, state = self.typed(
                    f"SKIP_BUILD={skip} APK={REBUILT} TV_HOST={TV} launcher/build-and-install.sh")
                self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_a_path_that_names_no_file_stops_before_the_tv_changes(self):
        # The last one is there from inside launcher/, and not from the folder the command is typed in.
        self.leave_a_build()
        for given in ("work/rebuilt/missing.apk", "no-such-folder/x.apk", str(self.repo / "x.apk"),
                      "work/rebuilt", BUILT):
            with self.subTest(given=given):
                result, state = self.typed(f"APK={given} TV_HOST={TV} launcher/build-and-install.sh")
                self.assertStoppedForThePath(result, state, f"APK={given}")
                self.assertIn(f"(looked for {self.repo / given})", result.stderr)

    def test_the_sdk_question_still_comes_first(self):
        result, state = self.typed(f"APK={REBUILT} TV_HOST={TV} launcher/build-and-install.sh", sdk="25")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("INSTALL_FAILED_OLDER_SDK", result.stderr)
        self.assertEqual((state["commands"], state["pushes"]), ([SDK_QUESTION], []))

    def test_an_empty_apk_counts_as_not_given(self):
        result, state = self.typed(f"APK= TV_HOST={TV} launcher/build-and-install.sh")
        self.assertBuildInstalled(result, state)

    def test_without_apk_the_build_folders_file_is_installed(self):
        result, state = self.typed(f"TV_HOST={TV} launcher/build-and-install.sh")
        self.assertBuildInstalled(result, state)
        self.assertTrue((self.launcher / "local.properties").exists())
        # The build of the run above is still there, and SKIP_BUILD=1 takes it.
        result, state = self.typed(f"SKIP_BUILD=1 TV_HOST={TV} launcher/build-and-install.sh")
        self.assertBuildInstalled(result, state, built=False)


class NamedApkPs1Test(NamedApkCase):
    @classmethod
    def setUpClass(cls):
        need_windows()

    def make_python(self, tools):
        tools_python(tools)

    def typed(self, *words, cwd=None, **extra):
        """Run the script with `words` as its arguments, from the repo's folder unless `cwd` says another."""
        return self.run_words([POWERSHELL, "-NoProfile", "-NonInteractive", "-File",
                               str(self.launcher / PS1.name), "-TvHost", TV, *words], cwd or self.repo,
                              self.environment(extra))

    def test_a_relative_path_means_the_folder_the_script_is_called_from(self):
        for given, cwd in ((REBUILT.replace("/", "\\"), self.repo), (REBUILT, self.repo),
                           (f"rebuilt\\{self.rebuilt.name}", self.repo / "work")):
            with self.subTest(given=given):
                result, state = self.typed("-Apk", given, cwd=cwd)
                self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_the_command_typed_in_a_powershell_window(self):
        # In a window, the folder is PowerShell's own: `cd` there does not move the process's current folder.
        typed = (f"Set-Location '{self.repo}'; launcher\\build-and-install.ps1 -TvHost {TV} -Apk "
                 + REBUILT.replace("/", "\\"))
        result, state = self.run_words([POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", typed],
                                       self.repo.parent, self.environment({}))
        self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_the_line_the_rebuild_tool_prints_installs_the_file_it_names(self):
        # Exactly as printed, with a TV's address in the place of <tv ip>, as one command line run in the repo's folder.
        spaced = self.apk_at(self.repo / "my files" / self.rebuilt.name)
        for apk in (self.rebuilt, spaced):
            with self.subTest(apk=apk):
                line = rebuild.install_line("windows", str(apk)).replace("<tv ip>", TV)
                result, state = self.run_words(line, self.repo, self.environment({}))
                self.assertNamedFileInstalled(result, state, apk)

    def test_an_absolute_path_is_taken_as_it_is(self):
        result, state = self.typed("-Apk", str(self.rebuilt), cwd=self.repo.parent)
        self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_a_path_with_a_space(self):
        spaced = self.apk_at(self.repo / "my files" / "own your tv.apk")
        for given in ("my files\\own your tv.apk", str(spaced)):
            with self.subTest(given=given):
                result, state = self.typed("-Apk", given)
                self.assertNamedFileInstalled(result, state, spaced)

    def test_nothing_is_built_whatever_skip_build_says(self):
        self.leave_a_build()
        for skip in ("0", "1"):
            with self.subTest(SKIP_BUILD=skip):
                result, state = self.typed("-Apk", REBUILT, SKIP_BUILD=skip)
                self.assertNamedFileInstalled(result, state, self.rebuilt)

    def test_a_path_that_names_no_file_stops_before_the_tv_changes(self):
        self.leave_a_build()
        for given in ("work\\rebuilt\\missing.apk", "no-such-folder\\x.apk", str(self.repo / "x.apk"),
                      "work\\rebuilt", BUILT):
            with self.subTest(given=given):
                result, state = self.typed("-Apk", given)
                self.assertStoppedForThePath(result, state, f"-Apk {given}")
                self.assertEqual(state["commands"], [], "this script asks the TV nothing before it has a file")

    def test_an_empty_apk_counts_as_not_given(self):
        self.leave_a_build()
        typed = f"launcher\\build-and-install.ps1 -TvHost {TV} -Apk ''"
        result, state = self.run_words([POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", typed], self.repo,
                                       self.environment({"SKIP_BUILD": "1"}))
        self.assertBuildInstalled(result, state, built=False)

    def test_without_apk_the_build_folders_file_is_installed(self):
        java = self.repo / "java" / "bin" / "java.exe"
        java.parent.mkdir(parents=True)
        java.write_bytes(b"")
        result, state = self.typed(JAVA_HOME=str(self.repo / "java"))
        self.assertBuildInstalled(result, state)
        self.assertTrue((self.launcher / "local.properties").exists())
        result, state = self.typed(SKIP_BUILD="1")
        self.assertBuildInstalled(result, state, built=False)


class NamedApkTextTest(unittest.TestCase):
    """What the two scripts say, read as text: it holds where only one of them can run."""

    def setUp(self):
        self.sh = SH.read_text(encoding="utf-8")
        self.ps1 = PS1.read_text(encoding="utf-8")

    def test_the_path_is_resolved_before_the_folder_change(self):
        for text, resolved, change in (
                (self.sh, "\nGIVEN_APK=${APK:-}\n", '\ncd "$(dirname "$0")"\n'),
                (self.ps1, "(Resolve-Path -LiteralPath $Apk)", "\nSet-Location $PSScriptRoot\n")):
            with self.subTest(change=change.strip()):
                self.assertEqual((text.count(resolved), text.count(change)), (1, 1))
                self.assertLess(text.index(resolved), text.index(change))

    def test_the_messages_are_twins(self):
        sh = re.sub(r'" >&2\n\s*echo "', " ", self.sh)
        for words in ("is not a file on this computer (looked for ",
                      "Nothing was built, installed or changed on the TV. Check the path and run this again; "
                      "a relative path starts in the folder you run this script from."):
            with self.subTest(words=words):
                self.assertIn(words, sh)
                self.assertIn(words, self.ps1)

    def test_the_usage_comments_name_it(self):
        head = self.sh[:self.sh.index("\nset -euo pipefail")]
        self.assertIn(f"\n#   APK={REBUILT} TV_HOST={TV} launcher/build-and-install.sh", head)
        self.assertIn("\n# APK=<file> installs that file instead of building one", head)
        head = self.ps1[:self.ps1.index("\nparam(")]
        self.assertIn("[-Apk <file>]", head)
        self.assertIn("-Apk " + REBUILT.replace("/", "\\"), head)


if __name__ == "__main__":
    unittest.main()

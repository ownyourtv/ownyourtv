"""OwnYourTV: the install scripts read back the three permissions they give, and tell the TV a computer is installing.

launcher/build-and-install.sh and .ps1 give the launcher ACCESS_FINE_LOCATION, REQUEST_INSTALL_PACKAGES and, in a step
of its own, WRITE_SECURE_SETTINGS. The first two printed `location-granted` and `install-allowed` whatever the TV
answered, so an install that gave none of them looked like one that worked. Now the scripts ask the TV at the end what
it holds, for Android user 0, give a missing one once more, ask again, and name what is still missing with what will not
work. That is a warning, never an error: the launcher is installed and is Home by then. A TV that stops answering, or a
dumpsys that fails or runs out of time, is "could not be checked" and never "not given".

The script of this computer runs here from start to end against a fake TV: the .ps1 on Windows, the .sh elsewhere. The
permission commands are run as the script sent them, in sh, against a `pm`, an `appops` and a `dumpsys` that keep what
was given in files and lay the dump out as Android 14 prints it on a TV with a second user.

The last class holds the twins to each other: the same read-back text, the same verdict on the same answer, the same
words. It needs PowerShell and a bash (Git Bash on Windows).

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
from test_ps1_twins_run import POWERSHELL, block, local_bash, need_powershell, need_windows, tools_python  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
SH = ROOT / "launcher" / "build-and-install.sh"
PS1 = ROOT / "launcher" / "build-and-install.ps1"
OFFICIAL = "com.ownyourtv.launcher"
COMMUNITY = "com.ownyourtv.launcher.community"
ACTIVITY = "/com.gathin.tvhome.MainActivity"
STOCK_HOME = "com.google.android.tvlauncher/.MainActivity"
EXTRA = "--ez com.ownyourtv.launcher.COMPUTER_INSTALL true"
LOCATION, INSTALL, SECURE = "ACCESS_FINE_LOCATION", "REQUEST_INSTALL_PACKAGES", "WRITE_SECURE_SETTINGS"
ALL = (LOCATION, INSTALL, SECURE)
WITHOUT = {
    LOCATION: "Home cannot show the name of the Wi-Fi network",
    INSTALL: "the launcher cannot install its own updates without asking on the TV",
    SECURE: "the launcher cannot take over the TV's screensaver nor put the key helpers back",
}
# What the first try prints for a permission the TV took.
MARKER = {LOCATION: "location-granted", INSTALL: "install-allowed", SECURE: "secure-settings-granted"}
FOR_GOOD = 99

# Stands in for tools/tv.py: a TV that takes every step of the install, and runs the permission commands in sh.
FAKE_TV = r'''
import json
import os
import subprocess
import sys

TV = os.environ["FAKE_TV"]
STATE = os.path.join(TV, "state.json")
with open(STATE) as f:
    state = json.load(f)


def in_sh(command):
    env = dict(os.environ, PATH=os.path.join(TV, "bin") + os.pathsep + os.environ["PATH"])
    # A TV's shell has one stream over ADB: what a command says on stderr comes back with the rest.
    return subprocess.run([os.environ["FAKE_SH"], "-c", command], env=env, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, text=True).stdout


def lost(command):
    """Whether the connection drops here. The second try is lost together with the read-back after it."""
    if "appops get" in command:
        state["read_backs"] += 1
        return state["read_backs"] in state["lost_read_backs"]
    if command.startswith("pm grant") and "WRITE_SECURE_SETTINGS" in command and not state["read_backs"]:
        return state["lost_secure_step"]
    return False


def answer(command):
    if "getprop ro.product.device" in command:
        return "sample_tv\n"
    if "pm install" in command:
        return "Success\n"
    if "am start" in command:
        return "Status: ok\n"
    if "set-home-activity" in command:
        state["home"] = command.split()[-1]
        return ""
    if "resolve-activity" in command:
        return state["home"] + "\n"
    if "pm grant" in command or "appops" in command or "dumpsys package" in command:
        return in_sh(command)
    return ""


status = 0
batch = "--batch" in sys.argv[1:]
for command in [line.strip() for line in sys.stdin if line.strip()] if batch else sys.argv[-1:]:
    state["commands"].append(command)
    if lost(command):
        sys.stderr.write("the connection to the TV dropped\n")
        status = 1
        break
    if batch:
        sys.stdout.write("$ " + command + "\n")
    sys.stdout.write(answer(command))
with open(STATE, "w") as f:
    json.dump(state, f)
sys.exit(status)
'''

# Each permission has a file `refusals-<name>` with how often it is still refused, `keeps-nothing-<name>` when the TV
# answers without an error and gives nothing, and `given-<name>` once it is given.
GIVE = """#!/bin/sh
left=$(cat "$FAKE_TV/refusals-$1")
if [ "$left" -gt 0 ]; then
  echo $((left - 1)) > "$FAKE_TV/refusals-$1"
  echo "java.lang.SecurityException: $1 is refused here" >&2
  exit 255
fi
[ -e "$FAKE_TV/keeps-nothing-$1" ] || : > "$FAKE_TV/given-$1"
"""
PM = """#!/bin/sh
[ "$1 $2" = "grant $(cat "$FAKE_TV/package")" ] || exit 1
give "${3#android.permission.}"
"""
APPOPS = """#!/bin/sh
[ "$2 $3" = "$(cat "$FAKE_TV/package") REQUEST_INSTALL_PACKAGES" ] || exit 1
case "$1 $4" in
  "set allow") give "$3" ;;
  "get ") if [ -e "$FAKE_TV/given-$3" ]; then echo "$3: allow; time=+5m1s2ms ago"
          else echo "No operations."; echo "Default mode: default"; fi ;;
esac
"""
DUMPSYS = """#!/bin/sh
[ "$1" = package ] || exit 1
if [ "$2" != "$(cat "$FAKE_TV/package")" ]; then echo "Unable to find package: $2"; exit 0; fi
how=$(cat "$FAKE_TV/dump")
if [ "$how" = fails ]; then echo "cmd: Can't find service: package" >&2; exit 20; fi
holds() { if [ -e "$FAKE_TV/given-$1" ]; then echo true; else echo false; fi; }
other=$(cat "$FAKE_TV/second-user")
cat <<END
Preferred Activities User 0:
  Non-Data Actions:
      android.intent.action.MAIN:
Packages:
  Package [$2] (1a2b3c):
    requested permissions:
      android.permission.ACCESS_FINE_LOCATION
      android.permission.REQUEST_INSTALL_PACKAGES
      android.permission.WRITE_SECURE_SETTINGS
END
if [ "$how" = "runs out of time" ]; then
  echo "*** SERVICE 'package' DUMP TIMEOUT (10000ms) EXPIRED ***"; exit 0
fi
echo "    install permissions:"
echo "      android.permission.INTERNET: granted=true"
echo "      android.permission.WRITE_SECURE_SETTINGS: granted=$(holds WRITE_SECURE_SETTINGS)"
[ -z "$other" ] || echo "      android.permission.WRITE_SECURE_SETTINGS: granted=$other, userId=10"
echo "    User 0: ceDataInode=26628 installed=true hidden=false suspended=false"
echo "      runtime permissions:"
echo "        android.permission.ACCESS_FINE_LOCATION: granted=$(holds ACCESS_FINE_LOCATION), flags=[ USER_SENSITIVE_WHEN_GRANTED]"
if [ -n "$other" ]; then
  echo "    User 10: ceDataInode=0 installed=true hidden=false suspended=false"
  echo "      runtime permissions:"
  echo "        android.permission.ACCESS_FINE_LOCATION: granted=$other"
fi
echo "Dexopt state:"
echo "    User 0:"
echo "    User 0:"
"""


def without_spaces(text):
    """PowerShell breaks a long warning at the window's width, also inside a word."""
    return re.sub(r"\s", "", text)


class InstallCase(unittest.TestCase):
    """This computer's script, in a folder laid out as the repo, with a file to install and the fake TV."""

    def setUp(self):
        if os.name == "nt":
            need_windows()
            sh = local_bash()
        elif os.name == "posix" and shutil.which("bash"):
            sh = "sh"
        else:
            raise unittest.SkipTest("build-and-install.sh needs bash")
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)
        launcher, tools, self.tv = (self.repo / name for name in ("launcher", "tools", "tv"))
        for folder in (launcher, tools, self.tv / "bin"):
            folder.mkdir(parents=True)
        self.apk = self.repo / "launcher.apk"
        shutil.copy2(ROOT / "tools" / "apk_package.py", tools)
        (tools / "tv.py").write_text(FAKE_TV)
        (tools / "b64push.py").write_text('print("pushed")\n')
        for name, body in (("give", GIVE), ("pm", PM), ("appops", APPOPS), ("dumpsys", DUMPSYS)):
            (self.tv / "bin" / name).write_text(body, newline="\n")
            (self.tv / "bin" / name).chmod(0o755)
        if os.name == "nt":
            tools_python(tools)
            script = shutil.copy2(PS1, launcher)
            self.command = [POWERSHELL, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script,
                            "-Apk", str(self.apk)]
        else:
            client = tools / "venv" / "bin" / "python"
            client.parent.mkdir(parents=True)
            client.write_text(f'#!/bin/sh\nexec "{sys.executable}" "$@"\n')
            client.chmod(0o755)
            self.command = ["bash", shutil.copy2(SH, launcher)]
        self.env = {k: v for k, v in os.environ.items()
                    if k not in ("STOCK_LAUNCHER", "INPUT_KEY_SERVICE", "HOME_KEY_SERVICE", "RESTORE_KEY_SERVICES",
                                 "SKIP_BUILD", "APK")}
        self.env.update(TV_HOST="192.168.1.50", FAKE_TV=str(self.tv), FAKE_SH=sh, HOME=str(self.repo),
                        USERPROFILE=str(self.repo))

    def install(self, package=OFFICIAL, refusals=None, keeps_nothing=(), second_user="", dump="answers", stock=None,
                retired_flag=None, lost_read_backs=(), lost_secure_step=False):
        """Run the script against a TV that holds none of the three yet; hand back all it said, and the TV's state."""
        write_apk(self.apk, package)
        for left in [*self.tv.glob("given-*"), *self.tv.glob("keeps-nothing-*")]:
            left.unlink()
        for name in ALL:
            (self.tv / f"refusals-{name}").write_text(str((refusals or {}).get(name, 0)))
        for name in keeps_nothing:
            (self.tv / f"keeps-nothing-{name}").write_text("")
        for name, value in (("package", package), ("second-user", second_user), ("dump", dump)):
            (self.tv / name).write_text(value)
        state_path = self.tv / "state.json"
        state_path.write_text(json.dumps({
            "home": STOCK_HOME, "commands": [], "read_backs": 0, "lost_read_backs": list(lost_read_backs),
            "lost_secure_step": lost_secure_step}))
        command, env = list(self.command), dict(self.env)
        if os.name == "nt":
            command += ["-StockLauncher", stock] if stock else []
            command += ["-RestoreKeyServices"] if retired_flag else []
        else:
            env["APK"] = str(self.apk)
            env.update({"STOCK_LAUNCHER": stock} if stock else {})
            env.update({"RESTORE_KEY_SERVICES": retired_flag} if retired_flag else {})
        result = subprocess.run(command, cwd=self.repo, env=env, capture_output=True, text=True, timeout=300)
        said = result.stdout + result.stderr
        state = json.loads(state_path.read_text())
        # Whatever the TV answers about the permissions, the install ends as one that worked.
        self.assertEqual(result.returncode, 0, said)
        self.assertIn("Installed. Press Home on the remote to see it.", said)
        self.assertEqual(state["home"], package + ACTIVITY)
        return said, state

    def assertReport(self, said, given=(), missing=(), unread=()):
        """The report names exactly these, each in its one place."""
        self.assertEqual(sorted([*given, *missing, *unread]), sorted(ALL), "the case itself")
        flat = without_spaces(said)
        line = "Permissions given, read back from the TV: "
        self.assertEqual(flat.count(without_spaces(line)), 1 if given else 0, said)
        if given:
            self.assertIn(without_spaces(f"{line}{', '.join(p for p in ALL if p in given)}."), flat, said)
        for name in ALL:
            self.assertEqual(flat.count(without_spaces(
                f"WARNING: the TV did not give {name}, also on a second try. The launcher is installed and is Home; "
                f"without this permission {WITHOUT[name]}.")), 1 if name in missing else 0, said)
        self.assertEqual(flat.count("didnotgive"), len(missing), said)
        line = "WARNING: could not be checked, because the TV did not answer in full: "
        self.assertEqual(flat.count(without_spaces(line)), 1 if unread else 0, said)
        if unread:
            self.assertIn(without_spaces(f"{line}{', '.join(p for p in ALL if p in unread)}. The launcher is "
                                         "installed and is Home. Check by hand once the TV answers: "), flat, said)

    def assertMarkers(self, said, names):
        """What the first try prints: a line for each permission the TV took without an error, and no other."""
        lines = said.splitlines()
        self.assertEqual([p for p in ALL if MARKER[p] in lines], [p for p in ALL if p in names], said)

    @staticmethod
    def read_backs(state):
        return [c for c in state["commands"] if "appops get" in c]


class PermissionReportTest(InstallCase):
    def test_all_three_are_given_and_read_back_last(self):
        said, state = self.install()
        self.assertReport(said, given=ALL)
        self.assertMarkers(said, ALL)
        self.assertNotIn("WARNING", said)
        self.assertNotIn("once more", said)
        commands = state["commands"]
        self.assertEqual(self.read_backs(state), commands[-1:], "one read-back, and nothing after it")
        self.assertEqual(commands[-2],
                         f"pm grant {OFFICIAL} android.permission.{SECURE} && echo secure-settings-granted")
        # The step before it is the check that Home is ours, as before.
        self.assertIn("resolve-activity", commands[-3])

    def test_one_that_was_refused_is_given_on_the_second_try(self):
        for name in ALL:
            with self.subTest(refused_once=name):
                said, state = self.install(refusals={name: 1})
                self.assertReport(said, given=ALL)
                self.assertMarkers(said, [p for p in ALL if p != name])
                self.assertNotIn("WARNING", said)
                self.assertIn("Not every permission was given; trying the missing ones once more.", said)
                again = (f"appops set {OFFICIAL} {name} allow; appops write-settings >/dev/null 2>&1" if name == INSTALL
                         else f"pm grant {OFFICIAL} android.permission.{name}")
                tail = state["commands"][-3:]
                self.assertEqual(tail[1], again, "only the missing one is given again")
                self.assertEqual(self.read_backs(state), [tail[0], tail[2]])

    def test_one_that_stays_refused_is_named_with_what_will_not_work(self):
        for name in ALL:
            with self.subTest(refused=name):
                said, state = self.install(refusals={name: FOR_GOOD})
                self.assertReport(said, given=[p for p in ALL if p != name], missing=[name])
                self.assertMarkers(said, [p for p in ALL if p != name])
                self.assertIn(f"{name} is refused here", said, "the TV's own reason is shown")
                self.assertEqual(len(self.read_backs(state)), 2, "it is tried once more, not in a loop")

    def test_a_tv_that_refuses_all_three(self):
        said, state = self.install(refusals=dict.fromkeys(ALL, FOR_GOOD))
        self.assertReport(said, missing=ALL)
        self.assertMarkers(said, ())
        self.assertEqual(len(self.read_backs(state)), 2)

    def test_a_tv_that_answers_without_an_error_and_gives_nothing(self):
        # The markers are printed here: the TV took the commands. Only the read-back shows that it kept nothing.
        said, _ = self.install(keeps_nothing=ALL)
        self.assertMarkers(said, ALL)
        self.assertReport(said, missing=ALL)

    def test_only_user_0_counts(self):
        # What a second Android user holds is neither ours nor missed.
        said, _ = self.install(second_user="true", refusals={LOCATION: FOR_GOOD, SECURE: FOR_GOOD})
        self.assertReport(said, given=[INSTALL], missing=[LOCATION, SECURE])
        said, state = self.install(second_user="false")
        self.assertReport(said, given=ALL)
        self.assertEqual(len(self.read_backs(state)), 1)

    def test_a_connection_lost_at_the_read_back_is_not_a_missing_permission(self):
        said, state = self.install(lost_read_backs=[1], refusals={SECURE: FOR_GOOD})
        self.assertReport(said, unread=ALL)
        self.assertEqual(state["commands"][-1:], self.read_backs(state), "nothing is given again on a guess")

    def test_a_connection_lost_after_the_second_try(self):
        # What the first read-back saw stays true; what was missing then is unknown now.
        said, _ = self.install(lost_read_backs=[2], refusals={INSTALL: 1})
        self.assertReport(said, given=[LOCATION, SECURE], unread=[INSTALL])

    def test_a_connection_lost_at_the_secure_settings_step(self):
        # That step stops nothing, and the read-back finds what it left out.
        said, _ = self.install(lost_secure_step=True)
        self.assertReport(said, given=ALL)
        self.assertMarkers(said, [LOCATION, INSTALL])

    def test_a_dump_that_fails_or_runs_out_of_time_is_not_a_missing_permission(self):
        for dump in ("fails", "runs out of time"):
            with self.subTest(dump=dump):
                said, state = self.install(dump=dump)
                self.assertReport(said, given=[INSTALL], unread=[LOCATION, SECURE])
                self.assertEqual(len(self.read_backs(state)), 1)

    def test_a_community_build_is_asked_for_under_its_own_id(self):
        said, state = self.install(package=COMMUNITY, refusals={LOCATION: 1, INSTALL: 1})
        self.assertReport(said, given=ALL)
        self.assertFalse([c for c in state["commands"] if re.search(re.escape(OFFICIAL) + r"(?![.\w])", c)],
                         "nothing may name the official app when the APK is the community build")

    def test_the_retired_flag_changes_nothing(self):
        # RESTORE_KEY_SERVICES / -RestoreKeyServices on an old command line: accepted and ignored.
        sent = [self.install(retired_flag=value)[1]["commands"] for value in (None, "0", "1")]
        self.assertEqual(sent[0], sent[1])
        self.assertEqual(sent[0], sent[2])


class ComputerInstallTest(InstallCase):
    def test_the_start_check_says_that_a_computer_is_installing(self):
        # The extra keeps its name under the community ID too: it is a word both sides know, not the app's own ID.
        for package in (OFFICIAL, COMMUNITY):
            home = package + ACTIVITY
            for stock, start in ((None, "am start -W -a android.intent.action.MAIN -c android.intent.category.HOME "
                                        f"-n {home} {EXTRA}"),
                                 ("none", f"am start -W -n {home} {EXTRA}")):
                with self.subTest(package=package, stock=stock):
                    _, state = self.install(package=package, stock=stock)
                    self.assertEqual([c for c in state["commands"] if "am start" in c], [start])


# (what the TV answered, the state of ACCESS_FINE_LOCATION, REQUEST_INSTALL_PACKAGES and WRITE_SECURE_SETTINGS)
ALLOWED = f"{INSTALL}={INSTALL}: allow"
ANSWERS = [
    (f"user0=3\n{LOCATION}=1\n{SECURE}=1\n{ALLOWED}\n", "given given given"),
    (f"user0=3\r\n{LOCATION}=1\r\n{SECURE}=1\r\n{ALLOWED}\r\n", "given given given"),
    (f"user0=1\n{LOCATION}=2\n{SECURE}=12\n{ALLOWED}; time=+3m2s ago\n", "given given given"),
    (f"user0=1\n{LOCATION}=0\n{SECURE}=0\n{INSTALL}=No operations. Default mode: default\n", "missing missing missing"),
    (f"user0=1\n{LOCATION}=0\n{SECURE}=1\n{INSTALL}={INSTALL}: ignore; rejectTime=+1m ago\n", "missing missing given"),
    (f"user0=1\n{LOCATION}=1\n{SECURE}=0\n{INSTALL}=Uid mode: {INSTALL}: allow\n", "given given missing"),
    (f"user0=0\n{LOCATION}=0\n{SECURE}=0\n{ALLOWED}\n", "unread given unread"),
    (f"cmd: Can't find service: package\nuser0=0\n{LOCATION}=0\n{SECURE}=0\n{INSTALL}=\n", "unread unread unread"),
    (f"{LOCATION}=0\n{SECURE}=0\n", "unread unread unread"),
    # The command itself, as a client that echoes it would hand it back, is no answer.
    (f"$ echo user0=$(dumpsys package x); echo {LOCATION}=$(dumpsys package x); echo {ALLOWED}\n",
     "unread unread unread"),
    ("", "unread unread unread"),
]


class TwinsTest(unittest.TestCase):
    """The two scripts, against each other and as text."""

    def setUp(self):
        self.sh, self.ps1 = SH.read_text(encoding="utf-8"), PS1.read_text(encoding="utf-8")

    def bash(self, script, *args):
        return subprocess.run([local_bash(), "-c", script, "twin", *args], capture_output=True, text=True, check=True,
                              timeout=60).stdout

    def powershell(self, script, **env):
        need_powershell()
        return subprocess.run([POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", script], capture_output=True,
                              text=True, check=True, timeout=120, env=dict(os.environ, **env)).stdout

    def line(self, text, start):
        found = [line for line in text.splitlines() if line.startswith(start)]
        self.assertEqual(len(found), 1, f"one line starting {start!r}")
        return found[0]

    def test_both_send_the_same_read_back(self):
        for package in (OFFICIAL, COMMUNITY):
            with self.subTest(package=package):
                sh = self.bash(f"LAUNCHER_PKG={package}\n{self.line(self.sh, 'READ_BACK=')}\nprintf %s \"$READ_BACK\"")
                ps1 = self.powershell(f"$launcherPkg = '{package}'\n{self.line(self.ps1, '$readBack = ')}\n"
                                      "[Console]::Out.Write($readBack)")
                self.assertEqual(sh, ps1)
                self.assertNotIn('"', sh, "Windows PowerShell 5.1 drops double quotes from a native argument")
                for words in (f"dumpsys package {package} | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | "
                              "grep -c 'ACCESS_FINE_LOCATION: granted=true'",
                              f"dumpsys package {package} | grep 'WRITE_SECURE_SETTINGS: granted=true' | "
                              "grep -vc 'userId=[1-9]'",
                              f"appops get {package} REQUEST_INSTALL_PACKAGES"):
                    self.assertIn(words, sh)

    def test_both_read_an_answer_alike(self):
        sh = block(SH, "permission_state() {") + f'\nfor p in {" ".join(ALL)}; do permission_state "$1" "$p"; done'
        ps1 = (block(PS1, "function Get-PermissionState(")
               + "\n" + ", ".join(f"'{p}'" for p in ALL)
               + " | ForEach-Object { Get-PermissionState $env:TV_ANSWER $_ }")
        for answer, states in ANSWERS:
            with self.subTest(answer=answer, script="sh"):
                self.assertEqual(self.bash(sh, answer).split(), states.split())
        need_powershell()
        for answer, states in ANSWERS:
            with self.subTest(answer=answer, script="ps1"):
                self.assertEqual(self.powershell(ps1, TV_ANSWER=answer).split(), states.split())

    def test_both_start_the_launcher_with_the_same_extra(self):
        self.assertEqual(self.line(self.sh, "COMPUTER_INSTALL="), f'COMPUTER_INSTALL="{EXTRA}"')
        self.assertEqual(self.line(self.ps1, "$computerInstall = "), f"$computerInstall = '{EXTRA}'")
        for text, start, used in ((self.sh, "START_CMD=", "$COMPUTER_INSTALL"),
                                  (self.ps1, '"am start -W', "$computerInstall")):
            starts = [line for line in text.splitlines() if start in line and "am start -W" in line]
            self.assertEqual(len(starts), 2, "with the stock launcher going off, and with it left alone")
            for line in starts:
                self.assertIn(f"{used}\"", line)

    def test_both_say_the_same(self):
        for words in ("Permissions given, read back from the TV: ",
                      "Not every permission was given; trying the missing ones once more.",
                      ", also on a second try. The launcher is installed and is Home; without this permission ",
                      "could not be checked, because the TV did not answer in full: ",
                      ". The launcher is installed and is Home. Check by hand once the TV answers: ",
                      *WITHOUT.values()):
            for name, text in (("sh", self.sh), ("ps1", self.ps1)):
                with self.subTest(words=words, script=name):
                    self.assertEqual(text.count(words), 1)

    def test_nothing_after_home_is_confirmed_stops_the_install(self):
        for text, comment, stops in ((self.sh, "SECURE=", ("exit ", "return 1")), (self.ps1, "$secure = ", ("throw", "exit "))):
            tail = text[text.index(f"\n{comment}"):]
            code = "\n".join(line for line in tail.splitlines() if not line.lstrip().startswith("#"))
            for stop in stops:
                self.assertNotIn(stop, code)
            self.assertIn("Installed. Press Home on the remote to see it.", tail.rstrip().splitlines()[-1])

    def test_the_permission_is_never_taken_away_and_the_old_switch_is_never_read(self):
        for name, text, comment in (("sh", self.sh, "#"), ("ps1", self.ps1, "#")):
            with self.subTest(script=name):
                self.assertNotIn("pm revoke", text)
                self.assertTrue([line for line in text.splitlines()
                                 if re.search("RESTORE_KEY_SERVICES|-RestoreKeyServices", line)
                                 and "accepted and ignored" in line], "the usage comment still names it")
                read = [line.strip() for line in text.splitlines() if not line.lstrip().startswith(comment)
                        and re.search("RESTORE_KEY_SERVICES|RestoreKeyServices", line)]
                # The .ps1 still declares it, so that an old command line is not an error.
                self.assertEqual(read, ["[switch]$RestoreKeyServices"] if name == "ps1" else [])


if __name__ == "__main__":
    unittest.main()

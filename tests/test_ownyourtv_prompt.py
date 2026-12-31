"""OwnYourTV: PROMPT.md and docs/install/typed-commands.md keep their markers and agree with the scripts.

The website lifts the text between each pair of markers exactly, and its own test fails when its copy
differs, so a marker that is missing, doubled or out of order breaks the install page. The install prompt
and the typed commands name the download address on one line each, which a local test replaces.

Both were written from launcher/build-and-install.sh and tools/disable.sh: the Home component, the stock
launchers the script knows, the setup wizard and its Wi-Fi ownership check, and the launcher's minSdk. A
change there that is not carried into the prompts fails here. They install the official release, so the
Home component is the script's with the official app's ID put in (the script reads the ID out of the APK it
installs; tools/launcher_package.py names the official one).

One installer at a time: a computer install closes OwnYourTV again right after its start check, because OwnYourTV
offers its own setup on the TV while it is not Home; the start check also tells it that a computer installs it.
The routes find their way back after a restart nobody asked for, and read the permissions back instead of believing
that they were given. The typed lines are run here with a stand-in for adb, never the real one.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from launcher_package import OFFICIAL  # noqa: E402

PROMPT = (ROOT / "PROMPT.md").read_text(encoding="utf-8")
TYPED = (ROOT / "docs" / "install" / "typed-commands.md").read_text(encoding="utf-8")
INSTALL_SH = (ROOT / "launcher" / "build-and-install.sh").read_text(encoding="utf-8")
DISABLE_SH = (ROOT / "tools" / "disable.sh").read_text(encoding="utf-8")
GRADLE = (ROOT / "launcher" / "app" / "build.gradle").read_text(encoding="utf-8")

PROMPTS = ("install", "put-back", "update")
TYPED_BLOCKS = ("before", "tv", "windows", "macos", "linux", "after", "put-back-windows", "put-back-macos", "put-back-linux")
ADDRESS = "https://ownyourtv.com/download.json"
SETUP = "com.google.android.tungsten.setupwraith"
SECURE_GRANT = "pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS"
# The extra tells OwnYourTV that a computer installs it: it then offers no setup of its own while it is not Home.
COMPUTER_INSTALL = " --ez com.ownyourtv.launcher.COMPUTER_INSTALL true"
START = ("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME "
         "-n com.ownyourtv.launcher/com.gathin.tvhome.MainActivity" + COMPUTER_INSTALL)
CLOSE = "am force-stop com.ownyourtv.launcher"
OWN_SETUP = "Make OwnYourTV your home screen"
DEBUGGING_OFF = "settings put global adb_enabled 0"
TYPED_ROUTES = ("windows", "macos", "linux")
SPONSORED = "com.ownyourtv.launcher/com.ownyourtv.launcher.SponsoredDream"
SAVER_GET = "settings get secure screensaver_components"
DELAY_GET = "settings get system screen_off_timeout"


def block(text, kind, name):
    """The text between <!-- kind:name:start --> and <!-- kind:name:end -->, each present exactly once."""
    start, end = f"<!-- {kind}:{name}:start -->", f"<!-- {kind}:{name}:end -->"
    assert text.count(start) == 1 and text.count(end) == 1, f"{kind}:{name} markers are not there exactly once"
    body = text[text.index(start) + len(start):text.index(end)]
    assert body.strip(), f"{kind}:{name} is empty or its end comes first"
    return body


def code_blocks(body):
    """The commands of every fenced block of a typed route, in order."""
    return re.findall(r"^```(?:powershell|bash)\n(.*?)\n```$", body, re.S | re.M)


def prompt_step(text, number):
    """Step `number` of a prompt, up to the next numbered step."""
    start = re.search(rf"^{number}\. ", text, re.M).start()
    after = re.search(rf"^{number + 1}\. ", text, re.M)
    return text[start:after.start() if after else len(text)]


def permission_check():
    """The three commands of the install prompt that read the permissions back, in its order."""
    lines = block(PROMPT, "prompt", "install").splitlines()
    first = next(i for i, line in enumerate(lines) if "ACCESS_FINE_LOCATION: granted=true" in line)
    return [line.strip() for line in lines[first:first + 3]]


def local_bash():
    """A bash for the macOS and Linux lines. Windows' own System32 bash is a WSL launcher, so Git's is taken there."""
    if os.name == "nt":
        git = shutil.which("git")   # Git/cmd, or Git/mingw64/bin when this runs from Git Bash itself
        found = [up / "bin" / "bash.exe" for up in (Path(git).parents[1:3] if git else ())]
        bash = next((str(path) for path in found if path.is_file()), None)
    else:
        bash = shutil.which("bash")
    if not bash:
        raise unittest.SkipTest("needs bash, on Windows Git Bash")
    return bash


def script_value(name):
    """A NAME=value line of build-and-install.sh, with the official app's ID put in for $LAUNCHER_PKG."""
    value = re.search(rf"^{name}=(.*)$", INSTALL_SH, re.M).group(1).strip().strip('"')
    return value.replace("$LAUNCHER_PKG", OFFICIAL)


class MarkersTest(unittest.TestCase):
    def test_each_prompt_is_marked_once_with_plain_text_inside(self):
        for name in PROMPTS:
            with self.subTest(prompt=name):
                body = block(PROMPT, "prompt", name)
                self.assertNotIn("```", body, "a prompt block holds plain text, no Markdown fence")
                self.assertNotIn("<!--", body, "a marker inside a prompt block")

    def test_each_typed_block_is_marked_once(self):
        for name in TYPED_BLOCKS:
            with self.subTest(block=name):
                self.assertNotIn("<!--", block(TYPED, "typed", name))

    def test_the_download_address_is_on_one_line_in_each_place(self):
        install = block(PROMPT, "prompt", "install")
        self.assertEqual([f"Download information: {ADDRESS}"],
                         [l for l in install.split("\n") if l.startswith("Download information:")])
        for name in ("put-back", "update"):
            self.assertNotIn(ADDRESS, block(PROMPT, "prompt", name), "only the install prompt downloads")
        self.assertEqual(1, block(TYPED, "typed", "windows").count(f"$downloadInfo = '{ADDRESS}'"))
        for name in ("macos", "linux"):
            self.assertEqual(1, block(TYPED, "typed", name).count(f"DOWNLOAD_INFO={ADDRESS}"))
        self.assertEqual(1, PROMPT.count(ADDRESS))
        self.assertEqual(3, TYPED.count(ADDRESS))


class RestoreFolderTest(unittest.TestCase):
    """Run the first, read-only restore block in a temporary home with a fake adb."""

    def test_only_the_matching_tv_can_read_its_undo_record(self):
        windows = os.name == "nt"
        shell = (shutil.which("pwsh") or shutil.which("powershell")) if windows else shutil.which("bash")
        if not shell:
            self.skipTest("needs PowerShell on Windows or bash on POSIX")
        name = "put-back-windows" if windows else "put-back-linux"
        code = block(TYPED, "typed", name).split("```")[1].split("\n", 1)[1]
        if not windows:
            self.assertIn(code, block(TYPED, "typed", "put-back-macos"))
        # Only these read operations have a response. Never invoke the real adb.
        fake = """$ErrorActionPreference = 'Stop'
function adb {
  $global:LASTEXITCODE = 0
  switch ($args -join ' ') {
    'shell getprop ro.product.device' { 'sample_tv' }
    'shell getprop ro.product.model' { 'Sample' }
    'shell settings get secure screensaver_components' { 'null' }
    'devices' { 'one device' }
    'connect 192.168.1.50:5555' { 'connected' }
    default { throw 'unexpected adb command' }
  }
}
""" if windows else """adb() {
  case "$*" in
    'shell getprop ro.product.device') echo sample_tv ;;
    'shell getprop ro.product.model') echo Sample ;;
    'shell settings get secure screensaver_components') echo null ;;
    devices) echo 'one device' ;;
    'connect 192.168.1.50:5555') echo connected ;;
    *) echo 'unexpected adb command' >&2; return 1 ;;
  esac
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / "OwnYourTV" / "living-room"
            folder.mkdir(parents=True)
            script = Path(tmp) / ("check.ps1" if windows else "check.sh")
            script.write_text(fake + code.replace("$HOME", "$env:TEST_HOME" if windows else "$TEST_HOME"),
                              encoding="utf-8", newline="\n")
            args = [shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File"] if windows else [shell]
            state = folder / "ownyourtv-tv-state-YYYYMMDD-HHMMSS.txt"
            undo = folder / "ownyourtv-undo-YYYYMMDD-HHMMSS.txt"
            undo.write_text("com.google.android.apps.tv.launcherx\n", encoding="utf-8")
            for model, device, expected in (("Sample", "sample_tv", True), ("Sample", None, True),
                                            ("Other", "sample_tv", False), ("Sample", "other_tv", False)):
                with self.subTest(model=model, device=device):
                    data = f"## getprop ro.product.model\n{model}\n"
                    if device:
                        data += f"## getprop ro.product.device\n{device}\n"
                    state.write_text(data, encoding="utf-8")
                    result = subprocess.run([*args, str(script)], cwd=tmp, env=dict(os.environ, TEST_HOME=tmp),
                                            capture_output=True, text=True, timeout=60)
                    output = result.stdout + result.stderr
                    self.assertNotIn("unexpected adb command", output)
                    self.assertEqual("com.google.android.apps.tv.launcherx" in result.stdout, expected, output)
                    if expected:
                        self.assertEqual(result.returncode, 0, output)
                        self.assertTrue(result.stdout.rstrip().endswith("null"), output)
                    else:
                        self.assertIn("stop", output.lower())


class OneInstallerTest(unittest.TestCase):
    """OwnYourTV offers its own setup on the TV while it is not Home, and a computer install has to start it once."""

    def test_the_prompt_warns_before_the_start_check_and_closes_ownyourtv_after_it(self):
        step = prompt_step(block(PROMPT, "prompt", "install"), 5)
        start_check = step[step.index("\nc. "):step.index("\nd. ")]
        self.assertEqual(1, step.count(START))
        self.assertLess(start_check.index(OWN_SETUP), start_check.index("I must not press anything on it"))
        self.assertLess(start_check.index("I must not press anything on it"), start_check.index(START))
        closing = start_check[start_check.index(START):]
        self.assertIn("Unless OwnYourTV is already Home, close it again at once", closing)
        self.assertIn("send the command of b right behind the start, in the same `adb shell` call", closing)
        self.assertIn(CLOSE, step[step.index("\nb. "):step.index("\nc. ")])
        # After the restart it is started once more, and closed once more, with the stock launcher still on.
        again = step.index("do c once more, closing it again included")
        self.assertLess(step.index(f"pm disable-user --user 0 {SETUP}"), again)
        self.assertLess(again, step.index("pm disable-user --user 0 STOCK_LAUNCHER"))

    def test_the_typed_routes_warn_and_close_in_the_block_that_starts_ownyourtv(self):
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                body = body[body.index("**The start check.**"):]
                starts = [code.split("\n") for code in code_blocks(body) if START in code]
                self.assertEqual(2, len(starts), "the start check, and once more after the restart")
                for lines in starts:
                    self.assertEqual([f"adb shell {START}", f"adb shell {CLOSE}"], lines[-2:])
                first, second = (m.start() for m in re.finditer(re.escape(START), body))
                self.assertLess(body.index(OWN_SETUP), body.index("press nothing on it"))
                self.assertLess(body.index("press nothing on it"), first)
                self.assertIn("leave it out if OwnYourTV is Home already", body[:first])
                self.assertIn("press nothing on the TV", body[first:second])
                self.assertLess(first, body.index("pm disable-user"))
                self.assertLess(body.index("One minute after Home is back"), second)
                self.assertLess(second, body.index("Switch the stock launcher off:"))
                # A close switches the remote-button helpers off, so a TV that had OwnYourTV is looked at again.
                self.assertIn("Only if OwnYourTV was on this TV before step 4", body[first:second])
                self.assertIn("put the saved values back as in step 4", body[first:second])

    def test_every_start_check_says_that_a_computer_installs_and_the_last_check_does_not(self):
        # The last check starts whatever is Home, as the remote's Home button does.
        for name in ("prompt",) + TYPED_ROUTES:
            with self.subTest(route=name):
                body = block(PROMPT, "prompt", "install") if name == "prompt" else block(TYPED, "typed", name)
                starts = re.findall(r"am start -W [^`\n]*", body)
                checks = [command for command in starts if " -n " in command]
                self.assertEqual([START] * (1 if name == "prompt" else 2), checks)
                self.assertEqual([START.split(" -n ")[0]], [command for command in starts if " -n " not in command])

    def test_a_failed_start_or_a_black_screen_puts_home_back_once_something_is_off(self):
        step = prompt_step(block(PROMPT, "prompt", "install"), 5)
        self.assertIn("when OwnYourTV is already Home, or the setup wizard is off, do h; otherwise stop: nothing has been "
                      "switched off", step)
        self.assertIn("It must name STOCK_LAUNCHER. If it names the setup wizard or anything else, never restart the TV: do h", step)
        put_back = 'run the put-back commands below, from "Then put the stock Home back", and stop'
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                self.assertIn("when OwnYourTV is Home already, or the setup wizard is off, run the put-back commands below. "
                              "Otherwise stop: nothing has been switched off", body)
                self.assertIn(f"black or shows the setup wizard, do not restart the TV: {put_back}", body)
                self.assertEqual(2, body.count(put_back), "a black screen, and a failed start after the restart")
                self.assertIn("\nThen put the stock Home back:\n", block(TYPED, "typed", "put-back-" + name))
                self.assertIn("on every TV, with or without a setup wizard, look once more who is Home", body)
        self.assertIn("on every TV, also one without a setup wizard and one where OwnYourTV is already Home", step)


class RestartTest(unittest.TestCase):
    """A TV that restarts, asked or not, is reached again within bounds, and the install goes on from what is there."""

    def test_the_prompt_reconnects_within_two_minutes(self):
        install = block(PROMPT, "prompt", "install")
        rules = install[install.index("Rules for the whole session"):install.index("\n1. ")]
        self.assertIn("do not repeat a failing command in a loop", rules)
        rule = next(line for line in rules.split("\n") if line.startswith("- One exception, to reconnect"))
        for words in ("every 10 seconds for at most two minutes", "`unauthorized` means", "choose Allow",
                      "whether the TV is on", "USB debugging is still on", "read you the new port", "stop and tell me"):
            self.assertIn(words, rule)
        # Every restart the prompt asks for goes on by that rule, and only a higher boot count is a restart.
        asked = [m.start() for m in re.finditer(r"Restart it yourself with `adb reboot`", install)]
        self.assertEqual(2, len(asked), "the computer restarts the TV; the person is asked only when that fails")
        for at in asked:
            self.assertRegex(install[at:at + 260], r"[Rr]econnect as the rules say")
            self.assertIn("`boot_count` must be higher than before", install[at:at + 260])
            self.assertRegex(install[at:at + 400], r"ask me to restart the TV with the remote")

    def test_the_typed_routes_name_the_bounds_and_what_to_look_at(self):
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                defined = body.index("**Reconnecting.**")
                for words in ("every ten seconds, for up to two minutes", "`unauthorized`", "choose Allow",
                              "it has a new port after every restart", "If the TV still cannot be reached, stop"):
                    self.assertIn(words, body[defined:])
                used = [code for code in code_blocks(body) if code.split("\n")[0] == "reconnect"]
                self.assertEqual(3, len(used), "after a restart nobody asked for, in the restart check, and in step 7")
                self.assertLess(defined, body.index("\nreconnect\n"))
                for code in used:
                    self.assertEqual("adb shell settings get global boot_count", code.split("\n")[1])

    def test_the_tv_remembers_the_computer_over_the_restarts(self):
        for body in (block(PROMPT, "prompt", "install"), block(TYPED, "typed", "tv")):
            self.assertIn('tick "Always allow from this computer" and choose Allow, because the TV restarts', body)

    def test_an_install_goes_on_from_what_is_on_the_tv(self):
        step = prompt_step(block(PROMPT, "prompt", "install"), 5)
        resume = step[step.index("If the TV restarts without your asking"):step.index("\na. ")]
        for words in ("change nothing yet", "after the restart that f asks for, simply go on in f",
                      "`settings get global boot_count`", "the Home query", "`pm list packages -d --user 0`",
                      "the permission check", "belongs in the undo record of e, whoever switched it off"):
            self.assertIn(words, resume)
        cases = re.findall(r"^   - (.*)$", resume, re.M)
        wanted = (("You had started h", "finish h"),
                  ("I chose Continue on OwnYourTV's own screen", "let that setup finish, with debugging left on"),
                  ("still on, and so is the setup wizard", "go on at c"),
                  ("setup wizard is off", "it is higher now", "Otherwise", "do the restart check in f"),
                  ("The stock launcher is off and OwnYourTV is Home", "switch nothing else off", "then do g"),
                  ("Anything else", "do h"))
        self.assertEqual(len(wanted), len(cases))
        for case, words in zip(cases, wanted):
            for word in words:
                self.assertIn(word, case)

        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                start = body.index("**If the TV restarts without your asking, or the connection drops,**")
                end = body.index("Now find the TV's stock launcher:")
                self.assertLess(body.index("### 5."), start)
                resume, rest = body[start:end], body[end:]
                for words in ("change nothing yet", "after the restart that this page asks for, simply go on",
                              "adb shell pm list packages -d --user 0", "If you had started the put-back commands, finish them",
                              "If you chose Continue on OwnYourTV's own screen", "let that setup finish with debugging left on",
                              "belongs in the undo record, whoever switched it off"):
                    self.assertIn(words, resume)
                self.assertRegex(resume, r'adb shell (?:\$homeQuery|"\$HOME_QUERY")')
                cases = re.findall(r"^- (.*)$", resume, re.M)
                wanted = (("Neither your stock launcher nor the setup wizard", '"The start check"'),
                          ("but not your stock launcher", "number of starts is higher", '"One minute after Home is back"',
                           'Otherwise do "The restart check"'),
                          ("Your stock launcher", "switch nothing else off", '"OwnYourTV already Home"',
                           "the permission check and the Home check"),
                          ("Anything else", "put-back commands"))
                self.assertEqual(len(wanted), len(cases))
                for case, words in zip(cases, wanted):
                    for word in words:
                        self.assertIn(word, case)
                # Every place it sends the reader to stands further down, once, at the start of a line.
                for place in ("**The start check.**", "**The restart check.**", "One minute after Home is back",
                              "OwnYourTV already Home (nothing is switched off):", "**The permission check.**",
                              "**The Home check.**"):
                    self.assertEqual(1, len(re.findall("^" + re.escape(place), rest, re.M)), place)

    def test_the_last_restart_comes_before_debugging_goes_off(self):
        # Afterwards the computer cannot reach the TV, so what has to hold over a restart is looked at first.
        step = prompt_step(block(PROMPT, "prompt", "install"), 7)
        order = ["leave out the restart", "Wait 15 seconds after the last change", "the TV restarts once more by itself",
                 "every package in the undo record", "the permission check of step 5 f", DEBUGGING_OFF,
                 "connection was refused shows the port is closed",
                 "the next time I restart the TV, that debugging is still off"]
        self.assertEqual(sorted(order, key=step.index), order)
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                step = body[body.index("### 7."):]
                wait = "Start-Sleep -Seconds 15" if name == "windows" else "sleep 15"
                undo = "Get-Content $undo" if name == "windows" else 'cat "$UNDO"'
                order = ["leave out the restart", wait, "Restart the TV once more, from the computer", "\nreconnect\n", undo,
                         "adb shell pm list packages -d --user 0", permission_check()[0], "\n**Switch debugging off.**",
                         DEBUGGING_OFF, "refuses connections", "The next time you restart the TV"]
                self.assertEqual(sorted(order, key=step.index), order)
                self.assertIn('go on at "Switch debugging off"', step[:step.index(wait)])


class PermissionCheckTest(unittest.TestCase):
    """Android can refuse a permission without a word, and the asking lines print the same either way."""

    def test_the_words_never_say_granted_before_it_is_read(self):
        # The scripts and the app keep their own markers.
        for page, text in (("PROMPT.md", PROMPT), ("typed-commands.md", TYPED)):
            for word in ("location-granted", "secure-settings-granted", "install-allowed"):
                self.assertNotIn(word, text, page)
            for word in ("location-asked", "install-asked", "secure-settings-asked"):
                self.assertIn(word, text, page)

    def test_every_route_reads_the_permissions_after_asking_and_again_at_the_end(self):
        check = permission_check()
        self.assertEqual("appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES", check[2])
        install = block(PROMPT, "prompt", "install")
        self.assertLess(install.index("echo secure-settings-asked"), install.index(check[0]))
        self.assertLess(install.index(check[2]), install.index("\n6. "))
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                for command in check:
                    found = [m.start() for m in re.finditer(re.escape(command), body)]
                    self.assertEqual(2, len(found), command)
                    self.assertLess(body.rindex("echo secure-settings-asked"), found[0])
                    self.assertLess(found[0], body.index("### 6."))
                    self.assertLess(body.index("Restart the TV once more, from the computer"), found[1])
                    self.assertLess(found[1], body.index(DEBUGGING_OFF))

    def test_a_missing_one_is_asked_for_once_more_and_named(self):
        install = block(PROMPT, "prompt", "install")
        self.assertIn("send its line above once more and check again", install)
        self.assertIn("tell me which one and what will not work, and go on", install)
        for name in ("prompt",) + TYPED_ROUTES:
            with self.subTest(route=name):
                body = install if name == "prompt" else block(TYPED, "typed", name)
                for lost in ("cannot show the name of", "no sponsored screensaver",
                             "cannot switch its remote-button helpers back on", "before OwnYourTV installs an update"):
                    self.assertIn(lost, body)
                if name != "prompt":
                    self.assertIn("adb shell pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION\n"
                                  f"adb shell {SECURE_GRANT}\n"
                                  "adb shell appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow\n"
                                  "adb shell appops write-settings",
                                  code_blocks(body))

    # What `dumpsys package` answers on a TV with a second Android user: only the first user's permissions count.
    DUMP = """    install permissions:
      android.permission.INTERNET: granted=true
      android.permission.WRITE_SECURE_SETTINGS: granted={0}
      android.permission.WRITE_SECURE_SETTINGS: granted={1}, userId=10
    User 0: ceDataInode=26628 installed=true hidden=false suspended=false
      runtime permissions:
        android.permission.ACCESS_FINE_LOCATION: granted={0}, flags=[ USER_SENSITIVE_WHEN_GRANTED]
    User 10: ceDataInode=0 installed=true hidden=false suspended=false
      runtime permissions:
        android.permission.ACCESS_FINE_LOCATION: granted={1}
"""

    def test_only_the_first_users_permissions_count(self):
        bash = local_bash()
        fake = 'dumpsys() { [ "$*" = "package com.ownyourtv.launcher" ] && printf %s "$DUMP"; }\n'
        for first, second, expected in (("true", "false", ["1", "1"]), ("false", "true", ["0", "0"]),
                                        ("true", "true", ["1", "1"]), ("false", "false", ["0", "0"])):
            with self.subTest(first=first, second=second):
                result = subprocess.run([bash, "-c", fake + "\n".join(permission_check()[:2])], capture_output=True, text=True,
                                        env=dict(os.environ, DUMP=self.DUMP.format(first, second)), timeout=60)
                self.assertEqual(expected, result.stdout.split(), result.stderr)


# A stand-in for adb. It writes its arguments down, one per line and "--" after each call, and answers `get-state` with
# "device" from the connect that ADB_UP_AFTER counts. Windows needs a real program, because PowerShell hands a program
# its arguments in its own way, and that is what is looked at here.
SH_ADB = r"""#!/bin/sh
printf '%s\n' "$@" -- >> "$ADB_LOG"
case "$*" in
  *get-state) if [ "$(grep -cx connect "$ADB_LOG")" -ge "$ADB_UP_AFTER" ]; then echo device; else exit 1; fi ;;
esac
"""
CS_ADB = r"""using System; using System.IO;
public static class StandIn {
  public static int Main(string[] a) {
    string log = Environment.GetEnvironmentVariable("ADB_LOG");
    File.AppendAllText(log, string.Join("\n", a) + "\n--\n");
    if (a.Length == 0 || a[a.Length - 1] != "get-state") return 0;
    int connects = 0;
    foreach (string line in File.ReadAllLines(log)) if (line == "connect") connects++;
    if (connects < int.Parse(Environment.GetEnvironmentVariable("ADB_UP_AFTER"))) return 1;
    Console.WriteLine("device");
    return 0;
  }
}
"""


class TypedLinesRunTest(unittest.TestCase):
    """Steps 5 to 7 of the typed routes, run as they are printed: what reaches the TV is what the prompt sends."""

    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.tmp = Path(tmp.name).resolve()
        cls.shims = cls.tmp / "bin"
        cls.shims.mkdir()
        (cls.shims / "adb").write_text(SH_ADB, encoding="utf-8", newline="\n")
        (cls.shims / "adb").chmod(0o755)
        cls.powershell = shutil.which("powershell") if os.name == "nt" else None
        if cls.powershell:
            (cls.tmp / "adb.cs").write_text(CS_ADB, encoding="utf-8")
            subprocess.run([cls.powershell, "-NoProfile", "-Command",
                            "Add-Type -Path adb.cs -OutputAssembly bin/adb.exe -OutputType ConsoleApplication"],
                           cwd=cls.tmp, check=True, capture_output=True, timeout=120)

    def run_lines(self, name, lines, up_after=0):
        """Run `lines` of route `name` with the stand-in first on PATH: what they printed, and each call's arguments."""
        windows = name == "windows"
        if windows and not self.powershell:
            self.skipTest("the Windows route needs Windows PowerShell")
        folder = Path(tempfile.mkdtemp(dir=self.tmp))
        log = folder / "adb.log"
        names = re.findall(r"^(?:\$home(?:Query|List)|HOME_(?:QUERY|LIST)) ?= ?'[^']+'$", block(TYPED, "typed", name), re.M)
        self.assertEqual(2, len(names))
        # Never the real adb; and a clock of its own, which a wait moves by its seconds.
        head = ["if ((Get-Command adb).Source -ne $env:STAND_IN) { exit 97 }", "$script:now = [datetime]'2026-01-01'",
                "function Get-Date { $script:now }",
                "function Start-Sleep($Seconds) { $script:now = $script:now.AddSeconds($Seconds) }",
                "$tv = '192.168.1.50'", "$undo = 'undo.txt'"] if windows else [
                'grep -q ADB_LOG "$(command -v adb)" || exit 97', "sleep() { SECONDS=$((SECONDS + $1)); }",
                "TV=192.168.1.50", "UNDO=undo.txt"]
        script = folder / ("lines.ps1" if windows else "lines.sh")
        script.write_text("\n".join([*head, *names, *lines]) + "\n", encoding="utf-8", newline="\n")
        run = ([self.powershell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(script)] if windows
               else [local_bash(), script.name])
        env = dict(os.environ, PATH=str(self.shims) + os.pathsep + os.environ["PATH"], ADB_LOG=str(log),
                   ADB_UP_AFTER=str(up_after), STAND_IN=str(self.shims / "adb.exe"))
        result = subprocess.run(run, cwd=folder, env=env, capture_output=True, text=True, timeout=300)
        self.assertNotEqual(97, result.returncode, "the stand-in is not the adb that would run")
        self.assertTrue(log.is_file(), result.stdout + result.stderr)
        return result.stdout, [call.split("\n") for call in log.read_text(encoding="utf-8").split("\n--\n") if call]

    def test_what_reaches_the_tv_is_what_the_prompt_sends(self):
        install = block(PROMPT, "prompt", "install")
        asking = install[install.index("   pm grant com.ownyourtv.launcher android.permission.ACCESS_FINE_LOCATION"):
                         install.index("   When you ask, tell me what the third line gives")].strip().split("\n")
        asking = [line.strip().split("   (not when")[0] for line in asking]
        self.assertEqual(6, len(asking))
        wifi = "dumpsys wifi | grep -o 'cname=[^ ]*'"
        self.assertIn(wifi, install)
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                _, calls = self.run_lines(name, code_blocks(body[body.index("### 5."):]))
                # adb joins what follows `shell` with spaces, and the TV's shell reads the result.
                sent = [" ".join(call[1:]) for call in calls if call[0] == "shell"]
                for command in permission_check():
                    self.assertEqual(2, sent.count(command), command)
                starts = [i for i, command in enumerate(sent) if command == START]
                self.assertEqual(2, len(starts))
                for at in starts:
                    self.assertEqual(CLOSE, sent[at + 1])
                stock = "com.google.android.apps.tv.launcherx"
                self.assertEqual(1, sent.count("; ".join(asking).replace("STOCK_LAUNCHER", stock)))
                self.assertEqual(1, sent.count("; ".join(line for line in asking if "STOCK_LAUNCHER" not in line)))
                self.assertEqual(1, sent.count(wifi))
                self.assertEqual(["settings put global adb_wifi_enabled 0; " + DEBUGGING_OFF, DEBUGGING_OFF], sent[-2:])

    def test_reconnect_stops_by_itself_and_as_soon_as_the_tv_answers(self):
        for name in TYPED_ROUTES:
            with self.subTest(typed=name):
                defined, = (code for code in code_blocks(block(TYPED, "typed", name)) if "NOT CONNECTED" in code)
                out, calls = self.run_lines(name, [defined, "reconnect"], up_after=999)
                connects = [call for call in calls if call[0] == "connect"]
                self.assertEqual(["connect", "192.168.1.50:5555"], connects[0])
                # The bash clock also counts the seconds the run itself takes.
                self.assertIn(len(connects), (12,) if name == "windows" else (10, 11, 12), "every ten seconds, two minutes")
                self.assertIn("NOT CONNECTED", out)
                self.assertNotIn(["devices"], calls)
                out, calls = self.run_lines(name, [defined, "reconnect 40123"], up_after=3)
                self.assertEqual([["connect", "192.168.1.50:40123"]] * 3, [c for c in calls if c[0] == "connect"])
                self.assertNotIn("NOT CONNECTED", out)
                self.assertEqual(["devices"], calls[-1])

    def test_no_windows_line_has_a_double_quote_inside_what_adb_gets(self):
        # The one place where Windows PowerShell 5.1 and PowerShell 7 pass a program's arguments differently.
        for line in "\n".join(code_blocks(block(TYPED, "typed", "windows"))).split("\n"):
            command = re.search(r"(?:^|[\s(])(adb .*)$", line)
            if command:
                with self.subTest(line=line):
                    self.assertRegex(command.group(1), r'''^[^"`]*(?: "[^"`]*"(?=[ )]|$)[^"`]*)?$''',
                                     "at most one pair, around a whole argument")


class ScriptsAgreeTest(unittest.TestCase):
    def test_device_exclusion_precedes_install_and_leaves_restore_available(self):
        stock = ROOT / "launcher/setup/src/main/java/com/ownyourtv/setup/StockLaunchers.java"
        refused = re.search(r"REFUSED_DEVICES\s*=\s*(.*?);", stock.read_text(encoding="utf-8"), re.S)
        devices = re.findall(r'"([^"]+)"', refused.group(1))
        self.assertIn("R4_GTV", devices)
        routes = [block(PROMPT, "prompt", "install")]
        routes.extend(block(TYPED, "typed", name) for name in ("windows", "macos", "linux"))
        for device in devices:
            for body in routes:
                self.assertLess(body.index("getprop ro.product.device"), body.index(device))
                self.assertLess(body.index(device), body.index("adb install -r"))
                self.assertIn("stop", body[body.index(device):body.index("adb install -r")])
            self.assertIn(device, block(PROMPT, "prompt", "update"))
            self.assertNotIn(device, block(PROMPT, "prompt", "put-back"))

    def test_each_tv_keeps_its_own_records(self):
        install = block(PROMPT, "prompt", "install")
        self.assertIn("separate folder for each TV", install)
        for name in ("put-back", "update"):
            body = block(PROMPT, "prompt", name)
            check = body.index("confirm which TV")
            self.assertLess(check, body.index("oldest state file for this TV"))
            self.assertIn("are mixed or cannot be attributed to this TV, stop", body)
        for name in ("windows", "macos", "linux"):
            body = block(TYPED, "typed", name)
            restore = block(TYPED, "typed", "put-back-" + name)
            folder = r"OwnYourTV\living-room" if name == "windows" else "OwnYourTV/living-room"
            self.assertIn(folder, body[:body.index("### 1.")])
            self.assertIn(folder, restore[:restore.index("pm enable --user 0")])
            for prop in ("model", "device"):
                self.assertIn(f"  getprop ro.product.{prop}\n", install)
                self.assertIn(f"'## getprop ro.product.{prop}'; adb shell getprop ro.product.{prop}", body)

    def test_the_home_component_is_the_scripts(self):
        home = script_value("LAUNCHER_HOME")
        self.assertIn(f"-n {home}", block(PROMPT, "prompt", "install"))
        self.assertIn(f"set-home-activity --user 0 {home}", block(PROMPT, "prompt", "install"))
        for name in ("windows", "macos", "linux"):
            self.assertIn(f"set-home-activity --user 0 {home}", block(TYPED, "typed", name))

    def test_any_screen_of_ownyourtv_passes_the_last_check(self):
        # Android may name a dialog that OwnYourTV opened over its Home; a good install must not be undone for it.
        check = "starts with `com.ownyourtv.launcher/` (OwnYourTV's Home, or a dialog of its own over it)"
        self.assertEqual(1, block(PROMPT, "prompt", "install").count(check))
        for name in ("windows", "macos", "linux"):
            with self.subTest(block=name):
                self.assertEqual(1, block(TYPED, "typed", name).count(check))

    def test_the_stock_launchers_are_the_ones_the_script_knows(self):
        known = script_value("KNOWN_STOCK_LAUNCHERS").split()
        self.assertTrue(known)
        for where, body in (("install prompt", block(PROMPT, "prompt", "install")),
                            ("put-back prompt", block(PROMPT, "prompt", "put-back")),
                            ("typed windows", block(TYPED, "typed", "windows"))):
            for package in known:
                with self.subTest(where=where, package=package):
                    self.assertIn(f"`{package}", body)

    def test_the_setup_wizard_waits_for_the_wifi_check(self):
        self.assertIn(SETUP, DISABLE_SH)
        self.assertIn("grep -o 'cname=[^ ]*'", DISABLE_SH)
        install = block(PROMPT, "prompt", "install")
        self.assertLess(install.index("dumpsys wifi | grep -o 'cname=[^ ]*'"),
                        install.index(f"pm disable-user --user 0 {SETUP}"))
        for name in ("windows", "macos", "linux"):
            body = block(TYPED, "typed", name)
            self.assertLess(body.index("dumpsys wifi | grep -o 'cname=[^ ]*'"),
                            body.index(f"pm disable-user --user 0 {SETUP}"))

    def test_the_setup_wizard_goes_first_and_stays_off_over_a_restart(self):
        # Some TVs switch it on again at every start; with the stock launcher off the screen then stays black. So it goes
        # alone, the TV restarts while the computer can still reach it, and only then does the stock launcher go.
        wizard = f"pm disable-user --user 0 {SETUP}"
        routes = [(block(PROMPT, "prompt", "install"), "pm disable-user --user 0 STOCK_LAUNCHER", "adb reboot")]
        routes += [(block(TYPED, "typed", name), "pm disable-user --user 0 " + stock, "adb reboot")
                   for name, stock in (("windows", "$stock"), ("macos", "$STOCK"), ("linux", "$STOCK"))]
        for body, stock_off, restart in routes:
            with self.subTest(stock_off=stock_off):
                self.assertFalse([line for line in body.splitlines() if wizard in line and stock_off in line])
                off = body.index(wizard)
                back = body.index(restart, off)
                still_off = body.index("pm list packages -d --user 0", back)
                self.assertLess(still_off, body.index(stock_off))
                self.assertEqual(1, body.count(wizard))
                self.assertIn("boot_count", body[off - 200:back])
                self.assertIn("boot_count", body[back:body.index(stock_off)])
                self.assertLess(body.index(stock_off), body.rindex("settings put global adb_enabled 0"))

    def test_home_is_read_again_right_before_the_stock_launcher_goes(self):
        # Another setup, or the restart, can have changed Home since it was first read: the switch-off never rests on
        # what was read before.
        install = block(PROMPT, "prompt", "install")
        again = install.index("read the Home query and `pm list packages -d --user 0` once more, right before you switch")
        self.assertLess(install.index("Then do c once more"), again)
        self.assertLess(again, install.index("pm disable-user --user 0 STOCK_LAUNCHER"))
        self.assertIn("It names OwnYourTV and did not in a: another setup got there first. Switch nothing else off", install)
        for name, query, stock in (("windows", "adb shell $homeQuery", "$stock"),
                                   ("macos", 'adb shell "$HOME_QUERY"', "$STOCK"),
                                   ("linux", 'adb shell "$HOME_QUERY"', "$STOCK")):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                look = body.index("look once more who is Home, right before anything is switched off")
                off = body.index("pm disable-user --user 0 " + stock)
                self.assertLess(look, body.index(query, look))
                self.assertLess(body.index(query, look), off)
                self.assertLess(body.rindex("COMPUTER_INSTALL true", 0, off), look)

    def test_nothing_reconnects_once_debugging_is_switched_off(self):
        install = block(PROMPT, "prompt", "install")
        self.assertIn("This exception ends when you switch debugging off in step 7", install)
        self.assertIn("never ask me to switch debugging on again", install)
        self.assertLess(install.index("The rule about reconnecting ends here"),
                        install.rindex("settings put global adb_enabled 0"))
        for name in ("windows", "macos", "linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                self.assertIn("do not run `reconnect` again: the connection is meant to be gone", body)
                self.assertNotRegex(body[body.rindex("settings put global adb_enabled 0"):], r"(?m)^reconnect")

    def test_home_is_set_after_the_disables(self):
        install = block(PROMPT, "prompt", "install")
        self.assertLess(install.index("pm disable-user --user 0 STOCK_LAUNCHER"),
                        install.index("cmd package set-home-activity --user 0 com.ownyourtv.launcher"))
        self.assertLess(install.index("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n"),
                        install.index("pm disable-user --user 0 STOCK_LAUNCHER"))

    def test_min_sdk_is_the_launchers(self):
        min_sdk = re.search(r"^\s*minSdk\s+(\d+)", GRADLE, re.M).group(1)
        self.assertIn(f"OwnYourTV needs {min_sdk} (Android 8.0) or higher", block(PROMPT, "prompt", "install"))

    def test_every_route_ends_with_debugging_off_and_only_a_refusal_counts(self):
        # The closing step upstream's tests pinned (tests/test_prompt_closing_step.py), for our own text:
        # every prompt and every typed route switches debugging off last, and only a refused connection
        # counts as proof that the port is closed. An install restarts the TV before that, while the computer can still
        # see what held; after it, no command needs the TV again.
        for name in PROMPTS:
            with self.subTest(prompt=name):
                body = block(PROMPT, "prompt", name)
                off = body.rindex("settings put global adb_enabled 0")
                self.assertIn("Only an answer that the connection was refused shows the port is closed", body[off:])
                self.assertIn("proves nothing", body[off:])
        for name in ("windows", "macos", "linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                off = body.rindex("settings put global adb_enabled 0")
                self.assertIn("refused", body[off:])
                self.assertIn("proves nothing", body[off:])
                self.assertIn("The next time you restart the TV, look in Developer options", body[off:])
                self.assertNotIn("adb shell", body[off:], "nothing on the TV is read or changed after debugging is off")
        # Putting everything back proves the same: every port that was used refused, again after a restart
        # (not only 5555, and not without a restart).
        for name in ("put-back-windows", "put-back-macos", "put-back-linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                off = body.rindex("settings put global adb_enabled 0")
                self.assertIn("refused", body[off:])
                self.assertIn("Wireless debugging, run the last line again with its port", body[off:])
                self.assertIn("proves nothing", body[off:])
                self.assertIn("restart the TV", body[off:])
                self.assertIn("each must be refused again", body[off:])

    def test_typed_route_says_to_stay_in_one_window_and_folder(self):
        # Later blocks use names earlier ones set, and the records stay in the folder: the website shows this
        # from its own marker.
        before = block(TYPED, "typed", "before")
        self.assertIn("in the same window, from the same folder", before)
        self.assertIn("putting everything back needs them", before)
        for line in before.strip().split("\n"):
            self.assertNotEqual("", line.strip(), "one paragraph per line, no blank line inside the block")

    def test_already_home_still_grants_sets_home_and_checks(self):
        # OwnYourTV already Home skips only the switch-off: the update permission, Home and the start check
        # still run (the typed route does not jump straight to the end).
        for name in ("windows", "macos", "linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                self.assertNotIn("Home already: go to step 7", body)
                already = body[body.index("OwnYourTV already Home (nothing is switched off):"):]
                already = already[:already.index("```", already.index("```") + 3)]
                self.assertIn("appops set com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES allow", already)
                self.assertIn("cmd package set-home-activity --user 0 com.ownyourtv.launcher/", already)
                self.assertNotIn("pm disable-user", already)

    def test_put_back_leaves_off_what_was_off_before(self):
        # Put back switches on only what the install switched off: an app the state file lists as disabled
        # was off before OwnYourTV and stays off, in the command and in its fallback.
        for name in ("put-back-windows", "put-back-macos", "put-back-linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                self.assertIn("pm list packages -d", body[:body.index("pm enable --user 0", body.index("#### 2."))])
                self.assertNotIn("with the name of each app still off", body)
                self.assertIn("was off before OwnYourTV: leave it off", body)

    def test_every_install_route_grants_secure_settings(self):
        # The launcher takes over the TV's screensaver with WRITE_SECURE_SETTINGS, which only ADB can give, so
        # every route asks for it at install, as build-and-install.sh does, and names what it opens. A refusal never
        # stops the install: the line only shows that the TV was asked, and the permission check reads the answer.
        self.assertIn('STEP="pm grant $LAUNCHER_PKG $SECURE ', INSTALL_SH)
        self.assertIn("SECURE=android.permission.WRITE_SECURE_SETTINGS", INSTALL_SH)
        install = block(PROMPT, "prompt", "install")
        self.assertEqual(1, install.count(f"{SECURE_GRANT} 2>/dev/null; echo secure-settings-asked"))
        self.assertLess(install.index(SECURE_GRANT),
                        install.index("cmd package set-home-activity --user 0 com.ownyourtv.launcher"))
        for words in ("every secure and global setting", "screensaver choice and the delay before it starts",
                      "the install goes on without it"):
            self.assertIn(words, install)
        for name in ("windows", "macos", "linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                # The two blocks of step 5 that set Home: the stock launcher switched off, and OwnYourTV already Home.
                sets_home = [line for line in body.splitlines()
                             if "cmd package set-home-activity --user 0 com.ownyourtv.launcher" in line]
                self.assertEqual(2, len(sets_home))
                for line in sets_home:
                    self.assertIn(f"{SECURE_GRANT} 2>/dev/null; echo secure-settings-asked;", line)
                self.assertIn("every secure and global setting", body)
                self.assertIn("the install goes on without it", body)
                already = body[body.index("OwnYourTV already Home (nothing is switched off):"):]
                self.assertIn(SECURE_GRANT, already[:already.index("What you should see")])

    def test_the_state_keeps_the_screensaver_and_its_delay(self):
        install = block(PROMPT, "prompt", "install")
        saved = install[install.index("3. Save how the TV is now"):install.index("4. Install")]
        for name in ("windows", "macos", "linux"):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                step = body[body.index("### 3. Save how the TV is now"):body.index("### 4. Install")]
                for command in (SAVER_GET, DELAY_GET):
                    self.assertIn(f"'## {command}'; adb shell {command}", step)
        for command in (SAVER_GET, DELAY_GET):
            self.assertIn(f"  {command}\n", saved)

    def test_put_back_gives_the_screensaver_back_before_home_and_any_uninstall(self):
        # Only a screensaver that is OwnYourTV's is given back; the delay is written first, the choice last, and
        # a choice that was not set before (null, the usual case on Google TV) is deleted, not written as "null".
        put_back = block(PROMPT, "prompt", "put-back")
        self.assertIn(f"answers `{SPONSORED}`", put_back)
        self.assertIn("If the answer names anything else, leave both alone", put_back)
        self.assertIn("settings delete secure screensaver_components", put_back)
        self.assertIn("A saved `null`", put_back)
        delay = put_back.index("settings put system screen_off_timeout SAVED_DELAY")
        saver = put_back.index("settings put secure screensaver_components SAVED_SCREENSAVER")
        self.assertLess(put_back.index(SAVER_GET), delay)
        self.assertLess(delay, saver)
        self.assertLess(saver, put_back.index("pm enable --user 0 STOCK_LAUNCHER"))
        self.assertLess(saver, put_back.index("adb uninstall com.ownyourtv.launcher"))
        for name, stock in (("put-back-windows", "$stock"), ("put-back-macos", "$STOCK"),
                            ("put-back-linux", "$STOCK")):
            with self.subTest(typed=name):
                body = block(TYPED, "typed", name)
                self.assertIn(f"Only if the last line printed `{SPONSORED}`", body)
                read = body.index(f"adb shell {SAVER_GET}")
                delay = body.index("adb shell settings put system screen_off_timeout")
                saver = body.index("adb shell settings put secure screensaver_components")
                deleted = body.index("adb shell settings delete secure screensaver_components")
                self.assertLess(read, delay)
                self.assertLess(delay, saver)
                self.assertLess(delay, deleted)
                home = body.index(f"pm enable --user 0 {stock}")
                self.assertLess(max(saver, deleted), home)
                self.assertLess(home, body.index("adb uninstall com.ownyourtv.launcher"))

    def test_the_middleware_guard_is_offered_nowhere(self):
        core = re.compile(re.search(r"^CORE_RE='([^']+)'$", DISABLE_SH, re.M).group(1))
        for name in ("com.cltv.mal", "com.mediatek.tis", "com.mediatek.tv.service", "com.mediatek.tv.agent",
                     "com.android.sdksandbox", "com.android.location.fused"):
            with self.subTest(package=name):
                self.assertTrue(core.fullmatch(name), f"tools/disable.sh no longer guards {name}")
                for prompt in ("install", "update"):
                    self.assertIn(f"`{name}`", block(PROMPT, "prompt", prompt))


if __name__ == "__main__":
    unittest.main()

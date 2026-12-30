"""OwnYourTV: PROMPT.md and docs/install/typed-commands.md keep their markers and agree with the scripts.

The website lifts the text between each pair of markers exactly, and its own test fails when its copy
differs, so a marker that is missing, doubled or out of order breaks the install page. The install prompt
and the typed commands name the download address on one line each, which a local test replaces.

Both were written from launcher/build-and-install.sh and tools/disable.sh: the Home component, the stock
launchers the script knows, the setup wizard and its Wi-Fi ownership check, and the launcher's minSdk. A
change there that is not carried into the prompts fails here. They install the official release, so the
Home component is the script's with the official app's ID put in (the script reads the ID out of the APK it
installs; tools/launcher_package.py names the official one).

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
        routes = [(block(PROMPT, "prompt", "install"), "pm disable-user --user 0 STOCK_LAUNCHER", "restart the TV")]
        routes += [(block(TYPED, "typed", name), "pm disable-user --user 0 " + stock, "Restart the TV (")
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
        # counts as proof that the port is closed.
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
                self.assertIn("restart the TV", body[off:])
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
        # every route gives it at install, as build-and-install.sh does, and names what it opens. A refusal never
        # stops the install, so the grant only proves it ran, like the location grant beside it.
        self.assertIn('STEP="pm grant $LAUNCHER_PKG $SECURE ', INSTALL_SH)
        self.assertIn("SECURE=android.permission.WRITE_SECURE_SETTINGS", INSTALL_SH)
        install = block(PROMPT, "prompt", "install")
        self.assertEqual(1, install.count(f"{SECURE_GRANT} 2>/dev/null; echo secure-settings-granted"))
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
                    self.assertIn(f"{SECURE_GRANT} 2>/dev/null; echo secure-settings-granted;", line)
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

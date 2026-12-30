"""The setup assistant's guarded takeover line, run in a real POSIX shell against stand-in `pm` and `cmd`.

The line (launcher/setup's HomeSetupCommands, the plan's step 9) runs after the setup helper was switched off alone
and seen to stay off across a restart (or on a TV without it). It asks the TV again for its Home candidates,
switches the stock launcher off only when the helper is not among them and OwnYourTV is, and sets OwnYourTV as Home.
It never switches the helper off itself. Its promise: **the stock launcher is never switched off while the setup
helper is a Home candidate**, whatever fails or stops in between, because a Google TV then hands Home to the
helper's RecoveryActivity (docs/TROUBLESHOOTING.md). So it is tested by running it, not by reading it.

The template is lifted from the Java source (the string literal after the `// guard-template:` comment), its slots
filled, and the line run with shell functions standing in for `pm` and `cmd`. The stand-ins keep the TV's
package states in files, list as Home candidates only packages that are installed and not disabled (as Android does),
record every call, and write VIOLATION when the stock launcher is switched off while the helper is a candidate. A
call counter can kill the shell (`kill -9 $$`) before any call, as a cut connection would.

Each case runs in every POSIX shell found here (`sh`, `dash`, `mksh`, `busybox sh`). Android's shell is mksh, which
this PC does not have; the plan's check 0 runs the same line on the box's own shell.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "launcher/setup/src/main/java/com/ownyourtv/setup/HomeSetupCommands.java"
HELPER = "com.google.android.tungsten.setupwraith"
STOCK = "com.google.android.apps.tv.launcherx"
OURS = "com.ownyourtv.launcher"
OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"

# The stand-ins. $S is the state folder: installed (Home-capable packages), disabled, refuse (packages
# pm disable-user refuses), query (normal | fail | empty), count, log, home.
PRELUDE = r'''
S="$STATE"
tick() {
  n=$(cat "$S/count"); n=$((n + 1)); echo "$n" > "$S/count"
  if [ "$n" = "${KILL_AT:-0}" ]; then echo "killed before call $n" >> "$S/log"; kill -9 $$; exit 137; fi
}
off() { grep -qx "$1" "$S/disabled"; }
candidate() { grep -qx "$1" "$S/installed" && ! off "$1"; }
pm() {
  tick
  echo "pm $*" >> "$S/log"
  if [ "$1" = disable-user ] && [ "$2" = --user ] && [ "$3" = 0 ]; then
    if grep -qx "$4" "$S/refuse"; then echo "Error: java.lang.SecurityException: refused" >&2; return 255; fi
    if [ "$4" = "$STOCK" ] && candidate "$HELPER"; then echo VIOLATION >> "$S/log"; fi
    echo "$4" >> "$S/disabled"
    echo "Package $4 new state: disabled-user"
    return 0
  fi
  echo "unexpected: pm $*" >> "$S/log"; return 1
}
cmd() {
  tick
  echo "cmd $1 $2" >> "$S/log"
  case "$2" in
    query-activities)
      case "$(cat "$S/query")" in
        fail) echo "Failure: the package service did not answer" >&2; return 1 ;;
        empty) return 0 ;;
      esac
      echo "activities found:"
      for p in $(cat "$S/installed"); do
        if ! off "$p"; then
          echo "  Activity:"
          echo "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true"
          echo "    $p/.Main"
        fi
      done
      echo "    com.android.tv.settings/.system.FallbackHome"
      return 0 ;;
    set-home-activity) echo "$5" > "$S/home"; echo Success; return 0 ;;
  esac
  echo "unexpected: cmd $*" >> "$S/log"; return 1
}
'''


def template(name):
    """The Java string literal after `// guard-template: <name>`, unescaped."""
    text = SOURCE.read_text(encoding="utf-8")
    match = re.search(r'^[ \t]*// guard-template: ' + re.escape(name) + r'\n[ \t]*static final String \w+ = '
                      r'"((?:[^"\\\n]|\\.)*)";[ \t]*$', text, re.MULTILINE)
    if not match:
        raise AssertionError(f"no guard-template: {name} in {SOURCE.name}")
    raw = match.group(1)
    if re.search(r'\\[^"\\]', raw):
        raise AssertionError(f"{name}: an escape other than \\\" or \\\\ in the literal")
    return re.sub(r'\\(.)', r'\1', raw)


def line(stock=STOCK, ours_home=OURS_HOME):
    """The line HomeSetupCommands.guardedTakeover builds."""
    text = template("guarded-line")
    return (text.replace("{HELPER}", HELPER).replace("{STOCK}", stock).replace("{OURS_HOME}", ours_home)
            .replace("{OURS}", ours_home.split("/")[0]))


def shells():
    """Every POSIX shell on this machine, as the argument list that runs a script file."""
    found = []
    for name in ("sh", "dash", "mksh"):
        path = shutil.which(name)
        if path:
            found.append((name, [path]))
    busybox = shutil.which("busybox")
    if busybox:
        found.append(("busybox sh", [busybox, "sh"]))
    return found


SHELLS = shells()


@unittest.skipUnless(SHELLS, "needs a POSIX shell (sh) to run the guarded line; none found on PATH")
class GuardedLineTest(unittest.TestCase):
    def run_line(self, shell, text, installed=(STOCK, HELPER, OURS), disabled=(HELPER,), refuse=(), query="normal",
                 kill_at=0):
        with tempfile.TemporaryDirectory() as tmp:
            state = Path(tmp)
            # Line ends as the shell's grep expects them, also on Windows.
            (state / "installed").write_text("".join(p + "\n" for p in installed), newline="\n")
            (state / "disabled").write_text("".join(p + "\n" for p in disabled), newline="\n")
            (state / "refuse").write_text("".join(p + "\n" for p in refuse), newline="\n")
            (state / "query").write_text(query + "\n", newline="\n")
            (state / "count").write_text("0\n", newline="\n")
            (state / "log").write_text("", newline="\n")
            script = state / "run.sh"
            script.write_text(f'STOCK={STOCK}\nHELPER={HELPER}\n' + PRELUDE + text + "\n", newline="\n")
            env = dict(os.environ, STATE=state.as_posix(), KILL_AT=str(kill_at))
            result = subprocess.run(shell + [script.as_posix()], env=env, capture_output=True, text=True,
                                    stdin=subprocess.DEVNULL, timeout=60)
            log = (state / "log").read_text().splitlines()
            off = set((state / "disabled").read_text().split())
            home = (state / "home").read_text().strip() if (state / "home").exists() else None
            calls = int((state / "count").read_text().strip())
            return result, log, off, home, calls

    def check_invariant(self, log, off, installed=(STOCK, HELPER, OURS)):
        self.assertNotIn("VIOLATION", log)
        helper_candidate = HELPER in installed and HELPER not in off
        self.assertFalse(STOCK in off and helper_candidate,
                         "the stock launcher is off while the setup helper is a Home candidate")

    def in_each_shell(self, body):
        """Runs body(shell) once per shell found, each as its own subtest."""
        for name, shell in SHELLS:
            with self.subTest(shell=name):
                body(shell)

    def test_the_line_is_one_line_and_every_slot_is_filled(self):
        text = line()
        self.assertNotIn("\n", text)
        self.assertNotIn("{", text)
        self.assertIn(f'*"{HELPER}/"*) echo stock-kept;;', text)

    def test_the_line_never_switches_the_helper_off(self):
        text = line()
        self.assertNotIn(f"pm disable-user --user 0 {HELPER}", text)
        self.assertNotIn("helper-asked", text)

    def test_normal_case(self):
        def body(shell):
            # After the restart: the setup helper off already, the stock launcher Home.
            result, log, off, home, _ = self.run_line(shell, line())
            self.assertEqual(log, ["cmd package query-activities", f"pm disable-user --user 0 {STOCK}",
                                   "cmd package set-home-activity"])
            self.assertEqual(off, {HELPER, STOCK})
            self.assertEqual(home, OURS_HOME)
            self.assertEqual(result.stdout.split("\n")[-2:], ["home-asked", ""])
            for marker in ("stock-asked", "home-asked"):
                self.assertIn(marker, result.stdout.split())
            self.assertNotIn("stock-kept", result.stdout)
            self.check_invariant(log, off)
        self.in_each_shell(body)

    def test_the_home_query_failing_keeps_the_stock_launcher(self):
        def body(shell):
            result, log, off, home, _ = self.run_line(shell, line(), query="fail")
            self.assertEqual(off, {HELPER})
            self.assertIn("stock-kept", result.stdout.split())
            self.assertNotIn("stock-asked", result.stdout)
            self.assertNotIn(f"pm disable-user --user 0 {STOCK}", log)
            self.assertEqual(home, OURS_HOME)
            self.check_invariant(log, off)
        self.in_each_shell(body)

    def test_the_home_query_answering_nothing_keeps_the_stock_launcher(self):
        def body(shell):
            result, log, off, _, _ = self.run_line(shell, line(), query="empty")
            self.assertEqual(off, {HELPER})
            self.assertIn("stock-kept", result.stdout.split())
            self.check_invariant(log, off)
        self.in_each_shell(body)

    def test_the_helper_still_a_candidate_keeps_the_stock_launcher(self):
        def body(shell):
            # The helper on (it came back, or the rules were wrong): the stock launcher stays on.
            result, log, off, home, _ = self.run_line(shell, line(), disabled=())
            self.assertEqual(off, set())
            self.assertIn("stock-kept", result.stdout.split())
            self.assertNotIn(f"pm disable-user --user 0 {STOCK}", log)
            self.assertEqual(home, OURS_HOME, "Home is still asked for; the stock launcher keeps it on Google TV")
            self.check_invariant(log, off)
        self.in_each_shell(body)

    def test_the_stock_launchers_switch_off_refused(self):
        def body(shell):
            result, log, off, _, _ = self.run_line(shell, line(), refuse=(STOCK,))
            self.assertEqual(off, {HELPER})
            self.assertIn(f"pm disable-user --user 0 {STOCK}", log)
            self.assertIn("stock-asked", result.stdout.split(), "the marker says it was asked, not that it held")
            self.check_invariant(log, off)
        self.in_each_shell(body)

    def test_ours_missing_from_the_candidates_keeps_the_stock_launcher(self):
        installed = (STOCK, HELPER)
        def body(shell):
            result, log, off, _, _ = self.run_line(shell, line(), installed=installed)
            self.assertEqual(off, {HELPER})
            self.assertIn("stock-kept", result.stdout.split())
            self.check_invariant(log, off, installed)
        self.in_each_shell(body)

    def test_a_package_that_only_ends_with_our_name_is_not_ours(self):
        lookalike = "evil.com.ownyourtv.launcher"
        installed = (STOCK, HELPER, lookalike)
        def body(shell):
            result, log, off, _, _ = self.run_line(shell, line(), installed=installed)
            self.assertIn("stock-kept", result.stdout.split())
            self.assertNotIn(STOCK, off)
        self.in_each_shell(body)

    def test_a_tv_without_the_helper(self):
        def body(shell):
            result, log, off, home, _ = self.run_line(shell, line(), installed=(STOCK, OURS), disabled=())
            self.assertEqual(log, ["cmd package query-activities", f"pm disable-user --user 0 {STOCK}",
                                   "cmd package set-home-activity"])
            self.assertEqual(off, {STOCK})
            self.assertEqual(home, OURS_HOME)
            self.check_invariant(log, off, (STOCK, OURS))
        self.in_each_shell(body)

    def test_the_shell_killed_before_any_call(self):
        def body(shell):
            _, _, _, _, total = self.run_line(shell, line())
            self.assertEqual(total, 3)
            for kill_at in range(1, total + 1):
                with self.subTest(killed_before_call=kill_at):
                    result, log, off, home, calls = self.run_line(shell, line(), kill_at=kill_at)
                    self.assertNotEqual(result.returncode, 0, "the shell was killed")
                    self.assertIn(f"killed before call {kill_at}", log)
                    self.assertNotIn("home-asked", result.stdout)
                    self.check_invariant(log, off)
                    # What ran is a prefix of the normal case, so every stopping point is a working TV: nothing
                    # changed (the stock launcher is still Home), or the stock launcher off with the helper off too
                    # (ours is the only launcher left).
                    expected = {1: {HELPER}, 2: {HELPER}, 3: {HELPER, STOCK}}[kill_at]
                    self.assertEqual(off, expected)
                    self.assertIsNone(home, "set-home-activity is the third call")
        self.in_each_shell(body)

    def test_the_shell_killed_with_the_helper_a_candidate(self):
        def body(shell):
            for kill_at in range(1, 4):
                with self.subTest(killed_before_call=kill_at):
                    _, log, off, _, _ = self.run_line(shell, line(), disabled=(), kill_at=kill_at)
                    self.assertNotIn(STOCK, off)
                    self.check_invariant(log, off)
        self.in_each_shell(body)


class TemplateTest(unittest.TestCase):
    def test_the_template_is_found(self):
        guarded = template("guarded-line")
        self.assertTrue(guarded.startswith("if q=$(cmd package query-activities --brief -a "
                                           "android.intent.action.MAIN -c android.intent.category.HOME); then"))
        self.assertTrue(guarded.endswith("cmd package set-home-activity --user 0 {OURS_HOME}; echo home-asked"))
        for slot in ("{HELPER}", "{STOCK}", "{OURS}", "{OURS_HOME}"):
            self.assertIn(slot, guarded)

    def test_there_is_no_helper_part_any_more(self):
        with self.assertRaises(AssertionError):
            template("helper-part")

if __name__ == "__main__":
    unittest.main()

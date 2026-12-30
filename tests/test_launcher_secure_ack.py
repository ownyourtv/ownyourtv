"""The launcher installers grant WRITE_SECURE_SETTINGS on every install and trust only a returned marker line.

OwnYourTV takes over the TV's screensaver with this permission, and only ADB can give it, so both
build-and-install.sh and .ps1 grant it every time; the old RESTORE_KEY_SERVICES / -RestoreKeyServices
switch, which chose between granting and revoking it, is retired: accepted and ignored, so old command
lines still work.

tools/tv.py does not hand back the TV shell's exit status, so the scripts decide by the marker. `tv.py
--batch` echoes each command as `$ <command>`, and the command itself contains `echo <marker>`, so a check
that finds the marker anywhere in the output passes on the echo alone, with a grant that failed. Both
checks are run here, taken from the scripts as written, against client output that holds the echo, a
prefix, a suffix or CRLF. A missing marker is a warning, never an error: the launcher is installed and is
Home by then.

OwnYourTV: the scripts read the application ID out of the APK they install (tools/apk_package.py), so the step is
built here with the official ID put in its place, as for the official app.

Run from the repository root: python3 -m unittest discover -s tests -v
The PowerShell cases need `pwsh` on PATH and skip without it; CI's Ubuntu runner has it.
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from launcher_package import OFFICIAL  # noqa: E402
sys.path.insert(0, str(ROOT / "tests"))
from test_ps1_twins_run import local_bash  # noqa: E402

SH = ROOT / "launcher" / "build-and-install.sh"
PS1 = ROOT / "launcher" / "build-and-install.ps1"
PWSH = shutil.which("pwsh")
GRANT = "secure-settings-granted"
SECURE = "android.permission.WRITE_SECURE_SETTINGS"

# (output from tv.py, accepted)
CASES = [
    (f"{GRANT}\n", True),
    (f"{GRANT}\r\n", True),
    (f"Success\n{GRANT}\n", True),
    (f"$ pm grant x {SECURE} && s=$(dumpsys package x) && case \"$s\" in *) echo {GRANT} ;; esac\n", False),
    (f"$ pm grant x && echo {GRANT}\nException occurred while executing 'grant'\n", False),
    (f"not-{GRANT}\n", False),
    (f"{GRANT}-later\n", False),
    ("restore-granted\n", False),
    ("secure-settings-revoked\n", False),
    (f"{GRANT.upper()}\n", False),
    ("", False),
]


def bash_check():
    """The lines of build-and-install.sh from ACK_FOUND=0 to the fi that closes the warning branch."""
    lines = SH.read_text(encoding="utf-8").splitlines()
    start = lines.index("ACK_FOUND=0")
    end = next(i for i in range(start, len(lines)) if lines[i] == "fi")
    return "\n".join(lines[start:end + 1])


def ps_check():
    """The line of build-and-install.ps1 that warns when the marker is missing."""
    return next(line for line in PS1.read_text(encoding="utf-8").splitlines()
                if "$mark missing" in line and line.lstrip().startswith("if"))


def lines_between(path, first, last):
    """The lines of `path` from the one starting with `first` to the next one starting with `last`."""
    lines = path.read_text(encoding="utf-8").splitlines()
    start = next(i for i, line in enumerate(lines) if line.startswith(first))
    end = next(i for i in range(start, len(lines)) if lines[i].startswith(last))
    return "\n".join(lines[start:end + 1])


def sh_step(env_value):
    # The step names the launcher's package, which the script reads out of the APK after the build: the official
    # app's ID stands in for it here.
    script = (f"LAUNCHER_PKG={OFFICIAL}\n" + lines_between(SH, "SECURE=", "STEP=")
              + '\nprintf %s "$STEP"')
    env = dict(os.environ)
    env.pop("RESTORE_KEY_SERVICES", None)
    if env_value is not None:
        env["RESTORE_KEY_SERVICES"] = env_value
    return subprocess.run([local_bash(), "-c", script], capture_output=True, text=True, timeout=30,
                          env=env, check=True).stdout


def ps_step():
    script = (f"$launcherPkg = '{OFFICIAL}'\n"
              + lines_between(PS1, "$secure = ", "$step = ") + "\n[Console]::Out.Write($step)")
    return subprocess.run([PWSH, "-NoProfile", "-Command", script], capture_output=True, text=True,
                          timeout=60, check=True).stdout


def code_lines(path, comment):
    """The lines of `path` that are not comments."""
    return [line for line in path.read_text(encoding="utf-8").splitlines()
            if not line.lstrip().startswith(comment)]


class GrantOnEveryInstallTest(unittest.TestCase):
    """What the scripts say, read as text: one grant, no revoke, the old switch accepted and never read."""

    def test_neither_script_revokes_the_permission(self):
        for path in (SH, PS1):
            with self.subTest(script=path.name):
                text = path.read_text(encoding="utf-8")
                self.assertNotIn("pm revoke", text)
                self.assertNotIn("secure-settings-revoked", text)
                self.assertNotIn("restore-granted", text)

    def test_the_grant_step_is_unconditional(self):
        sh = SH.read_text(encoding="utf-8")
        self.assertIn(f"MARK={GRANT}\n", sh)
        self.assertIn('STEP="pm grant $LAUNCHER_PKG $SECURE && $READ echo $MARK ;; esac"\n', sh)
        # The step is built at the top level of the script, not inside an if.
        self.assertTrue(any(line.startswith('STEP="pm grant ') for line in sh.splitlines()))
        ps = PS1.read_text(encoding="utf-8")
        self.assertIn(f"$mark = '{GRANT}'\n", ps)
        self.assertTrue(any(line.startswith("$step = 'pm grant ' + $launcherPkg") for line in ps.splitlines()))

    def test_the_bash_flag_is_never_read(self):
        # Accepted and ignored: named only in a comment, so an old command line runs as any other.
        self.assertFalse([line for line in code_lines(SH, "#") if "RESTORE_KEY_SERVICES" in line])
        self.assertTrue(any("RESTORE_KEY_SERVICES" in line and "accepted and ignored" in line
                            for line in SH.read_text(encoding="utf-8").splitlines()),
                        "the usage comment no longer says the flag is accepted and ignored")

    def test_the_powershell_switch_is_declared_and_never_read(self):
        ps = PS1.read_text(encoding="utf-8")
        # Still a parameter, so -RestoreKeyServices on an old command line is not an error.
        param = re.search(r"^param\(([\s\S]*?)^\)", ps, re.M)
        self.assertIsNotNone(param)
        self.assertIn("[switch]$RestoreKeyServices", param.group(1))
        after = ps[param.end():]
        self.assertFalse([line for line in after.splitlines()
                          if "RestoreKeyServices" in line and not line.lstrip().startswith("#")])
        self.assertTrue(any("-RestoreKeyServices" in line and "accepted and ignored" in line
                            for line in ps.splitlines()))

    def test_a_missing_marker_warns_and_does_not_stop(self):
        check = bash_check()
        self.assertIn("WARNING: WRITE_SECURE_SETTINGS was not granted", check)
        self.assertNotIn("exit", check)
        self.assertNotIn("throw", ps_check())
        self.assertIn("Write-Warning \"WRITE_SECURE_SETTINGS was not granted", ps_check())
        # After the warning the install ends as a successful one does.
        sh = SH.read_text(encoding="utf-8")
        self.assertTrue(sh.rstrip().endswith('echo "Installed. Press Home on the remote to see it."'))
        ps = PS1.read_text(encoding="utf-8")
        self.assertTrue(ps.rstrip().endswith("Write-Host 'Installed. Press Home on the remote to see it.'"))

    def test_the_messages_are_twins(self):
        sh = " ".join(line.strip() for line in bash_check().splitlines() if line.strip().startswith("echo"))
        for words in ("was not granted", "The launcher is installed and is Home;",
                      "it cannot take over the TV's screensaver nor put the key helpers back", "Check by hand"):
            with self.subTest(words=words):
                self.assertIn(words, re.sub(r'" >&2 echo "', " ", sh))
                self.assertIn(words, ps_check())


class SecureAckTest(unittest.TestCase):
    def test_the_bash_step_ignores_the_retired_flag(self):
        if os.name == "nt" or not shutil.which("bash"):
            raise unittest.SkipTest("needs bash, which Windows does not ship")
        steps = {sh_step(value) for value in (None, "0", "1")}
        self.assertEqual(len(steps), 1, steps)
        step = steps.pop()
        self.assertTrue(step.startswith(f"pm grant {OFFICIAL} {SECURE} && "), step)
        self.assertIn("dumpsys package", step)
        self.assertIn(f"echo {GRANT} ;; esac", step)

    def test_the_powershell_step_is_the_bash_step(self):
        # The end-to-end cases in test_launcher_min_sdk run the .sh step on fake pm and dumpsys; the
        # .ps1 sends the same text, so they cover it too.
        if not PWSH:
            raise unittest.SkipTest("needs bash and pwsh")
        self.assertEqual(ps_step(), sh_step(None))

    def test_bash_accepts_only_a_whole_returned_line(self):
        # On Windows shutil.which finds System32\bash.exe, the WSL launcher, which fails when no distro is installed.
        if os.name == "nt" or not shutil.which("bash"):
            raise unittest.SkipTest("needs bash, which Windows does not ship")
        check = bash_check()
        for out, accepted in CASES:
            with self.subTest(out=out):
                result = subprocess.run(
                    ["bash", "-c", f'OUT="$1"; MARK="$2"; LAUNCHER_PKG=x; SECURE={SECURE}\n{check}\necho went-on',
                     "ack", out, GRANT],
                    capture_output=True, text=True, timeout=30,
                )
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("went-on", result.stdout)
                self.assertEqual("WARNING" not in result.stderr, accepted, result.stderr)

    def test_powershell_accepts_only_a_whole_returned_line(self):
        if not PWSH:
            raise unittest.SkipTest("build-and-install.ps1 needs pwsh on PATH")
        check = ps_check()
        for out, accepted in CASES:
            with self.subTest(out=out):
                script = ("$ErrorActionPreference = 'Stop'; $launcherPkg = 'x'; "
                          "$out = [Environment]::GetEnvironmentVariable('ACK_OUT'); "
                          "$mark = [Environment]::GetEnvironmentVariable('ACK_MARK')\n"
                          f"{check}\nWrite-Output went-on")
                env = dict(os.environ, ACK_OUT=out, ACK_MARK=GRANT)
                result = subprocess.run([PWSH, "-NoProfile", "-Command", script],
                                        capture_output=True, text=True, timeout=60, env=env)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("went-on", result.stdout)
                self.assertEqual("WARNING" not in result.stdout + result.stderr, accepted,
                                 result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()

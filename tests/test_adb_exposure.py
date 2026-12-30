"""tools/disable.sh and disable.ps1 say so when the TV's network ADB accepts any device.

That is `ro.adb.secure=0`, and also an empty value (#1720): on a debug (userdebug or eng) build, and on
Android 4.4, adbd reads a missing ro.adb.secure as 0 and gives a shell with no "Allow" prompt. Sets in
examples/ do exactly that (rca-rc50a21s-4ksm, a userdebug build; caxium-58-realtek-rtk2851p,
"ro.adb.secure unset"). A read that fails is not an empty value: it only skips the note.

Run from the repository root: python3 -m unittest discover -s tests -v
The PowerShell cases use `pwsh` or Windows PowerShell and skip if neither is available.
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_ps1_twins_run import POWERSHELL, tools_python  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
LIST = "# My TV\ncom.example.one\ncom.example.two\n"


class AdbSecureWarningTest(unittest.TestCase):
    def entries(self):
        return ("sh", "ps1") if POWERSHELL else ("sh",)

    def run_disable(self, getprop, entry, exit_code=0):
        if entry == "sh" and (os.name != "posix" or not shutil.which("bash")):
            raise unittest.SkipTest("disable.sh is a POSIX script; it needs bash")
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            tools = repo / "tools"
            tools.mkdir(parents=True)
            shutil.copy2(ROOT / "tools" / "disable.sh", tools / "disable.sh")
            shutil.copy2(ROOT / "tools" / "disable.ps1", tools / "disable.ps1")
            # Both scripts accept this interpreter path. Fake the clients they call, keeping
            # getprop's bytes intact even when Windows normally translates newlines.
            tools_python(tools)
            (tools / "recovery.py").write_text("")
            (tools / "tv.py").write_text(
                "import os, sys\n"
                "from pathlib import Path\n"
                "if 'getprop ro.adb.secure' in sys.argv:\n"
                f"    sys.stdout.buffer.write({getprop!r})\n"
                f"    sys.exit({exit_code})\n"
                "if '--batch' in sys.argv:\n"
                "    Path(os.environ['CAPTURE']).write_bytes(sys.stdin.buffer.read())\n")
            (repo / "debloat.txt").write_text(LIST)
            capture = Path(tmp) / "commands.txt"
            env = dict(os.environ, CAPTURE=str(capture))
            if entry == "sh":
                argv = ["bash", str(tools / "disable.sh"), "debloat.txt"]
            else:
                argv = [POWERSHELL, "-NoProfile", "-File", str(tools / "disable.ps1"),
                        "-TvHost", "192.168.1.50", "debloat.txt"]
            result = subprocess.run(argv, cwd=repo, env=env, capture_output=True, text=True,
                                    stdin=subprocess.DEVNULL, timeout=120)
            output = result.stdout + result.stderr
            self.assertEqual(result.returncode, 0, output)
            # The note never changes what is sent.
            self.assertEqual(capture.read_text().splitlines(), [
                "pm disable-user --user 0 com.example.one",
                "pm disable-user --user 0 com.example.two",
                "pm list packages -d",
            ])
            # Write-Warning can wrap a long line, so the PowerShell output is read with the line
            # breaks joined; the shell script's lines are joined the same way.
            return re.sub(r"\s+", " ", output)

    def test_warns_when_adb_is_not_secure(self):
        for entry in self.entries():
            with self.subTest(entry=entry):
                output = self.run_disable(b"0\n", entry)
                self.assertIn("reports ro.adb.secure=0", output)
                self.assertIn("docs/by-hand.md", output, "the page that says how to close ADB again")
                self.assertIn("Isn't ADB access a security hole?", output)
                self.assertIn("Wireless debugging", output)

    def test_warns_with_crlf_output(self):
        for entry in self.entries():
            with self.subTest(entry=entry):
                self.assertIn("reports ro.adb.secure=0", self.run_disable(b"0\r\n", entry))

    def test_quiet_when_adb_is_secure(self):
        for entry in self.entries():
            with self.subTest(entry=entry):
                self.assertNotIn("ro.adb.secure", self.run_disable(b"1\n", entry))

    def test_warns_when_the_property_is_empty(self):
        # #1720: an unset ro.adb.secure is no authorisation on a debug build or Android 4.4.
        for entry in self.entries():
            for getprop in (b"\n", b"\r\n", b""):
                with self.subTest(entry=entry, getprop=getprop):
                    output = self.run_disable(getprop, entry)
                    self.assertIn("does not set ro.adb.secure", output)
                    self.assertIn("the same as ro.adb.secure=0", output)
                    self.assertIn("Isn't ADB access a security hole?", output)
                    self.assertNotIn("reports ro.adb.secure=0", output)

    def test_quiet_when_the_read_fails(self):
        # A failed read skips the note; it does not stop the list or guess, and it is not read as an
        # empty value either.
        for entry in self.entries():
            for getprop in (b"0\n", b""):
                with self.subTest(entry=entry, getprop=getprop):
                    self.assertNotIn("ro.adb.secure", self.run_disable(getprop, entry, exit_code=1))


if __name__ == "__main__":
    unittest.main()

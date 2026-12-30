"""The clean-up on the TV (D.b step 3) uses tools/disable.sh's TV-input guard, word for word, and it reads dumps alike.

The setup assistant switches apps off from the TV itself (launcher/setup's CleanupRun). Before any change it keeps
every package whose dump shows the TV-input layer (it asks for TV_INPUT_HARDWARE, or serves the TV input service), and
every package whose dump it cannot read, through the single loop tools/disable.sh runs on the TV (#321, #1753, #2398).
The Java copy (HomeSetupCommands' TV_INPUT_LOOP, the string literal after `// tv-input-template: tv-input-loop`) is
held equal here to the line the TV receives from disable.sh, and is run in a real POSIX shell with stand-in `dumpsys`
and `getprop`, as tests/test_tvinput_guard_dumps.py runs disable.sh's.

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
COMMANDS = ROOT / "launcher/setup/src/main/java/com/ownyourtv/setup/HomeSetupCommands.java"
DISABLE = ROOT / "tools/disable.sh"


def java_loop():
    """The Java template, unescaped: the text the TV's shell receives, with {NAMES}."""
    text = COMMANDS.read_text(encoding="utf-8")
    match = re.search(r'^[ \t]*// tv-input-template: tv-input-loop\n[ \t]*static final String \w+ = '
                      r'"((?:[^"\\\n]|\\.)*)";[ \t]*$', text, re.MULTILINE)
    if not match:
        raise AssertionError("no tv-input-template in HomeSetupCommands.java")
    return re.sub(r'\\(.)', r'\1', match.group(1))


def script_loop():
    """disable.sh's loop as the TV receives it once the computer's shell has expanded the double quotes."""
    text = DISABLE.read_text(encoding="utf-8")
    match = re.search(r'"(s=\\\$\(getprop ro\.build\.version\.sdk\); for p in \$NAMES; .*?; done; true)"', text)
    if not match:
        raise AssertionError("no TV-input loop in tools/disable.sh")
    return match.group(1).replace('\\$', '$').replace('\\"', '"').replace("$NAMES", "{NAMES}")


DUMPSYS = '''#!/bin/sh
if [ -f "$FAKE_DUMPS/$2" ]; then cat "$FAKE_DUMPS/$2"; else echo "Unable to find package: $2"; fi
'''
GETPROP = '''#!/bin/sh
[ -f "$FAKE_DUMPS/sdk" ] && cat "$FAKE_DUMPS/sdk"
true
'''


def dump(name, requested=None):
    lines = ["Packages:", f"  Package [{name}] (8e7f1b4):", "    userId=10037"]
    if requested is not None:
        lines += ["    requested permissions:"] + [f"      {p}" for p in requested]
        lines += ["    install permissions:"] + [f"      {p}: granted=true" for p in requested]
    lines += ["    User 0: ceDataInode=0 installed=true hidden=false enabled=0"]
    return "\n".join(lines) + "\n"


class CleanupTvInputLoopTest(unittest.TestCase):
    def test_the_java_loop_is_disable_sh_s(self):
        self.assertEqual(script_loop(), java_loop())
        self.assertEqual(1, java_loop().count("{NAMES}"))

    @unittest.skipUnless(shutil.which("sh"), "needs a POSIX shell (sh) to run the loop")
    def test_the_loop_keeps_input_drivers_and_unreadable_dumps_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            (base / "bin").mkdir()
            (base / "dumps").mkdir()
            for name, text in (("dumpsys", DUMPSYS), ("getprop", GETPROP)):
                (base / "bin" / name).write_text(text, newline="\n")
                (base / "bin" / name).chmod(0o755)
            dumps = {
                "com.mediatek.tvinput": dump("com.mediatek.tvinput", ["android.permission.TV_INPUT_HARDWARE"]),
                "com.miui.tv.analytics": dump("com.miui.tv.analytics", ["android.permission.INTERNET"]),
                "com.asks.nothing": dump("com.asks.nothing"),
                "com.watchdog.off": "Service dumps disabled due to hung system process.\n",
                "com.unreadable.dump": "something else\n",
            }
            for name, text in dumps.items():
                (base / "dumps" / name).write_text(text, newline="\n")
            names = list(dumps) + ["com.not.installed"]

            def run(sdk):
                (base / "dumps" / "sdk").write_text(f"{sdk}\n", newline="\n")
                script = base / "loop.sh"
                script.write_text(java_loop().replace("{NAMES}", " ".join(names)) + "\n", newline="\n")
                env = dict(os.environ, FAKE_DUMPS=(base / "dumps").as_posix(),
                           PATH=(base / "bin").as_posix() + os.pathsep + os.environ["PATH"])
                result = subprocess.run(["sh", script.as_posix()], env=env, capture_output=True, text=True,
                                        stdin=subprocess.DEVNULL, timeout=60)
                self.assertEqual(0, result.returncode, result.stderr)
                return result.stdout.split("\n")

            out = run(34)
            self.assertIn("com.mediatek.tvinput", out)
            self.assertIn("HUNG com.watchdog.off", out)
            self.assertIn("NOCHK com.unreadable.dump", out)
            for passes in ("com.miui.tv.analytics", "com.asks.nothing", "com.not.installed"):
                self.assertFalse([line for line in out if line.endswith(passes)], passes)
            # Below Android 6.0 a dump with no block cannot be read (#1753).
            self.assertIn("NOCHK com.asks.nothing", run(21))


if __name__ == "__main__":
    unittest.main()

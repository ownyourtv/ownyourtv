"""The setup assistant's read-back of OwnYourTV's permissions, run in a real POSIX shell against a real TV's dump.

The lines that give the three permissions (HomeSetupCommands) print their marker also when Android refuses, so the
assistant asks the TV afterwards what it really gave (docs/install/on-tv-setup.md step 6). A TV can have a second
Android user running, whose permissions stand in the same dump: only user 0's count.

The three templates are lifted from the Java source (the string literal after each `// permission-template:` comment)
and run with stand-in `dumpsys` and `appops`. The dump has the lines and the indentation a Google TV on Android 14
with a second user printed on 31 Dec 2026.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_home_setup_guard_line import SHELLS  # noqa: E402


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "launcher/setup/src/main/java/com/ownyourtv/setup/HomeSetupCommands.java"
OURS = "com.ownyourtv.launcher"
LOCATION = "location"
SECURE = "secure-settings"
INSTALL = "install"

PRELUDE = r'''
dumpsys() { [ "$1 $2" = "package com.ownyourtv.launcher" ] && cat "$STATE/dump"; }
appops() { [ "$1 $2 $3" = "get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES" ] && cat "$STATE/appops"; }
'''


def template(name):
    """The Java string literal after `// permission-template: <name>`; these hold no escape."""
    match = re.search(r"^[ \t]*// permission-template: " + re.escape(name) + r"\n[ \t]*static final String \w+ = "
                      r'"([^"\\\n]*)";[ \t]*$', SOURCE.read_text(encoding="utf-8"), re.MULTILINE)
    if not match:
        raise AssertionError(f"no permission-template: {name} in {SOURCE.name}")
    return match.group(1)


def dump(location=False, secure=False, location_10=None, secure_10=None):
    """`dumpsys package` with user 0's permissions, and a second user's (user 10) unless both are None."""
    flag = lambda given: "true" if given else "false"
    second = location_10 is not None or secure_10 is not None
    lines = ["Preferred Activities User 0:", "  Non-Data Actions:", "Packages:",
             f"  Package [{OURS}] (8e7f1b4):", "    requested permissions:",
             "      android.permission.ACCESS_FINE_LOCATION", "      android.permission.WRITE_SECURE_SETTINGS",
             "    install permissions:",
             f"      android.permission.WRITE_SECURE_SETTINGS: granted={flag(secure)}"]
    if second:
        lines.append(f"      android.permission.WRITE_SECURE_SETTINGS: granted={flag(secure_10)}, userId=10")
    lines += ["    User 0: ceDataInode=26628 installed=true hidden=false suspended=false",
              "      gids=[3003]", "      runtime permissions:",
              f"        android.permission.ACCESS_FINE_LOCATION: granted={flag(location)}, "
              "flags=[ USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]"]
    if second:
        lines += ["    User 10: ceDataInode=0 installed=true hidden=false suspended=false",
                  "      runtime permissions:",
                  f"        android.permission.ACCESS_FINE_LOCATION: granted={flag(location_10)}"]
    lines += ["Dexopt state:", "    User 0:", "      path: /data/app/base.apk"]
    return "\n".join(lines) + "\n"


@unittest.skipUnless(SHELLS, "needs a POSIX shell (sh) to run the lines; none found on PATH")
class PermissionLinesTest(unittest.TestCase):
    def answer(self, shell, name, dumped="", appops=""):
        with tempfile.TemporaryDirectory() as tmp:
            state = Path(tmp)
            (state / "dump").write_text(dumped, newline="\n")
            (state / "appops").write_text(appops, newline="\n")
            script = state / "run.sh"
            script.write_text(f'STATE="{state.as_posix()}"\n' + PRELUDE + template(name).replace("{OURS}", OURS) + "\n",
                              newline="\n")
            result = subprocess.run(shell + [script.as_posix()], capture_output=True, text=True,
                                    stdin=subprocess.DEVNULL, timeout=60)
            self.assertEqual("", result.stderr)
            return result.stdout

    def each(self, name, cases):
        for shell_name, shell in SHELLS:
            for what, given, dumped in cases:
                with self.subTest(shell=shell_name, case=what):
                    count = int(self.answer(shell, name, dumped=dumped))
                    self.assertEqual(given, count >= 1, f"the count is {count}")

    def test_location_is_user_0s(self):
        self.each(LOCATION, [
            ("one user, given", True, dump(location=True)),
            ("one user, refused", False, dump(location=False)),
            ("given, the second user has it not", True, dump(location=True, location_10=False)),
            ("refused, the second user has it", False, dump(location=False, location_10=True)),
            ("both", True, dump(location=True, location_10=True)),
            ("no dump", False, "Unable to find package: com.ownyourtv.launcher\n"),
            ("nothing", False, ""),
        ])

    def test_secure_settings_are_user_0s(self):
        self.each(SECURE, [
            ("one user, given", True, dump(secure=True)),
            ("one user, refused", False, dump(secure=False)),
            ("given, the second user has it not", True, dump(secure=True, secure_10=False)),
            ("refused, the second user has it", False, dump(secure=False, secure_10=True)),
            ("both", True, dump(secure=True, secure_10=True)),
            ("no dump", False, "Unable to find package: com.ownyourtv.launcher\n"),
            ("nothing", False, ""),
        ])

    def test_install_is_the_tvs_own_answer(self):
        for shell_name, shell in SHELLS:
            with self.subTest(shell=shell_name):
                said = "REQUEST_INSTALL_PACKAGES: allow; time=+3s120ms ago\n"
                self.assertEqual(said, self.answer(shell, INSTALL, appops=said))


class TemplatesTest(unittest.TestCase):
    def test_each_line_is_one_line_with_only_the_package_to_fill_in(self):
        for name, command in ((LOCATION, "dumpsys package {OURS} | "), (SECURE, "dumpsys package {OURS} | "),
                              (INSTALL, "appops get {OURS} ")):
            with self.subTest(template=name):
                text = template(name)
                self.assertTrue(text.startswith(command), text)
                self.assertEqual(1, text.count("{"))
                # `grep -q` closes the pipe early and the TV prints an error; a count does not.
                self.assertNotIn("grep -q", text)


if __name__ == "__main__":
    unittest.main()

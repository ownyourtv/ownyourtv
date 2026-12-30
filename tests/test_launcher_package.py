"""tools/launcher_package.py decides which OwnYourTV on a TV the tools address, and every copy of its two IDs agrees.

OwnYourTV is built under two application IDs, the official app's and a community build's, and the two can be on
one TV. The theme tools ask tools/launcher_package.py which one they mean: LAUNCHER_PKG names it
outright; otherwise the one installed; with both, the one that is Home; with both and neither Home, nobody guesses.

The IDs are also written in other files that cannot import that one (recovery.py, which check.py and the tests copy
on their own; the clean-up asset's generator). COPIES lists every copy as (file, the statement
that holds it), so a later copy is added here, and IdCopiesTest holds each equal to launcher_package.py's.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import contextlib
import io
import os
from pathlib import Path
import re
import sys
import types
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import launcher_package as ids  # noqa: E402

OFFICIAL, COMMUNITY = ids.OFFICIAL, ids.COMMUNITY
STOCK_HOME = "com.google.android.tvlauncher/.MainActivity"

# Every copy of the two IDs outside tools/launcher_package.py: (file, the one statement that holds them).
COPIES = [
    ("tools/launcher_package.py", r'^OFFICIAL = "[^"\n]*"\nCOMMUNITY = "[^"\n]*"$'),
    ("tools/recovery.py", r"^CUSTOM_LAUNCHERS = \(.*\)$"),
    ("tools/oytv_cleanup_asset.py", r"^OUR_PACKAGES = \(.*\)$"),
    ("launcher/app/oytv-whose-build.gradle", r"^def OFFICIAL_ID = '[^'\n]*'\ndef COMMUNITY_ID = '[^'\n]*'$"),
]
# A copy of the official ID alone: the release tool releases nothing else (tools/release/release.py).
OFFICIAL_COPIES = [
    ("tools/release/release.py", r'^OFFICIAL_APP = "[^"\n]*"$'),
]
ID = re.compile(r"[A-Za-z_][\w]*(?:\.[A-Za-z_]\w*)+")


def ids_in(path, statement):
    """The package names in the one statement of `path` that `statement` matches."""
    found = re.findall(statement, (ROOT / path).read_text(encoding="utf-8"), re.M)
    if len(found) != 1:
        raise AssertionError(f"{path}: {len(found)} statements match {statement!r}, expected one")
    return ID.findall(re.sub(r"^\$?\w+\s*=\s*", "", found[0], flags=re.M))


class IdCopiesTest(unittest.TestCase):
    def test_the_two_ids_are_the_decided_ones(self):
        # The official ID is the one every TV of ours has: it never moves. The community ID is the user's
        # decision of 14 Dec 2026 for every build that is not ours.
        self.assertEqual((OFFICIAL, COMMUNITY), ("com.ownyourtv.launcher", "com.ownyourtv.launcher.community"))
        self.assertEqual(ids.IDS, (OFFICIAL, COMMUNITY))

    def test_every_copy_holds_the_same_two_ids_in_the_same_order(self):
        for path, statement in COPIES:
            with self.subTest(path=path):
                self.assertEqual(ids_in(path, statement), [OFFICIAL, COMMUNITY])

    def test_every_copy_of_the_official_id_alone_holds_it(self):
        for path, statement in OFFICIAL_COPIES:
            with self.subTest(path=path):
                self.assertEqual(ids_in(path, statement), [OFFICIAL])

    def test_a_copy_that_differs_is_caught(self):
        # The reading above on a copy with a typo, to show the test can fail.
        text = 'CUSTOM_LAUNCHERS = ("com.ownyourtv.launcher", "com.ownyourtv.launcher.comunity")\n'
        found = re.findall(COPIES[1][1], text, re.M)
        self.assertEqual(ID.findall(re.sub(r"^\$?\w+\s*=\s*", "", found[0])),
                         [OFFICIAL, "com.ownyourtv.launcher.comunity"])


class RuleTest(unittest.TestCase):
    def test_launcher_pkg_names_it_outright(self):
        for environ, expected in (({}, None), ({"LAUNCHER_PKG": ""}, None), ({"LAUNCHER_PKG": " "}, None),
                                  ({"LAUNCHER_PKG": COMMUNITY}, COMMUNITY), ({"LAUNCHER_PKG": "a.b"}, "a.b")):
            with self.subTest(environ=environ):
                self.assertEqual(ids.named(environ), expected)
        for bad in ("x; reboot", "launcher", "com.example/.Main", "$(id)"):
            with self.subTest(bad=bad), self.assertRaises(ids.Unknown):
                ids.named({"LAUNCHER_PKG": bad})

    def test_one_installed_is_the_one(self):
        def no_home():
            raise AssertionError("Home is asked only when both are installed")
        for installed, expected in (({OFFICIAL}, OFFICIAL), ({COMMUNITY}, COMMUNITY), (set(), None),
                                    ({"com.ownyourtv.launcher.other", "com.gathin.tvhome"}, None)):
            with self.subTest(installed=installed):
                self.assertEqual(ids.choose(installed, no_home, environ={}), expected)

    def test_both_installed_home_decides(self):
        both = {OFFICIAL, COMMUNITY, "com.example.other"}
        for home in (OFFICIAL, COMMUNITY):
            with self.subTest(home=home):
                self.assertEqual(ids.choose(both, lambda: f"{home}/com.gathin.tvhome.MainActivity\r\n", {}), home)
        for home in (STOCK_HOME, "android", "", "No activity found"):
            with self.subTest(home=home), self.assertRaises(ids.Unknown) as caught:
                ids.choose(both, lambda: home, {})
            self.assertIn("Set LAUNCHER_PKG", str(caught.exception))

    def test_launcher_pkg_wins_over_the_tv(self):
        self.assertEqual(ids.choose({OFFICIAL, COMMUNITY}, lambda: STOCK_HOME, {"LAUNCHER_PKG": "a.b"}), "a.b")

    def test_the_answers_are_read_as_android_writes_them(self):
        self.assertEqual(ids.packages(f"package:{OFFICIAL}\r\npackage:{COMMUNITY}\r\n\r\n"), {OFFICIAL, COMMUNITY})
        self.assertEqual(ids.packages(""), set())
        self.assertEqual(ids.home_package(f"\n{COMMUNITY}/com.gathin.tvhome.MainActivity\n"), COMMUNITY)
        self.assertEqual(ids.home_package("android\n"), "")

    def test_on_tv_asks_only_what_it_needs(self):
        for listing, home, expected, asked in (
                (f"package:{OFFICIAL}\n", None, OFFICIAL, [ids.LIST_QUERY]),
                ("", None, None, [ids.LIST_QUERY]),
                (f"package:{OFFICIAL}\npackage:{COMMUNITY}\n", f"{OFFICIAL}/x.Main\n", OFFICIAL,
                 [ids.LIST_QUERY, ids.HOME_QUERY])):
            with self.subTest(listing=listing):
                sent = []

                def ask(command):
                    sent.append(command)
                    return listing if command == ids.LIST_QUERY else home
                self.assertEqual(ids.on_tv(ask, environ={}), expected)
                self.assertEqual(sent, asked)
        self.assertEqual(ids.LIST_QUERY, "pm list packages com.ownyourtv.launcher", "one query finds both IDs")
        sent = []
        self.assertEqual(ids.on_tv(sent.append, environ={"LAUNCHER_PKG": COMMUNITY}), COMMUNITY)
        self.assertEqual(sent, [], "LAUNCHER_PKG: the TV is not asked")


class CheckedAnswerTest(unittest.TestCase):
    """The checked way of asking: the one implementation, which theme_restart.py uses too."""

    def test_a_complete_answer_with_status_0_is_its_text(self):
        self.assertEqual(ids.checked_answer(f"package:{OFFICIAL}\r\n\n__CYT_THEME_RC__0\n"), f"package:{OFFICIAL}")
        self.assertEqual(ids.checked_answer("\n__CYT_THEME_RC__0\n"), "", "no match: empty, status 0")

    def test_a_failed_refused_or_cut_off_answer_is_no_answer(self):
        for answer in ("", f"package:{OFFICIAL}\n", f"package:{OFFICIAL}\n__CYT_THEME_RC__", "\n__CYT_THEME_RC__1\n",
                       "cmd: Can't find service: package\n\n__CYT_THEME_RC__20\n",
                       "Error: java.lang.IllegalStateException\n\n__CYT_THEME_RC__0\n",
                       "Permission Denial: no\n\n__CYT_THEME_RC__0\n", "Security exception: no\n\n__CYT_THEME_RC__0\n"):
            with self.subTest(answer=answer), self.assertRaises(ids.NoAnswer):
                ids.checked_answer(answer)

    def test_the_command_carries_the_marker_theme_restart_always_sent(self):
        self.assertEqual(ids.checked_command("pm list packages x"),
                         "pm list packages x; rc=$?; printf '\\n__CYT_THEME_RC__%s\\n' \"$rc\"")

    def test_text_that_lists_no_package_at_all_is_no_answer(self):
        # The case that matters: an error printed in place of the list must not read as "neither is installed".
        for listing in ("Exception occurred while executing:\njava.lang.NullPointerException",
                        "WARNING: something", "package:", "usage: pm list packages"):
            with self.subTest(listing=listing), self.assertRaises(ids.NoAnswer):
                ids.packages(listing)

    def test_an_empty_answer_lists_nothing_and_a_stray_line_beside_a_real_list_is_left_out(self):
        self.assertEqual(ids.packages(""), set())
        self.assertEqual(ids.packages("\n \n"), set())
        self.assertEqual(ids.packages(f"WARNING: something\npackage:{OFFICIAL}\n\npackage:{COMMUNITY}\n"),
                         {OFFICIAL, COMMUNITY})


class CommandTest(unittest.TestCase):
    def run_main(self, answers, environ=None, words=()):
        """main() against a fake TV. `answers` maps a question to its text, or to (text, status): the TV's
        shell prints the status after the marker of a checked question (0 when not given; None prints none, an
        answer that was cut off). `sent` holds the questions without their marker; one sent without it gets
        its text alone, with no marker, as a TV would answer it."""
        sent, closed = [], []
        suffix = ids.checked_command("")

        class Device:
            def shell(self, command, read_timeout_s=None):
                checked = command.endswith(suffix)
                question = command[:-len(suffix)] if checked else command
                sent.append(question)
                text, status = answers.get(question, ""), 0
                if isinstance(text, tuple):
                    text, status = text
                return text + (f"\n__CYT_THEME_RC__{status}\n" if checked and status is not None else "")

            def close(self):
                closed.append(True)

        module = types.SimpleNamespace(connect=Device, connect_error=lambda error: None)
        env = dict({k: v for k, v in os.environ.items() if k != "LAUNCHER_PKG"}, **(environ or {}))
        out, err = io.StringIO(), io.StringIO()
        with mock.patch.dict(sys.modules, tv=module), mock.patch.dict(os.environ, env, clear=True), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = ids.main(list(words))
        return code, out.getvalue(), err.getvalue(), sent, closed

    def test_it_prints_the_id_on_the_tv(self):
        for listing, expected in ((f"package:{COMMUNITY}\n", COMMUNITY), (f"package:{OFFICIAL}\n", OFFICIAL),
                                  ("", OFFICIAL)):
            with self.subTest(listing=listing):
                code, out, err, sent, closed = self.run_main({ids.LIST_QUERY: listing})
                self.assertEqual((code, out, err), (0, expected + "\n", ""))
                self.assertEqual(closed, [True])

    def test_both_and_neither_home_prints_nothing(self):
        both = f"package:{OFFICIAL}\npackage:{COMMUNITY}\n"
        code, out, err, sent, closed = self.run_main({ids.LIST_QUERY: both, ids.HOME_QUERY: STOCK_HOME})
        self.assertEqual((code, out), (2, ""))
        self.assertIn("Both OwnYourTV apps are on this TV", err)
        self.assertIn("Nothing was changed on the TV", err)
        self.assertEqual(sent, [ids.LIST_QUERY, ids.HOME_QUERY])

    def test_a_failed_refused_or_cut_off_question_prints_nothing(self):
        """The fall-back to the official app needs a question that completed and listed neither app. An error the
        TV printed instead of the list (Android 8's pm ends with 0 whatever happened), a failed status or a cut-off
        answer is no answer: with the community app Home, the official app must not be named."""
        both = f"package:{OFFICIAL}\npackage:{COMMUNITY}\n"
        home = f"{COMMUNITY}/com.gathin.tvhome.MainActivity\n"
        for name, answers in (
                ("an error with status 0", {ids.LIST_QUERY: "Error: the package service is not ready\n"}),
                ("an error that is not a refusal's word",
                 {ids.LIST_QUERY: "Exception occurred while executing:\njava.lang.NullPointerException\n"}),
                ("a failed status", {ids.LIST_QUERY: ("cmd: Failure calling service package\n", 255)}),
                ("the list cut off", {ids.LIST_QUERY: (f"package:{COMMUNITY}\n", None)}),
                ("an empty answer cut off", {ids.LIST_QUERY: ("", None)}),
                ("Home refused", {ids.LIST_QUERY: both, ids.HOME_QUERY: "Error: no\n"}),
                ("Home cut off", {ids.LIST_QUERY: both, ids.HOME_QUERY: (home, None)})):
            with self.subTest(name):
                code, out, err, sent, closed = self.run_main(answers)
                self.assertEqual((code, out), (2, ""), err)
                self.assertIn("could not ask the TV which OwnYourTV it has", err)
                self.assertIn("Nothing was changed on the TV.", err)
                self.assertEqual(closed, [True])

    def test_the_questions_are_asked_the_checked_way(self):
        """A fake TV that answers only what was asked: a question sent without the marker gets no marker back."""
        both = f"package:{OFFICIAL}\npackage:{COMMUNITY}\n"
        code, out, err, sent, _ = self.run_main({ids.LIST_QUERY: both,
                                                 ids.HOME_QUERY: f"{COMMUNITY}/com.gathin.tvhome.MainActivity\n"})
        self.assertEqual((code, out, err), (0, COMMUNITY + "\n", ""))

    def test_launcher_pkg_is_printed_and_nothing_is_asked(self):
        code, out, err, sent, _ = self.run_main({}, {"LAUNCHER_PKG": COMMUNITY})
        self.assertEqual((code, out, sent), (0, COMMUNITY + "\n", []))
        code, out, err, sent, _ = self.run_main({}, {"LAUNCHER_PKG": "x; reboot"})
        self.assertEqual((code, out, sent), (2, "", []))
        self.assertIn("not a package name", err)

    def test_a_word_is_refused_and_a_tv_that_does_not_answer_is_2(self):
        code, out, err, sent, _ = self.run_main({}, words=["--reset"])
        self.assertEqual((code, out, sent), (2, "", []))
        refused = types.SimpleNamespace(connect=lambda: (_ for _ in ()).throw(ConnectionRefusedError(111, "no")),
                                        connect_error=lambda error: "192.0.2.1 refused the connection.")
        err = io.StringIO()
        env = {k: v for k, v in os.environ.items() if k != "LAUNCHER_PKG"}
        with mock.patch.dict(sys.modules, tv=refused), mock.patch.dict(os.environ, env, clear=True), \
                contextlib.redirect_stderr(err):
            self.assertEqual(ids.main([]), 2)
        self.assertIn("192.0.2.1 refused the connection.", err.getvalue())
        self.assertIn("Nothing was asked of the TV.", err.getvalue())


if __name__ == "__main__":
    unittest.main()

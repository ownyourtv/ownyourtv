"""Our own pages speak as OwnYourTV, say nothing untrue of our app, and the inherited notes say whose they are.

OwnYourTV's launcher is based on CleanYourTV, and this repo says so in fixed places: the front page, FORK.md,
CONTRIBUTING.md and the notices. Everywhere else our pages speak for us. The notes about TV models under examples/ and
docs/devices/ are CleanYourTV's community's, and the ones that name its app say whose app that is. Six rules hold the line:

- upstream's name is on no other page of ours, nor in a text the app shows, except in a link to one of its issues,
  pull requests or discussions;
- upstream's sponsor, trending and contact links are in no file at all;
- sentences that were true of upstream's launcher and are false of ours are on no page of ours, nor in the launcher's
  resource files or the scripts;
- a command on a page of ours names an app by its application id, never by the Java package both launchers share;
- a page of the inherited notes that names upstream's app carries the line that says so;
- a link in those notes never leads to a page of ours where the note means upstream's page of the same name.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import os
import re
import subprocess
import sys
import unittest
from pathlib import Path
from urllib.parse import unquote

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_device_notes_index import EXTERNAL, destinations  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]

OUR_PAGES = re.compile(r"[^/]+\.md|docs/(?!devices/).+\.md|\.github/.+|tools/[^/]+\.md"
                       r"|themes/(?:README|CREATE_A_THEME)\.md")
# What the app shows and what its settings say, and the root's other texts.
RESOURCES = re.compile(r"launcher/(?:.+/)?res/values[^/]*/[^/]+\.xml")
ROOT_TEXTS = re.compile(r"[^/]+\.txt|LICENSE")
SCRIPTS = re.compile(r"tools/[^/]+\.(?:py|sh|ps1)|launcher/[^/]+\.(?:sh|ps1)")
NOTES = re.compile(r"(?:examples|docs/devices)/.+\.md")

# The files that name upstream. The reasons are in the first paragraph above; LICENSE holds its copyright line.
NAMES_UPSTREAM = {"README.md", "FORK.md", "CONTRIBUTING.md", "THIRD_PARTY_NOTICES.md", "LICENSE"}
UPSTREAM = re.compile(r"(?i:cleanyour\.?tv)|Clean Your TV|(?i:gathin)")
# A link to an issue, a pull request or a discussion is a citation. The code's package is a name, not a voice.
CITATION = re.compile(r"https://github\.com/Gathin23/cleanyourtv/(?:issues|pull|discussions)/\d+")
CODE_NAME = re.compile(r"\bcom([./])gathin\1tvhome\b")
# A label the launcher refuses on a card (Cards.RESERVED_EXACT), so the page that lists them has to name it.
SAID_BY_THE_CODE = {"docs/specs/card.md": "`cleanyourtv`"}

# Upstream's own links, in two parts each so that this file does not hold them.
NOWHERE = ["buymea" + "coffee", "product" + "hunt", "trend" + "shift", "its" + "gathin", "x.com/" + "gathint"]
BINARY = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".ttf", ".otf", ".jar"}

FALSE_OF_OURS = ["no network permission", "No prebuilt", "572 KB", "no self-updater", "never goes online",
                 "No network in the launcher"]

PACKAGE = "com.gathin.tvhome"
APP_IDS = ("com.ownyourtv.launcher", "com.ownyourtv.launcher.community", "<id>", "<app id>", "<application id>")
# Names other apps and commands address the launcher by (FORK.md, "Names we kept").
PROTOCOL = re.compile(r"\.(?:category\.DOCK_CARD|card|games|GUARD|action\.[A-Z_]+)")
NAMED = re.compile(r"(?P<before>\S*?)(?<![\w.])com\.gathin\.tvhome(?P<rest>(?:\.\w+)*)(?P<slash>/?)")

NOTE_LINE = ("> From CleanYourTV's community notes (MIT), written for its launcher: where this page names "
             "`com.gathin.tvhome` as an app, it means that launcher, not OwnYourTV.")
NAMES_THE_APP = re.compile(r"com\.gathin\.tvhome(?![.\w])")
OURS_BY_THE_SAME_NAME = {"PROMPT.md", "CONTRIBUTING.md", "AGENTS.md"}
# examples/README.md sends a reader who has a list to our page, which says that lists are best sent upstream.
MEANT_FOR_OURS = {("examples/README.md", "CONTRIBUTING.md")}


def tracked():
    try:
        run = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True)
    except (OSError, subprocess.CalledProcessError):
        raise AssertionError("git cannot list the files of this checkout, so none of these rules was checked")
    names = [name for name in run.stdout.decode("utf-8").split("\0") if name and (ROOT / name).is_file()]
    if not names:
        raise AssertionError("git lists no file here, so none of these rules was checked")
    return names


def text(name):
    return (ROOT / name).read_text(encoding="utf-8")


def upstream_names(page, body):
    """`page:line: the words` for each place a page of ours names upstream."""
    if page in NAMES_UPSTREAM:
        return []
    out = []
    for number, line in enumerate(body.split("\n"), 1):
        rest = CODE_NAME.sub("", CITATION.sub("", line)).replace(SAID_BY_THE_CODE.get(page, "\0"), "")
        out += [f"{page}:{number}: {found}" for found in UPSTREAM.findall(rest)]
    return out


def false_claims(page, body):
    """The false sentences in a page, a resource file or a script, also where a line break splits one."""
    flat = re.sub(r"\s+(?:(?:#|//|\*|rem\b)\s+)?", " ", body).lower()
    return [f"{page}: {phrase!r}" for phrase in FALSE_OF_OURS if phrase.lower() in flat]


def wrong_app_names(page, body):
    """`page:line: the name` where the shared Java package stands for an app, or for a component without one.

    Right is `<an app id>/com.gathin.tvhome.<Class>`, a protocol name, and, in prose, the package or a class of it as
    a code span of its own.
    """
    out, fenced = [], False
    for number, line in enumerate(body.split("\n"), 1):
        if line.lstrip().startswith(("```", "~~~")):
            fenced = not fenced
            continue
        # `the name` alone in backticks is a name, not a command; "/the name" is how a page writes the second half.
        prose = line if fenced else re.sub(r"`/?com\.gathin\.tvhome(?:\.[A-Z]\w*)?`", "", line)
        for match in NAMED.finditer(prose):
            before, rest, slash = match.group("before"), match.group("rest"), match.group("slash")
            if PROTOCOL.fullmatch(rest) and not slash:
                continue
            app = re.split(r"[\s\"'`(=:]", before)[-1]
            if re.fullmatch(r"\.[A-Z]\w*", rest) and not slash and app.endswith("/") and app[:-1] in APP_IDS:
                continue
            out.append(f"{page}:{number}: {match.group(0)}")
    return out


def notes_without_the_line(pages):
    return [page for page, body in pages if NAMES_THE_APP.search(body) and NOTE_LINE not in body.split("\n")]


def links_to_our_namesakes(page, body):
    """The links of a note that open our PROMPT.md, CONTRIBUTING.md or AGENTS.md."""
    out = []
    for target in destinations(body):
        if target.startswith(EXTERNAL):
            continue
        path = os.path.normpath(os.path.join(os.path.dirname(page), unquote(target.split("#")[0]))).replace(os.sep, "/")
        if path in OURS_BY_THE_SAME_NAME and (page, path) not in MEANT_FOR_OURS:
            out.append(f"{page} -> {target}")
    return out


class PublicFaceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.files = tracked()
        cls.ours = [(name, text(name)) for name in cls.files if OUR_PAGES.fullmatch(name)]
        cls.notes = [(name, text(name)) for name in cls.files if NOTES.fullmatch(name)]
        cls.resources = [(name, text(name)) for name in cls.files if RESOURCES.fullmatch(name)]
        cls.root_texts = [(name, text(name)) for name in cls.files if ROOT_TEXTS.fullmatch(name)]
        cls.scripts = [(name, text(name)) for name in cls.files if SCRIPTS.fullmatch(name)]

    def none_in(self, files, check):
        found = [problem for page, body in files for problem in check(page, body)]
        self.assertEqual([], found, "\n".join(found))

    def test_the_pages_are_read(self):
        # Each rule below would pass over a list that came back empty.
        self.assertGreaterEqual(len(self.ours), 34, "far fewer pages of ours were read than there are")
        self.assertGreaterEqual(len(self.notes), 200, "far fewer inherited notes were read than there are")
        self.assertGreaterEqual(sum(1 for _, body in self.notes if NAMES_THE_APP.search(body)), 100)
        self.assertGreaterEqual(len(self.resources), 30, "far fewer resource files were read than there are")
        self.assertGreaterEqual(len(self.scripts), 25, "far fewer scripts were read than there are")
        for files, names in ((self.resources, ("launcher/app/src/main/res/values/config.xml",
                                               "launcher/app/src/main/res/values/strings.xml")),
                             (self.root_texts, ("LICENSE", "LICENSE-SDK.txt")),
                             (self.scripts, ("tools/tv.py", "tools/disable.sh", "tools/disable.ps1",
                                             "launcher/build-and-install.sh", "launcher/build-and-install.ps1"))):
            for name in names:
                self.assertIn(name, dict(files))
        for page in sorted(NAMES_UPSTREAM - {"LICENSE"}) + ["AGENTS.md", "PROMPT.md", "docs/by-hand.md", "themes/README.md",
                                              "docs/install/typed-commands.md", ".github/ISSUE_TEMPLATE/config.yml"]:
            self.assertIn(page, dict(self.ours))

    def test_upstream_is_named_in_its_fixed_places_only(self):
        self.none_in(self.ours + self.root_texts + self.resources, upstream_names)

    def test_the_fixed_places_do_name_it(self):
        for page in sorted(NAMES_UPSTREAM):
            with self.subTest(page=page):
                self.assertTrue(UPSTREAM.search(dict(self.ours + self.root_texts)[page]))

    def test_the_excepted_label_is_one_the_code_refuses(self):
        cards = text("launcher/app/src/main/java/com/gathin/tvhome/Cards.java")
        reserved = cards[cards.index("RESERVED_EXACT"):].split(";", 1)[0]
        for page, label in SAID_BY_THE_CODE.items():
            with self.subTest(page=page):
                self.assertIn('"%s"' % label.strip("`"), reserved)
                self.assertIn(label, dict(self.ours)[page])

    def test_upstream_s_own_links_are_in_no_file(self):
        found = []
        for name in self.files:
            if Path(name).suffix.lower() in BINARY:
                continue
            body = (ROOT / name).read_text(encoding="utf-8", errors="replace").lower()
            found += [f"{name}: {link}" for link in NOWHERE if link in body]
        self.assertEqual([], found, "\n".join(found))

    def test_nothing_false_of_our_app_is_said(self):
        self.none_in(self.ours + self.root_texts + self.resources + self.scripts, false_claims)

    def test_no_page_links_the_download_as_the_install_page(self):
        # ownyourtv.com/tv answers with the APK itself: it is typed into the TV's Downloader. A reader is sent to /install/.
        found = [page for page, body in self.ours if re.search(r"https://ownyourtv\.com/tv\b", body)]
        self.assertEqual([], found)

    def test_a_command_names_the_app_by_its_id(self):
        self.none_in(self.ours, wrong_app_names)

    def test_every_note_that_names_upstream_s_app_says_whose_it_is(self):
        found = notes_without_the_line(self.notes)
        self.assertEqual([], found, f"these pages name {PACKAGE} as an app without the line {NOTE_LINE!r}: {found}")

    def test_no_note_links_our_page_where_it_means_upstream_s(self):
        found = [problem for page, body in self.notes for problem in links_to_our_namesakes(page, body)]
        self.assertEqual([], found, "\n".join(found))


class CheckerTest(unittest.TestCase):
    """The rules on text written here: each one reports what it is for and leaves the rest alone."""

    def test_upstream_s_name(self):
        for line in ("Use CleanYourTV as Home", "see cleanyour.tv/tvs", "by @Gathin23", "in ~/.cleanyourtv/",
                     "https://github.com/Gathin23/cleanyourtv/blob/main/README.md", "The Clean Your TV app"):
            with self.subTest(line=line):
                self.assertTrue(upstream_names("docs/x.md", line))
                self.assertEqual([], upstream_names("FORK.md", line))
        for line in ("([#5](https://github.com/Gathin23/cleanyourtv/issues/5))",
                     "https://github.com/Gathin23/cleanyourtv/discussions/741#discussioncomment-1",
                     "`com.gathin.tvhome.GUARD`", "launcher/app/src/main/java/com/gathin/tvhome/Config.java",
                     "clean your TV with these tools"):
            with self.subTest(line=line):
                self.assertEqual([], upstream_names("docs/x.md", line))
        self.assertEqual([], upstream_names("docs/specs/card.md", "and `cleanyourtv`"))
        self.assertTrue(upstream_names("docs/modules.md", "and `cleanyourtv`"))

    def test_a_false_sentence_is_found_across_a_line_break(self):
        self.assertTrue(false_claims("docs/x.md", "It has no network\n  permission."))
        self.assertTrue(false_claims("docs/x.md", "about 572 KB"))
        self.assertTrue(false_claims("tools/x.sh", "# It never\n# goes online."))
        self.assertTrue(false_claims("res/values/config.xml", "<!-- It never goes\n         online. -->"))
        self.assertEqual([], false_claims("docs/x.md", "no network and no video in the launcher"))

    def test_the_app_in_a_command(self):
        wrong = ("tools/tv.py 'am force-stop com.gathin.tvhome'", "`pm uninstall com.gathin.tvhome`",
                 "set Home to com.gathin.tvhome/.MainActivity", "`com.gathin.tvhome/com.gathin.tvhome.MainActivity`",
                 "`am start -n com.gathin.tvhome.MainActivity`", "/sdcard/Android/data/com.gathin.tvhome/files/",
                 "com.example.app/com.gathin.tvhome.MainActivity")
        right = ("tools/tv.py 'am start -n com.ownyourtv.launcher.community/com.gathin.tvhome.MainActivity'",
                 "am broadcast -a com.gathin.tvhome.GUARD -n com.ownyourtv.launcher/com.gathin.tvhome.GuardConfig",
                 "`cmd package set-home-activity --user 0 <id>/com.gathin.tvhome.MainActivity`",
                 "the Java package `com.gathin.tvhome`", "the id, then `/com.gathin.tvhome.MainActivity`",
                 "append `:com.ownyourtv.launcher.community/com.gathin.tvhome.HomeKeyService`",
                 '<category android:name="com.gathin.tvhome.category.DOCK_CARD" />',
                 "launcher/app/src/main/java/com/gathin/tvhome/Config.java")
        for line in wrong:
            with self.subTest(line=line):
                self.assertTrue(wrong_app_names("docs/x.md", line))
        for line in right:
            with self.subTest(line=line):
                self.assertEqual([], wrong_app_names("docs/x.md", line))
        # In a block the bare name is what a reader pastes, backticks or not.
        self.assertTrue(wrong_app_names("docs/x.md", "```bash\nam force-stop com.gathin.tvhome\n```"))

    def test_the_line_of_the_inherited_notes(self):
        self.assertEqual(["a.md"], notes_without_the_line([("a.md", "# TV\n`pm path com.gathin.tvhome`")]))
        self.assertEqual([], notes_without_the_line([("a.md", f"# TV\n\n{NOTE_LINE}\n\n`pm path com.gathin.tvhome`"),
                                                     ("b.md", "`com.gathin.tvhome.MainActivity`")]))

    def test_a_link_to_a_namesake(self):
        self.assertTrue(links_to_our_namesakes("docs/devices/x.md", "[rules](../../CONTRIBUTING.md#a)"))
        self.assertTrue(links_to_our_namesakes("examples/x/README.md", "[the prompt](../../PROMPT.md)"))
        self.assertTrue(links_to_our_namesakes("examples/README.md", "[agents](../AGENTS.md)"))
        self.assertEqual([], links_to_our_namesakes("examples/README.md", "[ours](../CONTRIBUTING.md)"))
        self.assertEqual([], links_to_our_namesakes(
            "examples/x/README.md", "[up](https://github.com/Gathin23/cleanyourtv/blob/main/PROMPT.md) [x](PROMPT.md)"))


if __name__ == "__main__":
    unittest.main()

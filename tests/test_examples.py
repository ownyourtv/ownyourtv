"""Checks every TV list in examples/ and the table that indexes them.

Each folder's tv.json holds its row of the table in examples/README.md. Upstream wrote that table with a script
that is not in this repo, so the reading of a tv.json is here, and the table in the page is held to what the
files say: a list that is added or changed takes its row with it.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
import json
import re
import tempfile
from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
EXAMPLES = ROOT / "examples"
KEYS = ("tv", "os", "brand", "notes")
OPTIONAL = ("readme_os",)
# A Markdown link's destination, to check that the ones in a cell lead somewhere.
LINK = re.compile(r"\]\(([^)\s]+)\)")
PACKAGE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")
# A line that is only a commented-out package, with or without a note after it: how a list keeps one
# ("# com.google.android.videos   # firmware re-enables it on every boot"). Prose that merely starts
# with a package name ("# com.x also answers HOME") is not one.
COMMENTED_OUT = re.compile(r"^\s*#\s*([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)\s*(?:#.*)?$")


class Problem(Exception):
    """A tv.json the table cannot be read from; the message says which and why."""


def folders(examples=EXAMPLES):
    return sorted(p for p in examples.iterdir() if p.is_dir())


def check_cell(where, key, value):
    if not isinstance(value, str) or not value.strip():
        return [f"{where}: \"{key}\" must be a non-empty string"]
    out = []
    if value != value.strip() or "\n" in value:
        out.append(f"{where}: \"{key}\" must be one line with no space at either end")
    if re.search(r"(?<!\\)\|", value):
        out.append(f"{where}: \"{key}\" has a | that would split the table cell; write \\| instead")
    return out


def load(root):
    """[(folder name, tv.json dict)] for every folder in examples/; raises Problem listing every bad file."""
    problems, entries = [], []
    for folder in folders(root / "examples"):
        where = f"examples/{folder.name}/tv.json"
        path = folder / "tv.json"
        if not path.is_file():
            what = "is missing" if not path.exists() else "is not a file"
            problems.append(f"{where} {what}: it holds the folder's row in examples/README.md")
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except OSError as e:
            problems.append(f"{where}: cannot read ({e.strerror or e})")
            continue
        except ValueError as e:
            problems.append(f"{where}: not valid JSON ({e})")
            continue
        if not isinstance(data, dict):
            problems.append(f"{where}: must be a JSON object")
            continue
        unknown = sorted(set(data) - set(KEYS) - set(OPTIONAL))
        if unknown:
            problems.append(f"{where}: unknown key(s) {unknown}; the keys are {list(KEYS + OPTIONAL)}")
        for key in KEYS:
            problems += check_cell(where, key, data.get(key))
        if "readme_os" in data:
            problems += check_cell(where, "readme_os", data["readme_os"])
        for key in ("tv", "notes"):
            value = data.get(key)
            # A value that is not a string has no link to read, and check_cell has already said it is wrong.
            for target in LINK.findall(value if isinstance(value, str) else ""):
                if re.match(r"^(https?:|mailto:|#)", target):
                    continue
                if not (root / "examples" / target.split("#")[0]).exists():
                    problems.append(f"{where}: the link {target} in \"{key}\" leads nowhere "
                                    f"(links are relative to examples/)")
        entries.append((folder.name, data))
    if problems:
        raise Problem("\n".join(problems))
    return entries


def index_rows(entries):
    """The table's rows: alphabetical by TV, case ignored; the folder name breaks a tie."""
    return [f"| `{name}/` | {data['tv']} | {data['os']} | {data['notes']} |"
            for name, data in sorted(entries, key=lambda e: (e[1]["tv"].casefold(), e[0]))]


def list_files(examples):
    """Every list under examples: each folder's debloat.txt and a second list beside it, such as
    google-chromecast-gtv-4k/debloat-keep-cast.txt, which tools/disable.sh applies the same way."""
    return sorted(examples.glob("*/debloat*.txt"))


def commented_out_but_listed(lines):
    """(line number, package) for each package commented out below the first package line that an
    active line still names.

    tools/disable.sh strips everything from the first `#`, so the active line wins: the package is
    disabled whatever the commented-out entry says about keeping it (examples/tcl-43p615 disabled
    YouTube while noting that the owner keeps it). A header may repeat active entries on purpose, as a
    record of what was applied (examples/amazon-fire-tv-stick-4k-2023), so lines above the first
    package line are left out.
    """
    active = set()
    first = None
    for n, line in enumerate(lines, 1):
        body = line.split("#", 1)[0].strip()
        if body:
            active.add(body)
            first = first or n
    if first is None:
        return []
    found = []
    for n, line in enumerate(lines[first:], first + 1):
        match = COMMENTED_OUT.match(line)
        if match and match.group(1) in active:
            found.append((n, match.group(1)))
    return found


def format_problems(examples):
    """`list: what` for every way a list under examples breaks the list format, debloat.txt and a
    second list beside it alike."""
    out = []
    for path in list_files(examples):
        own = path.relative_to(examples).as_posix()
        lines = path.read_text(encoding="utf-8").split("\n")
        if not lines[0].startswith("#"):
            out.append(f"{own}: first line should be a comment naming the TV, Android version and build")
        packages = []
        for n, line in enumerate(lines, 1):
            body = line.split("#", 1)[0].strip()
            if not body:
                continue
            if not PACKAGE.search(body):
                out.append(f"{own}: line {n}: not a package name: {line!r}")
                continue
            packages.append(body)
        if not packages:
            out.append(f"{own}: no packages: notes without a list belong in docs/devices/")
        dupes = sorted({p for p in packages if packages.count(p) > 1})
        if dupes:
            out.append(f"{own}: listed twice: {dupes}")
        kept = [f"line {n}: {p}" for n, p in commented_out_but_listed(lines)]
        if kept:
            out.append(f"{own}: commented out to keep it, but an active line still disables it: {kept}")
    return out


def table_rows(path, header_prefix):
    """Rows of the first markdown table whose header starts with header_prefix."""
    lines = path.read_text(encoding="utf-8").split("\n")
    start = next(i for i, l in enumerate(lines) if l.startswith(header_prefix))
    rows = []
    for line in lines[start + 2:]:
        if not line.startswith("|"):
            break
        rows.append(line)
    return rows


class ExampleListsTest(unittest.TestCase):
    def test_every_folder_has_a_list(self):
        for folder in folders():
            with self.subTest(folder=folder.name):
                self.assertTrue((folder / "debloat.txt").is_file(), "no debloat.txt")

    def test_list_format(self):
        problems = format_problems(EXAMPLES)
        self.assertEqual([], problems, "\n".join(problems))

    def test_every_folder_has_a_valid_tv_json(self):
        try:
            load(ROOT)
        except Problem as e:
            self.fail(str(e))

    def test_the_table_has_one_row_per_list_and_says_what_the_files_say(self):
        # README.md has no TV table of its own: it points at examples/README.md.
        self.assertIn("(examples/README.md)", (ROOT / "README.md").read_text(encoding="utf-8"))
        page = table_rows(EXAMPLES / "README.md", "| Folder |")
        self.assertEqual(len(folders()), len(page), "examples/README.md has not one row per folder")
        for want, have in zip(index_rows(load(ROOT)), page):
            self.assertEqual(want, have, "a row of examples/README.md is not what the folder's tv.json says, "
                                         "or the rows are not in alphabetical order")


class TvJsonReaderTest(unittest.TestCase):
    """load() on one folder written here: what it refuses, by name, and what it takes."""

    def tree(self, data):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        folder = Path(tmp.name) / "examples" / "x-1"
        folder.mkdir(parents=True)
        (folder / "debloat.txt").write_text("# X\ncom.a.b\n", encoding="utf-8")
        if data is not None:
            (folder / "tv.json").write_text(json.dumps(data), encoding="utf-8")
        return Path(tmp.name)

    def tv(self, **more):
        return dict({"tv": "X", "os": "Android TV 11", "brand": "X", "notes": "A note"}, **more)

    def test_a_bad_tv_json_is_refused_with_its_path(self):
        cases = [(None, "tv.json is missing"),
                 ({"tv": "X", "os": "Android 9", "brand": "X"}, '"notes" must be'),
                 (self.tv(colour="red"), "unknown key"),
                 (self.tv(notes="a | b"), "split the table cell"),
                 (self.tv(tv="X\n"), "one line"),
                 (self.tv(notes="[note](../docs/devices/none.md)"), "leads nowhere"),
                 (self.tv(notes=["a", "b"]), '"notes" must be'),
                 (self.tv(tv=["X"]), '"tv" must be')]
        for data, message in cases:
            with self.subTest(message=message):
                with self.assertRaises(Problem) as caught:
                    load(self.tree(data))
                self.assertIn("examples/x-1/tv.json", str(caught.exception))
                self.assertIn(message, str(caught.exception))

    def test_an_escaped_pipe_and_a_working_link_are_fine(self):
        root = self.tree(self.tv(notes="a \\| b, [list](x-1/debloat.txt), [web](https://x.y)"))
        self.assertEqual(1, len(load(root)))

    def test_rows_sort_by_tv_whatever_the_case(self):
        rows = index_rows([("z", self.tv(tv="zulu")), ("b", self.tv(tv="Beta")), ("a", self.tv(tv="Alpha"))])
        self.assertEqual(["Alpha", "Beta", "zulu"], [r.split(" | ")[1] for r in rows])


class CommentedOutReaderTest(unittest.TestCase):
    def test_a_kept_entry_that_is_still_active_is_reported(self):
        lines = ["# TV", "com.a.b      # app", "com.c.d",
                 "# com.a.b    # came back enabled; the owner keeps it"]
        self.assertEqual(commented_out_but_listed(lines), [(4, "com.a.b")])

    def test_a_kept_entry_that_is_not_active_is_fine(self):
        lines = ["# TV", "com.c.d", "# com.a.b    # firmware re-enables it on every boot"]
        self.assertEqual(commented_out_but_listed(lines), [])

    def test_a_header_record_of_active_entries_is_fine(self):
        lines = ["# TV", "# Applied on this unit:", "# com.a.b", "", "com.a.b"]
        self.assertEqual(commented_out_but_listed(lines), [])

    def test_prose_that_starts_with_a_package_name_is_not_an_entry(self):
        lines = ["# TV", "com.a.b", "# com.a.b also answers HOME, so it goes last"]
        self.assertEqual(commented_out_but_listed(lines), [])


if __name__ == "__main__":
    unittest.main()

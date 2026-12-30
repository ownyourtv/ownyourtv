"""docs/workflows/theme.md is the recipe a theme author is sent to (AGENTS.md's workflow list).

Its push step once gave `tools/theme.sh themes/<name>` without the
`TV_HOST` every other page passes, and the script stops before it reaches the TV:

    tools/theme.sh: line 21: TV_HOST: set TV_HOST to the TV IP address, e.g. TV_HOST=192.168.1.50
    tools/theme.sh themes/aurora

These tests read the requirement out of what enforces it, `tools/theme.sh`, and not out of a copy pasted
here, so an assertion about the recipe can only pass while the script really enforces what it asks for.

OwnYourTV: no page states how many themes there are, so the recipe has no step that bumps a count, and the
tests of that step are gone.
"""
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PAGE = ROOT / "docs/workflows/theme.md"
THEME_SH = ROOT / "tools/theme.sh"


def steps(text):
    """[(number, text)] for the numbered steps of a recipe, wrapped continuation lines joined in."""
    found = []
    for line in text.split("\n"):
        m = re.match(r"^(\d+)\.\s+(.*)$", line)
        if m:
            found.append([int(m.group(1)), m.group(2)])
        elif found and line.startswith("   ") and line.strip():
            found[-1][1] = found[-1][1] + " " + line.strip()
    return [(number, body) for number, body in found]


def steps_naming(text, needle):
    """The numbered steps whose text names `needle`."""
    return [body for _, body in steps(text) if needle in body]


class RecipeTest(unittest.TestCase):
    def setUp(self):
        self.text = PAGE.read_text(encoding="utf-8")

    def test_the_recipe_has_steps(self):
        self.assertGreaterEqual(len(steps(self.text)), 5, "docs/workflows/theme.md lost its numbered steps")

    def test_the_push_step_passes_the_tv_host(self):
        push = steps_naming(self.text, "tools/theme.sh")
        self.assertEqual(len(push), 1, f"expected one step pushing the theme, found {len(push)}")
        self.assertIn("TV_HOST", push[0],
                      "the push step runs tools/theme.sh without TV_HOST, which the script requires:\n"
                      "tools/theme.sh: line 21: TV_HOST: set TV_HOST to the TV IP address, e.g.\n"
                      "TV_HOST=192.168.1.50 tools/theme.sh themes/aurora")


class CheckerTest(unittest.TestCase):
    """The requirements the recipe is held to are the ones the checker and the script still enforce."""

    def test_theme_sh_still_requires_a_host(self):
        text = THEME_SH.read_text(encoding="utf-8")
        self.assertIn("${TV_HOST:?", text,
                      "tools/theme.sh no longer requires TV_HOST, so the push step need not name it")


class StepReaderTest(unittest.TestCase):
    def test_a_wrapped_step_is_read_as_one_step(self):
        text = "1. Push it\n   with TV_HOST.\n2. Add a row.\n"
        self.assertEqual(steps(text), [(1, "Push it with TV_HOST."), (2, "Add a row.")])

    def test_a_mention_outside_the_steps_is_not_a_step(self):
        text = "An intro that names tools/theme.sh.\n\n1. Create a folder.\n"
        self.assertEqual(steps_naming(text, "tools/theme.sh"), [])

    def test_a_step_names_only_what_it_carries(self):
        text = "1. Push with TV_HOST and tools/theme.sh.\n2. Bump the count.\n"
        self.assertEqual(len(steps_naming(text, "tools/theme.sh")), 1)
        self.assertEqual(steps_naming(text, "ship in"), [])


if __name__ == "__main__":
    unittest.main()

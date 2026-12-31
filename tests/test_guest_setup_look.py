"""The launcher's own dialog look, read as resource files: "Set up as Home" (HomeSetupActivity, D.b step 2) and the
clean-up's offer in it (D.b step 3). They are centred dialogs over the dimmed screen behind them, in the look the
user chose for the guest dialogs on 21 Nov 2026 (the ad SDK's own dialogs are held by the SDK's repository; the
launcher keeps its own copy of the look, oytv_launcher_dialog_*).
What the code and the user's decisions rely on, and what this holds:

  * the window is translucent, its background is the dim (no blur), and the activity asks for no orientation,
    which a translucent activity cannot do on Android 8.0 without crashing;
  * the card is at most the screen less a 24dp margin above and below: it wraps its content, and the scroll area
    around the offer's text and rows is its only weighted part, so it alone gives up height when they do not fit;
  * the type sizes of the mock: title 26sp, buttons 16sp; cards no wider than the screen less the margins;
  * "All set" with every missing permission named fits whole, since it has no row to scroll with.

It proves what is declared, not what is drawn: the box check photographs the real dialogs.

Run from the repository root: python3 -m unittest discover -s tests -v
"""
from pathlib import Path
import json
import math
import re
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
APP_RES = ROOT / "launcher/app/src/main/res"
MANIFEST = ROOT / "launcher/app/src/main/AndroidManifest.xml"
HOME_SETUP = APP_RES / "layout/oytv_activity_home_setup.xml"
CLEANUP_ROW = APP_RES / "layout/oytv_cleanup_row.xml"
HOME_SETUP_JAVA = ROOT / "launcher/app/src/main/java/com/ownyourtv/launcher/HomeSetupActivity.java"
CLEANUP_ASSET = ROOT / "launcher/setup/src/main/assets/oytv-cleanup.json"
VALUES = (APP_RES / "values/ownyourtv.xml",)
ANDROID = "{http://schemas.android.com/apk/res/android}"
# The launcher's own dialogs, in the launcher's copy of the look.
LAUNCHER_THEME = "oytv_launcher_dialog_theme"
LAUNCHER_ACTIVITIES = ("com.ownyourtv.launcher.HomeSetupActivity",)

SCREEN_WIDTH_DP = 960       # a TV's screen in dp, at 1080p and at 720p alike
MARGIN_DP = 24              # the user's: the card is at most the screen less this above and below
SCREEN_HEIGHT_DP = 540
LINE_HEIGHT = 1.33          # a text line's height over its text size, font padding included
EM = 0.55                   # an average letter's width over the text size: errs wide
LARGEST_SCALE = 1.3         # the TV's largest system font size


def values():
    """The app's ownyourtv.xml as {kind: {name: value}}, with each style as (parent, {attribute: value})."""
    out = {"style": {}, "dimen": {}, "string": {}, "color": {}}
    for item in (item for path in VALUES for item in ET.parse(path).getroot()):
        if item.tag == "style":
            items = {i.attrib["name"].replace("android:", ""): (i.text or "").strip() for i in item}
            out["style"][item.attrib["name"]] = (item.get("parent"), items)
        elif item.tag in out:
            out[item.tag][item.attrib["name"]] = (item.text or "").strip()
    return out


class Resources:
    def __init__(self):
        self.known = values()

    def attribute(self, view, name):
        """A view's attribute, from the view itself or else its style and the style's parents; None when unset."""
        value = view.get(ANDROID + name)
        if value is not None:
            return value
        style = (view.get("style") or "").replace("@style/", "")
        while style and style in self.known["style"]:
            parent, items = self.known["style"][style]
            if name in items:
                return items[name]
            style = parent
        return None

    def size(self, value, unit):
        while value.startswith("@dimen/"):
            value = self.known["dimen"][value[len("@dimen/"):]]
        match = re.fullmatch(r"(-?\d+(?:\.\d+)?)" + unit, value)
        if not match:
            raise AssertionError("not a %s size: %s" % (unit, value))
        return float(match.group(1))

    def dp(self, value):
        return self.size(value, "dp")

    def sp(self, view):
        return self.size(self.attribute(view, "textSize"), "sp")


def by_id(root, name):
    for view in root.iter():
        if (view.get(ANDROID + "id") or "").endswith("/" + name):
            return view
    raise AssertionError("no view " + name)


def ancestors(root, target):
    """The views from the root down to ``target``'s parent."""
    def walk(view, path):
        if view is target:
            return path
        for child in view:
            found = walk(child, path + [view])
            if found is not None:
                return found
        return None
    path = walk(root, [])
    if path is None:
        raise AssertionError("not in the layout")
    return path


class GuestDialogLookTest(unittest.TestCase):
    def setUp(self):
        self.res = Resources()
        self.home_setup = ET.parse(HOME_SETUP).getroot()

    def test_the_dialogs_are_translucent_and_ask_for_no_orientation(self):
        activities = {a.get(ANDROID + "name"): a for a in ET.parse(MANIFEST).getroot().iter("activity")}
        for name in LAUNCHER_ACTIVITIES:
            with self.subTest(activity=name):
                self.assertEqual("@style/" + LAUNCHER_THEME, activities[name].get(ANDROID + "theme"))
                self.assertEqual("false", activities[name].get(ANDROID + "exported"))
                self.assertEqual("true", activities[name].get(ANDROID + "excludeFromRecents"))
                self.assertIsNone(activities[name].get(ANDROID + "screenOrientation"),
                                  "a translucent activity that asks for an orientation crashes on Android 8.0")
        parent, items = self.res.known["style"][LAUNCHER_THEME]
        self.assertEqual("true", items.get("windowIsTranslucent"))
        self.assertEqual("@color/oytv_launcher_dialog_dim", items.get("windowBackground"))
        self.assertEqual("#A803060C", self.res.known["color"]["oytv_launcher_dialog_dim"], "rgba(3,6,12,0.66)")
        self.assertNotIn("windowBlurBehindEnabled", items, "no blur on 1 GB TVs")
        self.assertNotIn("screenOrientation", items)

    def test_the_card_is_at_most_the_screen_less_its_margins(self):
        # Merged into the window's content frame, which fills the screen.
        self.assertEqual("merge", self.home_setup.tag)
        view = by_id(self.home_setup, "oytv_home_setup_card")
        self.assertEqual("wrap_content", self.res.attribute(view, "layout_height"))
        self.assertEqual("center", self.res.attribute(view, "layout_gravity"))
        for side in ("layout_marginTop", "layout_marginBottom"):
            self.assertEqual(MARGIN_DP, self.res.dp(self.res.attribute(view, side)))
        self.assertEqual("@style/oytv_launcher_dialog_card", view.get("style"))
        for name in ("oytv_launcher_dialog_width", "oytv_launcher_dialog_width_code"):
            with self.subTest(width=name):
                self.assertLessEqual(self.res.dp(self.res.known["dimen"][name]), SCREEN_WIDTH_DP - 2 * MARGIN_DP)

    def test_the_type_sizes_are_the_mocks(self):
        self.assertEqual(26, self.res.size(self.res.known["dimen"]["oytv_launcher_dialog_title_size"], "sp"))
        for name in ("oytv_home_setup_action", "oytv_home_setup_dismiss"):
            with self.subTest(button=name):
                self.assertEqual(16, self.res.sp(by_id(self.home_setup, name)))

    def test_the_buttons_sit_side_by_side_the_one_that_changes_nothing_first(self):
        names = ["oytv_home_setup_dismiss", "oytv_home_setup_action"]
        parent = by_id(self.home_setup, "oytv_home_setup_choices")
        self.assertEqual("horizontal", self.res.attribute(parent, "orientation"))
        self.assertEqual("@style/oytv_launcher_dialog_choices", parent.get("style"))
        ids = [(c.get(ANDROID + "id") or "").split("/")[-1] for c in parent]
        self.assertEqual(names, [i for i in ids if i in names])

    def cleanup_parts(self, scale, model):
        """The clean-up's offer (D.b step 3, boards 10e and 10f) for ``model`` at the font ``scale``, on the wide card
        (640dp) HomeSetupPage gives it: its fixed part (the card's padding, the title and the buttons), what scrolls
        above the rows (the text with the list's size, the rows' label, the rows' margin), and the rows' heights."""
        strings = self.res.known["string"]
        row = ET.parse(CLEANUP_ROW).getroot()

        def height(view, words, width):
            size = self.res.sp(view) * scale
            lines = max(1, math.ceil(len(words) * size * EM / width))
            extra = self.res.size(self.res.attribute(view, "lineSpacingExtra") or "0sp", "sp") * scale
            return lines * (size * LINE_HEIGHT + extra)

        padding = self.res.dp(self.res.known["dimen"]["oytv_launcher_dialog_padding"])
        inner = self.res.dp(self.res.known["dimen"]["oytv_launcher_dialog_width_code"]) - 2 * padding
        title = by_id(self.home_setup, "oytv_home_setup_title")
        text = by_id(self.home_setup, "oytv_home_setup_text")
        label = by_id(self.home_setup, "oytv_home_setup_rows_label")
        scroll = by_id(self.home_setup, "oytv_home_setup_scroll")
        rows_view = by_id(self.home_setup, "oytv_home_setup_rows")
        choices = by_id(self.home_setup, "oytv_home_setup_choices")
        action = by_id(self.home_setup, "oytv_home_setup_action")
        fixed = (2 * padding + height(title, strings["oytv_cleanup_offer_title"], inner)
                 + self.res.dp(self.res.attribute(choices, "layout_marginTop"))
                 + self.res.dp(self.res.attribute(action, "layout_height")))
        offer = strings["oytv_cleanup_offer_text"].replace("%1$s", "%d apps" % len(model["packages"]))
        above = (self.res.dp(self.res.attribute(text, "layout_marginTop")) + height(text, offer, inner)
                 + self.res.dp(self.res.attribute(label, "layout_marginTop"))
                 + height(label, strings["oytv_cleanup_also"], inner)
                 + self.res.dp(rows_view.get(ANDROID + "layout_marginTop")))
        row_width = (inner - self.res.dp(scroll.get(ANDROID + "layout_marginStart"))
                     - self.res.dp(scroll.get(ANDROID + "layout_marginEnd")))
        pads = lambda side: self.res.dp(self.res.attribute(row, "padding" + side))
        box = by_id(row, "oytv_cleanup_row_box")
        words = by_id(row, "oytv_cleanup_row_text")
        text_width = (row_width - pads("Start") - pads("End") - self.res.dp(box.get(ANDROID + "layout_width"))
                      - self.res.dp(box.get(ANDROID + "layout_marginEnd")))
        rows = []
        for group in model["family"]:
            inside = pads("Top") + pads("Bottom") + height(words, group["label"], text_width)
            rows.append(self.res.dp(self.res.attribute(row, "layout_marginTop"))
                        + max(self.res.dp(row.get(ANDROID + "minHeight")), inside))
        return fixed, above, rows

    def test_the_cleanup_offer_scrolls_its_text_and_rows_and_a_whole_row_always_shows(self):
        """The fullest list of the asset (the model with the tallest offer), at the font scales of 1 and 1.3: when the
        offer does not fit, the scroll view around its text, label and rows, the card's only weighted part, gives up
        the height; the title and the buttons stay outside it, and at least one whole row (with its ring) still
        shows when the focus is on it."""
        models = json.loads(CLEANUP_ASSET.read_text(encoding="utf-8"))["models"]
        self.assertTrue(models)
        room = SCREEN_HEIGHT_DP - 2 * MARGIN_DP
        for scale in (1.0, LARGEST_SCALE):
            fullest = max(models, key=lambda m: self.cleanup_parts(scale, m)[1]
                          + sum(self.cleanup_parts(scale, m)[2]))
            fixed, above, rows = self.cleanup_parts(scale, fullest)
            with self.subTest(scale=scale, model=fullest["folder"]):
                self.assertTrue(rows, "the fullest list has rows")
                self.assertGreaterEqual(room - fixed, max(rows), "a whole row shows: %.1f dp for the scroll area"
                                        % (room - fixed))
        card = by_id(self.home_setup, "oytv_home_setup_card")
        scroll = by_id(self.home_setup, "oytv_home_setup_scroll")
        self.assertEqual("ScrollView", scroll.tag)
        self.assertEqual([scroll], [child for child in card if child.get(ANDROID + "layout_weight")])
        self.assertEqual("wrap_content", scroll.get(ANDROID + "layout_height"))
        self.assertEqual([by_id(self.home_setup, "oytv_home_setup_scrolled")], list(scroll))
        scrolls = lambda view: [a.tag for a in ancestors(self.home_setup, view)].count("ScrollView")
        for name in ("oytv_home_setup_title", "oytv_home_setup_action", "oytv_home_setup_dismiss"):
            with self.subTest(view=name):
                self.assertEqual(0, scrolls(by_id(self.home_setup, name)))
        for name in ("oytv_home_setup_text", "oytv_home_setup_rows_label", "oytv_home_setup_rows"):
            with self.subTest(view=name):
                self.assertEqual(1, scrolls(by_id(self.home_setup, name)))
        row = ET.parse(CLEANUP_ROW).getroot()
        self.assertEqual("@style/oytv_launcher_dialog_row", row.get("style"),
                         "the level dialog's row look and focus ring")
        self.assertEqual(16, self.res.sp(by_id(row, "oytv_cleanup_row_text")))
        java = HOME_SETUP_JAVA.read_text(encoding="utf-8")
        self.assertIn("scroll = findViewById(R.id.oytv_home_setup_scroll);\n"
                      "        // ScrollView makes itself focusable; only the rows take focus.\n"
                      "        scroll.setFocusable(false);", java)

    def test_all_set_with_every_missing_permission_named_fits_without_scrolling(self):
        """HomeSetupPage's "All set" after a clean-up, all three permissions missing, on the wide card: no view but
        the buttons takes the focus there, so nothing could be scrolled into view and all of it has to fit, at the
        font scales of 1 and 1.3. LINE_HEIGHT and EM err too wide for that: here a line is 1.2 of its size and a
        letter 0.48 of it. Measured with Roboto, these texts need 1.17 (a little more once per text) and 0.45 to
        0.47."""
        line_height, em = 1.2, 0.48
        strings = self.res.known["string"]
        java = HOME_SETUP_JAVA.read_text(encoding="utf-8")
        # What HomeSetupActivity.line draws in code: 18sp with 3sp more between lines, 8dp above, an 18dp dot.
        self.assertIn("rowParams.topMargin = dp(8);", java)
        self.assertIn("words.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);", java)
        self.assertIn("words.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 3,", java)
        padding = self.res.dp(self.res.known["dimen"]["oytv_launcher_dialog_padding"])
        inner = self.res.dp(self.res.known["dimen"]["oytv_launcher_dialog_width_code"]) - 2 * padding
        view = lambda name: by_id(self.home_setup, name)
        missing = [strings[name] for name in strings if name.startswith("oytv_home_setup_missing_")]
        self.assertEqual(3, len(missing))

        def height(size, extra, words, width, scale):
            lines = sum(max(1, math.ceil(len(part) * size * scale * em / width)) for part in words.split("\\n"))
            return lines * (size * line_height + extra) * scale

        def message(name, words, scale):
            return (self.res.dp(self.res.attribute(view(name), "layout_marginTop"))
                    + height(self.res.sp(view(name)), self.res.size(self.res.attribute(view(name), "lineSpacingExtra"),
                                                                    "sp"), words, inner, scale))

        done = strings["oytv_cleanup_done_text"].replace(
            "%1$s", "13 apps were switched off. 2 could not be switched off; they stay on.")
        for scale in (1.0, LARGEST_SCALE):
            whole = (2 * padding + height(self.res.sp(view("oytv_home_setup_title")), 0,
                                          strings["oytv_home_setup_done_title"], inner, scale)
                     + message("oytv_home_setup_text", done, scale)
                     + message("oytv_home_setup_rows_label", strings["oytv_home_setup_missing"], scale)
                     + self.res.dp(view("oytv_home_setup_lines").get(ANDROID + "layout_marginTop"))
                     + sum(8 + height(18, 3, words, inner - 18, scale) for words in missing)
                     + self.res.dp(self.res.attribute(view("oytv_home_setup_choices"), "layout_marginTop"))
                     + self.res.dp(self.res.attribute(view("oytv_home_setup_action"), "layout_height")))
            with self.subTest(scale=scale):
                self.assertLessEqual(whole, SCREEN_HEIGHT_DP - 2 * MARGIN_DP)

    def test_every_string_of_the_guest_pages_is_not_translatable(self):
        for item in (item for path in VALUES for item in ET.parse(path).getroot()):
            name = item.get("name", "")
            if item.tag in ("string", "plurals") and name.startswith(("oytv_home_setup_", "oytv_cleanup_")):
                with self.subTest(string=name):
                    self.assertEqual("false", item.get("translatable"))


if __name__ == "__main__":
    unittest.main()

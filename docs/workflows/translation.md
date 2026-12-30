# Workflow: Add or fix a launcher translation

**When to use this:** a new launcher language, or strings missing from existing ones.

1. Create `launcher/app/src/main/res/values-<qualifier>/strings.xml` and translate every string in
   `launcher/app/src/main/res/values/strings.xml`, skipping the ones marked `translatable="false"`. Keep
   placeholders (`%1$s`, `%d`) and XML escapes intact. The folder suffix is the qualifier Android reads:
   `de` for a language, `zh-rCN` for a language with a region, or the BCP-47 form the tree also uses,
   `b+sr+Latn`, for a language with a script (`values-sr-Latn` is not a folder it reads).
2. A language may also need one of the other files `values/` carries. Add it only when `values/` has the
   same file, and only the names that file defines: `tests/test_translation_recipe_files.py` holds both.
   - `bools.xml`: `date_single_line` false when the language's weekday and month names do not fit on one
     line (`values-de`, `values-es`, `values-b+es+419`, `values-ast`, `values-pt`, `values-ru` and
     `values-uk` set it), and `rtl_app_grid`/`rtl_menu_bar` true for a right-to-left language
     (`values-iw`).
   - `fonts.xml`: point `font_body`, `font_regular` and the other `font_*` at the system families when the
     bundled Outfit has no glyphs for the language's letters (`values-vi`, [#833](https://github.com/Gathin23/cleanyourtv/issues/833)).
3. Add the locale to `launcher/app/src/main/res/xml/locales_config.xml`, in the tag form: a language
   folder that is not registered there cannot be chosen for the launcher alone on Android 13+.
4. Add the language to the Languages list in `docs/launcher.md`, in the name that list uses, and the same
   name to the `NAMES` table in `tests/test_locales_registered.py`. That table is the only map from the
   qualifier Android reads (`sr-Latn`) to the English name the page uses ("Serbian (Latin)"), so
   `test_the_name_table_covers_every_folder` stays red until both are there: "a language has no English name
   in this test's table". Step 3's `locales_config.xml` entry does not satisfy it.
5. To fix a missing string in existing locales, add it to every `values-*` folder you can, in the same order as
   the default `strings.xml`. A missing string falls back to English (`launcher/app/lint.xml`), but a new switch
   needs its strings in every locale.
6. Moving hard-coded text into resources is welcome; do not bundle unrelated build changes with it.
7. Right-to-left languages mirror the layout like Hebrew; `tests/test_hebrew_resources.py` checks that
   `layout-iw` keeps every view.
8. Build the launcher, set the TV's language and attach a screenshot. On Android 13 and later the launcher's
   language can be set alone: `tools/tv.py 'cmd locale set-app-locales com.ownyourtv.launcher.community --locales <tag>'`.
   That is the id of a community build, which an ordinary build of this repository is; the official app is
   `com.ownyourtv.launcher`.

Then run the tests: `python3 -m unittest discover -s tests -v`.

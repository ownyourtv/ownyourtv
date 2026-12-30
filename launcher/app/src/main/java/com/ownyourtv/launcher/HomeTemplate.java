package com.ownyourtv.launcher;

import android.content.SharedPreferences;

/**
 * The Home template the viewer picks in Launcher settings ("Home layout"). {@link #CLEAN} is upstream's home with
 * the 16:9 sponsored tile beside the dock title; {@link #RICH} puts a 4:1 sponsored banner and the "Your applications"
 * heading across the band above the dock, and draws its own layout from its own choices (see {@link #apply} and
 * {@link RichChoices}).
 *
 * <p>Stored as a string under {@link #KEY} in the launcher's settings preferences (upstream's
 * {@code Config.SETTINGS_NAME}); unset or unknown reads as Clean. It is the viewer's choice, not a theme key, so
 * neither "Follow theme" nor a theme push clears it.
 */
public enum HomeTemplate {
    CLEAN("clean"),
    RICH("rich");

    /** The preference key. */
    public static final String KEY = "oytv_home_template";

    private final String value;

    HomeTemplate(String value) {
        this.value = value;
    }

    /** The stored value. */
    public String value() {
        return value;
    }

    /** The template stored as {@code value}; Clean for null or anything unknown. */
    public static HomeTemplate parse(String value) {
        for (HomeTemplate template : values()) {
            if (template.value.equals(value)) return template;
        }
        return CLEAN;
    }

    /** The template saved in the launcher's settings preferences. */
    public static HomeTemplate read(SharedPreferences settings) {
        return parse(settings.getString(KEY, null));
    }

    /**
     * The Home layout to draw, given the one the theme and Clean's on-TV choices ask for, and Rich's own choices
     * ({@link RichChoices}). Clean leaves it as it is and ignores Rich's choices. Rich takes its own apps per row and
     * rows below the dock, a dock row, no single row, no app library, no cinematic shelf, and no race or game-day
     * panel under the clock, so the band above the dock holds only the banner and the "Your applications" heading
     * or, while there is no banner, the dock title (the focused app's big name) above the heading: that title is
     * always on in Rich, even for a theme that turns it off, and HomeAdHost hides it while the banner shows. Whether
     * names show under the tiles stays as chosen. Clean's saved choices are never changed: they apply again once
     * Clean is back.
     *
     * @param richColumns   Rich's apps per row ({@link RichChoices#columns})
     * @param richRowsBelow Rich's rows below the dock ({@link RichChoices#rowsBelow})
     */
    public Layout apply(Layout chosen, int richColumns, int richRowsBelow) {
        if (this != RICH) return chosen;
        return new Layout(richColumns, richRowsBelow, true, false, false, true, chosen.alwaysShowNames, false, false);
    }

    /** The Home layout settings a template can force, as upstream's Config reads them. */
    public static final class Layout {
        public final int columns;
        public final int rowsBelowDock;
        public final boolean dockRow;
        public final boolean singleRow;
        public final boolean appLibrary;
        public final boolean dockTitle;
        public final boolean alwaysShowNames;
        public final boolean cinematicHome;
        /** Whether the race-weekend / game-day panel under the clock may show (race_calendar, game_day). */
        public final boolean racePanel;

        public Layout(int columns, int rowsBelowDock, boolean dockRow, boolean singleRow, boolean appLibrary,
                      boolean dockTitle, boolean alwaysShowNames, boolean cinematicHome, boolean racePanel) {
            this.columns = columns;
            this.rowsBelowDock = rowsBelowDock;
            this.dockRow = dockRow;
            this.singleRow = singleRow;
            this.appLibrary = appLibrary;
            this.dockTitle = dockTitle;
            this.alwaysShowNames = alwaysShowNames;
            this.cinematicHome = cinematicHome;
            this.racePanel = racePanel;
        }
    }
}

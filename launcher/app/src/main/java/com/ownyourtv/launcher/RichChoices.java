package com.ownyourtv.launcher;

import android.content.SharedPreferences;

/**
 * The Rich home's own layout choices, made on its rows of Launcher settings: apps per row and rows below the dock.
 * They are kept apart from Clean's (upstream's {@code columns} and {@code rows_below_dock}), so a round trip through
 * Rich leaves Clean's choices as they were, and Rich's are never written while Clean is chosen. Saved in the
 * launcher's settings preferences (upstream's {@code Config.SETTINGS_NAME}); unset, or outside the range the settings
 * rows offer (the same as Clean's), reads as Rich's default: six per row, no rows below the dock.
 *
 * <p>"Follow theme" resets them to that default ({@link #forget}), as it resets Clean's; a theme push leaves them,
 * since a theme has no key for them.
 */
public final class RichChoices {
    /** Apps per row in Rich. */
    public static final String COLUMNS_KEY = "oytv_rich_columns";
    /** Rows below the dock in Rich. */
    public static final String ROWS_BELOW_KEY = "oytv_rich_rows_below";

    public static final int DEFAULT_COLUMNS = 6;
    public static final int DEFAULT_ROWS_BELOW = 0;
    // The ranges Launcher settings offers, the same as for Clean's choices (upstream's Config.load).
    static final int MIN_COLUMNS = 4;
    static final int MAX_COLUMNS = 7;
    static final int MIN_ROWS_BELOW = 0;
    static final int MAX_ROWS_BELOW = 3;

    private RichChoices() {
    }

    /** The saved apps per row, or the default when none or an out-of-range value is saved. */
    public static int columns(SharedPreferences settings) {
        return inRange(settings.getInt(COLUMNS_KEY, DEFAULT_COLUMNS), MIN_COLUMNS, MAX_COLUMNS, DEFAULT_COLUMNS);
    }

    /** The saved rows below the dock, or the default when none or an out-of-range value is saved. */
    public static int rowsBelow(SharedPreferences settings) {
        return inRange(settings.getInt(ROWS_BELOW_KEY, DEFAULT_ROWS_BELOW), MIN_ROWS_BELOW, MAX_ROWS_BELOW,
                DEFAULT_ROWS_BELOW);
    }

    /** Whether either choice is saved, so "Follow theme" has something to reset. */
    public static boolean anySaved(SharedPreferences settings) {
        return settings.contains(COLUMNS_KEY) || settings.contains(ROWS_BELOW_KEY);
    }

    /** "Follow theme": both choices back to their defaults, saved at once. */
    public static void forget(SharedPreferences settings) {
        settings.edit().remove(COLUMNS_KEY).remove(ROWS_BELOW_KEY).apply();
    }

    private static int inRange(int value, int min, int max, int fallback) {
        return value >= min && value <= max ? value : fallback;
    }
}

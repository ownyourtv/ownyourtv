package com.ownyourtv.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import com.gathin.tvhome.LauncherSettingsActivity;
import com.gathin.tvhome.R;
import com.ownyourtv.sdk.Host;
import com.ownyourtv.sdk.HomePlacement;

/**
 * The launcher's answers to the SDK ({@link Host}), named in the manifest's {@code com.ownyourtv.sdk.HOST} line and
 * kept whole by the release build's rules. Each method forwards to what the launcher has always used: upstream's
 * language and settings change count, upstream's right-to-left switches, the Home template and its layout choices, the
 * sponsored screensaver, and the launcher's own dialogs over Home ({@link HomeDialogs}). Main thread only; the
 * constructor does nothing.
 */
public final class LauncherHost implements Host {
    /**
     * The sponsored screensaver's class, as the TV's {@code screensaver_components} names it together with the
     * package. A literal, not the class's name read at run time: the value is stored in the TV's settings on a TV
     * taken over, so a change of the class must never change it.
     */
    static final String SCREENSAVER_CLASS = "com.ownyourtv.launcher.SponsoredDream";
    /** Upstream's settings preferences (its Config.SETTINGS_NAME), where the Home template and the layout are saved. */
    static final String SETTINGS_NAME = "launcher_settings";
    /** The viewer's column count in them, for Clean (upstream reads "columns"). */
    static final String COLUMNS_KEY = "columns";
    /** The viewer's rows below the dock in them, for Clean (upstream's ROWS_BELOW_DOCK_KEY). */
    static final String ROWS_BELOW_DOCK_KEY = "rows_below_dock";
    /** A Clean choice not stored, in the layout key. */
    static final int NOT_STORED = Integer.MIN_VALUE;

    public LauncherHost() {
    }

    /** Upstream's language for its own pages, with all it does (the default language included). */
    @Override
    public Context localized(Context base) {
        return LauncherSettingsActivity.localized(base);
    }

    /** Read from the page's own, localized resources: Hebrew chosen in the launcher on a TV in English counts. */
    @Override
    public boolean mirrorPages(Context page) {
        return page.getResources().getBoolean(R.bool.rtl_menu_bar);
    }

    @Override
    public boolean alignTextRight(Context page) {
        return page.getResources().getBoolean(R.bool.rtl_app_grid);
    }

    /** Upstream's settings change count: Home rebuilds at its next resume. */
    @Override
    public void rebuildHomeLater(Context context) {
        LauncherSettingsActivity.noteChange(context);
    }

    @Override
    public String homeLayout(Context context) {
        return homeLayout(settings(context));
    }

    @Override
    public HomePlacement placementOutsideHome(Context context) {
        return placementOutsideHome(settings(context));
    }

    @Override
    public ComponentName screensaver(Context context) {
        return new ComponentName(context.getPackageName(), SCREENSAVER_CLASS);
    }

    @Override
    public boolean dialogOpenOrOnItsWay() {
        return HomeDialogs.dialogOpenOrOnItsWay();
    }

    @Override
    public boolean dialogDue(Context context) {
        return HomeDialogs.dialogDue(context);
    }

    /**
     * The viewer's Home layout choices that can change the slot, as Home draws them: the template, and in Rich, Rich's
     * own columns and rows ({@link RichChoices}), which Home uses there; in Clean, upstream's, as stored, a value not
     * stored being {@link #NOT_STORED}. Other settings (wallpaper, clock, the change count) leave it as it is.
     */
    static String homeLayout(SharedPreferences settings) {
        HomeTemplate template = HomeTemplate.read(settings);
        if (template == HomeTemplate.RICH) {
            return key(template, RichChoices.columns(settings), RichChoices.rowsBelow(settings));
        }
        return key(template, settings.getInt(COLUMNS_KEY, NOT_STORED),
                settings.getInt(ROWS_BELOW_DOCK_KEY, NOT_STORED));
    }

    /** Rich always hosts its banner; whether a Clean layout can host the tile only its Home can tell. */
    static HomePlacement placementOutsideHome(SharedPreferences settings) {
        return HomeTemplate.read(settings) == HomeTemplate.RICH ? HomePlacement.BANNER_4_1 : null;
    }

    private static String key(HomeTemplate template, int columns, int rowsBelowDock) {
        return template.value() + "/" + columns + "/" + rowsBelowDock;
    }

    private static SharedPreferences settings(Context context) {
        return context.getApplicationContext().getSharedPreferences(SETTINGS_NAME, Context.MODE_PRIVATE);
    }
}

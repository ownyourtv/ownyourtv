package com.ownyourtv.setup;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The names the assistant knows, each from the computer route so that both routes treat a TV alike
 * (tests/test_home_setup_module.py holds them equal to launcher/build-and-install.sh).
 */
public final class StockLaunchers {
    /**
     * The stock launchers the assistant may switch off, exactly {@code KNOWN_STOCK_LAUNCHERS} of
     * launcher/build-and-install.sh and PROMPT.md step 5a, in that order. Any other Home is left alone ("Cannot").
     */
    public static final List<String> KNOWN = Collections.unmodifiableList(Arrays.asList(
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.leanbacklauncher",
            "com.mitv.tvhome"));

    /**
     * Google TV's setup wizard (PROMPT.md 5d): it also answers Home, and its {@code .RecoveryActivity} takes Home over
     * when the stock launcher is switched off while it is on (docs/TROUBLESHOOTING.md).
     */
    public static final String SETUP_HELPER = "com.google.android.tungsten.setupwraith";

    /** Android's own chooser: the Home query's answer when two launchers tie and no default is set. */
    public static final String CHOOSER = "android";

    /**
     * TVs that were reported to lose Home at a cold boot once their stock launcher and the setup helper are off, by
     * {@code getprop ro.product.device} (compared without regard to case). The screen stays black or the TV restarts
     * over and over, and the assistant cannot repair that once it has closed debugging, so it does not start
     * ("Cannot"). All are MOKA platforms on Google TV 14; the computer route refuses the same names. The device name,
     * not the retail model, because several brands are on one platform (docs/TROUBLESHOOTING.md, "Home worked for
     * days, then went black after a power cut").
     *
     * <ul>
     *   <li>{@code R4_GTV}: Acer R4G, Panasonic 4KTV-3MUP. The firmware switches the setup helper back on at every
     *       cold boot (docs/devices/acer-r4g.md).</li>
     *   <li>{@code R3_GTV}: Kalley 43G200, Acer AR32HDIGU2841AT. The same (examples/kalley-43g200,
     *       examples/acer-ar32hdigu2841at).</li>
     *   <li>{@code R3GS}: Artel A55LU8500. The same firmware (examples/artel-a55lu8500).</li>
     *   <li>{@code R10G}: Kalley R10G. It restarted in a loop with both off (examples/kalley-r10g). A PRISM+ set of
     *       this name did not (examples/prismplus-q65-ultra-r10g); it is refused too.</li>
     * </ul>
     */
    public static final List<String> REFUSED_DEVICES = Collections.unmodifiableList(Arrays.asList(
            "R4_GTV",
            "R3_GTV",
            "R3GS",
            "R10G"));

    private StockLaunchers() {
    }

    /** True for one of {@link #KNOWN}. */
    public static boolean known(String pkg) {
        return pkg != null && KNOWN.contains(pkg);
    }

    /** True when {@code device} ({@code ro.product.device}) is one of {@link #REFUSED_DEVICES}. */
    public static boolean refused(String device) {
        if (device == null) return false;
        String upper = device.trim().toUpperCase(Locale.ROOT);
        for (String refused : REFUSED_DEVICES) {
            if (refused.toUpperCase(Locale.ROOT).equals(upper)) return true;
        }
        return false;
    }
}

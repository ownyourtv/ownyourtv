package com.ownyourtv.setup;

import java.util.regex.Pattern;

/**
 * Every command line the assistant sends to the TV, as a constant or a template whose slots are checked: the computer
 * route's commands (PROMPT.md steps 3, 5a to 5h and 7, its "Put everything back" step 3, and
 * launcher/build-and-install.sh), word for word where they exist. A name that goes into a slot must fit the
 * package-name pattern of tools/disable.sh (line 46), and a component a plain {@code pkg/cls} pattern (letters,
 * digits, {@code .} and {@code _}, exactly one {@code /}; no {@code $}, no spaces, no quotes), or building the line
 * throws: nothing read from the TV reaches the TV's shell unchecked.
 *
 * <p>Our own names come from the host; the stock launcher's only from {@link StockLaunchers#KNOWN}. Pure: no Android
 * and no I/O.
 */
public final class HomeSetupCommands {
    /** tools/disable.sh line 46: letters, digits and {@code _}, at least one dot, not starting with a digit or dot. */
    static final Pattern PACKAGE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    /** A component as the TV prints it: a package, one {@code /}, a class (short {@code .Cls} or full). */
    static final Pattern COMPONENT = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/([A-Za-z0-9_.]+)");

    // ---- Reading the TV (PROMPT.md step 1 and 3, 5a, 5d, 5g, 7; read-only) ----

    public static final String SDK = "getprop ro.build.version.sdk";
    public static final String MODEL = "getprop ro.product.model";
    /** The refused-TV list is by device name ({@link StockLaunchers#REFUSED_DEVICES}). */
    public static final String DEVICE = "getprop ro.product.device";
    /** Who answers Home now: the last line of the answer (PROMPT.md's "Home query"). */
    public static final String HOME_QUERY =
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME";
    /** Every app that can be Home (PROMPT.md's "Home list"). */
    public static final String HOME_LIST =
            "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME";
    public static final String ENABLED_PACKAGES = "pm list packages -e --user 0";
    public static final String DISABLED_PACKAGES = "pm list packages -d --user 0";
    /** Who owns the saved Wi-Fi networks (PROMPT.md 5d); only the owner names are read, never a network's name. */
    public static final String WIFI_OWNERS = "dumpsys wifi | grep -o 'cname=[^ ]*'";
    public static final String ADB_WIFI = "settings get global adb_wifi_enabled";
    /**
     * The focused app, the ground truth for Home (docs/TROUBLESHOOTING.md, "The new launcher still doesn't own Home").
     * Android 14 prints {@code topResumedActivity} beside {@code mFocusedApp}; both are read.
     */
    public static final String FOCUSED_APP = "dumpsys activity activities | grep -E 'mFocusedApp|topResumedActivity'";
    /** PROMPT.md 5g: Home started as the Home key does, to check who comes up. */
    public static final String HOME_START = "am start -W -a android.intent.action.MAIN -c android.intent.category.HOME";

    // ---- Markers: the script's ("location-granted", "install-allowed", "secure-settings-granted") and the guarded
    // ---- line's ----

    public static final String LOCATION_GRANTED = "location-granted";
    public static final String INSTALL_ALLOWED = "install-allowed";
    /**
     * The line of {@link #grantSecureSettings} ran. As with the other two it proves only that the line ran, not that
     * the grant took: {@link #readSecureSettings} asks the TV for that.
     */
    public static final String SECURE_SETTINGS_GRANTED = "secure-settings-granted";
    /** The guarded line asked the TV to switch the stock launcher off: the helper was no longer a Home candidate. */
    public static final String STOCK_ASKED = "stock-asked";
    /** The guarded line left the stock launcher on: the helper still a candidate, ours not one, or no Home list. */
    public static final String STOCK_KEPT = "stock-kept";
    /** The guarded line reached its last part, setting our launcher as Home. */
    public static final String HOME_ASKED = "home-asked";

    /**
     * The plan's step 8: the setup helper switched off alone, before the restart (PROMPT.md 5f). The
     * stock launcher stays on, so the TV keeps its own Home whatever happens next.
     */
    public static final String HELPER_SWITCH_OFF = "pm disable-user --user 0 " + StockLaunchers.SETUP_HELPER;

    // ---- The guarded takeover line (the plan's step 9). tests/test_home_setup_guard_line.py lifts the template
    // ---- below (the line after the "guard-template:" comment) and runs it in a real shell against stand-ins, so it
    // ---- stays one string literal on one line.
    //
    // Part 1: ask the TV again for its Home candidates, and switch the stock launcher off only when that question was
    // answered, the setup helper is not among the candidates and our launcher is; "stock-kept" in every other case, a
    // failed or empty answer included. The helper is matched anywhere as "<its package>/" (a looser match only keeps
    // the stock launcher on); ours only at the start of the answer or after a character that cannot be part of a
    // package name. Part 2: set our launcher as Home. Every point at which the line can stop leaves a working TV:
    // nothing changed (the stock launcher is still Home), or the stock launcher off with the helper not a candidate
    // (ours is the only launcher left). POSIX sh only (Android's shell is mksh): an assignment's status is its
    // command substitution's, and the patterns use only *, quotes and [!...]. Slots: {HELPER} {STOCK} {OURS}
    // {OURS_HOME}.

    // guard-template: guarded-line
    static final String GUARDED_LINE = "if q=$(cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME); then case \"$q\" in *\"{HELPER}/\"*) echo stock-kept;; \"{OURS}/\"*|*[!A-Za-z0-9_.]\"{OURS}/\"*) pm disable-user --user 0 {STOCK}; echo stock-asked;; *) echo stock-kept;; esac; else echo stock-kept; fi; cmd package set-home-activity --user 0 {OURS_HOME}; echo home-asked";

    /** {@code DEBUGGING_OFF} with Wireless debugging switched off first (PROMPT.md step 7). */
    public static final String DEBUGGING_OFF_WITH_WIRELESS =
            "settings put global adb_wifi_enabled 0; settings put global adb_enabled 0";
    /** PROMPT.md step 7, when Wireless debugging was not on. ADB stops before it answers. */
    public static final String DEBUGGING_OFF = "settings put global adb_enabled 0";
    /** PROMPT.md step 7's restart, through the connection. */
    public static final String REBOOT = "reboot";

    // ---- The clean-up (D.b step 3): reading, read-only ----

    /** The accessibility services on now (the in-use guard, the buttons' read-back, the put-back's list). */
    public static final String ACCESSIBILITY_LIST = "settings get secure enabled_accessibility_services";
    public static final String ACCESSIBILITY_ENABLED = "settings get secure accessibility_enabled";
    /** The keyboard in use (the in-use guard). */
    public static final String INPUT_METHOD = "settings get secure default_input_method";
    /** The screensaver in use (the in-use guard). */
    public static final String SCREENSAVER = "settings get secure screensaver_components";
    /**
     * tools/disable.sh's handler guard, as one line: the apps that open a channel (the TV's inputs) and the apps that
     * open {@code android.settings.SETTINGS}, the two lists split at a {@code ==} line.
     */
    public static final String HANDLERS = "cmd package query-activities --brief -a android.intent.action.VIEW -t "
            + "vnd.android.cursor.item/channel 2>/dev/null; echo ==; cmd package query-activities --brief -a "
            + "android.settings.SETTINGS 2>/dev/null; true";
    /** The line between the two lists of {@link #HANDLERS}. */
    public static final String HANDLERS_SPLIT = "==";

    // The TV-input guard: tools/disable.sh's single loop on the TV (its lines 283 to 285), as the TV's shell receives
    // it there once the computer's shell has expanded it; {NAMES} is the space-separated list of package names, each
    // checked. It prints a flagged name, "HUNG <name>" or "NOCHK <name>" per line, nothing for a package that passes.
    // tv-input-template: tv-input-loop
    static final String TV_INPUT_LOOP = "s=$(getprop ro.build.version.sdk); for p in {NAMES}; do d=$(dumpsys package $p 2>/dev/null); case $d in *'requested permissions:'*) printf '%s\\n' \"$d\" | sed -n -E '/requested permissions:/,/(install|runtime) permissions:|User [0-9]+:/p' | grep -q TV_INPUT_HARDWARE && echo $p;; *'grantedPermissions:'*) printf '%s\\n' \"$d\" | sed -n -E '/grantedPermissions:/,/(install|runtime) permissions:|User [0-9]+:/p' | grep -q TV_INPUT_HARDWARE && echo $p;; *'Service Resolver Table:'*) printf '%s\\n' \"$d\" | grep -q 'android.media.tv.TvInputService' && echo $p;; *'Unable to find'*) :;; *'hung system process'*) echo \"HUNG $p\";; *\"Package [$p]\"*) [ \"${s:-0}\" -ge 23 ] 2>/dev/null || echo \"NOCHK $p\";; *) echo \"NOCHK $p\";; esac; done; true";

    // ---- The three permissions read back, read-only. The lines that give them print their marker also when Android
    // ---- refuses. Android's user 0 only: a TV can have a second user running, whose lines are in the same dump.
    // ---- tests/test_home_setup_permission_lines.py lifts the three templates (the line after each
    // ---- "permission-template:" comment) and runs them in a real shell, so each stays one string literal on one line.

    // permission-template: location
    static final String LOCATION_READ = "dumpsys package {OURS} | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | grep -c 'ACCESS_FINE_LOCATION: granted=true'";
    // permission-template: secure-settings
    static final String SECURE_SETTINGS_READ = "dumpsys package {OURS} | grep 'WRITE_SECURE_SETTINGS: granted=true' | grep -vc 'userId=[1-9]'";
    // permission-template: install
    static final String INSTALL_READ = "appops get {OURS} REQUEST_INSTALL_PACKAGES";

    private HomeSetupCommands() {
    }

    // ---- The clean-up's lines ----

    /** The TV-input guard over {@code names} (at least one; each a package name). */
    public static String tvInputLoop(java.util.List<String> names) {
        if (names.isEmpty()) throw new IllegalArgumentException("no names");
        StringBuilder joined = new StringBuilder();
        for (String name : names) joined.append(joined.length() == 0 ? "" : " ").append(pkg(name));
        return TV_INPUT_LOOP.replace("{NAMES}", joined);
    }

    /** One app switched off, never uninstalled (AGENTS.md: one package per shell call). */
    public static String disableUser(String name) {
        return "pm disable-user --user 0 " + pkg(name);
    }

    /** One app switched on again. */
    public static String enable(String name) {
        return "pm enable --user 0 " + pkg(name);
    }

    /**
     * launcher/build-and-install.sh's {@code enable_service}, for our key helper {@code service}: the TCL app-ops
     * written to the disk, then the helper appended to the accessibility list without dropping another service; when
     * it is listed already (refused while the APK was replaced), the list is cleared, accessibility switched off, a
     * second's wait, the list written back; accessibility on. The script matches the class's short name; this matches
     * the whole component, so another app's helper of the same name is never taken for ours.
     */
    public static String enableService(String ours, String service) {
        String svc = component(service);
        if (!pkg(ours).equals(packageOf(svc))) throw new IllegalArgumentException("not our helper");
        return "cmd appops set " + ours + " AUTO_START allow 2>/dev/null; cmd appops set " + ours
                + " APP_AUTO_START allow 2>/dev/null; appops write-settings 2>/dev/null; s=$(settings get secure "
                + "enabled_accessibility_services); case \"$s\" in *\"" + svc + "\"*) settings put secure "
                + "enabled_accessibility_services ''; settings put secure accessibility_enabled 0; sleep 1; settings "
                + "put secure enabled_accessibility_services \"$s\" ;; null|'') settings put secure "
                + "enabled_accessibility_services " + svc + " ;; *) settings put secure enabled_accessibility_services "
                + "\"$s:" + svc + "\" ;; esac; settings put secure accessibility_enabled 1";
    }

    /**
     * The accessibility list written as {@code list} (the put-back's, without our helpers), in single quotes so that a
     * {@code $} of an inner class stays as it is; an empty list switches accessibility off too. Every entry must be a
     * component of letters, digits, {@code . _ $} and one {@code /}, or this throws.
     */
    public static String putAccessibilityList(java.util.List<String> list) {
        if (list.isEmpty()) {
            return "settings put secure enabled_accessibility_services ''; settings put secure accessibility_enabled 0";
        }
        StringBuilder joined = new StringBuilder();
        for (String entry : list) {
            if (!ACCESSIBILITY_ENTRY.matcher(entry).matches()) throw new IllegalArgumentException("not a component");
            joined.append(joined.length() == 0 ? "" : ":").append(entry);
        }
        return "settings put secure enabled_accessibility_services '" + joined + "'";
    }

    /** An entry of the accessibility list as Android writes it: {@code pkg/cls}, an inner class's {@code $} allowed. */
    static final Pattern ACCESSIBILITY_ENTRY =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+");

    /** PROMPT.md 5c: our launcher started as Home, before anything is switched off. */
    public static String startCheck(String oursHome) {
        return "am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n " + component(oursHome);
    }

    /** PROMPT.md 5f, first line. */
    public static String grantLocation(String ours) {
        return "pm grant " + pkg(ours) + " android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo "
                + LOCATION_GRANTED;
    }

    /**
     * PROMPT.md 5f, second line: "install unknown apps" for the launcher's own updates. Android writes this one to
     * storage late and {@link #REBOOT} does not wait for it (lost over a restart on a TV), so it is written at once.
     */
    public static String allowInstall(String ours) {
        return "appops set " + pkg(ours) + " REQUEST_INSTALL_PACKAGES allow 2>/dev/null; "
                + "appops write-settings >/dev/null 2>&1; echo " + INSTALL_ALLOWED;
    }

    /**
     * PROMPT.md 5f, third line: {@code WRITE_SECURE_SETTINGS}, with which the launcher makes its sponsored screensaver
     * the TV's chosen one and sets the TV's screensaver start delay (and gives both back). Given at every install,
     * whatever the build's settings: only ADB can give it.
     */
    public static String grantSecureSettings(String ours) {
        return "pm grant " + pkg(ours) + " android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; echo "
                + SECURE_SETTINGS_GRANTED;
    }

    /** Whether the TV gave what {@link #grantLocation} asked for: a count, 1 or more when it did. */
    public static String readLocation(String ours) {
        return LOCATION_READ.replace("{OURS}", pkg(ours));
    }

    /** Whether the TV gave what {@link #allowInstall} asked for: {@link TvFactsReader#installAllowed} reads it. */
    public static String readInstall(String ours) {
        return INSTALL_READ.replace("{OURS}", pkg(ours));
    }

    /** Whether the TV gave what {@link #grantSecureSettings} asked for: a count, 1 or more when it did. */
    public static String readSecureSettings(String ours) {
        return SECURE_SETTINGS_READ.replace("{OURS}", pkg(ours));
    }

    /** PROMPT.md 5f, fourth line. */
    public static String compile(String ours) {
        return "cmd package compile -m speed -f " + pkg(ours);
    }

    /**
     * The guarded takeover line: PROMPT.md 5f's last two lines with the guard of the plan's step 9. The setup helper
     * is never switched off here: that is {@link #HELPER_SWITCH_OFF}, before the restart.
     *
     * @param stock one of {@link StockLaunchers#KNOWN}
     */
    public static String guardedTakeover(String stock, String oursHome) {
        if (!StockLaunchers.known(stock)) throw new IllegalArgumentException("not a known stock launcher");
        String home = component(oursHome);
        return GUARDED_LINE.replace("{HELPER}", pkg(StockLaunchers.SETUP_HELPER))
                .replace("{STOCK}", pkg(stock))
                .replace("{OURS_HOME}", home)
                .replace("{OURS}", packageOf(home));
    }

    /** Sets our launcher as Home (the guarded line's part 2 alone, to finish an interrupted run). */
    public static String setHome(String oursHome) {
        return "cmd package set-home-activity --user 0 " + component(oursHome);
    }

    /** PROMPT.md 5h, first command: the stock launcher on, and Home set to it in the same command. */
    public static String stockOnAndHome(String stock) {
        return "pm enable --user 0 " + knownStock(stock) + "; " + setStockHome(stock);
    }

    /** PROMPT.md 5h, the setup helper on again, with Home set to the stock launcher in the same command. */
    public static String helperOnAndHome(String stock) {
        return "pm enable --user 0 " + pkg(StockLaunchers.SETUP_HELPER) + "; " + setStockHome(stock);
    }

    /**
     * Home set to the stock launcher, its component resolved on the TV ("Put everything back" step 3: Android 9 needs
     * {@code pkg/activity}); also the repeat that step allows when a check fails.
     */
    public static String setStockHome(String stock) {
        return "cmd package set-home-activity --user 0 $(cmd package resolve-activity --brief -a "
                + "android.intent.action.MAIN -c android.intent.category.HOME " + knownStock(stock) + " | tail -n 1)";
    }

    /** {@code name} when it fits the package-name pattern; otherwise an {@link IllegalArgumentException}. */
    public static String pkg(String name) {
        if (name == null || !PACKAGE.matcher(name).matches()) throw new IllegalArgumentException("not a package name");
        return name;
    }

    /** {@code name} when it is a plain component; otherwise an {@link IllegalArgumentException}. */
    public static String component(String name) {
        if (!isComponent(name)) throw new IllegalArgumentException("not a component");
        return name;
    }

    /** True for a plain {@code pkg/cls} component. */
    public static boolean isComponent(String name) {
        return name != null && COMPONENT.matcher(name).matches();
    }

    /** True for a name that fits the package-name pattern. */
    public static boolean isPackage(String name) {
        return name != null && PACKAGE.matcher(name).matches();
    }

    /** The package of a component, or null when {@code name} is not a plain component. */
    public static String packageOf(String name) {
        return isComponent(name) ? name.substring(0, name.indexOf('/')) : null;
    }

    private static String knownStock(String stock) {
        if (!StockLaunchers.known(stock)) throw new IllegalArgumentException("not a known stock launcher");
        return pkg(stock);
    }
}

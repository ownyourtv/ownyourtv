package com.ownyourtv.setup;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The command lines: the computer route's words, and no name into a slot that does not fit its pattern. The guarded
 * line itself is run in a real shell by tests/test_home_setup_guard_line.py.
 */
public class HomeSetupCommandsTest {
    static final String OURS = "com.ownyourtv.launcher";
    static final String OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity";
    static final String STOCK = "com.google.android.apps.tv.launcherx";

    @Test
    public void theReadingCommandsAreTheComputerRoutes() {
        assertEquals("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
                HomeSetupCommands.HOME_QUERY);
        assertEquals("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
                HomeSetupCommands.HOME_LIST);
        assertEquals("pm list packages -d --user 0", HomeSetupCommands.DISABLED_PACKAGES);
        assertEquals("pm list packages -e --user 0", HomeSetupCommands.ENABLED_PACKAGES);
        assertEquals("dumpsys wifi | grep -o 'cname=[^ ]*'", HomeSetupCommands.WIFI_OWNERS);
        assertEquals("settings get global adb_wifi_enabled", HomeSetupCommands.ADB_WIFI);
        assertEquals("getprop ro.build.version.sdk", HomeSetupCommands.SDK);
        assertEquals("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME",
                HomeSetupCommands.HOME_START);
    }

    @Test
    public void theChangingCommandsAreTheComputerRoutes() {
        assertEquals("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n " + OURS_HOME,
                HomeSetupCommands.startCheck(OURS_HOME));
        assertEquals("pm grant " + OURS + " android.permission.ACCESS_FINE_LOCATION 2>/dev/null; echo location-granted",
                HomeSetupCommands.grantLocation(OURS));
        // Written to storage at once: a restart lost it on a TV.
        assertEquals("appops set " + OURS + " REQUEST_INSTALL_PACKAGES allow 2>/dev/null; "
                        + "appops write-settings >/dev/null 2>&1; echo install-allowed",
                HomeSetupCommands.allowInstall(OURS));
        // PROMPT.md 5f's third line, word for word.
        assertEquals("pm grant com.ownyourtv.launcher android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                + "echo secure-settings-granted", HomeSetupCommands.grantSecureSettings(OURS));
        assertEquals("secure-settings-granted", HomeSetupCommands.SECURE_SETTINGS_GRANTED);
        assertEquals("cmd package compile -m speed -f " + OURS, HomeSetupCommands.compile(OURS));
        String resolve = "$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c "
                + "android.intent.category.HOME " + STOCK + " | tail -n 1)";
        assertEquals("pm enable --user 0 " + STOCK + "; cmd package set-home-activity --user 0 " + resolve,
                HomeSetupCommands.stockOnAndHome(STOCK));
        assertEquals("pm enable --user 0 com.google.android.tungsten.setupwraith; "
                + "cmd package set-home-activity --user 0 " + resolve, HomeSetupCommands.helperOnAndHome(STOCK));
        assertEquals("cmd package set-home-activity --user 0 " + OURS_HOME, HomeSetupCommands.setHome(OURS_HOME));
        assertEquals("settings put global adb_wifi_enabled 0; settings put global adb_enabled 0",
                HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS);
        assertEquals("settings put global adb_enabled 0", HomeSetupCommands.DEBUGGING_OFF);
    }

    @Test
    public void thePermissionsAreReadBackForTheTvsFirstUserOnly() {
        assertEquals("dumpsys package com.ownyourtv.launcher | sed -n '/^ *User 0:/,/^ *User [1-9]/p' | "
                + "grep -c 'ACCESS_FINE_LOCATION: granted=true'", HomeSetupCommands.readLocation(OURS));
        assertEquals("dumpsys package com.ownyourtv.launcher | grep 'WRITE_SECURE_SETTINGS: granted=true' | "
                + "grep -vc 'userId=[1-9]'", HomeSetupCommands.readSecureSettings(OURS));
        assertEquals("appops get com.ownyourtv.launcher REQUEST_INSTALL_PACKAGES",
                HomeSetupCommands.readInstall(OURS));
    }

    @Test
    public void theGuardedLineHasItsTwoPartsInOrder() {
        String line = HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME);
        int query = line.indexOf("if q=$(cmd package query-activities --brief");
        int helperCase = line.indexOf("*\"com.google.android.tungsten.setupwraith/\"*) echo stock-kept;;");
        int stock = line.indexOf("pm disable-user --user 0 " + STOCK + "; echo stock-asked;;");
        int home = line.indexOf("cmd package set-home-activity --user 0 " + OURS_HOME + "; echo home-asked");
        assertEquals("the line starts with the question", 0, query);
        assertTrue(query < helperCase && helperCase < stock && stock < home);
        assertTrue(line.contains("\"" + OURS + "/\"*|*[!A-Za-z0-9_.]\"" + OURS + "/\"*)"));
        assertFalse("every slot filled", line.contains("{"));
        assertFalse(line.contains("\n"));
    }

    @Test
    public void theGuardedLineNeverSwitchesTheHelperOff() {
        String line = HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME);
        assertFalse(line.contains("pm disable-user --user 0 com.google.android.tungsten.setupwraith"));
        assertFalse(line.contains("helper-asked"));
        // The helper is still matched: a candidate keeps the stock launcher on.
        assertTrue(line.contains("*\"com.google.android.tungsten.setupwraith/\"*) echo stock-kept;;"));
    }

    @Test
    public void theHelpersSwitchOffAloneIsTheComputerRoutesLine() {
        assertEquals("pm disable-user --user 0 com.google.android.tungsten.setupwraith",
                HomeSetupCommands.HELPER_SWITCH_OFF);
    }

    @Test
    public void namesThatDoNotFitAreRefused() {
        String[] badPackages = {"", "nodot", ".lead", "1abc.def", "com.x;rm -rf /", "com.x y", "com.x$y", "com.x'y",
                "com.x\"y", "com.x/y", "com.x\ny", "com..x", "com.x."};
        for (String bad : badPackages) {
            refused(() -> HomeSetupCommands.compile(bad), bad);
            refused(() -> HomeSetupCommands.grantLocation(bad), bad);
            refused(() -> HomeSetupCommands.allowInstall(bad), bad);
            refused(() -> HomeSetupCommands.grantSecureSettings(bad), bad);
            refused(() -> HomeSetupCommands.readLocation(bad), bad);
            refused(() -> HomeSetupCommands.readInstall(bad), bad);
            refused(() -> HomeSetupCommands.readSecureSettings(bad), bad);
        }
        refused(() -> HomeSetupCommands.compile(null), "null");
        String[] badComponents = {"com.x", "com.x/", "/y", "com.x/y/z", "com.x/y$Inner", "com.x/y z", "com.x/'y'",
                "com.x/y;reboot", "com.x/$(reboot)", "android/com.android.internal.app.ResolverActivity", "x/y"};
        for (String bad : badComponents) {
            refused(() -> HomeSetupCommands.startCheck(bad), bad);
            refused(() -> HomeSetupCommands.setHome(bad), bad);
            refused(() -> HomeSetupCommands.guardedTakeover(STOCK, bad), bad);
        }
    }

    @Test
    public void onlyAKnownStockLauncherGoesIntoAStockSlot() {
        refused(() -> HomeSetupCommands.guardedTakeover("com.example.launcher", OURS_HOME), "unknown");
        refused(() -> HomeSetupCommands.stockOnAndHome("com.example.launcher"), "unknown");
        refused(() -> HomeSetupCommands.helperOnAndHome(StockLaunchers.SETUP_HELPER), "the helper");
        refused(() -> HomeSetupCommands.setStockHome(OURS), "ours");
        for (String stock : StockLaunchers.KNOWN) {
            assertTrue(HomeSetupCommands.stockOnAndHome(stock).startsWith("pm enable --user 0 " + stock + ";"));
        }
    }

    @Test
    public void componentsAndPackagesAreRecognised() {
        assertTrue(HomeSetupCommands.isComponent(OURS_HOME));
        assertTrue(HomeSetupCommands.isComponent("com.google.android.apps.tv.launcherx/.home.HomeActivity"));
        assertTrue(HomeSetupCommands.isComponent("com.mitv.tvhome/com.mitv.tvhome.MainActivity"));
        assertEquals(OURS, HomeSetupCommands.packageOf(OURS_HOME));
        assertEquals(null, HomeSetupCommands.packageOf("No activity found"));
        assertTrue(HomeSetupCommands.isPackage("android.ext.services"));
        assertFalse(HomeSetupCommands.isPackage("android"));
    }

    private static void refused(Runnable build, String what) {
        try {
            build.run();
            fail("accepted: " + what);
        } catch (IllegalArgumentException expected) {
            // refused
        }
    }
}

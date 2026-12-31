package com.ownyourtv.setup;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The parsers, with the box's real answers where there are any: the Xiaomi MiTV-AFMU0 (Google TV 14), its
 * {@code dumpsys activity activities}, three {@code am start -W} answers and the Home list with the stock launcher and
 * the helper disabled; and a Home list from docs/devices/xiaomi-nemo-laser-cinema2.md. The cold-start and error {@code am start} answers follow the format
 * the docs quote; the box gave only the two warning forms.
 */
public class TvFactsReaderTest {
    private static final String OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity";

    // ---- The box's real answers ----

    /** run1: the Home query on the box, OwnYourTV Home. */
    static final String BOX_HOME_QUERY = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\n";
    /** run1: {@code pm list packages -d} on the box. */
    static final String BOX_DISABLED = "package:com.google.android.tungsten.setupwraith\n"
            + "package:com.google.android.apps.tv.launcherx\n";
    /** run1: the Wi-Fi owners, with the stray line the command's own text leaves in the dump. */
    static final String BOX_WIFI = "cname=[^\ncname=android.uid.system:1000\n";
    /** A P5 box check: the two lines the focus command keeps from {@code dumpsys activity activities}. */
    static final String BOX_FOCUS = "      topResumedActivity=ActivityRecord{31d18de u0 "
            + "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity t723}\n"
            + "  mFocusedApp=ActivityRecord{31d18de u0 com.ownyourtv.launcher/com.gathin.tvhome.MainActivity t723}\n";
    /** The box, while the TV asked "Allow USB debugging?": only topResumedActivity. */
    static final String BOX_FOCUS_DIALOG =
            "    topResumedActivity=ActivityRecord{697afc0 u0 com.android.systemui/.usb.UsbDebuggingActivity t1034}\n";
    /** check 0: the start check with Home already in front. */
    static final String BOX_START_CHECK_TOP = "Starting: Intent { act=android.intent.action.MAIN "
            + "cat=[android.intent.category.HOME] cmp=com.ownyourtv.launcher/com.gathin.tvhome.MainActivity }\n"
            + "Warning: Activity not started, intent has been delivered to currently running top-most instance.\n"
            + "Status: ok\nLaunchState: UNKNOWN (0)\n"
            + "Activity: com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\nTotalTime: 0\nWaitTime: 8\nComplete\n";
    /** check 0: the Home start without -n, Home in front. */
    static final String BOX_HOME_START = "Starting: Intent { act=android.intent.action.MAIN "
            + "cat=[android.intent.category.HOME] }\n"
            + "Warning: Activity not started, intent has been delivered to currently running top-most instance.\n"
            + "Status: ok\nLaunchState: UNKNOWN (0)\n"
            + "Activity: com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\nTotalTime: 0\nWaitTime: 6\nComplete\n";
    /** check 0: the start check with Settings in front first. */
    static final String BOX_START_CHECK_FRONT = "Starting: Intent { act=android.intent.action.MAIN "
            + "cat=[android.intent.category.HOME] cmp=com.ownyourtv.launcher/com.gathin.tvhome.MainActivity }\n"
            + "Warning: Activity not started, its current task has been brought to the front\n"
            + "Status: ok\nLaunchState: HOT\n"
            + "Activity: com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\nTotalTime: 54\nWaitTime: 63\nComplete\n";
    /** check 0: the Home list on the box with launcherx and setupwraith disabled. */
    static final String BOX_HOME_LIST_TAKEN_OVER = "2 activities found:\n"
            + "  Activity #0:\n"
            + "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "    com.ownyourtv.launcher/com.gathin.tvhome.MainActivity\n"
            + "  Activity #1:\n"
            + "    priority=-1000 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "    com.android.tv.settings/.system.FallbackHome\n";
    /** docs/devices/xiaomi-nemo-laser-cinema2.md: a real Home list. */
    static final String NEMO_HOME_LIST = "2 activities found:\n"
            + "  Activity #0:\n"
            + "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "    com.mitv.tvhome.pub/com.mitv.tvhome.MainActivityUserMode\n"
            + "  Activity #1:\n"
            + "    priority=-1000 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "    com.android.tv.settings/.system.FallbackHome\n";

    @Test
    public void theHomeQueryIsItsLastLine() {
        assertEquals(OURS_HOME, TvFactsReader.home(BOX_HOME_QUERY));
        assertEquals(OURS_HOME, TvFactsReader.home(BOX_HOME_QUERY.replace("\n", "\r\n") + "\r\n\r\n"));
        assertNull(TvFactsReader.home("No activity found\n"));
        assertNull(TvFactsReader.home(""));
        assertNull(TvFactsReader.home(null));
        assertEquals("android/com.android.internal.app.ResolverActivity",
                TvFactsReader.home("priority=0 ...\nandroid/com.android.internal.app.ResolverActivity\n"));
    }

    @Test
    public void theHomeListKeepsOnlyComponents() {
        assertEquals(Arrays.asList("com.mitv.tvhome.pub/com.mitv.tvhome.MainActivityUserMode",
                "com.android.tv.settings/.system.FallbackHome"), TvFactsReader.components(NEMO_HOME_LIST));
        assertEquals(Arrays.asList(OURS_HOME, "com.android.tv.settings/.system.FallbackHome"),
                TvFactsReader.components(BOX_HOME_LIST_TAKEN_OVER));
        assertEquals(Collections.emptyList(), TvFactsReader.components("No activities found\n"));
        assertEquals(Collections.emptyList(), TvFactsReader.components(null));
    }

    @Test
    public void thePackageListsKeepOnlyPackageNames() {
        assertEquals(new LinkedHashSet<>(Arrays.asList("com.google.android.tungsten.setupwraith",
                "com.google.android.apps.tv.launcherx")), TvFactsReader.packages(BOX_DISABLED));
        assertEquals(Collections.emptySet(), TvFactsReader.packages("package:bad name\nnot a line\npackage:x\n"));
    }

    @Test
    public void theWifiOwnersIgnoreTheStrayLine() {
        assertEquals(Collections.singletonList("android.uid.system:1000"), TvFactsReader.wifiOwners(BOX_WIFI));
        assertEquals(Arrays.asList("com.google.android.tungsten.setupwraith:10031", "android.uid.system:1000"),
                TvFactsReader.wifiOwners("cname=com.google.android.tungsten.setupwraith:10031\ncname=[^\n"
                        + "cname=android.uid.system:1000\ncname=android.uid.system:1000\n"));
        assertEquals(Collections.emptyList(), TvFactsReader.wifiOwners("cname=[^\n"));
        // An owner of a form not seen yet still blocks when it names the helper.
        assertEquals(Arrays.asList("android.uid.system:1000", "setupwraith (unusual form)"), TvFactsReader.wifiOwners(
                "cname=android.uid.system:1000\ncname=com.google.android.tungsten.setupwraith/u0a31\n"));
        assertEquals(Collections.emptyList(), TvFactsReader.wifiOwners(""));
    }

    @Test
    public void theFocusedAppPrefersMFocusedApp() {
        assertEquals(OURS_HOME, TvFactsReader.focused(BOX_FOCUS));
        String both = "      topResumedActivity=ActivityRecord{1 u0 com.example.other/.Main t1}\n"
                + "  mFocusedApp=ActivityRecord{2 u0 " + OURS_HOME + " t2}\n";
        assertEquals(OURS_HOME, TvFactsReader.focused(both));
    }

    @Test
    public void theFocusedAppFallsBackToTopResumedActivity() {
        assertEquals("com.android.systemui/.usb.UsbDebuggingActivity", TvFactsReader.focused(BOX_FOCUS_DIALOG));
        assertEquals("com.android.systemui/.usb.UsbDebuggingActivity",
                TvFactsReader.focused("  mFocusedApp=null\n" + BOX_FOCUS_DIALOG));
        assertNull(TvFactsReader.focused("  mFocusedApp=null\n"));
        assertNull(TvFactsReader.focused(""));
        // An older form, with the record inside a token.
        assertEquals("com.google.android.tvlauncher/.MainActivity", TvFactsReader.focused(
                "  mFocusedApp=AppWindowToken{5d3 token=Token{9c1 ActivityRecord{a2 u0 "
                        + "com.google.android.tvlauncher/.MainActivity t3}}}\n"));
    }

    @Test
    public void theBoxsTwoWarningFormsBothCountAsStarted() {
        for (String answer : new String[]{BOX_START_CHECK_TOP, BOX_HOME_START, BOX_START_CHECK_FRONT}) {
            assertTrue(answer, TvFactsReader.amStart(answer).started(OURS_HOME));
            assertTrue(answer, TvFactsReader.amStart(answer).startedIn("com.ownyourtv.launcher"));
            assertFalse(answer, TvFactsReader.amStart(answer).startedIn("com.google.android.apps.tv.launcherx"));
        }
    }

    @Test
    public void amStartIsReadAsPromptSaysIncludingTheWarning() {
        String cold = "Starting: Intent { act=android.intent.action.MAIN cat=[android.intent.category.HOME] cmp="
                + OURS_HOME + " }\nStatus: ok\nLaunchState: COLD\nActivity: " + OURS_HOME
                + "\nTotalTime: 812\nWaitTime: 815\nComplete\n";
        assertTrue(TvFactsReader.amStart(cold).started(OURS_HOME));
        String warm = "Starting: Intent { act=android.intent.action.MAIN cat=[android.intent.category.HOME] }\n"
                + "Warning: Activity not started, intent has been delivered to currently running top-most instance.\n"
                + "Status: ok\nLaunchState: UNKNOWN (0)\nActivity: " + OURS_HOME + "\nWaitTime: 4\nComplete\n";
        assertTrue(TvFactsReader.amStart(warm).started(OURS_HOME));
        assertTrue(TvFactsReader.amStart(warm).startedIn("com.ownyourtv.launcher"));
        String error = "Starting: Intent { cmp=" + OURS_HOME + " }\nError: Activity not started, unable to resolve "
                + "Intent\nStatus: ok\nActivity: " + OURS_HOME + "\n";
        assertFalse(TvFactsReader.amStart(error).started(OURS_HOME));
        assertFalse("lower-case too, as the script's grep -i",
                TvFactsReader.amStart("error: type 3\nStatus: ok\nActivity: " + OURS_HOME + "\n").started(OURS_HOME));
        assertFalse(TvFactsReader.amStart("Status: timeout\nActivity: " + OURS_HOME + "\n").started(OURS_HOME));
        assertFalse("no Activity line", TvFactsReader.amStart("Status: ok\nComplete\n").started(OURS_HOME));
        String other = "Status: ok\nActivity: com.google.android.apps.tv.launcherx/.home.HomeActivity\n";
        assertFalse(TvFactsReader.amStart(other).started(OURS_HOME));
        assertTrue(TvFactsReader.amStart(other).startedIn("com.google.android.apps.tv.launcherx"));
    }

    @Test
    public void shortAndFullComponentsAreTheSame() {
        assertTrue(TvFactsReader.sameComponent("com.x.y/.Main", "com.x.y/com.x.y.Main"));
        assertFalse(TvFactsReader.sameComponent("com.x.y/.Main", "com.x.y/com.x.Main"));
        assertFalse(TvFactsReader.sameComponent(null, "com.x.y/.Main"));
    }

    @Test
    public void theSdkIsANumberOrUnknown() {
        assertEquals(34, TvFactsReader.sdk("34\n"));
        assertEquals(TvFacts.UNKNOWN_SDK, TvFactsReader.sdk(""));
        assertEquals(TvFacts.UNKNOWN_SDK, TvFactsReader.sdk("not found"));
    }

    @Test
    public void aCountIsOneOrMoreAndNothingElse() {
        for (String given : new String[]{"1\n", "2\r\n", " 10 "}) assertTrue(given, TvFactsReader.counted(given));
        for (String not : new String[]{null, "", "0\n", "-1", "1 file", "Can't find service: package\n"}) {
            assertFalse(String.valueOf(not), TvFactsReader.counted(not));
        }
    }

    @Test
    public void installUnknownAppsIsAllowedOnlyWhenTheTvSaysSo() {
        assertTrue(TvFactsReader.installAllowed("REQUEST_INSTALL_PACKAGES: allow\n"));
        assertTrue(TvFactsReader.installAllowed("REQUEST_INSTALL_PACKAGES: allow; time=+3m12s345ms ago\n"));
        for (String not : new String[]{null, "", "No operations.\nDefault mode: default\n",
                "REQUEST_INSTALL_PACKAGES: ignore\n", "REQUEST_INSTALL_PACKAGES: default\n"}) {
            assertFalse(String.valueOf(not), TvFactsReader.installAllowed(not));
        }
    }

    @Test
    public void readAsksEachCommandOnceAndBuildsTheFacts() throws IOException {
        ScriptedShell shell = new ScriptedShell(command -> {
            switch (command) {
                case HomeSetupCommands.SDK: return "34\n";
                case HomeSetupCommands.MODEL: return "MiTV-AFMU0\n";
                case HomeSetupCommands.DEVICE: return "twilight\n";
                case HomeSetupCommands.HOME_QUERY: return BOX_HOME_QUERY;
                case HomeSetupCommands.HOME_LIST:
                    return "    " + OURS_HOME + "\n    com.android.tv.settings/.system.FallbackHome\n";
                case HomeSetupCommands.ENABLED_PACKAGES: return "package:com.ownyourtv.launcher\n";
                case HomeSetupCommands.DISABLED_PACKAGES: return BOX_DISABLED;
                case HomeSetupCommands.WIFI_OWNERS: return BOX_WIFI;
                case HomeSetupCommands.ADB_WIFI: return "0\n";
                case HomeSetupCommands.FOCUSED_APP: return BOX_FOCUS;
                default: return null;
            }
        });
        TvFacts facts = new TvFactsReader(shell).read();
        assertEquals(10, shell.commands.size());
        assertEquals(34, facts.sdk());
        assertEquals("twilight", facts.device());
        assertEquals(OURS_HOME, facts.home());
        assertEquals("com.ownyourtv.launcher", facts.homePackage());
        assertEquals(2, facts.homeCandidates().size());
        assertTrue(facts.disabled().contains("com.google.android.apps.tv.launcherx"));
        assertEquals(HomeSetupState.PackageState.DISABLED, facts.stateOf("com.google.android.apps.tv.launcherx"));
        assertEquals(HomeSetupState.PackageState.ENABLED, facts.stateOf("com.ownyourtv.launcher"));
        assertEquals(HomeSetupState.PackageState.ABSENT, facts.stateOf("com.mitv.tvhome"));
        assertFalse(facts.helperOnAndCandidate());
        assertEquals(Collections.singletonList("android.uid.system:1000"), facts.wifiOwners());
        assertEquals("0", facts.adbWifi());
        assertEquals(OURS_HOME, facts.focused());
    }

    @Test
    public void aPackageListTheTvDidNotAnswerIsAFailureNotAnEmptyList() throws IOException {
        for (String list : new String[]{HomeSetupCommands.ENABLED_PACKAGES, HomeSetupCommands.DISABLED_PACKAGES}) {
            ScriptedShell shell = new ScriptedShell(command -> "package:com.ownyourtv.launcher\n");
            shell.failing.add(list);
            try {
                new TvFactsReader(shell).read();
                throw new AssertionError("read() went on without " + list);
            } catch (IOException expected) {
                assertEquals("read: the TV did not answer a package list", expected.getMessage());
            }
        }
        ScriptedShell shell = new ScriptedShell(command -> "");
        shell.failing.add(HomeSetupCommands.DISABLED_PACKAGES);
        try {
            new TvFactsReader(shell).disabledPackages();
            throw new AssertionError("an unanswered list passed for an empty one");
        } catch (IOException expected) {
            // A failure, as a lost connection is.
        }
        // Answered with nothing (exit code 0): a valid empty list.
        assertTrue(new TvFactsReader(new ScriptedShell(command -> "")).disabledPackages().isEmpty());
        // Another command's exit code is not held against it: grep answers 1 when no saved network has an owner.
        ScriptedShell owners = new ScriptedShell(command -> "package:com.ownyourtv.launcher\n");
        owners.failing.add(HomeSetupCommands.WIFI_OWNERS);
        assertTrue(new TvFactsReader(owners).read().wifiOwners().isEmpty());
    }

    @Test(expected = IOException.class)
    public void aBrokenConnectionThrows() throws IOException {
        ScriptedShell shell = new ScriptedShell(command -> "");
        shell.breakAfter(3);
        new TvFactsReader(shell).read();
    }
}

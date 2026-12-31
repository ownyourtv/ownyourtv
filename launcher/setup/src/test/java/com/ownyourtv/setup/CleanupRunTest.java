package com.ownyourtv.setup;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.ownyourtv.setup.HomeSetupRun.Outcome;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The clean-up on a stand-in of the box after a takeover (D.b step 3): record → command → read-back, every guard, all
 * refused, Home forgotten and set again, the buttons, an interruption at every point of the run and of the put-back,
 * and the put-back's order (the clean-up first, Home last) through {@link HomeSetupRun}.
 */
public class CleanupRunTest {
    static final String OURS = "com.ownyourtv.launcher";
    static final String OURS_HOME = OURS + "/com.gathin.tvhome.MainActivity";
    static final String KEY_HELPER = OURS + "/com.gathin.tvhome.InputKeyService";
    static final String HOME_HELPER = OURS + "/com.gathin.tvhome.HomeKeyService";
    static final List<String> HELPERS = Arrays.asList(KEY_HELPER, HOME_HELPER);
    static final String STOCK = "com.google.android.apps.tv.launcherx";
    static final String STOCK_HOME = STOCK + "/.home.HomeActivity";
    static final String HELPER = StockLaunchers.SETUP_HELPER;
    static final String TALKBACK = "com.google.android.marvin.talkback";
    static final String TALKBACK_SERVICE = TALKBACK + "/com.google.android.marvin.talkback.TalkBackService";
    static final String CHOOSER = "android/com.android.internal.app.ResolverActivity";
    static final String FOLDER = "xiaomi-mitv-afmu0";

    /** The box's model in the asset's shape: a list of six, two groups; one package of the list is the TV input. */
    static final String ASSET = "{\"version\": 1, \"models\": [{\"folder\": \"xiaomi-mitv-afmu0\", \"device\": "
            + "\"twilight\", \"model\": \"MiTV-AFMU0\", \"packages\": [\"com.miui.tv.analytics\", "
            + "\"com.xiaomi.statistic\", \"com.mitv.tvhome.atv\", \"com.google.android.marvin.talkback\", "
            + "\"com.mediatek.tvinput\", \"com.xm.webcontent\"], \"family\": [{\"group\": \"casting\", \"label\": "
            + "\"Casting to this TV (Mi cast, screen sharing)\", \"packages\": [\"com.xiaomi.mitv.smartshare\", "
            + "\"com.xiaomi.wfdsinkhelperservice\"]}, {\"group\": \"usb_media\", \"label\": "
            + "\"Photos and videos from USB\", \"packages\": [\"com.mitv.gallery\"]}], \"app_keys\": "
            + "[\"KEYCODE_ALL_APPS:home\"]}]}";
    /** The box's other apps: a Settings app and Live TV (both kept by the handler guard). */
    static final String SETTINGS = "com.android.tv.settings";
    static final String LIVE_TV = "com.google.android.tv";

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private HomeSetupStore takeover;
    private CleanupStore store;
    private CleanupModels models;
    private BoxTv tv;
    private final List<String> log = new ArrayList<>();
    private final List<HomeSetupRun.Stage> stages = new ArrayList<>();
    private final List<Long> waits = new ArrayList<>();

    @Before
    public void make() throws IOException {
        dir = new File(temp.newFolder(), "oytv-setup");
        takeover = new HomeSetupStore(dir);
        store = new CleanupStore(dir);
        models = CleanupModels.parse(ASSET);
        tv = new BoxTv();
        // A takeover by Setup, done: the stock launcher and the helper off, OwnYourTV Home.
        Map<String, HomeSetupState.PackageState> original = new LinkedHashMap<>();
        original.put(STOCK, HomeSetupState.PackageState.ENABLED);
        original.put(HELPER, HomeSetupState.PackageState.ENABLED);
        takeover.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, original);
        takeover.done();
        takeover.seen();
    }

    /** A stand-in of the box after the takeover; it answers every read and change the clean-up and put-back send. */
    static final class BoxTv {
        final Set<String> installed = new LinkedHashSet<>(Arrays.asList(OURS, STOCK, HELPER, SETTINGS, LIVE_TV,
                "com.miui.tv.analytics", "com.xiaomi.statistic", "com.mitv.tvhome.atv", TALKBACK,
                "com.mediatek.tvinput", "com.xm.webcontent", "com.xiaomi.mitv.smartshare",
                "com.xiaomi.wfdsinkhelperservice", "com.mitv.gallery"));
        final Set<String> disabled = new LinkedHashSet<>(Arrays.asList(STOCK, HELPER));
        /** Packages that answer Home besides the launchers (a Home candidate the guard keeps). */
        final Set<String> homeApps = new LinkedHashSet<>(Collections.singletonList("com.mitv.tvhome.atv"));
        /** Their Home activity's class part. */
        String homeClass = "/.Home";
        final Set<String> refusesDisable = new LinkedHashSet<>();
        final Set<String> refusesEnable = new LinkedHashSet<>();
        final Set<String> tvInputs = new LinkedHashSet<>(Collections.singletonList("com.mediatek.tvinput"));
        final Set<String> hung = new LinkedHashSet<>();
        String preferred = OURS_HOME;
        /** TalkBack is on: the in-use guard keeps it. */
        String accessibility = TALKBACK_SERVICE;
        String accessibilityEnabled = "1";
        String inputMethod = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME";
        String screensaver = "com.google.android.apps.tv.dreamx/.service.Backdrop";
        String handlers = CleanupRulesTest.HANDLERS.replace("com.mitv.tvhome.atv/.SettingsShortcut",
                SETTINGS + "/.Other");
        String device = "twilight";
        String model = "MiTV-AFMU0";
        /** Android forgets Home at the next switch-off. */
        boolean forgetsHome;
        /** The enable_service line does not bring the helper on. */
        boolean helperRefused;
        /** Commands seen. */
        final List<String> commands = new ArrayList<>();

        boolean on(String pkg) {
            return installed.contains(pkg) && !disabled.contains(pkg);
        }

        String home() {
            if (preferred != null && on(HomeSetupCommands.packageOf(preferred))) return preferred;
            if (on(STOCK)) return STOCK_HOME;
            if (on(HELPER)) return HELPER + "/.RecoveryActivity";
            return CHOOSER;
        }

        String answer(String command) {
            commands.add(command);
            if (command.equals(HomeSetupCommands.SDK)) return "34\n";
            if (command.equals(HomeSetupCommands.MODEL)) return model + "\n";
            if (command.equals(HomeSetupCommands.DEVICE)) return device + "\n";
            if (command.equals(HomeSetupCommands.HOME_QUERY)) return "priority=0 preferredOrder=0\n" + home() + "\n";
            if (command.equals(HomeSetupCommands.HOME_LIST)) {
                StringBuilder out = new StringBuilder("activities found:\n");
                if (on(OURS)) out.append("    ").append(OURS_HOME).append('\n');
                if (on(STOCK)) out.append("    ").append(STOCK_HOME).append('\n');
                if (on(HELPER)) out.append("    ").append(HELPER).append("/.RecoveryActivity\n");
                for (String app : homeApps) if (on(app)) out.append("    ").append(app).append(homeClass).append('\n');
                out.append("    com.android.tv.settings/.system.FallbackHome\n");
                return out.toString();
            }
            if (command.equals(HomeSetupCommands.ENABLED_PACKAGES)) return packages(false);
            if (command.equals(HomeSetupCommands.DISABLED_PACKAGES)) return packages(true);
            if (command.equals(HomeSetupCommands.WIFI_OWNERS)) return "cname=android.uid.system:1000\n";
            if (command.equals(HomeSetupCommands.ADB_WIFI)) return "0\n";
            if (command.equals(HomeSetupCommands.FOCUSED_APP)) {
                return "  mFocusedApp=ActivityRecord{1 u0 " + home() + " t1}\n";
            }
            if (command.equals(HomeSetupCommands.HOME_START)) {
                return "Starting: Intent { }\nStatus: ok\nActivity: " + home() + "\nComplete\n";
            }
            if (command.equals(HomeSetupCommands.ACCESSIBILITY_LIST)) return accessibility + "\n";
            if (command.equals(HomeSetupCommands.ACCESSIBILITY_ENABLED)) return accessibilityEnabled + "\n";
            if (command.equals(HomeSetupCommands.INPUT_METHOD)) return inputMethod + "\n";
            if (command.equals(HomeSetupCommands.SCREENSAVER)) return screensaver + "\n";
            if (command.equals(HomeSetupCommands.HANDLERS)) return handlers;
            if (command.startsWith("s=$(getprop ro.build.version.sdk); for p in ")) {
                String names = command.substring(command.indexOf(" for p in ") + 10, command.indexOf("; do "));
                StringBuilder out = new StringBuilder();
                for (String p : names.split(" ")) {
                    if (hung.contains(p)) out.append("HUNG ").append(p).append('\n');
                    else if (tvInputs.contains(p)) out.append(p).append('\n');
                }
                return out.toString();
            }
            if (command.startsWith("pm disable-user --user 0 ")) {
                String pkg = command.substring("pm disable-user --user 0 ".length());
                if (refusesDisable.contains(pkg)) return "";
                disabled.add(pkg);
                if (forgetsHome) preferred = null;
                return "Package " + pkg + " new state: disabled-user\n";
            }
            if (command.startsWith("pm enable --user 0 ") && !command.contains(";")) {
                String pkg = command.substring("pm enable --user 0 ".length());
                if (!refusesEnable.contains(pkg)) disabled.remove(pkg);
                return "Package " + pkg + " new state: enabled\n";
            }
            if (command.equals(HomeSetupCommands.setHome(OURS_HOME))) {
                preferred = OURS_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.enableService(OURS, KEY_HELPER))) {
                if (helperRefused) return "";
                if (!CleanupRules.listed(accessibility, KEY_HELPER)) {
                    accessibility = accessibility.equals("null") || accessibility.isEmpty() ? KEY_HELPER
                            : accessibility + ":" + KEY_HELPER;
                }
                accessibilityEnabled = "1";
                return "";
            }
            if (command.startsWith("settings put secure enabled_accessibility_services '")) {
                String value = command.substring(command.indexOf('\'') + 1, command.lastIndexOf('\''));
                accessibility = value;
                if (command.contains("accessibility_enabled 0")) accessibilityEnabled = "0";
                return "";
            }
            if (command.equals(HomeSetupCommands.stockOnAndHome(STOCK))) {
                disabled.remove(STOCK);
                preferred = STOCK_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.helperOnAndHome(STOCK))) {
                disabled.remove(HELPER);
                preferred = STOCK_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.setStockHome(STOCK))) {
                preferred = STOCK_HOME;
                return "Success\n";
            }
            throw new AssertionError("unexpected command: " + command);
        }

        private String packages(boolean off) {
            StringBuilder out = new StringBuilder();
            for (String pkg : installed) {
                if (disabled.contains(pkg) == off) out.append("package:").append(pkg).append('\n');
            }
            return out.toString();
        }
    }

    /** A shell on the box that breaks at command {@code index} (from 0), after the TV ran it or before. */
    static final class Breaking implements Shell {
        private final BoxTv tv;
        private final int index;
        private final boolean afterRunning;
        int count;

        Breaking(BoxTv tv, int index, boolean afterRunning) {
            this.tv = tv;
            this.index = index;
            this.afterRunning = afterRunning;
        }

        @Override
        public Result run(String command) throws IOException {
            int n = count++;
            if (n > index) throw new IOException("connection lost");
            if (n == index) {
                if (afterRunning) tv.answer(command);
                throw new IOException("connection lost");
            }
            return new Result(0, tv.answer(command), "");
        }

        @Override
        public void close() {
        }
    }

    private Shell shell() {
        return new ScriptedShell(tv::answer);
    }

    private CleanupRun cleanup(Shell shell) {
        return new CleanupRun(shell, store, models, OURS, OURS_HOME, KEY_HELPER, HELPERS, stages::add, log::add,
                waits::add);
    }

    private HomeSetupRun setupRun(Shell shell) {
        return new HomeSetupRun(shell, takeover, OURS, OURS_HOME, stages::add, log::add, waits::add, cleanup(shell));
    }

    private void offered() throws IOException {
        store.offer(FOLDER);
    }

    /** The list the guards leave on the box: the first two of the list (atv is Home, TalkBack used, tvinput kept). */
    static final List<String> CLEANED = Arrays.asList("com.miui.tv.analytics", "com.xiaomi.statistic",
            "com.xm.webcontent");

    // ---- the run ----

    @Test
    public void theRunSwitchesOffTheGuardedListOneByOneAndSetsUpTheButtons() throws IOException {
        offered();
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        for (String pkg : CLEANED) assertTrue(pkg, tv.disabled.contains(pkg));
        assertTrue("a Home candidate stays", tv.on("com.mitv.tvhome.atv"));
        assertTrue("TalkBack, in use, stays", tv.on(TALKBACK));
        assertTrue("the TV input layer stays", tv.on("com.mediatek.tvinput"));
        assertTrue("an unticked group stays", tv.on("com.xiaomi.mitv.smartshare"));
        assertTrue(tv.on(SETTINGS));
        assertEquals(OURS_HOME, tv.home());
        assertEquals("TalkBack kept, our key helper added after it", TALKBACK_SERVICE + ":" + KEY_HELPER,
                tv.accessibility);
        assertEquals("1", tv.accessibilityEnabled);
        assertFalse("HomeKeyService is not switched on", tv.accessibility.contains("HomeKeyService"));
        CleanupState done = store.read();
        assertEquals(CleanupState.Journal.DONE, done.journal());
        assertEquals(3, done.off());
        assertEquals(0, done.refused());
        assertEquals(CLEANED, done.switchedOff());
        assertEquals(Collections.singletonList(HomeSetupRun.WAIT_FOR_PACKAGE_WRITES_MS), waits);
        assertEquals(Arrays.asList(HomeSetupRun.Stage.CLEANUP_CHECKING, HomeSetupRun.Stage.CLEANUP_SWITCHING,
                HomeSetupRun.Stage.CLEANUP_HOME, HomeSetupRun.Stage.CLEANUP_BUTTONS,
                HomeSetupRun.Stage.CLEANUP_VERIFYING), stages);
    }

    @Test
    public void oneCommandPerPackageEachAfterItsRecordAndOnlyReadOnlyCommandsBefore() throws IOException {
        offered();
        List<String> seen = new ArrayList<>();
        Shell recording = new Shell() {
            @Override
            public Result run(String command) {
                if (command.startsWith("pm disable-user")) {
                    String pkg = command.substring(command.lastIndexOf(' ') + 1);
                    assertTrue("recorded as sent before the command", store.read().switchedOff().contains(pkg));
                }
                seen.add(command);
                return new Result(0, tv.answer(command), "");
            }

            @Override
            public void close() {
            }
        };
        cleanup(recording).run(Collections.emptyList());
        int first = -1;
        for (int i = 0; i < seen.size(); i++) {
            if (seen.get(i).startsWith("pm disable-user")) {
                if (first < 0) first = i;
                assertFalse("one package per call", seen.get(i).contains(";"));
            }
        }
        for (String command : seen.subList(0, first)) {
            assertTrue("read only before the first change: " + command, command.startsWith("getprop")
                    || command.startsWith("cmd package ") || command.startsWith("pm list packages")
                    || command.startsWith("dumpsys ") || command.startsWith("settings get")
                    || command.startsWith("s=$(getprop"));
            assertFalse(command.startsWith("am "));
        }
    }

    @Test
    public void aTickedGroupIsSwitchedOffToo() throws IOException {
        offered();
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.singletonList("casting")));
        assertTrue(tv.disabled.contains("com.xiaomi.mitv.smartshare"));
        assertTrue(tv.disabled.contains("com.xiaomi.wfdsinkhelperservice"));
        assertTrue(tv.on("com.mitv.gallery"));
        assertEquals(Collections.singletonList("casting"), store.read().groups());
        assertEquals(5, store.read().off());
    }

    @Test
    public void theHandlerAndHungGuardsKeepTheirPackages() throws IOException {
        offered();
        tv.handlers = tv.handlers.replace(SETTINGS + "/.Other", "com.xm.webcontent/.Settings");
        tv.hung.add("com.xiaomi.statistic");
        cleanup(shell()).run(Collections.emptyList());
        assertTrue("answers android.settings.SETTINGS", tv.on("com.xm.webcontent"));
        assertTrue("its dump was switched off by the watchdog", tv.on("com.xiaomi.statistic"));
        assertEquals(Collections.singletonList("com.miui.tv.analytics"), store.read().switchedOff());
    }

    @Test
    public void noSettingsAppInTheHandlersAnswerStopsWithNothingChanged() throws IOException {
        offered();
        tv.handlers = "==\n";
        assertEquals(Outcome.INTERRUPTED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue("still offered", store.read().offered());
        for (String pkg : CLEANED) assertTrue(tv.on(pkg));
    }

    @Test
    public void anotherModelIsRefusedAndNotOfferedAgain() throws IOException {
        offered();
        tv.model = "MiTV-AFMU1";
        assertEquals(Outcome.CLEANUP_REFUSED, cleanup(shell()).run(Collections.emptyList()));
        assertEquals(CleanupState.Journal.DECLINED, store.read().journal());
        for (String pkg : CLEANED) assertTrue(tv.on(pkg));
    }

    @Test
    public void homeNotOursStopsWithNothingChangedAndTheOfferKept() throws IOException {
        offered();
        tv.preferred = null;
        assertEquals(Outcome.INTERRUPTED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue("still offered", store.read().offered());
        for (String pkg : CLEANED) assertTrue(tv.on(pkg));
    }

    /** A run on a shell where {@code failing} ends with exit code 1 and prints nothing. */
    private Outcome runWithFailing(String... failing) {
        ScriptedShell shell = new ScriptedShell(tv::answer);
        shell.failing.addAll(Arrays.asList(failing));
        return cleanup(shell).run(Collections.emptyList());
    }

    private void assertNothingChangedAndStillOffered() {
        assertTrue("still offered", store.read().offered());
        assertTrue("TalkBack, on, stays", tv.on(TALKBACK));
        for (String pkg : CLEANED) assertTrue(pkg, tv.on(pkg));
        for (String command : tv.commands) assertFalse(command, command.startsWith("pm disable-user"));
    }

    @Test
    public void aFailedReadOfWhatTheViewerUsesStopsWithTalkBackOn() throws IOException {
        for (String failing : new String[]{HomeSetupCommands.ACCESSIBILITY_LIST, HomeSetupCommands.INPUT_METHOD,
                HomeSetupCommands.SCREENSAVER}) {
            make();
            offered();
            assertEquals(failing, Outcome.INTERRUPTED, runWithFailing(failing));
            assertNothingChangedAndStillOffered();
        }
    }

    @Test
    public void aMalformedReadOfWhatTheViewerUsesStops() throws IOException {
        offered();
        tv.accessibility = "talkback";
        assertEquals(Outcome.INTERRUPTED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue("still offered", store.read().offered());
        for (String pkg : CLEANED) assertTrue(pkg, tv.on(pkg));
    }

    @Test
    public void anEmptyAccessibilityListAfterOurPutBackIsNothingInUseAndTheRunGoesOn() throws IOException {
        // The box's answers after our own put-back took our helper out (captured 7 Dec 2026).
        for (String empty : new String[]{""}) {
            make();
            offered();
            tv.accessibility = empty;
            tv.accessibilityEnabled = "0";
            tv.screensaver = "null";
            assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
            for (String pkg : CLEANED) assertTrue(pkg, tv.disabled.contains(pkg));
            assertTrue("TalkBack is not in use: the list switches it off", tv.disabled.contains(TALKBACK));
            assertEquals(KEY_HELPER, tv.accessibility);
            assertEquals("1", tv.accessibilityEnabled);
        }
    }

    @Test
    public void ourHelperOnAloneIsTheBoxsListAndTalkBackListedIsKept() throws IOException {
        offered();
        tv.accessibility = KEY_HELPER;
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        assertEquals(KEY_HELPER, tv.accessibility);
        make();
        offered();
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue("TalkBack listed: kept", tv.on(TALKBACK));
    }

    @Test
    public void aFailedHomeListStopsWithNothingChanged() throws IOException {
        offered();
        assertEquals(Outcome.INTERRUPTED, runWithFailing(HomeSetupCommands.HOME_LIST));
        assertNothingChangedAndStillOffered();
    }

    @Test
    public void aHandlerWhoseClassHoldsADollarIsKept() throws IOException {
        offered();
        tv.handlers = tv.handlers.replace(SETTINGS + "/.Other", "com.xm.webcontent/com.xm.webcontent.Main$Settings");
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue(tv.on("com.xm.webcontent"));
    }

    @Test
    public void aHomeCandidateWhoseClassHoldsADollarIsKept() throws IOException {
        offered();
        tv.homeApps.add("com.miui.tv.analytics");
        tv.homeClass = "/.Home$Inner";
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        assertTrue(tv.on("com.miui.tv.analytics"));
    }

    @Test
    public void recoveryRunsTheGuardsAgainBeforeSendingAnything() throws IOException {
        // Started while TalkBack was off; TalkBack is on now: it is not switched off.
        offered();
        store.started(Collections.emptyList(), Arrays.asList(CLEANED.get(0), TALKBACK));
        assertEquals(Outcome.CLEANED, setupRun(shell()).recover(5));
        assertTrue(tv.disabled.contains(CLEANED.get(0)));
        assertTrue("in use now: kept", tv.on(TALKBACK));
        assertEquals(1, store.read().off());
        assertEquals(1, store.read().refused());
    }

    @Test
    public void recoveryWithAFailedGuardReadSendsNothing() throws IOException {
        offered();
        store.started(Collections.emptyList(), CLEANED);
        ScriptedShell shell = new ScriptedShell(tv::answer);
        shell.failing.add(HomeSetupCommands.ACCESSIBILITY_LIST);
        assertEquals(Outcome.INTERRUPTED, setupRun(shell).recover(5));
        for (String pkg : CLEANED) assertTrue(pkg, tv.on(pkg));
        assertEquals(CleanupState.Journal.STARTED, store.read().journal());
    }

    @Test
    public void aCorePackageRefusesTheWholeRun() throws IOException {
        models = CleanupModels.parse(ASSET.replace("com.xm.webcontent", "com.android.providers.settings"));
        tv.installed.add("com.android.providers.settings");
        offered();
        assertEquals(Outcome.CLEANUP_REFUSED, cleanup(shell()).run(Collections.emptyList()));
        for (String pkg : CLEANED.subList(0, 2)) assertTrue(tv.on(pkg));
        for (String command : tv.commands) assertFalse(command, command.startsWith("pm disable-user"));
    }

    @Test
    public void nothingOfferedRunsNothing() {
        assertEquals(Outcome.NOTHING, cleanup(shell()).run(Collections.emptyList()));
        assertTrue(tv.commands.isEmpty());
    }

    @Test
    public void everyPackageRefusedStopsBeforeHomeAndTheButtons() throws IOException {
        offered();
        tv.refusesDisable.addAll(CLEANED);
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        CleanupState done = store.read();
        assertEquals(CleanupState.Journal.DONE, done.journal());
        assertEquals(0, done.off());
        assertEquals(3, done.refused());
        assertEquals(TALKBACK_SERVICE, tv.accessibility);
        assertFalse(tv.commands.contains(HomeSetupCommands.HOME_START));
    }

    @Test
    public void onlyTheReadBackCounts() throws IOException {
        offered();
        tv.refusesDisable.add("com.xiaomi.statistic");
        cleanup(shell()).run(Collections.emptyList());
        assertEquals(2, store.read().off());
        assertEquals(1, store.read().refused());
        assertEquals("the record still says it was sent: the put-back switches it on", CLEANED,
                store.read().switchedOff());
    }

    @Test
    public void homeForgottenIsSetAgainAndChecked() throws IOException {
        offered();
        tv.forgetsHome = true;
        assertEquals(Outcome.CLEANED, cleanup(shell()).run(Collections.emptyList()));
        assertEquals(OURS_HOME, tv.home());
        assertTrue(tv.commands.contains(HomeSetupCommands.setHome(OURS_HOME)));
        assertTrue(tv.commands.contains(HomeSetupCommands.HOME_START));
    }

    @Test
    public void withTalkBackOffItIsSwitchedOffAsTheListSays() throws IOException {
        offered();
        tv.accessibility = "null";
        tv.accessibilityEnabled = "0";
        cleanup(shell()).run(Collections.emptyList());
        assertTrue(tv.disabled.contains(TALKBACK));
        assertEquals(KEY_HELPER, tv.accessibility);
        assertEquals("1", tv.accessibilityEnabled);
    }

    @Test
    public void aHelperAlreadyListedIsWrittenBackNotAddedTwice() throws IOException {
        offered();
        tv.accessibility = KEY_HELPER + ":" + TALKBACK_SERVICE;
        cleanup(shell()).run(Collections.emptyList());
        assertEquals(KEY_HELPER + ":" + TALKBACK_SERVICE, tv.accessibility);
        String line = HomeSetupCommands.enableService(OURS, KEY_HELPER);
        assertTrue(line.contains("settings put secure accessibility_enabled 0; sleep 1;"));
        assertTrue(line.contains("appops write-settings"));
        assertTrue(line.contains("AUTO_START allow") && line.contains("APP_AUTO_START allow"));
    }

    // ---- interruptions ----

    @Test
    public void anInterruptionAtEveryPointOfTheRunIsFinishedFromTheRecord() throws IOException {
        offered();
        List<String> complete = new ArrayList<>();
        {
            // Count the commands of a whole run on a copy of the box.
            BoxTv copy = new BoxTv();
            File other = temp.newFolder();
            CleanupStore otherStore = new CleanupStore(other);
            otherStore.offer(FOLDER);
            new CleanupRun(new ScriptedShell(copy::answer), otherStore, models, OURS, OURS_HOME, KEY_HELPER, HELPERS,
                    null, line -> { }, ms -> { }).run(Collections.emptyList());
            complete.addAll(copy.commands);
        }
        for (int at = 0; at < complete.size(); at++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                make();
                offered();
                Outcome first = cleanup(new Breaking(tv, at, afterRunning)).run(Collections.emptyList());
                String where = "broken at " + at + (afterRunning ? " after" : " before") + ": " + complete.get(at);
                assertEquals(where, Outcome.INTERRUPTED, first);
                CleanupState record = store.read();
                if (record.offered()) {
                    // Before "started": nothing was switched off; the offer stays.
                    for (String pkg : CLEANED) assertTrue(where, tv.on(pkg));
                    continue;
                }
                assertEquals(where, CleanupState.Journal.STARTED, record.journal());
                for (String pkg : tv.disabled) {
                    if (!pkg.equals(STOCK) && !pkg.equals(HELPER)) {
                        assertTrue(where + ": recorded before it was switched off",
                                record.switchedOff().contains(pkg));
                    }
                }
                // The next open: recovery finishes it.
                assertEquals(where, Outcome.CLEANED, setupRun(shell()).recover(5));
                for (String pkg : CLEANED) assertTrue(where, tv.disabled.contains(pkg));
                assertEquals(where, CleanupState.Journal.DONE, store.read().journal());
                assertEquals(where, OURS_HOME, tv.home());
                assertTrue(where, CleanupRules.listed(tv.accessibility, KEY_HELPER));
            }
        }
    }

    @Test
    public void recoveryChecksHomeFirstAndSetsItWhenAndroidForgotIt() throws IOException {
        offered();
        store.started(Collections.emptyList(), CLEANED);
        store.sent(CLEANED.get(0));
        tv.disabled.add(CLEANED.get(0));
        tv.preferred = null;
        assertEquals(Outcome.CLEANED, setupRun(shell()).recover(5));
        int setHome = tv.commands.indexOf(HomeSetupCommands.setHome(OURS_HOME));
        int firstSwitch = tv.commands.indexOf(HomeSetupCommands.disableUser(CLEANED.get(1)));
        assertTrue(setHome >= 0 && setHome < firstSwitch);
        assertEquals(3, store.read().off());
    }

    @Test
    public void theTakeoversOfferAgainIsNotTakenWhileTheCleanUpHoldsApps() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        // A firmware update brought the stock launcher back as Home.
        tv.disabled.remove(STOCK);
        tv.preferred = STOCK_HOME;
        assertEquals(Outcome.NOTHING, setupRun(shell()).recover(5));
        assertEquals("the put-back row stays", HomeSetupState.Journal.DONE, takeover.read().journal());
        assertEquals(HomeSetupRules.Recovery.NOTHING, HomeSetupRules.recover(takeover.read(),
                new TvFactsReader(shell()).read(), OURS, 5, true));
        assertEquals(HomeSetupRules.Recovery.OFFER_AGAIN, HomeSetupRules.recover(takeover.read(),
                new TvFactsReader(shell()).read(), OURS, 5, false));
    }

    // ---- the offer with the takeover's "done" ----

    @Test
    public void theOfferIsWrittenWithTheTakeoversDoneOnATaggedModelOnly() throws IOException {
        cleanup(shell()).offer(new TvFactsReader(shell()).read());
        assertTrue(store.read().offered());
        assertEquals(FOLDER, store.read().folder());
        make();
        tv.device = "another";
        cleanup(shell()).offer(new TvFactsReader(shell()).read());
        assertEquals(CleanupState.EMPTY, store.read());
    }

    @Test
    public void noOfferOverARecordThatHoldsApps() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        cleanup(shell()).offer(new TvFactsReader(shell()).read());
        assertEquals(CleanupState.Journal.DONE, store.read().journal());
    }

    // ---- the put-back ----

    @Test
    public void thePutBackPutsTheCleanUpBackFirstAndHomeLast() throws IOException {
        offered();
        cleanup(shell()).run(Collections.singletonList("casting"));
        // Something the viewer switched on since stays.
        tv.accessibility = tv.accessibility + ":com.example.app/com.example.app.Outer$Inner";
        tv.commands.clear();
        assertEquals(Outcome.PUT_BACK, setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false));
        for (String pkg : store.read().switchedOff()) assertTrue(pkg, tv.on(pkg));
        assertEquals(TALKBACK_SERVICE + ":com.example.app/com.example.app.Outer$Inner", tv.accessibility);
        assertEquals("1", tv.accessibilityEnabled);
        assertEquals(CleanupState.Journal.PUT_BACK, store.read().journal());
        assertEquals(HomeSetupState.Journal.PUT_BACK, takeover.read().journal());
        assertEquals(STOCK_HOME, tv.home());
        int lastEnable = -1;
        for (int i = 0; i < tv.commands.size(); i++) {
            if (tv.commands.get(i).startsWith("pm enable --user 0 com.")
                    && !tv.commands.get(i).contains(STOCK) && !tv.commands.get(i).contains(HELPER)) {
                lastEnable = i;
            }
        }
        int stockOn = tv.commands.indexOf(HomeSetupCommands.stockOnAndHome(STOCK));
        assertTrue("the clean-up's apps before the stock launcher", lastEnable >= 0 && lastEnable < stockOn);
        String put = null;
        for (String c : tv.commands) if (c.startsWith("settings put secure enabled_accessibility_services")) put = c;
        assertNotNull(put);
        assertTrue("a $ in a component is quoted", put.contains("'") && put.contains("Outer$Inner"));
    }

    @Test
    public void theLastHelperOutSwitchesAccessibilityOff() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        assertEquals(TALKBACK_SERVICE + ":" + KEY_HELPER, tv.accessibility);
        tv.accessibility = KEY_HELPER + ":" + HOME_HELPER;
        setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false);
        assertEquals("", tv.accessibility);
        assertEquals("0", tv.accessibilityEnabled);
    }

    @Test
    public void anAppThatStaysOffStopsThePutBackBeforeHome() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        tv.refusesEnable.add(CLEANED.get(1));
        assertEquals(Outcome.PUT_BACK_STOPPED, setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false));
        assertEquals("OwnYourTV is still Home", OURS_HOME, tv.home());
        assertTrue("the stock launcher is still off", tv.disabled.contains(STOCK));
        assertEquals(CleanupState.Journal.PUTTING_BACK, store.read().journal());
        assertEquals("written first, with why", HomeSetupState.Journal.PUTTING_BACK, takeover.read().journal());
        assertEquals(HomeSetupState.Reason.ASKED, takeover.read().reason());
        // The next open finishes it, as the put-back the viewer asked for.
        tv.refusesEnable.clear();
        assertEquals(Outcome.PUT_BACK, setupRun(shell()).recover(5));
        assertEquals(STOCK_HOME, tv.home());
        assertEquals(CleanupState.Journal.PUT_BACK, store.read().journal());
        assertEquals(HomeSetupState.Reason.ASKED, takeover.read().reason());
    }

    @Test
    public void aPutBackStoppedInTheCleanUpsPartWithItsTakeoverRecordStillDoneEndsAsAsked() throws IOException {
        // The takeover's "putting back" was not written (a full disk): the clean-up's own record says so.
        offered();
        cleanup(shell()).run(Collections.emptyList());
        store.journal(CleanupState.Journal.PUTTING_BACK);
        assertEquals(HomeSetupState.Journal.DONE, takeover.read().journal());
        assertEquals(Outcome.PUT_BACK, setupRun(shell()).recover(5));
        assertEquals("the put-back the viewer asked for, not a failed takeover (board 11b, not 11c)",
                HomeSetupState.Reason.ASKED, takeover.read().reason());
        for (String pkg : CLEANED) assertTrue(pkg, tv.on(pkg));
        assertEquals(STOCK_HOME, tv.home());
    }

    @Test
    public void anInterruptionAfterTheCleanUpsPartAndBeforeHomeIsFinished() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        ScriptedShell broken = new ScriptedShell(tv::answer);
        ScriptedShell counting = new ScriptedShell(command -> {
            if (command.equals(HomeSetupCommands.stockOnAndHome(STOCK))) return null;
            return tv.answer(command);
        });
        assertEquals(Outcome.INTERRUPTED, setupRun(counting).putBack(HomeSetupState.Reason.ASKED, false));
        assertEquals(CleanupState.Journal.PUT_BACK, store.read().journal());
        assertEquals(HomeSetupState.Journal.PUTTING_BACK, takeover.read().journal());
        assertEquals(OURS_HOME, tv.home());
        assertEquals(Outcome.PUT_BACK, setupRun(broken).recover(5));
        assertEquals(STOCK_HOME, tv.home());
        assertEquals(HomeSetupState.Reason.ASKED, takeover.read().reason());
    }

    @Test
    public void anInterruptionAtEveryPointOfThePutBackIsFinishedByTheNextOpen() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        List<String> complete;
        {
            BoxTv copy = copyOfTv();
            ScriptedShell counting = new ScriptedShell(copy::answer);
            File other = temp.newFolder();
            copyRecords(other);
            new HomeSetupRun(counting, new HomeSetupStore(other), OURS, OURS_HOME, null, line -> { }, ms -> { },
                    new CleanupRun(counting, new CleanupStore(other), models, OURS, OURS_HOME, KEY_HELPER, HELPERS,
                            null, line -> { }, ms -> { })).putBack(HomeSetupState.Reason.ASKED, false);
            complete = copy.commands;
        }
        for (int at = 0; at < complete.size(); at++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                make();
                offered();
                cleanup(shell()).run(Collections.emptyList());
                String where = "broken at " + at + (afterRunning ? " after" : " before") + ": " + complete.get(at);
                Breaking broken = new Breaking(tv, at, afterRunning);
                Outcome first = setupRun(broken).putBack(HomeSetupState.Reason.ASKED, false);
                assertEquals(where, Outcome.INTERRUPTED, first);
                assertFalse(where + ": never the dangerous state", tv.disabled.contains(STOCK) && tv.on(HELPER));
                Outcome next = setupRun(shell()).recover(5);
                assertEquals(where, Outcome.PUT_BACK, next);
                for (String pkg : CLEANED) assertTrue(where, tv.on(pkg));
                assertFalse(where, CleanupRules.listed(tv.accessibility, KEY_HELPER));
                assertEquals(where, STOCK_HOME, tv.home());
                assertEquals(where, CleanupState.Journal.PUT_BACK, store.read().journal());
                assertEquals(where, HomeSetupState.Reason.ASKED, takeover.read().reason());
            }
        }
    }

    @Test
    public void withoutAReadableRecordThePutBackSwitchesTheModelsAppsOnAndSaysSo() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        Files.write(new File(dir, CleanupStore.FILE).toPath(), "{ cut".getBytes(StandardCharsets.UTF_8));
        assertEquals(Outcome.PUT_BACK, setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false));
        for (String pkg : CLEANED) assertTrue(pkg, tv.on(pkg));
        assertFalse(CleanupRules.listed(tv.accessibility, KEY_HELPER));
        assertTrue(store.read().notesLost());
        assertEquals(STOCK_HOME, tv.home());
    }

    @Test
    public void aKeptOfferHasNoPutBackPart() throws IOException {
        offered();
        store.declined();
        assertEquals(Outcome.PUT_BACK, setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false));
        assertEquals(TALKBACK_SERVICE, tv.accessibility);
        assertEquals(CleanupState.Journal.DECLINED, store.read().journal());
        for (String command : tv.commands) assertFalse(command, command.startsWith("settings put"));
    }

    @Test
    public void theLogSaysCountsNeverNamesOrOutputs() throws IOException {
        offered();
        cleanup(shell()).run(Collections.emptyList());
        setupRun(shell()).putBack(HomeSetupState.Reason.ASKED, false);
        for (String line : log) {
            assertFalse(line, line.contains("com.") || line.contains("/") || line.contains("package:"));
        }
    }

    private BoxTv copyOfTv() {
        BoxTv copy = new BoxTv();
        copy.disabled.clear();
        copy.disabled.addAll(tv.disabled);
        copy.accessibility = tv.accessibility;
        copy.accessibilityEnabled = tv.accessibilityEnabled;
        copy.preferred = tv.preferred;
        return copy;
    }

    private void copyRecords(File other) throws IOException {
        for (String name : new String[]{HomeSetupStore.STATE, CleanupStore.FILE}) {
            Files.copy(new File(dir, name).toPath(), new File(other, name).toPath());
        }
    }
}

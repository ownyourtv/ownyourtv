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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.ownyourtv.setup.HomeSetupRun.Outcome;
import static com.ownyourtv.setup.HomeSetupState.Journal;
import static com.ownyourtv.setup.HomeSetupState.Reason;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The sequence against a stand-in TV that keeps its own package states and answers the commands as a Google TV does
 * (the stock launcher wins Home while it is on; the setup helper's recovery screen takes Home when the stock launcher
 * is off and it is on; {@code set-home-activity} counts only then). The guarded line is interpreted here by its
 * meaning; tests/test_home_setup_guard_line.py runs its real text in a real shell.
 */
public class HomeSetupRunTest {
    static final String OURS = "com.ownyourtv.launcher";
    static final String OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity";
    static final String STOCK = "com.google.android.apps.tv.launcherx";
    static final String STOCK_HOME = "com.google.android.apps.tv.launcherx/.home.HomeActivity";
    static final String HELPER = StockLaunchers.SETUP_HELPER;
    static final String HELPER_HOME = HELPER + "/.MainActivity";
    static final String HELPER_RECOVERY = HELPER + "/.RecoveryActivity";

    static final String LOCATION = "ACCESS_FINE_LOCATION";
    static final String INSTALL = "REQUEST_INSTALL_PACKAGES";
    static final String SECURE = "WRITE_SECURE_SETTINGS";
    static final List<String> PERMISSIONS = Arrays.asList(LOCATION, INSTALL, SECURE);

    /** The three permissions given. */
    static final List<String> GIVE = Arrays.asList(
            HomeSetupCommands.grantLocation(OURS),
            HomeSetupCommands.allowInstall(OURS),
            HomeSetupCommands.grantSecureSettings(OURS));
    /** The three permissions read back. */
    static final List<String> READ_BACK = Arrays.asList(
            HomeSetupCommands.readLocation(OURS),
            HomeSetupCommands.readInstall(OURS),
            HomeSetupCommands.readSecureSettings(OURS));
    /** The start check, the permissions given and read back, and the compile, in order. */
    static final List<String> BEFORE = join(join(join(
            Collections.singletonList(HomeSetupCommands.startCheck(OURS_HOME)), GIVE), READ_BACK),
            Collections.singletonList(HomeSetupCommands.compile(OURS)));
    /** The first phase on a TV with the setup helper on: then the restart. */
    static final List<String> HELPER_PHASE = join(BEFORE, Arrays.asList(
            HomeSetupCommands.HELPER_SWITCH_OFF,
            HomeSetupCommands.DISABLED_PACKAGES));
    /** {@link TvFactsReader#read()}, in order. */
    static final List<String> READ = Arrays.asList(
            HomeSetupCommands.SDK, HomeSetupCommands.MODEL, HomeSetupCommands.DEVICE, HomeSetupCommands.HOME_QUERY,
            HomeSetupCommands.HOME_LIST, HomeSetupCommands.ENABLED_PACKAGES, HomeSetupCommands.DISABLED_PACKAGES,
            HomeSetupCommands.WIFI_OWNERS, HomeSetupCommands.ADB_WIFI, HomeSetupCommands.FOCUSED_APP);
    /** The guarded line and the checks. */
    static final List<String> SWITCH = Arrays.asList(
            HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME),
            HomeSetupCommands.HOME_QUERY,
            HomeSetupCommands.HOME_START,
            HomeSetupCommands.FOCUSED_APP);
    /** The second phase, after the restart: the TV read, the start check and the read-back once more, the switch. */
    static final List<String> AFTER_RESTART = join(join(join(READ,
            Collections.singletonList(HomeSetupCommands.startCheck(OURS_HOME))), READ_BACK), SWITCH);
    /** A TV where no restart comes first: one phase. */
    static final List<String> ONE_PHASE = join(BEFORE, SWITCH);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private HomeSetupStore store;
    private FakeTv tv;
    private final List<String> log = new ArrayList<>();
    private final List<HomeSetupRun.Stage> stages = new ArrayList<>();
    private final List<Long> waits = new ArrayList<>();

    @Before
    public void make() throws IOException {
        store = new HomeSetupStore(new File(temp.newFolder(), "oytv-setup"));
        tv = new FakeTv();
        waits.clear();
    }

    private static List<String> join(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return Collections.unmodifiableList(out);
    }

    /** A stand-in Google TV box. */
    static final class FakeTv {
        final Set<String> disabled = new HashSet<>();
        String preferred;
        /** A package {@code pm disable-user} refuses. */
        final Set<String> refusesDisable = new HashSet<>();
        /** A package {@code pm enable} does not bring back (Home is then not the stock one). */
        final Set<String> refusesEnable = new HashSet<>();
        boolean startCheckFails;
        boolean compileFails;
        boolean focusElsewhere;
        String adbWifi = "0";
        String focusOverride;
        /** The guarded line stops after this many of its parts (1 or 2): a shell killed inside it. */
        int guardedPartsRun = 2;
        boolean helperInstalled = true;
        /** The permissions OwnYourTV has, by Android's names, for the TV's user 0. */
        final Set<String> given = new HashSet<>();
        /** Those a second Android user of the TV has. */
        final Set<String> givenToUser10 = new HashSet<>();
        /** How many more times the TV refuses a permission. Its line still prints its marker, as on a real TV. */
        final Map<String, Integer> refusals = new HashMap<>();

        void give(String permission) {
            int left = refusals.getOrDefault(permission, 0);
            if (left > 0) {
                refusals.put(permission, left - 1);
            } else {
                given.add(permission);
            }
        }

        /** {@code dumpsys package} of OwnYourTV, as a Google TV on Android 14 with a second user prints it. */
        String dump() {
            return "Activity Resolver Table:\n"
                    + "Preferred Activities User 0:\n"
                    + "  Non-Data Actions:\n"
                    + "Packages:\n"
                    + "  Package [" + OURS + "] (8e7f1b4):\n"
                    + "    requested permissions:\n"
                    + "      android.permission.ACCESS_FINE_LOCATION\n"
                    + "      android.permission.WRITE_SECURE_SETTINGS\n"
                    + "    install permissions:\n"
                    + "      android.permission.WRITE_SECURE_SETTINGS: granted=" + given.contains(SECURE) + "\n"
                    + "      android.permission.WRITE_SECURE_SETTINGS: granted=" + givenToUser10.contains(SECURE)
                    + ", userId=10\n"
                    + "    User 0: ceDataInode=26628 installed=true hidden=false\n"
                    + "      runtime permissions:\n"
                    + "        android.permission.ACCESS_FINE_LOCATION: granted=" + given.contains(LOCATION)
                    + ", flags=[ USER_SENSITIVE_WHEN_GRANTED]\n"
                    + "    User 10: ceDataInode=0 installed=true hidden=false\n"
                    + "      runtime permissions:\n"
                    + "        android.permission.ACCESS_FINE_LOCATION: granted=" + givenToUser10.contains(LOCATION)
                    + "\n"
                    + "Queries:\n"
                    + "    User 0:\n";
        }

        List<String> candidates() {
            List<String> out = new ArrayList<>();
            if (!disabled.contains(STOCK)) out.add(STOCK_HOME);
            if (helperInstalled && !disabled.contains(HELPER)) {
                out.add(HELPER_HOME);
                out.add(HELPER_RECOVERY);
            }
            out.add(OURS_HOME);
            out.add("com.android.tv.settings/.system.FallbackHome");
            return out;
        }

        String home() {
            // Google TV: the stock launcher wins while it is on, then the helper's recovery screen; with both off,
            // OwnYourTV is the only launcher left (the settings app's fallback ranks below it).
            if (!disabled.contains(STOCK)) return STOCK_HOME;
            if (helperInstalled && !disabled.contains(HELPER)) return HELPER_RECOVERY;
            return OURS_HOME;
        }

        boolean dangerous() {
            return disabled.contains(STOCK) && helperInstalled && !disabled.contains(HELPER);
        }

        void disable(String pkg) {
            if (!refusesDisable.contains(pkg)) disabled.add(pkg);
        }

        void enable(String pkg) {
            if (!refusesEnable.contains(pkg)) disabled.remove(pkg);
        }

        String answer(String command) {
            if (command.equals(HomeSetupCommands.HOME_QUERY)) return "priority=0 preferredOrder=0\n" + home() + "\n";
            if (command.equals(HomeSetupCommands.HOME_LIST)) return list();
            if (command.equals(HomeSetupCommands.FOCUSED_APP)) {
                String focus = focusOverride != null ? focusOverride : focusElsewhere ? STOCK_HOME : home();
                return "  mFocusedApp=ActivityRecord{1 u0 " + focus + " t1}\n";
            }
            if (command.equals(HomeSetupCommands.HOME_START)) {
                return "Starting: Intent { }\nStatus: ok\nActivity: " + home() + "\nComplete\n";
            }
            if (command.equals(HomeSetupCommands.startCheck(OURS_HOME))) {
                return startCheckFails ? "Error: Activity not started\n"
                        : "Status: ok\nActivity: " + OURS_HOME + "\nComplete\n";
            }
            if (command.equals(HomeSetupCommands.grantLocation(OURS))) {
                give(LOCATION);
                return "location-granted\n";
            }
            if (command.equals(HomeSetupCommands.allowInstall(OURS))) {
                give(INSTALL);
                return "install-allowed\n";
            }
            if (command.equals(HomeSetupCommands.grantSecureSettings(OURS))) {
                give(SECURE);
                return "secure-settings-granted\n";
            }
            if (command.equals(HomeSetupCommands.readLocation(OURS))
                    || command.equals(HomeSetupCommands.readSecureSettings(OURS))) {
                return filtered(command, dump());
            }
            if (command.equals(HomeSetupCommands.readInstall(OURS))) {
                return given.contains(INSTALL) ? "REQUEST_INSTALL_PACKAGES: allow; time=+3s120ms ago\n"
                        : "No operations.\nDefault mode: default\n";
            }
            if (command.equals(HomeSetupCommands.compile(OURS))) return compileFails ? "Failure\n" : "Success\n";
            if (command.equals(HomeSetupCommands.HELPER_SWITCH_OFF)) {
                if (refusesDisable.contains(HELPER)) return "";
                disable(HELPER);
                return "Package " + HELPER + " new state: disabled-user\n";
            }
            if (command.equals(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME))) return guarded();
            if (command.equals(HomeSetupCommands.setHome(OURS_HOME))) {
                preferred = OURS_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.stockOnAndHome(STOCK))) {
                enable(STOCK);
                preferred = STOCK_HOME;
                return "Package " + STOCK + " new state: enabled\nSuccess\n";
            }
            if (command.equals(HomeSetupCommands.helperOnAndHome(STOCK))) {
                enable(HELPER);
                preferred = STOCK_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.setStockHome(STOCK))) {
                preferred = STOCK_HOME;
                return "Success\n";
            }
            if (command.equals(HomeSetupCommands.SDK)) return "34\n";
            if (command.equals(HomeSetupCommands.MODEL)) return "MiTV-AFMU0\n";
            if (command.equals(HomeSetupCommands.DEVICE)) return "twilight\n";
            if (command.equals(HomeSetupCommands.ENABLED_PACKAGES)) {
                StringBuilder out = new StringBuilder("package:" + OURS + "\n");
                if (!disabled.contains(STOCK)) out.append("package:").append(STOCK).append('\n');
                if (helperInstalled && !disabled.contains(HELPER)) out.append("package:").append(HELPER).append('\n');
                return out.toString();
            }
            if (command.equals(HomeSetupCommands.DISABLED_PACKAGES)) {
                StringBuilder out = new StringBuilder();
                for (String pkg : disabled) out.append("package:").append(pkg).append('\n');
                return out.toString();
            }
            if (command.equals(HomeSetupCommands.WIFI_OWNERS)) return "cname=[^\ncname=android.uid.system:1000\n";
            if (command.equals(HomeSetupCommands.ADB_WIFI)) return adbWifi + "\n";
            if (command.equals(HomeSetupCommands.REBOOT)) return "";
            if (command.equals(HomeSetupCommands.DEBUGGING_OFF)
                    || command.equals(HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS)) {
                return null; // ADB stops before it answers.
            }
            throw new AssertionError("unexpected command: " + command);
        }

        private String list() {
            StringBuilder out = new StringBuilder();
            for (String c : candidates()) out.append("    ").append(c).append('\n');
            return out.toString();
        }

        /** The guarded line, by its meaning, part by part (guardedPartsRun of them). */
        private String guarded() {
            StringBuilder out = new StringBuilder();
            String q = list();
            boolean helperListed = q.contains(HELPER + "/");
            boolean oursListed = q.contains(" " + OURS + "/");
            if (!helperListed && oursListed) {
                disable(STOCK);
                out.append("stock-asked\n");
            } else {
                out.append("stock-kept\n");
            }
            if (guardedPartsRun < 2) return out.toString();
            preferred = OURS_HOME;
            out.append("home-asked\n");
            return out.toString();
        }
    }

    /**
     * {@code command}, a {@code dumpsys} and its filters, over {@code dump}: the patterns are the command's own, so a
     * filter that let another user's line pass would be seen here. Only the forms the read-back uses;
     * tests/test_home_setup_permission_lines.py runs the real text in a real shell.
     */
    static String filtered(String command, String dump) {
        String[] parts = command.split(" \\| ");
        assertEquals("dumpsys package " + OURS, parts[0]);
        List<String> lines = Arrays.asList(dump.split("\n"));
        for (int i = 1; i < parts.length; i++) {
            Matcher range = Pattern.compile("sed -n '/(.*)/,/(.*)/p'").matcher(parts[i]);
            Matcher grep = Pattern.compile("grep (-c|-vc)? ?'(.*)'").matcher(parts[i]);
            List<String> kept = new ArrayList<>();
            if (range.matches()) {
                boolean in = false;
                for (String line : lines) {
                    boolean starts = !in && Pattern.compile(range.group(1)).matcher(line).find();
                    if (in || starts) kept.add(line);
                    in = starts || in && !Pattern.compile(range.group(2)).matcher(line).find();
                }
            } else if (grep.matches()) {
                boolean without = "-vc".equals(grep.group(1));
                for (String line : lines) {
                    if (Pattern.compile(grep.group(2)).matcher(line).find() != without) kept.add(line);
                }
                if (grep.group(1) != null) {
                    assertEquals("the count is the last filter", parts.length - 1, i);
                    return kept.size() + "\n";
                }
            } else {
                throw new AssertionError("a filter this does not know: " + parts[i]);
            }
            lines = kept;
        }
        throw new AssertionError("no count: " + command);
    }

    /**
     * A shell on the fake TV that breaks at command {@code index} (counted from 0): before the TV ran it, or after
     * (the command ran, its answer was lost).
     */
    private static final class Breaking implements Shell {
        final List<String> commands = new ArrayList<>();
        private final FakeTv tv;
        private final int index;
        private final boolean afterRunning;

        Breaking(FakeTv tv, int index, boolean afterRunning) {
            this.tv = tv;
            this.index = index;
            this.afterRunning = afterRunning;
        }

        @Override
        public Result run(String command) throws IOException {
            int n = commands.size();
            commands.add(command);
            if (n > index) throw new IOException("connection lost");
            if (n == index) {
                if (afterRunning) tv.answer(command);
                throw new IOException("connection lost");
            }
            String out = tv.answer(command);
            if (out == null) throw new IOException("no answer");
            return new Result(0, out, "");
        }

        @Override
        public void close() {
        }
    }

    private ScriptedShell shell() {
        return new ScriptedShell(tv::answer);
    }

    private HomeSetupRun run(Shell shell) {
        return new HomeSetupRun(shell, store, OURS, OURS_HOME, stages::add, log::add, waits::add);
    }

    private HomeSetupRules.Go go() throws IOException {
        HomeSetupRules.Decision d = HomeSetupRules.decide(new TvFactsReader(shell()).read(), OURS, OURS_HOME);
        assertEquals(HomeSetupRules.Kind.GO, d.kind());
        return d.go();
    }

    private TvFacts facts() throws IOException {
        return new TvFactsReader(shell()).read();
    }

    /** The first phase in boot 5, ending with the restart pending. */
    private void helperPhase() throws IOException {
        assertEquals(Outcome.RESTART_PENDING, run(shell()).takeOver(go(), facts(), 5));
        assertEquals(Journal.HELPER_OFF, store.read().journal());
    }

    private void assertTakenOver() {
        assertTrue("stock off", tv.disabled.contains(STOCK));
        assertTrue("helper off", tv.disabled.contains(HELPER));
        assertEquals(OURS_HOME, tv.home());
    }

    private void assertHelperOffStockHome() {
        assertFalse("stock on", tv.disabled.contains(STOCK));
        assertTrue("helper off", tv.disabled.contains(HELPER));
        assertEquals(STOCK_HOME, tv.home());
    }

    private void assertTheTvsOwnHome() {
        assertFalse("stock on", tv.disabled.contains(STOCK));
        assertFalse("helper on", tv.disabled.contains(HELPER));
        assertEquals(STOCK_HOME, tv.home());
    }

    // ---- the two phases around the restart ----

    @Test
    public void theHelperGoesFirstThenTheRestartThenTheSwitch() throws IOException {
        HomeSetupRules.Go go = go();
        assertTrue(go.helperOff());
        assertTrue(go.restartFirst());
        TvFacts facts = facts();
        ScriptedShell first = shell();
        assertEquals(Outcome.RESTART_PENDING, run(first).takeOver(go, facts, 5));
        assertEquals(HELPER_PHASE, first.commands);
        assertEquals("the wait for Android's write to storage", Collections.singletonList(15_000L), waits);
        assertHelperOffStockHome();
        HomeSetupState state = store.read();
        assertEquals(Journal.HELPER_OFF, state.journal());
        assertEquals(5, state.bootCount());
        assertEquals(STOCK, state.stock());
        assertEquals(HomeSetupState.PackageState.ENABLED, state.originalOf(STOCK));
        assertEquals(HomeSetupState.PackageState.ENABLED, state.originalOf(HELPER));
        assertTrue(state.unseen());
        assertTrue(state.unfinished());
        assertEquals(Arrays.asList(HomeSetupRun.Stage.SAVING, HomeSetupRun.Stage.START_CHECK,
                HomeSetupRun.Stage.PERMISSIONS, HomeSetupRun.Stage.COMPILE,
                HomeSetupRun.Stage.SWITCHING_OFF_HELPER), stages);
        assertTrue(log.contains("takeover: the setup helper is off; the restart is pending"));

        // The restart: a higher boot count. OwnYourTV is opened again and recovers with the viewer at the dialog.
        stages.clear();
        ScriptedShell second = shell();
        assertEquals(Outcome.DONE, run(second).recover(6));
        assertEquals(AFTER_RESTART, second.commands);
        assertEquals("no second wait", 1, waits.size());
        assertTakenOver();
        HomeSetupState done = store.read();
        assertEquals(Journal.DONE, done.journal());
        assertTrue(done.unseen());
        assertFalse(done.unfinished());
        assertEquals(Arrays.asList(HomeSetupRun.Stage.START_CHECK, HomeSetupRun.Stage.PERMISSIONS,
                HomeSetupRun.Stage.SWITCHING, HomeSetupRun.Stage.VERIFYING), stages);
        assertEquals("read back before the restart and after it", 2,
                Collections.frequency(log, "permissions: all given"));
        assertTrue(log.contains("recovery: HELPER_OFF, CONTINUE"));
        assertTrue(log.contains("after the restart: switched (stock-asked, home-asked)"));
        assertTrue(log.contains("after the restart: done"));
        assertEquals(Outcome.NOTHING, run(shell()).recover(7));
    }

    @Test
    public void aHelperOffAlreadyNeedsNoCommandButTheWaitAndTheRestart() throws IOException {
        tv.disabled.add(HELPER);
        HomeSetupRules.Go go = go();
        assertFalse(go.helperOff());
        assertTrue(go.restartFirst());
        ScriptedShell first = shell();
        assertEquals(Outcome.RESTART_PENDING, run(first).takeOver(go, facts(), 5));
        assertEquals(BEFORE, first.commands);
        assertEquals("the permissions are written to storage late too", Collections.singletonList(15_000L), waits);
        assertFalse(stages.contains(HomeSetupRun.Stage.SWITCHING_OFF_HELPER));
        assertEquals(Journal.HELPER_OFF, store.read().journal());
        assertEquals(5, store.read().bootCount());
        assertEquals(HomeSetupState.PackageState.DISABLED, store.read().originalOf(HELPER));
        assertTrue(log.contains("takeover: the setup helper is off already; the restart is pending"));
        assertHelperOffStockHome();
        ScriptedShell second = shell();
        assertEquals(Outcome.DONE, run(second).recover(6));
        assertEquals(AFTER_RESTART, second.commands);
        assertEquals("no second wait", 1, waits.size());
        assertTakenOver();
    }

    @Test
    public void aHelperSwitchOffThatDoesNotTakeStopsWithNothingSwitchedOff() throws IOException {
        tv.refusesDisable.add(HELPER);
        ScriptedShell shell = shell();
        assertEquals(Outcome.STOPPED, run(shell).takeOver(go(), facts(), 5));
        assertEquals("not listed as disabled, and seen listed as enabled",
                join(HELPER_PHASE, Collections.singletonList(HomeSetupCommands.ENABLED_PACKAGES)), shell.commands);
        assertTrue(waits.isEmpty());
        assertTheTvsOwnHome();
        assertEquals(Journal.NONE, store.read().journal());
        assertFalse(store.read().unfinished());
        assertTrue(log.contains("takeover: stopped, nothing switched off: the setup helper did not switch off"));
    }

    @Test
    public void aReadBackThatFailsAfterTheHelpersSwitchOffKeepsTheRecord() throws IOException {
        // The switch-off took, but the TV does not answer the disabled list: not "did not switch off".
        HomeSetupRules.Go go = go();
        TvFacts facts = facts();
        ScriptedShell shell = shell();
        shell.failing.add(HomeSetupCommands.DISABLED_PACKAGES);
        assertEquals(Outcome.INTERRUPTED, run(shell).takeOver(go, facts, 5));
        assertTrue("the helper is off", tv.disabled.contains(HELPER));
        assertTrue(waits.isEmpty());
        assertEquals("the record stays, for recovery to settle", Journal.PREPARED, store.read().journal());
        assertTrue(store.read().unfinished());
        // Recovery with the lists answered: something switched off since "prepared": put back.
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(5));
        assertTheTvsOwnHome();
    }

    @Test
    public void aHelperInNeitherListAfterItsSwitchOffKeepsTheRecord() throws IOException {
        // The disabled list is answered, but empty, and the helper is not in the enabled list either.
        HomeSetupRules.Go go = go();
        TvFacts facts = facts();
        ScriptedShell shell = shell();
        shell.answers(command -> command.equals(HomeSetupCommands.DISABLED_PACKAGES) ? "" : tv.answer(command));
        assertEquals(Outcome.INTERRUPTED, run(shell).takeOver(go, facts, 5));
        assertEquals(Journal.PREPARED, store.read().journal());
        assertTrue(log.contains(
                "takeover: interrupted, the setup helper's state could not be read after its switch-off"));
    }

    @Test
    public void aDisabledListThatFailsAfterTheRestartIsNotAHelperThatCameBack() throws IOException {
        helperPhase();
        // The enabled list is answered, the disabled list fails: the helper is still off on the TV.
        ScriptedShell failed = shell();
        failed.failing.add(HomeSetupCommands.DISABLED_PACKAGES);
        assertEquals(Outcome.INTERRUPTED, run(failed).recover(6));
        assertEquals(Journal.HELPER_OFF, store.read().journal());
        assertFalse(store.read().cannot());
        // The same when it is answered with nothing: the helper is in neither list.
        ScriptedShell empty = shell();
        empty.answers(command -> command.equals(HomeSetupCommands.DISABLED_PACKAGES) ? "" : tv.answer(command));
        assertEquals(Outcome.INTERRUPTED, run(empty).recover(6));
        assertEquals("nothing but the read", READ, empty.commands);
        assertEquals(Journal.HELPER_OFF, store.read().journal());
        assertFalse(store.read().cannot());
        assertTrue(tv.disabled.contains(HELPER));
        assertTrue(log.contains("recovery: the TV's package lists could not be read; nothing changed"));
        // Read properly, the run goes on.
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        assertTakenOver();
    }

    @Test
    public void aPutBackWhoseHelperDoesNotSwitchOnIsNotFinished() throws IOException {
        helperPhase();
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        store.seen();
        tv.refusesEnable.add(HELPER);
        ScriptedShell shell = shell();
        assertEquals(Outcome.PUT_BACK_HELPER_NOT_ON, run(shell).putBack(Reason.ASKED, false));
        assertEquals(Arrays.asList(HomeSetupCommands.stockOnAndHome(STOCK), HomeSetupCommands.HOME_QUERY,
                HomeSetupCommands.helperOnAndHome(STOCK), HomeSetupCommands.ENABLED_PACKAGES), shell.commands);
        assertFalse("the stock Home is back", tv.disabled.contains(STOCK));
        assertTrue("the helper is still off", tv.disabled.contains(HELPER));
        HomeSetupState state = store.read();
        assertEquals("not finished", Journal.PUTTING_BACK, state.journal());
        assertTrue(state.unfinished());
        assertTrue(state.unseen());
        assertEquals(Reason.ASKED, state.reason());
        assertTrue(log.contains(
                "put back: not finished, the setup helper did not switch on; the stock Home is back"));
        // Tried again once the TV lets the helper on: finished.
        tv.refusesEnable.clear();
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(6));
        assertTheTvsOwnHome();
        assertEquals(Journal.PUT_BACK, store.read().journal());
    }

    @Test
    public void anUnknownBootCountStopsBeforeAnything() throws IOException {
        ScriptedShell shell = shell();
        assertEquals(Outcome.NOT_STARTED, run(shell).takeOver(go(), facts(), HomeSetupState.NONE));
        assertTrue(shell.commands.isEmpty());
        assertEquals(HomeSetupState.EMPTY, store.read());
        assertTheTvsOwnHome();
        // The same with the helper off already.
        tv.disabled.add(HELPER);
        assertEquals(Outcome.NOT_STARTED, run(shell).takeOver(go(), facts(), HomeSetupState.NONE));
        assertTrue(shell.commands.isEmpty());
    }

    @Test
    public void aTvWithoutTheHelperHasOnePhaseAndNoRestart() throws IOException {
        tv.helperInstalled = false;
        HomeSetupRules.Go go = go();
        assertFalse(go.helperOff());
        assertFalse(go.restartFirst());
        ScriptedShell shell = shell();
        // The boot count is not needed here: an unknown one changes nothing.
        assertEquals(Outcome.DONE, run(shell).takeOver(go, facts(), HomeSetupState.NONE));
        assertEquals(ONE_PHASE, shell.commands);
        assertTrue(waits.isEmpty());
        assertTrue(tv.disabled.contains(STOCK));
        assertEquals(OURS_HOME, tv.home());
        assertEquals(Journal.DONE, store.read().journal());
        assertTrue(store.read().unseen());
        assertEquals(Arrays.asList(HomeSetupRun.Stage.SAVING, HomeSetupRun.Stage.START_CHECK,
                HomeSetupRun.Stage.PERMISSIONS, HomeSetupRun.Stage.COMPILE, HomeSetupRun.Stage.SWITCHING,
                HomeSetupRun.Stage.VERIFYING), stages);
        assertTrue(log.contains("takeover: switched (stock-asked, home-asked)"));
    }

    @Test
    public void theSameBootIsStillTheRestartToCome() throws IOException {
        helperPhase();
        ScriptedShell same = shell();
        assertEquals("the app crashed and came back", Outcome.RESTART_PENDING, run(same).recover(5));
        assertEquals("only the TV read", READ, same.commands);
        assertEquals("unknown count", Outcome.RESTART_PENDING, run(shell()).recover(HomeSetupState.NONE));
        assertEquals(Journal.HELPER_OFF, store.read().journal());
        assertHelperOffStockHome();
    }

    @Test
    public void theHelperOnAgainAfterTheRestartIsACannotWithNothingElseChanged() throws IOException {
        helperPhase();
        tv.disabled.remove(HELPER); // the firmware switched it back on at boot
        assertFalse("the stock launcher is still on: not dangerous", tv.dangerous());
        ScriptedShell shell = shell();
        assertEquals(Outcome.HELPER_CAME_BACK, run(shell).recover(6));
        assertEquals("nothing but the read", READ, shell.commands);
        HomeSetupState state = store.read();
        assertEquals(Journal.NONE, state.journal());
        assertTrue(state.cannot());
        assertFalse(state.unfinished());
        assertTheTvsOwnHome();
        assertTrue(log.contains("after the restart: the setup helper is on again; nothing else was changed"));
        assertEquals(Outcome.NOTHING, run(shell()).recover(7));
    }

    @Test
    public void bothPackageListsEmptyDecideNothing() throws IOException {
        helperPhase();
        ScriptedShell shell = shell();
        shell.answers(command -> command.equals(HomeSetupCommands.ENABLED_PACKAGES)
                || command.equals(HomeSetupCommands.DISABLED_PACKAGES) ? "" : tv.answer(command));
        assertEquals(Outcome.INTERRUPTED, run(shell).recover(6));
        assertEquals("nothing but the read", READ, shell.commands);
        HomeSetupState state = store.read();
        assertEquals(Journal.HELPER_OFF, state.journal());
        assertFalse(state.cannot());
        assertTrue(log.contains("recovery: the TV's package lists could not be read; nothing changed"));
        assertEquals("read properly, it goes on", Outcome.DONE, run(shell()).recover(6));
    }

    @Test
    public void theHelperOnAgainInTheSameBootResets() throws IOException {
        helperPhase();
        tv.disabled.remove(HELPER);
        assertEquals(Outcome.RESET, run(shell()).recover(5));
        assertEquals(Journal.NONE, store.read().journal());
        assertFalse(store.read().cannot());
    }

    @Test
    public void aStartCheckFailingAfterTheRestartPutsBack() throws IOException {
        helperPhase();
        tv.startCheckFails = true;
        ScriptedShell shell = shell();
        assertEquals(Outcome.PUT_BACK, run(shell).recover(6));
        assertFalse(shell.commands.contains(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME)));
        assertTrue(shell.commands.contains(HomeSetupCommands.helperOnAndHome(STOCK)));
        assertEquals(Reason.NOT_VERIFIED, store.read().reason());
        assertEquals(Journal.PUT_BACK, store.read().journal());
        assertTheTvsOwnHome();
        assertTrue(log.contains("after the restart: the start check failed"));
    }

    @Test
    public void theWaitInterruptedLeavesPreparedAndRecoveryPutsBack() throws IOException {
        HomeSetupRules.Go go = go();
        TvFacts facts = facts();
        HomeSetupRun interrupted = new HomeSetupRun(shell(), store, OURS, OURS_HOME, null, log::add, ms -> {
            throw new InterruptedException();
        });
        assertEquals(Outcome.INTERRUPTED, interrupted.takeOver(go, facts, 5));
        assertTrue("the interrupt is kept", Thread.interrupted());
        assertEquals(Journal.PREPARED, store.read().journal());
        assertHelperOffStockHome();
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(5));
        assertTheTvsOwnHome();
        assertEquals(Reason.INTERRUPTED, store.read().reason());
    }

    @Test
    public void theWaitInterruptedWithTheHelperOffAlreadyStopsWithNothingSwitchedOff() throws IOException {
        for (boolean anEarlierRun : new boolean[]{false, true}) {
            make();
            log.clear();
            if (anEarlierRun) {
                // An earlier run switched the helper off, and a TV update brought the stock launcher back.
                helperPhase();
                assertEquals(Outcome.DONE, run(shell()).recover(6));
                tv.disabled.remove(STOCK);
                assertEquals(Outcome.OFFER_AGAIN, run(shell()).recover(7));
            } else {
                tv.disabled.add(HELPER);
            }
            HomeSetupRules.Go go = go();
            assertFalse(go.helperOff());
            HomeSetupRun interrupted = new HomeSetupRun(shell(), store, OURS, OURS_HOME, null, log::add, ms -> {
                throw new InterruptedException();
            });
            assertEquals(Outcome.STOPPED, interrupted.takeOver(go, facts(), 8));
            assertTrue("the interrupt is kept", Thread.interrupted());
            assertEquals("no run is left behind", Journal.NONE, store.read().journal());
            assertTrue(log.contains(
                    "takeover: stopped, nothing switched off: interrupted while waiting before the restart"));
            // This run did not switch the helper off, so nothing switches it on.
            assertEquals(Outcome.NOTHING, run(shell()).recover(8));
            assertHelperOffStockHome();
        }
    }

    // ---- the permissions, read back ----

    /** The commands of a second try for {@code permission}: given once more, read again. */
    private static List<String> secondTry(String permission) {
        int which = PERMISSIONS.indexOf(permission);
        return Arrays.asList(GIVE.get(which), READ_BACK.get(which));
    }

    /** {@code commands} with {@code more} put in after the last read-back. */
    private static List<String> afterReadBack(List<String> commands, List<String> more) {
        int at = commands.indexOf(READ_BACK.get(READ_BACK.size() - 1)) + 1;
        return join(join(commands.subList(0, at), more), commands.subList(at, commands.size()));
    }

    @Test
    public void aPermissionRefusedOnceIsGivenAtTheSecondTry() throws IOException {
        for (String permission : PERMISSIONS) {
            make();
            log.clear();
            tv.refusals.put(permission, 1);
            ScriptedShell shell = shell();
            assertEquals(permission, Outcome.RESTART_PENDING, run(shell).takeOver(go(), facts(), 5));
            assertEquals("only the missing one again", afterReadBack(HELPER_PHASE, secondTry(permission)),
                    shell.commands);
            assertEquals(new HashSet<>(PERMISSIONS), tv.given);
            assertTrue(log.contains("permissions: missing, given once more: " + permission));
            assertTrue(log.contains("permissions: all given at the second try"));
        }
    }

    @Test
    public void aPermissionRefusedForGoodIsLoggedByNameAndNeverStopsTheSetup() throws IOException {
        for (String permission : PERMISSIONS) {
            make();
            log.clear();
            tv.refusals.put(permission, Integer.MAX_VALUE);
            ScriptedShell first = shell();
            assertEquals(permission, Outcome.RESTART_PENDING, run(first).takeOver(go(), facts(), 5));
            assertEquals(afterReadBack(HELPER_PHASE, secondTry(permission)), first.commands);
            assertTrue(log.contains("permissions: still missing, going on: " + permission));
            log.clear();
            ScriptedShell second = shell();
            assertEquals(permission, Outcome.DONE, run(second).recover(6));
            assertEquals("tried again after the restart", afterReadBack(AFTER_RESTART, secondTry(permission)),
                    second.commands);
            assertTrue(log.contains("permissions: still missing, going on: " + permission));
            assertFalse(tv.given.contains(permission));
            assertTakenOver();
            assertEquals(Journal.DONE, store.read().journal());
        }
    }

    @Test
    public void allThreeRefusedAreAllNamedOnATvWithoutTheRestartToo() throws IOException {
        tv.helperInstalled = false;
        for (String permission : PERMISSIONS) tv.refusals.put(permission, Integer.MAX_VALUE);
        ScriptedShell shell = shell();
        assertEquals(Outcome.DONE, run(shell).takeOver(go(), facts(), 5));
        assertEquals(afterReadBack(ONE_PHASE, join(GIVE, READ_BACK)), shell.commands);
        assertTrue(log.contains("permissions: still missing, going on: "
                + "ACCESS_FINE_LOCATION, REQUEST_INSTALL_PACKAGES, WRITE_SECURE_SETTINGS"));
    }

    @Test
    public void whatTheTvsSecondUserHasDoesNotCountAsOurs() throws IOException {
        tv.givenToUser10.addAll(PERMISSIONS);
        tv.refusals.put(LOCATION, Integer.MAX_VALUE);
        tv.refusals.put(SECURE, Integer.MAX_VALUE);
        assertEquals(Outcome.RESTART_PENDING, run(shell()).takeOver(go(), facts(), 5));
        assertTrue(log.contains("permissions: still missing, going on: ACCESS_FINE_LOCATION, WRITE_SECURE_SETTINGS"));
        // The other way round: ours given, the second user's not.
        make();
        log.clear();
        assertEquals(Outcome.RESTART_PENDING, run(shell()).takeOver(go(), facts(), 5));
        assertTrue(log.contains("permissions: all given"));
    }

    @Test
    public void whatTheRestartLostIsGivenAgainBeforeTheSwitch() throws IOException {
        helperPhase();
        tv.given.clear(); // the TV went down before Android had written them
        log.clear();
        ScriptedShell shell = shell();
        assertEquals(Outcome.DONE, run(shell).recover(6));
        assertEquals(afterReadBack(AFTER_RESTART, join(GIVE, READ_BACK)), shell.commands);
        assertEquals(new HashSet<>(PERMISSIONS), tv.given);
        assertTrue(log.contains("permissions: all given at the second try"));
        assertTakenOver();
    }

    @Test
    public void anAnswerThatCannotBeReadAfterTheRestartCountsAsMissingAndStopsNothing() throws IOException {
        helperPhase();
        log.clear();
        ScriptedShell shell = shell();
        shell.answers(command -> READ_BACK.contains(command) || GIVE.contains(command) ? "" : tv.answer(command));
        assertEquals(Outcome.DONE, run(shell).recover(6));
        assertTrue(log.contains("permissions: still missing, going on: "
                + "ACCESS_FINE_LOCATION, REQUEST_INSTALL_PACKAGES, WRITE_SECURE_SETTINGS"));
        assertTakenOver();
    }

    /** Stopped after the guarded line, before the checks: "switching off", both packages off. */
    private void stoppedAfterTheSwitch() throws IOException {
        helperPhase();
        int line = AFTER_RESTART.indexOf(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME));
        assertEquals(Outcome.INTERRUPTED, run(new Breaking(tv, line, true)).recover(6));
        assertEquals(Journal.SWITCHING_OFF, store.read().journal());
        assertTakenOver();
    }

    @Test
    public void anInterruptedSwitchReadsThePermissionsBackBeforeItIsDone() throws IOException {
        stoppedAfterTheSwitch();
        tv.given.remove(SECURE);
        stages.clear();
        ScriptedShell shell = shell();
        assertEquals(Outcome.DONE, run(shell).recover(6));
        List<String> expected = join(READ, Collections.singletonList(HomeSetupCommands.setHome(OURS_HOME)));
        expected = join(join(join(expected, READ_BACK), secondTry(SECURE)), SWITCH.subList(1, SWITCH.size()));
        assertEquals("Home first, then the permissions, then the checks", expected, shell.commands);
        assertTrue(tv.given.contains(SECURE));
        assertEquals(Arrays.asList(HomeSetupRun.Stage.SWITCHING, HomeSetupRun.Stage.PERMISSIONS,
                HomeSetupRun.Stage.VERIFYING), stages);
    }

    /** The setup stopped at the restart, and an install from a computer did the rest after it. */
    private void finishedFromAComputer() throws IOException {
        helperPhase();
        tv.disabled.add(STOCK);
        tv.preferred = OURS_HOME;
        assertTakenOver();
    }

    @Test
    public void whatAnInstallFromAComputerFinishedIsRecordedAndNotPutBack() throws IOException {
        finishedFromAComputer();
        stages.clear();
        ScriptedShell shell = shell();
        assertEquals(Outcome.DONE, run(shell).recover(6));
        List<String> expected = join(READ, Collections.singletonList(HomeSetupCommands.setHome(OURS_HOME)));
        assertEquals(join(join(expected, READ_BACK), SWITCH.subList(1, SWITCH.size())), shell.commands);
        assertTakenOver();
        HomeSetupState state = store.read();
        assertEquals(Journal.DONE, state.journal());
        assertEquals("what the put-back restores is kept", HomeSetupState.PackageState.ENABLED,
                state.originalOf(HELPER));
        assertTrue(log.contains("recovery: HELPER_OFF, FINISH"));
        assertTrue(log.contains("recovery: done"));
        assertFalse(stages.contains(HomeSetupRun.Stage.PUTTING_BACK));
        assertEquals(Outcome.NOTHING, run(shell()).recover(7));
        assertEquals(Outcome.PUT_BACK, run(shell()).putBack(Reason.ASKED, false));
        assertTheTvsOwnHome();
    }

    @Test
    public void aConnectionLostWhileThatIsRecordedChangesNothingAndItIsTakenUpAgain() throws IOException {
        int commands = READ.size() + 1 + READ_BACK.size() + SWITCH.size() - 1;
        for (int index = 0; index < commands; index++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                String where = "command " + index + (afterRunning ? " ran, its answer lost" : " not sent");
                make();
                finishedFromAComputer();
                assertEquals(where, Outcome.INTERRUPTED, run(new Breaking(tv, index, afterRunning)).recover(6));
                assertEquals(where, Journal.HELPER_OFF, store.read().journal());
                assertTakenOver();
                assertEquals(where, Outcome.DONE, run(shell()).recover(6));
                assertTakenOver();
            }
        }
    }

    @Test
    public void aConnectionLostAtEveryCommandOfTheSecondTryEndsAsItsPathDoes() throws IOException {
        List<String> again = join(GIVE, READ_BACK);
        for (int index = 0; index < READ_BACK.size() + again.size(); index++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                String where = "read-back command " + index + (afterRunning ? " ran, its answer lost" : " not sent");
                // Before the restart: stopped, nothing switched off.
                make();
                for (String permission : PERMISSIONS) tv.refusals.put(permission, 1);
                int first = BEFORE.indexOf(READ_BACK.get(0));
                Outcome before = run(new Breaking(tv, first + index, afterRunning)).takeOver(go(), facts(), 5);
                assertEquals(where, Outcome.STOPPED, before);
                assertEquals(where, Journal.NONE, store.read().journal());
                assertTheTvsOwnHome();

                // After the restart: interrupted, still "helper off"; opened again, it finishes.
                make();
                helperPhase();
                tv.given.clear();
                log.clear();
                int second = AFTER_RESTART.indexOf(READ_BACK.get(0));
                assertEquals(where, Outcome.INTERRUPTED, run(new Breaking(tv, second + index, afterRunning)).recover(6));
                assertEquals(where, Journal.HELPER_OFF, store.read().journal());
                assertHelperOffStockHome();
                assertTrue(where, log.contains(
                        "after the restart: interrupted while checking the permissions (connection lost)"));
                assertEquals(where, Outcome.DONE, run(shell()).recover(6));
                assertEquals(where, new HashSet<>(PERMISSIONS), tv.given);
                assertTakenOver();

                // Finishing an interrupted switch: interrupted, still "switching off"; opened again, it finishes.
                make();
                stoppedAfterTheSwitch();
                tv.given.clear();
                log.clear();
                int third = READ.size() + 1;
                assertEquals(where, Outcome.INTERRUPTED, run(new Breaking(tv, third + index, afterRunning)).recover(6));
                assertEquals(where, Journal.SWITCHING_OFF, store.read().journal());
                assertTrue(where, log.contains(
                        "recovery: interrupted while checking the permissions (connection lost)"));
                assertEquals(where, Outcome.DONE, run(shell()).recover(6));
                assertEquals(where, new HashSet<>(PERMISSIONS), tv.given);
                assertTakenOver();
            }
        }
    }

    // ---- the takeover's other failures ----

    @Test
    public void aFailedStartCheckOrPermissionChangesNothing() throws IOException {
        for (int which = 0; which < 3; which++) {
            make();
            tv.startCheckFails = which == 0;
            ScriptedShell shell = shell();
            String silent = which == 1 ? HomeSetupCommands.grantLocation(OURS) : HomeSetupCommands.allowInstall(OURS);
            if (which > 0) shell.answers(command -> command.equals(silent) ? "" : tv.answer(command));
            assertEquals(Outcome.STOPPED, run(shell).takeOver(go(), facts(), 5));
            assertFalse(shell.commands.contains(HomeSetupCommands.HELPER_SWITCH_OFF));
            assertTheTvsOwnHome();
            assertEquals(Journal.NONE, store.read().journal());
            assertEquals("the original state is kept", HomeSetupState.PackageState.ENABLED,
                    store.read().originalOf(HELPER));
        }
    }

    @Test
    public void aSecureSettingsLineThatDoesNotAnswerIsLoggedAndTheTakeoverGoesOn() throws IOException {
        // The run never stops for this permission, not even when its line did not run (docs/install/on-tv-setup.md
        // step 6).
        ScriptedShell shell = shell();
        String secure = HomeSetupCommands.grantSecureSettings(OURS);
        shell.answers(command -> command.equals(secure) ? "" : tv.answer(command));
        assertEquals(Outcome.RESTART_PENDING, run(shell).takeOver(go(), facts(), 5));
        assertEquals(afterReadBack(HELPER_PHASE, secondTry(SECURE)), shell.commands);
        assertTrue(log.contains("secure settings: the permission line did not answer, going on"));
        assertTrue(log.contains("permissions: still missing, going on: WRITE_SECURE_SETTINGS"));
    }

    @Test
    public void aFailedCompileIsLoggedAndTheTakeoverGoesOn() throws IOException {
        tv.compileFails = true;
        ScriptedShell shell = shell();
        assertEquals(Outcome.RESTART_PENDING, run(shell).takeOver(go(), facts(), 5));
        assertEquals(HELPER_PHASE, shell.commands);
        assertTrue(log.contains("compile: did not succeed, going on"));
    }

    @Test
    public void stockKeptAfterTheRestartPutsTheTvsOwnHomeBack() throws IOException {
        helperPhase();
        // The helper is off by the package list, but still listed as a Home candidate (the guard's case).
        ScriptedShell shell = new ScriptedShell(command -> command.equals(HomeSetupCommands.guardedTakeover(STOCK,
                OURS_HOME)) ? "stock-kept\nhome-asked\n" : tv.answer(command));
        assertEquals(Outcome.PUT_BACK, run(shell).recover(6));
        assertTrue(log.contains("after the restart: switched (stock-kept, home-asked)"));
        assertTheTvsOwnHome();
        assertEquals(Journal.PUT_BACK, store.read().journal());
        assertEquals(Reason.STOCK_KEPT, store.read().reason());
        assertTrue(store.read().unseen());
        // The put-back after the line: stock on and Home, checked, then the helper on and Home, checked.
        int line = AFTER_RESTART.indexOf(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME));
        List<String> after = shell.commands.subList(line + 1, shell.commands.size());
        assertEquals(Arrays.asList(HomeSetupCommands.stockOnAndHome(STOCK), HomeSetupCommands.HOME_QUERY,
                HomeSetupCommands.helperOnAndHome(STOCK), HomeSetupCommands.ENABLED_PACKAGES,
                HomeSetupCommands.HOME_QUERY, HomeSetupCommands.HOME_START), after);
    }

    @Test
    public void aFailedCheckAfterTheSwitchPutsBack() throws IOException {
        helperPhase();
        tv.focusElsewhere = true;
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(6));
        assertTheTvsOwnHome();
        assertEquals(Reason.NOT_VERIFIED, store.read().reason());
        assertTrue(log.contains("after the restart: not Home after the switch: another app has the focus"));
    }

    @Test
    public void aFailedCheckOnATvWithoutTheHelperPutsBack() throws IOException {
        tv.helperInstalled = false;
        tv.focusElsewhere = true;
        assertEquals(Outcome.PUT_BACK, run(shell()).takeOver(go(), facts(), 5));
        assertFalse(tv.disabled.contains(STOCK));
        assertEquals(Reason.NOT_VERIFIED, store.read().reason());
        assertTrue(log.contains("takeover: not Home after the switch: another app has the focus"));
    }

    @Test
    public void thePutBackStopsWithTheHelperOffWhenTheStockHomeIsNotVerified() throws IOException {
        helperPhase();
        tv.focusElsewhere = true;
        tv.refusesEnable.add(STOCK);
        ScriptedShell shell = shell();
        assertEquals(Outcome.PUT_BACK_STOPPED, run(shell).recover(6));
        assertTrue("the helper was not switched on", tv.disabled.contains(HELPER));
        assertFalse(shell.commands.contains(HomeSetupCommands.helperOnAndHome(STOCK)));
        assertTrue("Home set once more, as the put-back prompt allows",
                shell.commands.contains(HomeSetupCommands.setStockHome(STOCK)));
        assertFalse(tv.dangerous());
        assertEquals(Journal.PUTTING_BACK, store.read().journal());
        assertTrue(store.read().unfinished());
    }

    // ---- a stop at every command, then recovery ----

    @Test
    public void aConnectionLostAtEveryCommandOfTheFirstPhaseIsRecovered() throws IOException {
        int switchOff = HELPER_PHASE.indexOf(HomeSetupCommands.HELPER_SWITCH_OFF);
        for (int index = 0; index < HELPER_PHASE.size(); index++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                String where = "command " + index + (afterRunning ? " ran, its answer lost" : " not sent");
                make();
                HomeSetupRules.Go go = go();
                TvFacts facts = facts();
                Outcome outcome = run(new Breaking(tv, index, afterRunning)).takeOver(go, facts, 5);
                assertFalse(where, tv.dangerous());
                assertFalse(where, tv.disabled.contains(STOCK));
                Journal journal = store.read().journal();
                if (index < switchOff) {
                    assertEquals(where, Outcome.STOPPED, outcome);
                    assertEquals(where, Journal.NONE, journal);
                } else {
                    assertEquals(where, Outcome.INTERRUPTED, outcome);
                    assertEquals(where + ": never 'helper off' unless seen", Journal.PREPARED, journal);
                }
                assertTrue(where, waits.isEmpty());
                // The viewer opens OwnYourTV again, in the same boot: recovery from what the TV says.
                Outcome recovered = run(shell()).recover(5);
                boolean helperWentOff = index > switchOff || index == switchOff && afterRunning;
                if (index < switchOff) {
                    assertEquals(where, Outcome.NOTHING, recovered);
                } else if (helperWentOff) {
                    assertEquals(where, Outcome.PUT_BACK, recovered);
                    assertEquals(where, Reason.INTERRUPTED, store.read().reason());
                } else {
                    assertEquals(where, Outcome.RESET, recovered);
                }
                assertTheTvsOwnHome();
                assertFalse(where, store.read().unfinished());
            }
        }
    }

    @Test
    public void aConnectionLostAtEveryCommandAfterTheRestartIsRecovered() throws IOException {
        int line = AFTER_RESTART.indexOf(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME));
        for (int index = 0; index < AFTER_RESTART.size(); index++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                String where = "command " + index + (afterRunning ? " ran, its answer lost" : " not sent");
                make();
                helperPhase();
                Outcome outcome = run(new Breaking(tv, index, afterRunning)).recover(6);
                assertEquals(where, Outcome.INTERRUPTED, outcome);
                assertFalse(where, tv.dangerous());
                Journal journal = store.read().journal();
                assertEquals(where, index < line ? Journal.HELPER_OFF : Journal.SWITCHING_OFF, journal);
                // Opened again (the same boot after the restart): recovery finishes or puts back.
                Outcome recovered = run(shell()).recover(6);
                assertFalse(where, tv.dangerous());
                if (index == line && !afterRunning) {
                    // "Switching off" with the stock launcher still on: put back.
                    assertEquals(where, Outcome.PUT_BACK, recovered);
                    assertEquals(where, Reason.INTERRUPTED, store.read().reason());
                    assertTheTvsOwnHome();
                } else {
                    assertEquals(where, Outcome.DONE, recovered);
                    assertEquals(where, Journal.DONE, store.read().journal());
                    assertTakenOver();
                }
            }
        }
    }

    @Test
    public void aConnectionLostOnATvWithoutTheHelperIsRecovered() throws IOException {
        int line = ONE_PHASE.indexOf(HomeSetupCommands.guardedTakeover(STOCK, OURS_HOME));
        for (int index = 0; index < ONE_PHASE.size(); index++) {
            for (boolean afterRunning : new boolean[]{false, true}) {
                String where = "command " + index + (afterRunning ? " ran, its answer lost" : " not sent");
                make();
                tv.helperInstalled = false;
                Outcome outcome = run(new Breaking(tv, index, afterRunning)).takeOver(go(), facts(), 5);
                if (index < line) {
                    assertEquals(where, Outcome.STOPPED, outcome);
                    assertEquals(where, Journal.NONE, store.read().journal());
                    continue;
                }
                assertEquals(where, Outcome.INTERRUPTED, outcome);
                assertEquals(where, Journal.SWITCHING_OFF, store.read().journal());
                Outcome recovered = run(shell()).recover(5);
                if (index == line && !afterRunning) {
                    assertEquals(where, Outcome.PUT_BACK, recovered);
                    assertFalse(where, tv.disabled.contains(STOCK));
                } else {
                    assertEquals(where, Outcome.DONE, recovered);
                    assertEquals(where, OURS_HOME, tv.home());
                }
            }
        }
    }

    @Test
    public void aShellKilledInsideTheGuardedLineLeavesAWorkingTvAndTheChecksPass() throws IOException {
        helperPhase();
        tv.guardedPartsRun = 1;
        // The stock launcher off, Home not set: ours is the only launcher left, and the checks pass.
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        assertFalse(tv.dangerous());
        assertTakenOver();
    }

    @Test
    public void stoppingAfterEachJournalEntryIsRecovered() throws IOException {
        // PREPARED: nothing switched off yet.
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        assertEquals(Outcome.RESET, run(shell()).recover(5));
        assertEquals(Journal.NONE, store.read().journal());
        assertTheTvsOwnHome();

        // PREPARED with the helper off (stopped between the switch-off and its entry): put back.
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        tv.disabled.add(HELPER);
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(5));
        assertTheTvsOwnHome();

        // HELPER_OFF: the same boot waits; after the restart, the switch.
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        tv.disabled.add(HELPER);
        store.helperSeenOff(5);
        assertEquals(Outcome.RESTART_PENDING, run(shell()).recover(5));
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        assertTakenOver();

        // HELPER_OFF with the stock launcher off and the helper on (the dangerous state): stock on at once.
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.helperSeenOff(5);
        tv.disabled.add(STOCK);
        assertTrue(tv.dangerous());
        ScriptedShell atOnce = shell();
        assertEquals(Outcome.PUT_BACK, run(atOnce).recover(6));
        assertEquals(HomeSetupCommands.stockOnAndHome(STOCK), atOnce.commands.get(READ.size()));
        assertEquals(Reason.HELPER_CAME_BACK, store.read().reason());
        assertTheTvsOwnHome();
        assertTrue(log.contains("put back: the stock launcher switched on at once"));

        // HELPER_OFF with both off (not by this assistant) in the same boot: put back.
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.helperSeenOff(5);
        tv.disabled.add(STOCK);
        tv.disabled.add(HELPER);
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(5));
        assertTheTvsOwnHome();

        // SWITCHING_OFF, the line not run: put back (the helper off, the stock launcher on).
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.journal(Journal.SWITCHING_OFF);
        tv.disabled.add(HELPER);
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(6));
        assertTheTvsOwnHome();

        // SWITCHING_OFF with the stock off and the helper on (a journal behind): the stock launcher first.
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.journal(Journal.SWITCHING_OFF);
        tv.disabled.add(STOCK);
        ScriptedShell first = shell();
        assertEquals(Outcome.PUT_BACK, run(first).recover(6));
        assertEquals(HomeSetupCommands.stockOnAndHome(STOCK), first.commands.get(READ.size()));
        assertEquals(Reason.HELPER_CAME_BACK, store.read().reason());
        assertTheTvsOwnHome();

        // SWITCHING_OFF with both off, Home not set: finish.
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.journal(Journal.SWITCHING_OFF);
        tv.disabled.add(STOCK);
        tv.disabled.add(HELPER);
        ScriptedShell finish = shell();
        assertEquals(Outcome.DONE, run(finish).recover(6));
        assertEquals(HomeSetupCommands.setHome(OURS_HOME), finish.commands.get(READ.size()));
        assertEquals(Journal.DONE, store.read().journal());

        // DONE: nothing, as long as Home is not a stock launcher again.
        assertEquals(Outcome.NOTHING, run(shell()).recover(7));

        // PUTTING_BACK with the helper still off: put back again.
        make();
        store.prepare(STOCK, STOCK_HOME, STOCK_HOME, true, originals());
        store.putBack(Reason.NOT_VERIFIED, false);
        tv.disabled.add(HELPER);
        assertEquals(Outcome.PUT_BACK, run(shell()).recover(5));
        assertEquals(Reason.NOT_VERIFIED, store.read().reason());
        assertTheTvsOwnHome();
        assertEquals(Journal.PUT_BACK, store.read().journal());
        assertEquals(Outcome.NOTHING, run(shell()).recover(5));
    }

    private static Map<String, HomeSetupState.PackageState> originals() {
        Map<String, HomeSetupState.PackageState> out = new LinkedHashMap<>();
        out.put(STOCK, HomeSetupState.PackageState.ENABLED);
        out.put(HELPER, HomeSetupState.PackageState.ENABLED);
        return out;
    }

    // ---- after "done" ----

    @Test
    public void doneWithTheStockHomeBackIsOfferedAgainAndKeepsTheRecord() throws IOException {
        helperPhase();
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        tv.disabled.clear();
        assertEquals(Outcome.OFFER_AGAIN, run(shell()).recover(7));
        assertEquals(Journal.NONE, store.read().journal());
        assertEquals(HomeSetupState.PackageState.ENABLED, store.read().originalOf(HELPER));
    }

    @Test
    public void theRestartIsRefusedOnTheHelpersRecoveryScreen() {
        tv.focusOverride = HELPER_RECOVERY;
        ScriptedShell shell = shell();
        assertEquals(Outcome.RESTART_REFUSED, run(shell).restart());
        assertFalse(shell.commands.contains(HomeSetupCommands.REBOOT));
        tv.focusOverride = STOCK_HOME;
        ScriptedShell again = shell();
        assertEquals(Outcome.RESTARTING, run(again).restart());
        assertEquals(HomeSetupCommands.REBOOT, again.commands.get(again.commands.size() - 1));
    }

    // ---- put back on request, unreadable record, debugging off ----

    @Test
    public void thePutBackOnRequestRestoresTheTvsOwnHome() throws IOException {
        helperPhase();
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        store.seen();
        ScriptedShell shell = shell();
        assertEquals(Outcome.PUT_BACK, run(shell).putBack(Reason.ASKED, false));
        assertEquals(Arrays.asList(HomeSetupCommands.stockOnAndHome(STOCK), HomeSetupCommands.HOME_QUERY,
                HomeSetupCommands.helperOnAndHome(STOCK), HomeSetupCommands.ENABLED_PACKAGES,
                HomeSetupCommands.HOME_QUERY, HomeSetupCommands.HOME_START), shell.commands);
        assertTheTvsOwnHome();
        assertEquals(Reason.ASKED, store.read().reason());
        assertTrue(store.read().unseen());
    }

    @Test
    public void thePutBackOnRequestWhileTheRestartIsPendingSwitchesTheHelperOnAgain() throws IOException {
        helperPhase();
        assertTrue(store.read().takenOver());
        assertEquals(Outcome.PUT_BACK, run(shell()).putBack(Reason.ASKED, false));
        assertTheTvsOwnHome();
        assertEquals(Journal.PUT_BACK, store.read().journal());
    }

    @Test
    public void aHelperThatWasOffBeforeStaysOff() throws IOException {
        tv.disabled.add(HELPER);
        HomeSetupRules.Go go = go();
        assertFalse(go.helperOff());
        assertEquals(Outcome.RESTART_PENDING, run(shell()).takeOver(go, facts(), 5));
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        ScriptedShell shell = shell();
        assertEquals(Outcome.PUT_BACK, run(shell).putBack(Reason.ASKED, false));
        assertFalse(shell.commands.contains(HomeSetupCommands.helperOnAndHome(STOCK)));
        assertTrue(tv.disabled.contains(HELPER));
    }

    @Test
    public void withoutARecordThereIsNothingToPutBack() {
        ScriptedShell shell = shell();
        assertEquals(Outcome.NOTHING, run(shell).putBack(Reason.ASKED, false));
        assertTrue(shell.commands.isEmpty());
    }

    @Test
    public void anUnreadableRecordChangesNothingAndReadsNothing() throws IOException {
        File dir = store.dir();
        assertTrue(dir.mkdirs());
        Files.write(new File(dir, HomeSetupStore.STATE).toPath(), "{cut".getBytes(StandardCharsets.UTF_8));
        tv.disabled.add(STOCK);
        ScriptedShell shell = shell();
        assertEquals(Outcome.UNREADABLE, run(shell).recover(9));
        assertEquals(Outcome.UNREADABLE, run(shell).putBack(Reason.ASKED, false));
        assertTrue(shell.commands.isEmpty());
        // A takeover cannot start over it either.
        assertEquals(Outcome.NOT_STARTED, run(shell).takeOver(new HomeSetupRules.Go(STOCK, STOCK_HOME, true, false),
                new TvFacts(34, "", "", STOCK_HOME, new ArrayList<>(), new HashSet<>(), new HashSet<>(),
                        new ArrayList<>(), "0", null), 5));
        assertTrue(shell.commands.isEmpty());
    }

    private void writeUnreadable() throws IOException {
        File dir = store.dir();
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Files.write(new File(dir, HomeSetupStore.STATE).toPath(), "{cut".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void anUnreadableRecordIsDiscardedOnlyWhenTheTvsOwnHomeIsOn() throws IOException {
        writeUnreadable();
        TvFacts stockHome = facts();
        assertEquals(Outcome.DISCARDED, run(shell()).discardUnreadable(stockHome));
        assertFalse(new File(store.dir(), HomeSetupStore.STATE).exists());
        assertEquals(HomeSetupState.EMPTY, store.read());
        // A fresh run goes on from there.
        assertEquals(Outcome.RESTART_PENDING, run(shell()).takeOver(go(), facts(), 5));
        assertEquals(Outcome.NOTHING, run(shell()).discardUnreadable(facts()));
    }

    @Test
    public void anUnreadableRecordOnATvWithSomethingToUndoIsKept() throws IOException {
        for (boolean stockOff : new boolean[]{true, false}) {
            make();
            log.clear();
            // Both off; or only the setup helper off, the stock launcher still Home.
            if (stockOff) tv.disabled.add(STOCK);
            tv.disabled.add(HELPER);
            writeUnreadable();
            byte[] before = Files.readAllBytes(new File(store.dir(), HomeSetupStore.STATE).toPath());
            assertEquals(Outcome.UNREADABLE, run(shell()).discardUnreadable(facts()));
            assertEquals(HomeSetupState.UNREADABLE, store.read());
            assertTrue(Arrays.equals(before, Files.readAllBytes(new File(store.dir(), HomeSetupStore.STATE)
                    .toPath())));
            assertTrue(log.contains("record: unreadable, kept: the TV shows something that may need undoing"));
        }
    }

    @Test
    public void recoveryNeverDiscards() throws IOException {
        writeUnreadable();
        ScriptedShell shell = shell();
        assertEquals(Outcome.UNREADABLE, run(shell).recover(9));
        assertTrue(shell.commands.isEmpty());
        assertEquals(HomeSetupState.UNREADABLE, store.read());
    }

    @Test
    public void noLogLineCarriesAFilePath() throws IOException {
        // A connection error that names the key's file, and a record that cannot be written (its folder is a file).
        Shell failing = new Shell() {
            @Override
            public Result run(String command) throws IOException {
                throw new IOException("key: /data/user/0/com.ownyourtv.launcher/no_backup/oytv-setup/adbkey "
                        + "(No such file or directory)");
            }

            @Override
            public void close() {
            }
        };
        File notAFolder = temp.newFile("not-a-folder");
        HomeSetupStore broken = new HomeSetupStore(new File(notAFolder, "oytv-setup"));
        new HomeSetupRun(failing, broken, OURS, OURS_HOME, null, log::add, waits::add).takeOver(go(), facts(), 5);
        new HomeSetupRun(failing, store, OURS, OURS_HOME, null, log::add, waits::add).takeOver(go(), facts(), 5);
        new HomeSetupRun(failing, store, OURS, OURS_HOME, null, log::add, waits::add).restart();
        new HomeSetupRun(failing, store, OURS, OURS_HOME, null, log::add, waits::add).switchDebuggingOff();
        assertFalse(log.isEmpty());
        for (String line : log) {
            assertFalse(line, line.contains("/data") || line.contains("adbkey") || line.contains(temp.getRoot()
                    .getName()));
        }
        assertTrue(log.contains("takeover: not started, the record was not written"));
        assertTrue(log.contains("takeover: stopped, nothing switched off: the connection failed (key: (path) "
                + "(No such file or directory))"));
    }

    @Test
    public void debuggingOffSwitchesWirelessFirstAndExpectsNoAnswer() {
        tv.adbWifi = "1";
        ScriptedShell shell = shell();
        assertEquals(Outcome.DEBUGGING_OFF_SENT, run(shell).switchDebuggingOff());
        assertEquals(Arrays.asList(HomeSetupCommands.ADB_WIFI, HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS),
                shell.commands);
        tv.adbWifi = "0";
        ScriptedShell plain = shell();
        assertEquals(Outcome.DEBUGGING_OFF_SENT, run(plain).switchDebuggingOff());
        assertEquals(HomeSetupCommands.DEBUGGING_OFF, plain.commands.get(1));
        ScriptedShell lost = shell();
        lost.breakAfter(0);
        assertEquals(Outcome.DEBUGGING_OFF_NOT_SENT, run(lost).switchDebuggingOff());
    }

    @Test
    public void theLogHoldsNoCommandOutput() throws IOException {
        helperPhase();
        assertEquals(Outcome.DONE, run(shell()).recover(6));
        for (String line : log) {
            if (line.contains("cname=") || line.contains("MiTV") || line.contains("Status:")) {
                fail("output in the log: " + line);
            }
        }
    }

    @Test
    public void ourNamesAreChecked() {
        try {
            new HomeSetupRun(shell(), store, OURS, "com.example.other/.Main", null, log::add, waits::add);
            fail("another app's Home taken as ours");
        } catch (IllegalArgumentException expected) {
            // refused
        }
    }
}

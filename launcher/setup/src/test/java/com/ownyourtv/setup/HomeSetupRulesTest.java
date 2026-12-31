package com.ownyourtv.setup;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.ownyourtv.setup.HomeSetupRules.Cannot;
import static com.ownyourtv.setup.HomeSetupRules.Debugging;
import static com.ownyourtv.setup.HomeSetupRules.Kind;
import static com.ownyourtv.setup.HomeSetupRules.Port;
import static com.ownyourtv.setup.HomeSetupRules.Recovery;
import static com.ownyourtv.setup.HomeSetupRules.Wifi;
import static com.ownyourtv.setup.HomeSetupState.Journal;
import static com.ownyourtv.setup.HomeSetupState.PackageState;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Every branch of {@link HomeSetupRules#decide} and every row of the plan's recovery table. */
public class HomeSetupRulesTest {
    static final String OURS = "com.ownyourtv.launcher";
    static final String OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity";
    static final String LAUNCHERX = "com.google.android.apps.tv.launcherx";
    static final String LAUNCHERX_HOME = "com.google.android.apps.tv.launcherx/.home.HomeActivity";
    static final String TVLAUNCHER = "com.google.android.tvlauncher";
    static final String TVLAUNCHER_HOME = "com.google.android.tvlauncher/.MainActivity";
    static final String HELPER = StockLaunchers.SETUP_HELPER;
    static final String HELPER_HOME = "com.google.android.tungsten.setupwraith/.MainActivity";
    static final String HELPER_RECOVERY = "com.google.android.tungsten.setupwraith/.RecoveryActivity";
    static final String CHOOSER = "android/com.android.internal.app.ResolverActivity";
    static final String FALLBACK = "com.android.tv.settings/.system.FallbackHome";
    static final String SYSTEM_WIFI = "android.uid.system:1000";
    static final String HELPER_WIFI = "com.google.android.tungsten.setupwraith:10031";

    /** A fluent builder for a TV: a Google TV with launcherx Home and the setup helper on, by default. */
    static final class Tv {
        int sdk = 34;
        String device = "twilight";
        String home = LAUNCHERX_HOME;
        List<String> candidates = new ArrayList<>(Arrays.asList(LAUNCHERX_HOME, HELPER_HOME, HELPER_RECOVERY,
                OURS_HOME, FALLBACK));
        Set<String> enabled = new HashSet<>(Arrays.asList(LAUNCHERX, HELPER, OURS));
        Set<String> disabled = new HashSet<>();
        List<String> wifi = new ArrayList<>(Collections.singletonList(SYSTEM_WIFI));
        String focused = LAUNCHERX_HOME;

        Tv home(String component) {
            home = component;
            return this;
        }

        Tv candidates(String... components) {
            candidates = new ArrayList<>(Arrays.asList(components));
            return this;
        }

        /** The package off: not enabled, listed as disabled, and gone from the Home list (as Android does). */
        Tv off(String pkg) {
            enabled.remove(pkg);
            disabled.add(pkg);
            candidates.removeIf(c -> c.startsWith(pkg + "/"));
            return this;
        }

        /** The package on again; its Home components come back. */
        Tv on(String pkg, String... homes) {
            disabled.remove(pkg);
            enabled.add(pkg);
            for (String h : homes) if (!candidates.contains(h)) candidates.add(0, h);
            return this;
        }

        Tv wifi(String... owners) {
            wifi = new ArrayList<>(Arrays.asList(owners));
            return this;
        }

        TvFacts facts() {
            return new TvFacts(sdk, "model", device, home, candidates, enabled, disabled, wifi, "0", focused);
        }
    }

    private static HomeSetupRules.Decision decide(Tv tv) {
        return HomeSetupRules.decide(tv.facts(), OURS, OURS_HOME);
    }

    // ---- decide ----

    @Test
    public void aKnownStockHomeWithTheHelperAndSystemWifiGoesOn() {
        HomeSetupRules.Decision d = decide(new Tv());
        assertEquals(Kind.GO, d.kind());
        assertEquals(LAUNCHERX, d.go().stock());
        assertEquals(LAUNCHERX_HOME, d.go().stockHome());
        assertTrue(d.go().helperOff());
        assertNull(d.cannot());
        assertNull(d.wifi());
    }

    @Test
    public void eachKnownStockLauncherIsAccepted() {
        for (String stock : StockLaunchers.KNOWN) {
            String home = stock + "/.Main";
            HomeSetupRules.Decision d = decide(new Tv().home(home).candidates(home, OURS_HOME));
            assertEquals(stock, Kind.GO, d.kind());
            assertEquals(stock, d.go().stock());
            assertFalse("no helper on this TV", d.go().helperOff());
        }
    }

    @Test
    public void aHelperAlreadyOffIsNotSwitchedOffAndNoWifiIsAsked() {
        HomeSetupRules.Decision d = decide(new Tv().off(HELPER).wifi());
        assertEquals(Kind.GO, d.kind());
        assertFalse(d.go().helperOff());
    }

    @Test
    public void theRestartComesFirstWhenTheHelperIsSwitchedOffNowOrWasOffAlready() {
        // On and a Home candidate: switched off now, and proved off across a restart.
        HomeSetupRules.Go on = decide(new Tv()).go();
        assertTrue(on.helperOff());
        assertTrue(on.restartFirst());
        // Installed and switched off already: nothing shows that it stays off.
        HomeSetupRules.Go disabled = decide(new Tv().off(HELPER).wifi()).go();
        assertFalse(disabled.helperOff());
        assertTrue(disabled.restartFirst());
        // On, but not a Home candidate: the switch follows at once.
        HomeSetupRules.Go notACandidate = decide(new Tv().candidates(LAUNCHERX_HOME, OURS_HOME)).go();
        assertTrue(notACandidate.toString(), new Tv().enabled.contains(HELPER));
        assertFalse(notACandidate.helperOff());
        assertFalse(notACandidate.restartFirst());
        // Not on this TV at all.
        Tv absent = new Tv().candidates(LAUNCHERX_HOME, OURS_HOME);
        absent.enabled.remove(HELPER);
        HomeSetupRules.Go none = decide(absent).go();
        assertFalse(none.helperOff());
        assertFalse(none.restartFirst());
    }

    @Test
    public void ourHomeAlreadyMeansNothingToDo() {
        assertEquals(Kind.ALREADY_HOME, decide(new Tv().home(OURS_HOME)).kind());
    }

    @Test
    public void theChooserWithExactlyOneKnownStockLauncherGoesOn() {
        HomeSetupRules.Decision d = decide(new Tv().home(CHOOSER));
        assertEquals(Kind.GO, d.kind());
        assertEquals(LAUNCHERX, d.go().stock());
        assertEquals(LAUNCHERX_HOME, d.go().stockHome());
    }

    @Test
    public void theChooserWithNoneOrTwoKnownStockLaunchersCannot() {
        assertEquals(Cannot.CHOOSER_NOT_ONE, decide(new Tv().home(CHOOSER)
                .candidates(OURS_HOME, HELPER_HOME, FALLBACK)).cannot());
        assertEquals(Cannot.CHOOSER_NOT_ONE, decide(new Tv().home(CHOOSER)
                .candidates(LAUNCHERX_HOME, TVLAUNCHER_HOME, OURS_HOME)).cannot());
    }

    @Test
    public void anyOtherHomeCannot() {
        assertEquals(Cannot.UNKNOWN_HOME, decide(new Tv().home("com.example.launcher/.Main")).cannot());
        assertEquals(Cannot.UNKNOWN_HOME, decide(new Tv().home("com.heytap.tv.launcher/.Main")).cannot());
        assertEquals(Cannot.UNKNOWN_HOME, decide(new Tv().home(null)).cannot());
        assertEquals(Cannot.UNKNOWN_HOME, decide(new Tv().home(FALLBACK)).cannot());
        assertEquals(Kind.CANNOT, decide(new Tv().home("com.example.launcher/.Main")).kind());
    }

    @Test
    public void theHelperAsHomeCannot() {
        assertEquals(Cannot.HELPER_IS_HOME, decide(new Tv().home(HELPER_RECOVERY)).cannot());
    }

    @Test
    public void anOldOrUnreadTvCannot() {
        Tv old = new Tv();
        old.sdk = 25;
        assertEquals(Cannot.TOO_OLD, decide(old).cannot());
        Tv unread = new Tv();
        unread.sdk = TvFacts.UNKNOWN_SDK;
        assertEquals(Cannot.TOO_OLD, decide(unread).cannot());
    }

    @Test
    public void aRefusedDeviceCannotWhateverElse() {
        Tv tv = new Tv();
        for (String device : new String[] {"R4_GTV", "r4_gtv\n", "R3_GTV", "R3GS", "R10G"}) {
            tv.device = device;
            assertEquals(device, Cannot.REFUSED_DEVICE, decide(tv).cannot());
        }
    }

    @Test
    public void oursMissingFromTheHomeListCannot() {
        assertEquals(Cannot.NOT_A_CANDIDATE, decide(new Tv().candidates(LAUNCHERX_HOME, HELPER_HOME)).cannot());
    }

    @Test
    public void aStockComponentThatIsNotPlainOrNotOneCannot() {
        // The Home answer names another package; the stock launcher has two Home components in the list.
        HomeSetupRules.Decision two = decide(new Tv().home(CHOOSER)
                .candidates(LAUNCHERX_HOME, LAUNCHERX + "/.other.Home", OURS_HOME));
        assertEquals(Cannot.BAD_COMPONENT, two.cannot());
        // A class with a $ is not a plain component: the TV object drops it, so none is left.
        HomeSetupRules.Decision dollar = decide(new Tv().home(CHOOSER)
                .candidates(LAUNCHERX + "/.Home$Inner", OURS_HOME));
        assertEquals(Cannot.CHOOSER_NOT_ONE, dollar.cannot());
    }

    @Test
    public void theHelperOwningTheWifiBlocks() {
        HomeSetupRules.Decision d = decide(new Tv().wifi(SYSTEM_WIFI, HELPER_WIFI));
        assertEquals(Kind.WIFI_BLOCKED, d.kind());
        assertEquals(Wifi.HELPER_OWNS_IT, d.wifi());
    }

    @Test
    public void noWifiOwnerReadBlocks() {
        HomeSetupRules.Decision d = decide(new Tv().wifi());
        assertEquals(Kind.WIFI_BLOCKED, d.kind());
        assertEquals(Wifi.NO_OWNER_READ, d.wifi());
    }

    /**
     * The box's real Home list with launcherx and setupwraith disabled (check 0): ours and the settings app's
     * FallbackHome (priority -1000). FallbackHome is not a launcher the rules know: it changes nothing.
     */
    @Test
    public void theFallbackHomeChangesNothing() {
        TvFacts boxNow = new TvFacts(34, "MiTV-AFMU0", "twilight", OURS_HOME,
                TvFactsReader.components(TvFactsReaderTest.BOX_HOME_LIST_TAKEN_OVER),
                new HashSet<>(Collections.singletonList(OURS)), new HashSet<>(Arrays.asList(LAUNCHERX, HELPER)),
                Collections.singletonList(SYSTEM_WIFI), "0", OURS_HOME);
        assertEquals(Arrays.asList(OURS_HOME, FALLBACK), boxNow.homeCandidates());
        assertEquals(Kind.ALREADY_HOME, HomeSetupRules.decide(boxNow, OURS, OURS_HOME).kind());
        assertFalse(boxNow.helperOnAndCandidate());
        // The chooser over the same list: no known stock launcher among the candidates, FallbackHome not counted.
        assertEquals(Cannot.CHOOSER_NOT_ONE, decide(new Tv().home(CHOOSER).candidates(OURS_HOME, FALLBACK)).cannot());
        // The chooser with one stock launcher and FallbackHome: the stock launcher, as without FallbackHome.
        HomeSetupRules.Decision one = decide(new Tv().home(CHOOSER).candidates(LAUNCHERX_HOME, OURS_HOME, FALLBACK));
        assertEquals(Kind.GO, one.kind());
        assertEquals(LAUNCHERX, one.go().stock());
        // FallbackHome as the answer itself (nothing else to resolve): not a launcher this assistant takes over from.
        assertEquals(Cannot.UNKNOWN_HOME, decide(new Tv().home(FALLBACK)).cannot());
        // After the takeover on this box, recovery reads it as done; it is not offered again.
        assertEquals(Recovery.NOTHING, recover(state(Journal.DONE, 5), boxNow, 6));
        // A switch interrupted on this box (both off, ours Home): finished.
        assertEquals(Recovery.FINISH, recover(state(Journal.SWITCHING_OFF, 5), boxNow, 6));
        assertFalse(HomeSetupRules.mayDiscardUnreadable(boxNow));
    }

    @Test
    public void theWifiIsNotAskedWhenTheHelperIsNotACandidate() {
        assertEquals(Kind.GO, decide(new Tv().candidates(LAUNCHERX_HOME, OURS_HOME).wifi(HELPER_WIFI)).kind());
    }

    // ---- recover ----

    private static HomeSetupState state(Journal journal, long boot) {
        Map<String, PackageState> original = new LinkedHashMap<>();
        original.put(LAUNCHERX, PackageState.ENABLED);
        original.put(HELPER, PackageState.ENABLED);
        return new HomeSetupState(true, journal, LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, original, boot,
                HomeSetupState.NONE, false, null, false);
    }

    private static Recovery recover(HomeSetupState state, TvFacts facts, long bootCount) {
        return HomeSetupRules.recover(state, facts, OURS, bootCount, false);
    }

    private static Recovery recover(Journal journal, Tv tv) {
        return recover(state(journal, 5), tv.facts(), 5);
    }

    /** The TV as the takeover leaves it: both off, ours Home. */
    private static Tv takenOver() {
        return new Tv().off(LAUNCHERX).off(HELPER).home(OURS_HOME);
    }

    @Test
    public void anUnreadableRecordChangesNothing() {
        assertEquals(Recovery.UNREADABLE, recover(HomeSetupState.UNREADABLE,
                new Tv().off(LAUNCHERX).facts(), 9));
    }

    @Test
    public void noRunAndAFinishedPutBackNeedNothing() {
        assertEquals(Recovery.NOTHING, recover(HomeSetupState.EMPTY, new Tv().facts(), 1));
        assertEquals(Recovery.NOTHING, recover(Journal.PUT_BACK, new Tv()));
        assertEquals(Recovery.NOTHING, recover(Journal.PUT_BACK, new Tv().off(LAUNCHERX)));
    }

    @Test
    public void theStockOffWithTheHelperOnSwitchesTheStockOnAtOnceWhateverTheJournal() {
        Tv dangerous = new Tv().off(LAUNCHERX);
        for (Journal journal : new Journal[]{Journal.PREPARED, Journal.HELPER_OFF, Journal.SWITCHING_OFF,
                Journal.PUTTING_BACK}) {
            assertEquals(journal.name(), Recovery.STOCK_ON_AT_ONCE, recover(journal, dangerous));
            assertEquals(journal.name(), Recovery.STOCK_ON_AT_ONCE,
                    recover(state(journal, 5), dangerous.facts(), 6));
        }
    }

    @Test
    public void preparedWithNothingSwitchedOffResets() {
        assertEquals(Recovery.RESET, recover(Journal.PREPARED, new Tv()));
    }

    @Test
    public void preparedWithSomethingSwitchedOffPutsBack() {
        // The journal behind the TV (stopped between the helper's switch-off and its entry): the helper is off.
        assertEquals(Recovery.PUT_BACK, recover(Journal.PREPARED, new Tv().off(HELPER)));
        assertEquals(Recovery.PUT_BACK, recover(state(Journal.PREPARED, HomeSetupState.NONE),
                new Tv().off(HELPER).facts(), 6));
    }

    /** The TV as the helper's phase leaves it: the helper off, the stock launcher on and Home. */
    private static Tv helperOff() {
        return new Tv().off(HELPER);
    }

    @Test
    public void helperOffInTheSameBootWaitsForTheRestart() {
        assertEquals(Recovery.RESTART_PENDING, recover(Journal.HELPER_OFF, helperOff()));
        assertEquals("a crash and a new process is not a restart", Recovery.RESTART_PENDING,
                recover(state(Journal.HELPER_OFF, 5), helperOff().facts(), 5));
        assertEquals("an unknown count never counts", Recovery.RESTART_PENDING,
                recover(state(Journal.HELPER_OFF, 5), helperOff().facts(), HomeSetupState.NONE));
        assertEquals(Recovery.RESTART_PENDING,
                recover(state(Journal.HELPER_OFF, HomeSetupState.NONE), helperOff().facts(), 9));
    }

    @Test
    public void helperOffAndOnAgainInTheSameBootResets() {
        assertEquals(Recovery.RESET, recover(Journal.HELPER_OFF, new Tv()));
        assertEquals(Recovery.RESET,
                recover(state(Journal.HELPER_OFF, 5), new Tv().facts(), HomeSetupState.NONE));
    }

    @Test
    public void helperOffAfterARealRestartGoesOnWhileTheHelperStaysOff() {
        assertEquals(Recovery.CONTINUE, recover(state(Journal.HELPER_OFF, 5), helperOff().facts(), 6));
    }

    @Test
    public void helperOffAfterARealRestartWithTheHelperOnAgainIsAHelperThatCameBack() {
        // On and a Home candidate again (the firmware switched it on at boot); the stock launcher still Home.
        assertEquals(Recovery.HELPER_CAME_BACK,
                recover(state(Journal.HELPER_OFF, 5), new Tv().facts(), 6));
        // On again but not listed as a Home candidate: still not off, so the same.
        assertEquals(Recovery.HELPER_CAME_BACK, recover(state(Journal.HELPER_OFF, 5),
                new Tv().candidates(LAUNCHERX_HOME, OURS_HOME).facts(), 6));
    }

    @Test
    public void helperOffFinishesWhatAnInstallFromAComputerDidAfterARealRestart() {
        assertEquals(Recovery.FINISH, recover(state(Journal.HELPER_OFF, 5), takenOver().facts(), 6));
        // The helper on, but not a Home candidate: it cannot take Home either.
        Tv notACandidate = takenOver();
        notACandidate.on(HELPER);
        assertEquals(Recovery.FINISH, recover(state(Journal.HELPER_OFF, 5), notACandidate.facts(), 6));
    }

    @Test
    public void helperOffWithTheStockLauncherOffOtherwisePutsBack() {
        // This setup never switches the stock launcher off in this phase; with the helper off it is not dangerous.
        assertEquals("the same boot", Recovery.PUT_BACK, recover(Journal.HELPER_OFF, takenOver()));
        assertEquals("an unknown count never counts", Recovery.PUT_BACK,
                recover(state(Journal.HELPER_OFF, 5), takenOver().facts(), HomeSetupState.NONE));
        assertEquals(Recovery.PUT_BACK,
                recover(state(Journal.HELPER_OFF, HomeSetupState.NONE), takenOver().facts(), 9));
        for (String home : new String[]{TVLAUNCHER_HOME, CHOOSER, FALLBACK, null,
                "com.ownyourtv.launcher.community/.Main"}) {
            assertEquals("Home is " + home, Recovery.PUT_BACK,
                    recover(state(Journal.HELPER_OFF, 5), takenOver().home(home).facts(), 6));
        }
        // The helper able to take Home: the stock launcher first, whoever answers Home now.
        assertEquals(Recovery.STOCK_ON_AT_ONCE,
                recover(state(Journal.HELPER_OFF, 5), new Tv().off(LAUNCHERX).home(OURS_HOME).facts(), 6));
        // "Prepared" is not touched by this: something switched off since is put back.
        assertEquals(Recovery.PUT_BACK, recover(state(Journal.PREPARED, 5), takenOver().facts(), 6));
    }

    @Test
    public void switchingOffWithBothOffFinishes() {
        assertEquals(Recovery.FINISH, recover(Journal.SWITCHING_OFF, new Tv().off(LAUNCHERX).off(HELPER)));
    }

    @Test
    public void switchingOffWithTheStockOffOnATvWithoutTheHelperFinishes() {
        Tv noHelper = new Tv().candidates(OURS_HOME).off(LAUNCHERX);
        noHelper.enabled.remove(HELPER);
        // The record of a TV that never had the helper: its absence from both lists is its known state.
        Map<String, PackageState> original = new LinkedHashMap<>();
        original.put(LAUNCHERX, PackageState.ENABLED);
        original.put(HELPER, PackageState.ABSENT);
        HomeSetupState state = new HomeSetupState(true, Journal.SWITCHING_OFF, LAUNCHERX, LAUNCHERX_HOME,
                LAUNCHERX_HOME, false, original, HomeSetupState.NONE, HomeSetupState.NONE, false, null, false);
        assertEquals(Recovery.FINISH, recover(state, noHelper.facts(), 5));
    }

    @Test
    public void aRecordedPackageInNeitherListDecidesNothing() {
        // The disabled list came back empty though the helper is off: it is in neither list. After the restart this
        // must not pass for "the helper came back", nor in the same boot for "nothing switched off".
        Tv helperUnlisted = new Tv();
        helperUnlisted.enabled.remove(HELPER);
        assertEquals(Recovery.UNKNOWN,
                recover(state(Journal.HELPER_OFF, 5), helperUnlisted.facts(), 6));
        assertEquals(Recovery.UNKNOWN,
                recover(state(Journal.HELPER_OFF, 5), helperUnlisted.facts(), 5));
        assertEquals(Recovery.UNKNOWN, recover(Journal.PREPARED, helperUnlisted));
        // The same for the stock launcher of the run, in every unfinished state.
        Tv stockUnlisted = new Tv();
        stockUnlisted.enabled.remove(LAUNCHERX);
        for (Journal journal : new Journal[]{Journal.PREPARED, Journal.HELPER_OFF, Journal.SWITCHING_OFF,
                Journal.PUTTING_BACK}) {
            assertEquals(journal.name(), Recovery.UNKNOWN, recover(journal, stockUnlisted));
        }
        // Both lists empty: nothing is known at all.
        Tv nothing = new Tv();
        nothing.enabled.clear();
        assertEquals(Recovery.UNKNOWN, recover(Journal.SWITCHING_OFF, nothing));
        // No run: there is nothing to decide, whatever the lists say.
        assertEquals(Recovery.NOTHING, recover(Journal.NONE, nothing));
    }

    @Test
    public void switchingOffWithAnythingElsePutsBack() {
        assertEquals(Recovery.PUT_BACK, recover(Journal.SWITCHING_OFF, new Tv()));
        assertEquals(Recovery.PUT_BACK, recover(Journal.SWITCHING_OFF, new Tv().off(HELPER)));
    }

    @Test
    public void puttingBackPutsBackAgain() {
        assertEquals(Recovery.PUT_BACK, recover(Journal.PUTTING_BACK, new Tv()));
        assertEquals(Recovery.PUT_BACK, recover(Journal.PUTTING_BACK, new Tv().off(HELPER)));
    }

    @Test
    public void doneWithAStockHomeAgainOffersSetupAgain() {
        assertEquals(Recovery.OFFER_AGAIN, recover(Journal.DONE, new Tv()));
        assertEquals(Recovery.NOTHING, recover(Journal.DONE, takenOver()));
        // After "done" the key is gone: a helper back on with the stock off has no repair from the app.
        assertEquals(Recovery.NOTHING, recover(Journal.DONE, takenOver().on(HELPER, HELPER_RECOVERY)
                .home(HELPER_RECOVERY)));
    }

    @Test
    public void onlyAHigherBootCountIsARestart() {
        assertTrue(HomeSetupRules.restarted(5, 6));
        assertFalse(HomeSetupRules.restarted(5, 5));
        assertFalse(HomeSetupRules.restarted(5, 4));
        assertFalse(HomeSetupRules.restarted(HomeSetupState.NONE, 6));
        assertFalse(HomeSetupRules.restarted(5, HomeSetupState.NONE));
    }

    // ---- an unreadable record ----

    @Test
    public void anUnreadableRecordMayBeDiscardedOnlyWithAKnownStockHomeEnabled() {
        assertTrue(HomeSetupRules.mayDiscardUnreadable(new Tv().facts()));
        assertTrue(HomeSetupRules.mayDiscardUnreadable(new Tv().home(TVLAUNCHER_HOME).on(TVLAUNCHER, TVLAUNCHER_HOME)
                .facts()));
        assertFalse("ours is Home", HomeSetupRules.mayDiscardUnreadable(takenOver().facts()));
        assertFalse("the chooser", HomeSetupRules.mayDiscardUnreadable(new Tv().home(CHOOSER).facts()));
        assertFalse("the helper", HomeSetupRules.mayDiscardUnreadable(new Tv().off(LAUNCHERX).home(HELPER_RECOVERY)
                .facts()));
        assertFalse("another launcher", HomeSetupRules.mayDiscardUnreadable(new Tv().home("com.example.l/.Main")
                .facts()));
        assertFalse("no answer", HomeSetupRules.mayDiscardUnreadable(new Tv().home(null).facts()));
        // The Home query names the stock launcher, but the package lists say it is off (or say nothing of it).
        assertFalse(HomeSetupRules.mayDiscardUnreadable(new Tv().off(LAUNCHERX).home(LAUNCHERX_HOME).facts()));
        Tv unlisted = new Tv();
        unlisted.enabled.remove(LAUNCHERX);
        assertFalse(HomeSetupRules.mayDiscardUnreadable(unlisted.facts()));
        // The stock Home on, but the setup helper switched off: something of an earlier run may need undoing.
        assertFalse("the helper off", HomeSetupRules.mayDiscardUnreadable(new Tv().off(HELPER).facts()));
        // A TV without the helper at all: nothing of ours.
        Tv noHelper = new Tv().candidates(LAUNCHERX_HOME, OURS_HOME);
        noHelper.enabled.remove(HELPER);
        assertTrue(HomeSetupRules.mayDiscardUnreadable(noHelper.facts()));
    }

    // ---- debugging off ----

    @Test
    public void onlyTheSettingOffAndARefusedPortProveDebuggingOff() {
        assertEquals(Debugging.PROVED_OFF, HomeSetupRules.debuggingOff(true, Port.REFUSED));
        assertEquals(Debugging.STILL_ON, HomeSetupRules.debuggingOff(true, Port.ANSWERED));
        assertEquals(Debugging.STILL_ON, HomeSetupRules.debuggingOff(false, Port.ANSWERED));
        assertEquals(Debugging.NOT_PROVED, HomeSetupRules.debuggingOff(true, Port.UNKNOWN));
        assertEquals(Debugging.NOT_PROVED, HomeSetupRules.debuggingOff(false, Port.REFUSED));
    }

    @Test
    public void wirelessDebuggingIsSwitchedOffFirstOnlyWhenItReadOne() {
        assertEquals(HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS, HomeSetupRules.debuggingOffCommand("1"));
        assertEquals(HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS, HomeSetupRules.debuggingOffCommand("1\n"));
        assertEquals(HomeSetupCommands.DEBUGGING_OFF, HomeSetupRules.debuggingOffCommand("0"));
        assertEquals(HomeSetupCommands.DEBUGGING_OFF, HomeSetupRules.debuggingOffCommand("null"));
        assertEquals(HomeSetupCommands.DEBUGGING_OFF, HomeSetupRules.debuggingOffCommand(null));
    }
}

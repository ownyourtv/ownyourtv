package com.ownyourtv.launcher;

import com.ownyourtv.launcher.HomeDialogRules.Dialog;
import com.ownyourtv.launcher.HomeDialogRules.Turn;
import com.ownyourtv.sdk.OwnYourTvSdk;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The launcher's dialogs over Home (Set up as Home, D.b step 2; the update dialog, P13), with the SDK played by a
 * stand-in: whose turn a resume gives, when the update dialog opens on its arrival and in which order it asks, its
 * hold, one copy of each dialog, the launcher's two answers to the SDK, a computer's install, the "no key since Home
 * came to the front" flag, and behaviour 4 (every way one of its dialogs arrives). The SDK's own rules have their own tests in the SDK's
 * library, with the launcher played by plain values there.
 */
public class HomeDialogRulesTest {
    private static final HomeSetupDue.Due SESSION = HomeSetupDue.Due.SESSION;
    private static final HomeSetupDue.Due RECORD = HomeSetupDue.Due.RECORD;
    private static final HomeSetupDue.Due OFFER = HomeSetupDue.Due.OFFER;
    private static final HomeSetupDue.Due RUNNING = HomeSetupDue.Due.RUN_IN_FLIGHT;
    private static final HomeSetupDue.Due NOTHING = HomeSetupDue.Due.NONE;
    /** A Home: only its identity counts here. */
    private static final Object HOME = new Object();

    /**
     * The SDK: its answers set by the test, and a count of each question asked. {@link #onItsWay} is handed to
     * {@link HomeDialogRules#onItsWay} as the plain value it is.
     */
    private static final class StandInSdk implements HomeDialogRules.Sdk {
        boolean onItsWay;
        boolean open;
        boolean due;
        int dueAsked;
        int openAsked;

        @Override
        public boolean pageOpenOrOnItsWay() {
            openAsked++;
            return open || onItsWay;
        }

        @Override
        public boolean pageDueOverHome() {
            dueAsked++;
            return due;
        }
    }

    private final StandInSdk sdk = new StandInSdk();

    /** Rules with {@link #HOME} resumed and untouched, as when the update note's read comes back. */
    private static HomeDialogRules resumed(HomeDialogRules rules) {
        rules.homeResumed(HOME);
        return rules;
    }

    private boolean update(HomeDialogRules rules, HomeSetupDue.Due due) {
        return rules.updateArrived(HOME, false, () -> due, sdk);
    }

    // --- The resume ------------------------------------------------------------------------------------------------

    @Test public void aRunInFlightOpensNothingAndGivesTheSdkNoTurn() {
        HomeDialogRules rules = new HomeDialogRules();
        assertSame(Turn.NOTHING, rules.atResume(RUNNING));
        assertFalse(rules.homeSetupDue(RUNNING));
        rules.left(Dialog.HOME_SETUP);
        assertSame("whatever its flag", Turn.NOTHING, rules.atResume(RUNNING));
    }

    @Test public void homeSetupComesFirstAndTheSdkGetsATurnOnlyWhenNothingIsDue() {
        for (HomeSetupDue.Due due : new HomeSetupDue.Due[]{SESSION, RECORD, OFFER}) {
            assertSame(due.toString(), Turn.HOME_SETUP, new HomeDialogRules().atResume(due));
        }
        assertSame("the usual pages follow", Turn.SDK, new HomeDialogRules().atResume(NOTHING));
        assertSame(Dialog.HOME_SETUP, Dialog.values()[0]);
        assertSame(Dialog.UPDATE, Dialog.values()[Dialog.values().length - 1]);
    }

    /**
     * Behaviour 12: the update dialog is never offered at a resume, only on its arrival. A resume's only answers are
     * nothing, Set up as Home and the SDK's turn; with a version waiting and the dialog not held (its arrival would
     * open it), each state of Set up as Home still gives exactly the turn it gives without one.
     */
    @Test public void theResumeNeverOffersTheUpdateDialog() {
        assertEquals("a resume can answer nothing else", "[NOTHING, HOME_SETUP, SDK]",
                Arrays.toString(Turn.values()));
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        rules.left(Dialog.UPDATE);
        now[0] += HomeDialogRules.UPDATE_HOLD_MS;
        assertTrue("the update dialog is due on its arrival", update(rules, NOTHING));
        Turn[] expected = {Turn.SDK, Turn.HOME_SETUP, Turn.HOME_SETUP, Turn.HOME_SETUP, Turn.NOTHING};
        for (int i = 0; i < HomeSetupDue.Due.values().length; i++) {
            HomeSetupDue.Due due = HomeSetupDue.Due.values()[i];
            assertSame(due.toString(), expected[i], rules.atResume(due));
        }
    }

    /** Behaviour 9: Set up as Home due keeps the SDK out of that resume, even when its own start is refused. */
    @Test public void aResumeWithSetUpAsHomeDueOffersNoSdkPageEvenWhenItsStartIsRefused() {
        HomeDialogRules rules = new HomeDialogRules();
        assertSame(Turn.HOME_SETUP, rules.atResume(OFFER));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        assertSame("still Set up as Home at the second resume", Turn.HOME_SETUP, rules.atResume(OFFER));
        assertFalse("its start is refused: one copy on its way", rules.startNow(Dialog.HOME_SETUP));
    }

    @Test public void aSessionAlwaysOpens() {
        HomeDialogRules rules = new HomeDialogRules();
        rules.left(Dialog.HOME_SETUP);
        assertTrue(rules.homeSetupDue(SESSION));
        assertSame(Turn.HOME_SETUP, rules.atResume(SESSION));
    }

    @Test public void anUnfinishedRunOrAnUnseenResultOpensUnlessLeft() {
        HomeDialogRules rules = new HomeDialogRules();
        assertTrue(rules.homeSetupDue(RECORD));
        assertTrue("opening sets nothing", rules.homeSetupDue(RECORD));
        rules.left(Dialog.HOME_SETUP);
        assertFalse(rules.homeSetupDue(RECORD));
        assertSame("the usual pages follow", Turn.SDK, rules.atResume(RECORD));
        assertTrue("a new process opens it again", new HomeDialogRules().homeSetupDue(RECORD));
    }

    @Test public void anOfferOncePerProcess() {
        HomeDialogRules rules = new HomeDialogRules();
        assertTrue(rules.homeSetupDue(OFFER));
        rules.left(Dialog.HOME_SETUP);   // "Not now"
        assertFalse(rules.homeSetupDue(OFFER));
        assertSame(Turn.SDK, rules.atResume(OFFER));
    }

    @Test public void homeSetupClosedLeavesTheSdksTurnAndNothingOfTheSdkBringsItBack() {
        HomeDialogRules rules = new HomeDialogRules();
        rules.left(Dialog.HOME_SETUP);
        assertSame(Turn.SDK, rules.atResume(RECORD));
        // Whatever the SDK's pages do meanwhile (a page left, a page open), its flag is the launcher's alone.
        sdk.open = true;
        sdk.due = true;
        assertSame(Turn.SDK, rules.atResume(RECORD));
        assertFalse(rules.homeSetupDue(OFFER));
    }

    @Test public void homeSetupHasAFlagAndTheUpdateDialogNone() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        assertTrue(rules.homeSetupDue(OFFER));
        rules.left(Dialog.UPDATE);
        assertTrue("the update dialog's hold is not Set up as Home's flag", rules.homeSetupDue(OFFER));
        rules.left(Dialog.HOME_SETUP);
        assertFalse(rules.homeSetupDue(OFFER));
        rules.left(Dialog.UPDATE);
        assertFalse("and Set up as Home's flag is not the update's hold", update(rules, NOTHING));
    }

    // --- The update dialog's arrival -------------------------------------------------------------------------------

    @Test public void theUpdateDialogOpensOnArrivalOnlyWhenNothingElseIsDueOrOpen() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        assertTrue(update(rules, NOTHING));
        sdk.due = true;
        assertFalse("a page of the SDK is due, the notice included", update(rules, NOTHING));
        sdk.due = false;
        sdk.onItsWay = true;
        assertFalse("a page of the SDK is on its way", update(rules, NOTHING));
        sdk.onItsWay = false;
        sdk.open = true;
        assertFalse("a page of the SDK is open, the screensaver dialog included", update(rules, NOTHING));
        sdk.open = false;
        rules.startNow(Dialog.HOME_SETUP);
        assertFalse("its own dialog is on its way", update(rules, NOTHING));
        rules.created(Dialog.HOME_SETUP);
        assertFalse("open", update(rules, NOTHING));
        rules.destroyed(Dialog.HOME_SETUP);
        assertTrue(update(rules, NOTHING));
        assertFalse("Set up as Home is due", update(rules, OFFER));
        assertFalse("a run is in flight", update(rules, RUNNING));
    }

    /** Behaviours 2 and 5: the SDK's "due" (which may drop a pending level) after every other check, before the hold. */
    @Test public void theUpdateAsksTheSdksDueAfterItsOpenChecksAndSetUpAsHomeAndBeforeItsHold() {
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        sdk.open = true;
        assertFalse(update(rules, NOTHING));
        assertEquals("an SDK page open: not asked", 0, sdk.dueAsked);
        sdk.open = false;
        rules.startNow(Dialog.UPDATE);
        assertFalse(update(rules, NOTHING));
        assertEquals("its own dialog on its way: not asked", 0, sdk.dueAsked);
        assertEquals("nor the SDK's open, once its own answered", 1, sdk.openAsked);
        rules.created(Dialog.UPDATE);
        rules.destroyed(Dialog.UPDATE);
        assertFalse(update(rules, RUNNING));
        assertFalse(update(rules, SESSION));
        assertEquals("a run in flight or Set up as Home due: not asked", 0, sdk.dueAsked);
        rules.left(Dialog.UPDATE);
        assertFalse("held", update(rules, NOTHING));
        assertEquals("asked though held: the hold comes after it", 1, sdk.dueAsked);
        now[0] += HomeDialogRules.UPDATE_HOLD_MS;
        assertTrue(update(rules, NOTHING));
        assertEquals(2, sdk.dueAsked);
    }

    @Test public void theUpdateDialogOnArrivalOnlyOverTheResumedHomeWithNoKeyPressed() {
        HomeDialogRules rules = new HomeDialogRules();
        assertFalse("no Home came to the front", update(rules, NOTHING));
        rules.homeResumed(HOME);
        assertFalse("that Home is finishing or destroyed", rules.updateArrived(HOME, true, () -> NOTHING, sdk));
        assertFalse("another Home", rules.updateArrived(new Object(), false, () -> NOTHING, sdk));
        assertTrue(update(rules, NOTHING));
        assertEquals("the SDK asked only for the arrival that got past the Home's checks", 1, sdk.dueAsked);
    }

    @Test public void aBuildWithNoAdServerOffersTheUpdateDialogOnItsHoldAlone() {
        // No ad server: the SDK answers no to everything, touching nothing.
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        assertTrue(update(rules, NOTHING));
        rules.left(Dialog.UPDATE);
        assertFalse(update(rules, NOTHING));
        now[0] += HomeDialogRules.UPDATE_HOLD_MS;
        assertTrue(update(rules, NOTHING));
    }

    @Test public void theUpdateDialogOnceLeftIsHeldForADay() {
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        rules.left(Dialog.UPDATE);
        assertFalse(update(rules, NOTHING));
        now[0] += HomeDialogRules.UPDATE_HOLD_MS - 1;
        assertFalse(update(rules, NOTHING));
        now[0] += 1;
        assertTrue(update(rules, NOTHING));
        assertSame("the hold is not a turn of the resume", Turn.SDK, rules.atResume(NOTHING));
    }

    /** The hold lives in the process's rules: a new process (new rules) is not held, the old one still is. */
    @Test public void aNewProcessOffersTheUpdateDialogAgain() {
        HomeDialogRules before = resumed(new HomeDialogRules(() -> 5L));
        before.left(Dialog.UPDATE);
        assertFalse("held in the process that left it", update(before, NOTHING));
        assertTrue("not in a new one", update(resumed(new HomeDialogRules(() -> 5L)), NOTHING));
    }

    @Test public void theUpdateDialogWaitsWhileTheScreensaverDialogIsOpen() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        sdk.open = true;    // the screensaver's one-time dialog, open
        assertFalse(update(rules, NOTHING));
        sdk.open = false;
        assertTrue(update(rules, NOTHING));
    }

    // --- The launcher's answers to the SDK -------------------------------------------------------------------------

    /** Behaviour 11: the notice is held back by Set up as Home and a run, never by an update dialog that is due. */
    @Test public void theLaunchersDueIsARunOrSetUpAsHomeAndNeverTheUpdateDialog() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        assertTrue(rules.dialogDue(RUNNING));
        assertTrue(rules.dialogDue(SESSION));
        assertTrue(rules.dialogDue(RECORD));
        assertTrue(rules.dialogDue(OFFER));
        assertTrue("an update waits and is not held", update(rules, NOTHING));
        assertFalse("still not due for the SDK's notice", rules.dialogDue(NOTHING));
        rules.left(Dialog.HOME_SETUP);
        assertFalse("an offer left no longer holds the notice", rules.dialogDue(OFFER));
        assertFalse(rules.dialogDue(RECORD));
        assertTrue(rules.dialogDue(SESSION));
        assertTrue(rules.dialogDue(RUNNING));
    }

    @Test public void theLaunchersOpenAnswerCountsBothDialogsAndARecreatedOneOnce() {
        for (Dialog dialog : Dialog.values()) {
            HomeDialogRules rules = new HomeDialogRules();
            assertFalse(rules.openOrOnItsWay());
            rules.startNow(dialog);
            assertTrue(dialog + " on its way", rules.openOrOnItsWay());
            rules.created(dialog);
            assertTrue(dialog + " open", rules.openOrOnItsWay());
            // A configuration change: the new activity may be created before the old one is destroyed.
            rules.created(dialog);
            rules.destroyed(dialog);
            assertTrue(rules.openOrOnItsWay());
            rules.destroyed(dialog);
            assertFalse(rules.openOrOnItsWay());
            rules.destroyed(dialog);
            assertFalse("never below none", rules.openOrOnItsWay());
        }
    }

    @Test public void aDialogOnItsWayIsSeenUntilCreatedOrForFiveSecondsAndSoIsTheSdks() {
        long[] now = {0};
        HomeDialogRules rules = new HomeDialogRules(() -> now[0]);
        assertFalse(rules.onItsWay(sdk.onItsWay));
        rules.startNow(Dialog.HOME_SETUP);
        assertTrue(rules.onItsWay(sdk.onItsWay));
        rules.created(Dialog.HOME_SETUP);
        assertFalse("created: no longer on its way", rules.onItsWay(sdk.onItsWay));
        assertTrue("but open", rules.openOrOnItsWay());
        sdk.onItsWay = true;
        assertTrue("one of the SDK's pages on its way", rules.onItsWay(sdk.onItsWay));
        sdk.onItsWay = false;
        rules.startNow(Dialog.UPDATE);
        now[0] += HomeDialogRules.STARTING_MS;
        assertFalse("a start that never arrived", rules.onItsWay(sdk.onItsWay));
    }

    // --- One copy, and the windows ---------------------------------------------------------------------------------

    /** Behaviour 8: the check and the mark are one call. */
    @Test public void oneCopyOfEachDialogAndOneOnItsWayDoesNotHoldTheOtherBack() {
        HomeDialogRules rules = new HomeDialogRules();
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        assertFalse("a double press on the settings row", rules.startNow(Dialog.HOME_SETUP));
        assertTrue("another dialog is not held back", rules.mayStart(Dialog.UPDATE));
        assertTrue(rules.startNow(Dialog.UPDATE));
        assertFalse(rules.mayStart(Dialog.UPDATE));
        rules.created(Dialog.HOME_SETUP);
        assertTrue("a created dialog no longer counts as on its way", rules.mayStart(Dialog.HOME_SETUP));
    }

    @Test public void aStartThatNeverArrivesStopsCountingAfterItsTime() {
        long[] now = {1_000};
        HomeDialogRules rules = new HomeDialogRules(() -> now[0]);
        rules.startNow(Dialog.UPDATE);
        now[0] += HomeDialogRules.STARTING_MS - 1;
        assertFalse(rules.mayStart(Dialog.UPDATE));
        assertTrue(rules.openOrOnItsWay());
        now[0] += 1;
        assertTrue(rules.mayStart(Dialog.UPDATE));
        assertFalse(rules.openOrOnItsWay());
    }

    /**
     * Behaviour 3: the launcher's window is five seconds and the reservation waits it and one second more. (That the
     * SDK's window is no longer than this is held below, against the SDK's public constant.)
     */
    @Test public void theWindowsAreFiveSecondsAndTheReservationWaitsOneSecondMore() {
        assertEquals(5_000, HomeDialogRules.STARTING_MS);
        assertEquals(HomeDialogRules.STARTING_MS + 1_000, HomeSetup.RESERVE_LIMIT_MS);
        assertEquals(24 * 60 * 60_000L, HomeDialogRules.UPDATE_HOLD_MS);
    }

    /** Behaviour 3, from the launcher's side: the SDK's pages count as on their way no longer than its own dialogs. */
    @Test public void theSdksWindowIsNoLongerThanTheLaunchers() {
        assertEquals(5_000, OwnYourTvSdk.PAGE_ON_ITS_WAY_MS);
        assertTrue(OwnYourTvSdk.PAGE_ON_ITS_WAY_MS <= HomeDialogRules.STARTING_MS);
    }

    // --- A computer's install --------------------------------------------------------------------------------------

    /** Rules with a computer's install under way: Home was created by a start that says so. */
    private static HomeDialogRules computerInstall() {
        HomeDialogRules rules = new HomeDialogRules();
        rules.homeStarted(false, true);
        return rules;
    }

    /** That nothing opens by itself over a Home left alone, whatever is due. */
    private void assertSilent(String why, HomeDialogRules rules) {
        rules.homeResumed(HOME);
        assertTrue(why, rules.computerInstall());
        for (HomeSetupDue.Due due : HomeSetupDue.Due.values()) {
            assertSame(why + ": no dialog and no turn for the SDK, " + due, Turn.NOTHING, rules.atResume(due));
            assertFalse(why + ": no update dialog, " + due, update(rules, due));
            assertTrue(why + ": the SDK's own news waits, " + due, rules.dialogDue(due));
        }
    }

    /** That the usual order holds: the offer first; with nothing of the launcher's due, the SDK's turn (the welcome). */
    private void assertUsual(String why, HomeDialogRules rules) {
        rules.homeResumed(HOME);
        assertFalse(why, rules.computerInstall());
        assertSame(why, Turn.HOME_SETUP, rules.atResume(OFFER));
        assertSame(why, Turn.HOME_SETUP, rules.atResume(RECORD));
        assertSame(why, Turn.SDK, rules.atResume(NOTHING));
        assertFalse(why, rules.dialogDue(NOTHING));
        assertTrue(why, update(rules, NOTHING));
    }

    @Test public void nothingOpensByItselfDuringAComputersInstall() {
        assertUsual("an ordinary first start", new HomeDialogRules());
        int asked = sdk.openAsked + sdk.dueAsked;
        assertSilent("the start check created Home", computerInstall());
        assertEquals("the SDK is not even asked", asked, sdk.openAsked + sdk.dueAsked);
        HomeDialogRules rules = new HomeDialogRules();
        rules.homeStarted(false, false);
        assertUsual("an ordinary start", rules);
        rules.homeStarted(false, true);
        assertSilent("the start check reached the Home that was there", rules);
    }

    /** Back at Home from an app, a dialog or the TV's own Home: resumes and pauses with no new intent. */
    @Test public void aResumeWithNoNewStartKeepsTheComputersInstall() {
        HomeDialogRules rules = computerInstall();
        for (int i = 0; i < 3; i++) {
            assertSilent("resume " + i, rules);
            rules.keyPressed(HOME);
            rules.homePaused(HOME);
        }
        assertSilent("a key on Home does not end it", rules);
    }

    @Test public void aStartThatDoesNotSaySoEndsTheComputersInstall() {
        HomeDialogRules rules = computerInstall();
        assertSilent("the start check", rules);
        rules.homeStarted(false, false);
        assertUsual("opened from the TV's own Home: what was due is offered, nothing counts as left", rules);
        rules.homeStarted(false, true);
        assertSilent("and a later start check begins it again", rules);
    }

    /**
     * A Home made again from its saved state (a changed setting or language) still holds the intent it was first
     * started with. That is no start: it neither begins an install that is over nor ends one that lasts.
     */
    @Test public void aHomeMadeAgainFromItsSavedStateChangesNothing() {
        HomeDialogRules lasting = new HomeDialogRules();
        lasting.homeStarted(false, false);
        lasting.homeStarted(false, true);
        lasting.homeStarted(true, false);
        assertSilent("first started by a person, then the start check: the old intent does not end it", lasting);

        HomeDialogRules over = computerInstall();
        over.homeStarted(false, false);
        over.homeStarted(true, true);
        assertUsual("first started by the start check, then by a person: the old intent does not begin it again", over);

        HomeDialogRules newProcess = new HomeDialogRules();
        newProcess.homeStarted(true, true);
        assertUsual("it ended with the process it lived in", newProcess);
        newProcess.homeStarted(false, true);
        assertSilent("a start check that reaches such a Home counts: its intent comes after the saved state", newProcess);
    }

    @Test public void oursBeingTheTvsHomeEndsTheComputersInstall() {
        HomeDialogRules rules = computerInstall();
        rules.homeResumed(HOME);
        assertSame(Turn.NOTHING, rules.atResume(OFFER));
        rules.oursBecameHome();
        assertSame("at that same resume the SDK's turn, the welcome", Turn.SDK, rules.atResume(NOTHING));
        assertUsual("and it does not come back when Home changes back", rules);
    }

    /** The read that tells the update's arrival what is due may be the one that finds OwnYourTV to be Home. */
    @Test public void theUpdatesArrivalMayFindOutThatOursIsHome() {
        HomeDialogRules rules = resumed(computerInstall());
        sdk.due = true;
        assertFalse("the welcome is due: it comes first", rules.updateArrived(HOME, false, () -> {
            rules.oursBecameHome();
            return NOTHING;
        }, sdk));
        assertEquals("asked, since the install is over", 1, sdk.dueAsked);
        sdk.due = false;
        assertTrue(update(rules, NOTHING));
    }

    /** The settings row's press: a start on request ({@link HomeDialogs#openHomeSetup}), whatever is held. */
    @Test public void aDialogTheViewerAsksForOpensDuringAComputersInstall() {
        HomeDialogRules rules = computerInstall();
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        rules.created(Dialog.HOME_SETUP);
        assertTrue(rules.openOrOnItsWay());
        rules.left(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);
        assertSilent("and asking for it does not end the install", rules);
    }

    // --- The "no key since Home came to the front" flag ------------------------------------------------------------

    @Test public void theResumedHomeIsUntouchedUntilAKeyOrAPause() {
        HomeDialogRules rules = new HomeDialogRules();
        Object other = new Object();
        assertFalse("before any Home", rules.untouched(HOME));
        rules.homeResumed(HOME);
        assertTrue(rules.untouched(HOME));
        assertFalse("another Home", rules.untouched(other));
        rules.keyPressed(other);
        assertTrue("a key on another Home changes nothing", rules.untouched(HOME));
        rules.homePaused(other);
        assertTrue("nor its pause", rules.untouched(HOME));
        rules.keyPressed(HOME);
        assertFalse("a key on it", rules.untouched(HOME));
        rules.homeResumed(HOME);
        assertTrue("a new resume starts afresh", rules.untouched(HOME));
        rules.homePaused(HOME);
        assertFalse("paused or destroyed", rules.untouched(HOME));
        rules.keyPressed(HOME);
        rules.homeResumed(HOME);
        assertTrue("a key while paused counts for nothing", rules.untouched(HOME));
    }

    // --- Behaviour 4: every way a dialog arrives ---------------------------------------------------------------------

    /**
     * Behaviour 4: every way one of the launcher's dialogs arrives still opens it, each through its own entry of the
     * rules, the SDK played by the stand-in with nothing of its own due or open: Home's resume (Set up as Home due),
     * the settings row's press and a run's safe point over the Home in front (both a start on request, whatever the
     * dialog's flag: HomeDialogs.openHomeSetup and openHomeSetupOverHome), and the update's arrival over the resumed
     * Home. (The SDK's pages: the SDK's own test of behaviour 4.)
     */
    @Test public void behaviour4EveryWayALaunchersDialogArrivesStillOpensIt() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        assertSame("Home's resume", Turn.HOME_SETUP, rules.atResume(OFFER));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        rules.homePaused(HOME);
        rules.created(Dialog.HOME_SETUP);
        rules.left(Dialog.HOME_SETUP);   // "Not now"
        rules.destroyed(Dialog.HOME_SETUP);
        rules.homeResumed(HOME);
        assertSame("left: the next resume is the SDK's turn", Turn.SDK, rules.atResume(OFFER));
        assertTrue("the settings row's press, whatever the flag", rules.startNow(Dialog.HOME_SETUP));
        rules.created(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);
        assertTrue("a run's safe point over the Home in front", rules.startNow(Dialog.HOME_SETUP));
        rules.created(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);
        rules.homeResumed(HOME);
        assertTrue("the update's arrival over the resumed Home", update(rules, NOTHING));
        assertTrue(rules.startNow(Dialog.UPDATE));
        assertTrue("on its way", rules.openOrOnItsWay());
    }

    // --- The six lasting scenarios, the SDK played by the stand-in --------------------------------------------------

    /** Scenario 1: two Home resumes in quick succession open one dialog. */
    @Test public void scenario1TwoHomeResumesInQuickSuccessionOpenOneDialog() {
        HomeDialogRules rules = new HomeDialogRules();
        assertSame(Turn.HOME_SETUP, rules.atResume(OFFER));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        assertSame(Turn.HOME_SETUP, rules.atResume(OFFER));
        assertFalse("not started again", rules.startNow(Dialog.HOME_SETUP));
        rules.created(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);     // the Home key took it away
        assertSame(Turn.HOME_SETUP, rules.atResume(OFFER));
        assertTrue("offered again at the next Home", rules.startNow(Dialog.HOME_SETUP));
    }

    /** Scenario 2: an update arrives while an SDK dialog is open. */
    @Test public void scenario2AnUpdateArrivesWhileAnSdkDialogIsOpen() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        sdk.open = true;
        assertFalse(update(rules, NOTHING));
        assertEquals("the SDK's due is not asked over an open page", 0, sdk.dueAsked);
        sdk.open = false;
        assertTrue("once it closes, the next arrival opens it", update(rules, NOTHING));
    }

    /** Scenario 3: an earnings notice arrives while Set up as Home is due or running. */
    @Test public void scenario3ANoticeArrivesWhileSetUpAsHomeIsDueOrRunning() {
        HomeDialogRules rules = new HomeDialogRules();
        assertTrue("due: the notice waits", rules.dialogDue(OFFER));
        assertTrue("a run in flight: the notice waits", rules.dialogDue(RUNNING));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        assertTrue("on its way: the notice waits", rules.openOrOnItsWay());
        rules.created(Dialog.HOME_SETUP);
        assertTrue("open: the notice waits", rules.openOrOnItsWay());
        rules.left(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);
        assertFalse(rules.openOrOnItsWay());
        assertFalse("closed: the notice may open", rules.dialogDue(OFFER));
    }

    /** Scenario 4: a key pressed on Home stops an update dialog nobody asked for. */
    @Test public void scenario4AKeyPressedOnHomeStopsAnUpdateDialogNobodyAskedFor() {
        HomeDialogRules rules = resumed(new HomeDialogRules());
        rules.keyPressed(HOME);
        assertFalse(update(rules, NOTHING));
        assertEquals("nothing of the SDK is asked", 0, sdk.dueAsked + sdk.openAsked);
        rules.homePaused(HOME);
        rules.homeResumed(HOME);
        assertTrue("the next resume reads the note again", update(rules, NOTHING));
    }

    /** Scenario 5: a dialog that fails to open does not block the next. */
    @Test public void scenario5ADialogThatFailsToOpenDoesNotBlockTheNext() {
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));      // never created
        assertFalse("held while it may still come", update(rules, NOTHING));
        now[0] += HomeDialogRules.STARTING_MS;
        assertFalse(rules.onItsWay(sdk.onItsWay));
        assertTrue("the update dialog opens", update(rules, NOTHING));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
    }

    /** Scenario 6: Set up as Home and the update dialog work when advertising is not there. */
    @Test public void scenario6SetUpAsHomeAndTheUpdateDialogWorkWithNoAdvertising() {
        // The SDK of a build with no ad server: nothing open, nothing on its way, nothing due.
        long[] now = {1_000};
        HomeDialogRules rules = resumed(new HomeDialogRules(() -> now[0]));
        assertSame(Turn.HOME_SETUP, rules.atResume(OFFER));
        assertTrue(rules.startNow(Dialog.HOME_SETUP));
        rules.created(Dialog.HOME_SETUP);
        rules.left(Dialog.HOME_SETUP);
        rules.destroyed(Dialog.HOME_SETUP);
        assertSame(Turn.SDK, rules.atResume(OFFER));
        assertTrue(update(rules, NOTHING));
        assertTrue(rules.startNow(Dialog.UPDATE));
        rules.created(Dialog.UPDATE);
        assertFalse("its own dialog open", update(rules, NOTHING));
        rules.left(Dialog.UPDATE);
        rules.destroyed(Dialog.UPDATE);
        assertFalse("held", update(rules, NOTHING));
    }
}

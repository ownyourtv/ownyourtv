package com.ownyourtv.setup;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import static com.ownyourtv.setup.HomeSetupSteps.Effect;
import static com.ownyourtv.setup.HomeSetupSteps.NotAllowed;
import static com.ownyourtv.setup.HomeSetupSteps.Start;
import static com.ownyourtv.setup.HomeSetupSteps.Step;
import static com.ownyourtv.setup.HomeSetupSteps.Why;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The dialog's steps: every row of the plan's table, and the presses that must do nothing. */
public class HomeSetupStepsTest {
    private static final List<Effect> NONE = Collections.emptyList();
    private static final String STOCK = "com.google.android.apps.tv.launcherx";

    private static List<Effect> fx(Effect... effects) {
        return Arrays.asList(effects);
    }

    private static HomeSetupRules.Decision go(boolean helperOff) {
        return HomeSetupRules.Decision.go(new HomeSetupRules.Go(STOCK, STOCK + "/.Home", helperOff, false));
    }

    private static HomeSetupState state(HomeSetupState.Journal journal, boolean unseen, HomeSetupState.Reason why) {
        return new HomeSetupState(true, journal, STOCK, STOCK + "/.Home", STOCK + "/.Home", true,
                new LinkedHashMap<>(), 5, HomeSetupState.NONE, unseen, why, false);
    }

    /** From Intro to Confirm along the happy path. */
    private static HomeSetupSteps atConfirm(boolean helperOff) {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        assertEquals(fx(Effect.WATCH_PORT), s.onContinue());
        assertEquals(NONE, s.onPort(true));
        assertEquals(Step.ALLOW, s.step());
        assertEquals(fx(Effect.CONNECT), s.onContinue());
        assertTrue(s.waiting());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.READ_AND_DECIDE), s.onKeyProved());
        assertEquals(Step.WORKING, s.step());
        assertEquals(NONE, s.onDecision(go(helperOff)));
        assertEquals(Step.CONFIRM, s.step());
        return s;
    }

    @Test
    public void theHappyPathEndsWithDebuggingOffAndTheKeyGone() {
        HomeSetupSteps s = atConfirm(true);
        assertTrue(s.helperOff());
        assertEquals(NONE, s.startEffects());
        assertEquals(fx(Effect.RUN_TAKEOVER), s.onConfirm());
        assertEquals(Step.WORKING, s.step());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.RESTART_PENDING,
                state(HomeSetupState.Journal.HELPER_OFF, true, null)));
        assertEquals(Step.RESTART, s.step());
        assertEquals(NONE, s.onBack());
        assertEquals(fx(Effect.RESTART_TV), s.onRestartNow());

        // After the restart (boot 6 > 5) OwnYourTV is opened again: the dialog is made from the record, and recovers.
        HomeSetupSteps after = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), false, 6);
        assertEquals(Step.WORKING, after.step());
        assertEquals(fx(Effect.RECOVER), after.startEffects());
        assertEquals("given once", NONE, after.startEffects());
        assertEquals(NONE, after.onBack());
        assertEquals(NONE, after.onRunEnded(HomeSetupRun.Outcome.DONE, state(HomeSetupState.Journal.DONE, true,
                null)));
        assertEquals(Step.DONE, after.step());
        assertEquals(fx(Effect.SWITCH_DEBUGGING_OFF), after.onSwitchItOff());

        // Or the dialog vanished before Done showed: it is made again from the record.
        HomeSetupSteps done = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 6);
        assertEquals(Step.DONE, done.step());
        assertEquals(NONE, done.startEffects());
        assertEquals(fx(Effect.SWITCH_DEBUGGING_OFF), done.onSwitchItOff());
        assertTrue(done.waiting());
        assertEquals(NONE, done.onSwitchItOff());
        assertEquals(fx(Effect.DELETE_KEY, Effect.MARK_SEEN),
                done.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF));
        // Done stays up: "USB debugging is off." and "Close".
        assertEquals(Step.DONE, done.step());
        assertTrue(done.debuggingOff());
        assertFalse(done.waiting());
        assertEquals(fx(Effect.FINISH), done.onClose());
        assertEquals(Step.FINISHED, done.step());
    }

    @Test
    public void doneStaysUpOnceDebuggingIsProvedOffAndOnlyCloseOrBackFinish() {
        HomeSetupSteps done = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5);
        assertFalse(done.debuggingOff());
        assertEquals("Close is not offered before", NONE, done.onClose());
        done.onSwitchItOff();
        assertEquals(NONE, done.onDebuggingOff(HomeSetupRules.Debugging.STILL_ON));
        assertTrue(done.debuggingStillOn());
        assertEquals(fx(Effect.CHECK_DEBUGGING_OFF), done.onCheckAgain());
        assertEquals(fx(Effect.DELETE_KEY, Effect.MARK_SEEN), done.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF));
        assertTrue(done.debuggingOff());
        assertFalse("proved off clears still on", done.debuggingStillOn());
        // The other presses do nothing there.
        assertEquals(NONE, done.onSwitchItOff());
        assertEquals(NONE, done.onKeepItOn());
        assertEquals(NONE, done.onCheckAgain());
        assertEquals(NONE, done.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF));
        assertEquals(Step.DONE, done.step());
        assertEquals("Back closes as Close does", fx(Effect.FINISH), done.onBack());
        assertEquals(Step.FINISHED, done.step());
        assertFalse(done.debuggingOff());
    }

    @Test
    public void aTvWithoutTheRestartGoesFromWorkingToDone() {
        HomeSetupSteps s = atConfirm(false);
        assertEquals(fx(Effect.RUN_TAKEOVER), s.onConfirm());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.DONE, state(HomeSetupState.Journal.DONE, true, null)));
        assertEquals(Step.DONE, s.step());
    }

    @Test
    public void debuggingStillOnAsksAndChecksAgain() {
        HomeSetupSteps done = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5);
        done.onSwitchItOff();
        assertEquals(NONE, done.onDebuggingOff(HomeSetupRules.Debugging.STILL_ON));
        assertTrue(done.debuggingStillOn());
        assertFalse(done.waiting());
        assertEquals(fx(Effect.CHECK_DEBUGGING_OFF), done.onCheckAgain());
        assertEquals(NONE, done.onDebuggingOff(HomeSetupRules.Debugging.NOT_PROVED));
        assertEquals(Step.DONE, done.step());
        assertEquals(fx(Effect.DELETE_KEY, Effect.MARK_SEEN, Effect.FINISH), done.onKeepItOn());
    }

    @Test
    public void keepItOnStillDeletesTheKey() {
        HomeSetupSteps done = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5);
        assertEquals(NONE, done.onBack());
        assertEquals(fx(Effect.DELETE_KEY, Effect.MARK_SEEN, Effect.FINISH), done.onKeepItOn());
    }

    @Test
    public void notNowClosesWithoutAChange() {
        assertEquals(fx(Effect.FINISH), HomeSetupSteps.start(Start.OFFER).onNotNow());
        assertEquals(fx(Effect.FINISH), atConfirm(false).onNotNow());
        assertEquals(fx(Effect.FINISH), HomeSetupSteps.start(Start.OFFER).onBack());
    }

    @Test
    public void debuggingMovesOnOnlyWithThePortOpen() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        s.onContinue();
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(fx(Effect.OPEN_SETTINGS), s.onOpenSettings());
        assertEquals(NONE, s.onPort(false));
        assertEquals(Step.DEBUGGING, s.step());
        s.onPort(true);
        assertEquals(Step.ALLOW, s.step());
        assertFalse(s.waiting());
        assertEquals(fx(Effect.WATCH_PORT), s.onPort(false));
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(NONE, s.onBack());
        assertEquals(Step.INTRO, s.step());
    }

    @Test
    public void backWhileTheTvAsksGivesTheAttemptUp() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        assertEquals(fx(Effect.CANCEL_ATTEMPT, Effect.WATCH_PORT), s.onBack());
        assertEquals(Step.DEBUGGING, s.step());
        assertFalse(s.waiting());
        // A late answer of that attempt moves nothing.
        assertEquals(NONE, s.onConnected());
        assertEquals(NONE, s.onKeyProved());
        assertEquals(Step.DEBUGGING, s.step());
    }

    @Test
    public void notAllowedHasTwoReasonsAndTryAgainConnects() {
        for (NotAllowed how : NotAllowed.values()) {
            HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
            s.onContinue();
            s.onPort(true);
            s.onContinue();
            if (how == NotAllowed.TICK_MISSING) assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
            assertEquals(NONE, s.onNotAllowed(how));
            assertEquals(Step.NOT_ALLOWED, s.step());
            assertEquals(how, s.notAllowed());
            assertEquals(fx(Effect.CONNECT), s.onTryAgain());
            assertEquals(Step.ALLOW, s.step());
            assertTrue(s.waiting());
            assertNull(s.notAllowed());
            s.onNotAllowed(how);
            assertEquals(NONE, s.onBack());
            assertEquals(Step.ALLOW, s.step());
            assertFalse(s.waiting());
        }
    }

    @Test
    public void theWifiStepChecksAgain() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        assertEquals(NONE, s.onDecision(HomeSetupRules.Decision.wifi(HomeSetupRules.Wifi.HELPER_OWNS_IT)));
        assertEquals(Step.WIFI, s.step());
        assertEquals(HomeSetupRules.Wifi.HELPER_OWNS_IT, s.wifi());
        assertEquals(fx(Effect.READ_AND_DECIDE), s.onCheckAgain());
        s.onDecision(go(true));
        assertEquals(Step.CONFIRM, s.step());
    }

    @Test
    public void cannotIsRememberedOnClose() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        s.onDecision(HomeSetupRules.Decision.cannot(HomeSetupRules.Cannot.UNKNOWN_HOME));
        assertEquals(Step.CANNOT, s.step());
        assertEquals(Why.UNKNOWN_HOME, s.cannot());
        assertEquals(fx(Effect.REMEMBER_CANNOT, Effect.FINISH), s.onClose());
    }

    @Test
    public void everyCannotOfTheRulesHasAWhy() {
        for (HomeSetupRules.Cannot cannot : HomeSetupRules.Cannot.values()) {
            assertEquals(cannot.name(), Why.valueOf(cannot.name()).name());
        }
    }

    @Test
    public void alreadyHomeGoesToDone() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        s.onDecision(HomeSetupRules.Decision.alreadyHome());
        assertEquals(Step.DONE, s.step());
    }

    @Test
    public void backDoesNothingWhileTheRunWorks() {
        HomeSetupSteps s = atConfirm(false);
        s.onConfirm();
        assertEquals(NONE, s.onBack());
        assertEquals(NONE, s.onNotNow());
        assertEquals(NONE, s.onContinue());
        assertEquals(Step.WORKING, s.step());
        assertEquals(Step.WORKING, HomeSetupSteps.resume(HomeSetupState.EMPTY, true, 5).step());
        assertEquals(NONE, HomeSetupSteps.resume(HomeSetupState.EMPTY, true, 5).onBack());
    }

    @Test
    public void aRunThatEndedInAPutBackShowsWhy() {
        HomeSetupSteps s = atConfirm(true);
        s.onConfirm();
        s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK, state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.STOCK_KEPT));
        assertEquals(Step.PUT_BACK, s.step());
        assertEquals(HomeSetupState.Reason.STOCK_KEPT, s.reason());
        assertFalse(s.putBackStopped());
        assertEquals(fx(Effect.MARK_SEEN, Effect.FINISH), s.onClose());

        HomeSetupSteps stopped = atConfirm(true);
        stopped.onConfirm();
        stopped.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_STOPPED, state(HomeSetupState.Journal.PUTTING_BACK, true,
                HomeSetupState.Reason.NOT_VERIFIED));
        assertTrue(stopped.putBackStopped());
    }

    @Test
    public void aRunThatStoppedOrBrokeIsACannotThatIsNotRemembered() {
        HomeSetupSteps s = atConfirm(true);
        s.onConfirm();
        s.onRunEnded(HomeSetupRun.Outcome.STOPPED, HomeSetupState.EMPTY);
        assertEquals(Why.STOPPED, s.cannot());
        assertTrue(s.restartAdvised());
        assertEquals(fx(Effect.FINISH), s.onClose());

        HomeSetupSteps lost = atConfirm(true);
        lost.onConfirm();
        lost.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, HomeSetupState.EMPTY);
        assertEquals(Why.INTERRUPTED, lost.cannot());
        assertFalse(lost.restartAdvised());
        assertEquals(fx(Effect.FINISH), lost.onClose());
    }

    @Test
    public void theRecordDecidesTheDialogWhenItOpensAgain() {
        // "Helper off" in the same boot, or an unknown count: Restart.
        assertEquals(Step.RESTART, HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, false, null),
                false, 5).step());
        assertEquals(Step.RESTART, HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null),
                false, HomeSetupState.NONE).step());
        assertNull(HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, false, null), false, 5));
        assertNull(HomeSetupSteps.resume(HomeSetupState.EMPTY, false, 5));
        assertNull(HomeSetupSteps.resume(state(HomeSetupState.Journal.PUT_BACK, false, null), false, 5));
        HomeSetupSteps back = HomeSetupSteps.resume(state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.HELPER_CAME_BACK), false, 5);
        assertEquals(Step.PUT_BACK, back.step());
        assertEquals(HomeSetupState.Reason.HELPER_CAME_BACK, back.reason());
        assertFalse(back.putBackStopped());
        assertEquals(NONE, back.startEffects());
        HomeSetupSteps stopped = HomeSetupSteps.resume(state(HomeSetupState.Journal.PUTTING_BACK, true,
                HomeSetupState.Reason.NOT_VERIFIED), false, 5);
        assertEquals(Step.PUT_BACK, stopped.step());
        assertTrue(stopped.putBackStopped());
        assertEquals(NONE, stopped.startEffects());
        HomeSetupSteps unreadable = HomeSetupSteps.resume(HomeSetupState.UNREADABLE, false, 5);
        assertEquals("the way through the connection first", Step.INTRO, unreadable.step());
        assertTrue(unreadable.recordUnreadable());
        assertEquals(NONE, unreadable.startEffects());
        // A run going: Working, nothing to start.
        HomeSetupSteps running = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), true, 6);
        assertEquals(Step.WORKING, running.step());
        assertEquals(NONE, running.startEffects());
        // Restart stays until the TV restarts: Back does nothing, and the restart can be asked again.
        HomeSetupSteps restart = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), false, 5);
        assertEquals(NONE, restart.startEffects());
        assertEquals(NONE, restart.onBack());
        assertEquals(fx(Effect.RESTART_TV), restart.onRestartNow());
        assertTrue(restart.restarting());
        assertEquals("asked once while it is awaited", NONE, restart.onRestartNow());
        assertEquals(Step.RESTART, restart.step());
    }

    @Test
    public void aRestartThatDidNotHappenInTimeSaysSoAndOffersTheButtonAgain() {
        HomeSetupSteps s = restartPressed();
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.RESTARTING, HomeSetupState.EMPTY));
        assertTrue("the TV is going down", s.restarting());
        assertFalse(s.restartNotDone());
        assertEquals(NONE, s.onRestartTimedOut());
        assertEquals(Step.RESTART, s.step());
        assertFalse(s.restarting());
        assertTrue(s.restartNotDone());
        assertFalse(s.restartRefused());
        assertEquals("once", NONE, s.onRestartTimedOut());
        assertEquals(fx(Effect.RESTART_TV), s.onRestartNow());
        assertFalse(s.restartNotDone());

        // Only while a restart is awaited on Restart.
        HomeSetupSteps idle = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), false, 5);
        assertEquals(NONE, idle.onRestartTimedOut());
        assertFalse(idle.restartNotDone());
        HomeSetupSteps intro = HomeSetupSteps.start(Start.OFFER);
        assertEquals(NONE, intro.onRestartTimedOut());
        assertEquals(Step.INTRO, intro.step());
    }

    private static HomeSetupSteps restartPressed() {
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), false, 5);
        assertEquals(Step.RESTART, s.step());
        assertEquals(fx(Effect.RESTART_TV), s.onRestartNow());
        return s;
    }

    @Test
    public void aRestartWhoseConnectionCannotBeMadeGoesThroughDebuggingAndAllow() {
        // Debugging was switched off: the port is closed. Debugging, Allow, the key proved, then the restart itself.
        HomeSetupSteps s = restartPressed();
        assertEquals(fx(Effect.WATCH_PORT), s.onPort(false));
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(NONE, s.onPort(true));
        assertEquals(Step.ALLOW, s.step());
        assertEquals(fx(Effect.CONNECT), s.onContinue());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals("the restart the viewer asked for goes on", fx(Effect.RESTART_TV), s.onKeyProved());
        assertEquals(Step.RESTART, s.step());
        assertTrue(s.restarting());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.RESTARTING, HomeSetupState.EMPTY));
        assertEquals(Step.RESTART, s.step());
        assertTrue("the TV is going down", s.restarting());
        assertEquals(NONE, s.onRestartNow());
    }

    @Test
    public void aRestartTheTvDoesNotLetTheAppInForGoesToNotAllowed() {
        HomeSetupSteps s = restartPressed();
        assertEquals(NONE, s.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.NOT_ALLOWED, s.step());
        assertEquals(NotAllowed.REFUSED, s.notAllowed());
        assertEquals(fx(Effect.CONNECT), s.onTryAgain());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.RESTART_TV), s.onKeyProved());
        assertEquals(Step.RESTART, s.step());
    }

    @Test
    public void backFromTheRestartsDebuggingStepReturnsToRestart() {
        HomeSetupSteps s = restartPressed();
        assertEquals(fx(Effect.WATCH_PORT), s.onPort(false));
        assertEquals("not closed: the restart is still to come", NONE, s.onBack());
        assertEquals(Step.RESTART, s.step());
        assertFalse(s.restarting());
        assertEquals("and can be asked again", fx(Effect.RESTART_TV), s.onRestartNow());
        // From Not allowed: back to Allow, to Debugging, to Restart.
        assertEquals(NONE, s.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(NONE, s.onBack());
        assertEquals(Step.ALLOW, s.step());
        assertEquals(fx(Effect.WATCH_PORT), s.onBack());
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(NONE, s.onBack());
        assertEquals(Step.RESTART, s.step());
    }

    @Test
    public void aRestartRefusedOrNotAskedStaysOnRestart() {
        HomeSetupSteps refused = restartPressed();
        assertEquals(NONE, refused.onRunEnded(HomeSetupRun.Outcome.RESTART_REFUSED, HomeSetupState.EMPTY));
        assertEquals(Step.RESTART, refused.step());
        assertTrue(refused.restartRefused());
        assertFalse(refused.restarting());
        assertEquals("it can be asked again", fx(Effect.RESTART_TV), refused.onRestartNow());
        assertFalse(refused.restartRefused());

        assertFalse("refused for safety is not the ordinary mark", refused.restartNotDone());

        HomeSetupSteps lost = restartPressed();
        assertEquals(NONE, lost.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, HomeSetupState.EMPTY));
        assertEquals(Step.RESTART, lost.step());
        assertFalse(lost.restarting());
        assertFalse(lost.restartRefused());
        assertTrue("the connection failed before the restart was asked for", lost.restartNotDone());
        assertEquals(fx(Effect.RESTART_TV), lost.onRestartNow());
        assertFalse("cleared by the press", lost.restartNotDone());

        // Nothing else is waited for on Restart: an outcome of another kind, or one nobody asked for, changes nothing.
        HomeSetupSteps idle = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, true, null), false, 5);
        assertEquals(NONE, idle.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, HomeSetupState.EMPTY));
        assertEquals(NONE, idle.onRunEnded(HomeSetupRun.Outcome.DONE, HomeSetupState.EMPTY));
        assertEquals(NONE, idle.onPort(false));
        assertEquals(NONE, idle.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.RESTART, idle.step());
    }

    @Test
    public void aPutBackWhoseHelperDidNotSwitchOnShowsAsNotFinished() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.PUT_BACK_REQUEST);
        s.onPutBackConfirmed();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        assertEquals(fx(Effect.RUN_PUT_BACK), s.onKeyProved());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_HELPER_NOT_ON,
                state(HomeSetupState.Journal.PUTTING_BACK, true, HomeSetupState.Reason.ASKED)));
        assertEquals(Step.PUT_BACK, s.step());
        assertTrue(s.putBackStopped());
        assertEquals(HomeSetupState.Reason.ASKED, s.reason());
    }

    @Test
    public void everyOtherUnfinishedRunIsRecoveredWithTheViewerAtTheDialog() {
        HomeSetupState[] unfinished = {
                state(HomeSetupState.Journal.HELPER_OFF, false, null),
                state(HomeSetupState.Journal.PREPARED, false, null),
                state(HomeSetupState.Journal.SWITCHING_OFF, false, null),
                state(HomeSetupState.Journal.PUTTING_BACK, false, HomeSetupState.Reason.NOT_VERIFIED),
        };
        for (HomeSetupState record : unfinished) {
            // Boot 6: after the restart, for "helper off".
            HomeSetupSteps s = HomeSetupSteps.resume(record, false, 6);
            assertEquals(record.toString(), Step.WORKING, s.step());
            assertEquals(record.toString(), fx(Effect.RECOVER), s.startEffects());
            assertEquals(NONE, s.onBack());
        }
    }

    /** An unfinished run taken up again: Working, with the recovery under way. */
    private static HomeSetupSteps resuming() {
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.HELPER_OFF, false, null), false, 6);
        assertEquals(fx(Effect.RECOVER), s.startEffects());
        return s;
    }

    @Test
    public void aRecoveryThatFindsThePortClosedAsksForDebuggingThenRecovers() {
        HomeSetupSteps s = resuming();
        assertEquals(fx(Effect.WATCH_PORT), s.onPort(false));
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(fx(Effect.OPEN_SETTINGS), s.onOpenSettings());
        assertEquals(NONE, s.onPort(true));
        assertEquals(Step.ALLOW, s.step());
        assertEquals(fx(Effect.CONNECT), s.onContinue());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.RECOVER), s.onKeyProved());
        assertEquals(Step.WORKING, s.step());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.DONE, state(HomeSetupState.Journal.DONE, true, null)));
        assertEquals(Step.DONE, s.step());
    }

    @Test
    public void backFromDebuggingWhileResumingClosesTheDialog() {
        HomeSetupSteps s = resuming();
        s.onPort(false);
        assertEquals(fx(Effect.FINISH), s.onBack());
        assertEquals(Step.FINISHED, s.step());
        // Back from Allow first goes to Debugging, then closes.
        HomeSetupSteps t = resuming();
        t.onPort(false);
        t.onPort(true);
        assertEquals(fx(Effect.WATCH_PORT), t.onBack());
        assertEquals(Step.DEBUGGING, t.step());
        assertEquals(fx(Effect.FINISH), t.onBack());
    }

    @Test
    public void aRecoveryTheTvDoesNotLetInIsNotAllowedThenTheAllowPath() {
        HomeSetupSteps s = resuming();
        assertEquals(NONE, s.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.NOT_ALLOWED, s.step());
        assertEquals(NotAllowed.REFUSED, s.notAllowed());
        assertEquals(fx(Effect.CONNECT), s.onTryAgain());
        assertEquals(Step.ALLOW, s.step());
        // Not ticked: asked to tick, and again.
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(NONE, s.onNotAllowed(NotAllowed.TICK_MISSING));
        assertEquals(NotAllowed.TICK_MISSING, s.notAllowed());
        assertEquals(fx(Effect.CONNECT), s.onTryAgain());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.RECOVER), s.onKeyProved());
        assertEquals(Step.WORKING, s.step());
    }

    @Test
    public void aRecoveryOnlyReactsToItsOwnConnectionWhileUnderWay() {
        HomeSetupSteps s = resuming();
        s.onRunEnded(HomeSetupRun.Outcome.RESTART_PENDING, state(HomeSetupState.Journal.HELPER_OFF, true, null));
        assertEquals(Step.RESTART, s.step());
        assertEquals(NONE, s.onPort(false));
        assertEquals(NONE, s.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.RESTART, s.step());
        // A takeover's Working ignores both too.
        HomeSetupSteps run = atConfirm(true);
        run.onConfirm();
        assertEquals(NONE, run.onPort(false));
        assertEquals(NONE, run.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.WORKING, run.step());
    }

    @Test
    public void eachOutcomeOfARecovery() {
        HomeSetupSteps restart = resuming();
        restart.onRunEnded(HomeSetupRun.Outcome.RESTART_PENDING, state(HomeSetupState.Journal.HELPER_OFF, true, null));
        assertEquals(Step.RESTART, restart.step());

        HomeSetupSteps done = resuming();
        done.onRunEnded(HomeSetupRun.Outcome.DONE, state(HomeSetupState.Journal.DONE, true, null));
        assertEquals(Step.DONE, done.step());

        HomeSetupSteps cameBack = resuming();
        assertEquals(NONE, cameBack.onRunEnded(HomeSetupRun.Outcome.HELPER_CAME_BACK, HomeSetupState.EMPTY));
        assertEquals(Step.CANNOT, cameBack.step());
        assertEquals(Why.HELPER_CAME_BACK, cameBack.cannot());
        assertFalse(cameBack.restartAdvised());
        assertEquals("remembered by the run already", fx(Effect.FINISH), cameBack.onClose());

        for (HomeSetupRun.Outcome over : new HomeSetupRun.Outcome[]{HomeSetupRun.Outcome.RESET,
                HomeSetupRun.Outcome.OFFER_AGAIN}) {
            HomeSetupSteps again = resuming();
            assertEquals(over.name(), fx(Effect.READ_AND_DECIDE), again.onRunEnded(over, HomeSetupState.EMPTY));
            assertEquals(Step.WORKING, again.step());
            // The run starts over from the facts, and the viewer confirms again.
            assertEquals(NONE, again.onDecision(go(true)));
            assertEquals(Step.CONFIRM, again.step());
            assertEquals(fx(Effect.RUN_TAKEOVER), again.onConfirm());
        }

        HomeSetupSteps nothing = resuming();
        assertEquals(fx(Effect.FINISH), nothing.onRunEnded(HomeSetupRun.Outcome.NOTHING, HomeSetupState.EMPTY));
        assertEquals(Step.FINISHED, nothing.step());

        HomeSetupSteps putBack = resuming();
        putBack.onRunEnded(HomeSetupRun.Outcome.PUT_BACK, state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.INTERRUPTED));
        assertEquals(Step.PUT_BACK, putBack.step());
        assertEquals(HomeSetupState.Reason.INTERRUPTED, putBack.reason());

        HomeSetupSteps stopped = resuming();
        stopped.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_STOPPED, state(HomeSetupState.Journal.PUTTING_BACK, true,
                HomeSetupState.Reason.NOT_VERIFIED));
        assertTrue(stopped.putBackStopped());

        HomeSetupSteps lost = resuming();
        lost.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, state(HomeSetupState.Journal.HELPER_OFF, true, null));
        assertEquals(Why.INTERRUPTED, lost.cannot());
        assertEquals(fx(Effect.FINISH), lost.onClose());
    }

    @Test
    public void resetOrOfferAgainOutsideARecoveryIsAnInterruption() {
        HomeSetupSteps s = atConfirm(true);
        s.onConfirm();
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.RESET, HomeSetupState.EMPTY));
        assertEquals(Why.INTERRUPTED, s.cannot());
    }

    /** An unreadable record, connected and the facts read. */
    private static HomeSetupSteps unreadableAtFacts() {
        HomeSetupSteps s = HomeSetupSteps.resume(HomeSetupState.UNREADABLE, false, 5);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        assertEquals(fx(Effect.READ_AND_DECIDE), s.onKeyProved());
        assertEquals(NONE, s.onDecision(go(true)));
        assertEquals("no decision while the record is unreadable", Step.WORKING, s.step());
        return s;
    }

    @Test
    public void anUnreadableRecordIsDiscardedWhenTheFactsAllowItAndTheRunStartsOver() {
        HomeSetupSteps s = unreadableAtFacts();
        assertEquals(fx(Effect.DISCARD_RECORD), s.onUnreadableChecked(true));
        assertEquals(fx(Effect.READ_AND_DECIDE), s.onDiscarded(true));
        assertFalse(s.recordUnreadable());
        assertEquals(NONE, s.onDecision(go(true)));
        assertEquals(Step.CONFIRM, s.step());
    }

    @Test
    public void anUnreadableRecordThatMayNotBeDiscardedIsACannot() {
        HomeSetupSteps s = unreadableAtFacts();
        assertEquals(NONE, s.onUnreadableChecked(false));
        assertEquals(Step.CANNOT, s.step());
        assertEquals(Why.RECORD_UNREADABLE, s.cannot());
        assertEquals(fx(Effect.FINISH), s.onClose());

        HomeSetupSteps failed = unreadableAtFacts();
        failed.onUnreadableChecked(true);
        assertEquals(NONE, failed.onDiscarded(false));
        assertEquals(Why.RECORD_UNREADABLE, failed.cannot());

        HomeSetupSteps putBack = HomeSetupSteps.start(Start.PUT_BACK_REQUEST, true);
        assertEquals(Step.CANNOT, putBack.step());
        assertEquals(Why.RECORD_UNREADABLE, putBack.cannot());
        // A readable record ignores both events.
        HomeSetupSteps readable = atConfirm(true);
        assertEquals(NONE, readable.onUnreadableChecked(true));
        assertEquals(NONE, readable.onDiscarded(true));
        assertEquals(Step.CONFIRM, readable.step());
    }

    @Test
    public void thePutBackFromSettingsConnectsFirstThenRuns() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.PUT_BACK_REQUEST);
        assertEquals(Step.PUT_BACK_CONFIRM, s.step());
        assertEquals(fx(Effect.WATCH_PORT), s.onPutBackConfirmed());
        assertEquals(NONE, s.onBack());
        assertEquals(Step.PUT_BACK_CONFIRM, s.step());
        s.onPutBackConfirmed();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        assertEquals(fx(Effect.RUN_PUT_BACK), s.onKeyProved());
        assertEquals(Step.WORKING, s.step());
        s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK, state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED));
        assertEquals(Step.PUT_BACK, s.step());
        assertEquals(HomeSetupState.Reason.ASKED, s.reason());

        HomeSetupSteps none = HomeSetupSteps.start(Start.PUT_BACK_REQUEST);
        none.onPutBackConfirmed();
        none.onPort(true);
        none.onContinue();
        none.onConnected();
        none.onKeyProved();
        none.onRunEnded(HomeSetupRun.Outcome.NOTHING, HomeSetupState.EMPTY);
        assertEquals(Why.NOT_TAKEN_OVER, none.cannot());
        assertEquals(fx(Effect.FINISH), HomeSetupSteps.start(Start.PUT_BACK_REQUEST).onNotNow());
    }

    @Test
    public void eventsAStepDoesNotWaitForAreIgnored() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER);
        assertEquals(NONE, s.onConfirm());
        assertEquals(NONE, s.onRestartNow());
        assertEquals(NONE, s.onSwitchItOff());
        assertEquals(NONE, s.onKeepItOn());
        assertEquals(NONE, s.onTryAgain());
        assertEquals(NONE, s.onCheckAgain());
        assertEquals(NONE, s.onClose());
        assertEquals(NONE, s.onConnected());
        assertEquals(NONE, s.onDecision(go(true)));
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.RESTART_PENDING, HomeSetupState.EMPTY));
        assertEquals(NONE, s.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF));
        assertEquals(Step.INTRO, s.step());
        s.onNotNow();
        assertEquals(NONE, s.onBack());
        assertEquals(NONE, s.onContinue());
        assertEquals(Step.FINISHED, s.step());
    }

    // ---- The clean-up (D.b step 3) ----

    private static final CleanupModels.Model MODEL = CleanupModels.parse(CleanupRulesTest.SMALL)
            .forTv(CleanupRulesTest.TWILIGHT, CleanupRulesTest.AFMU0);

    private static CleanupState offered() {
        return CleanupState.offer("xiaomi-mitv-afmu0");
    }

    private static CleanupState done(int off, int refused) {
        return CleanupState.offer("xiaomi-mitv-afmu0").started(Collections.emptyList(),
                Arrays.asList("a.one", "a.two")).done(off, refused);
    }

    /** Confirm, then the takeover's run: at its "done", with {@code cleanup} as the record afterwards. */
    private static HomeSetupSteps takenOver(CleanupState cleanup, CleanupModels.Model model) {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER, false, CleanupState.EMPTY, model);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        s.onDecision(go(false));
        s.onConfirm();
        s.onRunEnded(HomeSetupRun.Outcome.DONE, state(HomeSetupState.Journal.DONE, true, null), cleanup);
        return s;
    }

    @Test
    public void theOfferComesAfterASetupTakeoverOnATaggedModelOnly() {
        HomeSetupSteps s = takenOver(offered(), MODEL);
        assertEquals(Step.CLEANUP, s.step());
        assertEquals(MODEL, s.cleanupModel());
        assertFalse("nothing ticked", s.ticked(0) || s.ticked(1));
        assertEquals(Step.DONE, takenOver(offered(), null).step());
        assertEquals("not offered in the record", Step.DONE, takenOver(CleanupState.EMPTY, MODEL).step());
        assertEquals("another model's record", Step.DONE,
                takenOver(CleanupState.offer("another-folder"), MODEL).step());
    }

    @Test
    public void alreadyHomeIsNeverOffered() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.OFFER, false, offered(), MODEL);
        s.onContinue();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        s.onDecision(HomeSetupRules.Decision.alreadyHome());
        assertEquals(Step.DONE, s.step());
        assertEquals(-1, s.cleanedOff());
    }

    @Test
    public void keepEverythingGoesToDoneAsTodayAndIsRemembered() {
        HomeSetupSteps s = takenOver(offered(), MODEL);
        assertEquals(NONE, s.onBack());
        assertEquals(Step.CLEANUP, s.step());
        s.onToggle(0);
        assertEquals(fx(Effect.KEEP_EVERYTHING), s.onKeepEverything());
        assertEquals(Step.DONE, s.step());
        assertEquals(-1, s.cleanedOff());
        assertEquals(fx(Effect.SWITCH_DEBUGGING_OFF), s.onSwitchItOff());
    }

    @Test
    public void theTicksChooseTheGroupsAndSwitchThemOffRunsTheCleanUp() {
        HomeSetupSteps s = takenOver(offered(), MODEL);
        assertEquals(NONE, s.onToggle(1));
        assertTrue(s.ticked(1));
        s.onToggle(0);
        s.onToggle(0);
        assertEquals(NONE, s.onToggle(7));
        assertEquals(Collections.singletonList("usb_media"), s.tickedGroups());
        assertEquals(fx(Effect.RUN_CLEANUP), s.onSwitchThemOff());
        assertEquals(Step.WORKING, s.step());
        assertEquals(NONE, s.onBack());
        assertEquals(NONE, s.onRunEnded(HomeSetupRun.Outcome.CLEANED, state(HomeSetupState.Journal.DONE, true, null),
                done(13, 2)));
        assertEquals(Step.DONE, s.step());
        assertEquals(13, s.cleanedOff());
        assertEquals(2, s.cleanupRefused());
        assertEquals(fx(Effect.SWITCH_DEBUGGING_OFF), s.onSwitchItOff());
    }

    @Test
    public void aRefusedCleanUpGoesToDoneAsToday() {
        HomeSetupSteps s = takenOver(offered(), MODEL);
        s.onSwitchThemOff();
        s.onRunEnded(HomeSetupRun.Outcome.CLEANUP_REFUSED, state(HomeSetupState.Journal.DONE, true, null),
                offered().journal(CleanupState.Journal.DECLINED));
        assertEquals(Step.DONE, s.step());
        assertEquals(-1, s.cleanedOff());
    }

    @Test
    public void anInterruptedCleanUpSaysSoAndIsTakenUpAgain() {
        HomeSetupSteps s = takenOver(offered(), MODEL);
        s.onSwitchThemOff();
        CleanupState started = offered().started(Collections.emptyList(), Collections.singletonList("a.one"));
        s.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, state(HomeSetupState.Journal.DONE, true, null), started);
        assertEquals(Why.INTERRUPTED, s.cannot());
        HomeSetupSteps again = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5,
                started, MODEL);
        assertEquals(Step.WORKING, again.step());
        assertEquals(fx(Effect.RECOVER), again.startEffects());
        assertEquals(NONE, again.onRunEnded(HomeSetupRun.Outcome.CLEANED,
                state(HomeSetupState.Journal.DONE, true, null), done(1, 0)));
        assertEquals(Step.DONE, again.step());
        assertEquals(1, again.cleanedOff());
    }

    @Test
    public void aSavedOfferResumesBeforeDoneAndConnectsFirst() {
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5,
                offered(), MODEL);
        assertEquals(Step.CLEANUP, s.step());
        assertEquals(NONE, s.startEffects());
        assertNull("another model: no offer, Done", HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, false,
                null), false, 5, offered(), null));
        assertEquals(Step.DONE, HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5,
                offered(), null).step());
        // "Switch them off" with no connection: the run's effect connects with the remembered key first; refused,
        // the way goes through Not allowed and Allow, and the run follows by itself once the key is proved.
        assertEquals(fx(Effect.RUN_CLEANUP), s.onSwitchThemOff());
        assertEquals(NONE, s.onNotAllowed(NotAllowed.REFUSED));
        assertEquals(Step.NOT_ALLOWED, s.step());
        assertEquals(fx(Effect.CONNECT), s.onTryAgain());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.RUN_CLEANUP), s.onKeyProved());
        assertEquals(Step.WORKING, s.step());
    }

    @Test
    public void aClosedPortOnASavedOfferGoesThroughDebuggingAndBackReturnsToTheOffer() {
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5,
                offered(), MODEL);
        s.onToggle(0);
        s.onSwitchThemOff();
        assertEquals(fx(Effect.WATCH_PORT), s.onPort(false));
        assertEquals(Step.DEBUGGING, s.step());
        assertEquals(NONE, s.onBack());
        assertEquals(Step.CLEANUP, s.step());
        assertTrue("the tick is kept", s.ticked(0));
        s.onSwitchThemOff();
        s.onPort(false);
        s.onPort(true);
        assertEquals(Step.ALLOW, s.step());
        assertEquals(fx(Effect.CONNECT), s.onContinue());
        assertEquals(fx(Effect.PROVE_KEY), s.onConnected());
        assertEquals(fx(Effect.RUN_CLEANUP), s.onKeyProved());
    }

    @Test
    public void doneShowsOnlyTheCountsOfThisSessionsCleanUp() {
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, true, null), false, 5,
                done(15, 0), MODEL);
        assertEquals(Step.DONE, s.step());
        assertEquals("an older record's counts are not shown", -1, s.cleanedOff());
        assertEquals(-1, s.cleanupRefused());
        HomeSetupSteps ran = takenOver(offered(), MODEL);
        ran.onSwitchThemOff();
        ran.onRunEnded(HomeSetupRun.Outcome.CLEANED, state(HomeSetupState.Journal.DONE, true, null), done(15, 0));
        assertEquals(15, ran.cleanedOff());
        assertEquals(0, ran.cleanupRefused());
    }

    @Test
    public void aPutBackStoppedInTheCleanUpsPartSaysSo() {
        HomeSetupSteps s = HomeSetupSteps.start(Start.PUT_BACK_REQUEST, false, done(2, 0), MODEL);
        s.onPutBackConfirmed();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        assertEquals(fx(Effect.RUN_PUT_BACK), s.onKeyProved());
        s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_STOPPED, state(HomeSetupState.Journal.PUTTING_BACK, true,
                HomeSetupState.Reason.ASKED), done(2, 0).journal(CleanupState.Journal.PUTTING_BACK));
        assertTrue(s.putBackStopped());
        assertTrue(s.putBackStoppedInCleanup());
        HomeSetupSteps home = HomeSetupSteps.start(Start.PUT_BACK_REQUEST, false, done(2, 0), MODEL);
        home.onPutBackConfirmed();
        home.onPort(true);
        home.onContinue();
        home.onConnected();
        home.onKeyProved();
        home.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_STOPPED, state(HomeSetupState.Journal.PUTTING_BACK, true,
                HomeSetupState.Reason.ASKED), done(2, 0).journal(CleanupState.Journal.PUT_BACK));
        assertTrue(home.putBackStopped());
        assertFalse("stopped in the Home part", home.putBackStoppedInCleanup());
    }

    @Test
    public void anOfferForAnotherModelIsNotOffered() {
        assertFalse(HomeSetupSteps.offers(offered(), null));
        assertFalse(HomeSetupSteps.offers(CleanupState.offer("another-folder"), MODEL));
        assertTrue(HomeSetupSteps.offers(offered(), MODEL));
        assertFalse(HomeSetupSteps.offers(done(1, 0), MODEL));
    }

    @Test
    public void anUnfinishedPutBackOfTheCleanUpIsTakenUpAgain() {
        CleanupState puttingBack = done(2, 0).journal(CleanupState.Journal.PUTTING_BACK);
        HomeSetupSteps s = HomeSetupSteps.resume(state(HomeSetupState.Journal.DONE, false, null), false, 5,
                puttingBack, MODEL);
        assertEquals(Step.WORKING, s.step());
        assertEquals(fx(Effect.RECOVER), s.startEffects());
    }

    @Test
    public void thePutBackSaysTheCleanUpComesBackAndWhenTheNotesWereLost() {
        HomeSetupSteps confirm = HomeSetupSteps.start(Start.PUT_BACK_REQUEST, false, done(3, 0), MODEL);
        assertTrue(confirm.cleanedUp());
        assertFalse(HomeSetupSteps.start(Start.PUT_BACK_REQUEST, false, offered(), MODEL).cleanedUp());
        assertTrue("an unreadable record may hold apps",
                HomeSetupSteps.start(Start.PUT_BACK_REQUEST, false, CleanupState.UNREADABLE, MODEL).cleanedUp());
        HomeSetupSteps back = HomeSetupSteps.resume(state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED), false, 5, CleanupState.putBackWithoutNotes(), MODEL);
        assertEquals(Step.PUT_BACK, back.step());
        assertTrue(back.notesLost());
        HomeSetupSteps plain = HomeSetupSteps.resume(state(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED), false, 5, done(1, 0).journal(CleanupState.Journal.PUT_BACK), MODEL);
        assertFalse(plain.notesLost());
    }
}

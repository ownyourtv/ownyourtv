package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The rule that notices Cancel on the TV's "Allow USB debugging?" (D.b step 2, point 3), on a clock. */
public class AllowWatchTest {
    @Test public void focusLostAndBackThenThreeSecondsOfSilenceGivesUp() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 1_000);
        watch.focus(false, 1_100);           // the TV asks
        assertEquals("no deadline while the TV's question is up", AllowWatch.NEVER, watch.deadline());
        assertFalse(watch.givesUp(60_000));
        watch.focus(true, 20_000);           // Cancel: the focus is back, and no answer comes
        assertEquals(23_000, watch.deadline());
        assertFalse(watch.givesUp(22_999));
        assertTrue(watch.givesUp(23_000));
    }

    @Test public void noFocusLossForTenSecondsGivesUp() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 1_000);
        assertEquals(11_000, watch.deadline());
        assertFalse(watch.givesUp(10_999));
        assertTrue(watch.givesUp(11_000));
    }

    @Test public void aSecondQuestionStopsTheSilenceAgain() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 0);
        watch.focus(false, 100);
        watch.focus(true, 200);
        watch.focus(false, 300);
        assertEquals(AllowWatch.NEVER, watch.deadline());
        watch.focus(true, 5_000);
        assertEquals(8_000, watch.deadline());
    }

    @Test public void anAnswerInTimeCounts() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 0);
        watch.focus(false, 100);
        watch.focus(true, 4_000);            // Allow: the focus comes back with the answer
        assertTrue(watch.answered(4_050));
        assertFalse("done", watch.givesUp(1_000_000));
        assertEquals(AllowWatch.NEVER, watch.deadline());
    }

    @Test public void aLateAnswerIsIgnored() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 0);
        watch.focus(false, 100);
        watch.focus(true, 200);
        assertFalse(watch.answered(3_200));
        assertFalse("once", watch.answered(3_300));
    }

    @Test public void theDialogOutOfSightGivesAStartedAttemptUp() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 0);
        watch.focus(false, 100);
        watch.outOfSight();
        assertTrue(watch.givesUp(150));
        assertFalse("an answer now is late", watch.answered(160));

        AllowWatch waiting = new AllowWatch(AllowWatch.Mode.ASK, false, 0);
        waiting.outOfSight();
        assertFalse("an attempt not started holds nothing", waiting.givesUp(1_000_000));
    }

    @Test public void anAttemptStartsOnlyWithTheFocus() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, false, 0);
        assertFalse(watch.started());
        assertEquals(AllowWatch.NEVER, watch.deadline());
        watch.focus(true, 7_000);
        assertTrue(watch.started());
        assertEquals("counted from the start", 17_000, watch.deadline());
    }

    @Test public void theSecondConnectionIsCountedOnlyFromTheFocusBeingBack() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.PROVE, false, 0);
        assertFalse(watch.started());
        assertEquals("it waits at most 3 s for the focus", 3_000, watch.deadline());
        watch.focus(true, 2_000);
        assertTrue(watch.started());
        assertEquals(12_000, watch.deadline());
        assertFalse(watch.givesUp(11_999));
        // The TV asks again: given up at once, whatever the answer.
        watch.focus(false, 2_500);
        assertTrue(watch.givesUp(2_500));
        assertFalse(watch.answered(2_600));
    }

    @Test public void theSecondConnectionGivesUpWhenTheFocusDoesNotComeBack() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.PROVE, false, 0);
        assertTrue(watch.givesUp(3_000));
    }

    @Test public void theSecondConnectionProvedWithNoFocusLoss() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.PROVE, true, 0);
        assertTrue(watch.started());
        assertTrue(watch.answered(80));
    }

    @Test public void theQuietConnectionWaitsForTheFocusAndGivesUpWhenTheTvAsks() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.QUIET, false, 0);
        assertEquals(AllowWatch.NEVER, watch.deadline());
        watch.focus(true, 500);
        assertEquals(10_500, watch.deadline());
        watch.focus(false, 600);
        assertTrue(watch.givesUp(600));
    }

    @Test public void anEndedWatchGivesNothingUp() {
        AllowWatch watch = new AllowWatch(AllowWatch.Mode.ASK, true, 0);
        watch.end();
        assertFalse(watch.givesUp(1_000_000));
        assertFalse(watch.answered(1));
    }
}

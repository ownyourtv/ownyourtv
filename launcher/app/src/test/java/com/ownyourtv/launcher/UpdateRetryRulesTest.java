package com.ownyourtv.launcher;

import com.ownyourtv.launcher.UpdateRetryRules.Job;
import com.ownyourtv.update.Updater;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The two jobs that wait for Home to leave the screen, against a job list in memory: the try only while a retry is
 * pending, and one rule for the end of every run, so that no job is left for a file that no longer waits, whichever
 * run came first (the try, the retry, or the viewer's own check).
 */
public class UpdateRetryRulesTest {
    /** Android's job list, as far as the rules see it. */
    private static final class FakeJobs implements UpdateRetryRules.Jobs {
        final Set<Job> pending = EnumSet.noneOf(Job.class);
        final List<String> calls = new ArrayList<>();
        boolean takes = true;

        @Override public boolean pending(Job job) {
            return pending.contains(job);
        }

        @Override public boolean schedule(Job job) {
            calls.add("schedule " + job);
            if (takes) pending.add(job);
            return takes;
        }

        @Override public void cancel(Job job) {
            calls.add("cancel " + job);
            pending.remove(job);
        }
    }

    private static FakeJobs with(Job... pending) {
        FakeJobs jobs = new FakeJobs();
        jobs.pending.addAll(Arrays.asList(pending));
        return jobs;
    }

    /** The endings after which nothing waits for Home to leave. */
    private static final Updater.End[] OVER = {Updater.End.INSTALL_STARTED, Updater.End.UP_TO_DATE,
            Updater.End.NOTHING_MORE, Updater.End.WAITS_FOR_VIEWER};

    @Test public void everyEndingIsDecided() {
        Set<Updater.End> decided = EnumSet.of(Updater.End.AGAIN_IN_AN_HOUR, Updater.End.REFUSED);
        decided.addAll(Arrays.asList(OVER));
        assertEquals("a new ending needs its place in these tests", EnumSet.allOf(Updater.End.class), decided);
    }

    // --- Home leaving and coming back --------------------------------------------------------------------------------

    @Test public void homeLeavingSchedulesTheTryOnlyWhileARetryIsPending() {
        FakeJobs none = with();
        assertFalse(UpdateRetryRules.homeLeft(none));
        assertTrue("no file waits: nothing is scheduled", none.calls.isEmpty());

        FakeJobs waiting = with(Job.RETRY);
        assertTrue(UpdateRetryRules.homeLeft(waiting));
        assertEquals(EnumSet.of(Job.RETRY, Job.LEFT), waiting.pending);
    }

    @Test public void homeLeavingAgainStartsTheMinuteAgain() {
        FakeJobs jobs = with(Job.RETRY, Job.LEFT);
        assertTrue(UpdateRetryRules.homeLeft(jobs));
        assertEquals(Arrays.asList("schedule LEFT"), jobs.calls);
    }

    @Test public void aTryAndroidDoesNotTakeIsNotReported() {
        FakeJobs jobs = with(Job.RETRY);
        jobs.takes = false;
        assertFalse(UpdateRetryRules.homeLeft(jobs));
    }

    @Test public void homeBackOrOurScreensaverDropsTheTryAndLeavesTheRetry() {
        FakeJobs jobs = with(Job.RETRY, Job.LEFT);
        assertTrue(UpdateRetryRules.tryNotWanted(jobs));
        assertEquals(EnumSet.of(Job.RETRY), jobs.pending);

        FakeJobs noTry = with(Job.RETRY);
        assertFalse(UpdateRetryRules.tryNotWanted(noTry));
        assertTrue(noTry.calls.isEmpty());
    }

    @Test public void aTryLeftOverAfterTheWaitingEndedDoesNotRun() {
        // Home's pause saw the retry and scheduled the try; in between, the retry's own run ended the waiting.
        FakeJobs jobs = with(Job.RETRY);
        assertTrue(jobs.pending(Job.RETRY));                              // Home's look
        UpdateRetryRules.runEnded(jobs, Updater.End.UP_TO_DATE);          // the retry's run, in the other process
        jobs.schedule(Job.LEFT);                                          // Home's schedule, on its earlier answer
        assertEquals(EnumSet.of(Job.LEFT), jobs.pending);
        assertFalse("it asks nothing", UpdateRetryRules.tryMayRun(jobs));
        assertTrue(UpdateRetryRules.tryMayRun(with(Job.RETRY, Job.LEFT)));
    }

    // --- The end of a run ----------------------------------------------------------------------------------------------

    @Test public void homeInFrontStartsTheHourAgainAndKeepsAPendingTry() {
        FakeJobs first = with();   // the start-up or daily run that found Home in front
        UpdateRetryRules.runEnded(first, Updater.End.AGAIN_IN_AN_HOUR);
        assertEquals(EnumSet.of(Job.RETRY), first.pending);

        FakeJobs both = with(Job.RETRY, Job.LEFT);
        UpdateRetryRules.runEnded(both, Updater.End.AGAIN_IN_AN_HOUR);
        assertEquals(EnumSet.of(Job.RETRY, Job.LEFT), both.pending);
        assertEquals(Arrays.asList("schedule RETRY"), both.calls);
    }

    @Test public void aRefusedRunChangesNothing() {
        for (FakeJobs jobs : Arrays.asList(with(), with(Job.RETRY), with(Job.RETRY, Job.LEFT))) {
            Set<Job> before = EnumSet.copyOf(jobs.pending.isEmpty() ? EnumSet.noneOf(Job.class) : jobs.pending);
            UpdateRetryRules.runEnded(jobs, Updater.End.REFUSED);
            assertEquals(before, jobs.pending);
            assertTrue(jobs.calls.isEmpty());
        }
    }

    @Test public void theTryEndingFirstTakesTheRetryWithIt() {
        for (Updater.End end : OVER) {
            // The try ran (Android has taken it off its list by then, or not yet): the retry was still pending.
            for (FakeJobs jobs : Arrays.asList(with(Job.RETRY), with(Job.RETRY, Job.LEFT))) {
                UpdateRetryRules.runEnded(jobs, end);
                assertTrue(end.name(), jobs.pending.isEmpty());
            }
        }
    }

    @Test public void theRetryEndingFirstTakesAPendingTryWithIt() {
        for (Updater.End end : OVER) {
            // Home left 30 seconds before the hour was up: the try is pending while the retry's run ends.
            for (FakeJobs jobs : Arrays.asList(with(Job.LEFT), with(Job.RETRY, Job.LEFT))) {
                UpdateRetryRules.runEnded(jobs, end);
                assertTrue(end.name(), jobs.pending.isEmpty());
            }
        }
    }

    @Test public void theViewersOwnCheckEndsTheWaitingOfBoth() {
        // A file waits (the retry is pending); the viewer opens Launcher settings (Home's pause schedules the try) and
        // presses "Software update": whatever that check finds, no job is left behind for a file that no longer waits.
        for (Updater.End end : OVER) {
            FakeJobs jobs = with(Job.RETRY);
            assertTrue(UpdateRetryRules.homeLeft(jobs));
            UpdateRetryRules.runEnded(jobs, end);
            assertTrue(end.name(), jobs.pending.isEmpty());
            assertFalse("and the next time Home leaves asks nothing", UpdateRetryRules.homeLeft(jobs));
        }
    }

    @Test public void aRunThatEndsTheWaitingWithNothingPendingLeavesNothing() {
        for (Updater.End end : OVER) {
            FakeJobs jobs = with();
            UpdateRetryRules.runEnded(jobs, end);
            assertTrue(jobs.pending.isEmpty());
        }
    }
}

package com.ownyourtv.launcher;

import com.ownyourtv.update.Updater;

/**
 * The two jobs that wait for Home to leave the screen, as plain decisions so they run in JVM tests; {@link UpdateJob}
 * is their Android half. A run that finds Home in front leaves its verified file waiting. From then on:
 *
 * <ul>
 *   <li><b>the retry</b> ({@link Job#RETRY}) comes an hour later. While it is pending, a file waits;</li>
 *   <li><b>the try</b> ({@link Job#LEFT}) comes about a minute after Home left the screen, only while a retry is
 *       pending ({@link #homeLeft}), and is dropped when it would find the launcher in front anyway
 *       ({@link #tryNotWanted}).</li>
 * </ul>
 *
 * One rule for the end of every run, whichever job or press started it ({@link #runEnded}): "Home in front" starts the
 * hour again and leaves a pending try; a run refused because another is under way changes nothing; every other ending
 * (the install started, nothing to install, a failure, the viewer has to be asked) ends the waiting, and both jobs go.
 * So no request is made for a file that no longer waits, whichever of the two came first, and also after the viewer's
 * own check.
 */
final class UpdateRetryRules {
    /** The two jobs. */
    enum Job {
        /** An hour after a run that found Home in front. */
        RETRY,
        /** About a minute after Home left the screen. */
        LEFT
    }

    /** What the rules need of Android's job list. */
    interface Jobs {
        /** Whether {@code job} is pending (to Android a job that is running is pending too). */
        boolean pending(Job job);

        /** Schedules {@code job} with its own wait, in place of one that is pending; whether Android took it. */
        boolean schedule(Job job);

        void cancel(Job job);
    }

    private UpdateRetryRules() {
    }

    /**
     * Home left the screen: with a retry pending, the try is scheduled (its minute starts now).
     *
     * @return whether the try was scheduled
     */
    static boolean homeLeft(Jobs jobs) {
        return jobs.pending(Job.RETRY) && jobs.schedule(Job.LEFT);
    }

    /**
     * Home is back in front, or one of the launcher's own screensavers started: a pending try is dropped, since it
     * would find the launcher in front and install nothing. The retry is not touched.
     *
     * @return whether a try was dropped
     */
    static boolean tryNotWanted(Jobs jobs) {
        if (!jobs.pending(Job.LEFT)) return false;
        jobs.cancel(Job.LEFT);
        return true;
    }

    /**
     * The try is about to run: only while a retry is still pending. Looking for the retry and scheduling the try are
     * two steps (and the runs are another process's), so the waiting can end in between; a try left over that way
     * asks nothing.
     */
    static boolean tryMayRun(Jobs jobs) {
        return jobs.pending(Job.RETRY);
    }

    /** A run ended as {@code end}, whatever started it: see the class comment. */
    static void runEnded(Jobs jobs, Updater.End end) {
        switch (end) {
            case AGAIN_IN_AN_HOUR:
                jobs.schedule(Job.RETRY);
                break;
            case REFUSED:
                break;
            default:
                jobs.cancel(Job.RETRY);
                jobs.cancel(Job.LEFT);
                break;
        }
    }
}

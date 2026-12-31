package com.ownyourtv.launcher;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.Process;
import android.util.Log;

import com.ownyourtv.update.UpdateRules;
import com.ownyourtv.update.Updater;
import com.ownyourtv.update.Usage;

import java.util.HashSet;
import java.util.Set;

/**
 * The launcher's own updates, run by Android (process {@code :update}; the ad server contract, section
 * 8.1, "Pace"): six jobs, told apart by their ids, each carrying its trigger as an extra. Android starts this process
 * itself, at start-up of the TV and daily, so a release whose Home fails to start can still be replaced.
 *
 * <ul>
 *   <li><b>daily</b>: every 24 hours with a network, kept across reboots; scheduled by {@link HomeUpdate#atHome} and
 *       at start-up of the TV ({@link UpdateReceiver}) when none is pending.</li>
 *   <li><b>boot</b>: once, with a network, after the TV started ({@link UpdateReceiver}).</li>
 *   <li><b>retry</b>: once, an hour later at the earliest, with a network, after a run that found Home in front, so
 *       that a verified file waits for Home to leave the screen. While it is pending, a file waits.</li>
 *   <li><b>left</b>: once, about a minute after Home left the screen, with a network, and only while a retry is
 *       pending: the launcher's main process schedules it at Home's pause ({@link #tryAfterHomeLeft}) and drops it
 *       when Home is back in front or one of the launcher's own screensavers starts
 *       ({@link #dropTryAfterHomeLeft}). Its run is the retry, come early.</li>
 *   <li><b>viewer</b>: once, at once, after "Update now" in the dialog or a press on the "Software update" row of
 *       Launcher settings ({@link HomeUpdate#updateNow}). When its run ends any other way than with an install
 *       started, whoever asked is told, and how it ended ({@link HomeUpdate#viewerRunEnded}).</li>
 *   <li><b>used</b>: once, at once, with a network, after a key pressed on Home ({@link HomeUpdate#keyAtHome}). It is
 *       not an update run: it only reports that Home was used ({@link Usage#reportUse}), and neither waits for a run
 *       nor refuses one.</li>
 * </ul>
 *
 * What the end of a run does to the retry and the try is one rule for every run, {@link UpdateRetryRules#runEnded}:
 * "Home in front" starts the hour again; every other ending but a refused run ends the waiting, and both go.
 *
 * <p>Each run is the update module's ({@link Updater#run}), on a thread of its own; the module refuses a second run while
 * one is under way. A stopped job is let go without stopping its run, and asks for no reschedule.
 */
public final class UpdateJob extends JobService {
    /** The jobs' ids in this app. The ad SDK's fetch job takes 0x0a24, and 0x0a1f is retired: neither is used here. {@link SetupResumeJob} takes 0x0a27. */
    static final int DAILY_ID = 0x0a20;
    static final int BOOT_ID = 0x0a21;
    static final int RETRY_ID = 0x0a22;
    static final int VIEWER_ID = 0x0a23;
    static final int LEFT_ID = 0x0a25;
    static final int USED_ID = 0x0a26;
    private static final String EXTRA_TRIGGER = "trigger";
    /** The used job's trigger. Not one of the update rules': it starts no update run. */
    private static final String USED = "USED";
    private static final long DAY_MS = 24 * 60 * 60_000L;
    private static final long HOUR_MS = 60 * 60_000L;
    private static final long MINUTE_MS = 60_000L;
    /** How long an install the viewer asked for waits after saying it starts, for the settings page to close. */
    private static final long VIEWER_INSTALL_WAIT_MS = 700L;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** The jobs running and not stopped, so a stopped one is not finished again. Main thread only. */
    private final Set<JobParameters> running = new HashSet<>();

    /** Schedules the daily job unless it is already pending (which leaves it, and its rhythm, untouched). */
    static void scheduleDaily(Context context) {
        JobScheduler jobs = jobs(context);
        if (jobs == null) return;
        try {
            if (jobs.getPendingJob(DAILY_ID) != null) return;
        } catch (RuntimeException noAnswer) {
            return;
        }
        schedule(context, builder(context, DAILY_ID, UpdateRules.Trigger.DAILY)
                .setPeriodic(DAY_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true));
    }

    /** The run after start-up of the TV, once there is a network. */
    static void scheduleBoot(Context context) {
        schedule(context, builder(context, BOOT_ID, UpdateRules.Trigger.BOOT)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY));
    }

    /**
     * Home left the screen: while a retry is pending (a verified file waits for exactly that), one more run comes
     * about a minute from now, so the file is installed a minute after Home left and not up to an hour later
     * ({@link UpdateRetryRules#homeLeft}). The run is the retry's: it asks the server again and installs only if Home
     * is not in front at that moment. Called in the launcher's main process (Android keeps one list of jobs for the
     * app's processes); never throws.
     *
     * <p>Known limit: scheduling under the id of a job that is running stops that job. When Home leaves again while
     * this job's run is under way, that run is let go like any stopped job and goes on to its end, and a second run
     * comes a minute later, which finds nothing more to do or is refused while the first is still under way.
     */
    static void tryAfterHomeLeft(Context context) {
        if (UpdateRetryRules.homeLeft(retryJobs(context))) {
            Log.i(Updater.LOG_TAG, "left: a try a minute after Home left the screen");
        }
    }

    /**
     * Home is back in front, or one of the launcher's own screensavers started: the run that Home's pause scheduled
     * is dropped ({@link UpdateRetryRules#tryNotWanted}). Called in the launcher's main process; never throws.
     *
     * @param why for the log: what came instead of Home staying away
     */
    static void dropTryAfterHomeLeft(Context context, String why) {
        if (UpdateRetryRules.tryNotWanted(retryJobs(context))) Log.i(Updater.LOG_TAG, "left: dropped, " + why);
    }

    /**
     * The viewer's run, at once (the viewer waits in front of the dialog, or of the row in Launcher settings). While
     * one is pending or under way that one is the check, and no second is scheduled: the same id would stop the
     * running job, and its run would go on beside a second one that is refused. Whoever asked listens for its end.
     */
    static void scheduleViewer(Context context) {
        if (pending(context, VIEWER_ID)) return;
        schedule(context, builder(context, VIEWER_ID, UpdateRules.Trigger.VIEWER).setOverrideDeadline(0));
    }

    /**
     * Home was used: the report of it, at once, when there is a network. While one is pending or under way that one is
     * the report. Called in the launcher's main process; never throws.
     */
    static void scheduleUsed(Context context) {
        if (pending(context, USED_ID)) return;
        schedule(context, builder(context, USED_ID, USED).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY));
    }

    /** Cancels all six; a run in progress goes on to its end. */
    static void cancelAll(Context context) {
        JobScheduler jobs = jobs(context);
        if (jobs == null) return;
        for (int id : new int[]{DAILY_ID, BOOT_ID, RETRY_ID, VIEWER_ID, LEFT_ID, USED_ID}) {
            try {
                jobs.cancel(id);
            } catch (RuntimeException refused) {
                // Nothing pending under that id.
            }
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (params.getJobId() == USED_ID) return reportUse(params);
        UpdateRules.Trigger trigger = trigger(params);
        if (trigger == null || !HomeUpdate.enabled(this)) {
            // No updater in this build (a job left by an earlier one), or not one of ours: nothing runs again.
            if (trigger != null) cancelAll(this);
            return false;
        }
        if (params.getJobId() == LEFT_ID && !UpdateRetryRules.tryMayRun(retryJobs(this))) {
            // The waiting ended between Home's pause and now (the retry's own run, or the viewer's check): nothing
            // is asked for a file that no longer waits.
            return false;
        }
        running.add(params);
        Context app = getApplicationContext();
        new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            Updater.End end = Updater.run(app, HomeUpdate.config(app), HomeUpdate.dir(app), trigger,
                    new ComponentName(app, UpdateReceiver.class), () -> beforeViewerInstall(app));
            main.post(() -> ended(params, trigger, end));
        }, "oytv-update").start();
        return true;
    }

    /** The used job: the usage report alone, on a thread of its own. */
    private boolean reportUse(JobParameters params) {
        if (!HomeUpdate.enabled(this)) return false;
        running.add(params);
        Context app = getApplicationContext();
        new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            Usage.reportUse(app, HomeUpdate.config(app), HomeUpdate.dir(app));
            main.post(() -> finish(params));
        }, "oytv-usage").start();
        return true;
    }

    /**
     * Just before an install the viewer asked for is handed to Android: whoever asked is told that it starts
     * ({@link Updater.End#INSTALL_STARTED}), and the run waits a moment. The "Software update" row then closes its
     * page and Home shows again. Replaced with Home on top, the launcher is started again by Android as Home;
     * replaced with its settings page on top, Android showed the app used last instead (seen on a TV: YouTube).
     */
    private static void beforeViewerInstall(Context app) {
        HomeUpdate.viewerRunEnded(app, Updater.End.INSTALL_STARTED);
        android.os.SystemClock.sleep(VIEWER_INSTALL_WAIT_MS);
    }

    /** Lets go without stopping the run, and asks for no reschedule. */
    @Override
    public boolean onStopJob(JobParameters params) {
        running.remove(params);
        return false;
    }

    /** On the main thread: the job is finished first, so a retry scheduled under its own id never stops it. */
    private void ended(JobParameters params, UpdateRules.Trigger trigger, Updater.End end) {
        finish(params);
        // One rule for the end of every run, whatever started it: "Home in front" starts the hour again, a refused
        // run changes nothing, and every other ending ends the waiting, so the retry and the try both go.
        UpdateRetryRules.runEnded(retryJobs(this), end);
        if (trigger == UpdateRules.Trigger.VIEWER && end != Updater.End.INSTALL_STARTED) {
            HomeUpdate.viewerRunEnded(this, end);
        }
    }

    /** Tells Android the job is done, unless it was stopped meanwhile. Main thread. */
    private void finish(JobParameters params) {
        if (running.remove(params)) jobFinished(params, false);
    }

    /** The job's trigger, from its extra; null for a job that has none. */
    private static UpdateRules.Trigger trigger(JobParameters params) {
        String name = params.getExtras().getString(EXTRA_TRIGGER);
        if (name == null) return null;
        for (UpdateRules.Trigger trigger : UpdateRules.Trigger.values()) {
            if (trigger.name().equals(name)) return trigger;
        }
        return null;
    }


    /** The two jobs that wait for Home to leave the screen, as {@link UpdateRetryRules} asks for them. */
    private static UpdateRetryRules.Jobs retryJobs(Context context) {
        return new UpdateRetryRules.Jobs() {
            @Override
            public boolean pending(UpdateRetryRules.Job job) {
                return UpdateJob.pending(context, id(job));
            }

            @Override
            public boolean schedule(UpdateRetryRules.Job job) {
                boolean left = job == UpdateRetryRules.Job.LEFT;
                return UpdateJob.schedule(context, builder(context, id(job), UpdateRules.Trigger.RETRY)
                        .setMinimumLatency(left ? MINUTE_MS : HOUR_MS)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY));
            }

            @Override
            public void cancel(UpdateRetryRules.Job job) {
                UpdateJob.cancel(context, id(job));
            }

            private int id(UpdateRetryRules.Job job) {
                return job == UpdateRetryRules.Job.LEFT ? LEFT_ID : RETRY_ID;
            }
        };
    }

    /** Cancels the job {@code id}, if there is one; never throws. */
    private static void cancel(Context context, int id) {
        JobScheduler jobs = jobs(context);
        if (jobs == null) return;
        try {
            jobs.cancel(id);
        } catch (RuntimeException refused) {
            // Nothing pending under that id.
        }
    }

    /** Whether the job {@code id} is pending; when Android does not say, it is not. */
    private static boolean pending(Context context, int id) {
        JobScheduler jobs = jobs(context);
        if (jobs == null) return false;
        try {
            return jobs.getPendingJob(id) != null;
        } catch (RuntimeException noAnswer) {
            return false;
        }
    }

    private static JobInfo.Builder builder(Context context, int id, UpdateRules.Trigger trigger) {
        return builder(context, id, trigger.name());
    }

    private static JobInfo.Builder builder(Context context, int id, String trigger) {
        PersistableBundle extras = new PersistableBundle();
        extras.putString(EXTRA_TRIGGER, trigger);
        return new JobInfo.Builder(id, new ComponentName(context.getApplicationContext(), UpdateJob.class))
                .setExtras(extras);
    }

    /** Whether Android took the job. */
    private static boolean schedule(Context context, JobInfo.Builder job) {
        JobScheduler jobs = jobs(context);
        if (jobs == null) return false;
        try {
            if (jobs.schedule(job.build()) == JobScheduler.RESULT_SUCCESS) return true;
            Log.w(Updater.LOG_TAG, "job not scheduled");
        } catch (RuntimeException refused) {
            Log.w(Updater.LOG_TAG, "job not scheduled: " + refused.getMessage());
        }
        return false;
    }

    private static JobScheduler jobs(Context context) {
        return context.getApplicationContext().getSystemService(JobScheduler.class);
    }
}

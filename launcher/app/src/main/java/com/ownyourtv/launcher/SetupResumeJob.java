package com.ownyourtv.launcher;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import com.gathin.tvhome.MainActivity;
import com.ownyourtv.setup.AdbKey;
import com.ownyourtv.setup.DadbShell;
import com.ownyourtv.setup.HomeSetupResume;
import com.ownyourtv.setup.Shell;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Brings OwnYourTV to the front once after the restart in the middle of "Set up as Home"
 * ({@link HomeSetupResume}, docs/install/on-tv-setup.md step 7). Home then opens the dialog and the setup goes on.
 *
 * <p><b>Why a job.</b> It takes up to a minute or more, because the TV's ADB comes up late. A broadcast has to end
 * within seconds, a service may not be started from the background on Android 8 and later, and a plain thread dies with
 * the process that nothing keeps. Android keeps a job's process and allows it minutes, on every version from 8 on.
 *
 * <p><b>Why {@link UpdateReceiver} schedules it.</b> That receiver's process starts with the TV anyway, so a TV with no
 * setup to go on with pays for one look at a small file ({@link #atBoot}) and for no process of its own. The job itself
 * runs in the main process: only there is it known whether the viewer opened the setup by hand meanwhile.
 */
public final class SetupResumeJob extends JobService {
    /** Beside {@link UpdateJob}'s ids; this app's jobs share one list. */
    static final int ID = 0x0a27;
    /** Bounds each wait for the TV's ADB: the answer to the key, and OwnYourTV's own cold start. */
    private static final int READ_TIMEOUT_MS = 15_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** The run's thread, or null. Main thread only. */
    private Thread run;

    /** The TV started: the job, if and only if a setup waits for exactly this. In the update process; never throws. */
    static void atBoot(Context context) {
        try {
            if (!due(context)) return;
            JobScheduler jobs = context.getSystemService(JobScheduler.class);
            boolean taken = jobs != null && jobs.schedule(new JobInfo.Builder(ID,
                    new ComponentName(context.getApplicationContext(), SetupResumeJob.class))
                    .setOverrideDeadline(0).build()) == JobScheduler.RESULT_SUCCESS;
            Log.i(HomeSetup.LOG_TAG, "after the restart: the setup goes on"
                    + (taken ? "" : " when OwnYourTV is opened, the job was not scheduled"));
        } catch (RuntimeException refused) {
            Log.i(HomeSetup.LOG_TAG, "after the restart: the job was not scheduled");
        }
    }

    /** The record on the disk waits for the viewer after a real restart. Any thread and process: it only reads. */
    private static boolean due(Context context) {
        return HomeSetupResume.due(HomeSetup.store(context).read(), HomeSetup.bootCount(context));
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        Context app = getApplicationContext();
        Thread thread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            HomeSetupResume.run(new Tv(app), app.getPackageName() + "/" + MainActivity.class.getName(),
                    line -> Log.i(HomeSetup.LOG_TAG, line));
            main.post(() -> ended(params));
        }, "oytv-setup-resume");
        run = thread;
        thread.start();
        return true;
    }

    private void ended(JobParameters params) {
        if (run == null) return;
        run = null;
        jobFinished(params, false);
    }

    /** Stopped by Android: the run ends at its next step, and is not tried again before the next start of the TV. */
    @Override
    public boolean onStopJob(JobParameters params) {
        if (run != null) run.interrupt();
        run = null;
        return false;
    }

    private static final class Tv implements HomeSetupResume.Host {
        private final Context app;
        private final Handler main = new Handler(Looper.getMainLooper());

        Tv(Context app) {
            this.app = app;
        }

        @Override
        public boolean wanted() throws InterruptedException {
            if (!due(app)) return false;
            // The dialog and a computer's install are known on the main thread.
            FutureTask<Boolean> nobodyOpenedIt = new FutureTask<>(
                    () -> !HomeDialogs.computerInstall() && HomeSetup.get(app).mayGoOnByItself());
            main.post(nobodyOpenedIt);
            try {
                return nobodyOpenedIt.get();
            } catch (ExecutionException failed) {
                return false;
            }
        }

        @Override
        public boolean debuggingOff() {
            return Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 0;
        }

        @Override
        public Shell connect() throws IOException {
            DadbShell shell = new DadbShell(DadbShell.LOCAL_HOST, DadbShell.ADB_PORT,
                    new AdbKey(HomeSetup.dir(app)), HomeSetup.CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
            shell.openRemembered();
            return shell;
        }

        @Override
        public void pause(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    }
}

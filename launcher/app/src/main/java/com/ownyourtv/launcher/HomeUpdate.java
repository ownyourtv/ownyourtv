package com.ownyourtv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import com.gathin.tvhome.R;
import com.ownyourtv.update.AndroidFacts;
import com.ownyourtv.update.UpdateConfig;
import com.ownyourtv.update.UpdateState;
import com.ownyourtv.update.UpdateStore;
import com.ownyourtv.update.Updater;
import com.ownyourtv.update.UsageRules;
import com.ownyourtv.update.UsageState;
import com.ownyourtv.update.UsageStore;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The launcher's own updates, seen from the launcher (the ad server contract, section 8): the one place
 * that reads their build setting, {@code oytv_platform} (the platform's address; see app/build.gradle), and the
 * launcher process's only door to the {@code update} module (the "Software update" row names one type of it, how a
 * run ended, and gets its value here). An empty address means no updater at all: nothing is scheduled, a job an
 * earlier build left is cancelled, no dialog is offered and Launcher settings has no "Software update" row.
 *
 * <ul>
 *   <li>{@link #atHome}, at every Home resume: keeps the daily job ({@link UpdateJob}) scheduled (after a fresh
 *       install or a force-stop, which cancel jobs) and reads, off the main thread, whether a version waits for the
 *       viewer; when one does, {@link HomeDialogs#updateWaiting} decides whether the dialog opens over that Home.
 *       Read anew at every resume, so the dialog never offers a version that is already installed or withdrawn on
 *       the strength of an older read. The same read learns how this TV was last counted.</li>
 *   <li>{@link #keyAtHome}, at every key pressed on Home: once in each of the server's days, a job reports that Home
 *       was used ({@link UpdateJob#scheduleUsed}).</li>
 *   <li>{@link #leftHome}, at every Home pause: a file that waits for Home to leave the screen is tried again about
 *       a minute from now, and not only at its hour ({@link UpdateJob#tryAfterHomeLeft}).</li>
 *   <li>{@link #screensaverStarted}, when one of the launcher's own screensavers starts, and {@link #atHome}, when
 *       Home is back in front: that try is dropped ({@link UpdateJob#dropTryAfterHomeLeft}); it would find the
 *       launcher in front and install nothing.</li>
 *   <li>{@link #updateNow}: the dialog's "Update now" and a press on the "Software update" row of Launcher settings
 *       ({@link UpdateRow}), the viewer's run in the update process.</li>
 *   <li>{@link #viewerRunEnded}: the update process's word that the viewer's run ended, and how; whoever asked for the
 *       run listens for it ({@link #endedAction}, {@link #endOf}).</li>
 * </ul>
 *
 * The update process ({@link UpdateJob}, {@link UpdateReceiver}) reads the setting through {@link #config} and
 * {@link #dir}. This launcher process never writes the module's files.
 */
public final class HomeUpdate {
    /** The module's folder under getNoBackupFilesDir(): not in a backup. */
    private static final String DIR = "oytv-update";
    /** In {@link #viewerRunEnded}'s broadcast: how the run ended, as the End's name; absent when no End is given. */
    private static final String EXTRA_END = "end";

    /** The read of the note, one at a time, off the main thread. Made at the first Home with an updater. */
    private static ExecutorService reader;
    /** How this TV was last counted, from the last read at a Home resume; null before the first. Main thread only. */
    private static UsageState counted;
    /** A key scheduled a use report since that read. Main thread only. */
    private static boolean useScheduled;
    /** A build with no updater cancelled the jobs once in this process. Main thread only. */
    private static boolean cancelled;

    private HomeUpdate() {
    }

    /** The build's update setting. Any process, any thread. */
    static UpdateConfig config(Context context) {
        return UpdateConfig.of(context.getApplicationContext().getString(R.string.oytv_platform));
    }

    /** Whether this build has an updater: a platform address. Any process, any thread. */
    static boolean enabled(Context context) {
        return config(context).enabled();
    }

    /** The module's folder. Any process. */
    static File dir(Context context) {
        return new File(context.getApplicationContext().getNoBackupFilesDir(), DIR);
    }

    /**
     * From Home's onResume. Keeps the daily job (a look at the pending job, no file), and starts the read of the
     * note and of how this TV was last counted; its answers come back on the main thread. In a build with no updater it
     * cancels the update jobs once per process, and does nothing else.
     */
    public static void atHome(Activity home) {
        Context app = home.getApplicationContext();
        if (!enabled(app)) {
            if (!cancelled) UpdateJob.cancelAll(app);
            cancelled = true;
            return;
        }
        UpdateJob.scheduleDaily(app);
        // Back at Home before the try that its last leaving scheduled: that run would install nothing.
        UpdateJob.dropTryAfterHomeLeft(app, "Home is back in front");
        if (reader == null) reader = Executors.newSingleThreadExecutor(task -> new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            task.run();
        }, "oytv-update-note"));
        Handler main = new Handler(Looper.getMainLooper());
        File dir = dir(app);
        reader.execute(() -> {
            UsageState usage = UsageStore.view(dir).read();
            main.post(() -> {
                counted = usage;
                useScheduled = false;
            });
            long installed = AndroidFacts.installedCode(app);
            // With no installed code to compare, nothing counts as waiting.
            if (installed == UpdateState.NONE) return;
            if (UpdateStore.view(dir).waitingVersion(installed) != UpdateState.NONE) {
                main.post(() -> HomeDialogs.updateWaiting(home));
            }
        });
    }

    /**
     * From Home's dispatchKeyEvent, at every key pressed on Home: the first one in each of the server's days has the
     * use reported, by a job in the update process ({@link UsageRules#keySchedulesUse}); every other costs a look at
     * memory. Not from onUserInteraction: Android calls that too when Home leaves the screen with no key pressed.
     * One job at most between two reads at Home's resume; when its report was not answered, a key after the next
     * resume schedules another. Nothing before the first read, and so nothing in a build with no updater, which makes
     * none. Main thread.
     */
    public static void keyAtHome(Context context) {
        if (!UsageRules.keySchedulesUse(counted, useScheduled, System.currentTimeMillis())) return;
        useScheduled = true;
        UpdateJob.scheduleUsed(context.getApplicationContext());
    }

    /**
     * From Home's onPause: Home is leaving the screen, for another app, a screensaver, standby or a page of the
     * launcher's own. An update that is already downloaded and waits for that (a run found Home in front) is tried
     * again about a minute from now, and not up to an hour later. The try is an ordinary run: it installs only if Home
     * is not in front at that moment, so a viewer who is back at Home within the minute, or on a page of the
     * launcher's, sees nothing replaced; back at Home within the minute the try is dropped ({@link #atHome}), and the
     * next pause schedules it again. A look at the pending job, and one job scheduled when a file waits; nothing in a
     * build with no updater.
     */
    public static void leftHome(Context context) {
        Context app = context.getApplicationContext();
        if (enabled(app)) UpdateJob.tryAfterHomeLeft(app);
    }

    /**
     * From the start of one of the launcher's own screensavers (its clock, and the sponsored one, which is the clock's
     * subclass): the try that Home's pause just scheduled is dropped. From Android 11 on Home is paused a moment
     * before a screensaver starts, which looks to {@link #leftHome} like any other leaving; but a screensaver is shown
     * as an activity of its own app, so under one of ours the launcher is in front, a run installs nothing, and the try
     * would be a request for nothing. The TV's own screensaver is another app's and never comes here: under it the try
     * stays, and installs. Nothing in a build with no updater.
     */
    public static void screensaverStarted(Context context) {
        Context app = context.getApplicationContext();
        if (enabled(app)) UpdateJob.dropTryAfterHomeLeft(app, "a screensaver of the launcher's started");
    }

    /**
     * "Update now" in the dialog, and a press on the "Software update" row of Launcher settings: the viewer's run in
     * the update process, at once.
     */
    static void updateNow(Context context) {
        UpdateJob.scheduleViewer(context);
    }

    /**
     * From the update process: the viewer's run ended. The job says how ({@code endOrNull} is the run's
     * {@link Updater.End}; a run that handed its file to the installer says nothing yet), and the receiver says it
     * once more, with no End, after the installer's status for that attempt: Android's own confirmation is on screen
     * by then if there was to be one, or the install failed or went through. An explicit broadcast to this app alone.
     * Whoever asked for the run listens for it while it waits: the update dialog, which closes on any of them, and
     * the "Software update" row, which says how the check ended. Never throws.
     */
    /**
     * Listens for {@link #viewerRunEnded}'s word with {@code receiver}, until the caller unregisters it. Only this
     * app's own processes can send it: the receiver asks its sender for {@link #endedPermission}, a permission of the
     * app's own at signature level, which no other app can hold. So on every Android version no other app can make the
     * row say "up to date" or close the dialog; from Android 13 the receiver is not exported either.
     *
     * @return false when Android refused the receiver: no word will come
     */
    static boolean listenForViewerRun(Context context, BroadcastReceiver receiver) {
        IntentFilter filter = new IntentFilter(endedAction(context));
        String permission = endedPermission(context);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter, permission, null);
            }
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** The permission a sender of the "viewer's run ended" word must hold: declared in the manifest, signature level. */
    static String endedPermission(Context context) {
        return context.getPackageName() + ".oytv.permission.UPDATE_RUN_ENDED";
    }

    static void viewerRunEnded(Context context, Updater.End endOrNull) {
        Context app = context.getApplicationContext();
        Intent told = new Intent(endedAction(app)).setPackage(app.getPackageName());
        if (endOrNull != null) told.putExtra(EXTRA_END, endOrNull.name());
        try {
            app.sendBroadcast(told);
        } catch (RuntimeException refused) {
            // Whoever waits gives up by itself, after its own time.
        }
    }

    /** The action of {@link #viewerRunEnded}'s broadcast, for the one who waits for it. Any process. */
    static String endedAction(Context context) {
        return context.getPackageName() + ".oytv.UPDATE_RUN_ENDED";
    }

    /**
     * How the viewer's run ended, read from {@link #viewerRunEnded}'s broadcast: null when it names no End (it came
     * after the installer's status) or cannot be read.
     */
    static Updater.End endOf(Intent told) {
        try {
            return endNamed(told == null ? null : told.getStringExtra(EXTRA_END));
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /** The End named {@code name} ({@link Enum#name()}), or null. */
    static Updater.End endNamed(String name) {
        if (name == null) return null;
        for (Updater.End end : Updater.End.values()) {
            if (end.name().equals(name)) return end;
        }
        return null;
    }
}

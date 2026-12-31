package com.ownyourtv.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.ownyourtv.update.UpdateRules;
import com.ownyourtv.update.Updater;

/**
 * The update process's receiver (process {@code :update}, not exported; the ad server contract,
 * section 8.1):
 *
 * <ul>
 *   <li><b>Start-up of the TV</b> ({@code BOOT_COMPLETED}): schedules the boot run, and the daily job if none is
 *       pending. In a build with no updater it cancels whatever an earlier build left. Before that, in every build, a
 *       setup that waits for this restart is taken up again ({@link SetupResumeJob#atBoot}).</li>
 *   <li><b>The installer's status</b> (the explicit intent the update module made for each attempt): handed to
 *       {@link Updater#installerStatus}, which acts on it (for the viewer's attempt it opens Android's confirmation
 *       while the dialog, or the Launcher settings page, is still on screen); then, for the viewer's attempt, whoever
 *       asked is told the run ended, with no word on how ({@link HomeUpdate#viewerRunEnded}).</li>
 * </ul>
 *
 * The status work is a few small file writes and calls to Android, done here on the receiver's thread.
 */
public final class UpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            SetupResumeJob.atBoot(context);
            if (!HomeUpdate.enabled(context)) {
                UpdateJob.cancelAll(context);
                return;
            }
            UpdateJob.scheduleBoot(context);
            UpdateJob.scheduleDaily(context);
            return;
        }
        if (!Updater.isInstallerStatus(context, intent)) return;
        UpdateRules.Trigger trigger = Updater.installerStatus(context, HomeUpdate.dir(context), intent);
        if (trigger == UpdateRules.Trigger.VIEWER) HomeUpdate.viewerRunEnded(context, null);
    }
}

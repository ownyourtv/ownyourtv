package com.ownyourtv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import com.ownyourtv.update.Updater;

/**
 * The "Software update" row of Launcher settings, after "Set up as Home": it names the installed version, and a press
 * checks at once. The press asks for the viewer's run in the update process ({@link HomeUpdate#updateNow}), the same
 * run as the update dialog's "Update now": it asks the platform and, when a newer version is offered, downloads and
 * installs it on the spot, with this page in front. Where Android wants a confirmation it opens over this page; where
 * it does not, the launcher is replaced and starts again as the new version, and this page goes with it. The row then
 * says how the check ended; what it says and when is {@link UpdateRowRules}'s. Hidden in a build with no updater and
 * when Android does not state the installed version. The launcher's own updates in the background go on as before.
 *
 * <p>The row listens for word of the run ({@link HomeUpdate#viewerRunEnded}) only while a check is under way, and for
 * at most {@link UpdateRowRules#WAIT_MS}; the page lets go of both in its onDestroy ({@link #stop}). Called on the main
 * thread.
 */
public final class UpdateRow {
    private final Activity page;
    private final TextView row;
    private final UpdateRowRules rules = new UpdateRowRules();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable noWord = this::noWord;
    /** The viewer's run asked for again, after one that was refused while another run was under way. */
    private final Runnable askAgain = this::askAgain;
    /** Listening for the end of the viewer's run; null unless a check is under way. */
    private BroadcastReceiver ended;
    /** The installed version as Android stated it at the last look; the name is null when it did not say. */
    private String versionName;
    private long versionCode;

    /**
     * @param page the settings page
     * @param row  the row
     */
    public UpdateRow(Activity page, TextView row) {
        this.page = page;
        this.row = row;
        row.setOnClickListener(v -> pressed());
        refresh();
    }

    /**
     * Shows the row as the page comes to the front: the installed version, read anew (the page may be the new
     * version's first), unless a check is under way.
     */
    public void refresh() {
        rules.pageShown();
        show();
    }

    /** From the page's onDestroy: the row no longer listens or waits, so the page is not held after it is gone. */
    public void stop() {
        stopWaiting();
    }

    private void pressed() {
        if (!rules.pressed()) return;
        ended = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                runEnded(HomeUpdate.endOf(intent));
            }
        };
        // Not told of the run's end when Android refuses the receiver: the row says so after WAIT_MS.
        if (!HomeUpdate.listenForViewerRun(page, ended)) ended = null;
        main.postDelayed(noWord, UpdateRowRules.WAIT_MS);
        show();
        HomeUpdate.updateNow(page);
    }

    private void runEnded(Updater.End endOrNull) {
        boolean checking = rules.state() == UpdateRowRules.State.CHECKING;
        if (checking && UpdateRowRules.installStarts(endOrNull)) {
            // The new version is about to replace the launcher: back to Home first (this page was opened from it),
            // so that Home is what Android starts again, not the app that was used before.
            rules.runEnded(endOrNull);
            settled();
            page.finish();
            return;
        }
        if (rules.runEnded(endOrNull)) {
            // Refused: one of the launcher's own runs is under way, which takes a moment and tells no one how it
            // ended. The row stays checking and asks again shortly; the wait that began at the press still ends it.
            main.removeCallbacks(askAgain);
            main.postDelayed(askAgain, UpdateRowRules.ASK_AGAIN_MS);
            return;
        }
        settled();
    }

    private void askAgain() {
        if (rules.state() == UpdateRowRules.State.CHECKING) HomeUpdate.updateNow(page);
    }

    private void noWord() {
        rules.noWord();
        settled();
    }

    /** Word of the run came, or none in time: the row stops listening and waiting, and says how the check ended. */
    private void settled() {
        stopWaiting();
        show();
    }

    private void stopWaiting() {
        main.removeCallbacks(noWord);
        main.removeCallbacks(askAgain);
        if (ended == null) return;
        try {
            page.unregisterReceiver(ended);
        } catch (RuntimeException notRegistered) {
            // Gone already.
        }
        ended = null;
    }

    private void show() {
        readVersion();
        if (!UpdateRowRules.shown(HomeUpdate.enabled(page), versionName)) {
            row.setVisibility(View.GONE);
            return;
        }
        row.setText(page.getString(rules.text(), versionName, versionCode));
        row.setVisibility(View.VISIBLE);
    }

    /**
     * The installed version, asked of Android at each look and never taken from a constant of the build, so that the
     * row always names what is installed on this TV now.
     */
    @SuppressWarnings("deprecation")   // versionCode below API 28
    private void readVersion() {
        versionName = null;
        try {
            PackageInfo info = page.getPackageManager().getPackageInfo(page.getPackageName(), 0);
            versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
            versionName = info.versionName;
        } catch (PackageManager.NameNotFoundException | RuntimeException notSaid) {
            // No version to name: the row is hidden.
        }
    }
}

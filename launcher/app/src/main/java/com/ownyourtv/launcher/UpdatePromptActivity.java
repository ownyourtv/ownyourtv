package com.ownyourtv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import com.gathin.tvhome.LauncherSettingsActivity;
import com.gathin.tvhome.R;

/**
 * The update dialog (P13; the ad server contract, section 8.1, "When it is installed"), offered by Home
 * through {@link HomeDialogs} only when a version waits for the viewer: where Android wants the viewer's
 * confirmation before the launcher installs its own update. The guest dialogs' small centred card: "A new version of
 * OwnYourTV is ready", "Later" (first, focused) and "Update now". No version number and no other text.
 *
 * <ul>
 *   <li>"Later" and Back close it; it is not offered again for a day ({@link HomeDialogRules#UPDATE_HOLD_MS}), or until
 *       the launcher process starts again. The Home key takes it away and holds nothing.</li>
 *   <li>"Update now" holds it the same way, then both buttons stop reacting and the update process is asked for the
 *       viewer's run ({@link HomeUpdate#updateNow}), which asks the platform once more. The dialog stays on screen,
 *       since Android lets the update process open its confirmation only while one of the launcher's windows is
 *       there, and closes itself when that run tells it it ended ({@link HomeUpdate#viewerRunEnded}; the dialog does
 *       not ask how): nothing to install any more, a failure, or Android's confirmation already opened over it. When
 *       the install goes through without one, the launcher's process is replaced and the dialog goes with it. With no
 *       word from the update process it closes itself after {@link #WAIT_MS}.</li>
 * </ul>
 *
 * Never recreated by a change a TV goes through (configChanges, as the disconnect confirmation), so a run asked for
 * is never forgotten by a new copy.
 */
public final class UpdatePromptActivity extends Activity {
    /** How long the dialog waits for the viewer's run to report its end. */
    static final long WAIT_MS = 30_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable giveUp = this::finish;
    private TextView later;
    private TextView now;
    /** Listening for the end of the viewer's run; null before "Update now". */
    private BroadcastReceiver ended;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LauncherSettingsActivity.localized(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.oytv_activity_update);
        later = findViewById(R.id.oytv_update_later);
        now = findViewById(R.id.oytv_update_now);
        later.setOnClickListener(v -> leave());
        now.setOnClickListener(v -> updateNow());
        // Focus on "Later", the choice that changes nothing.
        later.requestFocus();
        DialogMirror.mirror(this);
    }

    @Override
    public void onBackPressed() {
        if (ended != null) return;   // the run is asked for: the dialog closes when it ends
        leave();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(giveUp);
        if (ended != null) {
            try {
                unregisterReceiver(ended);
            } catch (RuntimeException notRegistered) {
                // Gone already.
            }
            ended = null;
        }
        super.onDestroy();
    }

    /** "Later" and Back: held for a day. */
    private void leave() {
        if (ended != null) return;
        HomeDialogs.left(HomeDialogRules.Dialog.UPDATE);
        finish();
    }

    private void updateNow() {
        if (ended != null) return;
        HomeDialogs.left(HomeDialogRules.Dialog.UPDATE);
        later.setOnClickListener(null);
        now.setOnClickListener(null);
        later.setClickable(false);
        now.setClickable(false);
        ended = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                finish();
            }
        };
        // When Android refuses the receiver the dialog is not told of the run's end and closes after WAIT_MS. It waits
        // all the same: "ended" stays set, since it is also what keeps Back and the buttons without effect meanwhile.
        HomeUpdate.listenForViewerRun(this, ended);
        main.postDelayed(giveUp, WAIT_MS);
        HomeUpdate.updateNow(this);
    }
}

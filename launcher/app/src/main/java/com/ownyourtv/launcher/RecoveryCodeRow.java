package com.ownyourtv.launcher;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

import com.ownyourtv.sdk.OwnYourTvSdk;

/**
 * The "Recovery code" row of Launcher settings, under the Advertising hint: shown only while the SDK offers the page
 * ({@link OwnYourTvSdk#recoveryCodeOffered}: a build with an ad server and a TV that holds a credential; P11: a
 * detached one too, whose page then says so), it opens the SDK's recovery-code page
 * ({@link OwnYourTvSdk#openRecoveryCode}), which fetches the code from the server every time. Called on the main
 * thread.
 */
public final class RecoveryCodeRow {
    private final Activity page;
    private final TextView row;

    /**
     * @param page the settings page
     * @param row  the row
     */
    public RecoveryCodeRow(Activity page, TextView row) {
        this.page = page;
        this.row = row;
        row.setOnClickListener(v -> OwnYourTvSdk.openRecoveryCode(this.page));
        refresh();
    }

    /** Shows the row exactly while the TV holds a credential (setup may have just enrolled it). */
    public void refresh() {
        boolean shown = OwnYourTvSdk.recoveryCodeOffered(page);
        row.setVisibility(shown ? View.VISIBLE : View.GONE);
    }
}

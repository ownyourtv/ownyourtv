package com.ownyourtv.launcher;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

import com.ownyourtv.sdk.OwnYourTvSdk;

/**
 * The "Earnings" row of Launcher settings, under the Advertising row and above "Recovery code" (P10): shown exactly
 * while the SDK offers the earnings page ({@link OwnYourTvSdk#earningsOffered}: the TV has an identity, at any level),
 * it opens it ({@link OwnYourTvSdk#openEarnings}). Called on the main thread.
 */
public final class EarningsRow {
    private final Activity page;
    private final TextView row;

    /**
     * @param page the settings page
     * @param row  the row
     */
    public EarningsRow(Activity page, TextView row) {
        this.page = page;
        this.row = row;
        row.setOnClickListener(v -> OwnYourTvSdk.openEarnings(this.page));
        refresh();
    }

    /** Shows the row exactly while the TV has an identity (setup may have just enrolled it). */
    public void refresh() {
        boolean shown = OwnYourTvSdk.earningsOffered(page);
        row.setVisibility(shown ? View.VISIBLE : View.GONE);
    }
}

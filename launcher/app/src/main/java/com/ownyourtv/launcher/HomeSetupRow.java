package com.ownyourtv.launcher;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

import com.gathin.tvhome.R;

/**
 * The "Set up as Home" row of Launcher settings, after "Recovery code" (D.b step 2): hidden when OwnYourTV is Home and
 * Setup did not change this TV; "Put the TV's home screen back" after a finished takeover; "Set up as Home" in every
 * other case, an unfinished run included, where a press takes the run up where it stopped ({@link HomeSetupDue#row}).
 * A press opens the dialog through {@link HomeDialogs#openHomeSetup}. Called on the main thread.
 */
public final class HomeSetupRow {
    private final Activity page;
    private final TextView row;
    private HomeSetupDue.Row shown = HomeSetupDue.Row.HIDDEN;

    /**
     * @param page the settings page
     * @param row  the row
     */
    public HomeSetupRow(Activity page, TextView row) {
        this.page = page;
        this.row = row;
        row.setOnClickListener(v -> HomeDialogs.openHomeSetup(this.page, shown == HomeSetupDue.Row.PUT_BACK));
        refresh();
    }

    /** Shows the row as the record and who is Home say now (a run may have just ended). */
    public void refresh() {
        shown = HomeSetup.get(page).row();
        if (shown == HomeSetupDue.Row.HIDDEN) {
            row.setVisibility(View.GONE);
            return;
        }
        row.setText(shown == HomeSetupDue.Row.PUT_BACK ? R.string.oytv_home_setup_row_put_back
                : R.string.oytv_home_setup_row_set_up);
        row.setVisibility(View.VISIBLE);
    }
}

package com.ownyourtv.launcher;

import android.app.Activity;
import android.view.View;

import com.ownyourtv.sdk.OwnYourTvSdk;

/**
 * Home's "Earnings" pill in the top bar, before Wi-Fi (P10): it opens the SDK's earnings page
 * ({@link OwnYourTvSdk#openEarnings}). It is there exactly while the SDK offers the page
 * ({@link OwnYourTvSdk#earningsOffered}): while the TV has an identity, at any level, Off included (spec section 3: Off
 * never hides earned money); an identity file that cannot be read still shows it, and the page then says the earnings
 * could not be read. With upstream's top_menu the pills fold into the gear, so the pill
 * stays hidden and the gear's dropdown has an "Earnings" row instead ({@link #available}). One per Home; main thread.
 */
public final class EarningsPill {
    private final Activity home;
    private final View pill;
    private final boolean topMenu;

    /**
     * @param home    Home
     * @param pill    the pill (btnEarnings)
     * @param topMenu upstream's top_menu: the pill stays hidden
     */
    public EarningsPill(Activity home, View pill, boolean topMenu) {
        this.home = home;
        this.pill = pill;
        this.topMenu = topMenu;
        pill.setOnClickListener(v -> OwnYourTvSdk.openEarnings(this.home));
        refresh();
    }

    /** Shows or hides the pill as the identity says now (setup may have just enrolled the TV). From Home's onResume. */
    public void refresh() {
        pill.setVisibility(shown(available(), topMenu) ? View.VISIBLE : View.GONE);
    }

    /** Whether the earnings are offered on this TV now: the pill, the gear menu's row, the settings row. */
    public boolean available() {
        return OwnYourTvSdk.earningsOffered(home);
    }

    /** The pill itself shows only outside top_menu. */
    static boolean shown(boolean available, boolean topMenu) {
        return available && !topMenu;
    }
}

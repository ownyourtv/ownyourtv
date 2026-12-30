package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Opt in to leaving the home helper while the screen is off.
 * {@code adb shell am broadcast -a com.gathin.tvhome.GUARD -n <app id>/com.gathin.tvhome.GuardConfig --ez guard_off_in_standby true}
 * ({@code <app id>}: com.ownyourtv.launcher, the official app, or com.ownyourtv.launcher.community, a build of your own)
 */
public class GuardConfig extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent.hasExtra("guard_off_in_standby")) {
            GuardKeep.setOffInStandby(context, intent.getBooleanExtra("guard_off_in_standby", false));
            GuardKeep.ensureHomeKey(context);
        }
        setResultData("guard_off_in_standby=" + GuardKeep.offInStandby(context));
    }
}

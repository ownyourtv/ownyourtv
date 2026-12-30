package com.ownyourtv.update;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.List;

/**
 * What an update run asks of Android (the ad server contract, section 8.1): the installed version code,
 * whether Home is on screen, and whether "install unknown apps" is allowed for the launcher. Each is asked at the
 * moment, never remembered. Any process, any thread; never throws.
 */
public final class AndroidFacts {
    private AndroidFacts() {
    }

    /** The installed launcher's version code; {@link UpdateState#NONE} when Android does not say. */
    @SuppressWarnings("deprecation")   // versionCode below API 28
    public static long installedCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return ApkCheck.known(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode()
                    : info.versionCode);
        } catch (PackageManager.NameNotFoundException | RuntimeException notSaid) {
            return UpdateState.NONE;
        }
    }

    /**
     * Whether Home is on screen: the launcher's main process (named exactly as the package) is in Android's list of
     * running processes with the importance "foreground", which Android gives a process whose activity is in front or
     * visible (on the test box: 100 with Home in front, 400 two seconds after another app took over). Not a lower
     * importance: a remote-key helper or the notification listener that Android keeps bound holds the process at 125
     * the whole time the screen is on, with Home nowhere near the front. Not in the list (not running) is not in
     * front. When Android does not answer at all, Home counts as in front: nothing is installed under the viewer's
     * eyes.
     */
    public static UpdateRules.Screen screen(Context context) {
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return UpdateRules.Screen.HOME_IN_FRONT;
            List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
            Integer importance = null;
            if (processes != null) {
                String main = context.getPackageName();
                for (ActivityManager.RunningAppProcessInfo process : processes) {
                    if (main.equals(process.processName)) importance = process.importance;
                }
            }
            return screen(importance);
        } catch (RuntimeException noAnswer) {
            return UpdateRules.Screen.HOME_IN_FRONT;
        }
    }

    /** From the main process's importance, or null when it is not running. Lower numbers are more important. */
    static UpdateRules.Screen screen(Integer importance) {
        return importance != null && importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                ? UpdateRules.Screen.HOME_IN_FRONT : UpdateRules.Screen.HOME_NOT_IN_FRONT;
    }

    /** Whether "install unknown apps" is allowed for the launcher. */
    public static UpdateRules.UnknownApps unknownApps(Context context) {
        try {
            return context.getPackageManager().canRequestPackageInstalls() ? UpdateRules.UnknownApps.ALLOWED
                    : UpdateRules.UnknownApps.NOT_ALLOWED;
        } catch (RuntimeException noAnswer) {
            return UpdateRules.UnknownApps.NOT_ALLOWED;
        }
    }
}

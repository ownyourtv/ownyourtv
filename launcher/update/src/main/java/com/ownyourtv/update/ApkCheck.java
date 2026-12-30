package com.ownyourtv.update;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;

/**
 * The version code inside a downloaded file, read by Android (the ad server contract, section 8.1: the
 * file is used only if its own version code equals the offered one). Blocking: Android opens the file; call it off the
 * main thread.
 */
public final class ApkCheck {
    private ApkCheck() {
    }

    /**
     * The version code written in {@code apk}, or {@link UpdateState#NONE} when Android cannot read the file as an app.
     * Never throws.
     */
    @SuppressWarnings("deprecation")   // versionCode below API 28
    public static long versionCode(Context context, File apk) {
        try {
            PackageInfo info = context.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            if (info == null) return UpdateState.NONE;
            return known(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode);
        } catch (RuntimeException unreadable) {
            return UpdateState.NONE;
        }
    }

    /** A code Android read, or NONE for one that cannot be a version code (version codes start at 1). */
    static long known(long code) {
        return code >= 1 ? code : UpdateState.NONE;
    }
}

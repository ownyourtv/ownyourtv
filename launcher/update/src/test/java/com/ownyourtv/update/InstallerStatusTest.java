package com.ownyourtv.update;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.content.pm.PackageInstaller;

import org.junit.Test;

import static com.ownyourtv.update.UpdateRules.InstallerOutcome;
import static com.ownyourtv.update.UpdateRules.Screen;
import static org.junit.Assert.assertEquals;

/** Reading what Android says: the installer's status number, the main process's importance, a file's version code. */
public class InstallerStatusTest {
    @Test
    public void successIsSuccess() {
        assertEquals(InstallerOutcome.SUCCESS, InstallerStatus.outcome(PackageInstaller.STATUS_SUCCESS, false));
        assertEquals(InstallerOutcome.SUCCESS, InstallerStatus.outcome(PackageInstaller.STATUS_SUCCESS, true));
    }

    @Test
    public void pendingUserActionWithAConfirmationNeedsTheViewer() {
        assertEquals(InstallerOutcome.NEEDS_CONFIRMATION,
                InstallerStatus.outcome(PackageInstaller.STATUS_PENDING_USER_ACTION, true));
    }

    @Test
    public void pendingUserActionWithNothingToShowIsAFailure() {
        assertEquals(InstallerOutcome.FAILED,
                InstallerStatus.outcome(PackageInstaller.STATUS_PENDING_USER_ACTION, false));
    }

    @Test
    public void everyOtherStatusIsAFailure() {
        for (int status : new int[]{PackageInstaller.STATUS_FAILURE, PackageInstaller.STATUS_FAILURE_BLOCKED,
                PackageInstaller.STATUS_FAILURE_ABORTED, PackageInstaller.STATUS_FAILURE_INVALID,
                PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_STORAGE,
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, 99, -2}) {
            assertEquals(String.valueOf(status), InstallerOutcome.FAILED, InstallerStatus.outcome(status, true));
        }
    }

    @Test
    public void homeIsInFrontOnlyAtForegroundImportance() {
        // Seen on the box with the activity in front.
        assertEquals(Screen.HOME_IN_FRONT, AndroidFacts.screen(RunningAppProcessInfo.IMPORTANCE_FOREGROUND));
    }

    @Test
    public void homeIsNotInFrontBelowForegroundOrWhenNotRunning() {
        // A process Android keeps bound for a key helper or the notification listener, Home not in front.
        assertEquals(Screen.HOME_NOT_IN_FRONT,
                AndroidFacts.screen(RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE));
        assertEquals(Screen.HOME_NOT_IN_FRONT, AndroidFacts.screen(RunningAppProcessInfo.IMPORTANCE_VISIBLE));
        // Seen on the box two seconds after the Home key.
        assertEquals(Screen.HOME_NOT_IN_FRONT, AndroidFacts.screen(RunningAppProcessInfo.IMPORTANCE_CACHED));
        assertEquals(Screen.HOME_NOT_IN_FRONT, AndroidFacts.screen((Integer) null));
    }

    @Test
    public void aVersionCodeBelowOneIsNone() {
        assertEquals(101, ApkCheck.known(101));
        assertEquals(UpdateState.NONE, ApkCheck.known(0));
        assertEquals(UpdateState.NONE, ApkCheck.known(-5));
    }
}

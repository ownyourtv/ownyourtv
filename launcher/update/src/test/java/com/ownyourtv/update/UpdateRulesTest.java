package com.ownyourtv.update;

import org.junit.Test;

import static com.ownyourtv.update.UpdateRules.AfterInstall;
import static com.ownyourtv.update.UpdateRules.Install;
import static com.ownyourtv.update.UpdateRules.InstallerOutcome;
import static com.ownyourtv.update.UpdateRules.Plan;
import static com.ownyourtv.update.UpdateRules.Screen;
import static com.ownyourtv.update.UpdateRules.Trigger;
import static com.ownyourtv.update.UpdateRules.UnknownApps;
import static org.junit.Assert.assertEquals;

public class UpdateRulesTest {
    private static final String SHA = "9f2c" + "0".repeat(60);
    private static final String OTHER_SHA = "a" + "0".repeat(63);
    private static final long INSTALLED = 100;

    private static Release release(long code, String sha256) {
        return new Release(code, "https://files.example.com/ownyourtv-" + code + ".apk", sha256);
    }

    private static Release release(long code) {
        return release(code, SHA);
    }

    private static ReleaseAnswer offer(long code) {
        return ReleaseAnswer.offer(release(code));
    }

    private static UpdateState fileOf(long code, String sha256) {
        return UpdateState.EMPTY.withFile(release(code, sha256));
    }

    // Step 1: the server's answer

    @Test
    public void aFailureKeepsEverythingForTheNextRun() {
        assertEquals(Plan.TRY_LATER, UpdateRules.plan(INSTALLED, ReleaseAnswer.failed(), UpdateState.EMPTY));
        assertEquals(Plan.TRY_LATER, UpdateRules.plan(INSTALLED, ReleaseAnswer.failed(), fileOf(101, SHA)));
        assertEquals(Plan.TRY_LATER,
                UpdateRules.plan(INSTALLED, ReleaseAnswer.failed(), fileOf(101, SHA).waitingFor(101)));
    }

    @Test
    public void nothingForThisTvInstallsNothing() {
        assertEquals(Plan.NOTHING_TO_INSTALL, UpdateRules.plan(INSTALLED, ReleaseAnswer.nothing(), UpdateState.EMPTY));
        assertEquals(Plan.NOTHING_TO_INSTALL,
                UpdateRules.plan(INSTALLED, ReleaseAnswer.nothing(), fileOf(101, SHA).waitingFor(101)));
    }

    @Test
    public void anOfferEqualToTheInstalledCodeInstallsNothing() {
        assertEquals(Plan.NOTHING_TO_INSTALL, UpdateRules.plan(INSTALLED, offer(INSTALLED), UpdateState.EMPTY));
        // Also when the file on disk is exactly that release.
        assertEquals(Plan.NOTHING_TO_INSTALL,
                UpdateRules.plan(INSTALLED, offer(INSTALLED), fileOf(INSTALLED, SHA)));
    }

    @Test
    public void anOfferBelowTheInstalledCodeInstallsNothing() {
        assertEquals(Plan.NOTHING_TO_INSTALL, UpdateRules.plan(INSTALLED, offer(99), UpdateState.EMPTY));
        assertEquals(Plan.NOTHING_TO_INSTALL, UpdateRules.plan(INSTALLED, offer(1), fileOf(99, SHA)));
    }

    @Test
    public void anOfferAboveWithNoFileOnDiskIsDownloaded() {
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(INSTALLED, offer(101), UpdateState.EMPTY));
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(INSTALLED, offer(101), UpdateState.EMPTY.waitingFor(101)));
    }

    @Test
    public void theFileOfExactlyThisReleaseIsUsed() {
        assertEquals(Plan.USE_STORED_FILE, UpdateRules.plan(INSTALLED, offer(101), fileOf(101, SHA)));
        assertEquals(Plan.USE_STORED_FILE, UpdateRules.plan(INSTALLED, offer(101), fileOf(101, SHA).waitingFor(101)));
    }

    @Test
    public void aFileOfAnotherCodeIsReplaced() {
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(INSTALLED, offer(102), fileOf(101, SHA)));
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(INSTALLED, offer(101), fileOf(102, SHA)));
    }

    @Test
    public void aFileWithAnotherHashIsReplaced() {
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(INSTALLED, offer(101), fileOf(101, OTHER_SHA)));
    }

    @Test
    public void theHighestCodeIsAnOfferLikeAnyOther() {
        assertEquals(Plan.DOWNLOAD, UpdateRules.plan(Release.MAX_CODE - 1, offer(Release.MAX_CODE),
                UpdateState.EMPTY));
        assertEquals(Plan.NOTHING_TO_INSTALL, UpdateRules.plan(Release.MAX_CODE, offer(Release.MAX_CODE),
                UpdateState.EMPTY));
    }

    // Step 2: installing a verified file

    @Test
    public void aFileWhoseOwnCodeIsNotTheOfferIsDeleted() {
        Release offer = release(101);
        for (long fileCode : new long[]{100, 102, 0, -1}) {
            for (Trigger trigger : Trigger.values()) {
                for (Screen screen : Screen.values()) {
                    for (UnknownApps unknown : UnknownApps.values()) {
                        for (int sdk : new int[]{26, 30, 31, 34}) {
                            assertEquals(fileCode + " " + trigger + " " + screen + " " + unknown + " " + sdk,
                                    Install.DELETE_WRONG_FILE,
                                    UpdateRules.install(fileCode, offer, trigger, screen, unknown, sdk));
                        }
                    }
                }
            }
        }
    }

    @Test
    public void theViewerInstallsNowWithConfirmationWhateverTheRest() {
        Release offer = release(101);
        for (Screen screen : Screen.values()) {
            for (UnknownApps unknown : UnknownApps.values()) {
                for (int sdk : new int[]{26, 30, 31, 34}) {
                    assertEquals(screen + " " + unknown + " " + sdk, Install.NOW_WITH_CONFIRMATION,
                            UpdateRules.install(101, offer, Trigger.VIEWER, screen, unknown, sdk));
                }
            }
        }
    }

    @Test
    public void theViewerWithHomeInFrontInstallsNow() {
        assertEquals(Install.NOW_WITH_CONFIRMATION, UpdateRules.install(101, release(101), Trigger.VIEWER,
                Screen.HOME_IN_FRONT, UnknownApps.ALLOWED, 34));
    }

    @Test
    public void silentWhereAndroidAllowsItAndHomeIsNotInFront() {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            for (int sdk : new int[]{31, 33, 34, 35}) {
                assertEquals(trigger + " " + sdk, Install.NOW_SILENTLY, UpdateRules.install(101, release(101),
                        trigger, Screen.HOME_NOT_IN_FRONT, UnknownApps.ALLOWED, sdk));
            }
        }
    }

    @Test
    public void homeInFrontWaitsAnHourWhereAndroidWouldNotAsk() {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            for (int sdk : new int[]{31, 34}) {
                assertEquals(trigger + " " + sdk, Install.AGAIN_IN_AN_HOUR, UpdateRules.install(101, release(101),
                        trigger, Screen.HOME_IN_FRONT, UnknownApps.ALLOWED, sdk));
            }
        }
    }

    @Test
    public void api30WithUnknownAppsAllowedIsLeftToTheViewer() {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            for (Screen screen : Screen.values()) {
                assertEquals(trigger + " " + screen, Install.LEAVE_TO_VIEWER, UpdateRules.install(101,
                        release(101), trigger, screen, UnknownApps.ALLOWED, 30));
            }
        }
        assertEquals(Install.LEAVE_TO_VIEWER, UpdateRules.install(101, release(101), Trigger.DAILY,
                Screen.HOME_NOT_IN_FRONT, UnknownApps.ALLOWED, 26));
    }

    @Test
    public void api34WithoutUnknownAppsIsLeftToTheViewer() {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            for (Screen screen : Screen.values()) {
                assertEquals(trigger + " " + screen, Install.LEAVE_TO_VIEWER, UpdateRules.install(101,
                        release(101), trigger, screen, UnknownApps.NOT_ALLOWED, 34));
            }
        }
    }

    @Test
    public void everyCombinationOfAVerifiedFile() {
        Release offer = release(101);
        for (Trigger trigger : Trigger.values()) {
            for (Screen screen : Screen.values()) {
                for (UnknownApps unknown : UnknownApps.values()) {
                    for (int sdk = 26; sdk <= 36; sdk++) {
                        Install expected;
                        if (trigger == Trigger.VIEWER) {
                            expected = Install.NOW_WITH_CONFIRMATION;
                        } else if (sdk >= 31 && unknown == UnknownApps.ALLOWED) {
                            expected = screen == Screen.HOME_IN_FRONT ? Install.AGAIN_IN_AN_HOUR : Install.NOW_SILENTLY;
                        } else {
                            expected = Install.LEAVE_TO_VIEWER;
                        }
                        assertEquals(trigger + " " + screen + " " + unknown + " " + sdk, expected,
                                UpdateRules.install(101, offer, trigger, screen, unknown, sdk));
                    }
                }
            }
        }
    }

    // Step 3: the installer's outcome

    @Test
    public void successLeavesNothingToDo() {
        for (Trigger trigger : Trigger.values()) {
            assertEquals(AfterInstall.DONE, UpdateRules.afterInstall(InstallerOutcome.SUCCESS, trigger));
        }
    }

    @Test
    public void aConfirmationOutsideTheViewersRunIsLeftToTheViewer() {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            assertEquals(AfterInstall.LEAVE_TO_VIEWER,
                    UpdateRules.afterInstall(InstallerOutcome.NEEDS_CONFIRMATION, trigger));
        }
    }

    @Test
    public void aConfirmationInTheViewersRunIsShown() {
        assertEquals(AfterInstall.SHOW_CONFIRMATION,
                UpdateRules.afterInstall(InstallerOutcome.NEEDS_CONFIRMATION, Trigger.VIEWER));
    }

    @Test
    public void aFailureKeepsTheFile() {
        for (Trigger trigger : Trigger.values()) {
            assertEquals(AfterInstall.KEEP_FILE, UpdateRules.afterInstall(InstallerOutcome.FAILED, trigger));
        }
    }

    // The reader's rule

    @Test
    public void aNoteForAHigherCodeOffersIt() {
        assertEquals(101, UpdateRules.waitingVersion(101, INSTALLED));
        assertEquals(Release.MAX_CODE, UpdateRules.waitingVersion(Release.MAX_CODE, INSTALLED));
    }

    @Test
    public void aNoteForTheInstalledCodeOffersNothing() {
        assertEquals(UpdateState.NONE, UpdateRules.waitingVersion(INSTALLED, INSTALLED));
    }

    @Test
    public void aNoteForALowerCodeOffersNothing() {
        assertEquals(UpdateState.NONE, UpdateRules.waitingVersion(99, INSTALLED));
    }

    @Test
    public void noNoteOffersNothing() {
        assertEquals(UpdateState.NONE, UpdateRules.waitingVersion(UpdateState.NONE, INSTALLED));
        assertEquals(UpdateState.NONE, UpdateRules.waitingVersion(UpdateState.NONE, -5));
    }
}

package com.ownyourtv.update;

import android.content.pm.PackageInstaller;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.ownyourtv.update.UpdateRules.AfterInstall;
import static com.ownyourtv.update.UpdateRules.InstallerOutcome;
import static com.ownyourtv.update.UpdateRules.Screen;
import static com.ownyourtv.update.UpdateRules.Trigger;
import static com.ownyourtv.update.UpdateRules.UnknownApps;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A run's sequencing and the installer's status, with fakes for the server, the download, the file check and the
 * installer, and a real store in a temporary folder. The rows of contract 8.1's "What the launcher does with the
 * answer", each {@link UpdateRules.Install} decision, and every status path.
 */
public class UpdaterTest {
    private static final String APP = "com.ownyourtv.launcher";
    private static final long INSTALLED = 100;
    private static final String SHA = "9f2c".repeat(16);
    private static final String OTHER_SHA = "a0".repeat(32);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private UpdateStore store;
    private final List<String> log = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();
    /** What had been called when each usage report was made. */
    private final List<List<String>> usageReports = new ArrayList<>();

    // The fakes' settings, per test.
    private ReleaseAnswer answer = ReleaseAnswer.nothing();
    private ApkDownload.Result downloadResult = ApkDownload.Result.VERIFIED;
    private long fileCode = 101;
    private Screen screen = Screen.HOME_NOT_IN_FRONT;
    private UnknownApps unknown = UnknownApps.ALLOWED;
    private int sdk = 34;
    private boolean commits = true;
    /** What the screen turns to while the fake installer writes the file, before its last look; null: no change. */
    private Screen screenWhileWriting;
    private boolean confirmationOpens = true;

    @Before
    public void make() {
        store = new UpdateStore(new File(temp.getRoot(), "oytv-update"));
    }

    private Updater updater() {
        return new Updater(store, APP, INSTALLED, sdk,
                (app, code, level) -> {
                    calls.add("ask " + app + " " + code + " " + level);
                    return answer;
                },
                () -> usageReports.add(new ArrayList<>(calls)),
                (release, into) -> {
                    calls.add("download " + release.code());
                    // As ApkDownload: whatever was there goes first; only VERIFIED leaves a file.
                    into.apk().delete();
                    if (downloadResult == ApkDownload.Result.VERIFIED) writeApk();
                    return downloadResult;
                },
                apk -> {
                    calls.add("check");
                    return fileCode;
                },
                () -> screen, () -> unknown,
                (apk, trigger, code, stillWanted) -> {
                    calls.add("install " + trigger + " " + code + (apk.isFile() ? "" : " without a file"));
                    if (!commits) return SessionInstaller.Commit.failed(7, "file not written");
                    // As SessionInstaller: the file is written, then the last look, then the commit.
                    if (screenWhileWriting != null) screen = screenWhileWriting;
                    if (!stillWanted.getAsBoolean()) return SessionInstaller.Commit.withdrawn(7);
                    return SessionInstaller.Commit.committed(7);
                },
                session -> calls.add("abandon " + session),
                confirmation -> {
                    calls.add("confirmation");
                    return confirmationOpens;
                },
                () -> calls.add("before the viewer's install"),
                log::add);
    }

    private static Release release(long code, String sha) {
        return new Release(code, "https://files.example.com/ownyourtv-" + code + ".apk", sha);
    }

    private static ReleaseAnswer offer(long code) {
        return ReleaseAnswer.offer(release(code, SHA));
    }

    private void writeApk() {
        try {
            File dir = store.apk().getParentFile();
            if (!dir.isDirectory()) assertTrue(dir.mkdirs());
            Files.write(store.apk().toPath(), new byte[]{1, 2, 3});
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** A verified file of {@code code} and {@code sha} on disk, recorded, as an earlier run left it. */
    private void storedFile(long code, String sha) throws IOException {
        writeApk();
        store.recordFile(release(code, sha));
    }

    private void assertNoFile() {
        assertFalse("no file", store.apk().exists());
        assertEquals(UpdateState.NONE, store.read().fileCode());
    }

    private void assertCalls(String... expected) {
        assertEquals(Arrays.asList(expected), calls);
    }

    private void assertLog(String... expected) {
        assertEquals(Arrays.asList(expected), log);
    }

    // What the run asks

    @Test
    public void theRunAsksWithTheApplicationIdTheInstalledCodeAndTheApiLevel() {
        sdk = 29;
        updater().run(Trigger.DAILY);
        assertEquals("ask " + APP + " 100 29", calls.get(0));
    }

    @Test
    public void leftoversOfAnInterruptedRunGoFirst() throws IOException {
        File dir = store.apk().getParentFile();
        assertTrue(dir.mkdirs());
        Files.write(store.part().toPath(), new byte[]{9});
        Files.write(new File(dir, UpdateStore.STATE + UpdateStore.TEMP_SUFFIX).toPath(), new byte[]{9});
        updater().run(Trigger.BOOT);
        assertFalse(store.part().exists());
        assertFalse(new File(dir, UpdateStore.STATE + UpdateStore.TEMP_SUFFIX).exists());
    }

    @Test
    public void eachTriggerIsNamedInTheLog() {
        for (Trigger trigger : Trigger.values()) {
            log.clear();
            updater().run(trigger);
            assertEquals("run: " + trigger.name().toLowerCase(java.util.Locale.ROOT), log.get(0));
        }
    }

    @Test
    public void everyRunReportsUsageOnceRightAfterItsAskWhateverTheAnswer() {
        ReleaseAnswer[] answers = {ReleaseAnswer.nothing(), ReleaseAnswer.failed(), offer(101)};
        Updater.End[] ends = {Updater.End.UP_TO_DATE, Updater.End.NOTHING_MORE, Updater.End.INSTALL_STARTED};
        for (Trigger trigger : Trigger.values()) {
            for (int i = 0; i < answers.length; i++) {
                calls.clear();
                usageReports.clear();
                answer = answers[i];
                assertEquals(trigger + " ends as without it", ends[i], updater().run(trigger));
                assertEquals("once, with only the ask before it",
                        Arrays.asList(Arrays.asList("ask " + APP + " 100 34")), usageReports);
            }
        }
    }

    @Test
    public void aRefusedRunAndTheInstallersStatusReportNothing() {
        Updater.exclusively(Trigger.DAILY, () -> Updater.exclusively(Trigger.VIEWER,
                () -> updater().run(Trigger.VIEWER), log::add), log::add);
        updater().status(status(InstallerOutcome.SUCCESS, PackageInstaller.STATUS_SUCCESS, null), Trigger.DAILY, 101);
        assertEquals(0, usageReports.size());
    }

    // 8.1, "What the launcher does with the answer": 204

    @Test
    public void nothingForThisTvDeletesTheFileAndTheNote() throws IOException {
        storedFile(101, SHA);
        store.setWaiting(101);
        assertEquals(Updater.End.UP_TO_DATE, updater().run(Trigger.DAILY));
        assertNoFile();
        assertEquals(UpdateState.NONE, store.read().waitingCode());
        assertCalls("ask " + APP + " 100 34");
        assertLog("run: daily", "asked: nothing");
    }

    @Test
    public void anOfferNotAboveTheInstalledCodeIsNothingToo() throws IOException {
        for (long code : new long[]{INSTALLED, 99}) {
            storedFile(101, SHA);
            store.setWaiting(101);
            answer = offer(code);
            assertEquals(Updater.End.UP_TO_DATE, updater().run(Trigger.DAILY));
            assertNoFile();
            assertEquals(UpdateState.NONE, store.read().waitingCode());
            assertEquals("asked: " + code + " offered", log.get(log.size() - 1));
        }
    }

    // A failure

    @Test
    public void aFailedCallKeepsTheFileAndTheNote() throws IOException {
        storedFile(101, SHA);
        store.setWaiting(101);
        answer = ReleaseAnswer.failed();
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.DAILY));
        assertTrue(store.apk().isFile());
        assertEquals(101, store.read().fileCode());
        assertEquals(101, store.read().waitingCode());
        assertCalls("ask " + APP + " 100 34");
        assertLog("run: daily", "asked: no answer");
    }

    // A code above: download, unless the file of exactly this code and hash is there

    @Test
    public void anOfferWithNoFileIsDownloadedRecordedAndInstalled() {
        answer = offer(101);
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.DAILY));
        assertCalls("ask " + APP + " 100 34", "download 101", "check", "install DAILY 101");
        assertTrue(store.read().holds(release(101, SHA)));
        assertLog("run: daily", "asked: 101 offered", "download: done", "install: started");
    }

    @Test
    public void theFileOfExactlyThisOfferIsNotDownloadedAgain() throws IOException {
        storedFile(101, SHA);
        answer = offer(101);
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.DAILY));
        assertCalls("ask " + APP + " 100 34", "check", "install DAILY 101");
        assertLog("run: daily", "asked: 101 offered", "install: started");
    }

    @Test
    public void aFileOfAnotherOfferIsReplaced() throws IOException {
        storedFile(101, OTHER_SHA);
        store.setWaiting(101);
        answer = offer(101);
        updater().run(Trigger.DAILY);
        assertTrue(calls.contains("download 101"));
        assertTrue(store.read().holds(release(101, SHA)));
        // The note is the rules' to change, not the download's.
        assertEquals(101, store.read().waitingCode());

        calls.clear();
        storedFile(101, SHA);
        answer = offer(102);
        fileCode = 102;
        updater().run(Trigger.DAILY);
        assertCalls("ask " + APP + " 100 34", "download 102", "check", "install DAILY 102");
    }

    @Test
    public void eachFailedDownloadLeavesNoFileAndEndsTheRun() throws IOException {
        String[] words = {"failed", "too large", "wrong hash"};
        ApkDownload.Result[] results = {ApkDownload.Result.FAILED, ApkDownload.Result.TOO_LARGE,
                ApkDownload.Result.WRONG_HASH};
        for (int i = 0; i < results.length; i++) {
            calls.clear();
            log.clear();
            storedFile(101, OTHER_SHA);
            answer = offer(101);
            downloadResult = results[i];
            assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.DAILY));
            assertNoFile();
            assertCalls("ask " + APP + " 100 34", "download 101");
            assertLog("run: daily", "asked: 101 offered", "download: " + words[i]);
        }
    }

    // The file's own version code

    @Test
    public void aFileWhoseOwnCodeIsNotTheOfferIsDeletedAndNothingInstalled() throws IOException {
        for (long code : new long[]{INSTALLED, 102, UpdateState.NONE}) {
            calls.clear();
            log.clear();
            storedFile(101, SHA);
            answer = offer(101);
            fileCode = code;
            assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.VIEWER));
            assertNoFile();
            assertCalls("ask " + APP + " 100 34", "check");
            assertEquals("file: version " + (code == UpdateState.NONE ? "unknown" : String.valueOf(code))
                    + ", not the offered 101; deleted", log.get(log.size() - 1));
        }
    }

    // Each Install decision

    @Test
    public void silentWhenAndroidAllowsItAndHomeIsNotInFront() throws IOException {
        storedFile(101, SHA);
        answer = offer(101);
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.RETRY));
        assertCalls("ask " + APP + " 100 34", "check", "install RETRY 101");
    }

    @Test
    public void homeInFrontWaitsAnHourAndKeepsTheFile() throws IOException {
        storedFile(101, SHA);
        answer = offer(101);
        screen = Screen.HOME_IN_FRONT;
        assertEquals(Updater.End.AGAIN_IN_AN_HOUR, updater().run(Trigger.DAILY));
        assertCalls("ask " + APP + " 100 34", "check");
        assertTrue(store.read().holds(release(101, SHA)));
        assertEquals(UpdateState.NONE, store.read().waitingCode());
        assertLog("run: daily", "asked: 101 offered", "waiting: Home is in front, again in an hour");
    }

    @Test
    public void whereAndroidWouldAskTheUpdateIsLeftToTheViewer() throws IOException {
        storedFile(101, SHA);
        answer = offer(101);
        unknown = UnknownApps.NOT_ALLOWED;
        screen = Screen.HOME_IN_FRONT;
        assertEquals(Updater.End.WAITS_FOR_VIEWER, updater().run(Trigger.BOOT));
        assertCalls("ask " + APP + " 100 34", "check");
        assertEquals(101, store.read().waitingCode());
        assertTrue(store.read().holds(release(101, SHA)));
        assertLog("run: boot", "asked: 101 offered", "waiting: for the viewer, version 101");

        calls.clear();
        unknown = UnknownApps.ALLOWED;
        sdk = 30;
        assertEquals(Updater.End.WAITS_FOR_VIEWER, updater().run(Trigger.DAILY));
        assertCalls("ask " + APP + " 100 30", "check");
    }

    @Test
    public void theViewersRunInstallsWithHomeInFront() throws IOException {
        storedFile(101, SHA);
        store.setWaiting(101);
        answer = offer(101);
        unknown = UnknownApps.NOT_ALLOWED;
        screen = Screen.HOME_IN_FRONT;
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.VIEWER));
        assertCalls("ask " + APP + " 100 34", "check", "install VIEWER 101", "before the viewer's install");
        assertLog("run: viewer", "asked: 101 offered", "install: started");
    }

    @Test
    public void theViewersRunStillAsksFirst() throws IOException {
        storedFile(101, SHA);
        store.setWaiting(101);
        answer = ReleaseAnswer.nothing();
        assertEquals(Updater.End.UP_TO_DATE, updater().run(Trigger.VIEWER));
        assertNoFile();
        assertEquals(UpdateState.NONE, store.read().waitingCode());
        assertCalls("ask " + APP + " 100 34");
    }

    @Test
    public void anInstallThatCouldNotBeCommittedKeepsTheFile() throws IOException {
        storedFile(101, SHA);
        answer = offer(101);
        commits = false;
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.DAILY));
        assertTrue(store.read().holds(release(101, SHA)));
        assertLog("run: daily", "asked: 101 offered", "install: failed (" + PackageInstaller.STATUS_FAILURE
                + " file not written)");
    }

    // "Up to date" is said only on the server's word

    @Test
    public void everyRunTheServerAnswersWithNothingNewerEndsUpToDate() {
        for (Trigger trigger : Trigger.values()) {
            answer = ReleaseAnswer.nothing();
            assertEquals(trigger.name(), Updater.End.UP_TO_DATE, updater().run(trigger));
            answer = offer(INSTALLED);
            assertEquals(trigger.name(), Updater.End.UP_TO_DATE, updater().run(trigger));
        }
    }

    @Test
    public void noOtherEndingOfAViewersRunSaysUpToDate() throws IOException {
        // No answer from the server.
        answer = ReleaseAnswer.failed();
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.VIEWER));
        // A newer version whose download fails.
        answer = offer(101);
        downloadResult = ApkDownload.Result.FAILED;
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.VIEWER));
        // A newer version whose file is not what was offered.
        downloadResult = ApkDownload.Result.VERIFIED;
        fileCode = 102;
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.VIEWER));
        // A newer version the installer does not take.
        fileCode = 101;
        commits = false;
        assertEquals(Updater.End.NOTHING_MORE, updater().run(Trigger.VIEWER));
        // A newer version handed to the installer.
        commits = true;
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.VIEWER));
    }

    @Test
    public void aBuildWithNoUpdaterAsksNothingAndNeverSaysUpToDate() {
        // The entry answers before it touches the context, the folder or the receiver.
        assertEquals(Updater.End.NOTHING_MORE, Updater.run(null, UpdateConfig.of(""), null, Trigger.VIEWER, null));
    }

    // One run at a time

    @Test
    public void aSecondRunWhileOneRunsIsRefused() {
        List<Updater.End> inner = new ArrayList<>();
        Updater.End outer = Updater.exclusively(Trigger.DAILY, () -> {
            inner.add(Updater.exclusively(Trigger.VIEWER, () -> Updater.End.INSTALL_STARTED, log::add));
            return Updater.End.NOTHING_MORE;
        }, log::add);
        assertEquals(Updater.End.NOTHING_MORE, outer);
        assertEquals(Arrays.asList(Updater.End.REFUSED), inner);
        assertLog("run: viewer refused, another run is under way");
        // Free again afterwards.
        assertEquals(Updater.End.AGAIN_IN_AN_HOUR,
                Updater.exclusively(Trigger.RETRY, () -> Updater.End.AGAIN_IN_AN_HOUR, log::add));
    }

    @Test
    public void anErrorEndsTheRunNotTheCaller() {
        assertEquals(Updater.End.NOTHING_MORE, Updater.exclusively(Trigger.BOOT, () -> {
            throw new IllegalStateException("boom");
        }, log::add));
        assertLog("run: boot ended early by an error");
        assertEquals(Updater.End.NOTHING_MORE,
                Updater.exclusively(Trigger.BOOT, () -> Updater.End.NOTHING_MORE, log::add));
    }

    // The installer's status

    private static InstallerStatus status(InstallerOutcome outcome, int number, String message) {
        return new InstallerStatus(outcome, 7, number, message, null);
    }

    @Test
    public void doneDeletesTheFileAndItsRecord() throws IOException {
        storedFile(101, SHA);
        assertEquals(AfterInstall.DONE, updater().status(status(InstallerOutcome.SUCCESS,
                PackageInstaller.STATUS_SUCCESS, null), Trigger.DAILY, 101));
        assertNoFile();
        assertCalls();
        assertLog("install: done");
    }

    @Test
    public void theViewersAttemptOpensTheConfirmation() throws IOException {
        storedFile(101, SHA);
        assertEquals(AfterInstall.SHOW_CONFIRMATION, updater().status(status(InstallerOutcome.NEEDS_CONFIRMATION,
                PackageInstaller.STATUS_PENDING_USER_ACTION, null), Trigger.VIEWER, 101));
        assertCalls("confirmation");
        assertTrue(store.read().holds(release(101, SHA)));
        assertLog("install: needs the viewer");
    }

    @Test
    public void aConfirmationThatDoesNotOpenAbandonsTheSession() throws IOException {
        storedFile(101, SHA);
        confirmationOpens = false;
        updater().status(status(InstallerOutcome.NEEDS_CONFIRMATION, PackageInstaller.STATUS_PENDING_USER_ACTION,
                null), Trigger.VIEWER, 101);
        assertCalls("confirmation", "abandon 7");
        assertTrue(store.read().holds(release(101, SHA)));
        assertLog("install: needs the viewer", "install: failed (-1 the confirmation did not open)");
    }

    @Test
    public void aConfirmationOutsideTheViewersRunIsLeftToTheViewer() throws IOException {
        for (Trigger trigger : new Trigger[]{Trigger.BOOT, Trigger.DAILY, Trigger.RETRY}) {
            calls.clear();
            log.clear();
            store.clearWaiting();
            storedFile(101, SHA);
            assertEquals(AfterInstall.LEAVE_TO_VIEWER, updater().status(status(InstallerOutcome.NEEDS_CONFIRMATION,
                    PackageInstaller.STATUS_PENDING_USER_ACTION, null), trigger, 101));
            assertCalls("abandon 7");
            assertEquals(101, store.read().waitingCode());
            assertTrue(store.read().holds(release(101, SHA)));
            assertLog("install: needs the viewer", "waiting: for the viewer, version 101");
        }
    }

    @Test
    public void aFailureKeepsTheFileAndNamesAndroidsStatus() throws IOException {
        for (Trigger trigger : Trigger.values()) {
            calls.clear();
            log.clear();
            storedFile(101, SHA);
            assertEquals(AfterInstall.KEEP_FILE, updater().status(status(InstallerOutcome.FAILED,
                    PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected permissions"), trigger, 101));
            assertCalls();
            assertTrue(store.read().holds(release(101, SHA)));
            assertLog("install: failed (3 User rejected permissions)");
        }
        log.clear();
        updater().status(status(InstallerOutcome.FAILED, PackageInstaller.STATUS_FAILURE, null), Trigger.DAILY, 101);
        assertLog("install: failed (1 no message)");
    }

    // The status intent's extras

    @Test
    public void theTriggerIsReadBackByName() {
        for (Trigger trigger : Trigger.values()) assertEquals(trigger, Updater.trigger(trigger.name()));
        assertNull(Updater.trigger(null));
        assertNull(Updater.trigger("viewer"));
        assertNull(Updater.trigger(""));
    }

    // --- The last look before the file is handed over ---------------------------------------------------------------

    @Test
    public void aSilentInstallIsWithdrawnWhenHomeCameToTheFrontWhileTheFileWasWritten() {
        answer = offer(101);
        screenWhileWriting = Screen.HOME_IN_FRONT;   // the viewer came back to Home in that moment
        assertEquals(Updater.End.AGAIN_IN_AN_HOUR, updater().run(Trigger.RETRY));
        assertTrue(log.contains("waiting: Home came to the front before the install, again in an hour"));
        assertFalse(log.contains("install: started"));
        assertTrue("the file stays for the next try", store.apk().isFile());
    }

    @Test
    public void theViewersOwnInstallIsNotWithdrawnByHomeInFront() {
        answer = offer(101);
        screen = Screen.HOME_IN_FRONT;
        screenWhileWriting = Screen.HOME_IN_FRONT;
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.VIEWER));
    }

    @Test
    public void theHostIsToldJustBeforeAnInstallTheViewerAskedForAndOnlyThen() {
        answer = offer(101);
        screen = Screen.HOME_IN_FRONT;
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.VIEWER));
        assertTrue("told once the file is with the installer's session, before it is handed over",
                calls.indexOf("install VIEWER 101") >= 0
                        && calls.indexOf("install VIEWER 101") < calls.indexOf("before the viewer's install"));

        calls.clear();
        store.apk().delete();
        screen = Screen.HOME_NOT_IN_FRONT;
        assertEquals(Updater.End.INSTALL_STARTED, updater().run(Trigger.DAILY));
        assertFalse("a silent install tells no one", calls.contains("before the viewer's install"));
    }
}

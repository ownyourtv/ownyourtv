package com.ownyourtv.update;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * The update process's side of the launcher's own updates (the ad server contract, section 8): the
 * module's entry. The host runs it from a job and a receiver in a process of
 * their own; this class holds no job or receiver, only what they call. All the decisions are {@link UpdateRules}'s.
 *
 * <ul>
 *   <li><b>A run</b> ({@link #run}): removes what an interrupted run left, asks 8.1, sends one usage report whatever
 *       the answer was ({@link Usage}; it changes nothing of the run), and does what the rules decide at each step:
 *       deletes, downloads, checks the file's own version code, installs or not, sets or clears the "waiting for the
 *       viewer" note. Its {@link End} tells the host what is left for it. Blocking: the host gives it a worker thread.
 *       Never two runs at once in the process: a second is refused at once, and says so.</li>
 *   <li><b>The installer's status</b> ({@link #installerStatus}): the host's receiver hands over the intent sent to
 *       the status {@code IntentSender}. The attempt's trigger and offered code travel in it as extras of the explicit
 *       intent this class makes; {@link UpdateRules#afterInstall} decides. After a self-update this arrives in the new
 *       version's process.</li>
 * </ul>
 *
 * <p>Every line of the log is written here, and {@link Usage}'s there, under {@value #LOG_TAG}: what started a run and
 * how each step ended, in plain words. Never an address, never a class name, nothing that names the TV.
 */
public final class Updater {
    /** The log tag of every line about the launcher's updates. */
    public static final String LOG_TAG = "oytv-update";
    static final String EXTRA_TRIGGER = "oytv_update_trigger";
    static final String EXTRA_CODE = "oytv_update_code";

    /** How a run ended, for the host. */
    public enum End {
        /** Nothing more: a failure (the next daily run tries again), or a build with no updater. */
        NOTHING_MORE,
        /**
         * Nothing more either, and the one ending that says the launcher is up to date: the server answered, and offers
         * nothing above the installed version. Never after a call that failed. The host treats it as
         * {@link #NOTHING_MORE} in everything but what it tells a viewer who asked.
         */
        UP_TO_DATE,
        /** Home was in front: the host asks again in an hour, or sooner once Home has left the screen. */
        AGAIN_IN_AN_HOUR,
        /** The update waits for the viewer's "Update now"; the note is set. */
        WAITS_FOR_VIEWER,
        /** The file was handed to the installer: its status follows ({@link #installerStatus}). */
        INSTALL_STARTED,
        /** Another run was under way in this process: this one did nothing. */
        REFUSED
    }

    /** The release call: {@link ReleaseApi#ask}. */
    @FunctionalInterface
    interface Asker {
        ReleaseAnswer ask(String app, long installedCode, int sdk);
    }

    /** The file's download into the store: {@link ApkDownload#fetch}. */
    @FunctionalInterface
    interface Downloader {
        ApkDownload.Result fetch(Release release, UpdateStore store);
    }

    /** Hands the file to the installer for an attempt started by {@code trigger}, for the offered {@code code}. */
    @FunctionalInterface
    interface Installer {
        SessionInstaller.Commit install(File apk, UpdateRules.Trigger trigger, long code, BooleanSupplier stillWanted);
    }

    /** One run at a time in the process. */
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    /** Guards the store's writes: a run's and the installer's status, which may arrive on another thread. */
    private static final Object STORE = new Object();

    private final UpdateStore store;
    private final String app;
    private final long installedCode;
    private final int sdk;
    private final Asker asker;
    private final Runnable usageReport;
    private final Downloader downloader;
    private final ToLongFunction<File> fileCode;
    private final Supplier<UpdateRules.Screen> screen;
    private final Supplier<UpdateRules.UnknownApps> unknownApps;
    private final Installer installer;
    private final IntConsumer abandon;
    private final Predicate<Intent> startConfirmation;
    private final Runnable beforeViewerInstall;
    private final Consumer<String> log;

    /**
     * @param usageReport         sends one usage report ({@link Usage#report}); never throws
     * @param fileCode            the version code read from a file, or {@link UpdateState#NONE}
     * @param startConfirmation   starts Android's confirmation; false when it could not be started
     * @param beforeViewerInstall run once the file of an install the viewer asked for is written, just before it is
     *                            handed to Android: the host's moment to bring its Home to the front, so that it is
     *                            Home that Android starts again after the replacement
     */
    Updater(UpdateStore store, String app, long installedCode, int sdk, Asker asker, Runnable usageReport,
            Downloader downloader, ToLongFunction<File> fileCode, Supplier<UpdateRules.Screen> screen,
            Supplier<UpdateRules.UnknownApps> unknownApps, Installer installer, IntConsumer abandon,
            Predicate<Intent> startConfirmation, Runnable beforeViewerInstall, Consumer<String> log) {
        this.store = store;
        this.app = app;
        this.installedCode = installedCode;
        this.sdk = sdk;
        this.asker = asker;
        this.usageReport = usageReport;
        this.downloader = downloader;
        this.fileCode = fileCode;
        this.screen = screen;
        this.unknownApps = unknownApps;
        this.installer = installer;
        this.abandon = abandon;
        this.startConfirmation = startConfirmation;
        this.beforeViewerInstall = beforeViewerInstall;
        this.log = log;
    }

    /**
     * A run started by {@code trigger}. Blocking (two requests of at most a few seconds, and sometimes a download):
     * never on the main thread. With no updater in the build it does nothing. Never throws.
     *
     * @param dir            the store's folder (the host's {@code getNoBackupFilesDir()/oytv-update})
     * @param statusReceiver the host's receiver for the installer's status, in the update process; it hands each
     *                       intent to {@link #installerStatus}
     */
    public static End run(Context context, UpdateConfig config, File dir, UpdateRules.Trigger trigger,
                          ComponentName statusReceiver) {
        return run(context, config, dir, trigger, statusReceiver, () -> { });
    }

    /**
     * {@link #run(Context, UpdateConfig, File, UpdateRules.Trigger, ComponentName)}, with the host's moment before an
     * install the viewer asked for.
     *
     * @param beforeViewerInstall run on the run's thread once the file is written, just before it is handed to
     *                            Android, only for {@link UpdateRules.Trigger#VIEWER}; it may take a moment
     */
    public static End run(Context context, UpdateConfig config, File dir, UpdateRules.Trigger trigger,
                          ComponentName statusReceiver, Runnable beforeViewerInstall) {
        if (!config.enabled()) return End.NOTHING_MORE;
        Context app = context.getApplicationContext();
        return exclusively(trigger,
                () -> production(app, config, dir, statusReceiver, beforeViewerInstall).run(trigger), Updater::log);
    }

    /**
     * Runs {@code body} unless another run is under way in the process, which refuses it at once; an error inside it
     * ends the run, never the caller.
     */
    static End exclusively(UpdateRules.Trigger trigger, Supplier<End> body, Consumer<String> log) {
        if (!RUNNING.compareAndSet(false, true)) {
            log.accept("run: " + name(trigger) + " refused, another run is under way");
            return End.REFUSED;
        }
        try {
            return body.get();
        } catch (RuntimeException unexpected) {
            log.accept("run: " + name(trigger) + " ended early by an error");
            return End.NOTHING_MORE;
        } finally {
            RUNNING.set(false);
        }
    }

    /**
     * The installer's status, from the host's receiver: does what {@link UpdateRules#afterInstall} decides. A few small
     * writes and calls to Android; it may run on the receiver's thread. Never throws.
     *
     * @return the trigger of the attempt the status belongs to; null when the intent is not one of this module's
     */
    public static UpdateRules.Trigger installerStatus(Context context, File dir, Intent intent) {
        Context app = context.getApplicationContext();
        if (!isInstallerStatus(app, intent)) return null;
        UpdateRules.Trigger trigger = null;
        try {
            trigger = trigger(intent.getStringExtra(EXTRA_TRIGGER));
            if (trigger == null) return null;
            production(app, UpdateConfig.of(""), dir, null, () -> { })
                    .status(InstallerStatus.read(intent), trigger, intent.getLongExtra(EXTRA_CODE, UpdateState.NONE));
        } catch (RuntimeException unexpected) {
            log("install: status not handled, an error");
        }
        return trigger;
    }

    /** True for the intent this module's attempts have their status sent with. */
    public static boolean isInstallerStatus(Context context, Intent intent) {
        return intent != null && statusAction(context).equals(intent.getAction());
    }

    /** One run, by the rules. Never runs twice at once: the static entry makes sure. */
    End run(UpdateRules.Trigger trigger) {
        log.accept("run: " + name(trigger));
        synchronized (STORE) {
            store.removeLeftovers();
        }
        ReleaseAnswer answer = asker.ask(app, installedCode, sdk);
        log.accept("asked: " + asked(answer));
        // Before anything is done with the answer: an install would end this process.
        usageReport.run();
        switch (UpdateRules.plan(installedCode, answer, store.read())) {
            case TRY_LATER:
                return End.NOTHING_MORE;
            case NOTHING_TO_INSTALL:
                synchronized (STORE) {
                    deleteFile();
                    clearWaiting();
                }
                return End.UP_TO_DATE;
            case DOWNLOAD:
                if (!download(answer.release())) return End.NOTHING_MORE;
                break;
            case USE_STORED_FILE:
            default:
                break;
        }
        return install(answer.release(), trigger);
    }

    /** Deletes the file there was, downloads the offered one and records it; false when the run ends here. */
    private boolean download(Release release) {
        synchronized (STORE) {
            if (!deleteFile()) return false;
        }
        ApkDownload.Result result = downloader.fetch(release, store);
        log.accept("download: " + downloaded(result));
        if (result != ApkDownload.Result.VERIFIED) return false;
        synchronized (STORE) {
            try {
                store.recordFile(release);
            } catch (IOException notRecorded) {
                // The file is the stated one and is used in this run all the same; without its record, the next
                // run downloads it again.
            }
        }
        return true;
    }

    /** Step 2 for the verified file of {@code offer}. */
    private End install(Release offer, UpdateRules.Trigger trigger) {
        File apk = store.apk();
        long code = fileCode.applyAsLong(apk);
        UpdateRules.Install decision = UpdateRules.install(code, offer, trigger, screen.get(), unknownApps.get(),
                sdk);
        switch (decision) {
            case DELETE_WRONG_FILE:
                log.accept("file: version " + (code == UpdateState.NONE ? "unknown" : String.valueOf(code))
                        + ", not the offered " + offer.code() + "; deleted");
                synchronized (STORE) {
                    deleteFile();
                }
                return End.NOTHING_MORE;
            case AGAIN_IN_AN_HOUR:
                log.accept("waiting: Home is in front, again in an hour");
                return End.AGAIN_IN_AN_HOUR;
            case LEAVE_TO_VIEWER:
                return leaveToViewer(offer.code()) ? End.WAITS_FOR_VIEWER : End.NOTHING_MORE;
            case NOW_SILENTLY:
            case NOW_WITH_CONFIRMATION:
            default: {
                // A silent install is right only while Home is not in front. Writing the file into the session takes a
                // moment, so that is looked at once more just before the file is handed over: a viewer who came back
                // to Home meanwhile sees nothing replaced, and the file waits as if the run had found Home in front.
                // An install the viewer asked for goes through with the launcher in front: the host is told just before
                // the file is handed over, so that Home is what is in front when the launcher is replaced.
                boolean silent = decision == UpdateRules.Install.NOW_SILENTLY;
                SessionInstaller.Commit commit = installer.install(apk, trigger, offer.code(), () -> {
                    if (silent) return screen.get() == UpdateRules.Screen.HOME_NOT_IN_FRONT;
                    if (trigger == UpdateRules.Trigger.VIEWER) beforeViewerInstall.run();
                    return true;
                });
                if (commit.committed()) {
                    log.accept("install: started");
                    return End.INSTALL_STARTED;
                }
                if (commit.withdrawn()) {
                    log.accept("waiting: Home came to the front before the install, again in an hour");
                    return End.AGAIN_IN_AN_HOUR;
                }
                // KEEP_FILE: the file stays for the next daily run.
                log.accept("install: failed (" + PackageInstaller.STATUS_FAILURE + " "
                        + commit.failure() + ")");
                return End.NOTHING_MORE;
            }
        }
    }

    /** The installer's status for an attempt started by {@code trigger}, for the offered {@code code}. */
    UpdateRules.AfterInstall status(InstallerStatus status, UpdateRules.Trigger trigger, long code) {
        UpdateRules.AfterInstall after = UpdateRules.afterInstall(status.outcome(), trigger);
        switch (after) {
            case DONE:
                log.accept("install: done");
                synchronized (STORE) {
                    deleteFile();
                }
                break;
            case SHOW_CONFIRMATION:
                log.accept("install: needs the viewer");
                if (!startConfirmation.test(status.confirmation())) {
                    log.accept("install: failed (" + status.status() + " the confirmation did not open)");
                    abandon.accept(status.session());
                }
                break;
            case LEAVE_TO_VIEWER:
                log.accept("install: needs the viewer");
                abandon.accept(status.session());
                leaveToViewer(code);
                break;
            case KEEP_FILE:
            default:
                log.accept("install: failed (" + status.status() + " "
                        + (status.message() == null ? "no message" : status.message()) + ")");
                break;
        }
        return after;
    }

    /** Sets the note for {@code code}; false when it could not be written. */
    private boolean leaveToViewer(long code) {
        synchronized (STORE) {
            try {
                store.setWaiting(code);
            } catch (IOException | IllegalArgumentException notWritten) {
                return false;
            }
        }
        log.accept("waiting: for the viewer, version " + code);
        return true;
    }

    /** Deletes the file and its record; false when something is still there. Inside STORE. */
    private boolean deleteFile() {
        try {
            store.deleteFile();
            return true;
        } catch (IOException notDeleted) {
            return false;
        }
    }

    /** Clears the note; a failure leaves a note that no longer counts once its version is not offered. Inside STORE. */
    private void clearWaiting() {
        try {
            store.clearWaiting();
        } catch (IOException notWritten) {
            // Offered again at most: "Update now" then asks 8.1 and finds nothing to install.
        }
    }

    static String name(UpdateRules.Trigger trigger) {
        switch (trigger) {
            case BOOT:
                return "boot";
            case DAILY:
                return "daily";
            case RETRY:
                return "retry";
            case VIEWER:
            default:
                return "viewer";
        }
    }

    /** The trigger named {@code name} ({@link Enum#name()}), or null. */
    static UpdateRules.Trigger trigger(String name) {
        if (name == null) return null;
        for (UpdateRules.Trigger trigger : UpdateRules.Trigger.values()) {
            if (trigger.name().equals(name)) return trigger;
        }
        return null;
    }

    static String asked(ReleaseAnswer answer) {
        switch (answer.kind()) {
            case NOTHING:
                return "nothing";
            case OFFER:
                return answer.release().code() + " offered";
            case FAILED:
            default:
                return "no answer";
        }
    }

    static String downloaded(ApkDownload.Result result) {
        switch (result) {
            case VERIFIED:
                return "done";
            case TOO_LARGE:
                return "too large";
            case WRONG_HASH:
                return "wrong hash";
            case FAILED:
            default:
                return "failed";
        }
    }

    private static void log(String line) {
        Log.i(LOG_TAG, line);
    }

    private static String statusAction(Context context) {
        return context.getPackageName() + ".oytv.UPDATE_STATUS";
    }

    /** The production collaborators, on the application context. */
    private static Updater production(Context app, UpdateConfig config, File dir, ComponentName statusReceiver,
                                      Runnable beforeViewerInstall) {
        SessionInstaller sessions = new SessionInstaller(app);
        ReleaseApi api = new ReleaseApi(config);
        ApkDownload download = new ApkDownload(config);
        return new Updater(new UpdateStore(dir), app.getPackageName(), AndroidFacts.installedCode(app),
                Build.VERSION.SDK_INT, api::ask, () -> Usage.report(app, config, dir), download::fetch,
                apk -> ApkCheck.versionCode(app, apk), () -> AndroidFacts.screen(app),
                () -> AndroidFacts.unknownApps(app),
                (apk, trigger, code, stillWanted) -> sessions.install(apk,
                        session -> statusSender(app, statusReceiver, session, trigger, code), stillWanted),
                sessions::abandon, confirmation -> startConfirmation(app, confirmation), beforeViewerInstall,
                Updater::log);
    }

    /**
     * The status {@code IntentSender} for one session: an explicit broadcast to the host's receiver, carrying the
     * attempt's trigger and offered code. Mutable on Android 12 and newer, as the installer fills in its extras.
     */
    private static IntentSender statusSender(Context app, ComponentName receiver, int session,
                                             UpdateRules.Trigger trigger, long code) {
        Intent intent = new Intent(statusAction(app))
                .setComponent(receiver)
                .putExtra(EXTRA_TRIGGER, trigger.name())
                .putExtra(EXTRA_CODE, code);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(app, session, intent, flags).getIntentSender();
    }

    /**
     * Starts Android's confirmation in a task of its own. Android allows it only while one of the launcher's windows
     * is on screen (the dialog over Home or the Launcher settings page that asked for this attempt).
     */
    private static boolean startConfirmation(Context app, Intent confirmation) {
        if (confirmation == null) return false;
        try {
            app.startActivity(new Intent(confirmation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }
}

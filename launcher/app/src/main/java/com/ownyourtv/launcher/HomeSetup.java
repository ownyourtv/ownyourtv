package com.ownyourtv.launcher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import com.gathin.tvhome.HomeKeyService;
import com.gathin.tvhome.InputKeyService;
import com.gathin.tvhome.MainActivity;
import com.ownyourtv.sdk.SponsoredScreensaver;
import com.ownyourtv.setup.AdbKey;
import com.ownyourtv.setup.CleanupModels;
import com.ownyourtv.setup.CleanupRun;
import com.ownyourtv.setup.CleanupState;
import com.ownyourtv.setup.CleanupStore;
import com.ownyourtv.setup.DadbShell;
import com.ownyourtv.setup.HomeSetupRules;
import com.ownyourtv.setup.HomeSetupRun;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.HomeSetupSteps;
import com.ownyourtv.setup.HomeSetupStore;
import com.ownyourtv.setup.Shell;
import com.ownyourtv.setup.TvFacts;
import com.ownyourtv.setup.TvFactsReader;
import com.ownyourtv.update.AndroidFacts;
import com.ownyourtv.update.UpdateRules;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * "Set up as Home" in the launcher (D.b step 2): the one owner of the {@code setup} module in the app. It owns the
 * record's store and the key (touched only on its one worker thread, {@code oytv-setup}; the main thread works from
 * copies the worker hands it), the connection to the TV's own ADB, and the dialog's state machine
 * ({@link HomeSetupSteps}) for as long as a dialog session lasts, carrying out every {@link HomeSetupSteps.Effect}.
 * {@link HomeSetupActivity} is a view only: it attaches, draws the current {@link HomeSetupPage.Page}, and hands its
 * presses and window focus here.
 *
 * <p><b>The session outlives a dialog instance.</b> Our dialogs live in Home's task, and Home is singleTask with
 * clearTaskOnLaunch: the run's own Home starts and the Home key destroy the dialog. A dialog instance that finds no
 * session makes one, from the record when it has something to show, otherwise a fresh start. Attaching and detaching
 * are per instance: a new instance closes the one before it, wherever it is (on a TV where OwnYourTV was opened as an
 * app, the run's Home start makes a new Home in a task of its own and only stops the old dialog), so there is one live
 * dialog; the old one's later callbacks are ignored.
 *
 * <p><b>Home is reserved while a run checks it.</b> Before the run's start check and its last check (and before a
 * put-back's checks) the worker asks the main thread for the reservation and waits until it is confirmed; the main
 * thread confirms only when no page of ours is on its way ({@link Pages#onItsWay}). While a run is in flight no page
 * of ours opens by itself ({@link #due}); Setup's own dialog comes back only at a safe point: when the start check
 * has answered, and at the run's result, and only over a Home in front ({@link Pages#openOverHome}). A safe point
 * reached while the dialog is out of sight (stopped) opens it at once; one reached while it is only paused (cleared,
 * not yet stopped or destroyed) is kept pending, and the dialog opens when that instance is stopped or lets go, unless
 * a reservation was taken meanwhile.
 *
 * <p><b>Late answers.</b> Every answer from the worker carries its session and operation numbers and is dropped when
 * either is no longer current; a connection that answers after its attempt was given up is closed. Giving an attempt
 * up always moves the state machine in the same main-thread turn. {@code FINISH} closes the connection, stops the port
 * watch and every timer, drops the session and lets go of the dialog, in that order. An operation over the open
 * connection that ends in a failure of the connection closes it in the same answer, so the next one makes a new
 * connection (the port probed first, then Debugging and Allow when needed) instead of reusing a dead one.
 *
 * <p><b>The clean-up</b> (D.b step 3) is part of the same session: its offer comes after a takeover's "done" on a TV
 * whose model is tagged ({@link #models}), its run is a run like the others (the reservation covers its Home check),
 * and its record ({@code cleanup.json}) has a main-thread copy as {@code state.json} has. The remote's app buttons of
 * a tagged model reach upstream's {@code Config} through {@link #appKeys}.
 *
 * <p>Its worker, clock, main thread, TV and pages are handed in, so it is tested without a TV ({@code HomeSetupTest}).
 * Main thread only, except where a method says otherwise. Log tag {@value #LOG_TAG}: outcomes only, never a key, a
 * command's output, a file path or an exception's class name.
 */
public final class HomeSetup {
    static final String LOG_TAG = HomeSetupRun.LOG_TAG;
    /** The record's and the key's folder, under getNoBackupFilesDir(): not in a backup. */
    static final String DIR = "oytv-setup";
    static final int CONNECT_TIMEOUT_MS = 2_000;
    /** The compile prints nothing until it ends. */
    static final int READ_TIMEOUT_MS = 120_000;
    /** The port watch on Debugging, about once a second. */
    static final long PORT_WATCH_MS = 1_000;
    /** The app still alive this long after the restart was asked for: the TV did not restart. */
    static final long RESTART_LIMIT_MS = 60_000;
    /** The proof of debugging off is tried for up to 5 s (ADB may listen a moment after the command). */
    static final int PROOF_TRIES = 10;
    static final long PROOF_PAUSE_MS = 500;
    /** While a page of ours is on its way, the reservation is looked at again this often. */
    static final long CONFIRM_RETRY_MS = 100;
    /** The worker waits at most this long for the reservation (a page on its way counts for at most 5 s). */
    static final long RESERVE_LIMIT_MS = HomeDialogRules.STARTING_MS + 1_000;

    /** The main thread's queue. */
    interface Main {
        void post(Runnable task);

        void postDelayed(Runnable task, long ms);

        void remove(Runnable task);
    }

    /** The dialog instance ({@link HomeSetupActivity}). */
    interface Dialog {
        void show(HomeSetupPage.Page page);

        /** The session ended: the dialog finishes. */
        void close();

        /** "Open Settings": the TV's Settings, as Home opens them. */
        void openSettings();
    }

    /** OwnYourTV's dialogs and pages over Home ({@link HomeDialogs}). */
    interface Pages {
        /** True while a page of ours was asked to open and is not created yet. */
        boolean onItsWay();

        /** Opens the dialog over the Home in front; false when no Home of ours is in front. */
        boolean openOverHome();

        /** The viewer closed the dialog: Home does not open it by itself again in this process. */
        void left();
    }

    /** One connection to the TV's ADB. {@link #cancel()} from any thread ends a blocked open at once. */
    interface Connection {
        void open() throws IOException;

        void cancel();

        Shell shell();
    }

    /**
     * The TV and the files: everything blocking runs on the worker; {@link #connection()}, {@link #bootCount()},
     * {@link #homePackage()}, {@link #missing()} and the first {@link #record()} of the process are cheap and also run
     * on the main thread.
     */
    interface Tv {
        /** The record from the disk; never throws. */
        HomeSetupState record();

        HomeSetupState keyProved(long at) throws IOException;

        HomeSetupState seen() throws IOException;

        HomeSetupState rememberCannot() throws IOException;

        /** Makes the key when there is none. */
        void ensureKey() throws IOException;

        /** Deletes the key; true when it is gone. */
        boolean deleteKey();

        /** A new connection, not opened yet. */
        Connection connection();

        /** A plain connection to the port, with no ADB handshake. */
        HomeSetupRules.Port probe();

        /** {@code adb_enabled} reads 0. */
        boolean debuggingSettingOff();

        /** {@code Settings.Global.BOOT_COUNT}, or {@link HomeSetupState#NONE}. */
        long bootCount();

        /** The package that answers Home now ({@code android} for the chooser), or null. */
        String homePackage();

        /** Which of the three permissions the setup gives OwnYourTV does not have now, asked of Android itself. */
        Set<HomeSetupPage.Missing> missing();

        void pause(long ms) throws InterruptedException;

        TvFacts read(Shell shell) throws IOException;

        HomeSetupRun.Outcome takeOver(Shell shell, HomeSetupRules.Go go, TvFacts facts, long bootCount,
                                      HomeSetupRun.Listener listener);

        HomeSetupRun.Outcome putBack(Shell shell, HomeSetupRun.Listener listener);

        HomeSetupRun.Outcome recover(Shell shell, long bootCount, HomeSetupRun.Listener listener);

        HomeSetupRun.Outcome restart(Shell shell);

        HomeSetupRun.Outcome switchDebuggingOff(Shell shell);

        HomeSetupRun.Outcome discardUnreadable(Shell shell, TvFacts facts);

        /** The clean-up's record from the disk; never throws. Cheap: also on the main thread. */
        CleanupState cleanup();

        /** This TV's tagged model ({@code Build.DEVICE} and {@code Build.MODEL}), or null. Cheap. */
        CleanupModels.Model model();

        /** "Keep everything": the clean-up's record says "kept". */
        CleanupState keepEverything() throws IOException;

        HomeSetupRun.Outcome cleanUp(Shell shell, List<String> groups, HomeSetupRun.Listener listener);

        /**
         * Gives the TV's screensaver choice and start delay back when OwnYourTV had taken them over
         * ({@link SponsoredScreensaver#giveBack}): at the start of every put-back, before Home is handed back. Main
         * thread; cheap.
         */
        void screensaverBack();
    }

    /** What a connection attempt is for. */
    private enum Phase {
        /** CONNECT: the first connection; the TV may ask. */
        FIRST,
        /** PROVE_KEY: the second connection, proved only if the TV does not ask. */
        PROVE,
        /** RECOVER or RESTART_TV with no connection open: with the remembered key; the TV may ask. */
        REMEMBERED,
        /** Debugging off with no connection open: only if the TV does not ask; otherwise straight to the proof. */
        QUIET
    }

    /** How an attempt's open ended, on the worker. */
    private enum Opened {
        OPEN,
        PORT_CLOSED,
        FAILED
    }

    private enum Run {
        TAKEOVER,
        PUT_BACK,
        RECOVER,
        CLEANUP
    }

    /** The asset's models, read once per process; null until the first read. */
    private static CleanupModels models;

    @SuppressLint("StaticFieldLeak")   // the application context only
    private static HomeSetup instance;

    private final Tv tv;
    private final Executor worker;
    private final Main main;
    private final LongSupplier clock;
    private final Pages pages;
    private final Consumer<String> log;
    private final String ours;
    private final String oursHome;

    // ---- Main thread only ----
    /** The main thread's copy of the record; null until the first read of the process. */
    private HomeSetupState record;
    /** The main thread's copy of the clean-up's record; null until the first read of the process. */
    private CleanupState cleanupRecord;
    /** A run (takeover, put-back, recovery) is in flight. */
    private boolean running;
    /** A run's check holds Home. */
    private boolean reserved;
    /** OwnYourTV was the TV's Home when {@link #due} last asked. */
    private boolean oursIsHome;
    /**
     * A safe point was reached while the dialog instance was paused and still attached (cleared by a check, not yet
     * destroyed): it opens again when that instance lets go, unless a reservation was taken meanwhile.
     */
    private boolean safePending;
    /** The session's state machine; null when there is no session. */
    private HomeSetupSteps steps;
    private int session;
    private int op;
    private HomeSetupSteps.Start requested = HomeSetupSteps.Start.OFFER;
    private Dialog dialog;
    private boolean focused;
    private boolean inFront;
    /** The current dialog instance is in sight: false once it was stopped, true again when it is resumed. */
    private boolean inSight;
    /** The open connection, or null. */
    private Connection connection;
    /** The attempt being made, or null; its watch, its phase, whether it was started, and what follows it. */
    private Connection attempt;
    private AllowWatch watch;
    private Phase phase;
    private boolean launched;
    private HomeSetupSteps.Effect then;
    private Runnable watchCheck;
    private HomeSetupPage.Work work;
    private HomeSetupRun.Stage stage;
    private TvFacts facts;
    private HomeSetupRules.Go go;
    private int portWatch;
    private final List<Runnable> timers = new ArrayList<>();

    HomeSetup(Tv tv, Executor worker, Main main, LongSupplier clock, Pages pages, Consumer<String> log, String ours,
              String oursHome) {
        this.tv = tv;
        this.worker = worker;
        this.main = main;
        this.clock = clock;
        this.pages = pages;
        this.log = log;
        this.ours = ours;
        this.oursHome = oursHome;
    }

    /** The process's one HomeSetup. Main thread. */
    public static synchronized HomeSetup get(Context context) {
        if (instance == null) {
            Context app = context.getApplicationContext();
            String ours = app.getPackageName();
            String oursHome = ours + "/" + MainActivity.class.getName();
            Executor worker = Executors.newSingleThreadExecutor(runnable -> new Thread(() -> {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                runnable.run();
            }, "oytv-setup"));
            instance = new HomeSetup(new AndroidTv(app, ours, oursHome), worker,
                    new HandlerMain(new Handler(Looper.getMainLooper())), SystemClock::elapsedRealtime,
                    new PromptPages(), line -> Log.i(LOG_TAG, line), ours, oursHome);
        }
        return instance;
    }

    /** The record's and the key's folder. */
    static File dir(Context context) {
        return new File(context.getNoBackupFilesDir(), DIR);
    }

    /** The record's store. This class's worker is its one writer; everything else only reads. */
    static HomeSetupStore store(Context context) {
        return new HomeSetupStore(dir(context));
    }

    /** {@code Settings.Global.BOOT_COUNT}, or {@link HomeSetupState#NONE}. */
    static long bootCount(Context context) {
        int count = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        return count < 0 ? HomeSetupState.NONE : count;
    }

    // ---- Home and the settings row ----

    /** Whether Home opens the dialog by itself now ({@link HomeSetupDue}); asked at every Home resume. */
    HomeSetupDue.Due due() {
        String home = tv.homePackage();
        oursIsHome = ours.equals(home);
        return HomeSetupDue.due(steps != null, running, record(), cleanupRecord(), tv.model(), ours, home);
    }

    /** Whether OwnYourTV was the TV's Home when {@link #due} was last asked: that answer, the TV is not asked again. */
    boolean oursIsHome() {
        return oursIsHome;
    }

    /**
     * Home came to the front, before {@link #due} is asked: an offer still on its first page is dropped once OwnYourTV
     * is Home. An install from a computer starts OwnYourTV before it makes it Home, so the offer opens and is then
     * needless. The viewer did not close it, so it may be offered again in this process if Home changes back.
     */
    void homeResumed() {
        if (steps == null || running || steps.step() != HomeSetupSteps.Step.INTRO || !ours.equals(tv.homePackage())) {
            return;
        }
        log.accept("dialog: not needed, OwnYourTV is Home");
        endSession();
    }

    /**
     * True while Setup holds Home (a dialog session, a run in flight, an unfinished run, or a result not yet seen):
     * MainActivity then makes neither the "open an app at start" jump (used up for that boot) nor the "on wake" one.
     */
    public boolean holdsHome() {
        return HomeSetupDue.holdsHome(steps != null, running, record(), cleanupRecord(), tv.model());
    }

    /**
     * Whether the setup may be opened by itself after the TV's restart ({@link SetupResumeJob}): nobody opened its
     * dialog in this process, also not to close it again, no run is in flight, and OwnYourTV is not the TV's Home (it
     * then comes up by itself).
     */
    boolean mayGoOnByItself() {
        return session == 0 && !running && !ours.equals(tv.homePackage());
    }

    /** True while a run is in flight: no page of ours opens by itself. */
    boolean runInFlight() {
        return running;
    }

    /** The Launcher settings row. */
    HomeSetupDue.Row row() {
        return HomeSetupDue.row(record(), cleanupRecord(), ours, tv.homePackage());
    }

    /** The settings row was pressed: a new session starts as asked (a session already there goes on as it is). */
    void request(boolean putBack) {
        if (steps == null) {
            requested = putBack ? HomeSetupSteps.Start.PUT_BACK_REQUEST : HomeSetupSteps.Start.OFFER;
        }
    }

    // ---- The dialog instance ----

    /** A dialog instance was created: it shows the session, which is made now if there is none. */
    void attach(Dialog instance) {
        Dialog before = dialog;
        if (before != null && before != instance && watch != null && launched) giveUp("the dialog was replaced");
        dialog = instance;
        focused = false;
        inFront = false;
        inSight = true;
        safePending = false;
        // One live dialog: the one before (stopped in another task, or being cleared) closes; its callbacks are ignored.
        if (before != null && before != instance) before.close();
        if (steps == null) {
            startSession();
        } else {
            render();
        }
    }

    /** A dialog instance was destroyed; only the current one lets go. */
    void detach(Dialog instance) {
        if (instance != dialog) return;
        if (watch != null && launched) giveUp("the dialog went away");
        dialog = null;
        focused = false;
        inFront = false;
        inSight = false;
        if (safePending && steps != null && !reserved) {
            // The safe point passed while this instance was on its way out: the dialog opens now.
            safePending = false;
            pages.openOverHome();
        }
    }

    /** The dialog's window gained or lost the focus. */
    void focus(Dialog instance, boolean has) {
        if (instance != dialog) return;
        focused = has;
        if (watch == null) return;
        long now = clock.getAsLong();
        watch.focus(has, now);
        if (!launched && watch.started()) launch();
        if (watch != null && watch.givesUp(now)) {
            giveUp("no answer");
            return;
        }
        scheduleWatchCheck();
    }

    /** The dialog was resumed or paused: the port watch runs only while it is in front. */
    void inFront(Dialog instance, boolean front) {
        if (instance != dialog) return;
        inFront = front;
        if (front) inSight = true;
        if (front && steps != null && steps.step() == HomeSetupSteps.Step.DEBUGGING) watchPort();
    }

    /** The dialog was stopped: an attempt waiting for the TV is given up, so it cannot hold the worker. */
    void outOfSight(Dialog instance) {
        if (instance != dialog) return;
        inFront = false;
        inSight = false;
        if (watch != null && launched) {
            watch.outOfSight();
            giveUp("the dialog went out of sight");
        }
        if (safePending && steps != null && !reserved) {
            // The safe point passed while it was paused; it was then stopped, not destroyed: the dialog opens now.
            safePending = false;
            pages.openOverHome();
        }
    }

    void press(Dialog instance, HomeSetupPage.Press press) {
        if (instance != dialog || steps == null) return;
        switch (press) {
            case NOT_NOW:
                carryOut(steps.onNotNow());
                break;
            case CONTINUE:
                carryOut(steps.onContinue());
                break;
            case BACK:
                carryOut(steps.onBack());
                break;
            case OPEN_SETTINGS:
                carryOut(steps.onOpenSettings());
                break;
            case TRY_AGAIN:
                carryOut(steps.onTryAgain());
                break;
            case CHECK_AGAIN:
                carryOut(steps.onCheckAgain());
                break;
            case CLOSE:
                carryOut(steps.onClose());
                break;
            case CONFIRM:
                carryOut(steps.onConfirm());
                break;
            case RESTART_NOW:
                carryOut(steps.onRestartNow());
                break;
            case KEEP_IT_ON:
                carryOut(steps.onKeepItOn());
                break;
            case SWITCH_IT_OFF:
                carryOut(steps.onSwitchItOff());
                break;
            case PUT_IT_BACK:
                carryOut(steps.onPutBackConfirmed());
                break;
            case KEEP_EVERYTHING:
                carryOut(steps.onKeepEverything());
                break;
            case SWITCH_THEM_OFF:
                carryOut(steps.onSwitchThemOff());
                break;
            default:
                break;
        }
    }

    /** A row of the clean-up's offer was pressed: its tick flips. */
    void toggle(Dialog instance, int row) {
        if (instance == dialog && steps != null) carryOut(steps.onToggle(row));
    }

    /** The Back key. */
    void back(Dialog instance) {
        if (instance == dialog && steps != null) carryOut(steps.onBack());
    }

    // ---- The session ----

    private void startSession() {
        HomeSetupState now = record();
        CleanupState cleaned = cleanupRecord();
        CleanupModels.Model model = tv.model();
        HomeSetupSteps made = now.readable()
                ? HomeSetupSteps.resume(now, running, tv.bootCount(), cleaned, model) : null;
        if (made == null) made = HomeSetupSteps.start(requested, !now.readable(), cleaned, model);
        requested = HomeSetupSteps.Start.OFFER;
        steps = made;
        session++;
        op++;
        work = made.step() == HomeSetupSteps.Step.WORKING ? HomeSetupPage.Work.FINISHING : null;
        stage = null;
        facts = null;
        go = null;
        log.accept("dialog: opened on " + made.step());
        carryOut(made.startEffects());
    }

    /** Carries out {@code effects} in their order, then draws the step. */
    private void carryOut(List<HomeSetupSteps.Effect> effects) {
        int current = session;
        for (HomeSetupSteps.Effect effect : effects) {
            if (steps == null || current != session) break;
            apply(effect);
        }
        render();
    }

    private void apply(HomeSetupSteps.Effect effect) {
        switch (effect) {
            case OPEN_SETTINGS:
                if (dialog != null) dialog.openSettings();
                break;
            case WATCH_PORT:
                watchPort();
                break;
            case CONNECT:
                attempt(Phase.FIRST, null);
                break;
            case CANCEL_ATTEMPT:
                cancelAttempt();
                break;
            case PROVE_KEY:
                // The first connection is closed; the second proves the key remembered.
                closeConnection();
                attempt(Phase.PROVE, null);
                break;
            case READ_AND_DECIDE:
                if (connection != null) {
                    readAndDecide();
                } else {
                    attempt(Phase.REMEMBERED, HomeSetupSteps.Effect.READ_AND_DECIDE);
                }
                break;
            case DISCARD_RECORD:
                discard();
                break;
            case REMEMBER_CANNOT:
                write("cannot", tv::rememberCannot);
                break;
            case RUN_TAKEOVER:
                run(Run.TAKEOVER);
                break;
            case RUN_PUT_BACK:
                run(Run.PUT_BACK);
                break;
            case RUN_CLEANUP:
                if (connection != null) {
                    run(Run.CLEANUP);
                } else {
                    attempt(Phase.REMEMBERED, HomeSetupSteps.Effect.RUN_CLEANUP);
                }
                break;
            case KEEP_EVERYTHING:
                worker.execute(() -> {
                    try {
                        CleanupState after = tv.keepEverything();
                        main.post(() -> cleanupRecord = after);
                    } catch (IOException | RuntimeException notWritten) {
                        log.accept("record: clean-up kept not written");
                    }
                });
                break;
            case RECOVER:
                if (connection != null) {
                    run(Run.RECOVER);
                } else {
                    attempt(Phase.REMEMBERED, HomeSetupSteps.Effect.RECOVER);
                }
                break;
            case RESTART_TV:
                if (connection != null) {
                    restart();
                } else {
                    attempt(Phase.REMEMBERED, HomeSetupSteps.Effect.RESTART_TV);
                }
                break;
            case SWITCH_DEBUGGING_OFF: {
                int o = ++op;
                schedule(HomeSetupRun.WAIT_FOR_PACKAGE_WRITES_MS, () -> {
                    if (o == op && steps != null) debuggingOffNow();
                });
                break;
            }
            case CHECK_DEBUGGING_OFF:
                ask(this::proof, this::debuggingProved);
                break;
            case DELETE_KEY:
                // The connection is closed first.
                closeConnection();
                worker.execute(() -> {
                    if (!tv.deleteKey()) log.accept("key: not deleted");
                });
                break;
            case MARK_SEEN:
                write("seen", tv::seen);
                break;
            case FINISH:
            default:
                finish();
                break;
        }
    }

    private void render() {
        if (dialog == null || steps == null) return;
        HomeSetupPage.Page page = HomeSetupPage.of(steps, work, stage,
                steps.step() == HomeSetupSteps.Step.DONE ? tv.missing() : Collections.emptySet());
        if (page != null) dialog.show(page);
    }

    /** FINISH: the viewer is done with the dialog, so Home does not open it by itself again in this process. */
    private void finish() {
        pages.left();
        endSession();
    }

    /** The connection, the port watch and every timer, the session, the dialog, in that order. */
    private void endSession() {
        closeConnection();
        cancelAttempt();
        portWatch++;
        for (Runnable timer : timers) main.remove(timer);
        timers.clear();
        steps = null;
        session++;
        safePending = false;
        work = null;
        stage = null;
        facts = null;
        go = null;
        Dialog closing = dialog;
        dialog = null;
        focused = false;
        inFront = false;
        inSight = false;
        // A key left behind (a failed deletion, a session that ended before Done) goes now, unless a run still needs it.
        worker.execute(() -> {
            if (!tv.record().unfinished() && !tv.deleteKey()) log.accept("key: not deleted");
        });
        log.accept("dialog: closed");
        if (closing != null) closing.close();
    }

    // ---- The port watch ----

    private void watchPort() {
        int token = ++portWatch;
        main.post(() -> portTick(token));
    }

    private void portTick(int token) {
        if (token != portWatch || steps == null || steps.step() != HomeSetupSteps.Step.DEBUGGING || dialog == null
                || !inFront) {
            return;
        }
        int s = session;
        worker.execute(() -> {
            HomeSetupRules.Port port = tv.probe();
            main.post(() -> {
                if (token != portWatch || s != session || steps == null) return;
                if (port != HomeSetupRules.Port.UNKNOWN) {
                    carryOut(steps.onPort(port == HomeSetupRules.Port.ANSWERED));
                }
                if (steps != null && steps.step() == HomeSetupSteps.Step.DEBUGGING) {
                    schedule(PORT_WATCH_MS, () -> portTick(token));
                }
            });
        });
    }

    // ---- Connection attempts ----

    /** A new numbered attempt; it starts once a dialog instance has the window focus. */
    private void attempt(Phase which, HomeSetupSteps.Effect next) {
        cancelAttempt();
        phase = which;
        then = next;
        launched = false;
        attempt = tv.connection();
        watch = new AllowWatch(mode(which), dialog != null && focused, clock.getAsLong());
        if (watch.started()) launch();
        scheduleWatchCheck();
    }

    private static AllowWatch.Mode mode(Phase which) {
        switch (which) {
            case PROVE:
                return AllowWatch.Mode.PROVE;
            case QUIET:
                return AllowWatch.Mode.QUIET;
            case FIRST:
            case REMEMBERED:
            default:
                return AllowWatch.Mode.ASK;
        }
    }

    private void launch() {
        launched = true;
        Connection made = attempt;
        Phase which = phase;
        int s = session;
        int o = ++op;
        long started = clock.getAsLong();
        worker.execute(() -> {
            Opened result;
            // Before any connect, a plain connection to the port: refused means debugging is off.
            if (which != Phase.PROVE && tv.probe() == HomeSetupRules.Port.REFUSED) {
                result = Opened.PORT_CLOSED;
            } else {
                try {
                    tv.ensureKey();
                    made.open();
                    result = Opened.OPEN;
                } catch (IOException | RuntimeException failed) {
                    result = Opened.FAILED;
                }
            }
            Opened answer = result;
            main.post(() -> opened(s, o, made, answer, started));
        });
    }

    /** An attempt's answer, on the main thread. One that was given up is closed and dropped. */
    private void opened(int s, int o, Connection made, Opened result, long started) {
        if (s != session || o != op || made != attempt || steps == null) {
            made.cancel();
            return;
        }
        long now = clock.getAsLong();
        boolean inTime = watch.answered(now);
        Phase which = phase;
        HomeSetupSteps.Effect next = then;
        attempt = null;
        watch = null;
        launched = false;
        removeWatchCheck();
        if (result == Opened.OPEN && !inTime) {
            made.cancel();
            log.accept("connect: an answer after the attempt was given up, closed");
            attemptFailed(which, next);
            return;
        }
        switch (result) {
            case OPEN:
                closeConnection();
                connection = made;
                succeeded(which, next, now - started);
                break;
            case PORT_CLOSED:
                log.accept("connect: the port is closed");
                if (which == Phase.QUIET) {
                    ask(this::proof, this::debuggingProved);
                } else if (next == HomeSetupSteps.Effect.READ_AND_DECIDE) {
                    readFailed();
                } else {
                    carryOut(steps.onPort(false));
                }
                break;
            case FAILED:
            default:
                log.accept("connect: not let in");
                attemptFailed(which, next);
                break;
        }
    }

    private void succeeded(Phase which, HomeSetupSteps.Effect next, long ms) {
        switch (which) {
            case FIRST:
                log.accept("connect: allowed after " + ms + " ms");
                carryOut(steps.onConnected());
                break;
            case PROVE: {
                log.accept("connect: the key is remembered");
                long at = clock.getAsLong();
                write("key proved", () -> tv.keyProved(at));
                carryOut(steps.onKeyProved());
                break;
            }
            case REMEMBERED:
                log.accept("connect: in with the remembered key");
                if (next == HomeSetupSteps.Effect.RESTART_TV) {
                    restart();
                } else if (next == HomeSetupSteps.Effect.READ_AND_DECIDE) {
                    readAndDecide();
                } else if (next == HomeSetupSteps.Effect.RUN_CLEANUP) {
                    run(Run.CLEANUP);
                } else {
                    run(Run.RECOVER);
                }
                render();
                break;
            case QUIET:
            default:
                // A connection made for this: if it fails too, the proof follows.
                debuggingOffOver(connection, false);
                break;
        }
    }

    /** The attempt is given up (no answer in time, Cancel noticed, the dialog gone): the machine moves at once. */
    private void giveUp(String why) {
        Phase which = phase;
        HomeSetupSteps.Effect next = then;
        cancelAttempt();
        log.accept("connect: given up, " + why);
        attemptFailed(which, next);
    }

    /**
     * An attempt that did not get in: for a read of the TV, an interrupted read ({@link #readFailed}); otherwise what it
     * means to the state machine by its phase ({@link #notAllowed}).
     */
    private void attemptFailed(Phase which, HomeSetupSteps.Effect next) {
        if (which == Phase.REMEMBERED && next == HomeSetupSteps.Effect.READ_AND_DECIDE) {
            readFailed();
        } else {
            notAllowed(which);
        }
    }

    /** What an attempt that did not get in means, by its phase. */
    private void notAllowed(Phase which) {
        switch (which) {
            case PROVE:
                // The TV asked again, whatever the answer: the box was not ticked.
                carryOut(steps.onNotAllowed(HomeSetupSteps.NotAllowed.TICK_MISSING));
                break;
            case QUIET:
                ask(this::proof, this::debuggingProved);
                break;
            case FIRST:
            case REMEMBERED:
            default:
                carryOut(steps.onNotAllowed(HomeSetupSteps.NotAllowed.REFUSED));
                break;
        }
    }

    /** Ends the attempt (its socket closed, its late answer dropped). */
    private void cancelAttempt() {
        if (attempt != null) attempt.cancel();
        if (watch != null) watch.end();
        attempt = null;
        watch = null;
        launched = false;
        then = null;
        removeWatchCheck();
        op++;
    }

    private void closeConnection() {
        if (connection != null) connection.cancel();
        connection = null;
    }

    /** Looks at the attempt's watch again at its deadline. */
    private void scheduleWatchCheck() {
        removeWatchCheck();
        if (watch == null) return;
        long deadline = watch.deadline();
        if (deadline == AllowWatch.NEVER) return;
        watchCheck = schedule(Math.max(0, deadline - clock.getAsLong()), () -> {
            watchCheck = null;
            if (watch == null) return;
            if (watch.givesUp(clock.getAsLong())) {
                giveUp("no answer");
            } else {
                scheduleWatchCheck();
            }
        });
    }

    private void removeWatchCheck() {
        if (watchCheck == null) return;
        main.remove(watchCheck);
        timers.remove(watchCheck);
        watchCheck = null;
    }

    // ---- Reading the TV ----

    /** Reads the TV over the open connection and decides; the caller made sure there is one. */
    private void readAndDecide() {
        work = HomeSetupPage.Work.READING;
        stage = null;
        Connection used = connection;
        Shell shell = shell();
        ask(() -> {
            if (shell == null) return null;
            try {
                return tv.read(shell);
            } catch (IOException | RuntimeException lost) {
                return null;
            }
        }, read -> {
            if (read == null) {
                lost(used);
                readFailed();
                return;
            }
            facts = read;
            if (steps.recordUnreadable()) {
                carryOut(steps.onUnreadableChecked(HomeSetupRules.mayDiscardUnreadable(read)));
                return;
            }
            HomeSetupRules.Decision decision = HomeSetupRules.decide(read, ours, oursHome);
            go = decision.go();
            log.accept("read: " + decision);
            carryOut(steps.onDecision(decision));
        });
    }

    /**
     * The TV could not be read: reported as an interrupted run, so "Working" never stays. On a step that does not wait
     * for it (Wi-Fi's "Check again") the step stays and is drawn as it is.
     */
    private void readFailed() {
        log.accept("read: the TV could not be read");
        HomeSetupSteps.Step before = steps.step();
        carryOut(steps.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, record()));
        if (steps != null && steps.step() == before && before != HomeSetupSteps.Step.WORKING) {
            work = null;
            render();
        }
    }

    /** The connection {@code used} failed: it is closed, so the next operation makes a new one. */
    private void lost(Connection used) {
        if (used != null && connection == used) {
            log.accept("connect: the connection failed, closed");
            closeConnection();
        }
    }

    private void discard() {
        Shell shell = shell();
        TvFacts read = facts;
        ask(() -> {
            HomeSetupRun.Outcome out = shell == null || read == null ? HomeSetupRun.Outcome.UNREADABLE
                    : tv.discardUnreadable(shell, read);
            return new Ended(out, tv.record());
        }, ended -> {
            record = ended.record;
            carryOut(steps.onDiscarded(ended.outcome == HomeSetupRun.Outcome.DISCARDED));
        });
    }

    // ---- Runs ----

    private void run(Run which) {
        Connection used = connection;
        Shell shell = shell();
        HomeSetupRules.Go confirmed = go;
        TvFacts read = facts;
        List<String> groups = steps.tickedGroups();
        work = which == Run.PUT_BACK ? HomeSetupPage.Work.PUTTING_BACK
                : which == Run.CLEANUP ? HomeSetupPage.Work.CLEANUP
                : which == Run.RECOVER ? HomeSetupPage.Work.FINISHING
                : confirmed != null && confirmed.restartFirst() ? HomeSetupPage.Work.TAKEOVER_RESTART
                : HomeSetupPage.Work.TAKEOVER;
        stage = null;
        running = true;
        long boot = tv.bootCount();
        int s = session;
        int o = ++op;
        HomeSetupRun.Listener listener = reached -> staged(s, reached);
        worker.execute(() -> {
            HomeSetupRun.Outcome out;
            try {
                if (shell == null) {
                    out = HomeSetupRun.Outcome.INTERRUPTED;
                } else if (which == Run.TAKEOVER) {
                    out = confirmed == null || read == null ? HomeSetupRun.Outcome.NOT_STARTED
                            : tv.takeOver(shell, confirmed, read, boot, listener);
                } else if (which == Run.PUT_BACK) {
                    out = tv.putBack(shell, listener);
                } else if (which == Run.CLEANUP) {
                    out = tv.cleanUp(shell, groups, listener);
                } else {
                    out = tv.recover(shell, boot, listener);
                }
            } catch (RuntimeException failed) {
                log.accept("run: stopped by a failure");
                out = HomeSetupRun.Outcome.INTERRUPTED;
            }
            HomeSetupRun.Outcome outcome = out;
            HomeSetupState after = tv.record();
            CleanupState cleanedAfter = tv.cleanup();
            main.post(() -> runEnded(s, o, outcome, after, cleanedAfter, used));
        });
    }

    /**
     * On the worker: the run reached {@code reached}. Before its checks (the start check, the last check, a put-back's
     * checks) the reservation is taken and this waits until the main thread confirms it.
     */
    private void staged(int s, HomeSetupRun.Stage reached) {
        HomeSetupState copy = tv.record();
        CleanupState cleanedCopy = tv.cleanup();
        boolean check = reached == HomeSetupRun.Stage.START_CHECK || reached == HomeSetupRun.Stage.VERIFYING
                || reached == HomeSetupRun.Stage.PUTTING_BACK || reached == HomeSetupRun.Stage.CLEANUP_HOME;
        if (!check) {
            main.post(() -> onStage(s, reached, copy, cleanedCopy, false));
            return;
        }
        CountDownLatch confirmed = new CountDownLatch(1);
        main.post(() -> {
            // Every put-back (asked for, or after a failed switch) starts here and waits for the reservation below:
            // the TV's screensaver is given back first, while OwnYourTV is still Home (docs/install/on-tv-setup.md).
            if (reached == HomeSetupRun.Stage.PUTTING_BACK) tv.screensaverBack();
            onStage(s, reached, copy, cleanedCopy, true);
            reserve(confirmed);
        });
        try {
            if (!confirmed.await(RESERVE_LIMIT_MS, TimeUnit.MILLISECONDS)) {
                log.accept("reservation: not confirmed in time, the check goes on");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void onStage(int s, HomeSetupRun.Stage reached, HomeSetupState copy, CleanupState cleanedCopy,
                         boolean check) {
        record = copy;
        cleanupRecord = cleanedCopy;
        if (!check && reserved) {
            // The check has answered: a safe point.
            reserved = false;
            safePoint();
        }
        if (s != session || steps == null) return;
        stage = reached;
        if (reached == HomeSetupRun.Stage.PUTTING_BACK) work = HomeSetupPage.Work.PUTTING_BACK;
        // A clean-up taken up again by recovery shows the clean-up's lines.
        if (cleanupStage(reached)) work = HomeSetupPage.Work.CLEANUP;
        render();
    }

    /** Takes the reservation and confirms it once no page of ours is on its way. */
    private void reserve(CountDownLatch confirmed) {
        if (confirmed.getCount() == 0) return;
        reserved = true;
        // Never reopened inside a reservation: the next safe point decides.
        safePending = false;
        if (!pages.onItsWay()) {
            confirmed.countDown();
            return;
        }
        main.postDelayed(() -> reserve(confirmed), CONFIRM_RETRY_MS);
    }

    private static boolean cleanupStage(HomeSetupRun.Stage stage) {
        switch (stage) {
            case CLEANUP_CHECKING:
            case CLEANUP_SWITCHING:
            case CLEANUP_HOME:
            case CLEANUP_BUTTONS:
            case CLEANUP_VERIFYING:
                return true;
            default:
                return false;
        }
    }

    private void runEnded(int s, int o, HomeSetupRun.Outcome outcome, HomeSetupState after, CleanupState cleanedAfter,
                          Connection used) {
        running = false;
        reserved = false;
        record = after;
        cleanupRecord = cleanedAfter;
        log.accept("run: " + outcome);
        if (outcome == HomeSetupRun.Outcome.INTERRUPTED) lost(used);
        if (s == session && o == op && steps != null) carryOut(steps.onRunEnded(outcome, after, cleanedAfter));
        safePoint();
    }

    /** A safe point: the dialog comes back over the Home in front, if it is not there. */
    private void safePoint() {
        if (steps == null) return;
        if (dialog == null || !inSight) {
            // No dialog, or one stopped out of sight (in another task): it opens over the Home in front. If no Home of
            // ours is in front, the next Home resume opens it (a session with no run in flight).
            pages.openOverHome();
        } else if (!inFront) {
            // Paused and still attached: cleared by the check and not stopped or destroyed yet. It opens then.
            safePending = true;
        }
    }

    private void restart() {
        Connection used = connection;
        Shell shell = shell();
        ask(() -> {
            if (shell == null) return HomeSetupRun.Outcome.INTERRUPTED;
            try {
                return tv.restart(shell);
            } catch (RuntimeException failed) {
                return HomeSetupRun.Outcome.INTERRUPTED;
            }
        }, out -> {
            // The connection failed before the restart was asked: the next "Restart now" makes a new one.
            if (out == HomeSetupRun.Outcome.INTERRUPTED) lost(used);
            carryOut(steps.onRunEnded(out, record()));
            if (out == HomeSetupRun.Outcome.RESTARTING) {
                int o = op;
                schedule(RESTART_LIMIT_MS, () -> {
                    if (o != op || steps == null) return;
                    log.accept("restart: the TV did not restart in time");
                    carryOut(steps.onRestartTimedOut());
                });
            }
        });
    }

    // ---- Debugging off ----

    /** After the wait: over the open connection, or one made only if the TV does not ask. */
    private void debuggingOffNow() {
        if (connection != null) {
            debuggingOffOver(connection, true);
        } else {
            attempt(Phase.QUIET, null);
        }
    }

    /**
     * Switches debugging off over {@code open}, then the proof. If the connection fails before the command was sent, it
     * is closed; {@code another} then makes one more connection only if the TV does not ask (else the proof follows).
     */
    private void debuggingOffOver(Connection open, boolean another) {
        Shell shell = open.shell();
        ask(() -> {
            HomeSetupRun.Outcome sent;
            try {
                sent = tv.switchDebuggingOff(shell);
            } catch (RuntimeException failed) {
                sent = HomeSetupRun.Outcome.DEBUGGING_OFF_NOT_SENT;
            }
            return sent == HomeSetupRun.Outcome.DEBUGGING_OFF_SENT ? proof() : null;
        }, result -> {
            if (result != null) {
                debuggingProved(result);
                return;
            }
            lost(open);
            if (another) {
                attempt(Phase.QUIET, null);
            } else {
                ask(this::proof, this::debuggingProved);
            }
        });
    }

    /** On the worker: the setting reads off and the port refuses, tried for up to 5 s. */
    private HomeSetupRules.Debugging proof() {
        HomeSetupRules.Debugging result = HomeSetupRules.Debugging.NOT_PROVED;
        for (int i = 0; i < PROOF_TRIES; i++) {
            result = HomeSetupRules.debuggingOff(tv.debuggingSettingOff(), tv.probe());
            if (result == HomeSetupRules.Debugging.PROVED_OFF || i == PROOF_TRIES - 1) break;
            try {
                tv.pause(PROOF_PAUSE_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return result;
    }

    private void debuggingProved(HomeSetupRules.Debugging result) {
        log.accept("debugging off: " + result);
        if (result == HomeSetupRules.Debugging.PROVED_OFF) closeConnection();
        carryOut(steps.onDebuggingOff(result));
    }

    // ---- Helpers ----

    private Shell shell() {
        return connection == null ? null : connection.shell();
    }

    /** The record's copy; the first read of the process is made here, on the main thread. */
    private HomeSetupState record() {
        if (record == null) record = tv.record();
        return record;
    }

    /** The clean-up record's copy; the first read of the process is made here, on the main thread. */
    private CleanupState cleanupRecord() {
        if (cleanupRecord == null) cleanupRecord = tv.cleanup();
        return cleanupRecord;
    }

    // ---- The tagged models (D.b step 3) ----

    /**
     * The asset's tagged models, read once per process ({@link CleanupModels#NONE} when it cannot be read). Any
     * thread.
     */
    static synchronized CleanupModels models(Context context) {
        if (models == null) {
            String text = null;
            try (InputStream in = context.getAssets().open(CleanupModels.ASSET)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                text = out.toString(StandardCharsets.UTF_8.name());
            } catch (IOException | RuntimeException notThere) {
                Log.i(LOG_TAG, "clean-up: the tagged models could not be read");
            }
            models = CleanupModels.parse(text);
        }
        return models;
    }

    /**
     * Upstream's {@code Config}'s {@code app_keys} ({@code configured}, from config.xml and the overlay): as they are,
     * unless neither sets any; then the remote's app buttons of this TV's tagged model ({@code Build.DEVICE} and
     * {@code Build.MODEL} both equal), or none. A theme's push still wins. Any thread.
     *
     * @param overlaySets the overlay (a theme, or config.json) has an {@code app_keys} entry, even an empty one
     */
    public static List<String> appKeys(Context context, List<String> configured, boolean overlaySets) {
        if (!configured.isEmpty() || overlaySets) return configured;
        return appKeys(configured, false, models(context).forTv(Build.DEVICE, Build.MODEL));
    }

    /** {@link #appKeys(Context, List, boolean)}'s rule, with the tagged model given. */
    static List<String> appKeys(List<String> configured, boolean overlaySets, CleanupModels.Model model) {
        if (!configured.isEmpty() || overlaySets || model == null) return configured;
        return new ArrayList<>(model.appKeys());
    }

    /** {@code task} on the worker; {@code answer} on the main thread, dropped unless its session and operation stand. */
    private <T> void ask(Task<T> task, Consumer<T> answer) {
        int s = session;
        int o = ++op;
        worker.execute(() -> {
            T result = task.run();
            main.post(() -> {
                if (s == session && o == op && steps != null) answer.accept(result);
            });
        });
    }

    /** A write on the worker; the record after it comes back as the main thread's copy. A failure is logged. */
    private void write(String what, Write writer) {
        worker.execute(() -> {
            try {
                HomeSetupState after = writer.write();
                main.post(() -> record = after);
            } catch (IOException | RuntimeException notWritten) {
                log.accept("record: " + what + " not written");
            }
        });
    }

    /** A timer of the session, which FINISH removes; returned so that it can be removed earlier. */
    private Runnable schedule(long ms, Runnable task) {
        Runnable timer = new Runnable() {
            @Override
            public void run() {
                timers.remove(this);
                task.run();
            }
        };
        timers.add(timer);
        main.postDelayed(timer, ms);
        return timer;
    }

    @FunctionalInterface
    private interface Task<T> {
        T run();
    }

    @FunctionalInterface
    private interface Write {
        HomeSetupState write() throws IOException;
    }

    private static final class Ended {
        final HomeSetupRun.Outcome outcome;
        final HomeSetupState record;

        Ended(HomeSetupRun.Outcome outcome, HomeSetupState record) {
            this.outcome = outcome;
            this.record = record;
        }
    }

    // ---- The Android side ----

    /** The main thread's Handler. */
    private static final class HandlerMain implements Main {
        private final Handler handler;

        HandlerMain(Handler handler) {
            this.handler = handler;
        }

        @Override
        public void post(Runnable task) {
            handler.post(task);
        }

        @Override
        public void postDelayed(Runnable task, long ms) {
            handler.postDelayed(task, ms);
        }

        @Override
        public void remove(Runnable task) {
            handler.removeCallbacks(task);
        }
    }

    /** OwnYourTV's dialogs and pages, through {@link HomeDialogs}, the only opener of this dialog. */
    private static final class PromptPages implements Pages {
        @Override
        public boolean onItsWay() {
            return HomeDialogs.pageOnItsWay();
        }

        @Override
        public boolean openOverHome() {
            return HomeDialogs.openHomeSetupOverHome();
        }

        @Override
        public void left() {
            HomeDialogs.left(HomeDialogRules.Dialog.HOME_SETUP);
        }
    }

    /** The real TV: the module's store, key, DadbShell and HomeSetupRun, and Android's settings. */
    private static final class AndroidTv implements Tv {
        private final Context app;
        private final String ours;
        private final String oursHome;
        private final HomeSetupStore store;
        private final CleanupStore cleanups;
        private final AdbKey key;
        /** The key helper the clean-up switches on, and both helpers the put-back takes out. */
        private final String keyHelper;
        private final List<String> helpers;

        AndroidTv(Context app, String ours, String oursHome) {
            this.app = app;
            this.ours = ours;
            this.oursHome = oursHome;
            File dir = dir(app);
            store = store(app);
            cleanups = new CleanupStore(dir);
            key = new AdbKey(dir);
            keyHelper = ours + "/" + InputKeyService.class.getName();
            helpers = Collections.unmodifiableList(Arrays.asList(keyHelper,
                    ours + "/" + HomeKeyService.class.getName()));
        }

        @Override
        public HomeSetupState record() {
            return store.read();
        }

        @Override
        public HomeSetupState keyProved(long at) throws IOException {
            return store.keyProved(at);
        }

        @Override
        public HomeSetupState seen() throws IOException {
            return store.seen();
        }

        @Override
        public HomeSetupState rememberCannot() throws IOException {
            return store.rememberCannot(true);
        }

        @Override
        public void ensureKey() throws IOException {
            if (!key.exists()) key.generate();
        }

        @Override
        public boolean deleteKey() {
            return key.delete();
        }

        @Override
        public Connection connection() {
            DadbShell shell = new DadbShell(DadbShell.LOCAL_HOST, DadbShell.ADB_PORT, key, CONNECT_TIMEOUT_MS,
                    READ_TIMEOUT_MS);
            return new Connection() {
                @Override
                public void open() throws IOException {
                    shell.open();
                }

                @Override
                public void cancel() {
                    shell.cancel();
                }

                @Override
                public Shell shell() {
                    return shell;
                }
            };
        }

        @Override
        public HomeSetupRules.Port probe() {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(DadbShell.LOCAL_HOST, DadbShell.ADB_PORT), CONNECT_TIMEOUT_MS);
                return HomeSetupRules.Port.ANSWERED;
            } catch (ConnectException refused) {
                return HomeSetupRules.Port.REFUSED;
            } catch (IOException | RuntimeException other) {
                return HomeSetupRules.Port.UNKNOWN;
            }
        }

        @Override
        public boolean debuggingSettingOff() {
            return Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 0;
        }

        @Override
        public long bootCount() {
            return HomeSetup.bootCount(app);
        }

        @Override
        public String homePackage() {
            // As HomeKeyService.stockHomeStays asks it.
            ResolveInfo home = app.getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
            return home == null || home.activityInfo == null ? null : home.activityInfo.packageName;
        }

        @Override
        public Set<HomeSetupPage.Missing> missing() {
            Set<HomeSetupPage.Missing> out = EnumSet.noneOf(HomeSetupPage.Missing.class);
            if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) out.add(HomeSetupPage.Missing.LOCATION);
            if (AndroidFacts.unknownApps(app) != UpdateRules.UnknownApps.ALLOWED) {
                out.add(HomeSetupPage.Missing.UPDATES);
            }
            if (!granted(Manifest.permission.WRITE_SECURE_SETTINGS)) {
                out.add(HomeSetupPage.Missing.SECURE_SETTINGS);
            }
            return out;
        }

        private boolean granted(String permission) {
            return app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        }

        @Override
        public void pause(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }

        @Override
        public TvFacts read(Shell shell) throws IOException {
            return new TvFactsReader(shell).read();
        }

        private HomeSetupRun run(Shell shell, HomeSetupRun.Listener listener) {
            return new HomeSetupRun(shell, store, ours, oursHome, listener, cleanupRun(shell, listener));
        }

        private CleanupRun cleanupRun(Shell shell, HomeSetupRun.Listener listener) {
            return new CleanupRun(shell, cleanups, models(app), ours, oursHome, keyHelper, helpers, listener);
        }

        @Override
        public CleanupState cleanup() {
            return cleanups.read();
        }

        @Override
        public CleanupModels.Model model() {
            return models(app).forTv(Build.DEVICE, Build.MODEL);
        }

        @Override
        public CleanupState keepEverything() throws IOException {
            return cleanups.declined();
        }

        @Override
        public HomeSetupRun.Outcome cleanUp(Shell shell, List<String> groups, HomeSetupRun.Listener listener) {
            return cleanupRun(shell, listener).run(groups);
        }

        @Override
        public void screensaverBack() {
            SponsoredScreensaver.giveBack(app);
        }

        @Override
        public HomeSetupRun.Outcome takeOver(Shell shell, HomeSetupRules.Go go, TvFacts facts, long bootCount,
                                             HomeSetupRun.Listener listener) {
            return run(shell, listener).takeOver(go, facts, bootCount);
        }

        @Override
        public HomeSetupRun.Outcome putBack(Shell shell, HomeSetupRun.Listener listener) {
            return run(shell, listener).putBack(HomeSetupState.Reason.ASKED, false);
        }

        @Override
        public HomeSetupRun.Outcome recover(Shell shell, long bootCount, HomeSetupRun.Listener listener) {
            return run(shell, listener).recover(bootCount);
        }

        @Override
        public HomeSetupRun.Outcome restart(Shell shell) {
            return run(shell, null).restart();
        }

        @Override
        public HomeSetupRun.Outcome switchDebuggingOff(Shell shell) {
            return run(shell, null).switchDebuggingOff();
        }

        @Override
        public HomeSetupRun.Outcome discardUnreadable(Shell shell, TvFacts facts) {
            return run(shell, null).discardUnreadable(facts);
        }
    }
}

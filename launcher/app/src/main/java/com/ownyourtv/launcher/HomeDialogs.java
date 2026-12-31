package com.ownyourtv.launcher;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import com.ownyourtv.sdk.OwnYourTvSdk;

import java.lang.ref.WeakReference;

/**
 * The only code that opens the launcher's own dialogs over Home: "Set up as Home" ({@link HomeSetupActivity}, D.b step
 * 2) and the update dialog ({@link UpdatePromptActivity}, P13). The rules are {@link HomeDialogRules}'; this class
 * reads Android's state, asks them, and starts what they answer. The SDK's nine pages are opened by the SDK alone
 * ({@link OwnYourTvSdk}); the two sides take turns through a few questions, asked on the main thread in the same turn
 * as the start they decide.
 *
 * <ul>
 *   <li><b>Home's resume</b> ({@link #showIfNeeded}): nothing while a run of Set up as Home is in flight; Set up as Home
 *       when it is due, and then nothing of the SDK at that resume; otherwise the SDK's turn
 *       ({@link OwnYourTvSdk#offerPageOverHome}).</li>
 *   <li><b>The update dialog</b> ({@link #updateWaiting}), when {@link HomeUpdate}'s read after a resume finds a version
 *       waiting for the viewer, in every build that has an updater, with or without an ad server.</li>
 *   <li><b>Set up as Home</b> also from the settings row ({@link #openHomeSetup}) and at a run's safe point over the Home
 *       in front ({@link #openHomeSetupOverHome}).</li>
 *   <li><b>Home's moments</b> ({@link #homeResumed}, {@link #homePaused}, {@link #homeKeyPressed}): the "no key since
 *       Home came to the front" flag the update dialog waits on, each moment passed on to the SDK's earnings
 *       ({@link OwnYourTvSdk#homeResumed}, {@link OwnYourTvSdk#homePaused}, {@link OwnYourTvSdk#homeKeyPressed}) as
 *       before, in the same order and with the same Home.</li>
 *   <li><b>The launcher's two answers</b> to the SDK ({@link #dialogOpenOrOnItsWay}, {@link #dialogDue}), for its notice
 *       of changed conditions and its news of a detached TV.</li>
 *   <li><b>A computer's install</b> ({@link #homeStarted}, {@link #EXTRA_COMPUTER_INSTALL}): while it lasts nothing
 *       opens over Home by itself, so that no second setup runs beside the computer's. A press on a row of Launcher
 *       settings opens its dialog as always.</li>
 * </ul>
 *
 * Main thread only.
 */
public final class HomeDialogs {
    /**
     * The boolean extra a computer's install puts on its start check ("does OwnYourTV start?"), to keep Home from
     * offering its own setup meanwhile: {@code am start ... --ez com.ownyourtv.launcher.COMPUTER_INSTALL true}. This
     * literal in every build, whatever the app's id. Its senders spell it out: PROMPT.md (step 5c),
     * docs/install/typed-commands.md, launcher/build-and-install.sh and launcher/build-and-install.ps1. Home is
     * exported, so any app can send it: all it does is keep Home's own dialogs and jumps away until the next start
     * without it, the end of the process, or OwnYourTV being the TV's Home.
     */
    static final String EXTRA_COMPUTER_INSTALL = "com.ownyourtv.launcher.COMPUTER_INSTALL";

    private static final HomeDialogRules rules = new HomeDialogRules(SystemClock::elapsedRealtime);
    /** The Home that is resumed now and was offered the dialogs, or none (cleared when it pauses). */
    private static WeakReference<Activity> resumedHome = new WeakReference<>(null);
    private static boolean tracking;
    private static HomeDialogs instance;

    private HomeDialogs() {
    }

    /**
     * The one HomeDialogs of the process, for Home's moments. Main thread. {@code context} is not used; it is kept so
     * that Home's four lines that call this stay as they are.
     */
    public static HomeDialogs get(Context context) {
        if (instance == null) instance = new HomeDialogs();
        return instance;
    }

    /**
     * Home was started with {@code intent}, before the resume that follows: from its onCreate and from every
     * onNewIntent, whatever the intent asks for. A start with {@link #EXTRA_COMPUTER_INSTALL} begins a computer's
     * install, one without it ends it ({@link HomeDialogRules#homeStarted}).
     *
     * @param restored Home was made again from its saved state (a changed setting or language): {@code intent} is then
     *                 the one Home was first started with, not a new start
     */
    public static void homeStarted(Intent intent, boolean restored) {
        rules.homeStarted(restored, saysComputerInstall(intent));
        if (!restored && rules.computerInstall()) {
            Log.i(HomeSetup.LOG_TAG, "home: started by a computer's install, nothing opens by itself");
        }
    }

    /**
     * True while a computer installs OwnYourTV ({@link #homeStarted}): for what Home itself would open with no key
     * pressed (the question about another app's card, the idle clock).
     */
    public static boolean computerInstall() {
        return rules.computerInstall();
    }

    /**
     * True while a computer's install or Set up as Home ({@link HomeSetup#holdsHome}) holds Home: MainActivity then makes
     * neither the "open an app at start" jump (used up for that boot) nor the "on wake" one.
     */
    public static boolean holdsHome(Context context) {
        return rules.computerInstall() || HomeSetup.get(context).holdsHome();
    }

    /**
     * {@code home} came to the front and stays there (from its onResume, not while it is about to open the boot's
     * app): no key was pressed on it yet; and the SDK's moment ({@link OwnYourTvSdk#homeResumed}).
     */
    public void homeResumed(Activity home) {
        rules.homeResumed(home);
        OwnYourTvSdk.homeResumed(home);
    }

    /** {@code home} paused or was destroyed; and the SDK's moment ({@link OwnYourTvSdk#homePaused}). */
    public void homePaused(Activity home) {
        rules.homePaused(home);
        OwnYourTvSdk.homePaused(home);
    }

    /** A key went down on {@code home}; and the SDK's moment ({@link OwnYourTvSdk#homeKeyPressed}). */
    public void homeKeyPressed(Activity home) {
        rules.keyPressed(home);
        OwnYourTvSdk.homeKeyPressed(home);
    }

    /**
     * Opens what is due over {@code home}, if anything. From Home's onResume, once Home is staying in front (not while
     * it is about to open the boot's app). Home is paused while a dialog or a page covers it, so one that opens the
     * next before finishing never lets Home offer anything in between.
     */
    public static void showIfNeeded(Activity home) {
        track(home);
        resumedHome = new WeakReference<>(home);
        HomeSetup setup = HomeSetup.get(home);
        setup.homeResumed();
        switch (rules.atResume(due(setup))) {
            case HOME_SETUP:
                // Refused when a copy is on its way; the SDK gets no turn at this resume either way.
                start(home, HomeDialogRules.Dialog.HOME_SETUP);
                break;
            case SDK:
                OwnYourTvSdk.offerPageOverHome(home);
                break;
            case NOTHING:
            default:
                break;
        }
    }

    /**
     * From {@link HomeUpdate}, on the main thread: the read after {@code home}'s resume found a version waiting for the
     * viewer (P13). The update dialog opens now only as {@link HomeDialogRules#updateArrived} says; otherwise it waits
     * for the next resume, which reads the note again.
     */
    static void updateWaiting(Activity home) {
        track(home);
        if (rules.updateArrived(home, home.isFinishing() || home.isDestroyed(), () -> due(HomeSetup.get(home)),
                sdk(home))) {
            start(home, HomeDialogRules.Dialog.UPDATE);
        }
    }

    /** Opens "Set up as Home" over {@code from}: the settings row; {@code putBack} for "Put the TV's home screen back". */
    static void openHomeSetup(Activity from, boolean putBack) {
        HomeSetup.get(from).request(putBack);
        start(from, HomeDialogRules.Dialog.HOME_SETUP);
    }

    /**
     * From {@link HomeSetup} at a run's safe point: opens its dialog over the Home that is resumed now. False when no
     * Home of ours is in front (another app, or the TV's own Home after a put-back) or a computer's install lasts: the
     * dialog then waits for the next Home resume. (A setup the viewer runs meanwhile, from the settings row, ends the
     * computer's install itself: its own start check starts Home without the extra.)
     */
    static boolean openHomeSetupOverHome() {
        if (rules.computerInstall()) return false;
        Activity home = resumedHome.get();
        if (home == null || home.isFinishing() || home.isDestroyed()) return false;
        start(home, HomeDialogRules.Dialog.HOME_SETUP);
        return true;
    }

    /**
     * True while one of the launcher's dialogs or one of the SDK's pages was asked to open and is not created yet: a
     * run's check waits for it before it may bring Home to the front ({@link HomeSetup}). Asked every 100 ms while it
     * is true: nothing is made for it.
     */
    static boolean pageOnItsWay() {
        return rules.onItsWay(OwnYourTvSdk.pageOnItsWay());
    }

    /**
     * The viewer left {@code dialog}: Set up as Home closed is not offered by Home again in this process; the update
     * dialog is held for a day ({@link HomeDialogRules#UPDATE_HOLD_MS}).
     */
    static void left(HomeDialogRules.Dialog dialog) {
        rules.left(dialog);
    }

    /** For the SDK: true while one of the launcher's dialogs over Home is open, or asked to open and not created yet. */
    static boolean dialogOpenOrOnItsWay() {
        return rules.openOrOnItsWay();
    }

    /**
     * For the SDK: true while the launcher has a dialog of its own that Home would open before the SDK's pages (Set up
     * as Home due), or a run of its own in flight or a computer's install, during which nothing may open by itself.
     * Never for the update dialog.
     */
    static boolean dialogDue(Context context) {
        return rules.dialogDue(due(HomeSetup.get(context)));
    }

    /** What Set up as Home says now. The same look at who is Home ends a computer's install once OwnYourTV is. */
    private static HomeSetupDue.Due due(HomeSetup setup) {
        HomeSetupDue.Due due = setup.due();
        if (setup.oursIsHome()) rules.oursBecameHome();
        return due;
    }

    /** Whether {@code intent} carries {@link #EXTRA_COMPUTER_INSTALL} as true. */
    private static boolean saysComputerInstall(Intent intent) {
        try {
            return intent != null && intent.getBooleanExtra(EXTRA_COMPUTER_INSTALL, false);
        } catch (RuntimeException unreadable) {
            // Any app can start Home, also with extras that cannot be read: an ordinary start.
            return false;
        }
    }

    /** The SDK's two answers for the update's arrival, through {@link OwnYourTvSdk}, each read when asked. */
    private static HomeDialogRules.Sdk sdk(Context context) {
        return new HomeDialogRules.Sdk() {
            @Override
            public boolean pageOpenOrOnItsWay() {
                return OwnYourTvSdk.pageOpenOrOnItsWay();
            }

            @Override
            public boolean pageDueOverHome() {
                return OwnYourTvSdk.pageDueOverHome(context);
            }
        };
    }

    /** One copy: the check and the mark in one call, then the start, all in this main-thread turn. */
    private static void start(Activity from, HomeDialogRules.Dialog dialog) {
        track(from);
        if (!rules.startNow(dialog)) return;
        from.startActivity(new Intent(from, dialog == HomeDialogRules.Dialog.UPDATE ? UpdatePromptActivity.class
                : HomeSetupActivity.class));
    }

    /** Which of the launcher's dialogs {@code activity} is; null for any other activity. */
    private static HomeDialogRules.Dialog dialog(Activity activity) {
        if (activity instanceof HomeSetupActivity) return HomeDialogRules.Dialog.HOME_SETUP;
        if (activity instanceof UpdatePromptActivity) return HomeDialogRules.Dialog.UPDATE;
        return null;
    }

    /**
     * Once per process, before any dialog can open: the dialogs' lifecycle tells {@link HomeDialogRules} which are
     * open, and a pause of the resumed Home clears it. The SDK's own watch is started at the same moments as before the
     * queue was divided ({@link OwnYourTvSdk#watchPages}), so that it never starts later than it did.
     */
    private static void track(Activity any) {
        OwnYourTvSdk.watchPages(any);
        if (tracking) return;
        tracking = true;
        any.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle state) {
                HomeDialogRules.Dialog dialog = dialog(activity);
                if (dialog != null) rules.created(dialog);
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
                HomeDialogRules.Dialog dialog = dialog(activity);
                if (dialog != null) rules.destroyed(dialog);
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
            }

            @Override
            public void onActivityPaused(Activity activity) {
                // The Home offered the dialogs is no longer in front: no safe point opens Setup over it.
                if (resumedHome.get() == activity) resumedHome = new WeakReference<>(null);
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle state) {
            }
        });
    }
}

package com.ownyourtv.launcher;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The launcher's own share of the dialogs over Home, as plain logic so it runs in JVM tests: "Set up as Home"
 * ({@link Dialog#HOME_SETUP}, D.b step 2) and the update dialog ({@link Dialog#UPDATE}, P13); whose turn it is at a
 * Home resume; when the update dialog opens on its arrival; its one-day hold; and the "no key since Home came to the
 * front" flag. {@link HomeDialogs} opens what it answers. The SDK's nine pages and their rules are
 * the SDK's own; this class asks the SDK three questions ({@link Sdk}, {@link #onItsWay}) and answers it two
 * ({@link #openOrOnItsWay}, {@link #dialogDue}). Not thread-safe: the main thread only.
 *
 * <p><b>Set up as Home first.</b> At a resume nothing opens by itself while one of its runs is in flight, this dialog
 * included; otherwise it opens when {@link HomeSetupDue} says it is due: a dialog session always, an unfinished run, a
 * result not seen and a new offer unless the viewer closed the dialog in this process. When it is due, the SDK gets no
 * turn at that resume, also when its start is refused because a copy is on its way ({@link #atResume}).
 *
 * <p><b>The update dialog</b> is offered only on its own arrival after a resume, never at the resume itself, and last
 * of all: while that Home is the resumed one with no key pressed on it since, nothing of either side is open or on its
 * way, no run is in flight, Set up as Home is not due, no page of the SDK is due over Home, and it was not left in the
 * last {@link #UPDATE_HOLD_MS} of this process ({@link #updateArrived}). The SDK's "due" is asked last before the hold,
 * since asking it drops a level held for setup or an owner once the TV has one, as Home's own asking always has.
 *
 * <p><b>A computer's install.</b> A computer that installs OwnYourTV starts Home to see that it runs, and says so on
 * that start ({@link HomeDialogs#EXTRA_COMPUTER_INSTALL}). From then on nothing opens over Home by itself, whatever is
 * due: no dialog of the launcher's, no page of the SDK's ({@link #atResume}, {@link #updateArrived},
 * {@link #dialogDue}); a second setup beside the computer's would get in its way. It ends with a start that does not say
 * so ({@link #homeStarted}), once OwnYourTV is the TV's Home ({@link #oursBecameHome}), and with the process. Nothing is
 * remembered of it: what was due is then offered in the usual order. A dialog the viewer asks for is started as always
 * ({@link #startNow}).
 *
 * <p><b>One copy of a dialog.</b> A dialog is started only when none of it is on its way: asked to open and not created
 * yet, for at most {@link #STARTING_MS} ({@link #startNow}). The guard is per dialog: one on its way does not hold the
 * other back, and nothing here looks at the SDK's pages at a start.
 */
final class HomeDialogRules {
    /** The launcher's two dialogs over Home. */
    enum Dialog {
        /**
         * "Set up as Home" ({@link HomeSetupActivity}): first at a resume, in every build. Its once-per-process flag is
         * set when the viewer closes it.
         */
        HOME_SETUP,
        /**
         * The update dialog ({@link UpdatePromptActivity}; contract section 8.1): on its arrival only, last of all. Its
         * own rule instead of a flag: once left ("Later", Back, "Update now") it is not offered again for
         * {@link #UPDATE_HOLD_MS}, or until the launcher process starts again.
         */
        UPDATE
    }

    /** What a Home resume does about the dialogs over it. */
    enum Turn {
        /**
         * A run of Set up as Home is in flight, or a computer is installing: nothing opens by itself, and the SDK gets
         * no turn.
         */
        NOTHING,
        /** Set up as Home is due: it is started, and the SDK gets no turn, whether or not the start is refused. */
        HOME_SETUP,
        /** Nothing of the launcher's is due: the SDK's turn, which may open one of its pages. */
        SDK
    }

    /**
     * The SDK's two answers for the update's arrival, asked in the order the rules need them. {@link #pageDueOverHome}
     * has a side effect (it drops a level held for setup or an owner once the TV has one), so it is asked only where
     * the rules say. (The SDK's third answer, whether one of its pages is on its way, has no effect and is taken as a
     * plain value: {@link #onItsWay}.)
     */
    interface Sdk {
        /** True while one of the SDK's pages is open or on its way; answered in every build. */
        boolean pageOpenOrOnItsWay();

        /** Whether a page the SDK offers over Home by itself is due now, its screensaver dialog not counted. */
        boolean pageDueOverHome();
    }

    /**
     * How long a dialog asked to open counts as on its way while its activity is not created: far longer than a start
     * takes, so that a start that never arrives cannot keep it from opening for the rest of the process. The SDK's
     * window must be no longer ({@link HomeSetup#RESERVE_LIMIT_MS} waits this long, and one second more).
     */
    static final long STARTING_MS = 5_000;
    /** How long the update dialog is not offered again once left (contract 8.1: "Later" holds for a day). */
    static final long UPDATE_HOLD_MS = 24 * 60 * 60_000L;

    private final LongSupplier clock;
    /** Dialogs asked to open whose activity was not created yet, with when they were asked for. */
    private final Map<Dialog, Long> starting = new EnumMap<>(Dialog.class);
    /** Activities of each dialog created and not yet destroyed (one recreated by a configuration change counts once). */
    private final Map<Dialog, Integer> alive = new EnumMap<>(Dialog.class);
    /** The viewer closed Set up as Home in this process. */
    private boolean homeSetupLeft;
    /** When the update dialog was last left, on {@link #clock}; null when it was not left in this process. */
    private Long updateLeftAt;
    /** The Home that is resumed now; meaningful only while {@link #homeResumed} is true. */
    private Object resumedHome;
    private boolean homeResumed;
    /** A key went down on the resumed Home since it came to the front (P13: for the update dialog). */
    private boolean keySinceResume;
    /** A computer is installing OwnYourTV: nothing opens over Home by itself. */
    private boolean computerInstall;

    /** With a clock that never moves: a dialog on its way stays so until its activity is created (tests). */
    HomeDialogRules() {
        this(() -> 0L);
    }

    /** @param clock milliseconds on a clock that does not jump, for {@link #STARTING_MS} and {@link #UPDATE_HOLD_MS} */
    HomeDialogRules(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Home was started: created, or reached by an intent while it was there. The last start decides: a computer's
     * install lasts from a start that says so to the next one that does not. A Home resume alone changes nothing, and
     * neither does a Home made again from its saved state ({@code restored}): Android hands that one its first intent
     * once more, which may be older than the start that counts. In a new process that is an install that is over.
     *
     * @param restored        the Home was made again from its saved state, not started
     * @param computerInstall the start says that a computer is installing
     */
    void homeStarted(boolean restored, boolean computerInstall) {
        if (!restored) this.computerInstall = computerInstall;
    }

    /** OwnYourTV is the TV's Home: a computer's install has done its part, and the usual order follows. */
    void oursBecameHome() {
        computerInstall = false;
    }

    /** True while a computer is installing OwnYourTV: nothing opens by itself, over Home or from it. */
    boolean computerInstall() {
        return computerInstall;
    }

    /**
     * A Home resume: nothing while a computer is installing or a run is in flight; Set up as Home when it is due
     * ({@link #homeSetupDue}); else the SDK's turn. The update dialog is never the answer.
     */
    Turn atResume(HomeSetupDue.Due setup) {
        if (computerInstall || setup == HomeSetupDue.Due.RUN_IN_FLIGHT) return Turn.NOTHING;
        if (homeSetupDue(setup)) return Turn.HOME_SETUP;
        return Turn.SDK;
    }

    /**
     * Set up as Home alone, as Home considers it first ({@link HomeSetupDue}): a session always; an unfinished run, a
     * result not seen and a new offer unless the viewer closed the dialog in this process; never while a run is in
     * flight or when nothing is due.
     */
    boolean homeSetupDue(HomeSetupDue.Due setup) {
        switch (setup) {
            case SESSION:
                return true;
            case RECORD:
            case OFFER:
                return !homeSetupLeft;
            case RUN_IN_FLIGHT:
            case NONE:
            default:
                return false;
        }
    }

    /**
     * The read of the update note found a version waiting for the viewer, after {@code home}'s resume: whether the
     * update dialog opens now. In this order: {@code home} is still there ({@code homeGone} false), the resumed one,
     * with no key pressed on it since; no computer is installing; none of the launcher's dialogs is open or on its way,
     * nor any of the SDK's; no run is in flight and Set up as Home is not due ({@code setup}, read only past the first
     * checks, as before, and before the computer's install is looked at, which that read may end); no page of the SDK is
     * due over Home; and the dialog was not left in the last {@link #UPDATE_HOLD_MS}. In a build with no ad server the
     * SDK answers no to both of its questions, so only the hold counts.
     *
     * @param home     the Home whose resume started the read
     * @param homeGone whether that Home is finishing or destroyed
     * @param setup    what Set up as Home says now
     * @param sdk      the SDK's answers
     */
    boolean updateArrived(Object home, boolean homeGone, Supplier<HomeSetupDue.Due> setup, Sdk sdk) {
        if (homeGone || !untouched(home)) return false;
        HomeSetupDue.Due due = setup.get();
        if (computerInstall) return false;
        if (openOrOnItsWay() || sdk.pageOpenOrOnItsWay()) return false;
        if (due == HomeSetupDue.Due.RUN_IN_FLIGHT || homeSetupDue(due)) return false;
        if (sdk.pageDueOverHome()) return false;
        return updateDue();
    }

    /**
     * For the SDK's notice of changed conditions: whether the launcher has something of its own due before the SDK's
     * pages, or a run in flight or a computer's install during which nothing may open by itself. Never true for the
     * update dialog.
     */
    boolean dialogDue(HomeSetupDue.Due setup) {
        return computerInstall || setup == HomeSetupDue.Due.RUN_IN_FLIGHT || homeSetupDue(setup);
    }

    /**
     * True while one of the launcher's dialogs, or one of the SDK's pages ({@code sdkPageOnItsWay}, read by the caller
     * just before), was asked to open and is not created yet: a run's check waits for it before it may bring Home to
     * the front ({@link HomeSetup}).
     */
    boolean onItsWay(boolean sdkPageOnItsWay) {
        return ownOnItsWay() || sdkPageOnItsWay;
    }

    /** True while one of the launcher's dialogs is open, or asked to open and not created yet. */
    boolean openOrOnItsWay() {
        return !alive.isEmpty() || ownOnItsWay();
    }

    /**
     * Whether {@code dialog} may be started now, and if so it counts as on its way from this moment, before its
     * activity exists: the check and the mark in one call, so that both happen in the same main-thread turn. Two Home
     * resumes in a row, or a double press on the settings row, start one copy.
     */
    boolean startNow(Dialog dialog) {
        if (!mayStart(dialog)) return false;
        starting.put(dialog, clock.getAsLong());
        return true;
    }

    /**
     * Whether {@code dialog} may be started now: none of it is on its way (less than {@link #STARTING_MS} ago). A
     * question only, changing nothing; a start is checked and marked by {@link #startNow}.
     */
    boolean mayStart(Dialog dialog) {
        return !onItsWay(dialog);
    }

    /** An activity of {@code dialog} was created. */
    void created(Dialog dialog) {
        starting.remove(dialog);
        alive.merge(dialog, 1, Integer::sum);
    }

    /** An activity of {@code dialog} was destroyed (finished, cleared by the Home key, or recreated). */
    void destroyed(Dialog dialog) {
        Integer count = alive.get(dialog);
        if (count == null || count <= 1) {
            alive.remove(dialog);
        } else {
            alive.put(dialog, count - 1);
        }
    }

    /**
     * The viewer left {@code dialog}: Set up as Home closed is not offered by Home again in this process (a session
     * still opens); the update dialog is held for {@link #UPDATE_HOLD_MS} from now.
     */
    void left(Dialog dialog) {
        if (dialog == Dialog.UPDATE) {
            updateLeftAt = clock.getAsLong();
        } else {
            homeSetupLeft = true;
        }
    }

    /** {@code home} came to the front and stays there: no key was pressed on it yet. */
    void homeResumed(Object home) {
        resumedHome = home;
        homeResumed = true;
        keySinceResume = false;
    }

    /** {@code home} paused or was destroyed. A Home that is not the resumed one changes nothing. */
    void homePaused(Object home) {
        if (!homeResumed || home != resumedHome) return;
        homeResumed = false;
        resumedHome = null;
    }

    /** A key went down on {@code home}; on a Home that is not the resumed one it changes nothing. */
    void keyPressed(Object home) {
        if (homeResumed && home == resumedHome) keySinceResume = true;
    }

    /**
     * True while {@code home} is the resumed Home (staying in front, not about to open the boot's app) and no key went
     * down on it since it came to the front, in every build and on every TV. For news that arrives right after the
     * resume and may open a dialog over it (P13: the update dialog).
     */
    boolean untouched(Object home) {
        return homeResumed && home == resumedHome && !keySinceResume;
    }

    private boolean onItsWay(Dialog dialog) {
        Long since = starting.get(dialog);
        return since != null && clock.getAsLong() - since < STARTING_MS;
    }

    private boolean ownOnItsWay() {
        for (Dialog dialog : starting.keySet()) {
            if (onItsWay(dialog)) return true;
        }
        return false;
    }

    /** The update dialog was not left in the last {@link #UPDATE_HOLD_MS} of this process. */
    private boolean updateDue() {
        return updateLeftAt == null || clock.getAsLong() - updateLeftAt >= UPDATE_HOLD_MS;
    }
}

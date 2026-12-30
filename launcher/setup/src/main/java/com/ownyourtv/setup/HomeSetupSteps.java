package com.ownyourtv.setup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The assistant's dialog as a pure state machine (the plan's table "What the viewer gets"), in the manner of the
 * guest setup's rules in the ad SDK. No Android: the dialog feeds it the viewer's presses and what the host found,
 * shows {@link #step()}, and carries out the effects each event returns, in their order. The texts are the dialog's.
 *
 * <p>The way through, on a TV with the setup helper: Intro → Debugging → Allow → Working (reading) → Confirm →
 * Working → Restart → (the TV restarts; OwnYourTV opened again) Working → Done. A TV without the helper goes from the
 * first Working straight to Done. On a TV whose model is tagged (D.b step 3), the takeover's "done" goes to the
 * clean-up's offer first ({@link Step#CLEANUP}), and from it, with or without the clean-up, to Done.
 *
 * <p>The dialog holds no state of its own beyond this: Home coming to the front and the restart close it, and the host
 * makes a new one from the record ({@link #resume}), carrying out {@link #startEffects()} first. Back does nothing
 * while the run works. An event the current step does not wait for is ignored. Not thread-safe: use it on one thread.
 */
public final class HomeSetupSteps {
    /** What the dialog shows. */
    public enum Step {
        /** "Make OwnYourTV your home screen": "Not now" · "Continue". */
        INTRO,
        /** How to switch USB debugging on; moves on by itself once the port is open: "Back" · "Open Settings". */
        DEBUGGING,
        /** "Allow USB debugging?" is coming; {@link #waiting()} while the TV asks: "Back" · "Continue". */
        ALLOW,
        /** The TV did not allow it ({@link #notAllowed()} says how): "Back" · "Try again". */
        NOT_ALLOWED,
        /** The setup helper owns the Wi-Fi, or no owner was read ({@link #wifi()}): "Back" · "Check again". */
        WIFI,
        /** Not on this TV ({@link #cannot()} says why): "Close". */
        CANNOT,
        /** What will be switched off ({@link #helperOff()}): "Not now" · "Make OwnYourTV my Home". */
        CONFIRM,
        /** Progress, no buttons; Back does nothing. */
        WORKING,
        /**
         * The clean-up's offer (D.b step 3), after the takeover's "done": the family groups as rows, none ticked
         * ({@link #cleanupModel()}, {@link #ticked}); "Keep everything" · "Switch them off". Back does nothing: the offer
         * stays until it is answered.
         */
        CLEANUP,
        /** The setup helper is off; "Restart the TV once", then open OwnYourTV again: "Restart now". */
        RESTART,
        /**
         * All is well, switch debugging off ({@link #debuggingStillOn()}, {@link #waiting()}): "Keep it on" · "Switch it
         * off". Once debugging is proved off ({@link #debuggingOff()}) it stays, with "Close" only.
         */
        DONE,
        /** The TV's own Home is back ({@link #reason()}, {@link #putBackStopped()}): "Close". */
        PUT_BACK,
        /** From Launcher settings: put the TV's own Home back? "Not now" · "Put it back". */
        PUT_BACK_CONFIRM,
        /** The dialog is to close; no event changes anything any more. */
        FINISHED
    }

    /** What the dialog's host must do. */
    public enum Effect {
        /** Open the TV's Developer options (or Settings). */
        OPEN_SETTINGS,
        /** Watch for the port 127.0.0.1:5555 to open, and report it with {@link #onPort}. */
        WATCH_PORT,
        /** Start a new numbered connection attempt with the whole key; report {@link #onConnected} or {@link #onNotAllowed}. */
        CONNECT,
        /** Give the current attempt up (close its socket); its late answer is thrown away. */
        CANCEL_ATTEMPT,
        /** Close and connect again, to prove the key is remembered; report {@link #onKeyProved} or {@link #onNotAllowed}. */
        PROVE_KEY,
        /**
         * Read the TV and decide; report {@link #onDecision}. With {@link #recordUnreadable()}, report
         * {@link #onUnreadableChecked} first ({@link HomeSetupRules#mayDiscardUnreadable} on the facts read).
         */
        READ_AND_DECIDE,
        /** Discard the unreadable record ({@link HomeSetupRun#discardUnreadable}); report {@link #onDiscarded}. */
        DISCARD_RECORD,
        /** Remember "Cannot" so that it is not offered again. */
        REMEMBER_CANNOT,
        /** Run the takeover; report {@link #onRunEnded}. */
        RUN_TAKEOVER,
        /** Run the put-back; report {@link #onRunEnded}. */
        RUN_PUT_BACK,
        /**
         * Run the clean-up with {@link #tickedGroups()}, connecting first with the remembered key when no connection is
         * open (as {@link #RECOVER}: a closed port reports {@link #onPort onPort(false)}, a TV that does not let the app
         * in {@link #onNotAllowed onNotAllowed(REFUSED)}); report {@link #onRunEnded}.
         */
        RUN_CLEANUP,
        /** Write "kept" in the clean-up's record: it is not offered again. */
        KEEP_EVERYTHING,
        /**
         * Connect with the remembered key (a numbered attempt, as {@link #CONNECT}; an open, proved connection is used
         * as it is) and run {@link HomeSetupRun#recover}; report {@link #onRunEnded}. If the port is closed, report
         * {@link #onPort onPort(false)}; if the TV does not let the app in, report
         * {@link #onNotAllowed onNotAllowed(REFUSED)}.
         */
        RECOVER,
        /**
         * Restart the TV through the connection ({@link HomeSetupRun#restart}), connecting first with the remembered
         * key when no connection is open (a dialog opened again on Restart has none; a numbered attempt, as
         * {@link #CONNECT}). Report {@link #onRunEnded}; if the port is closed report {@link #onPort onPort(false)};
         * if the TV does not let the app in report {@link #onNotAllowed}.
         */
        RESTART_TV,
        /** Wait, switch debugging off, prove it; report {@link #onDebuggingOff}. */
        SWITCH_DEBUGGING_OFF,
        /** Prove debugging off again; report {@link #onDebuggingOff}. */
        CHECK_DEBUGGING_OFF,
        /** Delete the key's two files. */
        DELETE_KEY,
        /** Mark the result as seen in the record. */
        MARK_SEEN,
        /** Close the dialog. */
        FINISH
    }

    /** How the TV did not allow the connection. */
    public enum NotAllowed {
        /** Cancel, or no answer: noticed by the dialog (focus lost, back, then silence) or the attempt's time limit. */
        REFUSED,
        /** Allowed once, but "Always allow" was not ticked: the TV asked again for the second connection. */
        TICK_MISSING
    }

    /** Why the dialog opens. */
    public enum Start {
        /** A new offer, or the settings row "Set up as Home". */
        OFFER,
        /** The settings row "Put the TV's home screen back". */
        PUT_BACK_REQUEST
    }

    /**
     * What the dialog is for: a takeover, the TV's own Home back (it needs the same connection first), or an unfinished
     * run taken up again (the switch after the restart, or an interrupted run).
     */
    private enum Purpose {
        TAKE_OVER,
        PUT_BACK,
        RESUME,
        /** "Restart now" was pressed and the connection for it has to be made again first. */
        RESTART,
        /** "Switch them off" was pressed and the connection for it has to be made first (a resumed offer). */
        CLEANUP
    }

    /** Why the assistant cannot go on, for {@link Step#CANNOT}: the rules' reasons and the run's own. */
    public enum Why {
        TOO_OLD,
        REFUSED_DEVICE,
        UNKNOWN_HOME,
        HELPER_IS_HOME,
        CHOOSER_NOT_ONE,
        BAD_COMPONENT,
        NOT_A_CANDIDATE,
        /** The saved record cannot be read: nothing was changed; the two ways back are named. */
        RECORD_UNREADABLE,
        /** The run stopped before anything was switched off ({@link #restartAdvised()} when OwnYourTV was started). */
        STOPPED,
        /** The connection broke part way: the app finishes or undoes the run once it can connect again. */
        INTERRUPTED,
        /** Put back asked for, but Setup did not take this TV over: the computer route puts it back. */
        NOT_TAKEN_OVER,
        /**
         * After the restart the setup helper was on again: this TV switches it back on at boot. Nothing else was
         * changed; the run has remembered "Cannot" already.
         */
        HELPER_CAME_BACK
    }

    private static final List<Effect> NONE = Collections.emptyList();

    private Step step;
    private Purpose purpose = Purpose.TAKE_OVER;
    private boolean waiting;
    private NotAllowed notAllowed;
    private HomeSetupRules.Wifi wifi;
    private Why cannot;
    private boolean restartAdvised;
    private boolean helperOff;
    private boolean debuggingStillOn;
    /** On Done: debugging was proved off; the key is gone and the result seen, and only "Close" (or Back) is left. */
    private boolean debuggingOff;
    private HomeSetupState.Reason reason;
    private boolean putBackStopped;
    /** The saved record cannot be read: nothing goes on until the facts show it may be discarded. */
    private boolean recordUnreadable;
    /** A {@link Effect#RECOVER} is under way: its connection's failures move the dialog to Debugging or Not allowed. */
    private boolean recovering;
    /** On Restart: "Restart now" was pressed, and its connection or the TV's going down is awaited. */
    private boolean restarting;
    /** On Restart: the TV was not restarted because the setup helper's screen had the focus. */
    private boolean restartRefused;
    /**
     * On Restart: the restart did not happen for an ordinary cause (the connection failed before it was asked for, or
     * the host's time limit passed with the app still alive), and "Restart now" is offered again.
     */
    private boolean restartNotDone;
    /** The effects to carry out right after the machine was made ({@link #startEffects()}). */
    private List<Effect> startEffects = NONE;
    /** The clean-up's record as last given by the host. */
    private CleanupState cleanup = CleanupState.EMPTY;
    /** The tagged model of this TV, or null. */
    private CleanupModels.Model model;
    /** On {@link Step#CLEANUP}: each family group's tick, in the model's order. */
    private boolean[] ticks = new boolean[0];
    /** A clean-up ended in this session's run: Done shows its counts (never an older record's). */
    private boolean cleanedHere;

    private HomeSetupSteps(Step first) {
        this.step = first;
    }

    /** A dialog opened by the viewer or offered by Home, with no run going and no result unseen. */
    public static HomeSetupSteps start(Start why) {
        return start(why, false);
    }

    /**
     * As {@link #start(Start)}, the viewer having opened it. With {@code recordUnreadable} the way goes on to the
     * connection and the facts, and only then is it decided whether the record may be discarded
     * ({@link #onUnreadableChecked}); a put-back asked for cannot be done without the record (Cannot at once).
     */
    public static HomeSetupSteps start(Start why, boolean recordUnreadable) {
        return start(why, recordUnreadable, CleanupState.EMPTY, null);
    }

    /**
     * As {@link #start(Start, boolean)}, with the clean-up's record ({@code cleanup}) and this TV's tagged model
     * ({@code model}, or null): the put-back's confirmation then says that the switched-off apps come back.
     */
    public static HomeSetupSteps start(Start why, boolean recordUnreadable, CleanupState cleanup,
                                       CleanupModels.Model model) {
        HomeSetupSteps steps = started(why, recordUnreadable);
        steps.cleanup = cleanup;
        steps.model = model;
        return steps;
    }

    private static HomeSetupSteps started(Start why, boolean recordUnreadable) {
        if (recordUnreadable && why == Start.PUT_BACK_REQUEST) {
            HomeSetupSteps steps = new HomeSetupSteps(Step.CANNOT);
            steps.cannot = Why.RECORD_UNREADABLE;
            return steps;
        }
        HomeSetupSteps steps = new HomeSetupSteps(why == Start.PUT_BACK_REQUEST ? Step.PUT_BACK_CONFIRM : Step.INTRO);
        if (why == Start.PUT_BACK_REQUEST) steps.purpose = Purpose.PUT_BACK;
        steps.recordUnreadable = recordUnreadable;
        return steps;
    }

    /**
     * A dialog opened again from the record: a run's result, a run still going, or an unfinished run to take up again.
     * Returns null when the record asks for no dialog of its own (no run, nothing unseen): the host then starts with
     * {@link #start}.
     *
     * <ul>
     *   <li>"Helper off" in this same boot: Restart (the restart is still to come).</li>
     *   <li>Any other unfinished run ("helper off" after the restart, "prepared", "switching off", or a "putting back"
     *       whose result was seen): Working, and {@link #startEffects()} is {@link Effect#RECOVER}.</li>
     *   <li>"Done" unseen: Done. "Put back" or "putting back" unseen: Put back.</li>
     * </ul>
     *
     * @param running   true while the host's worker runs a part of the sequence (recovery included)
     * @param bootCount the TV's boot count now ({@code Settings.Global.BOOT_COUNT}), or {@link HomeSetupState#NONE}
     */
    public static HomeSetupSteps resume(HomeSetupState state, boolean running, long bootCount) {
        return resume(state, running, bootCount, CleanupState.EMPTY, null);
    }

    /**
     * As {@link #resume(HomeSetupState, boolean, long)}, with the clean-up (D.b step 3): an unfinished clean-up or
     * clean-up put-back is taken up again as any unfinished run ({@link Effect#RECOVER}); an offer not answered comes
     * back before Done; Done shows the clean-up's counts; Put back says when the notes were lost.
     *
     * @param cleanup the clean-up's record
     * @param model   this TV's tagged model, or null
     */
    public static HomeSetupSteps resume(HomeSetupState state, boolean running, long bootCount, CleanupState cleanup,
                                        CleanupModels.Model model) {
        HomeSetupSteps steps = resumed(state, running, bootCount, cleanup, model);
        if (steps != null) {
            steps.cleanup = cleanup;
            steps.model = model;
        }
        return steps;
    }

    private static HomeSetupSteps resumed(HomeSetupState state, boolean running, long bootCount,
                                          CleanupState cleanup, CleanupModels.Model model) {
        if (running) return new HomeSetupSteps(Step.WORKING);
        // Unreadable: the way through the connection to the facts first; nothing is discarded unless they allow it.
        if (!state.readable()) return start(Start.OFFER, true);
        HomeSetupState.Journal journal = state.journal();
        if (journal == HomeSetupState.Journal.HELPER_OFF
                && !HomeSetupRules.restarted(state.bootCount(), bootCount)) {
            return new HomeSetupSteps(Step.RESTART);
        }
        if ((journal == HomeSetupState.Journal.PUT_BACK || journal == HomeSetupState.Journal.PUTTING_BACK)
                && state.unseen()) {
            HomeSetupSteps steps = new HomeSetupSteps(Step.PUT_BACK);
            steps.reason = state.reason();
            steps.putBackStopped = journal == HomeSetupState.Journal.PUTTING_BACK;
            return steps;
        }
        if (state.unfinished() || cleanup.unfinished() && journal == HomeSetupState.Journal.DONE) {
            HomeSetupSteps steps = new HomeSetupSteps(Step.WORKING);
            steps.purpose = Purpose.RESUME;
            steps.recovering = true;
            steps.startEffects = effects(Effect.RECOVER);
            return steps;
        }
        if (journal == HomeSetupState.Journal.DONE && offers(cleanup, model)) {
            HomeSetupSteps steps = new HomeSetupSteps(Step.CLEANUP);
            steps.ticks = new boolean[model.family().size()];
            return steps;
        }
        if (journal == HomeSetupState.Journal.DONE && state.unseen()) return new HomeSetupSteps(Step.DONE);
        return null;
    }

    /**
     * The record offers the clean-up, for this TV's own tagged model ({@code model}, or null): an offer is shown and
     * holds Home only then.
     */
    public static boolean offers(CleanupState cleanup, CleanupModels.Model model) {
        return cleanup.offered() && model != null && model.folder().equals(cleanup.folder());
    }

    /**
     * The effects to carry out right after the machine was made: {@link Effect#RECOVER} for an unfinished run taken up
     * again by {@link #resume}, none otherwise. Given once: a second call returns none.
     */
    public List<Effect> startEffects() {
        List<Effect> out = startEffects;
        startEffects = NONE;
        return out;
    }

    public Step step() {
        return step;
    }

    /** True while the saved record cannot be read and has not been discarded. */
    public boolean recordUnreadable() {
        return recordUnreadable;
    }

    /** On {@link Step#ALLOW}: the TV is asking (a connection attempt is open). On {@link Step#DONE}: debugging is being switched off. */
    public boolean waiting() {
        return waiting;
    }

    /** On {@link Step#NOT_ALLOWED}: how; null on every other step. */
    public NotAllowed notAllowed() {
        return step == Step.NOT_ALLOWED ? notAllowed : null;
    }

    /** On {@link Step#WIFI}: why; null on every other step. */
    public HomeSetupRules.Wifi wifi() {
        return step == Step.WIFI ? wifi : null;
    }

    /** On {@link Step#CANNOT}: why; null on every other step. */
    public Why cannot() {
        return step == Step.CANNOT ? cannot : null;
    }

    /** On {@link Step#CANNOT} after a run stopped: OwnYourTV was started as Home, so a restart of the TV is advised. */
    public boolean restartAdvised() {
        return step == Step.CANNOT && restartAdvised;
    }

    /** On {@link Step#CONFIRM}: the setup helper is switched off too (the casting warning). */
    public boolean helperOff() {
        return helperOff;
    }

    /** On {@link Step#DONE}: the port still answered; the viewer is asked to switch debugging off in the menu. */
    public boolean debuggingStillOn() {
        return step == Step.DONE && debuggingStillOn;
    }

    /** On {@link Step#DONE}: debugging was proved off; only "Close" is left. */
    public boolean debuggingOff() {
        return step == Step.DONE && debuggingOff;
    }

    /** On {@link Step#RESTART}: the restart was asked for and is awaited; "Restart now" is not offered meanwhile. */
    public boolean restarting() {
        return step == Step.RESTART && restarting;
    }

    /** On {@link Step#RESTART}: the TV was not restarted, the setup helper's screen had the focus. */
    public boolean restartRefused() {
        return step == Step.RESTART && restartRefused;
    }

    /**
     * On {@link Step#RESTART}: the restart did not happen for an ordinary cause (the connection failed before it was
     * asked for, or {@link #onRestartTimedOut}); "Restart now" is offered again. Not for a restart refused for safety,
     * which is {@link #restartRefused()}.
     */
    public boolean restartNotDone() {
        return step == Step.RESTART && restartNotDone;
    }

    /** On {@link Step#PUT_BACK}: why the TV's own Home was put back. */
    public HomeSetupState.Reason reason() {
        return step == Step.PUT_BACK ? reason : null;
    }

    /** On {@link Step#PUT_BACK}: the put-back stopped before it was verified (the setup helper may still be off). */
    public boolean putBackStopped() {
        return step == Step.PUT_BACK && putBackStopped;
    }

    /**
     * On {@link Step#PUT_BACK}, stopped in the clean-up's part (an app stayed off; Home is still OwnYourTV's): the
     * settings row reads "Put the TV's home screen back", and pressing it tries again.
     */
    public boolean putBackStoppedInCleanup() {
        return putBackStopped() && cleanup.readable() && cleanup.journal() == CleanupState.Journal.PUTTING_BACK;
    }

    /**
     * On {@link Step#PUT_BACK}, finished: the clean-up's record could not be read, so some apps may still be off
     * (board 11f).
     */
    public boolean notesLost() {
        return step == Step.PUT_BACK && !putBackStopped && cleanup.readable() && cleanup.notesLost();
    }

    /** On {@link Step#PUT_BACK_CONFIRM}: the clean-up switched apps off here; they come back too (board 11e). */
    public boolean cleanedUp() {
        return step == Step.PUT_BACK_CONFIRM && cleanup.cleanedUp();
    }

    /** On {@link Step#CLEANUP}: this TV's tagged model (its list's size and its family groups); null elsewhere. */
    public CleanupModels.Model cleanupModel() {
        return step == Step.CLEANUP ? model : null;
    }

    /** On {@link Step#CLEANUP}: whether the family group at {@code index} (the model's order) is ticked. */
    public boolean ticked(int index) {
        return step == Step.CLEANUP && index >= 0 && index < ticks.length && ticks[index];
    }

    /** The ticked family groups' ids, in the model's order: what "Switch them off" adds to the list. */
    public List<String> tickedGroups() {
        List<String> out = new ArrayList<>();
        if (model == null) return out;
        for (int i = 0; i < ticks.length && i < model.family().size(); i++) {
            if (ticks[i]) out.add(model.family().get(i).id());
        }
        return out;
    }

    /** On {@link Step#DONE}: how many apps the clean-up of this session's run switched off; -1 when none ran. */
    public int cleanedOff() {
        return step == Step.DONE && cleanedHere && cleanup.readable() && cleanup.journal() == CleanupState.Journal.DONE
                ? cleanup.off() : -1;
    }

    /** On {@link Step#DONE} after the clean-up: how many apps of its list stayed on; -1 when it did not run. */
    public int cleanupRefused() {
        return cleanedOff() < 0 ? -1 : cleanup.refused();
    }

    // ---- The viewer's presses ----

    /** "Continue" on Intro and on Allow. */
    public List<Effect> onContinue() {
        switch (step) {
            case INTRO:
                step = Step.DEBUGGING;
                return effects(Effect.WATCH_PORT);
            case ALLOW:
                if (waiting) return NONE;
                return connect();
            default:
                return NONE;
        }
    }

    /** A row of the clean-up's offer: its tick flips; nothing else changes. */
    public List<Effect> onToggle(int index) {
        if (step != Step.CLEANUP || index < 0 || index >= ticks.length) return NONE;
        ticks[index] = !ticks[index];
        return NONE;
    }

    /** "Keep everything" on the clean-up's offer: nothing is switched off, not offered again, Done as without it. */
    public List<Effect> onKeepEverything() {
        if (step != Step.CLEANUP) return NONE;
        step = Step.DONE;
        return effects(Effect.KEEP_EVERYTHING);
    }

    /**
     * "Switch them off" on the clean-up's offer: the clean-up runs, after a connection with the remembered key when
     * none is open; a connection that cannot be made goes through Debugging and Allow, and the run follows by itself
     * once the key is proved.
     */
    public List<Effect> onSwitchThemOff() {
        if (step != Step.CLEANUP) return NONE;
        step = Step.WORKING;
        purpose = Purpose.CLEANUP;
        recovering = true;
        return effects(Effect.RUN_CLEANUP);
    }

    /** "Not now" on Intro, Confirm and the put-back confirmation: the dialog closes, nothing changed. */
    public List<Effect> onNotNow() {
        if (step != Step.INTRO && step != Step.CONFIRM && step != Step.PUT_BACK_CONFIRM) return NONE;
        return finish();
    }

    /** "Put it back" on the put-back confirmation: the same connection steps first. */
    public List<Effect> onPutBackConfirmed() {
        if (step != Step.PUT_BACK_CONFIRM) return NONE;
        step = Step.DEBUGGING;
        return effects(Effect.WATCH_PORT);
    }

    /** "Open Settings" on Debugging. */
    public List<Effect> onOpenSettings() {
        return step == Step.DEBUGGING ? effects(Effect.OPEN_SETTINGS) : NONE;
    }

    /** "Try again" on Not allowed. */
    public List<Effect> onTryAgain() {
        return step == Step.NOT_ALLOWED ? connect() : NONE;
    }

    /** "Check again" on Wi-Fi: the TV is read again. */
    public List<Effect> onCheckAgain() {
        if (step == Step.WIFI) return effects(Effect.READ_AND_DECIDE);
        if (step == Step.DONE && debuggingStillOn && !waiting && !debuggingOff) {
            waiting = true;
            return effects(Effect.CHECK_DEBUGGING_OFF);
        }
        return NONE;
    }

    /** "Make OwnYourTV my Home" on Confirm: the viewer's yes that PROMPT.md asks for before the batch. */
    public List<Effect> onConfirm() {
        if (step != Step.CONFIRM) return NONE;
        step = Step.WORKING;
        return effects(Effect.RUN_TAKEOVER);
    }

    /**
     * "Restart now". The restart needs a connection: when there is none and it cannot be made, the way goes through
     * Debugging and Allow ({@link #onPort}, {@link #onNotAllowed}) and the restart is asked for again by itself once
     * the key is proved.
     */
    public List<Effect> onRestartNow() {
        if (step != Step.RESTART || restarting) return NONE;
        restarting = true;
        restartRefused = false;
        restartNotDone = false;
        return effects(Effect.RESTART_TV);
    }

    /** "Switch it off" on Done. */
    public List<Effect> onSwitchItOff() {
        if (step != Step.DONE || waiting || debuggingOff) return NONE;
        waiting = true;
        return effects(Effect.SWITCH_DEBUGGING_OFF);
    }

    /** "Keep it on" on Done: debugging stays on; the key is deleted all the same, and the dialog closes. */
    public List<Effect> onKeepItOn() {
        if (step != Step.DONE || waiting || debuggingOff) return NONE;
        step = Step.FINISHED;
        return effects(Effect.DELETE_KEY, Effect.MARK_SEEN, Effect.FINISH);
    }

    /** "Close" on Cannot, on Put back, and on Done once debugging is proved off. */
    public List<Effect> onClose() {
        switch (step) {
            case DONE:
                return debuggingOff ? finish() : NONE;
            case CANNOT:
                step = Step.FINISHED;
                // Only the rules' reasons are remembered here; the run remembered HELPER_CAME_BACK itself.
                return cannot == Why.RECORD_UNREADABLE || cannot == Why.INTERRUPTED || cannot == Why.STOPPED
                        || cannot == Why.NOT_TAKEN_OVER || cannot == Why.HELPER_CAME_BACK
                        ? effects(Effect.FINISH) : effects(Effect.REMEMBER_CANNOT, Effect.FINISH);
            case PUT_BACK:
                step = Step.FINISHED;
                return effects(Effect.MARK_SEEN, Effect.FINISH);
            default:
                return NONE;
        }
    }

    /**
     * The Back key and the "Back" buttons. Nothing while the run works, and nothing on Restart and Done (their
     * results stay until the viewer picks a button), except on Done once debugging is proved off, where it closes as
     * "Close" does. Otherwise one step back, giving up a waiting connection attempt; from the first step it closes.
     */
    public List<Effect> onBack() {
        switch (step) {
            case DONE:
                return debuggingOff ? finish() : NONE;
            case WORKING:
            case RESTART:
            case CLEANUP:
            case FINISHED:
                return NONE;
            case DEBUGGING:
                if (purpose == Purpose.CLEANUP) {
                    // The offer is still to be answered: back to it.
                    step = Step.CLEANUP;
                    return NONE;
                }
                if (purpose == Purpose.RESTART) {
                    // The restart is still to come: back to its step, which stays until the TV restarts.
                    step = Step.RESTART;
                    return NONE;
                }
                if (purpose == Purpose.RESUME) return finish();
                step = purpose == Purpose.PUT_BACK ? Step.PUT_BACK_CONFIRM : Step.INTRO;
                return NONE;
            case ALLOW:
                if (waiting) {
                    waiting = false;
                    step = Step.DEBUGGING;
                    return effects(Effect.CANCEL_ATTEMPT, Effect.WATCH_PORT);
                }
                step = Step.DEBUGGING;
                return effects(Effect.WATCH_PORT);
            case NOT_ALLOWED:
                step = Step.ALLOW;
                return NONE;
            case WIFI:
            case CONFIRM:
            case INTRO:
            case PUT_BACK_CONFIRM:
                return finish();
            case CANNOT:
            case PUT_BACK:
            default:
                return onClose();
        }
    }

    // ---- What the host found ----

    /**
     * Port 127.0.0.1:5555 open (debugging on) or closed. Open moves Debugging on; closed sends Allow back, and a
     * recovery that found it closed to Debugging.
     */
    public List<Effect> onPort(boolean open) {
        if (!open && step == Step.WORKING && recovering) {
            recovering = false;
            step = Step.DEBUGGING;
            return effects(Effect.WATCH_PORT);
        }
        if (!open && step == Step.RESTART && restarting) {
            restarting = false;
            purpose = Purpose.RESTART;
            step = Step.DEBUGGING;
            return effects(Effect.WATCH_PORT);
        }
        if (open && step == Step.DEBUGGING) {
            step = Step.ALLOW;
            waiting = false;
            return NONE;
        }
        if (!open && (step == Step.ALLOW || step == Step.NOT_ALLOWED)) {
            boolean wasWaiting = waiting;
            waiting = false;
            step = Step.DEBUGGING;
            return wasWaiting ? effects(Effect.CANCEL_ATTEMPT, Effect.WATCH_PORT) : effects(Effect.WATCH_PORT);
        }
        return NONE;
    }

    /** The first connection was allowed: it is closed and made again, to prove "Always allow" was ticked. */
    public List<Effect> onConnected() {
        if (step != Step.ALLOW || !waiting) return NONE;
        return effects(Effect.PROVE_KEY);
    }

    /** The second connection got in without a question: the key is remembered. */
    public List<Effect> onKeyProved() {
        if (step != Step.ALLOW || !waiting) return NONE;
        waiting = false;
        if (purpose == Purpose.PUT_BACK) {
            step = Step.WORKING;
            return effects(Effect.RUN_PUT_BACK);
        }
        if (purpose == Purpose.RESUME) {
            step = Step.WORKING;
            recovering = true;
            return effects(Effect.RECOVER);
        }
        if (purpose == Purpose.CLEANUP) {
            step = Step.WORKING;
            recovering = true;
            return effects(Effect.RUN_CLEANUP);
        }
        if (purpose == Purpose.RESTART) {
            // The viewer pressed "Restart now" before the connection had to be made again: it goes on from there.
            step = Step.RESTART;
            restarting = true;
            return effects(Effect.RESTART_TV);
        }
        step = Step.WORKING;
        return effects(Effect.READ_AND_DECIDE);
    }

    /**
     * The attempt was refused, unanswered, or the TV asked again; the host has closed it. Also a recovery's connection
     * that the TV did not let in.
     */
    public List<Effect> onNotAllowed(NotAllowed how) {
        if (step == Step.WORKING && recovering) {
            recovering = false;
            notAllowed = how;
            step = Step.NOT_ALLOWED;
            return NONE;
        }
        if (step == Step.RESTART && restarting) {
            restarting = false;
            purpose = Purpose.RESTART;
            notAllowed = how;
            step = Step.NOT_ALLOWED;
            return NONE;
        }
        if (step != Step.ALLOW || !waiting) return NONE;
        waiting = false;
        notAllowed = how;
        step = Step.NOT_ALLOWED;
        return NONE;
    }

    /**
     * With an unreadable record, after the facts were read: {@link HomeSetupRules#mayDiscardUnreadable}'s answer.
     * Allowed: the record is discarded ({@link Effect#DISCARD_RECORD}). Otherwise "Cannot", the record unreadable,
     * nothing changed.
     */
    public List<Effect> onUnreadableChecked(boolean mayDiscard) {
        if (step != Step.WORKING || !recordUnreadable) return NONE;
        return mayDiscard ? effects(Effect.DISCARD_RECORD) : cannot(Why.RECORD_UNREADABLE);
    }

    /** The answer to {@link Effect#DISCARD_RECORD}: discarded, the run starts over from the facts; else "Cannot". */
    public List<Effect> onDiscarded(boolean discarded) {
        if (step != Step.WORKING || !recordUnreadable) return NONE;
        if (!discarded) return cannot(Why.RECORD_UNREADABLE);
        recordUnreadable = false;
        return effects(Effect.READ_AND_DECIDE);
    }

    /**
     * The rules' decision ({@link HomeSetupRules#decide}), while reading or on Wi-Fi's "Check again". Ignored while
     * the record is unreadable and not discarded.
     */
    public List<Effect> onDecision(HomeSetupRules.Decision decision) {
        if (step != Step.WORKING && step != Step.WIFI || recordUnreadable) return NONE;
        switch (decision.kind()) {
            case GO:
                helperOff = decision.go().helperOff();
                step = Step.CONFIRM;
                return NONE;
            case ALREADY_HOME:
                step = Step.DONE;
                return NONE;
            case WIFI_BLOCKED:
                wifi = decision.wifi();
                step = Step.WIFI;
                return NONE;
            case CANNOT:
            default:
                return cannot(why(decision.cannot()));
        }
    }

    /**
     * A run ended ({@link HomeSetupRun}'s outcome); {@code state} is the record afterwards. While an unfinished run is
     * taken up again, "reset" and "offer again" start over from the facts (the viewer confirms again), and "nothing"
     * closes the dialog.
     */
    public List<Effect> onRunEnded(HomeSetupRun.Outcome outcome, HomeSetupState state) {
        return onRunEnded(outcome, state, cleanup);
    }

    /**
     * As {@link #onRunEnded(HomeSetupRun.Outcome, HomeSetupState)}, with the clean-up's record afterwards: a "done" of
     * the takeover offers the clean-up when the record offers it for this TV's model; a clean-up's end goes to Done.
     */
    public List<Effect> onRunEnded(HomeSetupRun.Outcome outcome, HomeSetupState state, CleanupState cleanupAfter) {
        cleanup = cleanupAfter;
        if (step == Step.RESTART) return onRestartEnded(outcome);
        if (step != Step.WORKING) return NONE;
        boolean resuming = purpose == Purpose.RESUME;
        recovering = false;
        switch (outcome) {
            case RESTART_PENDING:
                step = Step.RESTART;
                return NONE;
            case DONE:
                if (offers(cleanup, model)) {
                    step = Step.CLEANUP;
                    ticks = new boolean[model.family().size()];
                    return NONE;
                }
                step = Step.DONE;
                return NONE;
            case CLEANED:
                cleanedHere = true;
                step = Step.DONE;
                return NONE;
            case CLEANUP_REFUSED:
                step = Step.DONE;
                return NONE;
            case HELPER_CAME_BACK:
                return cannot(Why.HELPER_CAME_BACK);
            case RESET:
            case OFFER_AGAIN:
                if (!resuming) return cannot(Why.INTERRUPTED);
                purpose = Purpose.TAKE_OVER;
                step = Step.WORKING;
                return effects(Effect.READ_AND_DECIDE);
            case PUT_BACK:
            case PUT_BACK_STOPPED:
            case PUT_BACK_NOT_VERIFIED:
            case PUT_BACK_HELPER_NOT_ON:
                step = Step.PUT_BACK;
                reason = state.reason();
                putBackStopped = outcome != HomeSetupRun.Outcome.PUT_BACK;
                return NONE;
            case STOPPED:
                restartAdvised = true;
                return cannot(Why.STOPPED);
            case NOT_STARTED:
                return cannot(Why.STOPPED);
            case UNREADABLE:
                return cannot(Why.RECORD_UNREADABLE);
            case DISCARDED:
                return onDiscarded(true);
            case NOTHING:
                return purpose == Purpose.PUT_BACK ? cannot(Why.NOT_TAKEN_OVER) : finish();
            case INTERRUPTED:
            default:
                return cannot(Why.INTERRUPTED);
        }
    }

    /**
     * What {@link HomeSetupRun#restart} answered, on Restart after "Restart now"; nothing else is waited for there.
     * Asked for: the step stays while the TV goes down. Refused, or the connection failed before it was asked: the
     * step stays and "Restart now" can be pressed again.
     */
    private List<Effect> onRestartEnded(HomeSetupRun.Outcome outcome) {
        if (!restarting) return NONE;
        switch (outcome) {
            case RESTARTING:
                return NONE;
            case RESTART_REFUSED:
                restarting = false;
                restartRefused = true;
                return NONE;
            case INTERRUPTED:
                restarting = false;
                restartNotDone = true;
                return NONE;
            default:
                return NONE;
        }
    }

    /**
     * The host's time limit after "Restart now": the restart was asked for and the app is still alive, so the TV did
     * not restart. The step says so and "Restart now" is offered again.
     */
    public List<Effect> onRestartTimedOut() {
        if (step != Step.RESTART || !restarting) return NONE;
        restarting = false;
        restartNotDone = true;
        return NONE;
    }

    /**
     * The proof of debugging off ({@link HomeSetupRules#debuggingOff}). Proved: the key goes and the result is seen, and
     * Done stays with {@link #debuggingOff()} ("USB debugging is off." and "Close").
     */
    public List<Effect> onDebuggingOff(HomeSetupRules.Debugging result) {
        if (step != Step.DONE || !waiting) return NONE;
        waiting = false;
        if (result == HomeSetupRules.Debugging.PROVED_OFF) {
            debuggingStillOn = false;
            debuggingOff = true;
            return effects(Effect.DELETE_KEY, Effect.MARK_SEEN);
        }
        debuggingStillOn = true;
        return NONE;
    }

    // ---- helpers ----

    private List<Effect> connect() {
        step = Step.ALLOW;
        waiting = true;
        return effects(Effect.CONNECT);
    }

    private List<Effect> cannot(Why why) {
        cannot = why;
        step = Step.CANNOT;
        return NONE;
    }

    private List<Effect> finish() {
        step = Step.FINISHED;
        return effects(Effect.FINISH);
    }

    private static Why why(HomeSetupRules.Cannot cannot) {
        return cannot == null ? Why.UNKNOWN_HOME : Why.valueOf(cannot.name());
    }

    private static List<Effect> effects(Effect... effects) {
        return Collections.unmodifiableList(Arrays.asList(effects));
    }
}

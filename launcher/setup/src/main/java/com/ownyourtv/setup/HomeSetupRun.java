package com.ownyourtv.setup;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Carries the assistant's sequence out on the TV, through a {@link Shell} the caller opened (it never opens a
 * connection itself): the computer route's commands and checks (PROMPT.md steps 5c to 5h and 7, "Put everything back"
 * step 3, launcher/build-and-install.sh), in its order, with the record written before each part
 * ({@link HomeSetupStore}). Every decision is {@link HomeSetupRules}'s; every command line is
 * {@link HomeSetupCommands}'s. Every run has the viewer at the dialog.
 *
 * <ul>
 *   <li>{@link #takeOver}: save the TV's state ("prepared"), the start check, the permissions (given, and read back)
 *       and the compile. Then, on a TV where the setup helper has to be proved off across a restart
 *       ({@link HomeSetupRules.Go#restartFirst}), the setup helper alone: switched off, read back, a wait, "helper
 *       off" with the boot count, and the restart is pending (the stock launcher is still on). On every other TV the
 *       switch at once: "switching off", the guarded line, the checks, "done". A failure before the guarded line
 *       switches nothing off for good; any failure from it on puts the TV's own Home back.</li>
 *   <li>{@link #recover}: an interrupted run, and the switch after the restart, as {@link HomeSetupRules#recover}
 *       says. The permissions are read back here too, so every "done" has checked them.</li>
 *   <li>{@link #putBack}: the stock launcher on and set as Home, <b>verified before the setup helper is switched on
 *       again</b> (otherwise the run stops with the helper still off, a working TV), then the helper on and Home set
 *       again, and the checks.</li>
 *   <li>{@link #restart} and {@link #switchDebuggingOff}: PROMPT.md step 7, through the connection.</li>
 * </ul>
 *
 * <p>Departures from the computer route, each for a reason: no {@code am force-stop} of our own app before the start
 * check (it would end the assistant itself); the setup helper switched off alone and a restart before the stock
 * launcher goes (a TV whose firmware switches the helper back on at boot then comes up on its own Home); the guarded
 * line instead of 5f's plain batch (its guard keeps the stock launcher on while the setup helper could take Home); the
 * start check also wants an {@code Activity:} line naming our Home; and the focused app is checked after the switch
 * (docs/TROUBLESHOOTING.md: the ground truth).
 *
 * <p>Blocking: the host gives it its one worker thread, the store's one writer. Every line of the log is written here,
 * under {@value #LOG_TAG}, in plain words: what was done and how it ended. Never a key, never a command's output,
 * never an exception's class name.
 */
public final class HomeSetupRun {
    /** The log tag of every line about the setup assistant. */
    public static final String LOG_TAG = "oytv-setup";
    /**
     * PROMPT.md step 7: Android writes package changes to storage a few seconds after the last one. Waited before the
     * restart is pending (a restart before that could lose the setup helper's switch-off, and the permissions), and by
     * the host before debugging is switched off.
     */
    public static final long WAIT_FOR_PACKAGE_WRITES_MS = 15_000;

    /** What the run is doing, for the dialog's progress. */
    public enum Stage {
        /** Saving the TV's state before any change. */
        SAVING,
        /** Starting OwnYourTV as Home, before anything is switched off (and again after the restart). */
        START_CHECK,
        /** The location permission, "install unknown apps" and {@code WRITE_SECURE_SETTINGS}. */
        PERMISSIONS,
        /** Compiling the launcher ahead of time. */
        COMPILE,
        /** Switching off the setup helper, before the restart. */
        SWITCHING_OFF_HELPER,
        /** The guarded line: switching the stock launcher off and setting Home. */
        SWITCHING,
        /** Checking who is Home now. */
        VERIFYING,
        /** Putting the TV's own Home back (the clean-up's part first). */
        PUTTING_BACK,
        /** The clean-up (D.b step 3, {@link CleanupRun}): reading the TV and every guard. */
        CLEANUP_CHECKING,
        /** The clean-up: the switch-offs and the read-back. */
        CLEANUP_SWITCHING,
        /** The clean-up: Home asked, set if forgotten, and checked (Home is started: a check). */
        CLEANUP_HOME,
        /** The clean-up: the remote's buttons. */
        CLEANUP_BUTTONS,
        /** The clean-up: the buttons read back, and the wait for Android's write. */
        CLEANUP_VERIFYING
    }

    /** Hears the run's progress, on the run's thread. */
    public interface Listener {
        void stage(Stage stage);
    }

    /**
     * OwnYourTV's three permissions, in the order they are given: the line that gives each, the line that asks the TV
     * whether it took, and how the answer reads. The constants' names are Android's, and the log's.
     */
    private enum Permission {
        ACCESS_FINE_LOCATION(HomeSetupCommands::grantLocation, HomeSetupCommands::readLocation,
                TvFactsReader::counted),
        REQUEST_INSTALL_PACKAGES(HomeSetupCommands::allowInstall, HomeSetupCommands::readInstall,
                TvFactsReader::installAllowed),
        WRITE_SECURE_SETTINGS(HomeSetupCommands::grantSecureSettings, HomeSetupCommands::readSecureSettings,
                TvFactsReader::counted);

        final Function<String, String> give;
        final Function<String, String> read;
        final Predicate<String> given;

        Permission(Function<String, String> give, Function<String, String> read, Predicate<String> given) {
            this.give = give;
            this.read = read;
            this.given = given;
        }
    }

    /** Waits; the run's one pause ({@link #WAIT_FOR_PACKAGE_WRITES_MS}). Tests give one that does not sleep. */
    @FunctionalInterface
    public interface Waiter {
        void waitFor(long ms) throws InterruptedException;
    }

    /** How a part ended. */
    public enum Outcome {
        /** Stopped before anything was started or changed (the record could not be written, or no boot count). */
        NOT_STARTED,
        /**
         * Stopped after the start check and before anything was switched off: nothing changed, but OwnYourTV was
         * started as Home, so the closing text asks for a restart (build-and-install.sh lines 146–148).
         */
        STOPPED,
        /** The TV's own Home is back and verified ({@link HomeSetupState#reason()} says why). */
        PUT_BACK,
        /** The stock launcher's Home could not be verified: the put-back stopped with the setup helper still off. */
        PUT_BACK_STOPPED,
        /** The setup helper is on again, and the last check did not show the stock Home. */
        PUT_BACK_NOT_VERIFIED,
        /**
         * The stock Home is back, but the setup helper, which was on before the first run, did not switch on: the
         * put-back is not finished (the record stays "putting back") and is tried again.
         */
        PUT_BACK_HELPER_NOT_ON,
        /** The connection broke (or the record could not be written) part way: the record says where; recovery goes on. */
        INTERRUPTED,
        /** OwnYourTV verified as Home and recorded: "done". */
        DONE,
        /** "Helper off", the setup helper seen off in this boot: the restart is still to come. */
        RESTART_PENDING,
        /** After the restart the setup helper was on again: "Cannot" remembered, the record back to "no run". */
        HELPER_CAME_BACK,
        /** "Prepared" with nothing switched off, or the helper on again before the restart: back to "no run". */
        RESET,
        /** "Done", and Home is a stock launcher again: Setup may be offered again. */
        OFFER_AGAIN,
        /** Nothing to do. */
        NOTHING,
        /** The record cannot be read: nothing was changed. */
        UNREADABLE,
        /** The record could not be read and was discarded (the TV showed nothing of ours to undo). */
        DISCARDED,
        /** The focused app is the setup helper's recovery screen: the TV was not restarted (docs/TROUBLESHOOTING.md). */
        RESTART_REFUSED,
        /** The restart was asked for. */
        RESTARTING,
        /** Debugging off was asked for (no answer is expected: ADB stops first); the host proves it. */
        DEBUGGING_OFF_SENT,
        /** Debugging off could not be asked for: the connection failed before. */
        DEBUGGING_OFF_NOT_SENT,
        /** The clean-up ended ({@link CleanupRun}): "done", its counts in its record. */
        CLEANED,
        /** A rule refused the clean-up before any change: nothing switched off, not offered again. */
        CLEANUP_REFUSED
    }

    private final Shell shell;
    private final HomeSetupStore store;
    private final String ours;
    private final String oursHome;
    private final Listener listener;
    private final Consumer<String> log;
    private final Waiter waiter;
    /** The clean-up's part (D.b step 3), or null where there is none. */
    private final CleanupRun cleanup;
    /** The TV as last read by this run (the takeover's facts, or recovery's): which model it is, for the offer. */
    private TvFacts readFacts;

    /**
     * @param ours     OwnYourTV's package (the host's own)
     * @param oursHome OwnYourTV's Home component
     */
    public HomeSetupRun(Shell shell, HomeSetupStore store, String ours, String oursHome, Listener listener) {
        this(shell, store, ours, oursHome, listener, (CleanupRun) null);
    }

    /**
     * With the clean-up ({@code cleanup}, over the same shell): the offer is written with "done", the put-back puts
     * the clean-up back first, and recovery finishes an interrupted clean-up or its put-back.
     */
    public HomeSetupRun(Shell shell, HomeSetupStore store, String ours, String oursHome, Listener listener,
                        CleanupRun cleanup) {
        this(shell, store, ours, oursHome, listener, line -> Log.i(LOG_TAG, line), Thread::sleep, cleanup);
    }

    HomeSetupRun(Shell shell, HomeSetupStore store, String ours, String oursHome, Listener listener,
                 Consumer<String> log, Waiter waiter) {
        this(shell, store, ours, oursHome, listener, log, waiter, null);
    }

    HomeSetupRun(Shell shell, HomeSetupStore store, String ours, String oursHome, Listener listener,
                 Consumer<String> log, Waiter waiter, CleanupRun cleanup) {
        this.cleanup = cleanup;
        this.shell = shell;
        this.store = store;
        this.ours = HomeSetupCommands.pkg(ours);
        this.oursHome = HomeSetupCommands.component(oursHome);
        if (!ours.equals(HomeSetupCommands.packageOf(oursHome))) throw new IllegalArgumentException("not our Home");
        this.listener = listener;
        this.log = log;
        this.waiter = waiter;
    }

    // ---- takeover ----

    /**
     * The takeover, after the viewer confirmed {@code go} ({@link HomeSetupRules#decide} on {@code facts}). Ends in
     * {@link Outcome#RESTART_PENDING} on a TV where the restart comes first ({@link HomeSetupRules.Go#restartFirst}),
     * otherwise in {@link Outcome#DONE} or a put-back.
     *
     * @param bootCount the TV's boot count now ({@code Settings.Global.BOOT_COUNT}), stored with "helper off"; when it
     *                  is {@link HomeSetupState#NONE} on a TV where the restart comes first, nothing is started (the
     *                  restart could never be proved)
     */
    public Outcome takeOver(HomeSetupRules.Go go, TvFacts facts, long bootCount) {
        if (go.restartFirst() && bootCount == HomeSetupState.NONE) {
            log.accept("takeover: not started, the TV's boot count cannot be read; a restart could not be proved");
            return Outcome.NOT_STARTED;
        }
        readFacts = facts;
        stage(Stage.SAVING);
        Map<String, HomeSetupState.PackageState> states = new LinkedHashMap<>();
        states.put(go.stock(), facts.stateOf(go.stock()));
        states.put(StockLaunchers.SETUP_HELPER, facts.stateOf(StockLaunchers.SETUP_HELPER));
        try {
            store.prepare(go.stock(), go.stockHome(), facts.home(), go.helperOff(), states);
        } catch (IOException notWritten) {
            log.accept("takeover: not started, the record was not written");
            return Outcome.NOT_STARTED;
        }
        String stopped;
        try {
            stopped = beforeSwitching();
        } catch (IOException lost) {
            stopped = "the connection failed (" + LogText.of(lost) + ")";
        }
        if (stopped != null) return stop(stopped);
        if (go.restartFirst()) return helperOff(go, bootCount);
        try {
            store.journal(HomeSetupState.Journal.SWITCHING_OFF);
        } catch (IOException notWritten) {
            return stop("the record was not written");
        }
        return switchAndVerify(go.stock(), "takeover");
    }

    /**
     * Steps 6 and 7: the start check, the permissions and the compile. Null when the run may go on, else why not: a
     * permission the TV refuses never stops it, a line that did not run does (the first two).
     */
    private String beforeSwitching() throws IOException {
        if (!startCheck()) return "the start check failed";
        stage(Stage.PERMISSIONS);
        if (!shell.run(HomeSetupCommands.grantLocation(ours)).output().contains(HomeSetupCommands.LOCATION_GRANTED)) {
            return "the location permission line did not answer";
        }
        if (!shell.run(HomeSetupCommands.allowInstall(ours)).output().contains(HomeSetupCommands.INSTALL_ALLOWED)) {
            return "the install permission line did not answer";
        }
        // Never a stop (docs/install/on-tv-setup.md step 6): without it there is no sponsored screensaver and nothing
        // else changes, and the launcher checks the permission itself when it needs it.
        if (!shell.run(HomeSetupCommands.grantSecureSettings(ours)).output()
                .contains(HomeSetupCommands.SECURE_SETTINGS_GRANTED)) {
            log.accept("secure settings: the permission line did not answer, going on");
        }
        checkPermissions();
        stage(Stage.COMPILE);
        // Only an optimisation, and the computer route does not check it either: a failure is logged, never a stop.
        if (!shell.run(HomeSetupCommands.compile(ours)).output().contains("Success")) {
            log.accept("compile: did not succeed, going on");
        }
        return null;
    }

    /**
     * Reads the three permissions back from the TV; a missing one is given once more and read again. What is missing
     * then is logged by name and the run goes on: the dialog's last page names it, from what the app itself holds
     * (docs/install/on-tv-setup.md step 6). An answer that cannot be read counts as missing.
     *
     * @throws IOException when the connection failed
     */
    private void checkPermissions() throws IOException {
        List<Permission> missing = missing(Arrays.asList(Permission.values()));
        if (missing.isEmpty()) {
            log.accept("permissions: all given");
            return;
        }
        log.accept("permissions: missing, given once more: " + names(missing));
        for (Permission permission : missing) shell.run(permission.give.apply(ours));
        missing = missing(missing);
        log.accept(missing.isEmpty() ? "permissions: all given at the second try"
                : "permissions: still missing, going on: " + names(missing));
    }

    /** Those of {@code asked} the TV does not say OwnYourTV has. */
    private List<Permission> missing(List<Permission> asked) throws IOException {
        List<Permission> out = new ArrayList<>();
        for (Permission permission : asked) {
            if (!permission.given.test(shell.run(permission.read.apply(ours)).output())) out.add(permission);
        }
        return out;
    }

    private static String names(List<Permission> permissions) {
        StringBuilder out = new StringBuilder();
        for (Permission permission : permissions) out.append(out.length() == 0 ? "" : ", ").append(permission.name());
        return out.toString();
    }

    /** Step 6's check: OwnYourTV started as Home answers {@code Status: ok}, no error, and names our Home. */
    private boolean startCheck() throws IOException {
        stage(Stage.START_CHECK);
        return TvFactsReader.amStart(shell.run(HomeSetupCommands.startCheck(oursHome)).output()).started(oursHome);
    }

    /** Stopped before anything was switched off: the record back to "no run" (the recovery table's "prepared" row). */
    private Outcome stop(String why) {
        log.accept("takeover: stopped, nothing switched off: " + why);
        try {
            store.reset();
        } catch (IOException notWritten) {
            // "Prepared" with nothing switched off: recovery resets it.
        }
        return Outcome.STOPPED;
    }

    /**
     * Step 8: the setup helper alone. Switched off (when the rules said so) and read back; not off → stopped, nothing
     * switched off. Then the wait for Android's write to storage, and "helper off" with the boot count, written only
     * after the switch-off was seen. The stock launcher stays on. A helper that was switched off already needs no
     * command, but the same wait: the permissions given a moment ago are written to storage as late.
     */
    private Outcome helperOff(HomeSetupRules.Go go, long bootCount) {
        if (go.helperOff()) {
            stage(Stage.SWITCHING_OFF_HELPER);
            boolean off;
            boolean on;
            try {
                shell.run(HomeSetupCommands.HELPER_SWITCH_OFF);
                // A list the TV did not answer is a failure here (an IOException), never "not switched off".
                TvFactsReader reader = new TvFactsReader(shell);
                off = reader.disabledPackages().contains(StockLaunchers.SETUP_HELPER);
                on = !off && reader.enabledPackages().contains(StockLaunchers.SETUP_HELPER);
            } catch (IOException lost) {
                // "Prepared": recovery puts back or resets from what the TV says.
                log.accept("takeover: interrupted while switching the setup helper off (" + LogText.of(lost) + ")");
                return Outcome.INTERRUPTED;
            }
            if (on) return stop("the setup helper did not switch off");
            if (!off) {
                // In neither list: its state is not known, so the record stays "prepared" for recovery to settle.
                log.accept("takeover: interrupted, the setup helper's state could not be read after its switch-off");
                return Outcome.INTERRUPTED;
            }
        }
        try {
            waiter.waitFor(WAIT_FOR_PACKAGE_WRITES_MS);
        } catch (InterruptedException interrupted) {
            Outcome out;
            if (go.helperOff()) {
                // "Prepared" with the helper off: recovery puts it back.
                log.accept("takeover: interrupted while waiting after the setup helper's switch-off");
                out = Outcome.INTERRUPTED;
            } else {
                // This run switched nothing off, so the record goes back to "no run". Left at "prepared", a helper that
                // an earlier run had switched off would pass for this one's work, and recovery would switch it on.
                out = stop("interrupted while waiting before the restart");
            }
            // Only now: on a thread marked as interrupted, reading or writing the record's file can fail.
            Thread.currentThread().interrupt();
            return out;
        }
        try {
            store.helperSeenOff(bootCount);
        } catch (IOException notWritten) {
            log.accept("takeover: the setup helper is off, the record was not written");
            return Outcome.INTERRUPTED;
        }
        log.accept("takeover: the setup helper is off" + (go.helperOff() ? "" : " already")
                + "; the restart is pending");
        return Outcome.RESTART_PENDING;
    }

    /**
     * Step 9 and 10, with the journal at "switching off" already: the guarded line, then the checks and "done". A
     * "stock-kept" answer or a failed check puts the TV's own Home back.
     */
    private Outcome switchAndVerify(String stock, String what) {
        stage(Stage.SWITCHING);
        String answer;
        try {
            answer = shell.run(HomeSetupCommands.guardedTakeover(stock, oursHome)).output();
        } catch (IOException lost) {
            log.accept(what + ": interrupted while switching (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        log.accept(what + ": switched (" + markers(answer) + ")");
        if (answer.contains(HomeSetupCommands.STOCK_KEPT)) {
            return putBack(HomeSetupState.Reason.STOCK_KEPT, false);
        }
        return verifyAndRecord(what);
    }

    /** Step 10 and the record; a failed check puts the TV's own Home back. */
    private Outcome verifyAndRecord(String what) {
        stage(Stage.VERIFYING);
        String failed;
        try {
            failed = verifyOurs();
        } catch (IOException lost) {
            log.accept(what + ": interrupted while checking (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        if (failed != null) {
            log.accept(what + ": not Home after the switch: " + failed);
            return putBack(HomeSetupState.Reason.NOT_VERIFIED, false);
        }
        // The clean-up's offer first: written with "done" and never after it, so a "done" is never left unoffered.
        if (cleanup != null && readFacts != null) cleanup.offer(readFacts);
        try {
            store.done();
        } catch (IOException notWritten) {
            log.accept(what + ": Home verified, the record was not written");
            return Outcome.INTERRUPTED;
        }
        log.accept(what + ": done");
        return Outcome.DONE;
    }

    /**
     * PROMPT.md 5g and the focused app: null when OwnYourTV is Home by all three, otherwise the first that failed.
     */
    private String verifyOurs() throws IOException {
        return verifyOurs(shell, ours, oursHome);
    }

    /** {@link #verifyOurs()} over {@code shell}; also the clean-up's check of Home after its switch-offs. */
    static String verifyOurs(Shell shell, String ours, String oursHome) throws IOException {
        TvFactsReader reader = new TvFactsReader(shell);
        if (!ours.equals(HomeSetupCommands.packageOf(reader.home()))) return "the Home query names another app";
        TvFactsReader.AmStart start = TvFactsReader.amStart(shell.run(HomeSetupCommands.HOME_START).output());
        if (!start.started(oursHome)) return "Home did not start as OwnYourTV";
        if (!ours.equals(HomeSetupCommands.packageOf(reader.focused()))) return "another app has the focus";
        return null;
    }

    // ---- put back ----

    /**
     * Puts the TV's own Home back from the saved record (the plan's step 11; PROMPT.md 5h; "Put everything back"
     * step 3). Only for a TV that Setup changed: without a record there is nothing to put back.
     *
     * @param stockFirst true when the stock launcher is off while the setup helper could take Home: the stock launcher
     *                   is switched on before anything else, the record included
     */
    public Outcome putBack(HomeSetupState.Reason why, boolean stockFirst) {
        HomeSetupState state = store.read();
        if (!state.readable()) {
            log.accept("put back: not done, the saved record cannot be read");
            return Outcome.UNREADABLE;
        }
        String stock = state.stock();
        if (stock == null) {
            log.accept("put back: nothing to put back, Setup did not take this TV over");
            return Outcome.NOTHING;
        }
        stage(Stage.PUTTING_BACK);
        try {
            if (stockFirst) {
                shell.run(HomeSetupCommands.stockOnAndHome(stock));
                log.accept("put back: the stock launcher switched on at once");
            }
            // "Putting back" and why first, so that recovery finishes the put-back wherever it stops; then the clean-up,
            // and Home last: Android forgets Home when the set of Home apps changes. Each part may run again.
            write(() -> store.puttingBack(why));
            if (cleanup != null && cleanup.putBack() == CleanupRun.PutBack.NOT_BACK) {
                log.accept("put back: stopped before Home, the clean-up's part did not finish");
                return Outcome.PUT_BACK_STOPPED;
            }
            if (!stockFirst) shell.run(HomeSetupCommands.stockOnAndHome(stock));
            if (!homeIs(stock)) {
                log.accept("put back: stopped, the stock Home was not verified; the setup helper is still off");
                write(() -> store.putBack(why, false));
                return Outcome.PUT_BACK_STOPPED;
            }
            if (state.originalOf(StockLaunchers.SETUP_HELPER) == HomeSetupState.PackageState.ENABLED) {
                shell.run(HomeSetupCommands.helperOnAndHome(stock));
                if (!new TvFactsReader(shell).enabledPackages().contains(StockLaunchers.SETUP_HELPER)) {
                    // The Home checks would pass without it; casting and pairing the remote may need the helper.
                    log.accept("put back: not finished, the setup helper did not switch on; the stock Home is back");
                    write(() -> store.putBack(why, false));
                    return Outcome.PUT_BACK_HELPER_NOT_ON;
                }
            }
            if (!homeIs(stock) || !TvFactsReader.amStart(shell.run(HomeSetupCommands.HOME_START).output())
                    .startedIn(stock)) {
                log.accept("put back: the last check did not show the stock Home");
                write(() -> store.putBack(why, false));
                return Outcome.PUT_BACK_NOT_VERIFIED;
            }
        } catch (IOException lost) {
            log.accept("put back: interrupted (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        if (!write(() -> store.putBack(why, true))) {
            log.accept("put back: done, the record was not written");
            return Outcome.INTERRUPTED;
        }
        log.accept("put back: done (" + why + ")");
        return Outcome.PUT_BACK;
    }

    /**
     * True when the Home query names {@code stock}; otherwise Home is set to it once more and asked again ("Put
     * everything back" step 3: "run the set-home-activity command once more and check again").
     */
    private boolean homeIs(String stock) throws IOException {
        TvFactsReader reader = new TvFactsReader(shell);
        if (stock.equals(HomeSetupCommands.packageOf(reader.home()))) return true;
        shell.run(HomeSetupCommands.setStockHome(stock));
        return stock.equals(HomeSetupCommands.packageOf(reader.home()));
    }

    // ---- recovery and the switch after the restart ----

    /**
     * An interrupted run, or the switch after the restart: reads the TV, asks {@link HomeSetupRules#recover}, and does
     * what it says. An unreadable record changes nothing, and nothing is read from the TV for it.
     *
     * @param bootCount the TV's boot count now, or {@link HomeSetupState#NONE}
     */
    public Outcome recover(long bootCount) {
        HomeSetupState state = store.read();
        if (!state.readable()) {
            log.accept("recovery: the saved record cannot be read; nothing changed");
            return Outcome.UNREADABLE;
        }
        CleanupState cleaned = cleanup == null ? CleanupState.EMPTY : cleanup.read();
        if (state.journal() == HomeSetupState.Journal.DONE && cleaned.readable()
                && cleaned.journal() == CleanupState.Journal.PUTTING_BACK) {
            // A put-back stopped in the clean-up's part (Home is still ours): it is finished, Home last.
            log.accept("recovery: the put-back stopped in the clean-up's part; finishing it");
            // Only a put-back the viewer asked for reaches the clean-up's part (a finished takeover's).
            return putBack(HomeSetupState.Reason.ASKED, false);
        }
        if (state.journal() == HomeSetupState.Journal.NONE || state.journal() == HomeSetupState.Journal.PUT_BACK) {
            return Outcome.NOTHING;
        }
        TvFacts facts;
        try {
            facts = new TvFactsReader(shell).read();
        } catch (IOException lost) {
            log.accept("recovery: the TV could not be read (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        readFacts = facts;
        HomeSetupRules.Recovery action = HomeSetupRules.recover(state, facts, ours, bootCount, cleaned.cleanedUp());
        log.accept("recovery: " + state.journal() + ", " + action);
        switch (action) {
            case UNKNOWN:
                // A package the record names is in neither list: the record stays until the TV can be read properly.
                log.accept("recovery: the TV's package lists could not be read; nothing changed");
                return Outcome.INTERRUPTED;
            case RESET:
                return write(store::reset) ? Outcome.RESET : Outcome.INTERRUPTED;
            case CONTINUE:
                return continueAfterRestart(state.stock());
            case HELPER_CAME_BACK:
                if (!write(store::helperCameBack)) return Outcome.INTERRUPTED;
                log.accept("after the restart: the setup helper is on again; nothing else was changed");
                return Outcome.HELPER_CAME_BACK;
            case FINISH:
                return finish();
            case STOCK_ON_AT_ONCE:
                return putBack(HomeSetupState.Reason.HELPER_CAME_BACK, true);
            case PUT_BACK:
                return putBack(putBackReason(state), false);
            case RESTART_PENDING:
                return Outcome.RESTART_PENDING;
            case OFFER_AGAIN:
                return write(store::reset) ? Outcome.OFFER_AGAIN : Outcome.INTERRUPTED;
            case UNREADABLE:
                return Outcome.UNREADABLE;
            case NOTHING:
            default:
                if (state.journal() == HomeSetupState.Journal.DONE && cleaned.readable()
                        && cleaned.journal() == CleanupState.Journal.STARTED) {
                    // An interrupted clean-up: Home is checked first, then it is finished from its record.
                    return cleanup.finish();
                }
                return Outcome.NOTHING;
        }
    }

    /**
     * After the restart, the setup helper still off: the start check once more (a failure puts the TV's own Home
     * back), the permissions read back (one that the restart lost is given again; none stops the run), then "switching
     * off" and the switch, as without a restart.
     */
    private Outcome continueAfterRestart(String stock) {
        String what = "after the restart";
        boolean started;
        try {
            started = startCheck();
        } catch (IOException lost) {
            log.accept(what + ": interrupted at the start check (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        if (!started) {
            log.accept(what + ": the start check failed");
            return putBack(HomeSetupState.Reason.NOT_VERIFIED, false);
        }
        stage(Stage.PERMISSIONS);
        try {
            checkPermissions();
        } catch (IOException lost) {
            // Still "helper off", nothing switched since: recovery goes on from there.
            log.accept(what + ": interrupted while checking the permissions (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        try {
            store.journal(HomeSetupState.Journal.SWITCHING_OFF);
        } catch (IOException notWritten) {
            // Still "helper off", nothing switched since: recovery goes on from there.
            log.accept(what + ": the record was not written; nothing switched");
            return Outcome.INTERRUPTED;
        }
        return switchAndVerify(stock, what);
    }

    /**
     * "Switching off" with the stock launcher off and the helper unable to take Home, or "helper off" when an install
     * from a computer did the rest ({@link HomeSetupRules.Recovery#FINISH}): the line's last part, the permissions read
     * back, then step 10.
     */
    private Outcome finish() {
        stage(Stage.SWITCHING);
        try {
            shell.run(HomeSetupCommands.setHome(oursHome));
        } catch (IOException lost) {
            log.accept("recovery: interrupted while setting Home (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        stage(Stage.PERMISSIONS);
        try {
            checkPermissions();
        } catch (IOException lost) {
            // The record stays as it is: recovery finishes it.
            log.accept("recovery: interrupted while checking the permissions (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        return verifyAndRecord("recovery");
    }

    private static HomeSetupState.Reason putBackReason(HomeSetupState state) {
        if (state.journal() == HomeSetupState.Journal.PUTTING_BACK && state.reason() != null) return state.reason();
        return HomeSetupState.Reason.INTERRUPTED;
    }

    // ---- an unreadable record ----

    /**
     * The one way past an unreadable record, with the viewer at the dialog (the app is connected and {@code facts}
     * were just read): the record is deleted when {@link HomeSetupRules#mayDiscardUnreadable} allows it, and the run
     * then starts over as a fresh one. In every other case nothing is changed and the outcome stays
     * {@link Outcome#UNREADABLE}. {@link #recover} never discards.
     */
    public Outcome discardUnreadable(TvFacts facts) {
        if (store.read().readable()) return Outcome.NOTHING;
        if (!HomeSetupRules.mayDiscardUnreadable(facts)) {
            log.accept("record: unreadable, kept: the TV shows something that may need undoing");
            return Outcome.UNREADABLE;
        }
        try {
            store.discardUnreadable();
        } catch (IOException notDeleted) {
            log.accept("record: unreadable, and it could not be deleted");
            return Outcome.UNREADABLE;
        }
        log.accept("record: unreadable, discarded: the TV's own Home is on; starting over");
        return Outcome.DISCARDED;
    }

    // ---- the restart and debugging off (PROMPT.md step 7) ----

    /**
     * Restarts the TV through the connection (the Restart step, after the setup helper was switched off), unless the
     * setup helper's recovery screen has the focus: a restart there factory-reset a TV (docs/TROUBLESHOOTING.md, "A
     * reboot on setupwraith's recovery screen"). The connection ends with the restart, so a missing answer is expected.
     */
    public Outcome restart() {
        try {
            String focused = new TvFactsReader(shell).focused();
            if (StockLaunchers.SETUP_HELPER.equals(HomeSetupCommands.packageOf(focused))) {
                log.accept("restart: refused, the setup helper's screen has the focus");
                return Outcome.RESTART_REFUSED;
            }
        } catch (IOException lost) {
            log.accept("restart: not asked, the connection failed (" + LogText.of(lost) + ")");
            return Outcome.INTERRUPTED;
        }
        try {
            shell.run(HomeSetupCommands.REBOOT);
        } catch (IOException expected) {
            // The TV goes down before it answers.
        }
        log.accept("restart: asked");
        return Outcome.RESTARTING;
    }

    /**
     * Switches debugging off (the plan's step 12): reads {@code adb_wifi_enabled}, then the off command PROMPT.md step 7
     * orders, Wireless debugging first when it was on. No answer is expected: ADB stops first. The host waits
     * {@link #WAIT_FOR_PACKAGE_WRITES_MS} before, and proves the result itself afterwards with
     * {@link HomeSetupRules#debuggingOff} (the setting, and a refused plain connection); the key is deleted only then.
     */
    public Outcome switchDebuggingOff() {
        String adbWifi;
        try {
            adbWifi = shell.run(HomeSetupCommands.ADB_WIFI).output().trim();
        } catch (IOException lost) {
            log.accept("debugging off: not asked, the connection failed (" + LogText.of(lost) + ")");
            return Outcome.DEBUGGING_OFF_NOT_SENT;
        }
        try {
            shell.run(HomeSetupRules.debuggingOffCommand(adbWifi));
        } catch (IOException expected) {
            // ADB stops before it answers.
        }
        log.accept("debugging off: asked" + ("1".equals(adbWifi) ? ", Wireless debugging first" : ""));
        return Outcome.DEBUGGING_OFF_SENT;
    }

    // ---- helpers ----

    private void stage(Stage stage) {
        if (listener != null) listener.stage(stage);
    }

    /** A record write in a part that goes on whether or not it is written; false when it was not. */
    private boolean write(Write write) {
        try {
            write.run();
            return true;
        } catch (IOException notWritten) {
            log.accept("record: not written");
            return false;
        }
    }

    /** The guarded line's markers that came back, for the log: which of its parts ran. */
    static String markers(String answer) {
        StringBuilder out = new StringBuilder();
        for (String marker : new String[]{HomeSetupCommands.STOCK_ASKED, HomeSetupCommands.STOCK_KEPT,
                HomeSetupCommands.HOME_ASKED}) {
            if (answer.contains(marker)) out.append(out.length() == 0 ? "" : ", ").append(marker);
        }
        return out.length() == 0 ? "no marker" : out.toString();
    }

    @FunctionalInterface
    private interface Write {
        void run() throws IOException;
    }
}

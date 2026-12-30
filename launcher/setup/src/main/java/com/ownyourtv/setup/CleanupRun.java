package com.ownyourtv.setup;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Carries the clean-up out on the TV (D.b step 3), through a {@link Shell} the caller opened: the offer written with the
 * takeover's "done", the run after "Switch them off", its recovery, and its part of the put-back, which comes before
 * the takeover's own (Android forgets Home when the set of Home apps changes, so Home is set last;
 * tools/recovery.py's order). Every decision is {@link CleanupRules}'s, every line {@link HomeSetupCommands}'s, and
 * the record {@link CleanupStore}'s, written before each change.
 *
 * <ul>
 *   <li>{@link #run}: the TV read and every guard before any change (core packages refuse the whole run; Home
 *       candidates, the inputs' and Settings' apps, the TV-input layer and what the viewer uses are kept; Home must be
 *       ours), "started" with the list, one {@code pm disable-user} per call with the record first, the read-back (only
 *       it counts; every package refused stops the run there), Home again (set if Android forgot it, then checked as
 *       the takeover checks it), the remote's buttons ({@code InputKeyService} only, as
 *       launcher/build-and-install.sh's {@code enable_service}) read back, the wait for Android's write, "done".</li>
 *   <li>{@link #finish}: an interrupted run, from its record: Home checked first, then the switch-offs not sent yet
 *       and the rest as above.</li>
 *   <li>{@link #putBack}: our helpers out of the accessibility list as it is now, every package the record says was
 *       switched off on again, read back; without a readable record, as the computer route without one, every
 *       package of the tagged model's list and groups that is off now.</li>
 * </ul>
 *
 * Nothing is started on the TV but Home, and nothing is read but {@code dumpsys}, {@code cmd}, {@code settings get},
 * {@code getprop} and {@code pm list}. Blocking: the host's worker thread. The log ({@value HomeSetupRun#LOG_TAG}) says
 * what was done and how it ended, in counts: never a command's output, a key or a path.
 */
public final class CleanupRun {
    /** How the clean-up's part of a put-back ended. */
    public enum PutBack {
        /** The clean-up changed nothing on this TV (no record, offered, kept, or put back already). */
        NOTHING,
        /** Everything it switched off is on again and our helpers are out of the list. */
        DONE,
        /** No readable record: the tagged model's apps that were off are on again; the put-back may not be complete. */
        NOTES_LOST,
        /** An app stayed off, or the list could not be written: the put-back stops before Home. */
        NOT_BACK
    }

    private final Shell shell;
    private final CleanupStore store;
    private final CleanupModels models;
    private final String ours;
    private final String oursHome;
    private final String keyHelper;
    private final List<String> helpers;
    private final HomeSetupRun.Listener listener;
    private final Consumer<String> log;
    private final HomeSetupRun.Waiter waiter;

    /**
     * @param keyHelper the key helper switched on for the remote's app buttons (our {@code InputKeyService})
     * @param helpers   every helper of ours the put-back takes out of the accessibility list (the key helper and
     *                  {@code HomeKeyService})
     */
    public CleanupRun(Shell shell, CleanupStore store, CleanupModels models, String ours, String oursHome,
                      String keyHelper, List<String> helpers, HomeSetupRun.Listener listener) {
        this(shell, store, models, ours, oursHome, keyHelper, helpers, listener,
                line -> Log.i(HomeSetupRun.LOG_TAG, line), Thread::sleep);
    }

    CleanupRun(Shell shell, CleanupStore store, CleanupModels models, String ours, String oursHome, String keyHelper,
               List<String> helpers, HomeSetupRun.Listener listener, Consumer<String> log, HomeSetupRun.Waiter waiter) {
        this.shell = shell;
        this.store = store;
        this.models = models;
        this.ours = HomeSetupCommands.pkg(ours);
        this.oursHome = HomeSetupCommands.component(oursHome);
        this.keyHelper = HomeSetupCommands.component(keyHelper);
        if (!ours.equals(HomeSetupCommands.packageOf(keyHelper))) throw new IllegalArgumentException("not our helper");
        this.helpers = Collections.unmodifiableList(new ArrayList<>(helpers));
        this.listener = listener;
        this.log = log;
        this.waiter = waiter;
    }

    /** The record, for the host and the takeover's run. */
    public CleanupState read() {
        return store.read();
    }

    // ---- The offer ----

    /**
     * With the takeover's "done", before it is written: "offered" when this TV ({@code facts}) is a tagged model and the
     * record holds nothing switched off. Never throws; a record not written means no offer.
     */
    void offer(TvFacts facts) {
        CleanupModels.Model model = models.forTv(facts.device(), facts.model());
        if (model == null) return;
        if (store.read().cleanedUp()) {
            log.accept("clean-up: not offered, its record holds apps switched off or cannot be read");
            return;
        }
        try {
            store.offer(model.folder());
            log.accept("clean-up: offered");
        } catch (IOException notWritten) {
            log.accept("clean-up: not offered, the record was not written");
        }
    }

    // ---- The run ----

    /**
     * "Switch them off" with the groups {@code ticked}. Ends in {@link HomeSetupRun.Outcome#CLEANED} ("done", the
     * counts in the record), {@link HomeSetupRun.Outcome#CLEANUP_REFUSED} (a rule refused it before any change: the
     * record says "kept", not offered again), {@link HomeSetupRun.Outcome#INTERRUPTED} (the record says where; before
     * "started", among others when OwnYourTV is not Home or a guard could not read the TV, nothing was changed and the
     * offer stays), or {@link HomeSetupRun.Outcome#NOTHING} when nothing is offered.
     */
    public HomeSetupRun.Outcome run(Collection<String> ticked) {
        CleanupState record = store.read();
        if (!record.offered()) {
            log.accept("clean-up: nothing is offered");
            return HomeSetupRun.Outcome.NOTHING;
        }
        CleanupModels.Model model = models.byFolder(record.folder());
        stage(HomeSetupRun.Stage.CLEANUP_CHECKING);
        List<String> list;
        List<String> groups = new ArrayList<>();
        try {
            TvFacts facts = new TvFactsReader(shell).read();
            if (model == null || model != models.forTv(facts.device(), facts.model())) {
                return refuse("this TV is not the model its list was tested on");
            }
            for (CleanupModels.Group group : model.family()) {
                if (ticked.contains(group.id())) groups.add(group.id());
            }
            List<String> wanted = CleanupRules.wanted(model, groups);
            List<String> core = CleanupRules.core(wanted);
            if (!core.isEmpty()) return refuse("the list holds " + core.size() + " core packages");
            if (!ours.equals(facts.homePackage())) {
                log.accept("clean-up: stopped, nothing switched off: OwnYourTV is not Home");
                return HomeSetupRun.Outcome.INTERRUPTED;
            }
            list = guarded(wanted, facts);
            if (list == null) return HomeSetupRun.Outcome.INTERRUPTED;
        } catch (IOException lost) {
            log.accept("clean-up: interrupted while checking the apps, nothing switched off (" + LogText.of(lost)
                    + ")");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        try {
            record = store.started(groups, list);
        } catch (IOException notWritten) {
            log.accept("clean-up: stopped, nothing switched off: the record was not written");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        return switchAndFinish(record, list);
    }

    /**
     * Every guard after the core packages, before any change: {@code wanted} less what is not on or not ours to switch
     * off, every Home candidate, what the viewer uses, the apps that open the inputs and Settings, and the TV-input
     * layer. Null when a guard could not read the TV (a failed or malformed answer): nothing may then be switched off.
     */
    private List<String> guarded(List<String> wanted, TvFacts facts) throws IOException {
        Set<String> home = CleanupRules.homePackages(read(HomeSetupCommands.HOME_LIST), ours);
        if (home == null) return cannotCheck("which apps can be Home");
        List<String> candidates = CleanupRules.candidates(wanted, facts, ours, home);
        Set<String> inUse = CleanupRules.inUse(read(HomeSetupCommands.ACCESSIBILITY_LIST),
                read(HomeSetupCommands.INPUT_METHOD), read(HomeSetupCommands.SCREENSAVER));
        if (inUse == null) return cannotCheck("what the viewer uses (accessibility, keyboard, screensaver)");
        Set<String> handlers = CleanupRules.handlers(read(HomeSetupCommands.HANDLERS));
        if (handlers == null) return cannotCheck("which apps open its inputs and Settings");
        Set<String> tvInput = candidates.isEmpty() ? Collections.emptySet()
                : CleanupRules.tvInputKept(out(HomeSetupCommands.tvInputLoop(candidates)), candidates);
        List<String> list = CleanupRules.plan(candidates, inUse, handlers, tvInput);
        log.accept("clean-up: " + wanted.size() + " wanted, " + (wanted.size() - candidates.size())
                + " not on or not ours to switch off, " + (candidates.size() - list.size())
                + " kept by the guards, " + list.size() + " to switch off");
        return list;
    }

    private List<String> cannotCheck(String what) {
        log.accept("clean-up: stopped, nothing switched off: the TV did not say " + what);
        return null;
    }

    /**
     * An interrupted run ("started"), with the viewer at the dialog: Home is checked first (set again when Android
     * forgot it), then every guard again, then the switch-off of every package of the list the TV does not show off
     * and the guards still allow (one recorded as sent may not have been: the record is written first), the
     * read-back, Home, the buttons, "done", as {@link #run}.
     */
    public HomeSetupRun.Outcome finish() {
        CleanupState record = store.read();
        if (!record.readable() || record.journal() != CleanupState.Journal.STARTED) return HomeSetupRun.Outcome.NOTHING;
        List<String> toSend = new ArrayList<>();
        try {
            TvFactsReader reader = new TvFactsReader(shell);
            if (!ours.equals(HomeSetupCommands.packageOf(reader.home()))) {
                shell.run(HomeSetupCommands.setHome(oursHome));
                if (!ours.equals(HomeSetupCommands.packageOf(reader.home()))) {
                    log.accept("clean-up: not finished, OwnYourTV is not Home");
                    return HomeSetupRun.Outcome.INTERRUPTED;
                }
                log.accept("clean-up: Home was set again before finishing");
            }
            TvFacts facts = reader.read();
            List<String> notOff = new ArrayList<>();
            for (String pkg : record.packages().keySet()) {
                if (!facts.disabled().contains(pkg)) notOff.add(pkg);
            }
            if (!CleanupRules.core(notOff).isEmpty()) {
                log.accept("clean-up: not finished, its list holds core packages");
                return HomeSetupRun.Outcome.INTERRUPTED;
            }
            List<String> allowed = guarded(notOff, facts);
            if (allowed == null) return HomeSetupRun.Outcome.INTERRUPTED;
            toSend.addAll(allowed);
        } catch (IOException lost) {
            log.accept("clean-up: interrupted while checking Home (" + LogText.of(lost) + ")");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        log.accept("clean-up: finishing, " + toSend.size() + " switch-offs to send");
        return switchAndFinish(record, toSend);
    }

    /**
     * From "started": the switch-off of each of {@code toSend}, its record first (a package recorded as sent already
     * is sent again: switching off is the same twice), then the read-back, Home, the buttons and "done".
     */
    private HomeSetupRun.Outcome switchAndFinish(CleanupState started, List<String> toSend) {
        CleanupState record = started;
        List<String> list = new ArrayList<>(record.packages().keySet());
        stage(HomeSetupRun.Stage.CLEANUP_SWITCHING);
        List<String> off;
        try {
            for (String pkg : toSend) {
                if (!record.packages().get(pkg).sent()) {
                    try {
                        record = store.sent(pkg);
                    } catch (IOException notWritten) {
                        log.accept("clean-up: stopped, the record was not written");
                        return HomeSetupRun.Outcome.INTERRUPTED;
                    }
                }
                shell.run(HomeSetupCommands.disableUser(pkg));
            }
            TvFactsReader reader = new TvFactsReader(shell);
            Set<String> disabled = reader.disabledPackages();
            Set<String> enabled = reader.enabledPackages();
            off = CleanupRules.off(list, disabled);
            int unlisted = 0;
            for (String pkg : list) {
                if (!disabled.contains(pkg) && !enabled.contains(pkg)) unlisted++;
            }
            if (unlisted > 0) log.accept("clean-up: " + unlisted + " in neither package list, counted as still on");
        } catch (IOException lost) {
            log.accept("clean-up: interrupted while switching off (" + LogText.of(lost) + ")");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        int refused = list.size() - off.size();
        if (!list.isEmpty() && off.isEmpty()) {
            // AGENTS.md: the TV refused every package. Stop and say so; nothing more is changed.
            log.accept("clean-up: stopped, the TV switched none of the " + list.size() + " apps off");
            return done(0, refused);
        }
        try {
            stage(HomeSetupRun.Stage.CLEANUP_HOME);
            String failed = homeAgain();
            if (failed != null) {
                log.accept("clean-up: not finished, Home after the switch-offs: " + failed);
                return HomeSetupRun.Outcome.INTERRUPTED;
            }
            stage(HomeSetupRun.Stage.CLEANUP_BUTTONS);
            shell.run(HomeSetupCommands.enableService(ours, keyHelper));
            stage(HomeSetupRun.Stage.CLEANUP_VERIFYING);
            boolean on = CleanupRules.listed(out(HomeSetupCommands.ACCESSIBILITY_LIST), keyHelper)
                    && "1".equals(out(HomeSetupCommands.ACCESSIBILITY_ENABLED).trim());
            log.accept(on ? "clean-up: the remote's buttons are set up" : "clean-up: the key helper did not come on");
        } catch (IOException lost) {
            log.accept("clean-up: interrupted after the switch-offs (" + LogText.of(lost) + ")");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        try {
            waiter.waitFor(HomeSetupRun.WAIT_FOR_PACKAGE_WRITES_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.accept("clean-up: interrupted while waiting after the switch-offs");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        return done(off.size(), refused);
    }

    private HomeSetupRun.Outcome done(int off, int refused) {
        try {
            store.done(off, refused);
        } catch (IOException notWritten) {
            log.accept("clean-up: finished, the record was not written");
            return HomeSetupRun.Outcome.INTERRUPTED;
        }
        log.accept("clean-up: done, " + off + " switched off, " + refused + " stayed on");
        return HomeSetupRun.Outcome.CLEANED;
    }

    /** A rule refused the run before any change: "kept", and not offered again. */
    private HomeSetupRun.Outcome refuse(String why) {
        log.accept("clean-up: refused, nothing switched off: " + why);
        try {
            store.declined();
        } catch (IOException notWritten) {
            log.accept("record: not written");
        }
        return HomeSetupRun.Outcome.CLEANUP_REFUSED;
    }

    /**
     * Home after the switch-offs: asked; set to ours again when Android forgot it; then checked as the takeover checks
     * it. Null when OwnYourTV is Home, otherwise what failed.
     */
    private String homeAgain() throws IOException {
        if (!ours.equals(HomeSetupCommands.packageOf(new TvFactsReader(shell).home()))) {
            log.accept("clean-up: Android forgot Home; set again");
            shell.run(HomeSetupCommands.setHome(oursHome));
        }
        return HomeSetupRun.verifyOurs(shell, ours, oursHome);
    }

    // ---- The put-back's part ----

    /**
     * The clean-up's part of the put-back, before the takeover's (Home last). With a record that holds a clean-up:
     * "putting back", our helpers out of the accessibility list as it is now (nothing the viewer switched on since is
     * lost; accessibility off only when the list is then empty), every package the record says was switched off on
     * again, the read-back, "put back". Without a readable record, as the computer route without one
     * (tools/restore.sh): the same with every package of the tagged model's list and groups that is off now. Every
     * part may run again: a put-back interrupted anywhere is finished by running it once more.
     *
     * @throws IOException when the connection failed or the record was not written; the record says where
     */
    public PutBack putBack() throws IOException {
        CleanupState record = store.read();
        TvFactsReader reader = new TvFactsReader(shell);
        List<String> on;
        if (record.readable()) {
            if (!record.cleanedUp()) return PutBack.NOTHING;
            if (record.journal() != CleanupState.Journal.PUTTING_BACK) store.journal(CleanupState.Journal.PUTTING_BACK);
            on = record.switchedOff();
        } else {
            TvFacts facts = reader.read();
            on = CleanupRules.withoutNotes(models.forTv(facts.device(), facts.model()), facts.disabled());
            log.accept("put back: the clean-up's record cannot be read; " + on.size()
                    + " of the tagged model's apps are off");
        }
        boolean helpersOut = helpersOut();
        for (String pkg : on) shell.run(HomeSetupCommands.enable(pkg));
        Set<String> disabled = reader.disabledPackages();
        List<String> stillOff = CleanupRules.off(on, disabled);
        if (!helpersOut || !stillOff.isEmpty()) {
            log.accept("put back: the clean-up's part did not finish: " + stillOff.size() + " apps still off"
                    + (helpersOut ? "" : ", the key helper still listed"));
            return PutBack.NOT_BACK;
        }
        if (record.readable()) {
            store.journal(CleanupState.Journal.PUT_BACK);
            log.accept("put back: " + on.size() + " apps on again, the key helper out");
            return PutBack.DONE;
        }
        store.putBackWithoutNotes();
        log.accept("put back: " + on.size() + " apps on again, the key helper out; the notes were lost");
        return PutBack.NOTES_LOST;
    }

    /** Our helpers out of the accessibility list as it is now; true when none is listed afterwards. */
    private boolean helpersOut() throws IOException {
        List<String> others = CleanupRules.withoutHelpers(out(HomeSetupCommands.ACCESSIBILITY_LIST), helpers);
        if (others == null) return true;
        String line;
        try {
            line = HomeSetupCommands.putAccessibilityList(others);
        } catch (IllegalArgumentException notWritable) {
            log.accept("put back: the accessibility list holds an entry that cannot be written back; left as it is");
            return false;
        }
        shell.run(line);
        return CleanupRules.withoutHelpers(out(HomeSetupCommands.ACCESSIBILITY_LIST), helpers) == null;
    }

    // ---- helpers ----

    private String out(String command) throws IOException {
        return shell.run(command).output();
    }

    /** A guard's read: its output, or null when the command did not end with exit code 0 (the guard then stops). */
    private String read(String command) throws IOException {
        Shell.Result result = shell.run(command);
        return result.exitCode() == 0 ? result.output() : null;
    }

    private void stage(HomeSetupRun.Stage stage) {
        if (listener != null) listener.stage(stage);
    }
}

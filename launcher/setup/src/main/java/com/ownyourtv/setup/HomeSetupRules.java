package com.ownyourtv.setup;

import java.util.List;

/**
 * What the assistant does, as pure decisions (docs/install/on-tv-setup.md; the plan's "The sequence", step 3, and
 * "Interrupted runs"). No Android and no I/O: the host reads the TV ({@link TvFactsReader}) and the record
 * ({@link HomeSetupStore}), asks here, and {@link HomeSetupRun} carries the answer out.
 *
 * <ul>
 *   <li>{@link #decide}: before a takeover, from what the TV says, as PROMPT.md 5a and 5d word it.</li>
 *   <li>{@link #recover}: for a run that was interrupted, or the switch after the restart, from the record and what
 *       the TV says now (the TV's word first; the record only says what was intended).</li>
 *   <li>{@link #debuggingOff}: whether debugging is proved off at the end.</li>
 * </ul>
 *
 * Stateless and thread-safe.
 */
public final class HomeSetupRules {
    /** OwnYourTV's {@code minSdk}; PROMPT.md step 1. */
    static final int MIN_SDK = 26;

    private HomeSetupRules() {
    }

    // ---- decide ----

    /** The kind of a {@link Decision}. */
    public enum Kind {
        /**
         * Go on: {@link Decision#go()} says with which stock launcher, whether the setup helper is switched off, and
         * whether a restart comes first.
         */
        GO,
        /** OwnYourTV answers Home already: nothing to do. */
        ALREADY_HOME,
        /** The setup helper owns the Wi-Fi, or no owner could be read: nothing is changed (the "Wi-Fi" step). */
        WIFI_BLOCKED,
        /** Not on this TV: {@link Decision#cannot()} says why. Nothing is changed. */
        CANNOT
    }

    /** Why the assistant cannot go on. */
    public enum Cannot {
        /** The SDK is below 26, or could not be read. */
        TOO_OLD,
        /** A TV whose firmware switches the setup helper back on at every start ({@link StockLaunchers#REFUSED_DEVICES}). */
        REFUSED_DEVICE,
        /** Home is not one of the four known stock launchers (PROMPT.md 5a, "Anything else"), or none answered. */
        UNKNOWN_HOME,
        /** Home is the setup helper itself (PROMPT.md 5a names it apart). */
        HELPER_IS_HOME,
        /** Home is the chooser and not exactly one known stock launcher is among the candidates. */
        CHOOSER_NOT_ONE,
        /** The stock launcher's Home component is not a plain {@code pkg/cls}, or it has more than one. */
        BAD_COMPONENT,
        /** OwnYourTV's own Home is not among the TV's Home candidates (some firmware drops installed launchers). */
        NOT_A_CANDIDATE
    }

    /** Why the Wi-Fi blocks the switch-off (PROMPT.md 5d). */
    public enum Wifi {
        /** A saved network belongs to the setup helper: switching it off would take the TV off Wi-Fi. */
        HELPER_OWNS_IT,
        /** No owner could be read: a TV on a cable, or Wi-Fi off. Sent to the computer route for now (the plan, 7). */
        NO_OWNER_READ
    }

    /** What to switch off, and whether a restart comes first. Immutable. */
    public static final class Go {
        private final String stock;
        private final String stockHome;
        private final boolean helperOff;
        private final boolean restartFirst;

        /**
         * @param helperOff      the setup helper is a Home candidate and not disabled: it is switched off first
         * @param helperDisabled the setup helper is installed and switched off already
         */
        Go(String stock, String stockHome, boolean helperOff, boolean helperDisabled) {
            this.stock = stock;
            this.stockHome = stockHome;
            this.helperOff = helperOff;
            this.restartFirst = helperOff || helperDisabled;
        }

        /** The stock launcher, one of {@link StockLaunchers#KNOWN}. */
        public String stock() {
            return stock;
        }

        /** Its Home component, a plain {@code pkg/cls}. */
        public String stockHome() {
            return stockHome;
        }

        /**
         * True when the setup helper is a Home candidate and not disabled: it is switched off alone, before the
         * restart and before the stock launcher.
         */
        public boolean helperOff() {
            return helperOff;
        }

        /**
         * True when the setup helper has to be proved off across a restart before the stock launcher may go: it is
         * switched off now ({@link #helperOff()}), or it is installed and switched off already (nothing shows that it
         * stays off). False when the TV has no setup helper, or it is on and not a Home candidate: the switch then
         * follows at once.
         */
        public boolean restartFirst() {
            return restartFirst;
        }

        @Override
        public String toString() {
            return "Go{" + stock + ", helper off " + helperOff + ", restart first " + restartFirst + "}";
        }
    }

    /** The outcome of {@link #decide}. Immutable. */
    public static final class Decision {
        private final Kind kind;
        private final Go go;
        private final Cannot cannot;
        private final Wifi wifi;

        private Decision(Kind kind, Go go, Cannot cannot, Wifi wifi) {
            this.kind = kind;
            this.go = go;
            this.cannot = cannot;
            this.wifi = wifi;
        }

        static Decision go(Go go) {
            return new Decision(Kind.GO, go, null, null);
        }

        static Decision cannot(Cannot why) {
            return new Decision(Kind.CANNOT, null, why, null);
        }

        static Decision wifi(Wifi why) {
            return new Decision(Kind.WIFI_BLOCKED, null, null, why);
        }

        static Decision alreadyHome() {
            return new Decision(Kind.ALREADY_HOME, null, null, null);
        }

        public Kind kind() {
            return kind;
        }

        /** For {@link Kind#GO}; null otherwise. */
        public Go go() {
            return go;
        }

        /** For {@link Kind#CANNOT}; null otherwise. */
        public Cannot cannot() {
            return cannot;
        }

        /** For {@link Kind#WIFI_BLOCKED}; null otherwise. */
        public Wifi wifi() {
            return wifi;
        }

        @Override
        public String toString() {
            return "Decision{" + kind + (go != null ? " " + go : "") + (cannot != null ? " " + cannot : "")
                    + (wifi != null ? " " + wifi : "") + "}";
        }
    }

    /**
     * Before a takeover, in PROMPT.md's order: the TV (SDK, refused device), who answers Home (5a), OwnYourTV among
     * the candidates, the stock launcher's component, then the setup helper and the Wi-Fi (5d).
     *
     * @param ours     OwnYourTV's package
     * @param oursHome OwnYourTV's Home component
     */
    public static Decision decide(TvFacts facts, String ours, String oursHome) {
        if (facts.sdk() < MIN_SDK) return Decision.cannot(Cannot.TOO_OLD);
        if (StockLaunchers.refused(facts.device())) return Decision.cannot(Cannot.REFUSED_DEVICE);
        String home = facts.homePackage();
        if (home == null) return Decision.cannot(Cannot.UNKNOWN_HOME);
        if (home.equals(ours)) return Decision.alreadyHome();
        String stock;
        if (StockLaunchers.known(home)) {
            stock = home;
        } else if (home.equals(StockLaunchers.CHOOSER)) {
            stock = onlyKnownCandidate(facts);
            if (stock == null) return Decision.cannot(Cannot.CHOOSER_NOT_ONE);
        } else if (home.equals(StockLaunchers.SETUP_HELPER)) {
            return Decision.cannot(Cannot.HELPER_IS_HOME);
        } else {
            return Decision.cannot(Cannot.UNKNOWN_HOME);
        }
        if (!amongCandidates(facts, oursHome)) return Decision.cannot(Cannot.NOT_A_CANDIDATE);
        String stockHome = stockHome(facts, stock);
        if (stockHome == null) return Decision.cannot(Cannot.BAD_COMPONENT);
        boolean helperOff = facts.helperOnAndCandidate();
        if (helperOff) {
            List<String> owners = facts.wifiOwners();
            if (owners.isEmpty()) return Decision.wifi(Wifi.NO_OWNER_READ);
            for (String owner : owners) {
                if (owner.contains("setupwraith")) return Decision.wifi(Wifi.HELPER_OWNS_IT);
            }
        }
        boolean helperDisabled = facts.stateOf(StockLaunchers.SETUP_HELPER) == HomeSetupState.PackageState.DISABLED;
        return Decision.go(new Go(stock, stockHome, helperOff, helperDisabled));
    }

    /** True when {@code component} is one of the Home candidates (short and full class names alike). */
    private static boolean amongCandidates(TvFacts facts, String component) {
        for (String candidate : facts.homeCandidates()) {
            if (TvFactsReader.sameComponent(candidate, component)) return true;
        }
        return false;
    }

    /** build-and-install.sh's chooser rule: the one known stock launcher among the candidates, or null. */
    private static String onlyKnownCandidate(TvFacts facts) {
        String found = null;
        for (String known : StockLaunchers.KNOWN) {
            if (!facts.candidate(known)) continue;
            if (found != null) return null;
            found = known;
        }
        return found;
    }

    /**
     * The stock launcher's Home component: the Home answer when it is the stock launcher's, otherwise its one Home
     * candidate; null when there is none, more than one, or it is not a plain component.
     */
    private static String stockHome(TvFacts facts, String stock) {
        String home = facts.home();
        if (stock.equals(HomeSetupCommands.packageOf(home))) return home;
        List<String> own = facts.candidatesOf(stock);
        return own.size() == 1 && HomeSetupCommands.isComponent(own.get(0)) ? own.get(0) : null;
    }

    // ---- recover ----

    /** What to do about the record, from the plan's table "Interrupted runs". */
    public enum Recovery {
        /** Nothing: no run, or nothing that the TV's state asks for. */
        NOTHING,
        /** The record cannot be read: nothing is changed and nothing is guessed. */
        UNREADABLE,
        /**
         * The TV's package lists do not show the state of a package the record names ({@link #stateKnown}): nothing is
         * decided and the record stays as it is, until the TV can be read properly.
         */
        UNKNOWN,
        /**
         * "Prepared" and nothing switched off, or "helper off" with the helper on again in the same boot: the journal
         * back to "none"; Setup starts over.
         */
        RESET,
        /**
         * "Switching off", the stock launcher off and the setup helper unable to take Home: set Home, verify, done. The
         * same for "helper off" after a real restart when OwnYourTV is Home already: an install from a computer
         * finished what this setup began.
         */
        FINISH,
        /** Put the TV's own Home back from the saved state, and verify. */
        PUT_BACK,
        /** The stock launcher is off while the setup helper is on and a Home candidate: stock on at once, then put back. */
        STOCK_ON_AT_ONCE,
        /** "Helper off" in this same boot, the helper still off: the restart is still to come. */
        RESTART_PENDING,
        /** "Helper off", after a real restart, and the helper still off: go on with the switch (step 9). */
        CONTINUE,
        /**
         * "Helper off", after a real restart, and the helper on again: this TV switches it back on at boot. "Cannot",
         * remembered; the record back to "no run". The stock launcher was never switched off.
         */
        HELPER_CAME_BACK,
        /** "Done", but Home is a known stock launcher again (a TV update): offer Setup again, keep the saved state. */
        OFFER_AGAIN
    }

    /**
     * What to do about the record {@code state}, given what the TV says now. A boot count of {@link HomeSetupState#NONE}
     * never counts as a restart. "The setup helper off" means its state on the TV is
     * {@link HomeSetupState.PackageState#DISABLED}.
     *
     * <p>With {@code cleanedUp} "done" never becomes {@link Recovery#OFFER_AGAIN}: the record stays "done", so the
     * put-back, which switches the clean-up's apps on again, stays offered.
     *
     * @param ours      OwnYourTV's package
     * @param bootCount the TV's boot count now ({@code Settings.Global.BOOT_COUNT}), or NONE
     * @param cleanedUp the clean-up's record holds apps it switched off, or cannot be read
     *                  ({@link CleanupState#cleanedUp()})
     */
    public static Recovery recover(HomeSetupState state, TvFacts facts, String ours, long bootCount,
                                   boolean cleanedUp) {
        if (!state.readable()) return Recovery.UNREADABLE;
        HomeSetupState.Journal journal = state.journal();
        if (journal == HomeSetupState.Journal.NONE || journal == HomeSetupState.Journal.PUT_BACK) {
            return Recovery.NOTHING;
        }
        if (!stateKnown(state, facts)) return Recovery.UNKNOWN;
        String stock = state.stock();
        boolean stockOff = facts.disabled().contains(stock);
        // The dangerous state first, whatever the journal says: the TV's Home would be the helper's recovery screen.
        if (journal != HomeSetupState.Journal.DONE && stockOff && facts.helperOnAndCandidate()) {
            return Recovery.STOCK_ON_AT_ONCE;
        }
        switch (journal) {
            case PREPARED:
                return changedSincePrepared(state, facts) ? Recovery.PUT_BACK : Recovery.RESET;
            case HELPER_OFF: {
                boolean restarted = restarted(state.bootCount(), bootCount);
                if (stockOff) {
                    // This setup never switches the stock launcher off in this phase. An install from a computer did,
                    // when the TV has restarted and OwnYourTV is its Home: a good install, finished and not undone. In
                    // every other case the TV is put back.
                    return restarted && helperSafe(facts) && ours.equals(facts.homePackage()) ? Recovery.FINISH
                            : Recovery.PUT_BACK;
                }
                boolean helperOff = facts.stateOf(StockLaunchers.SETUP_HELPER) == HomeSetupState.PackageState.DISABLED;
                if (!restarted) {
                    return helperOff ? Recovery.RESTART_PENDING : Recovery.RESET;
                }
                return helperOff ? Recovery.CONTINUE : Recovery.HELPER_CAME_BACK;
            }
            case SWITCHING_OFF:
                return stockOff && helperSafe(facts) ? Recovery.FINISH : Recovery.PUT_BACK;
            case PUTTING_BACK:
                return Recovery.PUT_BACK;
            case DONE:
            default:
                return StockLaunchers.known(facts.homePackage()) && !cleanedUp ? Recovery.OFFER_AGAIN
                        : Recovery.NOTHING;
        }
    }

    /**
     * True when the TV's two package lists show the state of every package the record's decisions rest on: the stock
     * launcher of the run, and the setup helper when it was on the TV before the first run. Each must be listed as
     * enabled or as disabled. A package in neither list means the lists were not read whole (an installed system app
     * does not vanish), and "not listed as disabled" must then never pass for "switched on".
     */
    static boolean stateKnown(HomeSetupState state, TvFacts facts) {
        if (facts.stateOf(state.stock()) == HomeSetupState.PackageState.ABSENT) return false;
        HomeSetupState.PackageState helperBefore = state.originalOf(StockLaunchers.SETUP_HELPER);
        boolean helperWasThere = helperBefore == HomeSetupState.PackageState.ENABLED
                || helperBefore == HomeSetupState.PackageState.DISABLED;
        return !helperWasThere
                || facts.stateOf(StockLaunchers.SETUP_HELPER) != HomeSetupState.PackageState.ABSENT;
    }

    /** Only a start with a higher boot count than the stored one is a restart; an unknown count never is. */
    static boolean restarted(long stored, long now) {
        return stored != HomeSetupState.NONE && now != HomeSetupState.NONE && now > stored;
    }

    /**
     * The setup helper cannot take Home: it is not an enabled Home candidate. (When the run did not switch it off, it
     * was not one to begin with, or was off already.)
     */
    private static boolean helperSafe(TvFacts facts) {
        return !facts.helperOnAndCandidate();
    }

    /** True when a package the record lists as enabled before the run is disabled now. */
    private static boolean changedSincePrepared(HomeSetupState state, TvFacts facts) {
        for (String pkg : new String[]{state.stock(), StockLaunchers.SETUP_HELPER}) {
            if (state.originalOf(pkg) == HomeSetupState.PackageState.ENABLED && facts.disabled().contains(pkg)) {
                return true;
            }
        }
        return false;
    }

    // ---- an unreadable record ----

    /**
     * Whether an unreadable record may be discarded, so that a run can start over: only when the TV shows nothing of
     * ours to undo, that is when the Home query names one of the known stock launchers, that launcher is enabled, and
     * the setup helper is not switched off. In every other case the record is left as it is and nothing is changed.
     * Asked only when the viewer opened Setup, the app is connected and the facts are read;
     * {@link HomeSetupRun#recover} never discards.
     */
    public static boolean mayDiscardUnreadable(TvFacts facts) {
        String home = facts.homePackage();
        return StockLaunchers.known(home) && facts.stateOf(home) == HomeSetupState.PackageState.ENABLED
                && facts.stateOf(StockLaunchers.SETUP_HELPER) != HomeSetupState.PackageState.DISABLED;
    }

    // ---- debugging off ----

    /** What a plain network connection to the TV's ADB port found, after debugging was switched off. */
    public enum Port {
        /** The connection was refused: nothing listens. The only answer that proves the port closed. */
        REFUSED,
        /** The connection was accepted: ADB still listens. */
        ANSWERED,
        /** A timeout or any other failure: proves nothing. */
        UNKNOWN
    }

    /** Whether debugging is off at the end (the plan's step 12; PROMPT.md step 7). */
    public enum Debugging {
        /** The setting reads off and the port refused: the key may be deleted. */
        PROVED_OFF,
        /** The port still answers: the viewer is asked to switch debugging off in the TV's menu. */
        STILL_ON,
        /** Not proved either way: check again. */
        NOT_PROVED
    }

    /**
     * @param settingOff true when {@code adb_enabled} reads 0 (the host reads it from Android's settings)
     * @param port       a plain connection to 127.0.0.1:5555, with no ADB handshake
     */
    public static Debugging debuggingOff(boolean settingOff, Port port) {
        if (port == Port.ANSWERED) return Debugging.STILL_ON;
        return settingOff && port == Port.REFUSED ? Debugging.PROVED_OFF : Debugging.NOT_PROVED;
    }

    /** PROMPT.md step 7: Wireless debugging is switched off first only when it read "1". */
    public static String debuggingOffCommand(String adbWifi) {
        return "1".equals(adbWifi == null ? null : adbWifi.trim())
                ? HomeSetupCommands.DEBUGGING_OFF_WITH_WIRELESS : HomeSetupCommands.DEBUGGING_OFF;
    }
}

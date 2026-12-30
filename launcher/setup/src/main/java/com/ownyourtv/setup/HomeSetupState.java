package com.ownyourtv.setup;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What {@code state.json} says (docs/install/on-tv-setup.md): the journal of the last run, the TV as it was before the
 * first run, and the few marks the dialog needs. Immutable; {@link HomeSetupStore} reads and writes it. A file that
 * exists but cannot be read is {@link #UNREADABLE}, never taken for {@link #EMPTY}: which launcher to put back would
 * then be a guess.
 */
public final class HomeSetupState {
    /** A boot count or a time that is not there. */
    public static final long NONE = -1;

    /** Where the last run got to. Written before each part it names, so it may be behind, never ahead. */
    public enum Journal {
        /** No run, or a run that stopped before changing anything. */
        NONE,
        /** The original state is saved; nothing is switched off yet (the plan's step 5). */
        PREPARED,
        /**
         * The setup helper was seen switched off in boot {@link #bootCount()} (step 8); the restart is pending or has
         * just happened. The stock launcher is still on.
         */
        HELPER_OFF,
        /** The guarded line is about to run, or ran (step 9). */
        SWITCHING_OFF,
        /** Verified as Home and recorded (step 10). */
        DONE,
        /** Putting the TV's own Home back (step 11, or the viewer asked); not finished while it says so. */
        PUTTING_BACK,
        /** The TV's own Home is back and verified. */
        PUT_BACK
    }

    /** A package as the TV listed it. */
    public enum PackageState {
        ENABLED,
        DISABLED,
        ABSENT
    }

    /** Why a run put the TV's own Home back, for the dialog's "Put back" step. */
    public enum Reason {
        /** The viewer asked, from Launcher settings. */
        ASKED,
        /** The guarded line kept the stock launcher on (the setup helper was still a Home candidate, or ours not). */
        STOCK_KEPT,
        /** The checks after the switch did not show OwnYourTV as Home. */
        NOT_VERIFIED,
        /** The setup helper was on again with the stock launcher off: the stock launcher was switched on at once. */
        HELPER_CAME_BACK,
        /** A run that had been interrupted was undone. */
        INTERRUPTED
    }

    public static final HomeSetupState EMPTY = new HomeSetupState(true, Journal.NONE, null, null, null, false,
            Collections.emptyMap(), NONE, NONE, false, null, false);
    public static final HomeSetupState UNREADABLE = new HomeSetupState(false, Journal.NONE, null, null, null, false,
            Collections.emptyMap(), NONE, NONE, false, null, false);

    private final boolean readable;
    private final Journal journal;
    private final String stock;
    private final String stockHome;
    private final String homeBefore;
    private final boolean helperOff;
    private final Map<String, PackageState> original;
    private final long bootCount;
    private final long keyProvedAt;
    private final boolean unseen;
    private final Reason reason;
    private final boolean cannot;

    HomeSetupState(boolean readable, Journal journal, String stock, String stockHome, String homeBefore,
                   boolean helperOff, Map<String, PackageState> original, long bootCount, long keyProvedAt,
                   boolean unseen, Reason reason, boolean cannot) {
        this.readable = readable;
        this.journal = journal;
        this.stock = stock;
        this.stockHome = stockHome;
        this.homeBefore = homeBefore;
        this.helperOff = helperOff;
        this.original = Collections.unmodifiableMap(new LinkedHashMap<>(original));
        this.bootCount = bootCount;
        this.keyProvedAt = keyProvedAt;
        this.unseen = unseen;
        this.reason = reason;
        this.cannot = cannot;
    }

    /** False for {@link #UNREADABLE}: the file is there and cannot be read. */
    public boolean readable() {
        return readable;
    }

    public Journal journal() {
        return journal;
    }

    /**
     * True while a run is unfinished: something may be switched off, or the restart and the switch after it are still
     * to come. The dialog then opens whenever OwnYourTV is opened, and recovery runs with the viewer at it.
     */
    public boolean unfinished() {
        return readable && (journal == Journal.PREPARED || journal == Journal.HELPER_OFF
                || journal == Journal.SWITCHING_OFF || journal == Journal.PUTTING_BACK);
    }

    /**
     * True when Setup changed this TV (the setup helper off, or Home taken over) and it was not put back: the settings
     * row offers "Put back".
     */
    public boolean takenOver() {
        return readable && (journal == Journal.HELPER_OFF || journal == Journal.SWITCHING_OFF
                || journal == Journal.DONE || journal == Journal.PUTTING_BACK);
    }

    /** The stock launcher of the last run (one of {@link StockLaunchers#KNOWN}); null before any run. */
    public String stock() {
        return stock;
    }

    /** Its Home component as the TV named it before the run; null before any run. */
    public String stockHome() {
        return stockHome;
    }

    /** Who answered Home before the first run (a component, or the chooser); null before any run. First one wins. */
    public String homeBefore() {
        return homeBefore;
    }

    /** Whether the last run switches the setup helper off (the rules' decision). */
    public boolean helperOff() {
        return helperOff;
    }

    /** Each package's state before the first run that recorded it. First record wins; later runs only add. */
    public Map<String, PackageState> original() {
        return original;
    }

    /** The original state of {@code pkg}, or null when no run recorded it. */
    public PackageState originalOf(String pkg) {
        return original.get(pkg);
    }

    /**
     * The TV's boot count ({@code Settings.Global.BOOT_COUNT}) in which the setup helper was seen switched off
     * ({@link Journal#HELPER_OFF}); kept through the switch and "done"; {@link #NONE} otherwise.
     */
    public long bootCount() {
        return bootCount;
    }

    /** When the key was last proved remembered by the TV (milliseconds, the host's clock); {@link #NONE} if never. */
    public long keyProvedAt() {
        return keyProvedAt;
    }

    /** True while the last result (Restart, Done, Put back) has not been seen by the viewer. */
    public boolean unseen() {
        return unseen;
    }

    /** Why the TV's own Home was put back; null when it was not. */
    public Reason reason() {
        return reason;
    }

    /** True when the dialog said "Cannot" and the offer is not to be repeated (the settings row still opens it). */
    public boolean cannot() {
        return cannot;
    }

    // ---- Changes, for the store ----

    HomeSetupState journal(Journal next) {
        return new HomeSetupState(true, next, stock, stockHome, homeBefore, helperOff, original, bootCount,
                keyProvedAt, unseen, reason, cannot);
    }

    /**
     * A new run: its stock launcher and helper decision, the journal "prepared", and the original state merged in
     * (what is recorded already stays as it is). The reason and the unseen mark of an earlier run go.
     */
    HomeSetupState prepared(String runStock, String runStockHome, String home, boolean runHelperOff,
                            Map<String, PackageState> states) {
        Map<String, PackageState> merged = new LinkedHashMap<>(original);
        for (Map.Entry<String, PackageState> entry : states.entrySet()) {
            merged.putIfAbsent(entry.getKey(), entry.getValue());
        }
        return new HomeSetupState(true, Journal.PREPARED, runStock, runStockHome,
                homeBefore != null ? homeBefore : home, runHelperOff, merged, NONE, keyProvedAt, false, null, cannot);
    }

    /** "Helper off", seen in boot {@code boot}; the result (Restart) is unseen. */
    HomeSetupState helperSeenOff(long boot) {
        return new HomeSetupState(true, Journal.HELPER_OFF, stock, stockHome, homeBefore, helperOff, original, boot,
                keyProvedAt, true, null, cannot);
    }

    /**
     * After the restart the setup helper was on again: no run (nothing else was ever changed), and "Cannot" remembered
     * for this TV, in one write.
     */
    HomeSetupState helperCameBack() {
        return new HomeSetupState(true, Journal.NONE, stock, stockHome, homeBefore, helperOff, original, NONE,
                keyProvedAt, false, null, true);
    }

    HomeSetupState done() {
        return new HomeSetupState(true, Journal.DONE, stock, stockHome, homeBefore, helperOff, original, bootCount,
                keyProvedAt, true, null, cannot);
    }

    /** "Putting back" for {@code why}: the reason is kept for a put-back recovery finishes; the unseen mark stays. */
    HomeSetupState puttingBack(Reason why) {
        return new HomeSetupState(true, Journal.PUTTING_BACK, stock, stockHome, homeBefore, helperOff, original,
                bootCount, keyProvedAt, unseen, why, cannot);
    }

    /** {@code complete}: the stock Home was verified ({@link Journal#PUT_BACK}); otherwise it stays PUTTING_BACK. */
    HomeSetupState putBack(Reason why, boolean complete) {
        return new HomeSetupState(true, complete ? Journal.PUT_BACK : Journal.PUTTING_BACK, stock, stockHome,
                homeBefore, helperOff, original, NONE, keyProvedAt, true, why, cannot);
    }

    HomeSetupState reset() {
        return new HomeSetupState(true, Journal.NONE, stock, stockHome, homeBefore, helperOff, original, NONE,
                keyProvedAt, false, null, cannot);
    }

    HomeSetupState keyProved(long at) {
        return new HomeSetupState(true, journal, stock, stockHome, homeBefore, helperOff, original, bootCount, at,
                unseen, reason, cannot);
    }

    HomeSetupState seen() {
        return new HomeSetupState(true, journal, stock, stockHome, homeBefore, helperOff, original, bootCount,
                keyProvedAt, false, reason, cannot);
    }

    HomeSetupState cannot(boolean remembered) {
        return new HomeSetupState(true, journal, stock, stockHome, homeBefore, helperOff, original, bootCount,
                keyProvedAt, unseen, reason, remembered);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof HomeSetupState)) return false;
        HomeSetupState o = (HomeSetupState) other;
        return readable == o.readable && journal == o.journal && equal(stock, o.stock)
                && equal(stockHome, o.stockHome) && equal(homeBefore, o.homeBefore) && helperOff == o.helperOff
                && original.equals(o.original) && bootCount == o.bootCount && keyProvedAt == o.keyProvedAt
                && unseen == o.unseen && reason == o.reason && cannot == o.cannot;
    }

    @Override
    public int hashCode() {
        return journal.hashCode() * 31 + original.hashCode() + (readable ? 1 : 0);
    }

    private static boolean equal(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    @Override
    public String toString() {
        if (!readable) return "HomeSetupState{unreadable}";
        return "HomeSetupState{" + journal + ", stock " + stock + ", helper off " + helperOff + ", boot " + bootCount
                + (unseen ? ", unseen" : "") + (reason != null ? ", " + reason : "") + (cannot ? ", cannot" : "")
                + "}";
    }
}

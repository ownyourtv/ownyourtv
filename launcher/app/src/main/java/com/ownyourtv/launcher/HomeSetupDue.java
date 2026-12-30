package com.ownyourtv.launcher;

import com.ownyourtv.setup.CleanupModels;
import com.ownyourtv.setup.CleanupState;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.HomeSetupSteps;
import com.ownyourtv.setup.StockLaunchers;

/**
 * Whether Home opens "Set up as Home" by itself, and what the Launcher settings row says (D.b step 2, "How it works",
 * points 2 and 7), as plain logic so it runs in JVM tests. {@link HomeSetup} gives it the record's copy, who is Home and
 * its own state; {@link HomeDialogRules} puts the answer first, before every other dialog or page.
 */
final class HomeSetupDue {
    /** Why Home would open the dialog by itself now. */
    enum Due {
        /** Nothing for Setup: the usual pages follow. */
        NONE,
        /** A dialog session exists and no run is in flight: it opens, whatever the viewer closed before. */
        SESSION,
        /**
         * The record says a run is unfinished or a result was not seen, or the clean-up's record holds an offer not
         * answered or an unfinished clean-up: it opens unless the viewer closed it here.
         */
        RECORD,
        /** A new offer: it opens once per process, unless the viewer left it. */
        OFFER,
        /** A run is in flight: no page of ours opens by itself, Setup's own dialog included. */
        RUN_IN_FLIGHT
    }

    /** The Launcher settings row. */
    enum Row {
        HIDDEN,
        /** "Set up as Home": also takes an unfinished run up where it stopped. */
        SET_UP,
        /** "Put the TV's home screen back": after a finished takeover. */
        PUT_BACK
    }

    private HomeSetupDue() {
    }

    /**
     * @param session  a dialog session exists
     * @param running  a run is in flight
     * @param record   the main thread's copy of the record
     * @param cleanup  the main thread's copy of the clean-up's record
     * @param model    this TV's tagged model, or null
     * @param ours     OwnYourTV's package
     * @param home     the package that answers Home now ({@link StockLaunchers#CHOOSER} for Android's chooser), or
     *                 null when none does
     */
    static Due due(boolean session, boolean running, HomeSetupState record, CleanupState cleanup,
                   CleanupModels.Model model, String ours, String home) {
        if (running) return Due.RUN_IN_FLIGHT;
        if (session) return Due.SESSION;
        if (holdsRecord(record, cleanup, model)) return Due.RECORD;
        // An unreadable record says neither: it is treated as no record here, and "Cannot" as not remembered.
        boolean cannot = record.readable() && record.cannot();
        if (!cannot && ours != null && !ours.equals(home)
                && (StockLaunchers.known(home) || StockLaunchers.CHOOSER.equals(home))) {
            return Due.OFFER;
        }
        return Due.NONE;
    }

    /**
     * Whether Setup holds Home, so that MainActivity's "open an app at start" and "on wake" jumps are not made: a dialog
     * session, a run in flight, an unfinished run, a result not yet seen, a clean-up offer not answered or a clean-up
     * unfinished.
     */
    static boolean holdsHome(boolean session, boolean running, HomeSetupState record, CleanupState cleanup,
                             CleanupModels.Model model) {
        return session || running || holdsRecord(record, cleanup, model);
    }

    /**
     * The records ask for the dialog: a run unfinished or a result unseen; after a takeover's "done", a clean-up offer
     * for this TV's own model not answered, or a clean-up (or its put-back) unfinished.
     */
    private static boolean holdsRecord(HomeSetupState record, CleanupState cleanup, CleanupModels.Model model) {
        if (!record.readable()) return false;
        if (record.unfinished() || record.unseen()) return true;
        return record.journal() == HomeSetupState.Journal.DONE
                && (HomeSetupSteps.offers(cleanup, model) || cleanup.unfinished());
    }

    /**
     * The settings row: hidden when OwnYourTV is Home and Setup did not change this TV; "Put the TV's home screen back"
     * after a finished takeover (the record says "done"), and while the clean-up's put-back is unfinished (a press
     * tries it again); "Set up as Home" in every other case, an unfinished run, an unfinished clean-up (a press goes
     * on with it) and an unreadable record included.
     */
    static Row row(HomeSetupState record, CleanupState cleanup, String ours, String home) {
        boolean taken = record.readable() && (record.journal() == HomeSetupState.Journal.DONE
                || record.journal() == HomeSetupState.Journal.PUTTING_BACK);
        if (taken && cleanup.readable() && cleanup.journal() == CleanupState.Journal.PUTTING_BACK) return Row.PUT_BACK;
        if (taken && cleanup.readable() && cleanup.journal() == CleanupState.Journal.STARTED) return Row.SET_UP;
        if (record.readable() && record.journal() == HomeSetupState.Journal.DONE) return Row.PUT_BACK;
        boolean oursIsHome = ours != null && ours.equals(home);
        if (oursIsHome && record.readable() && !record.unfinished()) return Row.HIDDEN;
        return Row.SET_UP;
    }
}

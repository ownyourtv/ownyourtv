package com.ownyourtv.launcher;

import com.ownyourtv.setup.CleanupState;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.StockLaunchers;
import com.ownyourtv.setup.TestStates;

import org.junit.Test;

import static com.ownyourtv.launcher.HomeSetupDue.Due;
import static com.ownyourtv.launcher.HomeSetupDue.Row;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** When Home opens "Set up as Home" by itself, and the settings row (D.b step 2, points 2 and 7). */
public class HomeSetupDueTest {
    private static final String OURS = "com.ownyourtv.launcher";
    private static final String LAUNCHERX = "com.google.android.apps.tv.launcherx";
    private static final String OTHER = "com.example.otherlauncher";

    @Test public void aSessionOpensAndARunInFlightOpensNothing() {
        assertEquals(Due.SESSION, HomeSetupDue.due(true, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, OURS));
        assertEquals(Due.RUN_IN_FLIGHT, HomeSetupDue.due(true, true, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, LAUNCHERX));
        assertEquals(Due.RUN_IN_FLIGHT, HomeSetupDue.due(false, true, TestStates.of(HomeSetupState.Journal.DONE,
                true), CleanupState.EMPTY, null, OURS, OURS));
    }

    @Test public void anUnfinishedRunOrAnUnseenResultOpensAlsoWhenOursIsHome() {
        for (HomeSetupState.Journal journal : new HomeSetupState.Journal[]{HomeSetupState.Journal.PREPARED,
                HomeSetupState.Journal.HELPER_OFF, HomeSetupState.Journal.SWITCHING_OFF,
                HomeSetupState.Journal.PUTTING_BACK}) {
            assertEquals(journal.toString(), Due.RECORD,
                    HomeSetupDue.due(false, false, TestStates.of(journal, false), CleanupState.EMPTY, null, OURS, OURS));
        }
        assertEquals("Done not seen", Due.RECORD,
                HomeSetupDue.due(false, false, TestStates.of(HomeSetupState.Journal.DONE, true), CleanupState.EMPTY, null, OURS, OURS));
        assertEquals("Put back not seen, over the stock Home", Due.RECORD,
                HomeSetupDue.due(false, false, TestStates.of(HomeSetupState.Journal.PUT_BACK, true), CleanupState.EMPTY, null, OURS, LAUNCHERX));
    }

    @Test public void oursHomeWithNothingPendingOpensNothing() {
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, OURS));
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, TestStates.of(HomeSetupState.Journal.DONE, false),
                CleanupState.EMPTY, null, OURS, OURS));
    }

    @Test public void aNewOfferOnlyOverAKnownLauncherOrTheChooser() {
        for (String stock : StockLaunchers.KNOWN) {
            assertEquals(stock, Due.OFFER, HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, stock));
        }
        assertEquals(Due.OFFER, HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, StockLaunchers.CHOOSER));
    }

    @Test public void anotherHomeKeptOnPurposeIsNotOffered() {
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, OTHER));
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, null));
        assertEquals("the setup helper as Home", Due.NONE,
                HomeSetupDue.due(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null, OURS, StockLaunchers.SETUP_HELPER));
    }

    @Test public void cannotRememberedIsNotOffered() {
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, TestStates.cannot(), CleanupState.EMPTY, null, OURS, LAUNCHERX));
    }

    @Test public void aFinishedTakeoverWithTheStockLauncherBackIsOfferedAgain() {
        assertEquals(Due.OFFER, HomeSetupDue.due(false, false, TestStates.of(HomeSetupState.Journal.DONE, false),
                CleanupState.EMPTY, null, OURS, LAUNCHERX));
    }

    @Test public void anUnreadableRecordFollowsTheOfferRule() {
        assertEquals(Due.OFFER, HomeSetupDue.due(false, false, HomeSetupState.UNREADABLE, CleanupState.EMPTY, null, OURS, LAUNCHERX));
        assertEquals(Due.NONE, HomeSetupDue.due(false, false, HomeSetupState.UNREADABLE, CleanupState.EMPTY, null, OURS, OURS));
    }

    @Test public void setupHoldsHomeWhileASessionARunAnUnfinishedRunOrAnUnseenResult() {
        assertTrue(HomeSetupDue.holdsHome(true, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null));
        assertTrue(HomeSetupDue.holdsHome(false, true, HomeSetupState.EMPTY, CleanupState.EMPTY, null));
        assertTrue(HomeSetupDue.holdsHome(false, false, TestStates.of(HomeSetupState.Journal.HELPER_OFF, true), CleanupState.EMPTY, null));
        assertTrue(HomeSetupDue.holdsHome(false, false, TestStates.of(HomeSetupState.Journal.DONE, true), CleanupState.EMPTY, null));
        assertFalse(HomeSetupDue.holdsHome(false, false, TestStates.of(HomeSetupState.Journal.DONE, false), CleanupState.EMPTY, null));
        assertFalse(HomeSetupDue.holdsHome(false, false, HomeSetupState.EMPTY, CleanupState.EMPTY, null));
        assertFalse(HomeSetupDue.holdsHome(false, false, HomeSetupState.UNREADABLE, CleanupState.EMPTY, null));
    }

    @Test public void theSettingsRow() {
        assertEquals("ours Home, Setup did not change this TV", Row.HIDDEN,
                HomeSetupDue.row(HomeSetupState.EMPTY, CleanupState.EMPTY, OURS, OURS));
        assertEquals("a finished takeover", Row.PUT_BACK,
                HomeSetupDue.row(TestStates.of(HomeSetupState.Journal.DONE, false), CleanupState.EMPTY, OURS, OURS));
        assertEquals("not Home", Row.SET_UP, HomeSetupDue.row(HomeSetupState.EMPTY, CleanupState.EMPTY, OURS, LAUNCHERX));
        assertEquals("another Home", Row.SET_UP, HomeSetupDue.row(HomeSetupState.EMPTY, CleanupState.EMPTY, OURS, OTHER));
        assertEquals("an unfinished run takes it up where it stopped", Row.SET_UP,
                HomeSetupDue.row(TestStates.of(HomeSetupState.Journal.SWITCHING_OFF, false), CleanupState.EMPTY, OURS, OURS));
        assertEquals("put back", Row.SET_UP,
                HomeSetupDue.row(TestStates.of(HomeSetupState.Journal.PUT_BACK, false), CleanupState.EMPTY, OURS, LAUNCHERX));
        assertEquals("an unreadable record", Row.SET_UP, HomeSetupDue.row(HomeSetupState.UNREADABLE, CleanupState.EMPTY, OURS, OURS));
    }

    // ---- The clean-up (D.b step 3) ----

    @Test public void anOfferHoldsHomeOnlyForThisTvsOwnModel() {
        HomeSetupState done = TestStates.seen(TestStates.of(HomeSetupState.Journal.DONE, true));
        assertEquals(Due.RECORD, HomeSetupDue.due(false, false, done, TestStates.offered(), TestStates.model(), OURS,
                OURS));
        assertTrue(HomeSetupDue.holdsHome(false, false, done, TestStates.offered(), TestStates.model()));
        assertEquals("no tagged model now", Due.NONE, HomeSetupDue.due(false, false, done, TestStates.offered(), null,
                OURS, OURS));
        assertFalse(HomeSetupDue.holdsHome(false, false, done, TestStates.offered(), null));
        assertEquals("an unfinished clean-up holds Home", Due.RECORD, HomeSetupDue.due(false, false, done,
                TestStates.started(), TestStates.model(), OURS, OURS));
    }

    @Test public void theRowWhileACleanUpOrItsPutBackIsUnfinished() {
        HomeSetupState done = TestStates.seen(TestStates.of(HomeSetupState.Journal.DONE, true));
        assertEquals("an unfinished clean-up: a press goes on with it", Row.SET_UP,
                HomeSetupDue.row(done, TestStates.started(), OURS, OURS));
        assertEquals("a cleaned TV", Row.PUT_BACK, HomeSetupDue.row(done, TestStates.cleaned(1, 0), OURS, OURS));
        CleanupState puttingBack = TestStates.cleanup(TestStates.cleaned(1, 0), CleanupState.Journal.PUTTING_BACK);
        assertEquals("the clean-up's put-back stopped: a press tries again", Row.PUT_BACK,
                HomeSetupDue.row(TestStates.of(HomeSetupState.Journal.PUTTING_BACK, false), puttingBack, OURS, OURS));
        assertEquals(Row.PUT_BACK, HomeSetupDue.row(done, puttingBack, OURS, OURS));
        assertEquals("a put-back stopped in its Home part, as before", Row.SET_UP,
                HomeSetupDue.row(TestStates.of(HomeSetupState.Journal.PUTTING_BACK, false),
                        TestStates.cleanup(TestStates.cleaned(1, 0), CleanupState.Journal.PUT_BACK), OURS, OURS));
    }
}

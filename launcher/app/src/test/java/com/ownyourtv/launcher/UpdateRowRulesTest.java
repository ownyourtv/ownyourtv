package com.ownyourtv.launcher;

import com.gathin.tvhome.R;
import com.ownyourtv.update.Updater;

import org.junit.Test;

import java.util.EnumMap;
import java.util.Map;

import static com.ownyourtv.launcher.UpdateRowRules.State;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * What the "Software update" row of Launcher settings says: every state, and every event in every state (a press, word
 * of the run's end, no word in time, the page shown again), and when the row is on the page at all.
 */
public class UpdateRowRulesTest {
    /** What the row says after a check whose run ended each way: every End is decided here, a new one too. */
    private static Map<Updater.End, State> afterTheRun() {
        Map<Updater.End, State> said = new EnumMap<>(Updater.End.class);
        said.put(Updater.End.UP_TO_DATE, State.UP_TO_DATE);
        said.put(Updater.End.NOTHING_MORE, State.FAILED);
        said.put(Updater.End.REFUSED, State.CHECKING);
        said.put(Updater.End.WAITS_FOR_VIEWER, State.VERSION);
        said.put(Updater.End.INSTALL_STARTED, State.VERSION);
        said.put(Updater.End.AGAIN_IN_AN_HOUR, State.VERSION);
        return said;
    }

    /** Rules brought to {@code state} by the events that lead there. */
    private static UpdateRowRules in(State state) {
        UpdateRowRules rules = new UpdateRowRules();
        switch (state) {
            case CHECKING:
                assertTrue(rules.pressed());
                break;
            case UP_TO_DATE:
                assertTrue(rules.pressed());
                rules.runEnded(Updater.End.UP_TO_DATE);
                break;
            case FAILED:
                assertTrue(rules.pressed());
                rules.noWord();
                break;
            case VERSION:
            default:
                break;
        }
        assertEquals(state, rules.state());
        return rules;
    }

    // The start

    @Test public void theRowStartsWithTheVersion() {
        assertEquals(State.VERSION, new UpdateRowRules().state());
    }

    // A press

    @Test public void aPressStartsACheckFromEveryStateButChecking() {
        for (State state : new State[]{State.VERSION, State.UP_TO_DATE, State.FAILED}) {
            UpdateRowRules rules = in(state);
            assertTrue(state.name(), rules.pressed());
            assertEquals(state.name(), State.CHECKING, rules.state());
        }
    }

    @Test public void aPressWhileCheckingDoesNothing() {
        UpdateRowRules rules = in(State.CHECKING);
        assertFalse("no second run is asked for", rules.pressed());
        assertFalse(rules.pressed());
        assertEquals(State.CHECKING, rules.state());
        // The check that is under way still ends as its run says.
        rules.runEnded(Updater.End.UP_TO_DATE);
        assertEquals(State.UP_TO_DATE, rules.state());
    }

    // Word of the run's end

    @Test public void everyEndOfTheRunIsDecided() {
        Map<Updater.End, State> said = afterTheRun();
        for (Updater.End end : Updater.End.values()) {
            assertTrue(end.name() + " is not decided", said.containsKey(end));
            UpdateRowRules rules = in(State.CHECKING);
            rules.runEnded(end);
            assertEquals(end.name(), said.get(end), rules.state());
        }
    }

    @Test public void upToDateIsSaidOnlyOnTheServersWord() {
        for (Updater.End end : Updater.End.values()) {
            UpdateRowRules rules = in(State.CHECKING);
            rules.runEnded(end);
            assertEquals(end.name(), end == Updater.End.UP_TO_DATE, rules.state() == State.UP_TO_DATE);
        }
    }

    @Test public void aFailureSaysCouldNotCheck() {
        UpdateRowRules rules = in(State.CHECKING);
        rules.runEnded(Updater.End.NOTHING_MORE);
        assertEquals(State.FAILED, rules.state());
    }

    @Test public void aRunRefusedWhileOneOfTheLaunchersOwnIsUnderWayIsAskedForAgain() {
        // Right after the TV started: its own check is under way when the viewer presses the row.
        UpdateRowRules rules = in(State.CHECKING);
        assertTrue("ask again shortly", rules.runEnded(Updater.End.REFUSED));
        assertEquals(State.CHECKING, rules.state());
        assertTrue("and again, while it is still refused", rules.runEnded(Updater.End.REFUSED));
        assertFalse("the run that got through settles the row", rules.runEnded(Updater.End.UP_TO_DATE));
        assertEquals(State.UP_TO_DATE, rules.state());

        UpdateRowRules noWord = in(State.CHECKING);
        assertTrue(noWord.runEnded(Updater.End.REFUSED));
        noWord.noWord();
        assertEquals("the wait that began at the press still ends it", State.FAILED, noWord.state());
        assertFalse("and a late refusal asks nothing more", noWord.runEnded(Updater.End.REFUSED));
    }

    @Test public void onlyARefusedRunIsAskedForAgain() {
        for (Updater.End end : Updater.End.values()) {
            UpdateRowRules rules = in(State.CHECKING);
            assertEquals(end.name(), end == Updater.End.REFUSED, rules.runEnded(end));
        }
        assertFalse(in(State.CHECKING).runEnded(null));
        assertTrue(UpdateRowRules.ASK_AGAIN_MS * 10 < UpdateRowRules.WAIT_MS);
    }

    @Test public void wordAfterTheInstallersStatusPutsTheVersionBack() {
        UpdateRowRules rules = in(State.CHECKING);
        rules.runEnded(null);
        assertEquals(State.VERSION, rules.state());
    }

    @Test public void wordOfARunCountsOnlyWhileChecking() {
        for (State state : new State[]{State.VERSION, State.UP_TO_DATE, State.FAILED}) {
            for (Updater.End end : Updater.End.values()) {
                UpdateRowRules rules = in(state);
                rules.runEnded(end);
                assertEquals(state + " " + end, state, rules.state());
            }
            UpdateRowRules rules = in(state);
            rules.runEnded(null);
            assertEquals(state + " with no End", state, rules.state());
        }
    }

    // No word in time

    @Test public void theRowWaitsAMinuteForWord() {
        assertEquals(60_000, UpdateRowRules.WAIT_MS);
    }

    @Test public void noWordInTimeSaysCouldNotCheck() {
        UpdateRowRules rules = in(State.CHECKING);
        rules.noWord();
        assertEquals(State.FAILED, rules.state());
    }

    @Test public void noWordCountsOnlyWhileChecking() {
        for (State state : new State[]{State.VERSION, State.UP_TO_DATE, State.FAILED}) {
            UpdateRowRules rules = in(state);
            rules.noWord();
            assertEquals(state.name(), state, rules.state());
        }
    }

    @Test public void wordThatComesAfterTheWaitChangesNothing() {
        UpdateRowRules rules = in(State.CHECKING);
        rules.noWord();
        rules.runEnded(Updater.End.UP_TO_DATE);
        assertEquals(State.FAILED, rules.state());
    }

    // The page shown again

    @Test public void thePageShownAgainPutsTheVersionBack() {
        for (State state : new State[]{State.VERSION, State.UP_TO_DATE, State.FAILED}) {
            UpdateRowRules rules = in(state);
            rules.pageShown();
            assertEquals(state.name(), State.VERSION, rules.state());
        }
    }

    @Test public void thePageShownAgainLeavesACheckUnderWay() {
        UpdateRowRules rules = in(State.CHECKING);
        rules.pageShown();
        assertEquals(State.CHECKING, rules.state());
        assertFalse("still no second run", rules.pressed());
        rules.noWord();
        assertEquals(State.FAILED, rules.state());
    }

    // One after another

    @Test public void aCheckCanFollowACheck() {
        UpdateRowRules rules = new UpdateRowRules();
        assertTrue(rules.pressed());
        rules.runEnded(Updater.End.NOTHING_MORE);
        assertEquals(State.FAILED, rules.state());
        assertTrue(rules.pressed());
        rules.runEnded(Updater.End.UP_TO_DATE);
        assertEquals(State.UP_TO_DATE, rules.state());
        assertTrue(rules.pressed());
        rules.runEnded(null);
        assertEquals(State.VERSION, rules.state());
        assertTrue(rules.pressed());
        assertEquals(State.CHECKING, rules.state());
    }

    // The text

    @Test public void eachStateHasItsOwnText() {
        assertEquals(R.string.oytv_update_row_version, in(State.VERSION).text());
        assertEquals(R.string.oytv_update_row_checking, in(State.CHECKING).text());
        assertEquals(R.string.oytv_update_row_up_to_date, in(State.UP_TO_DATE).text());
        assertEquals(R.string.oytv_update_row_failed, in(State.FAILED).text());
    }

    // Whether the row is on the page

    @Test public void theRowIsShownOnlyWithAnUpdaterAndAVersionToName() {
        assertTrue(UpdateRowRules.shown(true, "0.1.0"));
        assertFalse("a build with no updater", UpdateRowRules.shown(false, "0.1.0"));
        assertFalse("Android does not state the version", UpdateRowRules.shown(true, null));
        assertFalse(UpdateRowRules.shown(true, ""));
        assertFalse(UpdateRowRules.shown(false, null));
    }

    // The End's name, as the update process's word carries it to the row

    @Test public void theEndIsReadBackByName() {
        for (Updater.End end : Updater.End.values()) assertEquals(end, HomeUpdate.endNamed(end.name()));
        assertNull(HomeUpdate.endNamed(null));
        assertNull(HomeUpdate.endNamed(""));
        assertNull(HomeUpdate.endNamed("up_to_date"));
        assertNull(HomeUpdate.endNamed("SOMETHING_ELSE"));
    }

    @Test public void onlyTheWordThatTheInstallStartsClosesThePage() {
        for (Updater.End end : Updater.End.values()) {
            assertEquals(end.name(), end == Updater.End.INSTALL_STARTED, UpdateRowRules.installStarts(end));
        }
        assertFalse(UpdateRowRules.installStarts(null));
    }
}

package com.ownyourtv.launcher;

import android.view.KeyEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AdFocusRouteTest {
    private static final int COLUMNS = 4;

    @Test public void aShownVisibleAdTakesFocus() {
        assertNull(AdFocusRoute.refusal(false, false, true, true));
    }

    @Test public void reorderModeIsRefusedEvenWithAnAd() {
        assertEquals(AdFocusRoute.Refusal.REORDER, AdFocusRoute.refusal(true, false, true, true));
        assertEquals(AdFocusRoute.Refusal.REORDER, AdFocusRoute.refusal(true, false, false, false));
    }

    @Test public void dockEditIsRefusedAndNamedAsSuch() {
        // Edit-dock mode is a reorder session upstream: both flags are on, and the refusal names the narrower mode.
        assertEquals(AdFocusRoute.Refusal.DOCK_EDIT, AdFocusRoute.refusal(true, true, true, true));
        assertEquals(AdFocusRoute.Refusal.DOCK_EDIT, AdFocusRoute.refusal(false, true, true, true));
    }

    @Test public void noAdIsRefused() {
        assertEquals(AdFocusRoute.Refusal.NO_AD, AdFocusRoute.refusal(false, false, false, false));
    }

    @Test public void aFadedOutAdIsRefused() {
        assertEquals(AdFocusRoute.Refusal.FADED, AdFocusRoute.refusal(false, false, true, false));
    }

    @Test public void theRefusalFollowsTheSlotSignals() {
        float[] fades = {1f, 0.5f, 0f};
        for (boolean room : new boolean[] {true, false}) {
            for (boolean ad : new boolean[] {true, false}) {
                for (float fade : fades) {
                    boolean shown = SlotSignals.containerShown(false, room, ad);
                    boolean visible = SlotSignals.adVisible(false, room, fade, ad);
                    AdFocusRoute.Refusal refusal = AdFocusRoute.refusal(false, false, shown, visible);
                    String name = "room=" + room + " ad=" + ad + " fade=" + fade;
                    // Focus is allowed exactly while the ad is visible, partly faded included.
                    assertEquals(name, visible, refusal == null);
                    if (!shown) assertEquals(name, AdFocusRoute.Refusal.NO_AD, refusal);
                    else if (fade == 0f) assertEquals(name, AdFocusRoute.Refusal.FADED, refusal);
                }
            }
        }
    }

    @Test public void refusalTextsAreTheLoggedOnes() {
        assertEquals("reorder", AdFocusRoute.Refusal.REORDER.text);
        assertEquals("dock-edit", AdFocusRoute.Refusal.DOCK_EDIT.text);
        assertEquals("no ad", AdFocusRoute.Refusal.NO_AD.text);
        assertEquals("faded", AdFocusRoute.Refusal.FADED.text);
        assertEquals("dock", AdFocusRoute.Entry.DOCK.text);
        assertEquals("top bar", AdFocusRoute.Entry.TOP_BAR.text);
    }

    @Test public void upLeavesTheGridFromTheDockRowOnly() {
        for (int position = 0; position < COLUMNS; position++) {
            assertTrue("dock " + position, AdFocusRoute.upLeavesGrid(position, false, COLUMNS));
        }
        assertFalse(AdFocusRoute.upLeavesGrid(COLUMNS, false, COLUMNS));
        assertFalse(AdFocusRoute.upLeavesGrid(COLUMNS + 3, false, COLUMNS));
    }

    @Test public void inASingleRowEveryTileIsInTheDockRow() {
        for (int position = 0; position < 3 * COLUMNS; position++) {
            assertTrue("single row " + position, AdFocusRoute.upLeavesGrid(position, true, COLUMNS));
        }
    }

    @Test public void arrowsOnTheAd() {
        assertEquals(AdFocusRoute.Move.TOP_BAR, AdFocusRoute.onAd(KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(AdFocusRoute.Move.DOCK, AdFocusRoute.onAd(KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(AdFocusRoute.Move.STAY, AdFocusRoute.onAd(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(AdFocusRoute.Move.STAY, AdFocusRoute.onAd(KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(AdFocusRoute.Move.NONE, AdFocusRoute.onAd(KeyEvent.KEYCODE_DPAD_CENTER));
        assertEquals(AdFocusRoute.Move.NONE, AdFocusRoute.onAd(KeyEvent.KEYCODE_ENTER));
        assertEquals(AdFocusRoute.Move.NONE, AdFocusRoute.onAd(KeyEvent.KEYCODE_BACK));
        assertEquals(AdFocusRoute.Move.NONE, AdFocusRoute.onAd(KeyEvent.KEYCODE_MENU));
    }

    @Test public void enteredFromTheDockDownReturnsToThatTile() {
        for (int position = 0; position < COLUMNS; position++) {
            assertEquals(position, AdFocusRoute.returnTile(AdFocusRoute.Entry.DOCK, position, false, COLUMNS));
        }
    }

    @Test public void enteredFromTheTopBarDownReturnsToTheDockColumn() {
        // The last focused tile was in a row below the dock: Down goes to the dock tile in its column, as a pill does.
        assertEquals(1, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 9, false, COLUMNS));
        assertEquals(3, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 7, false, COLUMNS));
        assertEquals(2, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 2, false, COLUMNS));
        assertEquals(0, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 12, false, 6));
    }

    @Test public void singleRowReturnsToTheExactTile() {
        // Past the column count too: a single row has no columns to fold into.
        assertEquals(9, AdFocusRoute.returnTile(AdFocusRoute.Entry.DOCK, 9, true, COLUMNS));
        assertEquals(9, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 9, true, COLUMNS));
        assertEquals(2, AdFocusRoute.returnTile(AdFocusRoute.Entry.TOP_BAR, 2, true, COLUMNS));
    }
}

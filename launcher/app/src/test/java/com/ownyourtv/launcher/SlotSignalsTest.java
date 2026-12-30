package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SlotSignalsTest {
    private static final float SHOWN = 1f;
    private static final float HALF_FADED = 0.5f;
    private static final float SCROLLED_AWAY = 0f;

    /** {destroyed, room, fade, ad available} -> {container shown, placement on screen, ad visible}. */
    private static final Object[][] TABLE = {
            // No ad yet, room, not scrolled: the placement is on screen so a request can go out; nothing is visible.
            {false, true, SHOWN, false, false, true, false},
            // An ad, room, shown: everything on.
            {false, true, SHOWN, true, true, true, true},
            // An ad, room, half faded by the scroll: still on screen and visible.
            {false, true, HALF_FADED, true, true, true, true},
            // An ad, room, scrolled away: the container stays (at alpha 0), but neither signal is on.
            {false, true, SCROLLED_AWAY, true, true, false, false},
            // No ad, scrolled away: nothing.
            {false, true, SCROLLED_AWAY, false, false, false, false},
            // No room in the layout: nothing, ad or no ad.
            {false, false, SHOWN, true, false, false, false},
            {false, false, SHOWN, false, false, false, false},
            // Destroyed: nothing, whatever else holds.
            {true, true, SHOWN, true, false, false, false},
            {true, true, SHOWN, false, false, false, false},
    };

    @Test public void theTwoSignalsAreKeptApart() {
        for (Object[] row : TABLE) {
            boolean destroyed = (Boolean) row[0];
            boolean room = (Boolean) row[1];
            float fade = (Float) row[2];
            boolean ad = (Boolean) row[3];
            String name = "destroyed=" + destroyed + " room=" + room + " fade=" + fade + " ad=" + ad;
            assertEquals("container " + name, row[4], SlotSignals.containerShown(destroyed, room, ad));
            assertEquals("placement " + name, row[5], SlotSignals.placementOnScreen(destroyed, room, fade));
            assertEquals("visible " + name, row[6], SlotSignals.adVisible(destroyed, room, fade, ad));
        }
    }

    @Test public void theFadeFollowsTheScroll() {
        assertEquals(1f, SlotSignals.fade(0, 96), 0f);
        assertEquals(0.5f, SlotSignals.fade(48, 96), 1e-6f);
        assertEquals(0f, SlotSignals.fade(96, 96), 0f);
        assertEquals(0f, SlotSignals.fade(500, 96), 0f);
        assertEquals(1f, SlotSignals.fade(-10, 96), 0f);
        assertEquals(0f, SlotSignals.fade(1, 0), 0f);
    }
}

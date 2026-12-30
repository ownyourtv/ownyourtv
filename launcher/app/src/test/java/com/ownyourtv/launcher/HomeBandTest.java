package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** {@link HomeBand}, with 1080p numbers: Clean's need 462, Rich's 511. */
public class HomeBandTest {
    @Test public void withNoActiveSlotTheBandIsUpstreams() {
        assertEquals(208, HomeBand.reserve(208, 0, 521));
        assertEquals(24, HomeBand.reserve(24, 0, 521));
    }

    @Test public void rowsBelowTheDockDoNotShrinkTheAd() {
        // Upstream lowers the band to show rows below the dock; the band still holds the ad's need.
        assertEquals(462, HomeBand.forSlot(208, 462, 557));
        assertEquals(511, HomeBand.forSlot(324, 511, 592));
    }

    @Test public void aHigherUpstreamBandIsNotKeptSoTheAdSitsAtTheSamePlaceInEveryLayout() {
        // Smaller app tiles (more per row) or a single row leave upstream a higher band; the slot's band is its need.
        assertEquals(462, HomeBand.forSlot(519, 462, 521));
        assertEquals(462, HomeBand.forSlot(552, 462, 640));
        assertEquals(511, HomeBand.forSlot(532, 511, 592));
    }

    @Test public void withNoSlotRichKeepsTheTitleRoomAndUpstreamsHigherBand() {
        assertEquals(248, HomeBand.reserve(208, 248, 521));
        assertEquals(532, HomeBand.reserve(532, 248, 592));
    }

    @Test public void theDockRowStaysWholeOnScreen() {
        // A need above the lowest dock is cut to it: the ad shrinks rather than push the dock row off screen.
        assertEquals(500, HomeBand.forSlot(440, 511, 500));
        assertEquals(100, HomeBand.forSlot(100, 462, -5));
    }
}

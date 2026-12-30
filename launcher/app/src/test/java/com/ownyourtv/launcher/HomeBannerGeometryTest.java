package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

public class HomeBannerGeometryTest {
    private static final SlotLayout DOCK = new SlotLayout(true, true, false);
    // The resources at density 2 (a 1080p TV): floor 120dp, margins 8 and 25dp, and a 48dp strip (12dp, a 24dp
    // heading, 8dp, 4dp).
    private static final HeadingStrip STRIP = new HeadingStrip(24, 48, 16, 8);
    private static final HomeBannerGeometry GEOMETRY = new HomeBannerGeometry(DOCK, 240, 16, 50, STRIP, 4, 1);

    /** 1080p: the wrapper is 1920 less 2 x 56dp. */
    private static final int WRAPPER = 1696;

    @Test public void theStripIsItsFourPartsAndSitsAtTheBandsBottom() {
        assertEquals(96, STRIP.total());
        assertEquals(532 - 8 - 16 - 48, STRIP.boxTop(532));
    }

    @Test public void theReserveIsTheMarginTheFullWidthBannerAndTheStrip() {
        assertEquals(16 + 399 + 96, GEOMETRY.reserve(WRAPPER));   // 1596 / 4 = 399
        assertEquals(0, GEOMETRY.reserve(0));                     // no width yet
    }

    @Test public void theReserveIsNeverUnderTheFloor() {
        HomeBannerGeometry small = new HomeBannerGeometry(DOCK, 240, 0, 50, new HeadingStrip(0, 0, 0, 0), 4, 1);
        assertEquals(240, small.reserve(400));
    }

    @Test public void aLayoutWithoutADockRowHasNoBannerAndReservesNothing() {
        HomeBannerGeometry geometry = new HomeBannerGeometry(new SlotLayout(false, true, false), 240, 16, 50,
                STRIP, 4, 1);
        assertEquals(SlotFit.Reason.NO_DOCK_ROW, geometry.refusal());
        assertEquals(0, geometry.reserve(WRAPPER));
        assertEquals(SlotFit.Reason.NO_DOCK_ROW, geometry.fit(511, WRAPPER).reason());
    }

    @Test public void atItsReserveTheBannerIsFullWidthOnTheStrip() {
        // As measured on the box at 1080p: "slot fits 1596x399 at 50,16 (band 511, wrapper 1696 px)".
        SlotBounds banner = GEOMETRY.fit(511, WRAPPER).bounds();
        assertEquals(1596, banner.width);
        assertEquals(399, banner.height);
        assertEquals(50, banner.left);
        assertEquals(16, banner.top);
        assertEquals(511 - STRIP.total(), banner.top + banner.height);
    }

    @Test public void aHigherBandKeepsTheSizeAndStandsTheBannerOnTheStrip() {
        for (int band : new int[]{512, 532, 600, 1000}) {
            SlotBounds banner = GEOMETRY.fit(band, WRAPPER).bounds();
            assertEquals("band " + band, 1596, banner.width);
            assertEquals("band " + band, 399, banner.height);
            assertEquals("band " + band, 50, banner.left);
            assertEquals("band " + band, band - STRIP.total(), banner.top + banner.height);
        }
    }

    @Test public void aLowerBandShrinksTheBannerCentredAboveTheStrip() {
        SlotBounds banner = GEOMETRY.fit(461, WRAPPER).bounds();
        assertEquals(349, banner.height);        // 461 - 16 - 96
        assertEquals(1396, banner.width);
        assertEquals(150, banner.left);          // (1696 - 1396) / 2
        assertEquals(WRAPPER - banner.right(), banner.left);
        assertEquals(16, banner.top);
    }

    @Test public void anOddLeftoverStillCentresWithinAPixel() {
        HomeBannerGeometry geometry = new HomeBannerGeometry(DOCK, 0, 0, 0, new HeadingStrip(0, 0, 0, 0), 4, 1);
        SlotBounds banner = geometry.fit(100, 401).bounds();
        assertEquals(400, banner.width);
        assertEquals(0, banner.left);
        assertEquals(1, 401 - banner.right());
    }

    @Test public void aBandUnderTheFloorHidesTheBannerWithItsReason() {
        SlotFit<SlotBounds> under = GEOMETRY.fit(239, WRAPPER);
        assertFalse(under.fits());
        assertEquals(SlotFit.Reason.BAND_UNDER_FLOOR, under.reason());
        assertNull(under.bounds());
        SlotBounds smallest = GEOMETRY.fit(240, WRAPPER).bounds();
        assertEquals(128, smallest.height);      // 240 - 16 - 96
        assertEquals(512, smallest.width);
        assertEquals(SlotFit.Reason.BAND_UNDER_FLOOR, GEOMETRY.fit(-1, WRAPPER).reason());
    }

    @Test public void noWidthYetHasNoBanner() {
        assertEquals(SlotFit.Reason.NO_WIDTH_YET, GEOMETRY.fit(511, 0).reason());
        assertEquals(SlotFit.Reason.NO_WIDTH_YET, GEOMETRY.fit(511, -1).reason());
    }

    @Test public void marginsAndAStripThatLeaveNoRoomHaveNoBanner() {
        assertEquals(SlotFit.Reason.NO_ROOM,
                new HomeBannerGeometry(DOCK, 10, 100, 0, new HeadingStrip(0, 0, 0, 100), 4, 1).fit(150, WRAPPER)
                        .reason());
        assertEquals(SlotFit.Reason.NO_ROOM, GEOMETRY.fit(511, 100).reason());   // the side margins take it all
        assertEquals(SlotFit.Reason.NO_ROOM,
                new HomeBannerGeometry(DOCK, 0, 0, 0, new HeadingStrip(0, 0, 0, 0), 4, 1).fit(100, 1).reason());
    }

    @Test(expected = IllegalArgumentException.class)
    public void aZeroAspectRatioIsRefused() {
        new HomeBannerGeometry(DOCK, 0, 0, 0, STRIP, 0, 1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void aNegativeStripIsRefused() {
        new HeadingStrip(0, -1, 0, 0);
    }
}

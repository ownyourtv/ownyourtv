package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HomeTileGeometryTest {
    private static final SlotLayout DEFAULT = new SlotLayout(true, true, false);
    private static final SlotLayout MIRRORED = new SlotLayout(true, true, true);
    private static final SlotLayout NO_TITLE = new SlotLayout(true, false, false);
    private static final SlotLayout NO_DOCK_ROW = new SlotLayout(false, true, false);

    // The resources at density 2 (a 1080p TV): floor 120dp, tile 207dp, margins 8, 16 and 24dp, title gap 32dp and
    // title minimum 160dp.
    private static HomeTileGeometry geometry(SlotLayout layout) {
        return new HomeTileGeometry(layout, 240, 414, 16, 32, 48, 64, 320, 16, 9);
    }

    private static final HomeTileGeometry GEOMETRY = geometry(DEFAULT);
    private static final int WRAPPER = 1696;
    /** The dock title's left edge in the wrapper: its shelf is 68dp from the screen, the wrapper 56dp. */
    private static final int TITLE_EDGE = 24;

    @Test public void theReserveIsTheMarginsAroundTheFixedTile() {
        assertNull(GEOMETRY.refusal());
        assertEquals(16 + 414 + 32, GEOMETRY.reserve());
    }

    @Test public void theReserveIsNeverUnderTheFloor() {
        HomeTileGeometry small = new HomeTileGeometry(DEFAULT, 240, 20, 0, 0, 48, 64, 320, 16, 9);
        assertEquals(240, small.reserve());
    }

    @Test public void aLayoutWithoutADockRowHasNoTileAndReservesNothing() {
        HomeTileGeometry geometry = geometry(NO_DOCK_ROW);
        assertEquals(SlotFit.Reason.NO_DOCK_ROW, geometry.refusal());
        assertEquals(0, geometry.reserve());
        SlotFit<HomeTileGeometry.Tile> fit = geometry.fit(462, WRAPPER, TITLE_EDGE);
        assertFalse(fit.fits());
        assertEquals(SlotFit.Reason.NO_DOCK_ROW, fit.reason());
    }

    @Test public void atItsReserveTheTileIsItsFixedSizeOnTheRight() {
        // As measured on the box at 1080p: "slot fits 736x414 at 912,16 (band 462, wrapper 1696 px)".
        HomeTileGeometry.Tile tile = GEOMETRY.fit(462, WRAPPER, TITLE_EDGE).bounds();
        assertEquals(736, tile.width);           // 414 * 16 / 9, rounded
        assertEquals(414, tile.height);
        assertEquals(912, tile.left);            // 1696 - 48 - 736
        assertEquals(16, tile.top);
        assertEquals(912 - 64 - TITLE_EDGE, tile.titleMaxWidth);
    }

    @Test public void aHigherBandKeepsTheSizeAndStandsTheTileOnTheDock() {
        for (int band : new int[]{463, 519, 600, 830}) {
            HomeTileGeometry.Tile tile = GEOMETRY.fit(band, WRAPPER, TITLE_EDGE).bounds();
            assertEquals("band " + band, 736, tile.width);
            assertEquals("band " + band, 414, tile.height);
            assertEquals("band " + band, 912, tile.left);
            assertEquals("band " + band, band - 32, tile.top + tile.height);
        }
    }

    @Test public void aLowerBandShrinksTheTileToFitIt() {
        HomeTileGeometry.Tile tile = GEOMETRY.fit(300, WRAPPER, TITLE_EDGE).bounds();
        assertEquals(252, tile.height);          // 300 - 16 - 32
        assertEquals(448, tile.width);           // 252 * 16 / 9
        assertEquals(16, tile.top);
        assertEquals(WRAPPER - 48 - 448, tile.left);
        assertEquals(413, GEOMETRY.fit(461, WRAPPER, TITLE_EDGE).bounds().height);
    }

    @Test public void mirroredTheTileGoesLeftAndTheTitleKeepsTheWidthToItsRight() {
        int titleRight = WRAPPER - TITLE_EDGE;
        HomeTileGeometry.Tile tile = geometry(MIRRORED).fit(462, WRAPPER, titleRight).bounds();
        assertEquals(48, tile.left);
        assertEquals(736, tile.width);
        assertEquals(16, tile.top);
        assertEquals(titleRight - tile.right() - 64, tile.titleMaxWidth);
    }

    @Test public void theTileIsNeverWiderThanHalfTheWrapper() {
        HomeTileGeometry tall = new HomeTileGeometry(DEFAULT, 240, 600, 16, 32, 48, 64, 320, 16, 9);
        HomeTileGeometry.Tile tile = tall.fit(830, WRAPPER, TITLE_EDGE).bounds();
        assertEquals(848, tile.width);
        assertEquals(477, tile.height);          // 848 * 9 / 16, rounded
        assertEquals(830 - 32, tile.top + tile.height);
    }

    @Test public void aBandUnderTheFloorHidesTheTileWithItsReason() {
        SlotFit<HomeTileGeometry.Tile> under = GEOMETRY.fit(239, WRAPPER, TITLE_EDGE);
        assertEquals(SlotFit.Reason.BAND_UNDER_FLOOR, under.reason());
        assertNull(under.bounds());
        assertTrue(under.toString().contains("239 < 240"));
        assertEquals(192, GEOMETRY.fit(240, WRAPPER, TITLE_EDGE).bounds().height);   // 240 - 16 - 32
        assertEquals(SlotFit.Reason.BAND_UNDER_FLOOR, GEOMETRY.fit(-1, WRAPPER, TITLE_EDGE).reason());
    }

    @Test public void noWidthYetHasNoTile() {
        assertEquals(SlotFit.Reason.NO_WIDTH_YET, GEOMETRY.fit(462, 0, TITLE_EDGE).reason());
        assertEquals(SlotFit.Reason.NO_WIDTH_YET, geometry(MIRRORED).fit(462, -1, 0).reason());
    }

    @Test public void marginsLargerThanTheBandLeaveNoRoom() {
        HomeTileGeometry tall = new HomeTileGeometry(NO_TITLE, 10, 200, 100, 100, 0, 0, 0, 16, 9);
        assertEquals(SlotFit.Reason.NO_ROOM, tall.fit(150, WRAPPER, 0).reason());
    }

    @Test public void aTitleSqueezedUnderItsMinimumHidesTheTile() {
        int edgeLeavingExactlyTheMinimum = 912 - 64 - 320;
        assertEquals(320, GEOMETRY.fit(462, WRAPPER, edgeLeavingExactlyTheMinimum).bounds().titleMaxWidth);
        SlotFit<HomeTileGeometry.Tile> squeezed = GEOMETRY.fit(462, WRAPPER, edgeLeavingExactlyTheMinimum + 1);
        assertEquals(SlotFit.Reason.TITLE_TOO_NARROW, squeezed.reason());
    }

    @Test public void withoutADockTitleNothingIsCappedOrSqueezed() {
        HomeTileGeometry geometry = geometry(NO_TITLE);
        HomeTileGeometry.Tile tile = geometry.fit(462, WRAPPER, 100_000).bounds();
        assertEquals(736, tile.width);
        assertEquals(-1, tile.titleMaxWidth);
        assertEquals(GEOMETRY.reserve(), geometry.reserve());
    }

    @Test(expected = IllegalArgumentException.class)
    public void aZeroAspectRatioIsRefused() {
        new HomeTileGeometry(DEFAULT, 0, 0, 0, 0, 0, 0, 0, 16, 0);
    }
}

package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RichHeadingDecorationTest {
    // At density 2 (a 1080p TV): 12dp gap above, a 24dp line box, 8dp gap below, 4dp clearance.
    private static final HeadingStrip STRIP = new HeadingStrip(24, 48, 16, 8);
    private static final float TEXT = 300.5f;

    @Test public void leftToRightTheTextStartsAtTheFirstTilesLeftEdge() {
        assertEquals(35f, RichHeadingDecoration.left(35, 269, TEXT, false), 0f);
        // Wherever the tile is, and however wide the text: only the tile's left edge counts.
        assertEquals(120f, RichHeadingDecoration.left(120, 480, 900f, false), 0f);
    }

    @Test public void mirroredTheTextEndsAtTheFirstTilesRightEdge() {
        // A mirrored grid puts the first tile on the right: 1661 is its right edge in a 1696 px wrapper.
        float left = RichHeadingDecoration.left(1427, 1661, TEXT, true);
        assertEquals(1661f - TEXT, left, 0f);
        assertEquals(1661f, left + TEXT, 0f);
    }

    @Test public void bothDirectionsAreMirrorImagesOfEachOther() {
        int wrapper = 1696;
        int tileLeft = 35;
        int tileRight = 269;
        float ltr = RichHeadingDecoration.left(tileLeft, tileRight, TEXT, false);
        float rtl = RichHeadingDecoration.left(wrapper - tileRight, wrapper - tileLeft, TEXT, true);
        assertEquals(ltr, wrapper - (rtl + TEXT), 0.001f);
    }

    @Test public void atRestTheLineBoxSitsAtTheStripsPlaceOverTheDock() {
        int band = 532;
        // The row's decorated top is the band's bottom at rest.
        assertEquals(STRIP.boxTop(band), RichHeadingDecoration.top(STRIP, band));
        assertEquals(532 - 8 - 16 - 48, RichHeadingDecoration.top(STRIP, band));
        // The box ends the gap and the clearance above the dock row.
        assertEquals(band - STRIP.clearance - STRIP.gapBelow,
                RichHeadingDecoration.top(STRIP, band) + STRIP.height);
    }

    @Test public void itMovesWithTheFirstRow() {
        int band = 532;
        for (int scrolled : new int[]{1, 40, 96, 300}) {
            assertEquals(RichHeadingDecoration.top(STRIP, band) - scrolled,
                    RichHeadingDecoration.top(STRIP, band - scrolled));
        }
    }

    @Test public void itFadesAsTheFirstRowLeavesItsPlace() {
        int band = 532;
        int distance = 96;
        assertEquals(1f, RichHeadingDecoration.alpha(band, band, distance), 0f);
        // A row below its place (a layout pass not yet parked) is not faded.
        assertEquals(1f, RichHeadingDecoration.alpha(band, band + 30, distance), 0f);
        assertEquals(0.5f, RichHeadingDecoration.alpha(band, band - 48, distance), 0.001f);
        assertEquals(0f, RichHeadingDecoration.alpha(band, band - 96, distance), 0f);
        assertEquals(0f, RichHeadingDecoration.alpha(band, band - 400, distance), 0f);
        // A zero distance cannot divide by zero: any move hides it.
        assertEquals(0f, RichHeadingDecoration.alpha(band, band - 1, 0), 0f);
    }

    @Test public void theDockTitleIsLiftedClearOfTheHeading() {
        // The line box, the gap and clearance under it, and the title gap, less what upstream already leaves:
        // 48 + 16 + 8 + 20 - 52 = 40 px.
        assertEquals(40, RichHeadingDecoration.titleLift(STRIP, 20, 52));
        // A title already far enough above the dock is not moved.
        assertEquals(0, RichHeadingDecoration.titleLift(STRIP, 20, 200));
    }

    @Test public void withTheShippedDimensTheTitleEndsAboveTheHeadingAtEveryDensity() {
        for (float density : new float[]{1f, 1.33125f, 1.5f, 2f, 3f}) {
            SlotDimens dimens = new SlotDimens(density);
            HeadingStrip strip = dimens.strip();
            int gap = dimens.px("oytv_rich_title_gap");
            int aboveRow = dimens.px("oytv_rich_title_above_row");
            int lift = RichHeadingDecoration.titleLift(strip, gap, aboveRow);
            int band = 532;
            int titleBottom = band - aboveRow - lift;
            assertTrue("density " + density + ": title bottom " + titleBottom + ", heading top "
                            + RichHeadingDecoration.top(strip, band),
                    titleBottom + gap <= RichHeadingDecoration.top(strip, band));
            assertTrue(gap > 0);
        }
    }

    @Test public void at1080pTheTitleRisesTwentyDp() {
        SlotDimens dimens = new SlotDimens(2f);
        assertEquals(40, RichHeadingDecoration.titleLift(dimens.strip(), dimens.px("oytv_rich_title_gap"),
                dimens.px("oytv_rich_title_above_row")));
    }
}

package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Where Home shows the earnings: the pill shows exactly where the SDK offers the page, outside upstream's top_menu;
 * with top_menu the pill stays hidden and the gear menu offers the row. Who is offered the page is the SDK's rule
 * (held by the SDK's own tests).
 */
public class EarningsPillTest {
    @Test public void thePillIsHiddenWhereTheEarningsAreNotOffered() {
        assertFalse(EarningsPill.shown(false, false));
        assertFalse(EarningsPill.shown(false, true));
    }

    @Test public void thePillShowsWhereTheEarningsAreOffered() {
        assertTrue(EarningsPill.shown(true, false));
    }

    @Test public void withTopMenuThePillStaysHiddenAndTheGearMenuOffersTheRow() {
        assertFalse(EarningsPill.shown(true, true));
    }
}

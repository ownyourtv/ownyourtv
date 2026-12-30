package com.ownyourtv.launcher;

/**
 * What {@link HomeAdHost} shows and tells its ad slot, as plain logic so it runs in JVM tests. Two signals are kept
 * apart (the ad server contract, section 6), and Home being in front is the slot's own start and stop:
 *
 * <ul>
 *   <li>{@link #placementOnScreen}: the layout has room for the slot and it is not scrolled away, whether or not
 *       there is an ad. It gates requests, so a slot with nothing to show still asks when one is due.</li>
 *   <li>{@link #adVisible}: an ad is in the shown container and not faded out. It gates reporting, and marks the
 *       moment an ad was shown.</li>
 * </ul>
 *
 * <p>The container is shown while there is an ad and room for it ({@link #containerShown}), at the fade's alpha.
 */
final class SlotSignals {
    private SlotSignals() {
    }

    /**
     * The slot's alpha for a grid scrolled {@code scrollOffset} pixels down: 1 at the top, 0 once the rows have
     * moved {@code fadeDistance} up over it (game_day's panel uses the same expression).
     */
    static float fade(int scrollOffset, int fadeDistance) {
        return Math.max(0f, 1f - Math.max(0, scrollOffset) / (float) Math.max(1, fadeDistance));
    }

    /** Whether the container is shown (at the fade's alpha, so it may be fully faded out). */
    static boolean containerShown(boolean destroyed, boolean room, boolean adAvailable) {
        return !destroyed && room && adAvailable;
    }

    /** Whether the slot's place is on screen, ad or no ad. */
    static boolean placementOnScreen(boolean destroyed, boolean room, float fade) {
        return !destroyed && room && fade > 0f;
    }

    /** Whether an ad is on screen: in the shown container and not faded out. */
    static boolean adVisible(boolean destroyed, boolean room, float fade, boolean adAvailable) {
        return containerShown(destroyed, room, adAvailable) && fade > 0f;
    }
}

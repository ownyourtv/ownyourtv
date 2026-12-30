package com.ownyourtv.launcher;

/**
 * What of the Home layout decides where the ad slot can go, beyond the band and the wrapper's width. The columns and
 * the rows below the dock, Clean's or Rich's, act only through the band upstream computes from them, so a geometry
 * needs nothing else from them.
 */
final class SlotLayout {
    /** The first row is a separate dock with a band above it; without one there is nowhere for the slot. */
    final boolean dockRow;
    /** The dock title (the focused app's big name) shares the band: Clean's tile then sits beside it. */
    final boolean dockTitle;
    /** The menu bar is mirrored (Hebrew): the dock title is on the right, so Clean's tile goes left. */
    final boolean mirrored;

    SlotLayout(boolean dockRow, boolean dockTitle, boolean mirrored) {
        this.dockRow = dockRow;
        this.dockTitle = dockTitle;
        this.mirrored = mirrored;
    }
}

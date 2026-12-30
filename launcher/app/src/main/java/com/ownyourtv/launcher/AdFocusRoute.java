package com.ownyourtv.launcher;

import android.view.KeyEvent;

/**
 * The remote's path through Home's ad, as plain logic so it runs in JVM tests (in the style of upstream's
 * GridNavigation). The ad is a stop both ways: dock Up, ad, Up, top bar; top bar Down, ad, Down, the dock tile focus
 * came from. {@link HomeAdHost} asks it; with no ad to stop at, navigation is upstream's.
 */
final class AdFocusRoute {
    private AdFocusRoute() {
    }

    /** Where focus came into the ad from. */
    enum Entry {
        DOCK("dock"),
        TOP_BAR("top bar");

        /** As logged: "ad focus entered from dock". */
        final String text;

        Entry(String text) {
            this.text = text;
        }
    }

    /** Why the ad may not take focus now. */
    enum Refusal {
        /** Upstream's reorder mode: its arrows move between tiles and pills only. */
        REORDER("reorder"),
        /** Edit-dock mode, a kind of reorder session. */
        DOCK_EDIT("dock-edit"),
        /** No ad in a shown container: no ad, no room for it, or Home destroyed. */
        NO_AD("no ad"),
        /** An ad is in the container but the rows have scrolled over it until it is fully faded out. */
        FADED("faded");

        /** As logged: "ad focus refused: reorder". */
        final String text;

        Refusal(String text) {
            this.text = text;
        }
    }

    /** What an arrow does while the ad has focus. */
    enum Move {
        /** Up: on to the top bar, where Up from the dock goes. */
        TOP_BAR,
        /** Down: back to the dock tile captured at entry ({@link #returnTile}). */
        DOCK,
        /** Left and Right: consumed, focus stays on the ad. */
        STAY,
        /** Not an arrow: not the route's business. */
        NONE
    }

    /**
     * Whether the ad may take focus, or why not; null when it may. Editing modes come first, so a refusal names the
     * mode even when there is no ad.
     *
     * @param containerShown {@link SlotSignals#containerShown}: an ad in a shown container
     * @param adVisible      {@link SlotSignals#adVisible}: that, and not faded out by the scroll
     */
    static Refusal refusal(boolean reordering, boolean dockEditing, boolean containerShown, boolean adVisible) {
        if (dockEditing) return Refusal.DOCK_EDIT;
        if (reordering) return Refusal.REORDER;
        if (!containerShown) return Refusal.NO_AD;
        if (!adVisible) return Refusal.FADED;
        return null;
    }

    /**
     * Whether Up from the tile at {@code position} leaves the grid for the top bar in upstream's navigation: from the
     * dock row, which in a single row is every tile, also those past the column count.
     */
    static boolean upLeavesGrid(int position, boolean singleRow, int columns) {
        return singleRow || position < columns;
    }

    /** What the arrow {@code keyCode} does on the ad. */
    static Move onAd(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                return Move.TOP_BAR;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return Move.DOCK;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return Move.STAY;
            default:
                return Move.NONE;
        }
    }

    /**
     * The tile Down from the ad goes back to, captured when focus enters it. From the dock: that tile. From the top
     * bar: the tile Down from a pill goes to with no ad, {@code position} being the last focused tile then: that tile
     * in a single row, its dock column otherwise.
     */
    static int returnTile(Entry from, int position, boolean singleRow, int columns) {
        if (from == Entry.DOCK || singleRow) return position;
        return position % columns;
    }
}

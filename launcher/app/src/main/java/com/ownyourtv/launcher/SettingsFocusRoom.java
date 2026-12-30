package com.ownyourtv.launcher;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;

/**
 * Room around the focused row of Launcher settings. The page is one long scrolling column, and Android scrolls it only
 * just far enough to bring a newly focused row into view: a row reached with Down ended flush against the bottom edge
 * of the screen, the lower edge of its focus ring cut off there (and on a TV that overscans, part of the row with it);
 * the same at the top with Up. So each time focus moves on the page, the page is asked to show the focused row with
 * room around it: {@link #ROOM_BELOW_DP} below, and {@link #ROOM_ABOVE_DP} above, which is enough for the heading that
 * stands over a group of choices ("Home layout", "Advertising", "Apps per row"), so that a row reached with Up shows
 * its heading whole, not cut through. Where the page cannot scroll that far (its first and last rows) it scrolls as
 * far as it can, which is its own padding.
 */
public final class SettingsFocusRoom {
    /** The room kept below the focused row. */
    static final int ROOM_BELOW_DP = 24;
    /** The room kept above it: a group's heading (27dp of text, 10dp over its row) and a little air. */
    static final int ROOM_ABOVE_DP = 48;

    private SettingsFocusRoom() {
    }

    /** From the page's onCreate, once its content is set: from now on a focused row keeps its room. */
    public static void keep(Activity page) {
        View content = page.findViewById(android.R.id.content);
        if (content == null) return;
        float density = page.getResources().getDisplayMetrics().density;
        int above = Math.round(ROOM_ABOVE_DP * density);
        int below = Math.round(ROOM_BELOW_DP * density);
        // After Android's own scroll for the new focus: the page moves on by the room, smoothly.
        content.getViewTreeObserver().addOnGlobalFocusChangeListener((old, now) -> {
            if (now == null) return;
            int[] wanted = wanted(now.getWidth(), now.getHeight(), above, below);
            now.requestRectangleOnScreen(new Rect(wanted[0], wanted[1], wanted[2], wanted[3]), false);
        });
    }

    /**
     * What is to be on screen for a focused row of {@code width} by {@code height} pixels, in the row's own
     * coordinates (left, top, right, bottom): the row with {@code abovePx} above it and {@code belowPx} below it.
     */
    static int[] wanted(int width, int height, int abovePx, int belowPx) {
        return new int[]{0, -abovePx, width, height + belowPx};
    }
}

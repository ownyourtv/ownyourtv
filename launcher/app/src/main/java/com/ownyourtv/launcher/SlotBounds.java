package com.ownyourtv.launcher;

/**
 * Where Home's ad slot goes: a rectangle in pixels inside the grid's wrapper (the FrameLayout the slot's container
 * and the grid share), whose top is the top of the free band above the dock. What {@link HomeTileGeometry} and
 * {@link HomeBannerGeometry} give {@link HomeAdHost}.
 */
class SlotBounds {
    final int left;
    final int top;
    final int width;
    final int height;

    SlotBounds(int left, int top, int width, int height) {
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
    }

    final int right() {
        return left + width;
    }
}

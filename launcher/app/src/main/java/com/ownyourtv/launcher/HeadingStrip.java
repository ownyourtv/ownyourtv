package com.ownyourtv.launcher;

/**
 * The strip the Rich home keeps under its banner, at the bottom of the band, for the "Your applications" heading over
 * the dock: from the top, a gap under the banner, the heading's line box, a gap under it, and clearance above the
 * band's bottom for the focused dock tile's zoom and glass. Lengths in pixels. {@link HomeBannerGeometry} counts it
 * in both the banner's fit and its reserve, whether or not a heading is drawn.
 */
final class HeadingStrip {
    final int gapAbove;
    final int height;
    final int gapBelow;
    final int clearance;

    HeadingStrip(int gapAbove, int height, int gapBelow, int clearance) {
        if (gapAbove < 0 || height < 0 || gapBelow < 0 || clearance < 0) {
            throw new IllegalArgumentException("strip lengths must not be negative");
        }
        this.gapAbove = gapAbove;
        this.height = height;
        this.gapBelow = gapBelow;
        this.clearance = clearance;
    }

    /** The whole strip's height. */
    int total() {
        return gapAbove + height + gapBelow + clearance;
    }

    /**
     * The top of the heading's line box for a band {@code band} high, in the band's coordinates (0 is its top). Anchored
     * to the band's bottom, so it sits at the same place over the dock with a banner, with none, and whatever height
     * the banner was given.
     */
    int boxTop(int band) {
        return band - clearance - gapBelow - height;
    }
}

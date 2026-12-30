package com.ownyourtv.launcher;

/**
 * Where the Rich home's sponsored banner goes, as plain arithmetic so it runs in JVM tests. Every length is in pixels
 * and every position is relative to the grid's wrapper (see {@link SlotBounds}).
 *
 * <p>From the band's bottom up: the {@link HeadingStrip} for the heading over the dock, the banner standing on it,
 * and at least a margin above. The banner is always full width (the wrapper less a margin on each side), at the
 * placement's aspect ratio: a higher band leaves the room above it, and only a band too low to hold it makes it
 * smaller. It is centred across the wrapper, so a mirrored layout (Hebrew) needs nothing of its own.
 *
 * <p>Any layout with a dock row can host it, whatever its columns and rows below the dock (user, 11 Nov 2026). Its
 * {@link #reserve} is the band it asks for: the margin, the full-width banner and the strip.
 */
final class HomeBannerGeometry {
    private final SlotLayout layout;
    private final int floor;
    private final int marginTop;
    private final int marginSide;
    private final HeadingStrip strip;
    private final int aspectWidth;
    private final int aspectHeight;

    /**
     * @param layout      the layout's dock row (the rest does not move the banner)
     * @param floor       the lowest band the banner is shown in
     * @param marginTop   the least kept between the band's top and the banner
     * @param marginSide  between the wrapper's edges and the full-width banner
     * @param strip       kept under the banner, down to the band's bottom (the dock)
     * @param aspectWidth the placement's aspect ratio, such as 4:1
     */
    HomeBannerGeometry(SlotLayout layout, int floor, int marginTop, int marginSide, HeadingStrip strip,
                       int aspectWidth, int aspectHeight) {
        if (aspectWidth <= 0 || aspectHeight <= 0) throw new IllegalArgumentException("aspect ratio must be positive");
        this.layout = layout;
        this.floor = floor;
        this.marginTop = marginTop;
        this.marginSide = marginSide;
        this.strip = strip;
        this.aspectWidth = aspectWidth;
        this.aspectHeight = aspectHeight;
    }

    /** Why this layout can host no banner at all, or null when it can. */
    SlotFit.Reason refusal() {
        return layout.dockRow ? null : SlotFit.Reason.NO_DOCK_ROW;
    }

    /**
     * The band the banner asks for in a wrapper {@code wrapperWidth} wide: its top margin, the banner at full width
     * and the heading strip. Never under the floor; 0 when it cannot be hosted or the width is not known yet.
     */
    int reserve(int wrapperWidth) {
        if (refusal() != null || wrapperWidth <= 0) return 0;
        return Math.max(floor, marginTop + fullHeight(wrapperWidth) + strip.total());
    }

    /** The banner's height at full width: the wrapper less the side margins, in the placement's shape. */
    private int fullHeight(int wrapperWidth) {
        return Math.round((wrapperWidth - 2 * marginSide) * (float) aspectHeight / aspectWidth);
    }

    /** The banner for a band {@code band} high in a wrapper {@code wrapperWidth} wide, or why it does not fit. */
    SlotFit<SlotBounds> fit(int band, int wrapperWidth) {
        SlotFit.Reason refusal = refusal();
        if (refusal != null) return SlotFit.refused(refusal, "");
        if (wrapperWidth <= 0) return SlotFit.refused(SlotFit.Reason.NO_WIDTH_YET, "");
        if (band < floor) return SlotFit.refused(SlotFit.Reason.BAND_UNDER_FLOOR, band + " < " + floor + " px");
        // Full width, standing on the heading strip over the dock; smaller only in a band too low for it.
        int maxWidth = wrapperWidth - 2 * marginSide;
        int height = Math.min(fullHeight(wrapperWidth), band - marginTop - strip.total());
        int width = Math.min(maxWidth, Math.round(height * (float) aspectWidth / aspectHeight));
        if (height <= 0 || width <= 0) {
            return SlotFit.refused(SlotFit.Reason.NO_ROOM, "band " + band + ", wrapper " + wrapperWidth + " px");
        }
        return SlotFit.of(new SlotBounds((wrapperWidth - width) / 2, band - strip.total() - height, width, height));
    }
}

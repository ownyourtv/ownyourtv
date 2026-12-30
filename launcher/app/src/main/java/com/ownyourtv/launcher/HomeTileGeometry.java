package com.ownyourtv.launcher;

/**
 * Where the Clean home's sponsored tile goes, as plain arithmetic so it runs in JVM tests. Every length is in pixels
 * and every position is relative to the grid's wrapper (the FrameLayout the tile container and the grid share), whose
 * top is the top of the free band above the dock.
 *
 * <p>The tile sits in the band, on the side away from the dock title: right in the default layout, left when the
 * menu bar is mirrored (Hebrew). It has one fixed height, at the placement's aspect ratio and never wider than half
 * the wrapper, and stands on its bottom margin over the dock: a higher band leaves the room above it, and only a band
 * too low to hold it makes it smaller. With the dock title on, the title keeps the rest of the band's width, and the
 * tile does not fit when that would squeeze the title under its minimum.
 *
 * <p>Any layout with a dock row can host it, whatever its columns and rows below the dock (user, 11 Nov 2026). Its
 * {@link #reserve} is the band it asks for: its margins around the tile at its fixed height.
 */
final class HomeTileGeometry {
    /** The tile, inside the grid's wrapper, and the dock title's width beside it. */
    static final class Tile extends SlotBounds {
        /** The widest the dock title may be beside the tile, or -1 when there is no title to cap. */
        final int titleMaxWidth;

        Tile(int left, int top, int width, int height, int titleMaxWidth) {
            super(left, top, width, height);
            this.titleMaxWidth = titleMaxWidth;
        }
    }

    private final SlotLayout layout;
    private final int floor;
    private final int height;
    private final int marginTop;
    private final int marginBottom;
    private final int marginSide;
    private final int titleGap;
    private final int titleMinWidth;
    private final int aspectWidth;
    private final int aspectHeight;

    /**
     * @param layout        the layout's dock row, dock title and direction
     * @param floor         the lowest band the tile is shown in
     * @param height        the tile's height, the same in every layout; less only where the band cannot hold it
     * @param marginTop     the least kept between the band's top and the tile
     * @param marginBottom  between the tile and the band's bottom (the dock)
     * @param marginSide    between the wrapper's edge and the tile
     * @param titleGap      kept between the dock title and the tile
     * @param titleMinWidth the narrowest the dock title may be made; below it the tile does not fit
     * @param aspectWidth   the placement's aspect ratio, such as 16:9
     */
    HomeTileGeometry(SlotLayout layout, int floor, int height, int marginTop, int marginBottom, int marginSide,
                     int titleGap, int titleMinWidth, int aspectWidth, int aspectHeight) {
        if (aspectWidth <= 0 || aspectHeight <= 0) throw new IllegalArgumentException("aspect ratio must be positive");
        this.layout = layout;
        this.floor = floor;
        this.height = height;
        this.marginTop = marginTop;
        this.marginBottom = marginBottom;
        this.marginSide = marginSide;
        this.titleGap = titleGap;
        this.titleMinWidth = titleMinWidth;
        this.aspectWidth = aspectWidth;
        this.aspectHeight = aspectHeight;
    }

    /** Why this layout can host no tile at all, or null when it can. */
    SlotFit.Reason refusal() {
        return layout.dockRow ? null : SlotFit.Reason.NO_DOCK_ROW;
    }

    /** The band the tile asks for, which holds it at its fixed size: never under the floor; 0 when not hosted. */
    int reserve() {
        if (refusal() != null) return 0;
        return Math.max(floor, marginTop + height + marginBottom);
    }

    /**
     * The tile for a band {@code band} high in a wrapper {@code wrapperWidth} wide, or why it does not fit.
     *
     * @param titleEdge the dock title's fixed edge in the wrapper's coordinates: its left edge, or its right edge
     *                  when mirrored; ignored when the layout has no dock title
     */
    SlotFit<Tile> fit(int band, int wrapperWidth, int titleEdge) {
        SlotFit.Reason refusal = refusal();
        if (refusal != null) return SlotFit.refused(refusal, "");
        if (wrapperWidth <= 0) return SlotFit.refused(SlotFit.Reason.NO_WIDTH_YET, "");
        if (band < floor) return SlotFit.refused(SlotFit.Reason.BAND_UNDER_FLOOR, band + " < " + floor + " px");
        // The fixed size, standing on the bottom margin over the dock; smaller only in a band too low for it.
        int height = Math.min(this.height, band - marginTop - marginBottom);
        int width = Math.round(height * (float) aspectWidth / aspectHeight);
        int maxWidth = wrapperWidth / 2;
        if (width > maxWidth) {
            width = maxWidth;
            height = Math.round(width * (float) aspectHeight / aspectWidth);
        }
        boolean mirrored = layout.mirrored;
        int left = mirrored ? marginSide : wrapperWidth - marginSide - width;
        if (height <= 0 || width <= 0 || left < 0) {
            return SlotFit.refused(SlotFit.Reason.NO_ROOM, "band " + band + ", wrapper " + wrapperWidth + " px");
        }
        int titleMaxWidth = -1;
        if (layout.dockTitle) {
            titleMaxWidth = mirrored ? titleEdge - (left + width) - titleGap : left - titleGap - titleEdge;
            if (titleMaxWidth < titleMinWidth) {
                return SlotFit.refused(SlotFit.Reason.TITLE_TOO_NARROW, titleMaxWidth + " < " + titleMinWidth + " px");
            }
        }
        return SlotFit.of(new Tile(left, band - marginBottom - height, width, height, titleMaxWidth));
    }
}

package com.gathin.tvhome;

/**
 * Test only (OwnYourTV): upstream's tile and band arithmetic for a dock-row layout, opened to the ad geometry tests in
 * com.ownyourtv.launcher, which cannot reach AppAdapter's package-private methods. {@link #want} and
 * {@link #lowestDock} repeat MainActivity's grid layout listener expression by expression (from
 * {@code int tileW = AppAdapter.tileWidthPx(...)} down to the {@code adHost.reserveBand} line); keep them in step
 * with it.
 */
public final class UpstreamHomeBand {
    /** activity_main.xml: the grid's paddingStart and paddingEnd. */
    private static final float GRID_PADDING_DP = 10f;

    private final int gridWidth;
    private final int gridHeight;
    private final int columns;
    private final int rowsBelowDock;
    private final boolean dockTitle;
    private final boolean singleRow;
    private final boolean alwaysShowNames;
    private final int heroHeight;
    private final boolean appLibrary;
    private final float density;

    /**
     * @param gridWidth  the grid's width (the wrapper's), padding included
     * @param gridHeight the grid's height
     * @param alwaysShowNames config always_show_names: a single row keeps the names under its tiles
     * @param heroHeight the dock title's measured height, used only with the app library
     */
    public UpstreamHomeBand(int gridWidth, int gridHeight, int columns, int rowsBelowDock, boolean dockTitle,
                            boolean singleRow, boolean alwaysShowNames, boolean appLibrary, int heroHeight,
                            float density) {
        this.gridWidth = gridWidth;
        this.gridHeight = gridHeight;
        this.columns = columns;
        this.rowsBelowDock = rowsBelowDock;
        this.dockTitle = dockTitle;
        this.singleRow = singleRow;
        this.alwaysShowNames = alwaysShowNames;
        this.appLibrary = appLibrary;
        this.heroHeight = heroHeight;
        this.density = density;
    }

    /** View padding from XML, as Android rounds it. */
    private static int px(float dp, float density) {
        return Math.round(dp * density);
    }

    public int appTileWidth() {
        int inner = gridWidth - 2 * px(GRID_PADDING_DP, density);
        return AppAdapter.tileWidthPx(inner, gridHeight, columns, rowsBelowDock, dockTitle, true, density);
    }

    public int appTileHeight() {
        return AppAdapter.tileHeightPx(appTileWidth());
    }

    public int itemHeight() {
        return AppAdapter.itemHeightPx(appTileHeight(), density);
    }

    /** The dock row's height: an item plus DockDecoration's offsets. */
    public int dockRowHeight() {
        return itemHeight() + (int) (AppAdapter.DOCK_EXTRA_DP * density);
    }

    /** The band upstream asks for (the grid's top padding before OwnYourTV's reserve). */
    public int want() {
        int itemH = itemHeight();
        int gridRows = itemH * rowsBelowDock;
        int shelfClearance = appLibrary ? heroHeight + (int) (40 * density) : 0;
        int want = Math.max(shelfClearance,
                gridHeight - dockRowHeight() - gridRows - (int) (AppAdapter.BOTTOM_ROOM_DP * density));
        if (dockTitle && rowsBelowDock > 0) want = Math.max(want, (int) (AppAdapter.TITLE_ROOM_DP * density));
        if (singleRow && !alwaysShowNames) want += (int) (29 * density);   // no names under a single row's tiles
        return want;
    }

    public int gridHeight() {
        return gridHeight;
    }

    /** Upstream's room for the dock title above the dock, in dp (AppAdapter.TITLE_ROOM_DP). */
    public static float titleRoomDp() {
        return AppAdapter.TITLE_ROOM_DP;
    }

    /** What MainActivity passes as the lowest dock: the band at which the dock row still sits whole on screen. */
    public int lowestDock() {
        return gridHeight - dockRowHeight();
    }

    /** How many whole rows below the dock are on screen with a band {@code band} high. */
    public float rowsVisible(int band) {
        int below = gridHeight - band - dockRowHeight();
        return Math.max(0, below) / (float) itemHeight();
    }
}

package com.ownyourtv.launcher;

import com.gathin.tvhome.UpstreamHomeBand;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The slot in every layout P4 supports, at 1080p and 720p, from the shipped dimens and upstream's own tile and band
 * arithmetic ({@link UpstreamHomeBand}). The rule (user, 11 Nov 2026): the ad has one fixed size per template,
 * whatever the columns and the rows below the dock; it stands over the dock, the dock row stays whole on screen, and
 * what does not fit goes below the fold. Prints each case (build/test-results) for the box checks.
 */
public class HomeSlotSizesTest {
    private static final class Screen {
        final String name;
        final float density;
        final int wrapper;
        final int gridHeight;
        /** The fixed sizes: Clean's tile and Rich's banner, in pixels. */
        final int tileWidth;
        final int tileHeight;
        final int bannerWidth;
        final int bannerHeight;

        Screen(String name, float density, int wrapper, int gridHeight, int tileWidth, int tileHeight,
               int bannerWidth, int bannerHeight) {
            this.name = name;
            this.density = density;
            this.wrapper = wrapper;
            this.gridHeight = gridHeight;
            this.tileWidth = tileWidth;
            this.tileHeight = tileHeight;
            this.bannerWidth = bannerWidth;
            this.bannerHeight = bannerHeight;
        }

        /** The dock title's left edge in the wrapper: its shelf starts 68dp from the screen, the wrapper 56dp. */
        int titleEdge() {
            return Math.round(68 * density) - Math.round(56 * density);
        }

        /** The dock title's measured height (48sp name), only used with the app library: a generous guess. */
        int heroHeight() {
            return Math.round(64 * density);
        }
    }

    /** The grid's height under the top bar, as upstream's TileFitTest has it; the 720p screen is the same in dp. */
    private static final Screen P1080 = new Screen("1080p", 2f, 1696, 846, 736, 414, 1596, 399);
    /** 1280x720 at 213dpi (density 1.33125): 1280 less 2 x 75px; tile 207dp = 276px, banner 1130 - 2 x 33px. */
    private static final Screen P720 = new Screen("720p", 1.33125f, 1130, 564, 491, 276, 1064, 266);
    private static final Screen[] SCREENS = {P1080, P720};

    private static final class Case {
        final String what;
        final int band;
        final int want;
        final SlotFit<? extends SlotBounds> fit;
        final UpstreamHomeBand upstream;

        Case(String what, int band, int want, SlotFit<? extends SlotBounds> fit, UpstreamHomeBand upstream) {
            this.what = what;
            this.band = band;
            this.want = want;
            this.fit = fit;
            this.upstream = upstream;
        }
    }

    private static Case clean(Screen screen, int columns, int rows, boolean dockTitle, boolean singleRow,
                              boolean alwaysShowNames, boolean library) {
        HomeTileGeometry geometry = new SlotDimens(screen.density).tile(new SlotLayout(true, dockTitle, false));
        UpstreamHomeBand upstream = new UpstreamHomeBand(screen.wrapper, screen.gridHeight, columns, rows, dockTitle,
                singleRow, alwaysShowNames, library, screen.heroHeight(), screen.density);
        // As MainActivity: HomeAdHost.reserveBand(want, h - dockRow).
        int band = HomeBand.forSlot(upstream.want(), geometry.reserve(), upstream.lowestDock());
        String what = screen.name + " Clean " + columns + "x" + rows + (singleRow ? " single row" : "")
                + (alwaysShowNames ? " names" : "") + (library ? " library" : "") + (dockTitle ? "" : " no title");
        return print(new Case(what, band, upstream.want(), geometry.fit(band, screen.wrapper, screen.titleEdge()),
                upstream));
    }

    private static Case clean(Screen screen, int columns, int rows) {
        return clean(screen, columns, rows, true, false, false, false);
    }

    private static int titleBand(SlotDimens dimens) {
        return RichHeadingDecoration.titleBand(dimens.px("oytv_rich_title_room"), dimens.strip(),
                dimens.px("oytv_rich_title_gap"), dimens.px("oytv_rich_title_above_row"));
    }

    /** Rich's layout as HomeTemplate forces it: a dock row with its title, no single row, no app library. */
    private static UpstreamHomeBand richUpstream(Screen screen, int columns, int rows) {
        return new UpstreamHomeBand(screen.wrapper, screen.gridHeight, columns, rows, true, false, false, false, 0,
                screen.density);
    }

    private static Case rich(Screen screen, int columns, int rows) {
        SlotDimens dimens = new SlotDimens(screen.density);
        HomeBannerGeometry geometry = dimens.banner(new SlotLayout(true, true, false));
        UpstreamHomeBand upstream = richUpstream(screen, columns, rows);
        // HomeAdHost.minBand: the banner's reserve, at least the lifted dock title's room.
        int need = Math.max(geometry.reserve(screen.wrapper), titleBand(dimens));
        int band = HomeBand.forSlot(upstream.want(), need, upstream.lowestDock());
        return print(new Case(screen.name + " Rich " + columns + "x" + rows, band, upstream.want(),
                geometry.fit(band, screen.wrapper), upstream));
    }

    private static Case print(Case c) {
        System.out.println(String.format(Locale.ROOT, "%-40s app tile %dx%d, band %d (upstream %d, lowest dock %d), "
                        + "slot %s, rows below visible %.2f", c.what, c.upstream.appTileWidth(),
                c.upstream.appTileHeight(), c.band, c.want, c.upstream.lowestDock(), c.fit,
                c.upstream.rowsVisible(c.band)));
        return c;
    }

    /** The dock row ends inside the grid: OwnYourTV's band never pushes it off screen. */
    private static void assertDockOnScreen(String what, int band, UpstreamHomeBand upstream) {
        assertTrue(what + ": dock row ends at " + (band + upstream.dockRowHeight()) + ", grid at "
                + upstream.gridHeight(), band + upstream.dockRowHeight() <= upstream.gridHeight());
    }

    /** Clean's tile at its fixed size, on the side away from the title, standing on its bottom margin over the dock. */
    private static void assertCleanTile(Screen screen, Case c) {
        SlotDimens dimens = new SlotDimens(screen.density);
        assertTrue(c.what + ": " + c.fit, c.fit.fits());
        SlotBounds tile = c.fit.bounds();
        assertEquals(c.what, screen.tileWidth, tile.width);
        assertEquals(c.what, screen.tileHeight, tile.height);
        assertEquals(c.what, screen.wrapper - dimens.px("oytv_ad_tile_margin_side"), tile.right());
        assertEquals(c.what, c.band - dimens.px("oytv_ad_tile_margin_bottom"), tile.top + tile.height);
        assertTrue(c.what + ": top " + tile.top, tile.top >= dimens.px("oytv_ad_tile_margin_top"));
        assertDockOnScreen(c.what, c.band, c.upstream);
    }

    /** Rich's banner at full width, centred, standing on the heading strip over the dock. */
    private static void assertRichBanner(Screen screen, Case c) {
        SlotDimens dimens = new SlotDimens(screen.density);
        assertTrue(c.what + ": " + c.fit, c.fit.fits());
        SlotBounds banner = c.fit.bounds();
        assertEquals(c.what, screen.bannerWidth, banner.width);
        assertEquals(c.what, screen.bannerHeight, banner.height);
        assertEquals(c.what, dimens.px("oytv_ad_banner_margin_side"), banner.left);
        assertEquals(c.what, c.band - dimens.strip().total(), banner.top + banner.height);
        assertTrue(c.what + ": top " + banner.top, banner.top >= dimens.px("oytv_ad_banner_margin_top"));
        assertDockOnScreen(c.what, c.band, c.upstream);
    }

    @Test public void cleanHasOneSizeForEveryColumnAndRowChoice() {
        for (Screen screen : SCREENS) {
            for (int columns = 4; columns <= 7; columns++) {
                for (int rows = 0; rows <= 3; rows++) {
                    for (boolean title : new boolean[]{true, false}) {
                        assertCleanTile(screen, clean(screen, columns, rows, title, false, false, false));
                    }
                }
            }
        }
    }

    @Test public void cleanHasTheSameSizeInASingleRowAndWithTheAppLibrary() {
        for (Screen screen : SCREENS) {
            for (int columns = 4; columns <= 7; columns++) {
                assertCleanTile(screen, clean(screen, columns, 0, true, true, false, false));
                assertCleanTile(screen, clean(screen, columns, 0, true, true, true, false));
                for (int rows = 0; rows <= 3; rows++) {
                    assertCleanTile(screen, clean(screen, columns, rows, true, false, false, true));
                }
            }
        }
    }

    @Test public void cleanAsMeasuredOnTheBox() {
        // 1080p, 4 and 7 columns with rows below: "slot fits 736x414 at 912,16 (band 462, wrapper 1696 px)".
        for (int columns : new int[]{4, 7}) {
            for (int rows = 1; rows <= 3; rows++) {
                Case c = clean(P1080, columns, rows);
                assertEquals(c.what, 462, c.band);
                assertEquals(c.what, 912, c.fit.bounds().left);
                assertEquals(c.what, 16, c.fit.bounds().top);
            }
        }
    }

    @Test public void theAdAndTheDockSitAtTheSamePlaceWhateverUpstreamsBand() {
        // The user's case: Clean with no rows below, 4 against 7 per row, and a single row (upstream's band 29dp
        // higher). Upstream's bands differ; the slot's band, the tile and so the dock's top do not.
        Case four = clean(P1080, 4, 0);
        Case seven = clean(P1080, 7, 0);
        Case single = clean(P1080, 4, 0, true, true, false, false);
        assertTrue(seven.want > four.want);
        for (Case c : new Case[]{four, seven, single}) {
            assertEquals(c.what, 462, c.band);
            assertEquals(c.what, 16, c.fit.bounds().top);
            assertEquals(c.what, four.fit.bounds().left, c.fit.bounds().left);
        }
        assertEquals(rich(P1080, 4, 0).band, rich(P1080, 7, 0).band);
        assertEquals(16, rich(P1080, 7, 0).fit.bounds().top);
    }

    @Test public void richHasOneSizeForEveryColumnAndRowChoice() {
        for (Screen screen : SCREENS) {
            for (int columns = 4; columns <= 7; columns++) {
                for (int rows = 0; rows <= 3; rows++) {
                    assertRichBanner(screen, rich(screen, columns, rows));
                }
            }
        }
    }

    @Test public void richAsMeasuredOnTheBox() {
        // 1080p, 4 columns and 3 rows: "slot fits 1596x399 at 50,16 (band 511, wrapper 1696 px)".
        Case c = rich(P1080, 4, 3);
        assertEquals(511, c.band);
        assertEquals(50, c.fit.bounds().left);
        assertEquals(16, c.fit.bounds().top);
    }

    @Test public void aSingleRowWithNamesIsNotLoweredForTheNamesItKeeps() {
        // MainActivity lowers a single row by 29dp only when it hides the names under its tiles.
        UpstreamHomeBand hidden = new UpstreamHomeBand(P1080.wrapper, P1080.gridHeight, 5, 0, true, true, false,
                false, 0, P1080.density);
        UpstreamHomeBand shown = new UpstreamHomeBand(P1080.wrapper, P1080.gridHeight, 5, 0, true, true, true,
                false, 0, P1080.density);
        assertEquals((int) (29 * P1080.density), hidden.want() - shown.want());
    }

    @Test public void richWithNoSlotKeepsTheLiftedTitleInsideTheBand() {
        // No level, Off or no ad server: no banner, but Rich still draws its heading and lifts the dock title. With
        // rows below the dock upstream gives the title only its own room; the band need adds the lift to it.
        for (Screen screen : SCREENS) {
            SlotDimens dimens = new SlotDimens(screen.density);
            int titleRoom = dimens.px("oytv_rich_title_room");
            int lift = RichHeadingDecoration.titleLift(dimens.strip(), dimens.px("oytv_rich_title_gap"),
                    dimens.px("oytv_rich_title_above_row"));
            for (int columns = 4; columns <= 7; columns++) {
                for (int rows = 0; rows <= 3; rows++) {
                    String what = screen.name + " Rich, no slot, " + columns + "x" + rows;
                    UpstreamHomeBand upstream = richUpstream(screen, columns, rows);
                    int want = upstream.want();
                    int band = HomeBand.reserve(want, titleBand(dimens), upstream.lowestDock());
                    // The lifted title's top is no higher in the band than upstream's title is at its own room.
                    assertTrue(what + ": band " + band, band - lift >= titleRoom);
                    assertDockOnScreen(what, band, upstream);
                    System.out.println(String.format(Locale.ROOT, "%-40s band %d (upstream %d)", what, band, want));
                }
            }
        }
    }

    @Test public void theTitleRoomIsUpstreams() {
        for (Screen screen : SCREENS) {
            SlotDimens dimens = new SlotDimens(screen.density);
            assertEquals(Math.round(UpstreamHomeBand.titleRoomDp() * screen.density),
                    dimens.px("oytv_rich_title_room"));
        }
    }
}

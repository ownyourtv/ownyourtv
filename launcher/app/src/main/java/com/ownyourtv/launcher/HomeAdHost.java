package com.ownyourtv.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.gathin.tvhome.R;
import com.ownyourtv.sdk.HomePlacement;
import com.ownyourtv.sdk.HomeSlot;

import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;

/**
 * Home's one ad slot: the one class of the launcher that drives the SDK's slot ({@link HomeSlot}). MainActivity creates
 * it in onCreate with the Home template, the views and the settings it needs, calls {@link #onGridLaidOut} from the
 * grid's layout listener, and forwards its lifecycle. The slot sits under the grid in the free band above the dock. Which
 * slot it is follows the template, chosen once here:
 *
 * <ul>
 *   <li>{@link HomeTemplate#CLEAN}: the 16:9 sponsored tile beside the dock title ({@link HomeTileGeometry}). While
 *       it shows, the dock title is capped to the width beside it, then given back its own limits when it hides.</li>
 *   <li>{@link HomeTemplate#RICH}: the 4:1 sponsored banner across the band ({@link HomeBannerGeometry}). Rich keeps
 *       the dock title on (HomeTemplate forces it) as the band's content while there is no banner: its shelf is
 *       hidden while the banner's container is shown and given back when it is not.</li>
 * </ul>
 *
 * <p>Any layout with a dock row can host the slot, and the ad has one fixed size per template whatever the columns
 * and rows below the dock (user, 11 Nov 2026). While the slot is active (an ad server, a level that shows ads, a
 * layout that can host it) MainActivity keeps the band at least the slot's reserve, the room for the ad at that size
 * ({@link #reserveBand}, {@link HomeBand}), ad or no ad, so the layout does not jump on a no-fill: the dock sits under
 * the ad and the rows that do not fit go below the fold. In Rich, slot or none, the band is at least the room its
 * lifted dock title needs. The band never pushes the dock row off screen; where that leaves less than the reserve the
 * ad is smaller, and where the slot does not fit at all it hides, the reason logged once per change on
 * {@value #LOG_TAG}.
 *
 * <p>Either way the slot fades out as the rows scroll up over it, and this tells the slot two things apart (see
 * {@link SlotSignals}): whether its place is on screen (room for it and not scrolled away, ad or no ad), which lets it
 * show a new ad when one is due, and whether an ad is visible, so it reports an ad only when the viewer could see it.
 *
 * <p>The ad is a stop for the remote both ways ({@link AdFocusRoute}): Up from the dock row
 * ({@link #focusAdFromDock}) and Down from a top-bar pill ({@link #focusAdFromTopBar}) put focus on it while it is
 * visible and Home is not in reorder or edit-dock mode; Up from it goes on to the top bar as Up from the dock tile
 * would, Down goes back to the dock tile captured when focus entered, Left and Right do nothing. The container lets
 * the ad take focus only while the ad is visible, and only from those two entries; it never takes focus itself. An
 * ad hidden under focus sends focus back to the captured tile, and Home never stays paused on the ad, so it never
 * resumes there. Every transition is logged on {@value #LOG_TAG} as "ad focus ...". With no ad showing,
 * MainActivity's navigation is upstream's.
 *
 * <p>This host never makes a request: the SDK keeps one ad in reserve, fetched in a process of its own. At every Home
 * ({@link #atHome}) the SDK's slot is told, with the slot this layout can host, decided once here from the layout
 * settings, so the SDK's fetching follows the saved level and the layout before the slot shows anything.
 *
 * <p>Whether the slot is active is the SDK's to say, once, when this host makes it: an ad server in the build, the
 * viewer's level on an enrolled TV, a level that shows ads, and a layout that can host the slot. The level changes
 * only through the SDK's pages or Launcher settings, and the enrolment only through setup, and all of them move the
 * settings' change count, so Home is rebuilt and a new host asks again. While Home is resumed, slot or none, the SDK
 * listens for the enrolment and has this host rebuild Home at once when it arrives ({@link #rebuildOnEnrolment}; the
 * P9 plan's rule 7).
 *
 * <p>With no active slot this does nothing to the views: no view, no request, no band reserved for an ad, and the dock
 * title and its shelf are never touched. Either way, in Rich it still reports the band Rich's heading and lifted dock
 * title need ({@link #minBand}), which is the template's, not the ad's. Every method is called on the main thread.
 */
public final class HomeAdHost implements HomeSlot.Listener {
    /** The log tag of the slot's place on Home: its reserve, and whether it fits or why it is hidden. */
    static final String LOG_TAG = "oytv-home";

    /** The template's geometry: where the slot goes in the current band and wrapper, or why it does not fit. */
    private interface Fit {
        SlotFit<? extends SlotBounds> fit();
    }

    private final Context context;
    private final FrameLayout container;
    private final RecyclerView grid;
    private final TextView title;
    /** Rich: the dock title's shelf, hidden while the banner shows; null in Clean, with no slot, or if not shown. */
    private final View shelf;
    private final Fit fit;
    /** The band the active slot asks for in a wrapper of a given width; 0 with no active slot. */
    private final IntUnaryOperator slotBand;
    /** Rich: the band its heading and lifted dock title need, ad or none; else 0. */
    private final int titleBand;
    private final boolean mirrored;
    private final int fadeDistance;
    /** The SDK's side of this Home's slot. */
    private final HomeSlot home;
    /** The ad's view, or null when no slot is active on this Home. */
    private final View ad;
    private final int columns;
    private final boolean singleRow;
    /** MainActivity's focusTile: focuses the tile at an adapter position, scrolling to it if needed. */
    private final IntConsumer focusTile;
    private final Runnable recoverFocus = this::recoverFocus;
    private final RecyclerView.OnScrollListener fade = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
            update();
        }
    };
    private final Runnable applyLayout = this::applyLayout;
    /** Rebuilds Home, as after a settings change, when the TV is enrolled while Home is in front. */
    private final Runnable rebuildOnEnrolment = this::rebuildOnEnrolment;

    // The dock title's own limits, read once before it is ever capped (Clean only).
    private final int titleMaxWidth;
    private final TextUtils.TruncateAt titleEllipsize;
    private boolean titleCapped;
    private boolean shelfHidden;

    private int band = -1;
    private int wrapperWidth = -1;
    private boolean layoutPosted;
    /** The slot's place in the wrapper, or null while the band has no room for it. */
    private SlotBounds bounds;
    /** What the last fit logged, so each change is logged once. */
    private String fitLogged;
    /** The dock title's width beside the tile while it shows, or -1 for no cap (Rich, no dock title, or no tile). */
    private int titleCap = -1;
    private boolean adAvailable;
    /** What the slot was last told by {@link HomeSlot#setPlacementOnScreen} and {@link HomeSlot#setVisible}. */
    private boolean placementReported;
    private boolean visibleReported;
    private boolean destroyed;

    /** Where focus is coming into the ad from, between the request and the ad's own focus callback; else null. */
    private AdFocusRoute.Entry entering;
    /** The tile Down and a recovery go back to, captured when focus last entered the ad; never read from Home later. */
    private int returnTile;
    /** Why focus is being moved off the ad, logged when the ad loses it; null when nothing of ours moves it. */
    private String leaving;

    /**
     * @param context   the activity
     * @param template  the Home template, which picks the slot: Clean's tile or Rich's banner
     * @param container the slot's container, the first child of the grid's wrapper so the grid draws over it
     * @param grid      the app grid; its top padding is the free band
     * @param title     the dock title (the focused app's name): capped while Clean's tile shows; in Rich its shelf
     *                  (its parent) is hidden while the banner shows
     * @param dockRow   the Home layout's dock row (config dock_row), after the template's own layout: without one there
     *                  is no band and no slot
     * @param dockTitle the Home layout's dock title (config dock_title), after the template's own layout
     * @param columns   the Home layout's columns, the dock's size
     * @param singleRow the Home layout's single row (config single_row): every tile is in the dock row
     * @param focusTile focuses the tile at an adapter position, as Down from a top-bar pill does
     */
    public HomeAdHost(Context context, HomeTemplate template, FrameLayout container, RecyclerView grid, TextView title,
                      boolean dockRow, boolean dockTitle, int columns, boolean singleRow, IntConsumer focusTile) {
        this.context = context;
        this.container = container;
        this.grid = grid;
        this.title = title;
        this.columns = columns;
        this.singleRow = singleRow;
        this.focusTile = focusTile;
        Resources res = context.getResources();
        mirrored = res.getBoolean(R.bool.rtl_menu_bar);
        SlotLayout layout = new SlotLayout(dockRow, dockTitle, mirrored);
        HomePlacement placement;
        SlotFit.Reason refusal;
        IntUnaryOperator wanted;
        if (template == HomeTemplate.RICH) {
            placement = HomePlacement.BANNER_4_1;
            fadeDistance = Math.max(1, res.getDimensionPixelSize(R.dimen.oytv_ad_banner_fade_distance));
            HomeBannerGeometry geometry = new HomeBannerGeometry(layout,
                    res.getDimensionPixelSize(R.dimen.oytv_ad_banner_min_band),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_banner_margin_top),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_banner_margin_side),
                    RichHeadingDecoration.strip(res),
                    placement.aspectWidth(), placement.aspectHeight());
            fit = () -> geometry.fit(band, wrapperWidth);
            refusal = geometry.refusal();
            wanted = geometry::reserve;
        } else {
            placement = HomePlacement.TILE_16_9;
            fadeDistance = Math.max(1, res.getDimensionPixelSize(R.dimen.oytv_ad_tile_fade_distance));
            HomeTileGeometry geometry = new HomeTileGeometry(layout,
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_min_band),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_height),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_margin_top),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_margin_bottom),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_margin_side),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_title_gap),
                    res.getDimensionPixelSize(R.dimen.oytv_ad_tile_title_min_width),
                    placement.aspectWidth(), placement.aspectHeight());
            fit = () -> fitBesideTitle(geometry, dockTitle);
            refusal = geometry.refusal();
            // A max width set in ems (-1) could not be given back exactly after capping, so such a title gets no tile.
            if (refusal == null && dockTitle && title.getMaxWidth() < 0) refusal = SlotFit.Reason.TITLE_WIDTH_IN_EMS;
            wanted = width -> geometry.reserve();
        }
        // Decided once per Home from the layout settings, never from a layout pass: a band that momentarily has no
        // room only hides the view. The SDK says whether the slot is active: a view only then.
        home = new HomeSlot(context, placement, refusal == null ? null : refusal.text, mirrored, this,
                rebuildOnEnrolment);
        ad = home.view();
        boolean on = ad != null;
        // An active slot asks for the band that holds the ad at its fixed size, whatever the columns and the rows
        // below the dock: the dock sits under it and what does not fit goes below the fold (user, 11 Nov 2026).
        slotBand = on ? wanted : width -> 0;
        // Rich draws its heading and lifts the dock title whether or not a banner can show (RichHeadingDecoration).
        titleBand = template == HomeTemplate.RICH && dockTitle ? RichHeadingDecoration.titleBand(res) : 0;
        titleMaxWidth = on ? title.getMaxWidth() : 0;
        titleEllipsize = on ? title.getEllipsize() : null;
        // Only a shelf that is shown: upstream hides it for good (GONE) when the dock title is off.
        View titleShelf = (View) title.getParent();
        shelf = on && template == HomeTemplate.RICH && titleShelf.getVisibility() == View.VISIBLE ? titleShelf : null;
        if (!on) return;
        ad.setOnKeyListener(this::onAdKey);
        ad.setOnFocusChangeListener(this::onAdFocusChange);
        container.addView(ad, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // The ad's image and its label overlap; fade them one by one rather than through an offscreen buffer.
        container.forceHasOverlappingRendering(false);
        grid.addOnScrollListener(fade);
    }

    /**
     * OwnYourTV's band need: the band that holds the active slot's ad at its fixed size, its margins and (Rich) the
     * heading strip included; in Rich, ad or none, at least the room the heading and the lifted dock title need
     * ({@link RichHeadingDecoration#titleBand}). 0 in Clean with no active slot, so the band is then upstream's alone.
     */
    public int minBand() {
        return Math.max(slotBand.applyAsInt(grid.getWidth()), titleBand);
    }

    /**
     * From the grid's layout listener, where upstream has sized the band: the band to use. With an active slot it is
     * exactly the slot's need, the same in every layout ({@link HomeBand#forSlot}); with none, upstream's, in Rich at
     * least the lifted dock title's room ({@link HomeBand#reserve}).
     *
     * @param want       the band upstream asks for
     * @param lowestDock the band at which the dock row still sits whole on screen
     */
    public int reserveBand(int want, int lowestDock) {
        int slot = slotBand.applyAsInt(grid.getWidth());
        if (slot > 0) return HomeBand.forSlot(want, Math.max(slot, titleBand), lowestDock);
        return HomeBand.reserve(want, titleBand, lowestDock);
    }

    /**
     * From the end of the grid's layout listener, on every layout pass: {@code bandPx} is the grid's top padding.
     * Does nothing unless the band or the grid's width changed; then the slot is placed on the next frame, since a
     * layout request made inside this layout pass would not be honoured.
     */
    public void onGridLaidOut(int bandPx) {
        if (ad == null || destroyed) return;
        int width = grid.getWidth();
        if (bandPx == band && width == wrapperWidth) return;
        band = bandPx;
        wrapperWidth = width;
        if (!layoutPosted) {
            layoutPosted = true;
            container.post(applyLayout);
        }
    }

    /**
     * From onResume, every time Home comes to the front, before anything that may return early (such as opening the
     * boot's app): the SDK brings its fetching in line with the saved level and this Home's slot. Nothing here asks the
     * ad server. Call it once per resume, before {@link #onResume()}.
     */
    public void atHome() {
        home.atHome();
    }

    /** From the end of onResume, after {@link #atHome()}: the slot shows the ad that is due. */
    public void onResume() {
        home.onResume();
    }

    /**
     * Up from the tile at {@code position}, from its key listener before upstream's own handling: from the dock row
     * (in a single row, every tile) focus goes to the ad when it may take it. False leaves the key to upstream.
     *
     * @param reordering  upstream's reorder mode
     * @param dockEditing upstream's edit-dock mode
     */
    public boolean focusAdFromDock(int position, int keyCode, boolean reordering, boolean dockEditing) {
        if (keyCode != KeyEvent.KEYCODE_DPAD_UP || !AdFocusRoute.upLeavesGrid(position, singleRow, columns)) {
            return false;
        }
        boolean entered = focusAd(AdFocusRoute.Entry.DOCK, position, reordering, dockEditing);
        // As upstream's own Up/Down: a key handled here gets the click the focus search would have played.
        if (entered) grid.playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
        return entered;
    }

    /**
     * Down from a top-bar pill, before upstream sends focus back to the dock: focus goes to the ad when it may take
     * it. False leaves the key to upstream.
     *
     * @param lastFocused upstream's last focused tile, read now: the tile Down from the ad goes to follows from it
     * @param reordering  upstream's reorder mode
     * @param dockEditing upstream's edit-dock mode
     */
    public boolean focusAdFromTopBar(int lastFocused, boolean reordering, boolean dockEditing) {
        return focusAd(AdFocusRoute.Entry.TOP_BAR, lastFocused, reordering, dockEditing);
    }

    /**
     * From onPause, after upstream's own: focus on the ad goes back to the captured dock tile first, so Home never
     * comes back to the front on the ad; a pending recovery is dropped.
     */
    public void onPause() {
        if (ad != null && !destroyed) {
            grid.removeCallbacks(recoverFocus);
            if (ad.isFocused()) {
                leaving = "left: Home paused, to tile " + returnTile;
                focusTile.accept(returnTile);
            }
        }
        home.onPause();
    }

    public void onTrimMemory(int level) {
        home.onTrimMemory(level);
    }

    public void onDestroy() {
        if (ad != null && !destroyed) {
            destroyed = true;
            container.removeCallbacks(applyLayout);
            grid.removeCallbacks(recoverFocus);
            grid.removeOnScrollListener(fade);
            adAvailable = false;
            // Hides the slot, gives the title and its shelf back, and tells the slot both signals are off.
            update();
        }
        home.onDestroy();
    }

    @Override
    public void onAdAvailable() {
        adAvailable = true;
        update();
    }

    @Override
    public void onAdUnavailable() {
        adAvailable = false;
        update();
    }

    /**
     * Puts focus on the ad if it may take it now, capturing the tile Down will go back to; false (and upstream's
     * navigation) otherwise. The "entered" line is logged by the ad's own focus callback, proving it took focus.
     */
    private boolean focusAd(AdFocusRoute.Entry from, int position, boolean reordering, boolean dockEditing) {
        if (ad == null || destroyed) return false;
        boolean room = bounds != null;
        boolean visible = SlotSignals.adVisible(destroyed, room, fade(), adAvailable);
        AdFocusRoute.Refusal refusal = AdFocusRoute.refusal(reordering, dockEditing,
                SlotSignals.containerShown(destroyed, room, adAvailable), visible);
        if (refusal != null) {
            Log.i(LOG_TAG, "ad focus refused: " + refusal.text);
            return false;
        }
        grid.removeCallbacks(recoverFocus);
        returnTile = AdFocusRoute.returnTile(from, position, singleRow, columns);
        entering = from;
        allowAdFocus(true);
        if (ad.requestFocus()) return true;
        entering = null;
        allowAdFocus(false);
        Log.i(LOG_TAG, "ad focus refused: the view did not take it");
        return false;
    }

    /**
     * The ad's key listener: the arrows, on key down. Select and the rest pass on: the view's own click (Select) opens
     * the details panel, the ad SDK's business.
     */
    private boolean onAdKey(View ad, int keyCode, KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        switch (AdFocusRoute.onAd(keyCode)) {
            case TOP_BAR:
                return leaveUp(ad);
            case DOCK:
                leaving = "left down, to tile " + returnTile;
                ad.playSoundEffect(SoundEffectConstants.NAVIGATION_DOWN);
                focusTile.accept(returnTile);
                return true;
            case STAY:
                return true;
            default:
                return false;
        }
    }

    /**
     * Up from the ad: where Up from the captured dock tile goes with no ad, found by that tile's own focus search
     * with the ad left out of it, the way upstream's Up from the dock row leaves for the top bar. If the tile is not
     * laid out or its search finds nothing, Android's own search from the ad goes on.
     */
    private boolean leaveUp(View ad) {
        leaving = "left up";
        View tile = tileCard(returnTile);
        allowAdFocus(false);
        View above = tile == null ? null : tile.focusSearch(View.FOCUS_UP);
        if (above != null && above != ad && above.requestFocus(View.FOCUS_UP)) {
            ad.playSoundEffect(SoundEffectConstants.NAVIGATION_UP);
            return true;
        }
        allowAdFocus(true);
        return false;
    }

    /** The ad's focus listener, after the view's own: logs every change, and recovers focus from a hidden ad. */
    private void onAdFocusChange(View ad, boolean hasFocus) {
        if (destroyed) return;
        if (hasFocus) {
            AdFocusRoute.Entry from = entering;
            entering = null;
            leaving = null;
            Log.i(LOG_TAG, "ad focus entered from " + (from == null ? "elsewhere" : from.text)
                    + ", return tile " + returnTile);
            return;
        }
        allowAdFocus(false);
        if (!ad.isShown()) {
            // Hidden under focus (no fill, the room gone): Android has already moved focus, maybe to another tile
            // that overwrote Home's last focused one, so go back to the tile captured at entry, after that move.
            Log.i(LOG_TAG, "ad focus lost: hidden, back to tile " + returnTile);
            grid.removeCallbacks(recoverFocus);
            grid.post(recoverFocus);
        } else {
            Log.i(LOG_TAG, "ad focus " + (leaving != null ? leaving : "left: moved by Home"));
        }
        leaving = null;
    }

    /** The TV was enrolled while this Home is in front: Home is rebuilt with its slot, as after a settings change. */
    private void rebuildOnEnrolment() {
        if (!destroyed && context instanceof Activity) ((Activity) context).recreate();
    }

    private void recoverFocus() {
        if (!destroyed) focusTile.accept(returnTile);
    }

    /** The focusable card of the tile at an adapter position (item_app's {@code card}), or null while not laid out. */
    private View tileCard(int position) {
        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView.findViewById(R.id.card);
    }

    /**
     * Lets the ad take focus through its container, or blocks it. Allowed only by an entry, while the ad is visible;
     * the container itself is never focusable, so it is never a stop of its own.
     */
    private void allowAdFocus(boolean allow) {
        int want = allow ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS;
        if (container.getDescendantFocusability() != want) container.setDescendantFocusability(want);
    }

    private void applyLayout() {
        layoutPosted = false;
        if (destroyed) return;
        SlotFit<? extends SlotBounds> fitted = fit.fit();
        String line = fitted.toString();
        if (!line.equals(fitLogged)) {
            fitLogged = line;
            Log.i(LOG_TAG, "slot " + line + " (band " + band + ", wrapper " + wrapperWidth + " px)");
        }
        bounds = fitted.bounds();
        if (bounds != null) {
            // Both side margins, so the slot lands in the same place whichever side the default gravity starts at.
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) container.getLayoutParams();
            int rightMargin = wrapperWidth - bounds.right();
            if (params.width != bounds.width || params.height != bounds.height || params.leftMargin != bounds.left
                    || params.topMargin != bounds.top || params.rightMargin != rightMargin) {
                params.width = bounds.width;
                params.height = bounds.height;
                params.setMargins(bounds.left, bounds.top, rightMargin, 0);
                container.setLayoutParams(params);
            }
            home.setSize(bounds.width, bounds.height);
        }
        update();
    }

    /** Clean: the tile, keeping the title's width beside it (no cap without a dock title or a tile). */
    private SlotFit<HomeTileGeometry.Tile> fitBesideTitle(HomeTileGeometry geometry, boolean dockTitle) {
        SlotFit<HomeTileGeometry.Tile> tile = geometry.fit(band, wrapperWidth, dockTitle ? titleEdge() : 0);
        titleCap = tile.fits() ? tile.bounds().titleMaxWidth : -1;
        return tile;
    }

    /**
     * The dock title's fixed edge in the wrapper's coordinates: the left edge of the shelf that holds it, or its
     * right edge when mirrored (the shelf is aligned right there and its width follows the name). Layout positions,
     * so the shelf's 12dp slide on a name change is left out (the title gap covers it).
     */
    private int titleEdge() {
        View shelf = (View) title.getParent();
        int[] shelfParentAt = new int[2];
        int[] wrapperAt = new int[2];
        ((View) shelf.getParent()).getLocationInWindow(shelfParentAt);
        ((View) container.getParent()).getLocationInWindow(wrapperAt);
        return shelfParentAt[0] - wrapperAt[0] + (mirrored ? shelf.getRight() : shelf.getLeft());
    }

    /**
     * Brings the container, the title, the shelf and the slot's two signals in line with the ad, the room and the
     * scroll position. The fade follows the scroll whether or not the container is shown, since the placement is
     * on screen (or scrolled away) with no ad too.
     */
    private void update() {
        boolean room = bounds != null;
        float alpha = fade();
        if (SlotSignals.containerShown(destroyed, room, adAvailable)) {
            if (titleCap >= 0) capTitle(titleCap);
            hideShelf(true);
            if (container.getVisibility() != View.VISIBLE) container.setVisibility(View.VISIBLE);
            if (container.getAlpha() != alpha) container.setAlpha(alpha);
        } else {
            if (container.getVisibility() != View.GONE) container.setVisibility(View.GONE);
            restoreTitle();
            hideShelf(false);
        }
        boolean visible = SlotSignals.adVisible(destroyed, room, alpha, adAvailable);
        // No longer eligible: the ad may not take focus (focus it holds is moved off by Android when it hides).
        if (!visible) allowAdFocus(false);
        report(SlotSignals.placementOnScreen(destroyed, room, alpha), visible);
    }

    /** The slot's alpha for the grid's scroll position. */
    private float fade() {
        return SlotSignals.fade(scrollOffset(), fadeDistance);
    }

    /** How far the grid has scrolled down, in pixels; 0 at the top. */
    private int scrollOffset() {
        return grid.canScrollVertically(-1) ? grid.computeVerticalScrollOffset() : 0;
    }

    /**
     * Tells the slot what changed: the placement first when something comes on screen, the ad's visibility first
     * when something goes, so the ad is never visible while its placement is not.
     */
    private void report(boolean placementOnScreen, boolean adVisible) {
        if (!adVisible && adVisible != visibleReported) {
            visibleReported = false;
            home.setVisible(false);
        }
        if (placementOnScreen != placementReported) {
            placementReported = placementOnScreen;
            home.setPlacementOnScreen(placementOnScreen);
        }
        if (adVisible && adVisible != visibleReported) {
            visibleReported = true;
            home.setVisible(true);
        }
    }

    /**
     * Rich: hides the dock title's shelf, or gives it back. Visibility, not alpha, so it never fights upstream's fades
     * of the shelf, which work on its alpha and translation only; INVISIBLE keeps its size for upstream's layout.
     */
    private void hideShelf(boolean hide) {
        if (shelf == null || hide == shelfHidden) return;
        shelfHidden = hide;
        shelf.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
    }

    private void capTitle(int width) {
        titleCapped = true;
        if (title.getMaxWidth() != width) title.setMaxWidth(width);
        if (title.getEllipsize() != TextUtils.TruncateAt.END) title.setEllipsize(TextUtils.TruncateAt.END);
    }

    private void restoreTitle() {
        if (!titleCapped) return;
        titleCapped = false;
        if (title.getMaxWidth() != titleMaxWidth) title.setMaxWidth(titleMaxWidth);
        if (title.getEllipsize() != titleEllipsize) title.setEllipsize(titleEllipsize);
    }
}

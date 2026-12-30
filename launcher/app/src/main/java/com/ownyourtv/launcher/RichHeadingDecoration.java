package com.ownyourtv.launcher;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.gathin.tvhome.R;

/**
 * The Rich home's "Your applications" heading over the dock, after the spec's figure 2. It is drawn by the grid, in
 * the band just above the first row's tiles, and takes no layout space (no item offsets), so upstream's rows and
 * band arithmetic are untouched; {@link HeadingStrip} is the room the banner leaves for it (gaps and the focused
 * tile's zoom included). It is drawn under the tiles, as the banner is, and moves with the first row: it follows the
 * row as the grid scrolls and fades out over its own distance as the row leaves its place above the dock, so it never
 * floats over the rows that scroll up.
 *
 * <p>Its start edge lines up with the first tile's: the left edge of the leftmost tile, or in a mirrored grid
 * (Hebrew, {@code rtl_app_grid}) the right edge of the rightmost.
 *
 * <p>The dock title (the focused app's big name), which Rich shows while there is no banner, is placed by upstream a
 * fixed distance above the dock tile. {@link #attach} lifts it by {@link #titleLift} with bottom padding on its shelf
 * so the name sits above the heading instead of on it, and HomeAdHost keeps the band tall enough for the lifted name
 * ({@link #titleBand}). The shelf's alpha, translation and visibility stay upstream's and HomeAdHost's.
 */
public final class RichHeadingDecoration extends RecyclerView.ItemDecoration {
    private final HeadingStrip strip;
    private final String text;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float textWidth;
    /** From the line box's top to the baseline, centring the text's ascent and descent in the box. */
    private final float baselineInBox;
    private final boolean mirrored;
    private final int fadeDistance;

    private RichHeadingDecoration(HeadingStrip strip, String text, float textSize, Typeface typeface, boolean mirrored,
                                  int fadeDistance) {
        this.strip = strip;
        this.text = text;
        this.mirrored = mirrored;
        this.fadeDistance = fadeDistance;
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(textSize);
        if (typeface != null) paint.setTypeface(typeface);
        textWidth = paint.measureText(text);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        baselineInBox = (strip.height - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent;
    }

    /**
     * In Rich only: draws the heading over the dock in {@code grid} and lifts the dock title's shelf above it. Call once
     * from onCreate, after the grid has its layout manager. Does nothing in Clean.
     *
     * @param template   the Home template
     * @param grid       the app grid, whose first row is the dock (Rich always has a dock row)
     * @param titleShelf the dock title's shelf (the big app name), positioned by upstream above the dock tile
     * @param typeface   the heading's typeface, or null for the default
     */
    public static void attach(HomeTemplate template, RecyclerView grid, View titleShelf, Typeface typeface) {
        if (template != HomeTemplate.RICH) return;
        Resources res = grid.getResources();
        HeadingStrip strip = strip(res);
        grid.addItemDecoration(new RichHeadingDecoration(strip, res.getString(R.string.oytv_rich_heading),
                res.getDimension(R.dimen.oytv_rich_heading_text_size), typeface,
                res.getBoolean(R.bool.rtl_app_grid),
                Math.max(1, res.getDimensionPixelSize(R.dimen.oytv_rich_heading_fade_distance))));
        int lift = titleLift(strip, res.getDimensionPixelSize(R.dimen.oytv_rich_title_gap),
                res.getDimensionPixelSize(R.dimen.oytv_rich_title_above_row));
        titleShelf.setPadding(titleShelf.getPaddingLeft(), titleShelf.getPaddingTop(), titleShelf.getPaddingRight(),
                titleShelf.getPaddingBottom() + lift);
    }

    /** The heading strip from its dimens; the banner leaves the same strip under it (HomeAdHost). */
    static HeadingStrip strip(Resources res) {
        return new HeadingStrip(res.getDimensionPixelSize(R.dimen.oytv_rich_heading_gap_above),
                res.getDimensionPixelSize(R.dimen.oytv_rich_heading_height),
                res.getDimensionPixelSize(R.dimen.oytv_rich_heading_gap_below),
                res.getDimensionPixelSize(R.dimen.oytv_rich_heading_clearance));
    }

    /** {@link #titleBand(int, HeadingStrip, int, int)} from the shipped dimens. */
    static int titleBand(Resources res) {
        return titleBand(res.getDimensionPixelSize(R.dimen.oytv_rich_title_room), strip(res),
                res.getDimensionPixelSize(R.dimen.oytv_rich_title_gap),
                res.getDimensionPixelSize(R.dimen.oytv_rich_title_above_row));
    }

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        RecyclerView.LayoutManager manager = parent.getLayoutManager();
        if (manager == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View item = parent.getChildAt(i);
            if (parent.getChildAdapterPosition(item) != 0) continue;
            View card = item.findViewById(R.id.card);
            if (card == null || card.getWidth() <= 0) return;
            int rowTop = manager.getDecoratedTop(item) + Math.round(item.getTranslationY());
            float alpha = alpha(parent.getPaddingTop(), rowTop, fadeDistance);
            if (alpha <= 0f) return;
            int tileLeft = item.getLeft() + Math.round(item.getTranslationX()) + card.getLeft();
            paint.setAlpha(Math.round(255 * alpha));
            c.drawText(text, left(tileLeft, tileLeft + card.getWidth(), textWidth, mirrored),
                    top(strip, rowTop) + baselineInBox, paint);
            return;
        }
    }

    /**
     * The left edge of the heading's text: the first tile's left edge, or with a mirrored grid its right edge less the
     * text's width, so the text ends where the tile does.
     */
    static float left(int tileLeft, int tileRight, float textWidth, boolean mirrored) {
        return mirrored ? tileRight - textWidth : tileLeft;
    }

    /**
     * The top of the heading's line box, in the grid's coordinates, for a first row whose decorated top is at
     * {@code rowTop}: the strip's place over the dock ({@link HeadingStrip#boxTop}), moved with the row. At rest the
     * row's decorated top is the band's bottom (the grid's top padding), so this is then {@code boxTop(band)}.
     */
    static int top(HeadingStrip strip, int rowTop) {
        return strip.boxTop(rowTop);
    }

    /**
     * The heading's alpha: 1 while the first row is at its place ({@code rowTop} at {@code band}, the grid's top
     * padding, or lower), falling to 0 once the row has moved {@code fadeDistance} up from it.
     */
    static float alpha(int band, int rowTop, int fadeDistance) {
        int moved = Math.max(0, band - rowTop);
        return Math.max(0f, 1f - moved / (float) Math.max(1, fadeDistance));
    }

    /**
     * How far the dock title must rise so its bottom is {@code titleGap} above the heading's line box. Upstream keeps
     * the title's bottom {@code titleAboveRow} above the band's bottom (the dock row's decorated top); the heading's
     * box ends {@code clearance + gapBelow} above it and is {@code height} tall. Never negative.
     */
    static int titleLift(HeadingStrip strip, int titleGap, int titleAboveRow) {
        return Math.max(0, strip.height + strip.gapBelow + strip.clearance + titleGap - titleAboveRow);
    }

    /**
     * The band Rich needs for its lifted dock title: upstream's room for the title ({@code titleRoom}, which upstream
     * keeps above the dock when rows below it would squeeze the band) plus the {@link #titleLift}, so the name rises
     * inside the band instead of into the header. HomeAdHost keeps the band at least this in Rich, ad or none.
     */
    static int titleBand(int titleRoom, HeadingStrip strip, int titleGap, int titleAboveRow) {
        return titleRoom + titleLift(strip, titleGap, titleAboveRow);
    }
}

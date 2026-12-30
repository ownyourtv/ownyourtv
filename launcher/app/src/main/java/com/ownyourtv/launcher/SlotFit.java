package com.ownyourtv.launcher;

/**
 * What a geometry answers for Home's ad slot: where it goes ({@link #bounds}), or why it does not fit
 * ({@link #reason}, with a detail in numbers for the log). Exactly one of the two is set.
 *
 * @param <B> the kind of bounds the geometry gives, such as {@link HomeTileGeometry.Tile}
 */
final class SlotFit<B extends SlotBounds> {
    /** Why the slot does not fit. The first two come from the layout and hold for the whole Home. */
    enum Reason {
        NO_DOCK_ROW("the layout has no dock row, so no band above it"),
        TITLE_WIDTH_IN_EMS("the dock title's width is set in ems and could not be given back after capping"),
        NO_WIDTH_YET("the grid has no width yet"),
        BAND_UNDER_FLOOR("the band is under the floor"),
        NO_ROOM("the margins leave no room"),
        TITLE_TOO_NARROW("the dock title would be squeezed under its minimum width");

        final String text;

        Reason(String text) {
            this.text = text;
        }
    }

    private final B bounds;
    private final Reason reason;
    private final String detail;

    private SlotFit(B bounds, Reason reason, String detail) {
        this.bounds = bounds;
        this.reason = reason;
        this.detail = detail;
    }

    static <B extends SlotBounds> SlotFit<B> of(B bounds) {
        if (bounds == null) throw new IllegalArgumentException("a fit needs its bounds");
        return new SlotFit<>(bounds, null, "");
    }

    static <B extends SlotBounds> SlotFit<B> refused(Reason reason, String detail) {
        if (reason == null) throw new IllegalArgumentException("a refusal needs its reason");
        return new SlotFit<>(null, reason, detail == null ? "" : detail);
    }

    boolean fits() {
        return bounds != null;
    }

    /** Where the slot goes, or null when it does not fit. */
    B bounds() {
        return bounds;
    }

    /** Why it does not fit, or null when it fits. */
    Reason reason() {
        return reason;
    }

    /** The log line's text: the size and place, or the reason and its numbers. */
    @Override
    public String toString() {
        if (bounds != null) {
            return "fits " + bounds.width + "x" + bounds.height + " at " + bounds.left + "," + bounds.top;
        }
        return "hidden: " + reason.text + (detail.isEmpty() ? "" : " (" + detail + ")");
    }
}

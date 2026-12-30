package com.ownyourtv.launcher;

/**
 * The height of the free band above the dock once Home's ad slot has its room, as plain arithmetic so it runs in JVM
 * tests. Upstream sizes the band from the rows that must show below the dock; an active slot asks for the band that
 * holds its ad at the template's fixed size, whatever the columns and the rows below the dock, so the dock sits under
 * the ad, the rows that do not fit go below the fold, and the layout does not jump when an ad comes or goes (user,
 * 11 Nov 2026). The dock is never pushed so low that its row leaves the screen; only there does the ad get smaller.
 */
public final class HomeBand {
    private HomeBand() {
    }

    /**
     * @param want       the band upstream asks for
     * @param minBand    OwnYourTV's band need ({@link HomeAdHost#minBand}): the active slot's reserve, at least
     *                   the lifted dock title's room in Rich; 0 in Clean with no active slot
     * @param lowestDock the band at which the dock row still sits whole on screen: the most the dock may be pushed
     *                   down on OwnYourTV's account
     * @return {@code max(want, min(minBand, lowestDock))}
     */
    public static int reserve(int want, int minBand, int lowestDock) {
        return Math.max(want, Math.min(minBand, lowestDock));
    }

    /**
     * The band while a slot is active: exactly the slot's need, in every layout, so the ad and the dock under it sit
     * at the same place whatever the columns and the rows below the dock (user, 11 Nov 2026). Upstream's own band is
     * not kept even where it is higher (smaller app tiles would leave one): the rows under the dock show instead.
     * Less than the need only where neither upstream's band nor the lowest dock reaches it.
     *
     * @param want       the band upstream asks for
     * @param need       the band that holds the ad at its fixed size
     * @param lowestDock the band at which the dock row still sits whole on screen
     */
    public static int forSlot(int want, int need, int lowestDock) {
        return Math.min(need, Math.max(want, lowestDock));
    }
}

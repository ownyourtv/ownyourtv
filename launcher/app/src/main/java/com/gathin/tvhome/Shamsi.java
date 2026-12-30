package com.gathin.tvhome;

import android.content.res.Resources;
import android.icu.util.Calendar;
import android.icu.util.ULocale;

/** Today's Solar Hijri (Shamsi) date with localized month names. The date is Android's own Persian calendar's. */
final class Shamsi {

    private static final ULocale PERSIAN_CALENDAR = new ULocale("@calendar=persian");

    /** Farvardin first, as Calendar.MONTH counts them from 0. */
    private static final int[] MONTHS = {
            R.string.shamsi_month_farvardin, R.string.shamsi_month_ordibehesht, R.string.shamsi_month_khordad,
            R.string.shamsi_month_tir, R.string.shamsi_month_mordad, R.string.shamsi_month_shahrivar,
            R.string.shamsi_month_mehr, R.string.shamsi_month_aban, R.string.shamsi_month_azar,
            R.string.shamsi_month_dey, R.string.shamsi_month_bahman, R.string.shamsi_month_esfand};

    private Shamsi() {
    }

    /** e.g. "27 Mehr 1405" */
    static String today(Resources res) {
        Calendar c = Calendar.getInstance(PERSIAN_CALENDAR);
        return c.get(Calendar.DAY_OF_MONTH) + " " + res.getString(MONTHS[c.get(Calendar.MONTH)]) + " "
                + c.get(Calendar.YEAR);
    }
}

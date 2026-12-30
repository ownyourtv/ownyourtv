package com.ownyourtv.update;

import java.util.Objects;

/**
 * What {@code usage.json} says (the ad server contract, section 8.2): the day numbers the server gave this TV, whether
 * a use waits to be counted, and the report that was tried and not answered yet. The days are the server's, in its own
 * numbering; nothing here names the TV. Immutable; {@link UsageStore} reads and writes it, {@link UsageRules} decides
 * what it becomes.
 */
public final class UsageState {
    /** A day that is not there: this TV was never counted. Also what the call sends for it. */
    public static final int NEVER = -1;
    /** A TV that was never counted, and one whose file is missing or unreadable. */
    public static final UsageState NEVER_COUNTED = new UsageState(NEVER, NEVER, false, 0, null);

    private final int checkedDay;
    private final int usedDay;
    private final boolean useWaits;
    private final long usedDayEndsMs;
    private final String reportId;

    UsageState(int checkedDay, int usedDay, boolean useWaits, long usedDayEndsMs, String reportId) {
        this.checkedDay = checkedDay;
        this.usedDay = usedDay;
        this.useWaits = useWaits;
        this.usedDayEndsMs = usedDayEndsMs;
        this.reportId = reportId;
    }

    /** The server's day of this TV's last counted check, or {@link #NEVER}. */
    public int checkedDay() {
        return checkedDay;
    }

    /** The server's day of this TV's last counted use, or {@link #NEVER}. */
    public int usedDay() {
        return usedDay;
    }

    /** True while a use of Home was noted and is not counted yet. */
    public boolean useWaits() {
        return useWaits;
    }

    /** When the server's day of the last counted use ends, by this TV's clock, in milliseconds; 0 before the first. */
    public long usedDayEndsMs() {
        return usedDayEndsMs;
    }

    /** The id of the report that was tried and not answered yet; null when there is none. It names no TV. */
    public String reportId() {
        return reportId;
    }

    UsageState withUseWaiting() {
        return new UsageState(checkedDay, usedDay, true, usedDayEndsMs, reportId);
    }

    UsageState withReportId(String id) {
        return new UsageState(checkedDay, usedDay, useWaits, usedDayEndsMs, id);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof UsageState)) return false;
        UsageState o = (UsageState) other;
        return checkedDay == o.checkedDay && usedDay == o.usedDay && useWaits == o.useWaits
                && usedDayEndsMs == o.usedDayEndsMs && Objects.equals(reportId, o.reportId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(checkedDay, usedDay, useWaits, usedDayEndsMs, reportId);
    }

    @Override
    public String toString() {
        return "UsageState{checked " + checkedDay + ", used " + usedDay + (useWaits ? ", a use waits" : "") + "}";
    }
}

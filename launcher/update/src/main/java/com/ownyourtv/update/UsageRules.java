package com.ownyourtv.update;

import java.util.function.Supplier;

/**
 * How the TV is counted, as pure decisions (the ad server contract, section 8.2). No Android and no I/O: {@link Usage}
 * reads the stored state, asks here, makes the call and stores what comes out.
 *
 * <p>The TV keeps the day numbers the server gave it and says them back; the server adds the reports up. A report has
 * an id of its own, kept until that report is answered, so that one sent twice is counted once; the next report gets a
 * new one, so no id connects two reports. Stateless and thread-safe.
 */
public final class UsageRules {
    /** The largest day number (8.2). */
    static final int MAX_DAY = 99_999;
    /** The longest a day can still last, in seconds (8.2). */
    static final int MAX_ENDS_SECONDS = 86_400;

    private UsageRules() {
    }

    /** What one report says beside the application id, the version code and the API level. */
    static final class Report {
        private final String id;
        private final int checkedDay;
        private final Integer usedDay;

        Report(String id, int checkedDay, Integer usedDay) {
            this.id = id;
            this.checkedDay = checkedDay;
            this.usedDay = usedDay;
        }

        /** {@code id}: 16 hexadecimal digits in lower case. */
        String id() {
            return id;
        }

        /** {@code rd}: the day of the last counted check, or {@link UsageState#NEVER}. */
        int checkedDay() {
            return checkedDay;
        }

        /** {@code ud}: the day of the last counted use, or {@link UsageState#NEVER}; null when no use waits. */
        Integer usedDay() {
            return usedDay;
        }
    }

    /**
     * The state a report is sent from, stored before the call: with the id of the report that is still unanswered, or
     * with a new one from {@code newId}.
     */
    static UsageState tried(UsageState state, Supplier<String> newId) {
        return state.reportId() != null ? state : state.withReportId(newId.get());
    }

    /** What the report sends from {@code tried}: the day of the last use only while a use waits to be counted. */
    static Report report(UsageState tried) {
        return new Report(tried.reportId(), tried.checkedDay(), tried.useWaits() ? tried.usedDay() : null);
    }

    /**
     * The state after the report sent from {@code tried}. Answered: the server's day is the day of the last counted
     * check, and of the last counted use when the report said one (then no use waits any more, and the end of that day
     * is kept); the report's id is forgotten. Not answered: everything stays, the id included, for the next try.
     *
     * @param answer the server's answer, or null for a failure
     * @param nowMs  the wall clock when the answer came
     */
    static UsageState after(UsageState tried, UsageApi.Answer answer, long nowMs) {
        if (answer == null) return tried;
        if (!tried.useWaits()) {
            return new UsageState(answer.day(), tried.usedDay(), false, tried.usedDayEndsMs(), null);
        }
        return new UsageState(answer.day(), answer.day(), false, nowMs + answer.endsSeconds() * 1000L, null);
    }

    /**
     * For the launcher's main process: whether a key on Home should schedule a use report now. Not while the server's
     * day of the last counted use lasts, nor when one was already scheduled since that state was read.
     *
     * @param known     the state as last read, or null when it was not read yet (or the build has no updater)
     * @param scheduled a use report was scheduled since then
     * @param nowMs     the wall clock
     */
    public static boolean keySchedulesUse(UsageState known, boolean scheduled, long nowMs) {
        return known != null && !scheduled && nowMs >= known.usedDayEndsMs();
    }
}

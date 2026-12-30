package com.ownyourtv.update;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** What a report sends, what is kept after an answer and after none, and which key on Home has a use reported (8.2). */
public class UsageRulesTest {
    private static final String ID = "00ff00ff00ff00ff";
    private static final String NEW_ID = "0123456789abcdef";
    private static final long NOW = 1_800_000_000_000L;
    private static final UsageApi.Answer ANSWER = new UsageApi.Answer(20_815, 3600);

    private static UsageState state(int checked, int used, boolean waits, long usedEnds, String id) {
        return new UsageState(checked, used, waits, usedEnds, id);
    }

    // What a report sends

    @Test
    public void aTvNeverCountedSendsNoDayAndNoUse() {
        UsageState tried = UsageRules.tried(UsageState.NEVER_COUNTED, () -> NEW_ID);
        UsageRules.Report report = UsageRules.report(tried);
        assertEquals(NEW_ID, report.id());
        assertEquals(-1, report.checkedDay());
        assertNull("no use waits", report.usedDay());
    }

    @Test
    public void theDaysOfTheLastCountsAreSentAndTheUseOnlyWhileOneWaits() {
        UsageRules.Report check = UsageRules.report(state(20_814, 20_810, false, 5, ID));
        assertEquals(20_814, check.checkedDay());
        assertNull(check.usedDay());
        UsageRules.Report use = UsageRules.report(state(20_814, 20_810, true, 5, ID));
        assertEquals(20_814, use.checkedDay());
        assertEquals(Integer.valueOf(20_810), use.usedDay());
        assertEquals("a first use", Integer.valueOf(-1),
                UsageRules.report(UsageState.NEVER_COUNTED.withUseWaiting().withReportId(ID)).usedDay());
    }

    @Test
    public void anUnansweredReportKeepsItsIdAndTheNextOneGetsItsOwn() {
        UsageState unanswered = state(20_814, 20_810, false, 5, ID);
        assertSame(unanswered, UsageRules.tried(unanswered, () -> {
            throw new AssertionError("no new id");
        }));
        assertEquals(state(20_814, 20_810, true, 5, NEW_ID),
                UsageRules.tried(state(20_814, 20_810, true, 5, null), () -> NEW_ID));
    }

    // After the answer

    @Test
    public void anAnsweredCheckStoresTheDayAndForgetsTheId() {
        assertEquals(state(20_815, 20_810, false, 5, null),
                UsageRules.after(state(20_814, 20_810, false, 5, ID), ANSWER, NOW));
    }

    @Test
    public void anAnsweredUseIsCountedAndItsDaysEndIsKept() {
        assertEquals(state(20_815, 20_815, false, NOW + 3_600_000, null),
                UsageRules.after(state(20_814, 20_810, true, 5, ID), ANSWER, NOW));
    }

    @Test
    public void afterAFailureEverythingStays() {
        UsageState tried = state(20_814, 20_810, true, 5, ID);
        assertEquals(tried, UsageRules.after(tried, null, NOW));
    }

    // A key on Home

    @Test
    public void aKeyReportsAUseOnceTheDayOfTheLastOneIsOver() {
        UsageState counted = state(20_815, 20_815, false, NOW, null);
        assertFalse("the day lasts", UsageRules.keySchedulesUse(counted, false, NOW - 1));
        assertTrue("the day is over", UsageRules.keySchedulesUse(counted, false, NOW));
        assertTrue("never counted", UsageRules.keySchedulesUse(UsageState.NEVER_COUNTED, false, NOW));
    }

    @Test
    public void aCheckCountedTodayDoesNotStandForAUse() {
        UsageState checkedToday = UsageRules.after(state(20_814, 20_814, false, NOW - 1000, ID), ANSWER, NOW);
        assertTrue(UsageRules.keySchedulesUse(checkedToday, false, NOW));
    }

    @Test
    public void aUseThatWaitsIsTriedAgain() {
        assertTrue(UsageRules.keySchedulesUse(state(20_814, 20_814, true, NOW - 1, ID), false, NOW));
    }

    @Test
    public void nothingWhileOneIsScheduledOrBeforeTheFirstRead() {
        assertFalse(UsageRules.keySchedulesUse(UsageState.NEVER_COUNTED, true, NOW));
        assertFalse("not read yet, or no updater", UsageRules.keySchedulesUse(null, false, NOW));
    }
}

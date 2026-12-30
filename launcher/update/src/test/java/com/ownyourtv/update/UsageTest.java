package com.ownyourtv.update;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Whole reports, against a server in memory that counts as contract 8.2 says, and a real store in a temporary folder:
 * a TV is counted once a day whatever is lost on the way, and a use waits until it got through.
 */
public class UsageTest {
    private static final String APP = "com.ownyourtv.launcher";
    private static final long NOW = 1_800_000_000_000L;

    /** 8.2's server, for the one official application. */
    private static final class Server {
        int day = 20_815;
        /** "alive" or "active", the day it was counted on, and the gap. */
        final List<String> counts = new ArrayList<>();
        final List<UsageRules.Report> reports = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        boolean down;
        boolean answersAreLost;

        UsageApi.Answer send(String app, long code, int sdk, UsageRules.Report report) {
            assertEquals(APP + " 155 34", app + " " + code + " " + sdk);
            reports.add(report);
            if (down) return null;
            if (seen.add(report.id())) {
                count("alive", report.checkedDay());
                if (report.usedDay() != null) count("active", report.usedDay());
            }
            return answersAreLost ? null : new UsageApi.Answer(day, 3600);
        }

        private void count(String kind, int last) {
            if (last < day) counts.add(kind + " on " + day + " gap " + (last < 0 ? -1 : Math.min(31, day - last)));
        }

        UsageRules.Report last() {
            return reports.get(reports.size() - 1);
        }
    }

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private final Server server = new Server();
    private final List<String> log = new ArrayList<>();
    private UsageStore store;

    @Before
    public void make() {
        store = new UsageStore(new File(temp.getRoot(), "oytv-update"));
    }

    private Usage usage(Usage.Sender sender) {
        return new Usage(store, APP, 155, 34, sender, Usage::randomId, () -> NOW, log::add);
    }

    private Usage usage() {
        return usage(server::send);
    }

    private void assertCounts(String... expected) {
        assertEquals(Arrays.asList(expected), server.counts);
    }

    @Test
    public void aNewTvIsCountedOnceADay() {
        usage().report(false);
        usage().report(false);
        assertCounts("alive on 20815 gap -1");
        assertEquals(new UsageState(20_815, -1, false, 0, null), store.read());
        assertNotEquals("each report has its own id", server.reports.get(0).id(), server.reports.get(1).id());
        server.day += 3;
        usage().report(false);
        assertCounts("alive on 20815 gap -1", "alive on 20818 gap 3");
        assertEquals(Arrays.asList("usage: a check reported", "usage: a check reported", "usage: a check reported"),
                log);
    }

    @Test
    public void aUseIsNotedReportedAndCountedOnceADay() {
        usage().report(true);
        assertCounts("alive on 20815 gap -1", "active on 20815 gap -1");
        assertEquals(new UsageState(20_815, 20_815, false, NOW + 3_600_000, null), store.read());
        usage().report(true);
        usage().report(false);
        assertCounts("alive on 20815 gap -1", "active on 20815 gap -1");
        assertNull("no use waits any more", server.last().usedDay());
        assertEquals("usage: a check and a use reported", log.get(0));
    }

    @Test
    public void aUseWaitsForTheNextReportWhenTheServerIsDown() {
        server.down = true;
        usage().report(true);
        assertTrue(store.read().useWaits());
        assertEquals("usage: a check and a use, no answer", log.get(0));
        String id = server.last().id();
        assertEquals("kept for the next try", id, store.read().reportId());
        server.down = false;
        usage().report(false);
        assertEquals("the same report", id, server.last().id());
        assertCounts("alive on 20815 gap -1", "active on 20815 gap -1");
        assertFalse(store.read().useWaits());
        assertNull(store.read().reportId());
    }

    @Test
    public void aReportWhoseAnswerWasLostIsNotCountedTwice() {
        server.answersAreLost = true;
        usage().report(true);
        server.answersAreLost = false;
        usage().report(false);
        usage().report(false);
        assertCounts("alive on 20815 gap -1", "active on 20815 gap -1");
        assertEquals(new UsageState(20_815, 20_815, false, NOW + 3_600_000, null), store.read());
    }

    @Test
    public void theReportsStateIsOnDiskBeforeItIsSent() {
        UsageState[] atTheCall = new UsageState[1];
        usage((app, code, sdk, report) -> {
            atTheCall[0] = store.read();
            return null;
        }).report(true);
        assertTrue(atTheCall[0].useWaits());
        assertEquals(store.read().reportId(), atTheCall[0].reportId());
    }

    @Test
    public void nothingIsSentThatCouldNotBeWritten() throws IOException {
        File blocked = new File(temp.getRoot(), "blocked");
        assertTrue(blocked.createNewFile());
        store = new UsageStore(blocked);
        usage().report(false);
        assertEquals(0, server.reports.size());
        assertEquals(Arrays.asList("usage: not written"), log);
    }

    @Test
    public void anErrorEndsTheReportNotTheCaller() {
        usage((app, code, sdk, report) -> {
            throw new IllegalStateException("boom");
        }).report(false);
        assertEquals(Arrays.asList("usage: ended early by an error"), log);
        usage().report(false);
        assertCounts("alive on 20815 gap -1");
    }

    @Test
    public void oneReportAtATimeAndTheSecondWaits() throws Exception {
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        Usage usage = usage((app, code, sdk, report) -> {
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            try {
                Thread.sleep(50);
            } catch (InterruptedException stopped) {
                throw new AssertionError(stopped);
            }
            inside.decrementAndGet();
            return server.send(app, code, sdk, report);
        });
        Thread check = new Thread(() -> usage.report(false));
        Thread use = new Thread(() -> usage.report(true));
        check.start();
        use.start();
        check.join();
        use.join();
        assertEquals(1, most.get());
        assertEquals("both were made", 2, server.reports.size());
        assertEquals(2, server.counts.size());
    }

    @Test
    public void aReportGoesOutWhileAnUpdateRunIsUnderWay() {
        Updater.exclusively(UpdateRules.Trigger.DAILY, () -> {
            usage().report(true);
            return Updater.End.NOTHING_MORE;
        }, log::add);
        assertCounts("alive on 20815 gap -1", "active on 20815 gap -1");
    }

    @Test
    public void aReportsIdIsRandomAndAsDescribed() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String id = Usage.randomId();
            assertTrue(id, UsageApi.isReportId(id));
            assertTrue("a new one each time", ids.add(id));
        }
    }

    @Test
    public void aBuildWithNoUpdaterReportsNothing() {
        // The entries answer before they touch the context or the folder.
        Usage.report(null, UpdateConfig.of(""), null);
        Usage.reportUse(null, UpdateConfig.of(""), null);
    }
}

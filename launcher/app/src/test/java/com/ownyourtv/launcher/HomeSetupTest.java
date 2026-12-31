package com.ownyourtv.launcher;

import com.gathin.tvhome.R;
import com.ownyourtv.launcher.HomeSetupPage.Page;
import com.ownyourtv.launcher.HomeSetupPage.Press;
import com.ownyourtv.setup.CleanupModels;
import com.ownyourtv.setup.CleanupState;
import com.ownyourtv.setup.HomeSetupRules;
import com.ownyourtv.setup.HomeSetupRun;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.Shell;
import com.ownyourtv.setup.StockLaunchers;
import com.ownyourtv.setup.TestStates;
import com.ownyourtv.setup.TvFacts;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The coordinator of "Set up as Home" (D.b step 2), with a real worker thread and stand-ins for the main thread, the
 * clock, the TV and the dialog: answers that arrive late or for an old session, dialog instances that come and go,
 * Home clearing the dialog during a run's check (the reservation), the reopen at the safe points, cancelling and
 * "Try again", FINISH leaving nothing running, and the hold on Home's "open an app at start".
 */
public class HomeSetupTest {
    private static final String OURS = "com.ownyourtv.launcher";
    private static final String OURS_HOME = OURS + "/com.gathin.tvhome.MainActivity";
    private static final String STOCK = TestStates.STOCK;
    private static final String HELPER = StockLaunchers.SETUP_HELPER;

    // ---- The stand-ins ----

    /** The main thread: the test thread, with a queue the worker posts to and timers on the fake clock. */
    private final class FakeMain implements HomeSetup.Main {
        final LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        final List<long[]> times = new ArrayList<>();
        final List<Runnable> timers = new ArrayList<>();

        @Override
        public void post(Runnable task) {
            queue.add(task);
        }

        @Override
        public synchronized void postDelayed(Runnable task, long ms) {
            times.add(new long[]{now + ms});
            timers.add(task);
        }

        @Override
        public synchronized void remove(Runnable task) {
            int i = timers.indexOf(task);
            while (i >= 0) {
                timers.remove(i);
                times.remove(i);
                i = timers.indexOf(task);
            }
            queue.remove(task);
        }

        synchronized Runnable nextDue() {
            int best = -1;
            for (int i = 0; i < timers.size(); i++) {
                if (times.get(i)[0] <= now && (best < 0 || times.get(i)[0] < times.get(best)[0])) best = i;
            }
            if (best < 0) return null;
            times.remove(best);
            return timers.remove(best);
        }

        synchronized int pendingTimers() {
            return timers.size();
        }
    }

    /**
     * A gate a scripted run waits at, so the test can act on the main thread meanwhile. While the worker waits there it
     * is parked ({@link #parkedNow}); {@link #open} unparks it on the test thread before letting it go, so
     * {@link #settle} never returns between the two.
     */
    private final class Gate {
        final CountDownLatch reached = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        private boolean parked;
        private boolean opened;

        void pass() {
            synchronized (this) {
                if (!opened) {
                    parked = true;
                    parkedNow.incrementAndGet();
                }
            }
            reached.countDown();
            try {
                if (!released.await(5, TimeUnit.SECONDS)) throw new AssertionError("gate never released");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }

        synchronized void open() {
            opened = true;
            if (parked) {
                parked = false;
                parkedNow.decrementAndGet();
            }
            released.countDown();
        }

        void awaitReached() throws InterruptedException {
            assertTrue("the run did not reach the gate", reached.await(5, TimeUnit.SECONDS));
        }
    }

    /**
     * One connection: opens as told, blocks until cancelled or released, and records its cancel. While it blocks the
     * worker is parked; whatever ends the wait (a cancel from the main thread, an answer from the test) unparks it
     * first, as {@link Gate} does.
     */
    private final class FakeConnection implements HomeSetup.Connection, Shell {
        /** OPEN at once; FAIL; BLOCK until cancelled (then it fails); LATE until released, then it opens anyway. */
        final FakeConnectionHow how;
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean cancelled;
        volatile boolean opened;
        private boolean parked;
        private boolean released;

        FakeConnection(FakeConnectionHow how) {
            this.how = how;
        }

        @Override
        public void open() throws IOException {
            if (how == FakeConnectionHow.FAIL) throw new IOException("connect: refused");
            if (how == FakeConnectionHow.BLOCK || how == FakeConnectionHow.LATE) {
                synchronized (this) {
                    boolean over = how == FakeConnectionHow.BLOCK ? cancelled : released;
                    if (!over) {
                        parked = true;
                        parkedNow.incrementAndGet();
                    }
                }
                try {
                    while (!(how == FakeConnectionHow.BLOCK && cancelled)
                            && !release.await(10, TimeUnit.MILLISECONDS)) {
                        // The TV's question is up.
                    }
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
                if (how == FakeConnectionHow.BLOCK) throw new IOException("connect: cancelled");
                // LATE: the "Allow" comes through after the attempt was given up.
            }
            opened = true;
        }

        /** The viewer answered the TV after all (LATE). */
        synchronized void answer() {
            released = true;
            unpark();
            release.countDown();
        }

        private void unpark() {
            if (parked) {
                parked = false;
                parkedNow.decrementAndGet();
            }
        }

        @Override
        public synchronized void cancel() {
            cancelled = true;
            if (how == FakeConnectionHow.BLOCK) unpark();
        }

        @Override
        public Shell shell() {
            return this;
        }

        @Override
        public Result run(String command) {
            return new Result(0, "", "");
        }

        @Override
        public void close() {
            cancel();
        }
    }

    /** How a {@link FakeConnection} opens. */
    private enum FakeConnectionHow { OPEN, FAIL, BLOCK, LATE }

    /** What a scripted run does on the worker. */
    private interface Script {
        HomeSetupRun.Outcome run(HomeSetupRun.Listener listener) throws InterruptedException;
    }

    private final class FakeTv implements HomeSetup.Tv {
        volatile HomeSetupState record = HomeSetupState.EMPTY;
        volatile HomeSetupRules.Port port = HomeSetupRules.Port.ANSWERED;
        volatile boolean settingOff;
        volatile long boot = 5;
        volatile String home = STOCK;
        volatile Set<HomeSetupPage.Missing> missing = Collections.emptySet();
        final AtomicInteger missingAsked = new AtomicInteger();
        volatile boolean seenFails;
        volatile TvFacts readFacts = facts(true);
        volatile boolean readFails;
        final List<FakeConnectionHow> next = Collections.synchronizedList(new ArrayList<>());
        final List<FakeConnection> made = new CopyOnWriteArrayList<>();
        final AtomicInteger keyDeletions = new AtomicInteger();
        final AtomicInteger keyProofs = new AtomicInteger();
        final AtomicInteger seen = new AtomicInteger();
        final AtomicInteger cannots = new AtomicInteger();
        final AtomicInteger debuggingOffs = new AtomicInteger();
        final AtomicInteger restarts = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        volatile HomeSetupRun.Outcome restartOutcome = HomeSetupRun.Outcome.RESTARTING;
        volatile Script takeOver = listener -> HomeSetupRun.Outcome.DONE;
        volatile Script putBack = listener -> HomeSetupRun.Outcome.PUT_BACK;
        volatile Script recover = listener -> HomeSetupRun.Outcome.DONE;
        volatile CleanupState cleanup = CleanupState.EMPTY;
        volatile CleanupModels.Model model;
        volatile Script cleanUp = listener -> HomeSetupRun.Outcome.CLEANED;
        final List<List<String>> cleanUps = new CopyOnWriteArrayList<>();
        final AtomicInteger kept = new AtomicInteger();
        final AtomicInteger screensaverBacks = new AtomicInteger();
        final AtomicInteger homeAsks = new AtomicInteger();

        @Override
        public HomeSetupState record() {
            return record;
        }

        @Override
        public HomeSetupState keyProved(long at) {
            keyProofs.incrementAndGet();
            return record;
        }

        @Override
        public HomeSetupState seen() throws IOException {
            seen.incrementAndGet();
            if (seenFails) throw new IOException("disk full");
            record = TestStates.seen(record);
            return record;
        }

        @Override
        public HomeSetupState rememberCannot() {
            cannots.incrementAndGet();
            return record;
        }

        @Override
        public void ensureKey() {
        }

        @Override
        public boolean deleteKey() {
            keyDeletions.incrementAndGet();
            return true;
        }

        @Override
        public HomeSetup.Connection connection() {
            FakeConnectionHow how = next.isEmpty() ? FakeConnectionHow.OPEN : next.remove(0);
            FakeConnection connection = new FakeConnection(how);
            made.add(connection);
            return connection;
        }

        @Override
        public HomeSetupRules.Port probe() {
            probes.incrementAndGet();
            return port;
        }

        @Override
        public boolean debuggingSettingOff() {
            return settingOff;
        }

        @Override
        public long bootCount() {
            return boot;
        }

        @Override
        public String homePackage() {
            homeAsks.incrementAndGet();
            return home;
        }

        @Override
        public Set<HomeSetupPage.Missing> missing() {
            missingAsked.incrementAndGet();
            return missing;
        }

        @Override
        public void pause(long ms) {
        }

        @Override
        public TvFacts read(Shell shell) throws IOException {
            if (readFails) throw new IOException("lost");
            return readFacts;
        }

        @Override
        public HomeSetupRun.Outcome takeOver(Shell shell, HomeSetupRules.Go go, TvFacts facts, long bootCount,
                                             HomeSetupRun.Listener listener) {
            return script(takeOver, listener);
        }

        @Override
        public HomeSetupRun.Outcome putBack(Shell shell, HomeSetupRun.Listener listener) {
            return script(putBack, listener);
        }

        @Override
        public HomeSetupRun.Outcome recover(Shell shell, long bootCount, HomeSetupRun.Listener listener) {
            return script(recover, listener);
        }

        private HomeSetupRun.Outcome script(Script script, HomeSetupRun.Listener listener) {
            try {
                return script.run(listener);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public HomeSetupRun.Outcome restart(Shell shell) {
            restarts.incrementAndGet();
            return restartOutcome;
        }

        @Override
        public HomeSetupRun.Outcome switchDebuggingOff(Shell shell) {
            debuggingOffs.incrementAndGet();
            settingOff = true;
            port = HomeSetupRules.Port.REFUSED;
            return HomeSetupRun.Outcome.DEBUGGING_OFF_SENT;
        }

        @Override
        public HomeSetupRun.Outcome discardUnreadable(Shell shell, TvFacts facts) {
            return HomeSetupRun.Outcome.UNREADABLE;
        }

        @Override
        public CleanupState cleanup() {
            return cleanup;
        }

        @Override
        public CleanupModels.Model model() {
            return model;
        }

        @Override
        public CleanupState keepEverything() {
            kept.incrementAndGet();
            cleanup = TestStates.cleanup(cleanup, CleanupState.Journal.DECLINED);
            return cleanup;
        }

        @Override
        public HomeSetupRun.Outcome cleanUp(Shell shell, List<String> groups, HomeSetupRun.Listener listener) {
            cleanUps.add(groups);
            return script(cleanUp, listener);
        }

        @Override
        public void screensaverBack() {
            screensaverBacks.incrementAndGet();
        }
    }

    private static TvFacts facts(boolean helperOn) {
        return facts(helperOn, "android.uid.system:1000");
    }

    /** The box as read: the stock launcher Home, ours and the setup helper candidates, one Wi-Fi owner. */
    private static TvFacts facts(boolean helperOn, String wifiOwner) {
        return new TvFacts(34, "model", "twilight", STOCK + "/.MainActivity",
                Arrays.asList(STOCK + "/.MainActivity", OURS_HOME, HELPER + "/.MainActivity"),
                new HashSet<>(helperOn ? Arrays.asList(STOCK, HELPER) : Collections.singletonList(STOCK)),
                new HashSet<>(helperOn ? Collections.emptyList() : Collections.singletonList(HELPER)),
                Collections.singletonList(wifiOwner), "0", null);
    }

    private final class FakeDialog implements HomeSetup.Dialog {
        final List<Page> pages = new ArrayList<>();
        boolean closed;
        int settings;

        @Override
        public void show(Page page) {
            pages.add(page);
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public void openSettings() {
            settings++;
        }

        Page page() {
            return pages.isEmpty() ? null : pages.get(pages.size() - 1);
        }

        int title() {
            return page().title;
        }
    }

    private final class FakePages implements HomeSetup.Pages {
        volatile boolean onItsWay;
        boolean homeResumed = true;
        /** What openOverHome does besides counting: a dialog on its way. */
        boolean startsOnItsWay;
        int opened;
        int left;

        /** True while a run's check waits on the worker for this answer to change. */
        private boolean checkWaits;

        /**
         * Asked only by the reservation: while it answers true the run's worker waits for a later look (a timer), so
         * the worker is parked until it answers false again.
         */
        @Override
        public boolean onItsWay() {
            if (onItsWay && !checkWaits) {
                checkWaits = true;
                parkedNow.incrementAndGet();
            } else if (!onItsWay && checkWaits) {
                checkWaits = false;
                parkedNow.decrementAndGet();
            }
            return onItsWay;
        }

        @Override
        public boolean openOverHome() {
            if (!homeResumed) return false;
            opened++;
            if (startsOnItsWay) onItsWay = true;
            return true;
        }

        @Override
        public void left() {
            left++;
        }
    }

    private volatile long now = 1_000;
    private FakeMain main;
    private FakeTv tv;
    private FakePages pages;
    private ExecutorService workerThread;
    /** Worker tasks queued or running. */
    private final AtomicInteger active = new AtomicInteger();
    /**
     * 1 while the worker's running task waits for the test (a gate, a connection the TV holds, a check waiting for a
     * timer): then nothing on the worker can post until the test moves, as the worker is a single thread. It is set
     * on the worker before it waits, after anything it posted, and cleared on the test thread before the wait ends.
     */
    private final AtomicInteger parkedNow = new AtomicInteger();
    private final List<String> log = new CopyOnWriteArrayList<>();
    private HomeSetup setup;

    @Before public void setUp() {
        main = new FakeMain();
        tv = new FakeTv();
        pages = new FakePages();
        workerThread = Executors.newSingleThreadExecutor();
        setup = newSetup();
    }

    @After public void tearDown() {
        workerThread.shutdownNow();
    }

    private HomeSetup newSetup() {
        return new HomeSetup(tv, task -> {
            active.incrementAndGet();
            workerThread.execute(() -> {
                try {
                    task.run();
                } finally {
                    active.decrementAndGet();
                }
            });
        }, main, () -> now, pages, log::add, OURS, OURS_HOME);
    }

    /**
     * Runs the main thread's queue until nothing more can come: no worker task is queued or running, or the running
     * one waits for the test ({@link #parkedNow}), so none behind it can run. Deterministic: the counts are read before
     * the queue, and a task posts only before it waits or once it is let go.
     */
    private void settle() throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            Runnable task = main.queue.poll();
            if (task != null) {
                task.run();
                continue;
            }
            if ((active.get() == 0 || parkedNow.get() > 0) && main.queue.isEmpty()) return;
            task = main.queue.poll(5, TimeUnit.MILLISECONDS);
            if (task != null) task.run();
        }
        fail("the main queue never settled");
    }

    /** The clock moves on: the timers due run in order, each followed by what it caused. */
    private void advance(long ms) throws InterruptedException {
        now += ms;
        settle();
        Runnable timer;
        while ((timer = main.nextDue()) != null) {
            timer.run();
            settle();
        }
    }

    /** A dialog instance attached, resumed and focused. */
    private FakeDialog open() throws InterruptedException {
        FakeDialog dialog = new FakeDialog();
        setup.attach(dialog);
        setup.inFront(dialog, true);
        setup.focus(dialog, true);
        settle();
        return dialog;
    }

    /** From Intro to Confirm along the happy path (Debugging, Allow, the key proved, the TV read). */
    private FakeDialog atConfirm() throws InterruptedException {
        FakeDialog dialog = open();
        assertEquals(R.string.oytv_home_setup_intro_title, dialog.title());
        setup.press(dialog, Press.CONTINUE);
        settle();
        // The port watch found debugging on: Allow.
        assertEquals(R.string.oytv_home_setup_allow_title, dialog.title());
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_confirm_title, dialog.title());
        return dialog;
    }

    private static List<Integer> lineTexts(Page page) {
        List<Integer> out = new ArrayList<>();
        for (HomeSetupPage.Line line : page.lines) out.add(line.text);
        return out;
    }

    private boolean shown(FakeDialog dialog, int title) {
        for (Page page : dialog.pages) if (page.title == title) return true;
        return false;
    }

    // ---- The way through ----

    @Test public void theTakeoverWithItsRestart() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        assertEquals(2, tv.made.size());
        assertTrue("the first connection is closed before the second", tv.made.get(0).cancelled);
        assertFalse(tv.made.get(1).cancelled);
        assertEquals(1, tv.keyProofs.get());
        assertEquals(2, dialog.page().lines.size());   // the stock launcher and the setup helper

        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.SAVING);
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            listener.stage(HomeSetupRun.Stage.COMPILE);
            listener.stage(HomeSetupRun.Stage.SWITCHING_OFF_HELPER);
            tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
            return HomeSetupRun.Outcome.RESTART_PENDING;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        boolean helperLine = false;
        for (Page page : dialog.pages) {
            if (page.title == R.string.oytv_home_setup_setting_up && page.lines.size() == 3
                    && page.lines.get(2).mark == HomeSetupPage.Mark.NOW) {
                helperLine = true;
            }
        }
        assertTrue("Working showed 'Switching off the setup helper' under way", helperLine);
        assertEquals(R.string.oytv_home_setup_restart_title, dialog.title());
        assertEquals(R.string.oytv_home_setup_restart_text, dialog.page().text);
        assertFalse(setup.runInFlight());

        setup.press(dialog, Press.RESTART_NOW);
        settle();
        assertEquals(1, tv.restarts.get());
        assertEquals("the open connection is used", 2, tv.made.size());
        assertEquals(R.string.oytv_home_setup_restarting, dialog.page().text);
        advance(HomeSetup.RESTART_LIMIT_MS - 1);
        assertEquals(R.string.oytv_home_setup_restarting, dialog.page().text);
        advance(1);
        assertEquals("the app still alive 60 s later: the TV did not restart",
                R.string.oytv_home_setup_restart_not_done, dialog.page().text);
        assertEquals(Press.RESTART_NOW, dialog.page().right.press);
    }

    @Test public void afterTheRestartTheRunGoesOnWithTheRememberedKeyAndEndsOnDone() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
        tv.boot = 6;
        tv.home = STOCK;
        assertEquals(HomeSetupDue.Due.RECORD, setup.due());
        assertTrue(setup.holdsHome());
        tv.recover = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            listener.stage(HomeSetupRun.Stage.SWITCHING);
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        FakeDialog dialog = new FakeDialog();
        setup.attach(dialog);
        settle();
        assertEquals(R.string.oytv_home_setup_finishing, dialog.title());
        assertTrue("no connection before the dialog has the focus", tv.made.isEmpty() || !tv.made.get(0).opened);
        setup.inFront(dialog, true);
        setup.focus(dialog, true);
        settle();
        assertEquals(1, tv.made.size());
        assertEquals(R.string.oytv_home_setup_done_title, dialog.title());
        assertEquals(Press.SWITCH_IT_OFF, dialog.page().right.press);

        // Debugging off: 15 s, then over the open connection, then the proof; Done stays with "Close".
        setup.press(dialog, Press.SWITCH_IT_OFF);
        settle();
        assertEquals(R.string.oytv_home_setup_switching_off, dialog.page().text);
        advance(HomeSetupRun.WAIT_FOR_PACKAGE_WRITES_MS);
        assertEquals(1, tv.debuggingOffs.get());
        assertEquals(R.string.oytv_home_setup_debugging_off, dialog.page().text);
        assertTrue("the connection is closed", tv.made.get(0).cancelled);
        assertTrue(tv.keyDeletions.get() >= 1);
        assertEquals(1, tv.seen.get());
        assertFalse(dialog.closed);
        setup.press(dialog, Press.CLOSE);
        settle();
        assertTrue(dialog.closed);
        assertEquals(1, pages.left);
    }

    @Test public void doneNamesWhatIsMissingAsAndroidSaysItWhenThePageIsDrawn() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
        tv.boot = 6;
        tv.missing = Collections.singleton(HomeSetupPage.Missing.LOCATION);
        tv.recover = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            listener.stage(HomeSetupRun.Stage.SWITCHING);
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        FakeDialog dialog = new FakeDialog();
        setup.attach(dialog);
        settle();
        assertEquals("asked on Done only", 0, tv.missingAsked.get());
        setup.inFront(dialog, true);
        setup.focus(dialog, true);
        settle();
        assertEquals(R.string.oytv_home_setup_done_text, dialog.page().text);
        assertEquals(1, dialog.page().lines.size());
        assertEquals(R.string.oytv_home_setup_missing_location, dialog.page().lines.get(0).text);
        assertTrue(tv.missingAsked.get() >= 1);

        // Given meanwhile (from a computer, or in the TV's Settings): the next drawing says so. Nothing was stored.
        tv.missing = Collections.emptySet();
        FakeDialog next = new FakeDialog();
        setup.attach(next);
        settle();
        assertEquals(R.string.oytv_home_setup_done_text, next.page().text);
        assertTrue(next.page().lines.isEmpty());
    }

    @Test public void theSetupGoesOnByItselfOnlyWhileNobodyOpenedItInThisProcess() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
        tv.boot = 6;
        tv.home = STOCK;
        assertTrue("just started with the TV", setup.mayGoOnByItself());
        tv.home = OURS;
        assertFalse("OwnYourTV is Home and comes up by itself", setup.mayGoOnByItself());
        tv.home = STOCK;
        FakeDialog dialog = new FakeDialog();
        setup.attach(dialog);
        settle();
        assertFalse("the dialog is open", setup.mayGoOnByItself());
        setup.inFront(dialog, true);
        setup.focus(dialog, true);
        settle();
        setup.press(dialog, Press.KEEP_IT_ON);
        settle();
        assertTrue(dialog.closed);
        assertFalse("opened and closed again by the viewer", setup.mayGoOnByItself());
    }

    @Test public void theConfirmationIsTheViewersYesAndNotNowClosesWithNoChange() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        setup.press(dialog, Press.NOT_NOW);
        settle();
        assertTrue(dialog.closed);
        assertTrue("the connection closed", tv.made.get(1).cancelled);
        assertEquals("the key left behind is deleted, no run needs it", 1, tv.keyDeletions.get());
        assertEquals(HomeSetupDue.Due.OFFER, setup.due());
    }

    // ---- Connection attempts: Cancel, Try again, late answers ----

    @Test public void cancelIsNoticedAndTryAgainAsksOnce() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.next.add(FakeConnectionHow.BLOCK);
        setup.press(dialog, Press.CONTINUE);
        settle();
        FakeConnection asking = tv.made.get(0);
        assertEquals(R.string.oytv_home_setup_allow_waiting, dialog.page().text);
        setup.focus(dialog, false);      // the TV asks
        advance(30_000);
        assertEquals("no deadline while the question is up", R.string.oytv_home_setup_allow_waiting,
                dialog.page().text);
        setup.focus(dialog, true);       // Cancel: the focus is back and no answer comes
        advance(AllowWatch.SILENCE_MS - 1);
        assertFalse(asking.cancelled);
        advance(1);
        assertTrue("the wait really ends", asking.cancelled);
        assertEquals(R.string.oytv_home_setup_not_allowed_title, dialog.title());

        setup.press(dialog, Press.TRY_AGAIN);
        settle();
        assertEquals("a new attempt, the key proved with a second", 3, tv.made.size());
        assertEquals(R.string.oytv_home_setup_confirm_title, dialog.title());
    }

    @Test public void anAnswerFromAnAttemptThatWasGivenUpIsClosedAndDropped() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.next.add(FakeConnectionHow.LATE);
        setup.press(dialog, Press.CONTINUE);
        settle();
        FakeConnection asking = tv.made.get(0);
        tv.port = HomeSetupRules.Port.REFUSED;   // so that the port watch keeps Debugging
        setup.press(dialog, Press.BACK);     // back to Debugging while the TV asks
        settle();
        assertTrue(asking.cancelled);
        // The viewer chose Allow on the TV after all: the connection comes through, late.
        asking.answer();
        settle();
        assertTrue(asking.opened);
        assertTrue("closed", asking.cancelled);
        assertEquals("nothing moved", R.string.oytv_home_setup_debugging_title, dialog.title());
        assertEquals(1, tv.made.size());
    }

    @Test public void theDialogOutOfSightGivesTheAttemptUp() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.next.add(FakeConnectionHow.BLOCK);
        setup.press(dialog, Press.CONTINUE);
        settle();
        setup.outOfSight(dialog);          // the Home key during the TV's question
        settle();
        assertTrue(tv.made.get(0).cancelled);
        assertEquals(R.string.oytv_home_setup_not_allowed_title, dialog.title());
    }

    @Test public void noConnectionStartsWithoutTheWindowFocus() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        setup.focus(dialog, false);
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertTrue(tv.made.isEmpty() || !tv.made.get(0).opened);
        setup.focus(dialog, true);
        settle();
        assertTrue(tv.made.get(0).opened);
    }

    @Test public void theTvAskingAgainForTheSecondConnectionMeansTheBoxWasNotTicked() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.next.add(FakeConnectionHow.OPEN);
        tv.next.add(FakeConnectionHow.BLOCK);
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(2, tv.made.size());
        setup.focus(dialog, false);        // the TV asks again
        settle();
        assertTrue(tv.made.get(1).cancelled);
        assertEquals(R.string.oytv_home_setup_tick_title, dialog.title());
    }

    @Test public void aClosedPortSendsAllowBackToDebugging() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.port = HomeSetupRules.Port.REFUSED;
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_debugging_title, dialog.title());
        assertFalse("no handshake with a closed port", tv.made.get(0).opened);
    }

    @Test public void thePortWatchRunsOnlyWhileTheDialogIsInFront() throws InterruptedException {
        tv.port = HomeSetupRules.Port.REFUSED;
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_debugging_title, dialog.title());
        setup.press(dialog, Press.OPEN_SETTINGS);
        setup.inFront(dialog, false);      // the TV's Settings in front
        settle();
        assertEquals(1, dialog.settings);
        tv.port = HomeSetupRules.Port.ANSWERED;
        advance(10_000);
        assertEquals("not watched while away", R.string.oytv_home_setup_debugging_title, dialog.title());
        setup.inFront(dialog, true);       // back from Settings
        settle();
        assertEquals(R.string.oytv_home_setup_allow_title, dialog.title());
    }

    // ---- Dialog instances ----

    @Test public void anOldInstanceDestroyedAfterItsSuccessorAttachedDoesNotDetachIt() throws InterruptedException {
        FakeDialog first = open();
        FakeDialog second = new FakeDialog();
        setup.attach(second);
        assertTrue("the one before is closed", first.closed);
        assertFalse(second.closed);
        setup.inFront(second, true);
        setup.focus(second, true);
        setup.detach(first);               // the cleared instance goes after its successor exists
        setup.press(first, Press.CONTINUE);
        settle();
        assertEquals("the old instance's press is ignored", R.string.oytv_home_setup_intro_title, second.title());
        setup.press(second, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_allow_title, second.title());
    }

    @Test public void answersForAnOldSessionAreDropped() throws InterruptedException {
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.next.add(FakeConnectionHow.LATE);
        setup.press(dialog, Press.CONTINUE);
        settle();
        FakeConnection old = tv.made.get(0);
        setup.press(dialog, Press.BACK);   // Debugging
        setup.press(dialog, Press.BACK);   // Intro
        setup.press(dialog, Press.NOT_NOW);
        settle();
        assertTrue(dialog.closed);
        FakeDialog next = open();          // a new session
        old.answer();                      // the old attempt answers now
        settle();
        assertTrue(old.opened);
        assertTrue("closed", old.cancelled);
        assertEquals(R.string.oytv_home_setup_intro_title, next.title());
    }

    // ---- The reservation and the safe points ----

    @Test public void homeClearsTheDialogDuringTheCheckAndNoPageOpensInsideTheReservation()
            throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.SAVING);
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();                  // "am start -W ... HOME" brings Home to the front
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        // Home in front: the dialog was cleared, and Home's resume opens nothing of ours.
        setup.outOfSight(dialog);
        setup.detach(dialog);
        assertEquals(HomeSetupDue.Due.RUN_IN_FLIGHT, setup.due());
        assertTrue(setup.holdsHome());
        assertEquals("not reopened inside the check", 0, pages.opened);
        check.open();
        settle();
        // The start check answered (a safe point), and the run's result (another).
        assertTrue(pages.opened >= 1);
        FakeDialog back = open();
        assertEquals(R.string.oytv_home_setup_done_title, back.title());
    }

    @Test public void theCheckWaitsForADialogOnItsWay() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        pages.startsOnItsWay = true;
        Gate started = new Gate();
        CountDownLatch lastCheckPassed = new CountDownLatch(1);
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            started.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);   // the safe point asks for the dialog
            listener.stage(HomeSetupRun.Stage.VERIFYING);     // waits while it is on its way
            lastCheckPassed.countDown();
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        started.awaitReached();
        setup.outOfSight(dialog);
        setup.detach(dialog);
        started.open();
        settle();
        assertEquals("the dialog was asked for at the safe point", 1, pages.opened);
        assertTrue(pages.onItsWay);
        advance(HomeSetup.CONFIRM_RETRY_MS);
        advance(HomeSetup.CONFIRM_RETRY_MS);
        assertFalse("the last check waits", lastCheckPassed.await(50, TimeUnit.MILLISECONDS));
        // The dialog appears: the check may now clear it.
        pages.onItsWay = false;
        FakeDialog appeared = new FakeDialog();
        setup.attach(appeared);
        advance(HomeSetup.CONFIRM_RETRY_MS);
        assertTrue(lastCheckPassed.await(2, TimeUnit.SECONDS));
        settle();
        assertEquals(R.string.oytv_home_setup_done_title, appeared.title());
    }

    @Test public void aRunThatEndsWithAnotherAppInFrontIsShownAtTheNextHome() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate away = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            away.pass();
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        away.awaitReached();
        // The viewer opened another app.
        pages.homeResumed = false;
        setup.outOfSight(dialog);
        setup.detach(dialog);
        int before = pages.opened;
        away.open();
        settle();
        assertEquals("not opened over another app", before, pages.opened);
        assertEquals(HomeSetupDue.Due.SESSION, setup.due());
        FakeDialog next = open();
        assertEquals(R.string.oytv_home_setup_done_title, next.title());
    }

    @Test public void aPutBacksResultIsShownTheNextTimeOwnYourTvIsOpened() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, false);
        tv.home = OURS;
        assertEquals(HomeSetupDue.Row.PUT_BACK, setup.row());
        setup.request(true);
        FakeDialog dialog = open();
        assertEquals(R.string.oytv_home_setup_put_back_title, dialog.title());
        setup.press(dialog, Press.PUT_IT_BACK);
        settle();
        assertEquals(R.string.oytv_home_setup_allow_title, dialog.title());
        tv.putBack = listener -> {
            listener.stage(HomeSetupRun.Stage.PUTTING_BACK);
            tv.record = TestStates.of(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.ASKED);
            tv.home = STOCK;
            return HomeSetupRun.Outcome.PUT_BACK;
        };
        // The last check brings the TV's own Home to the front: the viewer is left there.
        pages.homeResumed = false;
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertTrue(shown(dialog, R.string.oytv_home_setup_putting_back));

        // The process ends; OwnYourTV is opened again later.
        HomeSetup later = newSetup();
        assertEquals(HomeSetupDue.Due.RECORD, later.due());
        setup = later;
        FakeDialog next = open();
        assertEquals(R.string.oytv_home_setup_back_title, next.title());
        assertEquals(R.string.oytv_home_setup_back_text, next.page().text);
        setup.press(next, Press.CLOSE);
        settle();
        assertEquals(1, tv.seen.get());
        assertTrue(next.closed);
        assertEquals(HomeSetupDue.Due.OFFER, setup.due());
    }

    @Test public void everyPutBackGivesTheScreensaverBackBeforeItGoesOn() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, false);
        tv.home = OURS;
        setup.request(true);
        FakeDialog dialog = open();
        setup.press(dialog, Press.PUT_IT_BACK);
        settle();
        AtomicInteger backsWhenGoingOn = new AtomicInteger(-1);
        tv.putBack = listener -> {
            listener.stage(HomeSetupRun.Stage.PUTTING_BACK);
            // The worker goes on only once the main thread confirmed the reservation.
            backsWhenGoingOn.set(tv.screensaverBacks.get());
            tv.record = TestStates.of(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.ASKED);
            tv.home = STOCK;
            return HomeSetupRun.Outcome.PUT_BACK;
        };
        pages.homeResumed = false;
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals("given back before the stock launcher is touched", 1, backsWhenGoingOn.get());
        assertEquals(1, tv.screensaverBacks.get());
    }

    @Test public void aTakeoverThatPutsBackAfterAFailedSwitchGivesTheScreensaverBackToo() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        AtomicInteger backsAtTheStartCheck = new AtomicInteger(-1);
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            backsAtTheStartCheck.set(tv.screensaverBacks.get());
            listener.stage(HomeSetupRun.Stage.SWITCHING);
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            listener.stage(HomeSetupRun.Stage.PUTTING_BACK);
            tv.record = TestStates.of(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.NOT_VERIFIED);
            return HomeSetupRun.Outcome.PUT_BACK;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        assertEquals("not at the takeover's own checks", 0, backsAtTheStartCheck.get());
        assertEquals(1, tv.screensaverBacks.get());
    }

    // ---- FINISH and the hold ----

    @Test public void finishLeavesNothingRunning() throws InterruptedException {
        tv.port = HomeSetupRules.Port.REFUSED;
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        advance(HomeSetup.PORT_WATCH_MS);
        assertTrue("the port watch ticks", main.pendingTimers() > 0);
        setup.press(dialog, Press.BACK);
        settle();
        setup.press(dialog, Press.BACK);
        settle();
        assertTrue(dialog.closed);
        assertEquals("no timer left", 0, main.pendingTimers());
        assertEquals(1, pages.left);
        assertFalse(setup.holdsHome());
        int shownBefore = dialog.pages.size();
        advance(60_000);
        assertEquals("nothing draws on a closed dialog", shownBefore, dialog.pages.size());
        assertEquals(1, tv.keyDeletions.get());
    }

    @Test public void finishKeepsTheKeyWhileARunIsUnfinished() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.SWITCHING_OFF, false);
        tv.recover = listener -> HomeSetupRun.Outcome.INTERRUPTED;
        FakeDialog dialog = open();
        assertEquals(R.string.oytv_home_setup_interrupted_title, dialog.title());
        setup.press(dialog, Press.CLOSE);
        settle();
        assertTrue(dialog.closed);
        assertEquals(0, tv.keyDeletions.get());
        assertEquals("closed by the viewer: not reopened by itself in this process", 1, pages.left);
    }

    @Test public void setupHoldsHomeSoTheOpenAtStartJumpIsUsedUp() throws InterruptedException {
        tv.home = STOCK;
        assertFalse(setup.holdsHome());
        FakeDialog dialog = open();
        assertTrue("a session", setup.holdsHome());
        setup.press(dialog, Press.NOT_NOW);
        settle();
        assertFalse(setup.holdsHome());

        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
        assertTrue("an unfinished run", newSetup().holdsHome());
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
        assertTrue("a result not seen", newSetup().holdsHome());
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, false);
        assertFalse(newSetup().holdsHome());
    }

    @Test public void aWriteThatFailsIsLoggedAndTheDialogStillCloses() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.ASKED);
        tv.seenFails = true;
        FakeDialog dialog = open();
        setup.press(dialog, Press.CLOSE);
        settle();
        assertTrue(dialog.closed);
        assertTrue(log.contains("record: seen not written"));
    }

    @Test public void debuggingOffWithNoConnectionGoesStraightToTheProofWhenTheTvAsks()
            throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
        FakeDialog dialog = open();
        setup.press(dialog, Press.SWITCH_IT_OFF);
        tv.next.add(FakeConnectionHow.BLOCK);
        advance(HomeSetupRun.WAIT_FOR_PACKAGE_WRITES_MS);
        setup.focus(dialog, false);        // the TV asks: no connection is made with a question
        settle();
        assertTrue(tv.made.get(0).cancelled);
        assertEquals(0, tv.debuggingOffs.get());
        assertEquals("the port still answers", R.string.oytv_home_setup_still_on_title, dialog.title());
        assertEquals(0, tv.keyDeletions.get());
        setup.press(dialog, Press.KEEP_IT_ON);    // "Close" there keeps it on
        settle();
        assertTrue(dialog.closed);
        assertTrue(tv.keyDeletions.get() >= 1);
    }

    @Test public void cannotIsRememberedAndNotOfferedAgain() throws InterruptedException {
        // A TV whose Home is not a known launcher: the rules say Cannot.
        tv.readFacts = new TvFacts(34, "m", "d", "com.example.other/.Home", Collections.singletonList(OURS_HOME),
                new HashSet<>(), new HashSet<>(), Collections.emptyList(), "0", null);
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_computer_title, dialog.title());
        assertTrue(dialog.page().address);
        setup.press(dialog, Press.CLOSE);
        settle();
        assertEquals(1, tv.cannots.get());
        assertTrue(dialog.closed);
    }

    @Test public void aFailedReadOfTheTvIsAnInterruptedRun() throws InterruptedException {
        tv.readFails = true;
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals("Working never stays", R.string.oytv_home_setup_interrupted_title, dialog.title());
    }

    @Test public void noDialogNoSession() {
        assertEquals(HomeSetupDue.Due.OFFER, setup.due());
        tv.home = OURS;
        assertEquals(HomeSetupDue.Due.NONE, setup.due());
        assertEquals(HomeSetupDue.Row.HIDDEN, setup.row());
    }

    // ---- An install from a computer: OwnYourTV is started first and made Home after ----

    /** What ends a computer's install ({@link HomeDialogs}): the answer due() got, with no second question to the TV. */
    @Test public void whoIsHomeIsKnownFromTheSameQuestionAsWhatIsDue() {
        String[][] homes = {{STOCK, "no"}, {OURS, "yes"}, {StockLaunchers.CHOOSER, "no"}, {null, "no"}, {OURS, "yes"},
                {STOCK, "no"}};
        assertFalse("before it was asked", setup.oursIsHome());
        for (String[] home : homes) {
            tv.home = home[0];
            int asks = tv.homeAsks.get();
            setup.due();
            assertEquals(home[0], home[1].equals("yes"), setup.oursIsHome());
            assertEquals("one question for both: " + home[0], asks + 1, tv.homeAsks.get());
        }
        // Whatever due() answers: with a run unfinished the dialog is due, and OwnYourTV is Home all the same.
        tv.home = OURS;
        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, false);
        setup = newSetup();
        assertEquals(HomeSetupDue.Due.RECORD, setup.due());
        assertTrue(setup.oursIsHome());
    }

    @Test public void anOfferNobodyBeganIsDroppedOnceOwnYourTvIsHome() throws InterruptedException {
        assertEquals("started before it is Home: offered", HomeSetupDue.Due.OFFER, setup.due());
        FakeDialog dialog = open();
        tv.home = OURS;
        setup.homeResumed();
        settle();
        assertTrue(dialog.closed);
        assertEquals(HomeSetupDue.Due.NONE, setup.due());
        assertFalse(setup.holdsHome());
        assertEquals("the viewer did not close it", 0, pages.left);

        // The install failed later and gave the TV its own Home back: the offer is there again.
        tv.home = STOCK;
        assertEquals(HomeSetupDue.Due.OFFER, setup.due());
    }

    @Test public void anOfferStaysWhileAnotherAppIsHome() throws InterruptedException {
        FakeDialog dialog = open();
        setup.homeResumed();
        settle();
        assertFalse(dialog.closed);
        assertEquals(HomeSetupDue.Due.SESSION, setup.due());
    }

    @Test public void whatTheViewerBeganIsNotDropped() throws InterruptedException {
        tv.port = HomeSetupRules.Port.REFUSED;
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        tv.home = OURS;
        setup.homeResumed();
        settle();
        assertFalse(dialog.closed);
        assertEquals(HomeSetupDue.Due.SESSION, setup.due());
    }

    @Test public void aResultIsNotDroppedAlthoughOwnYourTvIsHome() throws InterruptedException {
        tv.home = OURS;
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
        FakeDialog dialog = open();
        setup.homeResumed();
        settle();
        assertFalse(dialog.closed);
        assertEquals(HomeSetupDue.Due.SESSION, setup.due());
    }

    // ---- A dead connection is not reused; the safe point while the cleared dialog is still attached ----

    @Test public void aRestartOverAConnectionThatFailedGoesThroughANewConnection() throws InterruptedException {
        tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);   // the restart is still to come
        FakeDialog dialog = open();
        assertEquals(R.string.oytv_home_setup_restart_title, dialog.title());
        tv.restartOutcome = HomeSetupRun.Outcome.INTERRUPTED;
        setup.press(dialog, Press.RESTART_NOW);
        settle();
        assertEquals(1, tv.restarts.get());
        assertTrue("the failed connection is closed", tv.made.get(0).cancelled);
        assertEquals(R.string.oytv_home_setup_restart_not_done, dialog.page().text);

        // Debugging was switched off meanwhile: the next press probes the port on a new attempt, not the dead shell.
        int probes = tv.probes.get();
        tv.port = HomeSetupRules.Port.REFUSED;
        setup.press(dialog, Press.RESTART_NOW);
        settle();
        assertTrue("the port is probed first", tv.probes.get() > probes);
        assertEquals(2, tv.made.size());
        assertEquals("nothing sent over the dead connection", 1, tv.restarts.get());
        assertEquals(R.string.oytv_home_setup_debugging_title, dialog.title());

        // Debugging on again: Allow, the key proved, and the restart asked for by itself.
        tv.port = HomeSetupRules.Port.ANSWERED;
        tv.restartOutcome = HomeSetupRun.Outcome.RESTARTING;
        advance(HomeSetup.PORT_WATCH_MS);
        assertEquals(R.string.oytv_home_setup_allow_title, dialog.title());
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(2, tv.restarts.get());
        assertEquals(R.string.oytv_home_setup_restarting, dialog.page().text);
    }

    @Test public void wifiCheckAgainAfterAFailedReadMakesANewConnectionNextTime() throws InterruptedException {
        tv.readFacts = facts(true, HELPER + ":10031");   // the setup helper owns the Wi-Fi
        FakeDialog dialog = open();
        setup.press(dialog, Press.CONTINUE);
        settle();
        setup.press(dialog, Press.CONTINUE);
        settle();
        assertEquals(R.string.oytv_home_setup_wifi_title, dialog.title());
        assertEquals(2, tv.made.size());

        tv.readFails = true;
        setup.press(dialog, Press.CHECK_AGAIN);
        settle();
        assertTrue("the connection that failed is closed", tv.made.get(1).cancelled);
        assertEquals("the step stays, drawn as it is", R.string.oytv_home_setup_wifi_title, dialog.title());

        tv.readFails = false;
        tv.readFacts = facts(true);
        setup.press(dialog, Press.CHECK_AGAIN);
        settle();
        assertEquals("a new connection with the remembered key", 3, tv.made.size());
        assertEquals(R.string.oytv_home_setup_confirm_title, dialog.title());
    }

    @Test public void aSafePointPassedWhileTheClearedDialogIsAttachedOpensItWhenItLetsGo()
            throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        Gate compile = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);   // the start check answered: a safe point
            compile.pass();
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        // The check cleared the dialog: it is paused, and Android has not destroyed it yet.
        setup.inFront(dialog, false);
        check.open();
        settle();
        assertEquals("not opened while the old instance is attached", 0, pages.opened);
        setup.outOfSight(dialog);
        setup.detach(dialog);
        assertEquals("opened when it lets go", 1, pages.opened);
        compile.open();
        settle();
        // The run's result: no dialog attached, so it opens over Home again (the one asked for never came here).
        assertEquals(2, pages.opened);
    }

    @Test public void aPendingSafePointIsDroppedByAReservation() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        Gate last = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);   // a safe point, pending
            listener.stage(HomeSetupRun.Stage.VERIFYING);     // a reservation: the pending one is dropped
            last.pass();
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        setup.inFront(dialog, false);
        check.open();
        settle();
        last.awaitReached();
        setup.outOfSight(dialog);
        setup.detach(dialog);
        assertEquals("never inside a reservation", 0, pages.opened);
        last.open();
        settle();
        assertEquals("the run's result is the next safe point", 1, pages.opened);
    }

    @Test public void aVisibleDialogAtTheSafePointLeavesNothingPending() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        assertEquals(R.string.oytv_home_setup_done_title, dialog.title());
        // Later the Home key clears it: nothing opens by itself here (Home's resume decides).
        setup.inFront(dialog, false);
        setup.outOfSight(dialog);
        setup.detach(dialog);
        assertEquals(0, pages.opened);
    }

    // ---- The box, 7 Dec 2026: the start check made a new Home in its own task and only stopped the dialog ----

    @Test public void aSafePointWhileTheDialogIsStoppedAndNeverDestroyedOpensItOverHome() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        Gate compile = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);   // the start check answered: a safe point
            compile.pass();
            listener.stage(HomeSetupRun.Stage.SWITCHING_OFF_HELPER);
            tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
            return HomeSetupRun.Outcome.RESTART_PENDING;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        // OwnYourTV was opened as an app: the new Home comes up in a task of its own; the dialog is paused, then
        // stopped, and never destroyed.
        setup.inFront(dialog, false);
        setup.outOfSight(dialog);
        check.open();
        settle();
        assertEquals("opened over the new Home once", 1, pages.opened);
        assertFalse(dialog.closed);
        // The new instance attaches: the stopped one is closed.
        FakeDialog fresh = new FakeDialog();
        setup.attach(fresh);
        setup.inFront(fresh, true);
        setup.focus(fresh, true);
        assertTrue(dialog.closed);
        compile.open();
        settle();
        assertEquals("the run's result goes to the dialog that is there", 1, pages.opened);
        assertEquals(R.string.oytv_home_setup_restart_title, fresh.title());
        setup.press(dialog, Press.RESTART_NOW);   // the old one's buttons do nothing
        settle();
        assertEquals(0, tv.restarts.get());
    }

    @Test public void aSafePointWhilePausedThenStoppedOutsideAReservationOpensItOnce() throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        Gate compile = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);
            compile.pass();
            tv.record = TestStates.of(HomeSetupState.Journal.HELPER_OFF, true);
            return HomeSetupRun.Outcome.RESTART_PENDING;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        setup.inFront(dialog, false);           // paused only
        check.open();
        settle();
        assertEquals("pending while it is only paused", 0, pages.opened);
        setup.outOfSight(dialog);               // then stopped, not destroyed
        assertEquals(1, pages.opened);
        setup.outOfSight(dialog);
        assertEquals("once", 1, pages.opened);
        compile.open();
        settle();
        assertEquals("the run's result opens it again: it is out of sight", 2, pages.opened);
    }

    @Test public void aSafePointWhilePausedThenStoppedDuringAReservationWaitsForTheNextOne()
            throws InterruptedException {
        FakeDialog dialog = atConfirm();
        Gate check = new Gate();
        Gate last = new Gate();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.START_CHECK);
            check.pass();
            listener.stage(HomeSetupRun.Stage.PERMISSIONS);   // pending
            listener.stage(HomeSetupRun.Stage.VERIFYING);     // the reservation drops it
            last.pass();
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        check.awaitReached();
        setup.inFront(dialog, false);
        check.open();
        settle();
        last.awaitReached();
        setup.outOfSight(dialog);
        assertEquals("nothing inside the reservation", 0, pages.opened);
        last.open();
        settle();
        assertEquals("the next safe point", 1, pages.opened);
    }

    @Test public void aStaleInstanceDoesNothingAndIsClosedWhenANewOneAttaches() throws InterruptedException {
        FakeDialog stale = open();
        setup.inFront(stale, false);
        setup.outOfSight(stale);                // left behind in another task
        FakeDialog fresh = new FakeDialog();
        setup.attach(fresh);
        setup.inFront(fresh, true);
        setup.focus(fresh, true);
        assertTrue(stale.closed);
        int drawn = stale.pages.size();
        setup.press(stale, Press.CONTINUE);
        setup.back(stale);
        setup.focus(stale, true);
        setup.inFront(stale, true);
        settle();
        assertEquals("nothing drawn on it", drawn, stale.pages.size());
        assertEquals(R.string.oytv_home_setup_intro_title, fresh.title());
        setup.detach(stale);
        setup.press(fresh, Press.CONTINUE);
        settle();
        assertEquals("the new one works", R.string.oytv_home_setup_allow_title, fresh.title());
    }

    // ---- The clean-up (D.b step 3) ----

    /** At Confirm on the box's tagged model; the takeover's "done" writes the offer. */
    private FakeDialog atTheOffer() throws InterruptedException {
        tv.model = TestStates.model();
        FakeDialog dialog = atConfirm();
        tv.takeOver = listener -> {
            listener.stage(HomeSetupRun.Stage.VERIFYING);
            tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
            tv.cleanup = TestStates.offered();
            return HomeSetupRun.Outcome.DONE;
        };
        setup.press(dialog, Press.CONFIRM);
        settle();
        assertEquals(R.string.oytv_cleanup_offer_title, dialog.title());
        return dialog;
    }

    @Test public void theOfferFollowsTheTakeoverAndTheTicksKeepTheFocusOnTheRow() throws InterruptedException {
        FakeDialog dialog = atTheOffer();
        Page offer = dialog.page();
        assertEquals(3, offer.rows.size());
        assertEquals(HomeSetupPage.Focus.LEFT, offer.focus);
        assertEquals(Press.KEEP_EVERYTHING, offer.left.press);
        assertEquals(HomeSetupDue.Due.SESSION, setup.due());
        setup.toggle(dialog, 0);
        settle();
        Page ticked = dialog.page();
        assertTrue(ticked.rows.get(0).ticked);
        assertFalse(ticked.equals(offer));
        assertTrue("only the tick changed: the dialog keeps the focus on the row", ticked.sameButTicks(offer));
        setup.toggle(dialog, 2);
        setup.toggle(dialog, 2);
        settle();
        assertEquals(Arrays.asList(true, false, false), Arrays.asList(dialog.page().rows.get(0).ticked,
                dialog.page().rows.get(1).ticked, dialog.page().rows.get(2).ticked));
    }

    @Test public void switchThemOffRunsTheCleanUpOverTheOpenConnectionUnderTheReservation()
            throws InterruptedException {
        FakeDialog dialog = atTheOffer();
        setup.toggle(dialog, 0);
        settle();
        Gate home = new Gate();
        tv.cleanUp = listener -> {
            listener.stage(HomeSetupRun.Stage.CLEANUP_CHECKING);
            listener.stage(HomeSetupRun.Stage.CLEANUP_SWITCHING);
            listener.stage(HomeSetupRun.Stage.CLEANUP_HOME);
            home.pass();                    // Home started: the dialog is cleared
            listener.stage(HomeSetupRun.Stage.CLEANUP_BUTTONS);
            listener.stage(HomeSetupRun.Stage.CLEANUP_VERIFYING);
            tv.cleanup = TestStates.cleaned(13, 2);
            return HomeSetupRun.Outcome.CLEANED;
        };
        int made = tv.made.size();
        setup.press(dialog, Press.SWITCH_THEM_OFF);
        settle();
        home.awaitReached();
        assertEquals("the open connection is used", made, tv.made.size());
        boolean switchingLine = false;
        for (Page page : dialog.pages) {
            if (page.title == R.string.oytv_cleanup_working && page.lines.size() == 4
                    && page.lines.get(1).mark == HomeSetupPage.Mark.NOW) {
                switchingLine = true;
            }
        }
        assertTrue("Working showed 'Switching off apps' under way", switchingLine);
        setup.outOfSight(dialog);
        setup.detach(dialog);
        assertEquals(HomeSetupDue.Due.RUN_IN_FLIGHT, setup.due());
        assertEquals("not reopened inside the check", 0, pages.opened);
        home.open();
        settle();
        assertTrue("reopened at the safe point", pages.opened >= 1);
        FakeDialog back = open();
        assertEquals(Collections.singletonList(Collections.singletonList("casting")), tv.cleanUps);
        assertEquals(R.string.oytv_home_setup_done_title, back.title());
        assertEquals(R.string.oytv_cleanup_done_text, back.page().text);
        assertEquals(2, back.page().counts.size());
        assertEquals(13, back.page().counts.get(0).count);
        assertEquals(Press.SWITCH_IT_OFF, back.page().right.press);
    }

    @Test public void keepEverythingIsRememberedAndDoneIsAsToday() throws InterruptedException {
        FakeDialog dialog = atTheOffer();
        setup.press(dialog, Press.KEEP_EVERYTHING);
        settle();
        assertEquals(1, tv.kept.get());
        assertEquals(R.string.oytv_home_setup_done_title, dialog.title());
        assertEquals(R.string.oytv_home_setup_done_text, dialog.page().text);
        assertTrue(tv.cleanUps.isEmpty());
    }

    @Test public void aSavedOfferComesBackBeforeDoneAndConnectsFirst() throws InterruptedException {
        tv.model = TestStates.model();
        tv.record = TestStates.of(HomeSetupState.Journal.DONE, true);
        tv.cleanup = TestStates.offered();
        tv.home = OURS;
        assertEquals(HomeSetupDue.Due.RECORD, setup.due());
        assertTrue(setup.holdsHome());
        FakeDialog dialog = open();
        assertEquals(R.string.oytv_cleanup_offer_title, dialog.title());
        assertTrue("no connection is made for the offer itself", tv.made.isEmpty());
        tv.next.add(FakeConnectionHow.FAIL);
        setup.press(dialog, Press.SWITCH_THEM_OFF);
        settle();
        assertEquals(1, tv.made.size());
        assertEquals(R.string.oytv_home_setup_not_allowed_title, dialog.title());
        assertTrue(tv.cleanUps.isEmpty());
        setup.press(dialog, Press.TRY_AGAIN);
        settle();
        assertEquals("connected, the key proved, then the clean-up", 1, tv.cleanUps.size());
        assertEquals(R.string.oytv_home_setup_done_title, dialog.title());
    }

    @Test public void anUnfinishedCleanUpHoldsHomeAndIsTakenUpAgain() throws InterruptedException {
        tv.model = TestStates.model();
        tv.record = TestStates.seen(TestStates.of(HomeSetupState.Journal.DONE, true));
        tv.cleanup = TestStates.started();
        tv.home = OURS;
        assertEquals(HomeSetupDue.Due.RECORD, setup.due());
        assertTrue(setup.holdsHome());
        tv.recover = listener -> {
            listener.stage(HomeSetupRun.Stage.CLEANUP_SWITCHING);
            tv.cleanup = TestStates.cleaned(1, 0);
            return HomeSetupRun.Outcome.CLEANED;
        };
        FakeDialog dialog = open();
        boolean cleanupLines = false;
        for (Page page : dialog.pages) if (page.title == R.string.oytv_cleanup_working) cleanupLines = true;
        assertTrue("a clean-up taken up again shows its own lines", cleanupLines);
        assertEquals(R.string.oytv_home_setup_done_title, dialog.title());
        assertEquals(R.string.oytv_cleanup_done_text, dialog.page().text);
    }

    @Test public void aKeptOfferHoldsNothing() {
        tv.model = TestStates.model();
        tv.record = TestStates.seen(TestStates.of(HomeSetupState.Journal.DONE, true));
        tv.cleanup = TestStates.cleanup(TestStates.offered(), CleanupState.Journal.DECLINED);
        tv.home = OURS;
        assertEquals(HomeSetupDue.Due.NONE, setup.due());
        assertFalse(setup.holdsHome());
    }

    @Test public void theModelsAppKeysOnlyWhenNoConfigOrThemeSetsThem() {
        CleanupModels.Model model = TestStates.model();
        assertEquals(model.appKeys(), HomeSetup.appKeys(Collections.emptyList(), false, model));
        List<String> theme = Collections.singletonList("KEYCODE_BUTTON_3:org.xbmc.kodi");
        assertEquals("a theme wins", theme, HomeSetup.appKeys(theme, true, model));
        assertEquals("config.xml wins", theme, HomeSetup.appKeys(theme, false, model));
        assertEquals("a theme's empty list wins too", Collections.emptyList(),
                HomeSetup.appKeys(Collections.emptyList(), true, model));
        assertEquals("no tagged model: nothing", Collections.emptyList(),
                HomeSetup.appKeys(Collections.emptyList(), false, null));
    }
}

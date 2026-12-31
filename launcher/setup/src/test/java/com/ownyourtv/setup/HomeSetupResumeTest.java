package com.ownyourtv.setup;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.ownyourtv.setup.HomeSetupResume.End;
import static com.ownyourtv.setup.HomeSetupState.Journal;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** OwnYourTV opened by itself after the setup's restart: when, how often it is tried, and that it is sent once. */
public class HomeSetupResumeTest {
    private static final String OURS_HOME = "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity";
    private static final String START = HomeSetupCommands.startCheck(OURS_HOME);
    private static final String STARTED = "Status: ok\nActivity: " + OURS_HOME + "\nComplete\n";

    /** A TV whose ADB comes up at the try {@link #answersAt} (counted from 1). */
    private static final class Tv implements HomeSetupResume.Host {
        final ScriptedShell shell = new ScriptedShell(command -> STARTED);
        final List<Long> pauses = new ArrayList<>();
        int answersAt = 1;
        int connects;
        boolean debuggingOff;
        boolean keyRefused;
        /** The question from which on the answer is no (counted from 1). */
        int notWantedFrom = Integer.MAX_VALUE;
        int asked;
        boolean stopped;

        @Override
        public boolean wanted() {
            return ++asked < notWantedFrom;
        }

        @Override
        public boolean debuggingOff() {
            return debuggingOff;
        }

        @Override
        public Shell connect() throws IOException {
            connects++;
            if (connects < answersAt) throw new IOException("connect: refused");
            if (keyRefused) throw new DadbShell.NotRemembered("connect: the TV does not remember the key");
            return shell;
        }

        @Override
        public void pause(long ms) throws InterruptedException {
            if (stopped) throw new InterruptedException();
            pauses.add(ms);
        }
    }

    private final List<String> log = new ArrayList<>();
    private final Tv tv = new Tv();

    private End run() {
        End end = HomeSetupResume.run(tv, OURS_HOME, log::add);
        assertEquals("one line on how it ended", 1, log.size());
        return end;
    }

    private static HomeSetupState state(Journal journal, long boot) {
        return new HomeSetupState(true, journal, StockLaunchers.KNOWN.get(0), null, null, true,
                Collections.emptyMap(), boot, HomeSetupState.NONE, true, null, false);
    }

    @Test public void onlyHelperOffAfterARealRestartIsDue() {
        assertTrue(HomeSetupResume.due(state(Journal.HELPER_OFF, 5), 6));
        assertTrue("the next start of the TV may try again", HomeSetupResume.due(state(Journal.HELPER_OFF, 5), 7));
        assertFalse("the same boot", HomeSetupResume.due(state(Journal.HELPER_OFF, 5), 5));
        assertFalse("an unknown count now", HomeSetupResume.due(state(Journal.HELPER_OFF, 5), HomeSetupState.NONE));
        assertFalse("an unknown count then", HomeSetupResume.due(state(Journal.HELPER_OFF, HomeSetupState.NONE), 6));
        for (Journal journal : Journal.values()) {
            assertEquals(journal.name(), journal == Journal.HELPER_OFF, HomeSetupResume.due(state(journal, 5), 6));
        }
        assertFalse("no record", HomeSetupResume.due(HomeSetupState.EMPTY, 6));
        assertFalse("not readable", HomeSetupResume.due(HomeSetupState.UNREADABLE, 6));
    }

    @Test public void theStartIsSentOnceAndNothingElse() {
        assertEquals(End.SENT, run());
        assertEquals(Collections.singletonList(START), tv.shell.commands);
        assertTrue("the connection is closed", tv.shell.closed);
        assertEquals("the TV's own Home first", Collections.singletonList(5_000L), tv.pauses);
        assertEquals("asked before the try and right before the start", 2, tv.asked);
        assertEquals(Collections.singletonList("after the restart: OwnYourTV opened"), log);
    }

    @Test public void itIsTriedAgainUntilTheTvAnswersAndGivenUpAfterAboutAMinute() {
        tv.answersAt = HomeSetupResume.TRIES;
        assertEquals(End.SENT, run());
        assertEquals(6, tv.connects);
        long all = 0;
        for (long pause : tv.pauses) all += pause;
        assertEquals("the last try comes within a minute", 55_000, all);

        Tv silent = new Tv();
        silent.answersAt = Integer.MAX_VALUE;
        log.clear();
        assertEquals(End.NO_ANSWER, HomeSetupResume.run(silent, OURS_HOME, log::add));
        assertEquals(HomeSetupResume.TRIES, silent.connects);
        assertTrue(silent.shell.commands.isEmpty());
        assertEquals(Collections.singletonList(
                "after the restart: OwnYourTV not opened, no connection in 6 tries (connect: refused)"), log);
    }

    @Test public void debuggingOffEndsItWithNoConnection() {
        tv.debuggingOff = true;
        assertEquals(End.DEBUGGING_OFF, run());
        assertEquals(0, tv.connects);
    }

    @Test public void aKeyTheTvDoesNotRememberEndsItAtOnce() {
        tv.keyRefused = true;
        assertEquals(End.KEY_NOT_REMEMBERED, run());
        assertEquals(1, tv.connects);
        assertTrue(tv.shell.commands.isEmpty());
    }

    @Test public void openedByHandMeanwhileNothingIsSent() {
        // Before the first try, between two tries, and while the connection was being made.
        tv.notWantedFrom = 1;
        assertEquals(End.NOT_WANTED, run());
        assertEquals(0, tv.connects);

        Tv between = new Tv();
        between.answersAt = 3;
        between.notWantedFrom = 2;
        log.clear();
        assertEquals(End.NOT_WANTED, HomeSetupResume.run(between, OURS_HOME, log::add));
        assertEquals(1, between.connects);

        Tv connecting = new Tv();
        connecting.notWantedFrom = 2;
        log.clear();
        assertEquals(End.NOT_WANTED, HomeSetupResume.run(connecting, OURS_HOME, log::add));
        assertEquals(1, connecting.connects);
        assertTrue(connecting.shell.commands.isEmpty());
        assertTrue(connecting.shell.closed);
    }

    @Test public void aStartWhoseAnswerIsLostOrRefusedIsNeverSentAgain() {
        tv.shell.breakAfter(0);
        assertEquals(End.SENT, run());
        assertEquals(1, tv.connects);
        assertEquals(1, tv.shell.commands.size());

        Tv refused = new Tv();
        refused.shell.answers(command -> "Error: Activity not started\n");
        log.clear();
        assertEquals(End.SENT, HomeSetupResume.run(refused, OURS_HOME, log::add));
        assertEquals(1, refused.shell.commands.size());
        assertEquals(Collections.singletonList(
                "after the restart: OwnYourTV asked to open, the TV did not say that it did"), log);
    }

    @Test public void stoppedByAndroidItEnds() {
        tv.stopped = true;
        assertEquals(End.STOPPED, run());
        assertTrue("the interrupt is kept", Thread.interrupted());
        assertEquals(0, tv.connects);
    }
}

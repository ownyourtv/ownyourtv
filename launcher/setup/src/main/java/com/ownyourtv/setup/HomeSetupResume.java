package com.ownyourtv.setup;

import java.io.IOException;
import java.util.function.Consumer;

/**
 * After the restart in the middle of the setup (docs/install/on-tv-setup.md step 7), OwnYourTV is brought to the front
 * once, so that the viewer does not have to look for it on the TV's own Home. Android lets no app open a screen from
 * the background, but a start from the TV's own ADB shell is allowed, and the key the TV remembered is still there.
 *
 * <p><b>Only the start is sent.</b> Nothing on the TV is read or changed here: Home then opens the dialog, and
 * {@link HomeSetupRun#recover} goes on with the viewer watching. <b>The TV never asks anything</b>: the connection is
 * made only if the TV remembers the key ({@link DadbShell#openRemembered}). If any of it fails, opening OwnYourTV by
 * hand does the same as before.
 *
 * <p>The TV's ADB and its network come up some time after the TV does, so a connection that fails is tried again:
 * {@value #TRIES} tries in about a minute. A key the TV does not remember, or debugging switched off, ends it at once.
 * The host asks whether it is still wanted before every try and once more right before the start is sent, and nothing
 * follows a start that was sent, whatever its answer: it is never sent twice. Blocking: a thread of its own.
 */
public final class HomeSetupResume {
    /** Before the first try: the TV's own Home comes up first. */
    static final long FIRST_PAUSE_MS = 5_000;
    /** Between two tries. */
    static final long PAUSE_MS = 10_000;
    static final int TRIES = 6;

    /** How it ended. */
    public enum End {
        /** The start was sent; the log says whether OwnYourTV answered it. */
        SENT,
        /** The viewer opened OwnYourTV meanwhile, or the record moved on. */
        NOT_WANTED,
        DEBUGGING_OFF,
        /** The TV does not remember the key, or it is gone. */
        KEY_NOT_REMEMBERED,
        /** No connection in any of the tries. */
        NO_ANSWER,
        /** The thread was interrupted: Android stopped it. */
        STOPPED
    }

    /** The TV and the app, for {@link #run}. Every method is called on the run's thread. */
    public interface Host {
        /** True while the record waits for exactly this ({@link #due}) and nobody has opened the setup. */
        boolean wanted() throws InterruptedException;

        /** {@code adb_enabled} reads 0. */
        boolean debuggingOff();

        /** A connection that never makes the TV ask ({@link DadbShell#openRemembered}). */
        Shell connect() throws IOException;

        void pause(long ms) throws InterruptedException;
    }

    private HomeSetupResume() {
    }

    /**
     * True when the setup waits for the viewer after a real restart: a readable record at "helper off", and a boot
     * count above the one in it.
     */
    public static boolean due(HomeSetupState record, long bootCount) {
        return record.readable() && record.journal() == HomeSetupState.Journal.HELPER_OFF
                && HomeSetupRules.restarted(record.bootCount(), bootCount);
    }

    /**
     * Connects and sends the one start.
     *
     * @param oursHome OwnYourTV's Home component
     * @param log      one line on how it ended, never a command's output
     */
    public static End run(Host host, String oursHome, Consumer<String> log) {
        String start = HomeSetupCommands.startCheck(oursHome);
        String last = "no try";
        try {
            for (int i = 0; i < TRIES; i++) {
                host.pause(i == 0 ? FIRST_PAUSE_MS : PAUSE_MS);
                if (!host.wanted()) return notWanted(log);
                if (host.debuggingOff()) {
                    log.accept("after the restart: OwnYourTV not opened, USB debugging is off");
                    return End.DEBUGGING_OFF;
                }
                Shell shell;
                try {
                    shell = host.connect();
                } catch (DadbShell.NotRemembered refused) {
                    log.accept("after the restart: OwnYourTV not opened, the TV does not remember the key");
                    return End.KEY_NOT_REMEMBERED;
                } catch (IOException notYet) {
                    last = LogText.of(notYet);
                    continue;
                }
                try {
                    if (!host.wanted()) return notWanted(log);
                    return send(shell, start, oursHome, log);
                } finally {
                    shell.close();
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            log.accept("after the restart: OwnYourTV not opened, stopped by Android");
            return End.STOPPED;
        }
        log.accept("after the restart: OwnYourTV not opened, no connection in " + TRIES + " tries (" + last + ")");
        return End.NO_ANSWER;
    }

    private static End send(Shell shell, String start, String oursHome, Consumer<String> log) {
        String how;
        try {
            how = TvFactsReader.amStart(shell.run(start).output()).started(oursHome) ? "opened"
                    : "asked to open, the TV did not say that it did";
        } catch (IOException lost) {
            // The start may have run: it is not sent again.
            how = "asked to open, the answer was lost (" + LogText.of(lost) + ")";
        }
        log.accept("after the restart: OwnYourTV " + how);
        return End.SENT;
    }

    private static End notWanted(Consumer<String> log) {
        log.accept("after the restart: nothing to open, the setup went on already");
        return End.NOT_WANTED;
    }
}

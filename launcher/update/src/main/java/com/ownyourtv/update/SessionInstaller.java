package com.ownyourtv.update;

import android.content.Context;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Hands a verified file to Android's installer (the ad server contract, section 8.1, "A file that passed
 * is installed"): one {@link PackageInstaller} session per attempt, {@code MODE_FULL_INSTALL}, bound to the
 * launcher's own application id so that Android refuses another application's file. On Android 12 and newer it always
 * asks for no confirmation; Android itself asks the viewer where it may not install silently, and says so in the
 * status ({@link InstallerStatus}). Blocking (it copies the file): call it off the main thread. Logs nothing.
 */
public final class SessionInstaller {
    /** The session id of an attempt that has none: creating the session failed. */
    public static final int NO_SESSION = -1;
    /** The name of the one file in the session. */
    private static final String FILE_NAME = "base.apk";

    private final Context app;

    public SessionInstaller(Context context) {
        app = context.getApplicationContext();
    }

    /**
     * Creates a session, writes {@code apk} into it and commits it; the installer's status then arrives at the
     * {@code IntentSender} that {@code statusFor} gives for the session's id. Never throws: a failure while creating,
     * writing or committing is a {@link Commit} that was not committed, and a session already made is abandoned.
     *
     * @param stillWanted asked once, after the file is written and just before the commit: writing takes a moment, and
     *                    what made the install right when it began may no longer hold. False withdraws the attempt:
     *                    the session is abandoned and nothing is installed ({@link Commit#withdrawn})
     */
    public Commit install(File apk, IntFunction<IntentSender> statusFor, BooleanSupplier stillWanted) {
        PackageInstaller installer;
        int session;
        try {
            installer = app.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(app.getPackageName());
            params.setSize(apk.length());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }
            session = installer.createSession(params);
        } catch (IOException | RuntimeException refused) {
            return Commit.failed(NO_SESSION, "session not created");
        }
        String step = "file not written";
        PackageInstaller.Session open = null;
        try {
            open = installer.openSession(session);
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = open.openWrite(FILE_NAME, 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                open.fsync(out);
            }
            if (!stillWanted.getAsBoolean()) {
                abandon(session);
                return Commit.withdrawn(session);
            }
            step = "not committed";
            open.commit(statusFor.apply(session));
            return Commit.committed(session);
        } catch (IOException | RuntimeException failed) {
            abandon(session);
            return Commit.failed(session, step);
        } finally {
            close(open);
        }
    }

    /** Closes this process's handle on the session; the session itself goes on. */
    private static void close(PackageInstaller.Session open) {
        if (open == null) return;
        try {
            open.close();
        } catch (RuntimeException ignored) {
            // The handle only; a committed session is the installer's now.
        }
    }

    /** Abandons the session {@code session}, if it is still there. Never throws. */
    public void abandon(int session) {
        if (session == NO_SESSION) return;
        try {
            app.getPackageManager().getPackageInstaller().abandonSession(session);
        } catch (RuntimeException goneAlready) {
            // Finished, abandoned before, or never ours: nothing to abandon.
        }
    }

    /** How handing the file to the installer went. */
    public static final class Commit {
        private final int session;
        private final boolean committed;
        private final String failure;
        private final boolean withdrawn;

        private Commit(int session, boolean committed, String failure, boolean withdrawn) {
            this.session = session;
            this.committed = committed;
            this.failure = failure;
            this.withdrawn = withdrawn;
        }

        /** Committed: the installer's status follows. */
        public static Commit committed(int session) {
            return new Commit(session, true, null, false);
        }

        /** Not committed: an {@link UpdateRules.InstallerOutcome#FAILED}, with a few words for the log. */
        public static Commit failed(int session, String failure) {
            return new Commit(session, false, failure, false);
        }

        /** Not committed, and no failure: the caller no longer wanted it at the last look; the session is abandoned. */
        public static Commit withdrawn(int session) {
            return new Commit(session, false, null, true);
        }

        /** True when the attempt was withdrawn at the last look before the commit. */
        public boolean withdrawn() {
            return withdrawn;
        }

        public boolean committed() {
            return committed;
        }

        /** The session's id, or {@link #NO_SESSION}. */
        public int session() {
            return session;
        }

        /** Why it was not committed, in a few plain words; null when committed. */
        public String failure() {
            return failure;
        }

        @Override
        public String toString() {
            return "Commit{" + session + (committed ? ", committed" : withdrawn ? ", withdrawn" : ", " + failure) + "}";
        }
    }
}

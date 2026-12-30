package com.ownyourtv.launcher;

import com.gathin.tvhome.R;
import com.ownyourtv.update.Updater;

/**
 * What the "Software update" row of Launcher settings says and what a press on it does, as plain logic so it runs in
 * JVM tests; {@link UpdateRow} is its Android half. Idle, the row names the installed version. A press asks for the
 * viewer's run in the update process ({@link HomeUpdate#updateNow}), which asks the platform at once and installs a
 * newer version on the spot; the row then says how that check ended.
 *
 * <ul>
 *   <li><b>A press</b> ({@link #pressed}) starts a check from every state but {@link State#CHECKING}: while one is
 *       under way a press does nothing, so no second run is asked for.</li>
 *   <li><b>Word of the run's end</b> ({@link #runEnded}): "up to date" only on the server's word; a failure is "could
 *       not check"; every other word puts the version back, since a newer version was found and what comes next is
 *       Android's to show (its own confirmation, or the launcher starting again as the new version). A run refused
 *       because another run is under way is no end: that other run is one of the launcher's own (at the TV's start,
 *       daily, or for a waiting file), which takes a moment and tells no one how it ended, so the row stays checking
 *       and the viewer's run is asked for again {@link #ASK_AGAIN_MS} later, for as long as the wait lasts. (A second
 *       press while the viewer's own run is pending or under way starts no second run at all:
 *       {@link UpdateJob#scheduleViewer}.)</li>
 *   <li><b>No word</b> for {@link #WAIT_MS} ({@link #noWord}): "could not check".</li>
 *   <li><b>The page shown again</b> ({@link #pageShown}): the version again, unless a check is under way.</li>
 * </ul>
 *
 * Not thread-safe: the main thread only.
 */
final class UpdateRowRules {
    /** How long the row waits for word of the viewer's run before it says the check failed. */
    static final long WAIT_MS = 60_000;
    /** How long after a refused run the viewer's run is asked for again, while the row still waits. */
    static final long ASK_AGAIN_MS = 3_000;

    /** What the row says. */
    enum State {
        /** Idle: the installed version. */
        VERSION,
        /** A press asked for the viewer's run, and no word of its end has come yet. */
        CHECKING,
        /** The server answered and offers nothing newer: up to date, with the installed version. */
        UP_TO_DATE,
        /** The check failed, or no word of it came: try again later. */
        FAILED
    }

    private State state = State.VERSION;

    /**
     * Whether the row is on the page at all: only in a build with an updater, and only while Android states the
     * installed version, which is what the row is there to name.
     *
     * @param updater     the build has an updater ({@link HomeUpdate#enabled})
     * @param versionName the installed version's name as Android states it now, or null when it does not
     */
    static boolean shown(boolean updater, String versionName) {
        return updater && versionName != null && !versionName.isEmpty();
    }

    /** What the row says now. The row listens for word of the run, and counts its wait, exactly while CHECKING. */
    State state() {
        return state;
    }

    /**
     * The row's text now, as its string. Each is formatted with the installed version's name and its code, in that
     * order: the two that name the version take them, the other two take nothing.
     */
    int text() {
        switch (state) {
            case CHECKING:
                return R.string.oytv_update_row_checking;
            case UP_TO_DATE:
                return R.string.oytv_update_row_up_to_date;
            case FAILED:
                return R.string.oytv_update_row_failed;
            case VERSION:
            default:
                return R.string.oytv_update_row_version;
        }
    }

    /**
     * A press on the row.
     *
     * @return true when the viewer's run is to be asked for now; false while a check is under way
     */
    boolean pressed() {
        if (state == State.CHECKING) return false;
        state = State.CHECKING;
        return true;
    }

    /**
     * Word from the update process that the viewer's run ended. Counts only while a check is under way.
     *
     * @param endOrNull how the run ended; null when the word came after the installer's status, with Android's own
     *                  confirmation on screen or the install gone through
     * @return true when the run was refused because another is under way: the row stays checking, and the viewer's
     *         run is to be asked for again {@link #ASK_AGAIN_MS} from now; false in every other case
     */
    boolean runEnded(Updater.End endOrNull) {
        if (state != State.CHECKING) return false;
        state = after(endOrNull);
        return state == State.CHECKING;
    }

    /**
     * Whether the word says that the install starts now: the row's page then closes and Home shows, so the new
     * version comes back as Home and not as whatever app was used last.
     */
    static boolean installStarts(Updater.End endOrNull) {
        return endOrNull == Updater.End.INSTALL_STARTED;
    }

    /** {@link #WAIT_MS} passed with no word of the run. Counts only while a check is under way. */
    void noWord() {
        if (state == State.CHECKING) state = State.FAILED;
    }

    /**
     * The page is shown, the first time or again: what an earlier check said is no longer news, so the row names the
     * version, which its Android half reads anew. A check under way stays one.
     */
    void pageShown() {
        if (state != State.CHECKING) state = State.VERSION;
    }

    /** What the row says once the run that was asked for ended as {@code endOrNull}. */
    private static State after(Updater.End endOrNull) {
        if (endOrNull == null) return State.VERSION;
        switch (endOrNull) {
            case UP_TO_DATE:
                return State.UP_TO_DATE;
            case NOTHING_MORE:
                return State.FAILED;
            case REFUSED:
                return State.CHECKING;
            case WAITS_FOR_VIEWER:
            case INSTALL_STARTED:
            case AGAIN_IN_AN_HOUR:
            default:
                return State.VERSION;
        }
    }
}

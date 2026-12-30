package com.ownyourtv.launcher;

/**
 * The rule that notices the viewer's "Cancel" on the TV's "Allow USB debugging?" (the TV tells the app nothing), for
 * one connection attempt of {@link HomeSetup}, on a clock it is given: pure logic, so it runs in JVM tests. It is fed
 * the dialog's window focus; {@link HomeSetup} asks it when the attempt may start ({@link #started()}), when to look
 * again ({@link #deadline()}) and whether to give the attempt up ({@link #givesUp}).
 *
 * <p>A connection starts only once the dialog has the window focus; the rules count from then.
 * <ul>
 *   <li>{@link Mode#ASK} (the first connection, and one made with the remembered key): the TV's question takes the
 *       focus; once it is back, {@link #SILENCE_MS} without an answer gives the attempt up. With no focus loss at all,
 *       {@link #NO_QUESTION_MS} does. (Proved on the box on 6 and 7 Dec 2026.)</li>
 *   <li>{@link Mode#PROVE} (the second connection, which proves the key remembered): it starts when the focus is back
 *       after the first one, and waits at most {@link #FOCUS_BACK_MS} for that; from then on any focus loss (the TV
 *       asked again) gives it up at once, and so does {@link #NO_QUESTION_MS} without an answer.</li>
 *   <li>{@link Mode#QUIET} (a connection to switch debugging off, made only if the TV does not ask): as PROVE once
 *       started, with no limit on the wait for the focus.</li>
 * </ul>
 * The dialog going out of sight gives a started attempt up ({@link #outOfSight}). An answer that comes when the attempt
 * is to be given up is late, and ignored ({@link #answered}). Not thread-safe: the main thread only.
 */
final class AllowWatch {
    /** Focus back from the TV's question, then this long with no answer: Cancel (or no answer). */
    static final long SILENCE_MS = 3_000;
    /** No focus loss and no answer for this long: the attempt is given up. */
    static final long NO_QUESTION_MS = 10_000;
    /** How long the second connection waits for the focus to come back. */
    static final long FOCUS_BACK_MS = 3_000;
    /** No deadline. */
    static final long NEVER = Long.MAX_VALUE;

    enum Mode {
        ASK,
        PROVE,
        QUIET
    }

    private final Mode mode;
    private final long created;
    private long startedAt = -1;
    private long lostAt = -1;
    private long backAt = -1;
    private boolean outOfSight;
    private boolean done;

    /**
     * @param focused whether the dialog has the window focus now
     * @param now     the clock now, in milliseconds
     */
    AllowWatch(Mode mode, boolean focused, long now) {
        this.mode = mode;
        this.created = now;
        if (focused) startedAt = now;
    }

    Mode mode() {
        return mode;
    }

    /** True once the attempt may run: the dialog had the window focus. */
    boolean started() {
        return startedAt >= 0;
    }

    /** The dialog's window gained or lost the focus. */
    void focus(boolean has, long now) {
        if (done) return;
        if (startedAt < 0) {
            if (has) startedAt = now;
            return;
        }
        if (!has) {
            if (lostAt < 0 || backAt >= 0) lostAt = now;
            backAt = -1;
        } else if (lostAt >= 0 && backAt < 0) {
            backAt = now;
        }
    }

    /** The dialog went out of sight (stopped or destroyed): a started attempt is given up. */
    void outOfSight() {
        if (started()) outOfSight = true;
    }

    /** When to look again: the attempt is given up at this time if nothing comes before; {@link #NEVER} for none. */
    long deadline() {
        if (done) return NEVER;
        if (outOfSight) return startedAt;
        if (startedAt < 0) return mode == Mode.PROVE ? created + FOCUS_BACK_MS : NEVER;
        if (mode == Mode.ASK) {
            if (lostAt < 0) return startedAt + NO_QUESTION_MS;
            return backAt >= 0 ? backAt + SILENCE_MS : NEVER;
        }
        return lostAt >= 0 ? lostAt : startedAt + NO_QUESTION_MS;
    }

    /** Whether the attempt is to be given up at {@code now}. */
    boolean givesUp(long now) {
        return !done && now >= deadline();
    }

    /**
     * The attempt's answer came at {@code now}: true when it counts, false when it is late (the attempt is to be given
     * up). Either way the watch is done.
     */
    boolean answered(long now) {
        if (done) return false;
        boolean inTime = !givesUp(now);
        done = true;
        return inTime;
    }

    /** The attempt ended another way (given up, cancelled): the watch is done. */
    void end() {
        done = true;
    }
}

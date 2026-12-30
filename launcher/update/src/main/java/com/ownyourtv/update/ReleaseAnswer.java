package com.ownyourtv.update;

/**
 * What the release call (the ad server contract, section 8.1) gave: nothing for this TV, an offer, or a
 * failure. {@link UpdateRules} turns it into the run's next step.
 */
public final class ReleaseAnswer {
    public enum Kind {
        /** {@code 204}: the server has no release for this TV. */
        NOTHING,
        /** {@code 200} with a valid body: {@link #release()} holds the offer. */
        OFFER,
        /**
         * Anything else: no updater, no answer, any other status ({@code 400}, {@code 429} and {@code 5xx} included), a
         * redirect, a body over 16 KB, or one that is not a valid release.
         */
        FAILED
    }

    private static final ReleaseAnswer NOTHING = new ReleaseAnswer(Kind.NOTHING, null);
    private static final ReleaseAnswer FAILED = new ReleaseAnswer(Kind.FAILED, null);

    private final Kind kind;
    private final Release release;

    private ReleaseAnswer(Kind kind, Release release) {
        this.kind = kind;
        this.release = release;
    }

    public static ReleaseAnswer nothing() {
        return NOTHING;
    }

    public static ReleaseAnswer failed() {
        return FAILED;
    }

    public static ReleaseAnswer offer(Release release) {
        if (release == null) throw new IllegalArgumentException("an offer has a release");
        return new ReleaseAnswer(Kind.OFFER, release);
    }

    public Kind kind() {
        return kind;
    }

    /** The release of an OFFER; null for the other kinds. */
    public Release release() {
        return release;
    }

    @Override
    public String toString() {
        return "ReleaseAnswer{" + kind + (release == null ? "" : ", " + release.code()) + "}";
    }
}

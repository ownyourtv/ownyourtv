package com.ownyourtv.update;

/**
 * What the host tells the module: the platform's address and the network timeouts (the ad server contract,
 * section 8). The module reads no host resources or settings of its own. An empty platform address means there is no
 * updater: every call fails without a request, the file's download included.
 */
public final class UpdateConfig {
    /** Connect and read timeouts of the two calls (8.1, 8.2), and the file's connect timeout, in milliseconds. */
    public static final int DEFAULT_TIMEOUT_MS = 6000;
    /** How long the file's download waits for data before it gives up, in milliseconds (8.1: 30 seconds). */
    public static final int DEFAULT_FILE_STALL_MS = 30_000;
    /** No body of the two calls is read beyond this (8.1: 16 KB). */
    public static final int MAX_BODY_BYTES = 16 * 1024;
    /**
     * What every request of this module says of its sender, in place of Android's own {@code User-Agent}, which names
     * the TV's model and firmware build.
     */
    public static final String USER_AGENT = "OwnYourTV";
    /** The largest file downloaded (8.1: 32 MB); one byte more is an error. */
    public static final long MAX_FILE_BYTES = 32L * 1024 * 1024;

    private final String platform;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final int fileStallMs;

    /**
     * @param platform         the platform's base URL, http or https, such as {@code https://platform.example.com}; the
     *                         release call goes to {@code {platform}/client/release}, the usage call to
     *                         {@code {platform}/client/usage}. Trailing slashes are dropped. Null or blank means no
     *                         updater
     * @param connectTimeoutMs bound on connecting, for the calls and for the file, in milliseconds, at least 1
     * @param readTimeoutMs    bound on each read of a call, in milliseconds, at least 1
     * @param fileStallMs      bound on each read of the file (no data for this long ends the download), at least 1
     */
    public UpdateConfig(String platform, int connectTimeoutMs, int readTimeoutMs, int fileStallMs) {
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0 || fileStallMs <= 0) {
            // 0 means "wait forever" to HttpURLConnection; a stalled server must never hold a call open.
            throw new IllegalArgumentException("timeouts must be positive");
        }
        String base = platform == null ? "" : platform.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        this.platform = base;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.fileStallMs = fileStallMs;
    }

    /** The given platform with the contract's timeouts. */
    public static UpdateConfig of(String platform) {
        return new UpdateConfig(platform, DEFAULT_TIMEOUT_MS, DEFAULT_TIMEOUT_MS, DEFAULT_FILE_STALL_MS);
    }

    /** The platform's base URL, trimmed and without a trailing slash; empty when there is no updater. */
    public String platform() {
        return platform;
    }

    /** False when the platform address is empty. */
    public boolean enabled() {
        return !platform.isEmpty();
    }

    public int connectTimeoutMs() {
        return connectTimeoutMs;
    }

    public int readTimeoutMs() {
        return readTimeoutMs;
    }

    public int fileStallMs() {
        return fileStallMs;
    }
}

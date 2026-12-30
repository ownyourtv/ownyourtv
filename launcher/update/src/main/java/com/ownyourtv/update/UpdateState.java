package com.ownyourtv.update;

/**
 * What {@code state.json} says (the ad server contract, section 8): which release the downloaded file on
 * disk was verified as, and the version that waits for the viewer's "Update now". Immutable; {@link UpdateStore}
 * reads and writes it.
 */
public final class UpdateState {
    /** A version code that is not there: no file, or no version waiting. Version codes start at 1. */
    public static final long NONE = 0;
    public static final UpdateState EMPTY = new UpdateState(NONE, null, NONE);

    private final long fileCode;
    private final String fileSha256;
    private final long waitingCode;

    UpdateState(long fileCode, String fileSha256, long waitingCode) {
        boolean file = fileCode != NONE && fileSha256 != null;
        this.fileCode = file ? fileCode : NONE;
        this.fileSha256 = file ? fileSha256 : null;
        this.waitingCode = waitingCode;
    }

    /** The version code the file on disk was verified as; {@link #NONE} when there is no such file. */
    public long fileCode() {
        return fileCode;
    }

    /** The SHA-256 the file on disk was verified with; null when there is no such file. */
    public String fileSha256() {
        return fileSha256;
    }

    /** The version waiting for the viewer ("waiting for the viewer" note); {@link #NONE} when none is. */
    public long waitingCode() {
        return waitingCode;
    }

    /** True when the file on disk was verified as exactly {@code release}: the same code and the same SHA-256. */
    public boolean holds(Release release) {
        return fileCode != NONE && fileCode == release.code() && release.sha256().equals(fileSha256);
    }

    UpdateState withFile(Release release) {
        return new UpdateState(release.code(), release.sha256(), waitingCode);
    }

    UpdateState withoutFile() {
        return new UpdateState(NONE, null, waitingCode);
    }

    UpdateState waitingFor(long code) {
        return new UpdateState(fileCode, fileSha256, code);
    }

    UpdateState notWaiting() {
        return new UpdateState(fileCode, fileSha256, NONE);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof UpdateState)) return false;
        UpdateState o = (UpdateState) other;
        return fileCode == o.fileCode && waitingCode == o.waitingCode
                && (fileSha256 == null ? o.fileSha256 == null : fileSha256.equals(o.fileSha256));
    }

    @Override
    public int hashCode() {
        return Long.hashCode(fileCode) * 31 + Long.hashCode(waitingCode);
    }

    @Override
    public String toString() {
        return "UpdateState{file " + fileCode + ", waiting " + waitingCode + "}";
    }
}

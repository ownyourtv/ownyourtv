package com.ownyourtv.update;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/**
 * The file {@code usage.json}, in the updater's folder beside {@code state.json}: how this TV was last counted (the ad
 * server contract, section 8.2), as {@link UsageState} describes it. Written whole each time, as {@link UpdateStore}
 * writes its own.
 *
 * <b>One writer: the update process</b>, through {@link Usage}, one report at a time; the launcher's main process only
 * reads, through {@link #view(File)}. A missing or unreadable file reads as {@link UsageState#NEVER_COUNTED}. Free of
 * Android.
 */
public final class UsageStore {
    static final String USAGE = "usage.json";
    static final String CHECKED = "checked";
    static final String USED = "used";
    static final String USED_ENDS = "used_ends";
    static final String WAITS = "waits";
    static final String REPORT = "report";

    private final File dir;

    /** @param dir the updater's folder; created on the first write */
    UsageStore(File dir) {
        this.dir = dir;
    }

    /** The read-only view of {@code dir} for the launcher's main process. */
    public static View view(File dir) {
        return new View(dir);
    }

    /** What {@code usage.json} says, never throwing: NEVER_COUNTED when it, or a field in it, is not as written. */
    UsageState read() {
        return read(dir);
    }

    /**
     * Writes {@code state} as the whole new {@code usage.json}.
     *
     * @throws IOException when it could not be written; the file is as it was before the call
     */
    void write(UsageState state) throws IOException {
        JSONObject json = new JSONObject();
        try {
            json.put(CHECKED, state.checkedDay()).put(USED, state.usedDay()).put(USED_ENDS, state.usedDayEndsMs())
                    .put(WAITS, state.useWaits());
            if (state.reportId() != null) json.put(REPORT, state.reportId());
        } catch (JSONException cannotHappen) {
            throw new IOException("usage state not written");
        }
        UpdateStore.writeWhole(dir, USAGE, json);
    }

    private static UsageState read(File dir) {
        try {
            JSONObject json = UpdateStore.readWhole(dir, USAGE);
            if (json == null) return UsageState.NEVER_COUNTED;
            Long checked = Release.whole(json.opt(CHECKED), UsageState.NEVER, UsageRules.MAX_DAY);
            Long used = Release.whole(json.opt(USED), UsageState.NEVER, UsageRules.MAX_DAY);
            Long usedEnds = Release.whole(json.opt(USED_ENDS), 0, Long.MAX_VALUE);
            Object waits = json.opt(WAITS);
            Object report = json.opt(REPORT);
            if (checked == null || used == null || usedEnds == null || !(waits instanceof Boolean)
                    || (report != null && !UsageApi.isReportId(report))) {
                return UsageState.NEVER_COUNTED;
            }
            return new UsageState(checked.intValue(), used.intValue(), (Boolean) waits, usedEnds, (String) report);
        } catch (IOException | JSONException | RuntimeException unreadable) {
            return UsageState.NEVER_COUNTED;
        }
    }

    @Override
    public String toString() {
        return "UsageStore{" + dir + "}";
    }

    /** The launcher's main process's view of the file: it only reads. */
    public static final class View {
        private final File dir;

        View(File dir) {
            this.dir = dir;
        }

        /** As {@link UsageStore#read()}. Never throws. */
        public UsageState read() {
            return UsageStore.read(dir);
        }

        @Override
        public String toString() {
            return "UsageStore.View{" + dir + "}";
        }
    }
}

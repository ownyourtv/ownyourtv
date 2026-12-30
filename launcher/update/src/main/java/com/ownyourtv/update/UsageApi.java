package com.ownyourtv.update;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/**
 * The call that counts this TV (the ad server contract, section 8.2), over {@code HttpURLConnection}: a {@code POST} to
 * {@code /client/usage} at the platform, its body empty. Its query says which launcher asks, as the release call's
 * does, then {@code rd} (the day of the last counted check), {@code id} (this report's) and, only with a use to count,
 * {@code ud} (the day of the last counted one). Blocking: call it off the main thread. Thread-safe: it holds no state
 * but its config.
 *
 * <p>The rules are the release call's ({@link ReleaseApi}): the same timeouts, no redirect followed, no cache, no
 * {@code Authorization}, no cookie, and nothing in it that tells this TV from another; {@code id} names one report.
 * Only {@code 200} has its body read, and at most 16 KB of it; everything else is a failure. This class logs nothing.
 */
final class UsageApi {
    static final String PATH = "/client/usage";
    static final int REPORT_ID_LENGTH = 16;

    /** The {@code 200} answer: the report was counted, or needed no counting. */
    static final class Answer {
        private final int day;
        private final int endsSeconds;

        Answer(int day, int endsSeconds) {
            this.day = day;
            this.endsSeconds = endsSeconds;
        }

        /** The server's day number, 0 to 99,999. */
        int day() {
            return day;
        }

        /** How long that day still lasts, 1 to 86,400 seconds. */
        int endsSeconds() {
            return endsSeconds;
        }
    }

    private final UpdateConfig config;

    UsageApi(UpdateConfig config) {
        this.config = config;
    }

    /**
     * Sends one report.
     *
     * @param app           the launcher's application id, as Android knows it
     * @param installedCode the installed version code, at least 1
     * @param sdk           the Android API level ({@code Build.VERSION.SDK_INT}), at least 1
     * @param report        what the rules send
     * @return the server's answer, or null for a failure (also without a request, when there is no updater or an
     * argument is not as described)
     */
    Answer send(String app, long installedCode, int sdk, UsageRules.Report report) {
        if (!config.enabled()) return null;
        String path = path(app, installedCode, sdk, report);
        if (path == null) return null;
        HttpURLConnection c = null;
        try {
            c = ReleaseApi.open(config, "POST", path);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
            c.getOutputStream().close();
            int status = c.getResponseCode();
            if (status != 200 || c.getContentLengthLong() > UpdateConfig.MAX_BODY_BYTES) return null;
            try (InputStream in = c.getInputStream()) {
                return answer(status, ReleaseApi.readAtMost(in, UpdateConfig.MAX_BODY_BYTES));
            }
        } catch (IOException | RuntimeException failure) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The path and query of the call; null when an argument is not as described. */
    static String path(String app, long installedCode, int sdk, UsageRules.Report report) {
        String asker = ReleaseApi.asker(app, installedCode, sdk);
        if (asker == null || !isReportId(report.id())) return null;
        return PATH + asker + "&rd=" + report.checkedDay() + "&id=" + report.id()
                + (report.usedDay() == null ? "" : "&ud=" + report.usedDay());
    }

    /**
     * What a status and its body mean: an Answer for {@code 200} with both numbers within their limits; everything
     * else, and a null body (over 16 KB), is a failure, null.
     */
    static Answer answer(int status, String body) {
        if (status != 200 || body == null) return null;
        try {
            JSONObject json = new JSONObject(body);
            Long day = Release.whole(json.opt("day"), 0, UsageRules.MAX_DAY);
            Long ends = Release.whole(json.opt("ends"), 1, UsageRules.MAX_ENDS_SECONDS);
            return day == null || ends == null ? null : new Answer(day.intValue(), ends.intValue());
        } catch (JSONException | RuntimeException malformed) {
            return null;
        }
    }

    /** Whether {@code value} is a report's id: exactly 16 hexadecimal digits in lower case. */
    static boolean isReportId(Object value) {
        return Release.isHex(value, REPORT_ID_LENGTH);
    }

    @Override
    public String toString() {
        return "UsageApi{" + config.platform() + "}";
    }
}

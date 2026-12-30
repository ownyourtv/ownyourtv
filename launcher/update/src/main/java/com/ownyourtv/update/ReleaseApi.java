package com.ownyourtv.update;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** The one call of the launcher's updates (the ad server contract, section 8.1), over {@code HttpURLConnection}:
 * {@code GET {platform}/client/release?app=<application id>&code=<installed version code>&sdk=<API level>}. Blocking:
 * call it off the main thread. Thread-safe: it holds no state but its config.
 *
 * <p>The request itself names the application id, the version code and the TV's Android API level, and nothing else about
 * the TV or the viewer: no {@code Authorization}, no cookie (the host installs no cookie handler). {@link #open} sets the
 * {@code User-Agent} to {@link UpdateConfig#USER_AGENT}; Android's own would name the TV's model and its firmware build.
 * {@code Accept: application/json}, the config's timeouts, no redirect followed, no cache. Only {@code 200} has its body
 * read, and at most 16 KB of it; {@code 204} is "nothing for this TV"; everything else is a failure. This class logs
 * nothing.
 */
public final class ReleaseApi {
    static final String PATH = "/client/release";

    private final UpdateConfig config;

    public ReleaseApi(UpdateConfig config) {
        this.config = config;
    }

    /**
     * Asks which release is for this TV.
     *
     * @param app           the launcher's application id, as Android knows it
     * @param installedCode the installed version code, at least 1
     * @param sdk           the Android API level ({@code Build.VERSION.SDK_INT}), at least 1
     * @return NOTHING ({@code 204}), OFFER with a checked release ({@code 200}), or FAILED (also without a request,
     * when there is no updater or an argument is not as described)
     */
    public ReleaseAnswer ask(String app, long installedCode, int sdk) {
        if (!config.enabled()) return ReleaseAnswer.failed();
        String path = path(app, installedCode, sdk);
        if (path == null) return ReleaseAnswer.failed();
        HttpURLConnection c = null;
        try {
            c = open(config, "GET", path);
            int status = c.getResponseCode();
            if (status != 200) return answer(status, null);
            if (c.getContentLengthLong() > UpdateConfig.MAX_BODY_BYTES) return ReleaseAnswer.failed();
            try (InputStream in = c.getInputStream()) {
                return answer(status, readAtMost(in, UpdateConfig.MAX_BODY_BYTES));
            }
        } catch (IOException | RuntimeException failure) {
            return ReleaseAnswer.failed();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * The path and query of the call; null when an argument is not as described (an empty application id, a code or
     * level below 1). The application id is URL-encoded.
     */
    static String path(String app, long installedCode, int sdk) {
        String asker = asker(app, installedCode, sdk);
        return asker == null ? null : PATH + asker;
    }

    /** The query's part that says which launcher asks, for {@link #path} and for {@link UsageApi}. */
    static String asker(String app, long installedCode, int sdk) {
        if (app == null || app.isEmpty() || installedCode < 1 || sdk < 1) return null;
        try {
            return "?app=" + URLEncoder.encode(app, "UTF-8") + "&code=" + installedCode + "&sdk=" + sdk;
        } catch (UnsupportedEncodingException cannotHappen) {
            return null;
        }
    }

    /**
     * What a status and its body mean: {@code 204} is NOTHING whatever its body; {@code 200} is an OFFER when the body
     * is a JSON object that {@link Release#read} accepts; everything else, and a null body (not read, or over 16 KB), is
     * FAILED.
     */
    static ReleaseAnswer answer(int status, String body) {
        if (status == 204) return ReleaseAnswer.nothing();
        if (status != 200 || body == null) return ReleaseAnswer.failed();
        try {
            Release release = Release.read(new JSONObject(body));
            return release == null ? ReleaseAnswer.failed() : ReleaseAnswer.offer(release);
        } catch (JSONException | RuntimeException malformed) {
            return ReleaseAnswer.failed();
        }
    }

    /** A request to {@code path} at the config's platform, with the rules of every call there; not connected yet. */
    static HttpURLConnection open(UpdateConfig config, String method, String path) throws IOException {
        URL target = new URL(config.platform() + path);
        String scheme = target.getProtocol();
        if (!"http".equals(scheme) && !"https".equals(scheme)) throw new IOException("not http or https");
        HttpURLConnection c = (HttpURLConnection) target.openConnection();
        c.setConnectTimeout(config.connectTimeoutMs());
        c.setReadTimeout(config.readTimeoutMs());
        // A redirect is a failure: the TV follows none.
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", UpdateConfig.USER_AGENT);
        return c;
    }

    /** The body as UTF-8, or null when it is longer than {@code max} bytes (reading stops there). */
    static String readAtMost(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        for (int n; (n = in.read(buf, 0, Math.min(buf.length, max + 1 - total))) > 0; ) {
            total += n;
            if (total > max) return null;
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    @Override
    public String toString() {
        return "ReleaseApi{" + config.platform() + "}";
    }
}

package com.ownyourtv.update;

import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * The release the platform offers this TV (the ad server contract, section 8.1, the {@code 200}
 * answer), as checked values: the offered version code, where its file is, and the file's SHA-256.
 */
public final class Release {
    static final long MIN_CODE = 1;
    static final long MAX_CODE = 2_100_000_000L;
    static final int MAX_URL = 2048;
    static final int SHA256_LENGTH = 64;
    private static final String HEX = "0123456789abcdef";

    private final long code;
    private final String url;
    private final String sha256;

    Release(long code, String url, String sha256) {
        this.code = code;
        this.url = url;
        this.sha256 = sha256;
    }

    /** The offered version code, 1 to 2,100,000,000. */
    public long code() {
        return code;
    }

    /** Where the APK file is: an absolute http or https address of at most 2,048 characters, maybe on another host. */
    public String url() {
        return url;
    }

    /** The file's SHA-256: 64 hexadecimal digits in lower case. */
    public String sha256() {
        return sha256;
    }

    /**
     * Reads an 8.1 {@code 200} body; null when a known field is missing, of the wrong type or outside its limit.
     * Unknown fields are ignored.
     */
    static Release read(JSONObject json) {
        Long code = code(json.opt("code"));
        String url = url(json.opt("url"));
        String sha256 = sha256(json.opt("sha256"));
        return code == null || url == null || sha256 == null ? null : new Release(code, url, sha256);
    }

    /** A version code: a whole JSON number from 1 to 2,100,000,000; a number with a fraction part is not one. */
    static Long code(Object value) {
        return whole(value, MIN_CODE, MAX_CODE);
    }

    /** A whole JSON number from {@code lowest} to {@code highest}, or null; one with a fraction part is not one. */
    static Long whole(Object value, long lowest, long highest) {
        if (!(value instanceof Integer) && !(value instanceof Long)) return null;
        long n = ((Number) value).longValue();
        return n >= lowest && n <= highest ? n : null;
    }

    /** Exactly 64 hexadecimal digits in lower case; upper case is not accepted. */
    static String sha256(Object value) {
        return isHex(value, SHA256_LENGTH) ? (String) value : null;
    }

    /** Whether {@code value} is a text of exactly {@code length} hexadecimal digits in lower case. */
    static boolean isHex(Object value, int length) {
        if (!(value instanceof String) || ((String) value).length() != length) return false;
        for (int i = 0; i < length; i++) {
            if (HEX.indexOf(((String) value).charAt(i)) < 0) return false;
        }
        return true;
    }

    /**
     * An absolute {@code http} or {@code https} address of at most 2,048 characters: printable ASCII without spaces (an
     * address is ASCII; anything else must arrive percent-encoded), a valid URI with a host name and no user info
     * ({@code user:pass@}): the download sends no credential (8.1).
     */
    static String url(Object value) {
        if (!(value instanceof String)) return null;
        String text = (String) value;
        if (text.isEmpty() || text.length() > MAX_URL) return null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x21 || c > 0x7E) return null;
        }
        try {
            URI uri = new URI(text);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getHost().isEmpty()) return null;
            if (uri.getRawUserInfo() != null) return null;
            scheme = scheme.toLowerCase(Locale.ROOT);
            return "http".equals(scheme) || "https".equals(scheme) ? text : null;
        } catch (URISyntaxException notAnAddress) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "Release{" + code + "}";
    }
}

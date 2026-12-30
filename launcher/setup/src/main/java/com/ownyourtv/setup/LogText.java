package com.ownyourtv.setup;

/**
 * What of an error message may go into the log: no file path (a key or record failure names the app's private
 * files), no connect banner the library may quote ({@code device::ro.product.name=...}), one line, at most
 * {@value #MAX} characters. Pure.
 */
final class LogText {
    static final int MAX = 160;

    private LogText() {
    }

    /** {@code message} made safe for the log; "no message" when there is none. */
    static String safe(String message) {
        if (message == null || message.trim().isEmpty()) return "no message";
        String text = message
                .replaceAll("device::\\S*", "device::(banner)")
                // An absolute path, Unix or Windows: from its first separator to the next space, colon or bracket.
                .replaceAll("(?:[A-Za-z]:)?[/\\\\][^\\s:()\\[\\]]*[/\\\\][^\\s:()\\[\\]]*", "(path)")
                .replaceAll("\\s+", " ")
                .trim();
        return text.length() > MAX ? text.substring(0, MAX) + "..." : text;
    }

    /** The message of {@code error}, made safe. */
    static String of(Throwable error) {
        return safe(error == null ? null : error.getMessage());
    }
}

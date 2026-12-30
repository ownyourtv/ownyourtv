package com.ownyourtv.update;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Downloads an offered release's file (the ad server contract, section 8.1) and keeps it only when it is
 * the stated one. Blocking: call it off the main thread, from the update process (the store's one writer).
 *
 * <p>The file is written to the store's {@code .part} name while its bytes are counted and hashed; it gets the final
 * name only when its SHA-256 equals {@link Release#sha256()}. On every other end the {@code .part} file is deleted, so
 * after a call the final file is either the stated one or absent. The download follows no redirect, sends no
 * credential and no cookie, stops at {@link UpdateConfig#MAX_FILE_BYTES} (one byte more is an error, and a stated
 * length above it is refused before reading) and when no data arrived for {@link UpdateConfig#fileStallMs()}. Whether
 * the file's own version code is the offered one is checked after this, by the caller ({@link UpdateRules}). Recording
 * the file in {@code state.json} is the caller's too. This class logs nothing.
 */
public final class ApkDownload {
    /** How a download ended. Only VERIFIED leaves a file; the others are failures, named for the log. */
    public enum Result {
        /** The final file is there and its SHA-256 is the stated one. */
        VERIFIED,
        /** No updater, no answer, a status other than {@code 200} (a redirect included), a cut or stalled transfer. */
        FAILED,
        /** The stated length or the bytes received went over the cap. */
        TOO_LARGE,
        /** The whole file arrived and its SHA-256 is not the stated one. */
        WRONG_HASH
    }

    private final UpdateConfig config;

    public ApkDownload(UpdateConfig config) {
        this.config = config;
    }

    /**
     * Downloads {@code release}'s file into {@code store}. Whatever file was there before is deleted first, also when
     * the download then fails.
     *
     * @return VERIFIED when {@link UpdateStore#apk()} is now the stated file; otherwise why not, with no file left
     */
    public Result fetch(Release release, UpdateStore store) {
        File part = store.part();
        File apk = store.apk();
        discard(part, apk);
        if (!config.enabled()) return Result.FAILED;
        HttpURLConnection c = null;
        try {
            URL target = new URL(release.url());
            String scheme = target.getProtocol();
            if (!"http".equals(scheme) && !"https".equals(scheme)) return Result.FAILED;
            c = (HttpURLConnection) target.openConnection();
            c.setConnectTimeout(config.connectTimeoutMs());
            // Bounds each read: no data for this long ends the download.
            c.setReadTimeout(config.fileStallMs());
            // A redirect is a failure: the server names the final address itself.
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            // The bytes as stored, so that a stated length is the file's own and can be refused before reading.
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("User-Agent", UpdateConfig.USER_AGENT);
            if (c.getResponseCode() != 200) return Result.FAILED;
            try (InputStream in = c.getInputStream()) {
                return store(in, c.getContentLengthLong(), UpdateConfig.MAX_FILE_BYTES, release.sha256(), part, apk);
            }
        } catch (IOException | RuntimeException failure) {
            discard(part, apk);
            return Result.FAILED;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * The download's core, apart from the network: copies {@code in} to {@code part}, counting the bytes against
     * {@code maxBytes} and hashing them as they are read, syncs it, and renames it to {@code apk} only when the hash
     * is {@code sha256}. Any file under either name is deleted first. On every end but VERIFIED, {@code part} is
     * deleted and {@code apk} is absent. {@code in} is the caller's to close.
     *
     * @param statedLength the length the server stated, or a negative number for none; above {@code maxBytes} it is
     *                     refused before anything is read
     * @param maxBytes     the most bytes accepted; one byte more is TOO_LARGE
     * @param sha256       the stated SHA-256, 64 lower-case hexadecimal digits
     */
    static Result store(InputStream in, long statedLength, long maxBytes, String sha256, File part, File apk) {
        discard(part, apk);
        if (statedLength > maxBytes) return Result.TOO_LARGE;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            File dir = part.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return Result.FAILED;
            long total = 0;
            try (FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > maxBytes) break;
                    digest.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
                if (total <= maxBytes) out.getFD().sync();
            }
            if (total > maxBytes) {
                discard(part, apk);
                return Result.TOO_LARGE;
            }
            if (!hex(digest.digest()).equals(sha256)) {
                discard(part, apk);
                return Result.WRONG_HASH;
            }
            Files.move(part.toPath(), apk.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            return Result.VERIFIED;
        } catch (IOException | NoSuchAlgorithmException | RuntimeException failure) {
            discard(part, apk);
            return Result.FAILED;
        }
    }

    /** The bytes as lower-case hexadecimal digits. */
    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }

    private static void discard(File part, File apk) {
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        //noinspection ResultOfMethodCallIgnored
        apk.delete();
    }

    @Override
    public String toString() {
        return "ApkDownload{" + config.platform() + "}";
    }
}

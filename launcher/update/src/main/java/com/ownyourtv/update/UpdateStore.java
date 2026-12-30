package com.ownyourtv.update;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * The update module's files, in one folder the host gives (the launcher passes
 * {@code getNoBackupFilesDir()/oytv-update}, so they are not in a backup):
 *
 * <ul>
 *   <li>{@code update.apk}, the downloaded file, once its SHA-256 was the stated one; while it arrives it is
 *       {@code update.apk.part} ({@link ApkDownload}).</li>
 *   <li>{@code state.json}: which release {@code update.apk} was verified as (its code and SHA-256), and the version
 *       code waiting for the viewer, if any (the ad server contract, section 8.1, "When it is
 *       installed"). Written whole each time: temporary file, sync, rename.</li>
 * </ul>
 *
 * A third file in the folder, {@code usage.json}, is {@link UsageStore}'s.
 *
 * <b>One writer: the update process</b>, from one thread at a time; the launcher's main process only reads, through
 * {@link #view(File)}. Every read goes to the disk, so a passing read error heals by itself, and a missing or
 * unreadable {@code state.json} reads as {@link UpdateState#EMPTY}. Free of Android.
 */
public final class UpdateStore {
    static final String APK = "update.apk";
    static final String PART = "update.apk.part";
    static final String STATE = "state.json";
    static final String TEMP_SUFFIX = ".tmp";
    static final String FILE = "file";
    static final String CODE = "code";
    static final String SHA256 = "sha256";
    static final String WAITING = "waiting";
    /** No state file of ours is this large; a larger one is unreadable. */
    private static final int MAX_STATE_BYTES = 4096;

    private final File dir;

    /** @param dir the store's own folder; created on the first write */
    public UpdateStore(File dir) {
        this.dir = dir;
    }

    /** The read-only view of {@code dir} for the launcher's main process. */
    public static View view(File dir) {
        return new View(dir);
    }

    /** The downloaded file, verified; {@link #read()} says as which release. */
    public File apk() {
        return new File(dir, APK);
    }

    /** The file while it arrives. */
    public File part() {
        return new File(dir, PART);
    }

    /**
     * What {@code state.json} says, never throwing: {@link UpdateState#EMPTY} when it is missing or unreadable, or
     * when a field in it is not as written. The file record counts only while {@code update.apk} is there.
     */
    public UpdateState read() {
        UpdateState state = readState(dir);
        return apk().isFile() ? state : state.withoutFile();
    }

    /**
     * Removes what an interrupted run left behind: a partial download and a temporary state file. Call it when a run
     * starts, before anything else.
     */
    public void removeLeftovers() {
        //noinspection ResultOfMethodCallIgnored
        part().delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, STATE + TEMP_SUFFIX).delete();
    }

    /**
     * Records that {@code update.apk} is {@code release}'s file (after {@link ApkDownload} verified it). The note is
     * kept.
     *
     * @throws IOException when it could not be written; the store is as it was before the call
     */
    public void recordFile(Release release) throws IOException {
        write(readState(dir).withFile(release));
    }

    /**
     * Deletes the downloaded file, partial or whole, and its record; the note is kept. The record goes first: an
     * interruption leaves at most a file without a record, which is never used and goes with the next download.
     *
     * @throws IOException when the record could not be written or a file is still there
     */
    public void deleteFile() throws IOException {
        UpdateState state = readState(dir);
        if (state.fileCode() != UpdateState.NONE) write(state.withoutFile());
        Files.deleteIfExists(part().toPath());
        Files.deleteIfExists(apk().toPath());
    }

    /**
     * Notes {@code code} as waiting for the viewer, replacing an earlier note.
     *
     * @throws IOException when it could not be written; the store is as it was before the call
     */
    public void setWaiting(long code) throws IOException {
        if (Release.code(code) == null) throw new IllegalArgumentException("not a version code");
        write(readState(dir).waitingFor(code));
    }

    /**
     * Clears the "waiting for the viewer" note; nothing is written when there is none.
     *
     * @throws IOException when it could not be written; the store is as it was before the call
     */
    public void clearWaiting() throws IOException {
        UpdateState state = readState(dir);
        if (state.waitingCode() != UpdateState.NONE) write(state.notWaiting());
    }

    /** Writes {@code state} as the whole new {@code state.json}: temporary file, sync, rename. */
    void write(UpdateState state) throws IOException {
        JSONObject json = new JSONObject();
        try {
            if (state.fileCode() != UpdateState.NONE) {
                json.put(FILE, new JSONObject().put(CODE, state.fileCode()).put(SHA256, state.fileSha256()));
            }
            if (state.waitingCode() != UpdateState.NONE) json.put(WAITING, state.waitingCode());
        } catch (JSONException cannotHappen) {
            throw new IOException("update state not written");
        }
        writeWhole(dir, STATE, json);
    }

    /**
     * Writes {@code json} as the whole new file {@code name} in {@code dir}, which is made when it is not there:
     * temporary file, sync, rename.
     *
     * @throws IOException when it could not be written; the file is as it was before the call
     */
    static void writeWhole(File dir, String name, JSONObject json) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder for " + name);
        File temp = new File(dir, name + TEMP_SUFFIX);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(temp.toPath(), new File(dir, name).toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    /** {@code state.json} in {@code dir}, without looking at {@code update.apk}; EMPTY when unreadable. */
    static UpdateState readState(File dir) {
        try {
            JSONObject json = readWhole(dir, STATE);
            if (json == null) return UpdateState.EMPTY;
            long fileCode = UpdateState.NONE;
            String fileSha256 = null;
            if (json.has(FILE)) {
                Object record = json.opt(FILE);
                if (!(record instanceof JSONObject)) return UpdateState.EMPTY;
                Long code = Release.code(((JSONObject) record).opt(CODE));
                fileSha256 = Release.sha256(((JSONObject) record).opt(SHA256));
                if (code == null || fileSha256 == null) return UpdateState.EMPTY;
                fileCode = code;
            }
            long waitingCode = UpdateState.NONE;
            if (json.has(WAITING)) {
                Long code = Release.code(json.opt(WAITING));
                if (code == null) return UpdateState.EMPTY;
                waitingCode = code;
            }
            return new UpdateState(fileCode, fileSha256, waitingCode);
        } catch (IOException | JSONException | RuntimeException unreadable) {
            return UpdateState.EMPTY;
        }
    }

    /** The file {@code name} in {@code dir}, as {@link #writeWhole} wrote it; null when it is missing or too large. */
    static JSONObject readWhole(File dir, String name) throws IOException, JSONException {
        File file = new File(dir, name);
        if (!file.isFile() || file.length() > MAX_STATE_BYTES) return null;
        try (InputStream in = Files.newInputStream(file.toPath())) {
            String text = ReleaseApi.readAtMost(in, MAX_STATE_BYTES);
            return text == null ? null : new JSONObject(text);
        }
    }

    @Override
    public String toString() {
        return "UpdateStore{" + dir + "}";
    }

    /** The launcher's main process's view of the store: it only reads the note. */
    public static final class View {
        private final File dir;

        View(File dir) {
            this.dir = dir;
        }

        /**
         * The version the "waiting for the viewer" note offers, or {@link UpdateState#NONE}: none when there is no
         * note, when {@code state.json} cannot be read, and when the note's code is not above {@code installedCode}
         * ({@link UpdateRules#waitingVersion}). Never throws.
         */
        public long waitingVersion(long installedCode) {
            return UpdateRules.waitingVersion(readState(dir).waitingCode(), installedCode);
        }

        @Override
        public String toString() {
            return "UpdateStore.View{" + dir + "}";
        }
    }
}

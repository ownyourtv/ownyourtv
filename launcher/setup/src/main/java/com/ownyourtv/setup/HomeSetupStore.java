package com.ownyourtv.setup;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The assistant's record, {@code state.json}, in one folder the host gives (the launcher passes
 * {@code getNoBackupFilesDir()/oytv-setup}, beside the key's files, {@link AdbKey}; not in a backup).
 *
 * <p>Written whole each time: a temporary file, synced, renamed over the old one, then the folder synced where the
 * platform allows it, so a power cut leaves either the old record or the new one. Read tolerantly: no file is
 * {@link HomeSetupState#EMPTY}, but a file that is there and cannot be read (cut short, not JSON, a field not as
 * written) is {@link HomeSetupState#UNREADABLE}, and <b>nothing is written over it</b>: it may hold the only record of
 * which launcher to put back.
 *
 * <p><b>One writer: the launcher's main process, on its one worker thread for the assistant</b>; nothing else reads
 * or writes this folder. Every read goes to the disk. Free of Android.
 */
public final class HomeSetupStore {
    static final String STATE = "state.json";
    static final String TEMP_SUFFIX = ".tmp";
    static final String JOURNAL = "journal";
    static final String STOCK = "stock";
    static final String STOCK_HOME = "stock_home";
    static final String HOME_BEFORE = "home_before";
    static final String HELPER_OFF = "helper_off";
    static final String PACKAGES = "packages";
    static final String BOOT_COUNT = "boot_count";
    static final String KEY_PROVED_AT = "key_proved_at";
    static final String UNSEEN = "unseen";
    static final String REASON = "reason";
    static final String CANNOT = "cannot";
    /** No record of ours is this large; a larger one is unreadable. */
    private static final int MAX_STATE_BYTES = 16 * 1024;

    private final File dir;

    /** @param dir the store's own folder; created on the first write */
    public HomeSetupStore(File dir) {
        this.dir = dir;
    }

    /** The folder, for the key's files ({@link AdbKey}) beside the record. */
    public File dir() {
        return dir;
    }

    /** What {@code state.json} says; never throws. */
    public HomeSetupState read() {
        return readState(new File(dir, STATE));
    }

    /**
     * A new run: the journal "prepared", this run's stock launcher and helper decision, and the TV's state before it
     * merged into the record (first record wins).
     *
     * @throws IOException when it could not be written, or the record there cannot be read
     */
    public HomeSetupState prepare(String stock, String stockHome, String homeBefore, boolean helperOff,
                                  Map<String, HomeSetupState.PackageState> states) throws IOException {
        return write(current().prepared(stock, stockHome, homeBefore, helperOff, states));
    }

    /** The journal moves to {@code next}, everything else kept. */
    public HomeSetupState journal(HomeSetupState.Journal next) throws IOException {
        return write(current().journal(next));
    }

    /** "Helper off": the setup helper was seen off in boot {@code bootCount}; the result is unseen (Restart). */
    public HomeSetupState helperSeenOff(long bootCount) throws IOException {
        return write(current().helperSeenOff(bootCount));
    }

    /**
     * After the restart the setup helper was on again: the journal "none" and "Cannot" remembered, in one write. The
     * original state is kept.
     */
    public HomeSetupState helperCameBack() throws IOException {
        return write(current().helperCameBack());
    }

    /** "Done": OwnYourTV verified as Home; the result is unseen. */
    public HomeSetupState done() throws IOException {
        return write(current().done());
    }

    /** "Putting back" for {@code why}, before the put-back's first change; the unseen mark is kept. */
    public HomeSetupState puttingBack(HomeSetupState.Reason why) throws IOException {
        return write(current().puttingBack(why));
    }

    /** "Put back" for {@code why} (PUTTING_BACK still, when {@code complete} is false); the result is unseen. */
    public HomeSetupState putBack(HomeSetupState.Reason why, boolean complete) throws IOException {
        return write(current().putBack(why, complete));
    }

    /** No run: the journal "none". The original state is kept for a later run. */
    public HomeSetupState reset() throws IOException {
        return write(current().reset());
    }

    /** The TV let a fresh connection in without asking: the key is remembered. */
    public HomeSetupState keyProved(long at) throws IOException {
        return write(current().keyProved(at));
    }

    /** The viewer saw the result. */
    public HomeSetupState seen() throws IOException {
        return write(current().seen());
    }

    /** "Cannot" remembered, or forgotten. */
    public HomeSetupState rememberCannot(boolean cannot) throws IOException {
        return write(current().cannot(cannot));
    }

    /**
     * Deletes an unreadable {@code state.json}, the one way past it, and only for it: a run calls this when
     * {@link HomeSetupRules#mayDiscardUnreadable} allows it ({@link HomeSetupRun#discardUnreadable}). A readable or
     * missing record is left as it is (false); every other write still refuses an unreadable record.
     *
     * @return true when an unreadable record was deleted
     * @throws IOException when it is unreadable and could not be deleted
     */
    public boolean discardUnreadable() throws IOException {
        if (read().readable()) return false;
        File file = new File(dir, STATE);
        if (file.isDirectory() || !file.delete() && file.exists()) {
            throw new IOException("the unreadable record was not deleted");
        }
        syncFolder();
        return true;
    }

    /** The record to change: refuses an unreadable one. */
    private HomeSetupState current() throws IOException {
        HomeSetupState state = read();
        if (!state.readable()) throw new IOException("the saved record cannot be read; it is left as it is");
        return state;
    }

    /** Writes {@code state} as the whole new {@code state.json}: temporary file, sync, rename, folder sync. */
    HomeSetupState write(HomeSetupState state) throws IOException {
        writeWhole(dir, STATE, toJson(state));
        return state;
    }

    /**
     * Writes {@code text} as the whole new file {@code name} in {@code dir}: temporary file, sync, rename, folder
     * sync. Also {@link CleanupStore}'s way of writing.
     */
    static void writeWhole(File dir, String name, String text) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder for the setup record");
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        File temp = new File(dir, name + TEMP_SUFFIX);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            Files.move(temp.toPath(), new File(dir, name).toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
        syncFolder(dir);
    }

    private void syncFolder() {
        syncFolder(dir);
    }

    /** The rename reaches the disk with the folder's sync. Not every platform opens a folder (Windows does not). */
    static void syncFolder(File dir) {
        try (FileChannel folder = FileChannel.open(dir.toPath(), StandardOpenOption.READ)) {
            folder.force(true);
        } catch (IOException | RuntimeException notHere) {
            // The file itself was synced; only the rename's own durability depends on this.
        }
    }

    static String toJson(HomeSetupState state) throws IOException {
        try {
            JSONObject json = new JSONObject();
            json.put(JOURNAL, state.journal().name());
            if (state.stock() != null) json.put(STOCK, state.stock());
            if (state.stockHome() != null) json.put(STOCK_HOME, state.stockHome());
            if (state.homeBefore() != null) json.put(HOME_BEFORE, state.homeBefore());
            json.put(HELPER_OFF, state.helperOff());
            JSONObject packages = new JSONObject();
            for (Map.Entry<String, HomeSetupState.PackageState> entry : state.original().entrySet()) {
                packages.put(entry.getKey(), entry.getValue().name());
            }
            json.put(PACKAGES, packages);
            if (state.bootCount() != HomeSetupState.NONE) json.put(BOOT_COUNT, state.bootCount());
            if (state.keyProvedAt() != HomeSetupState.NONE) json.put(KEY_PROVED_AT, state.keyProvedAt());
            json.put(UNSEEN, state.unseen());
            if (state.reason() != null) json.put(REASON, state.reason().name());
            json.put(CANNOT, state.cannot());
            return json.toString();
        } catch (JSONException cannotHappen) {
            throw new IOException("setup record not written");
        }
    }

    /** {@code file} as a state: EMPTY when it is not there, UNREADABLE when it is there and not as written. */
    static HomeSetupState readState(File file) {
        if (!file.exists()) return HomeSetupState.EMPTY;
        try {
            if (!file.isFile() || file.length() > MAX_STATE_BYTES) return HomeSetupState.UNREADABLE;
            String text;
            try (InputStream in = Files.newInputStream(file.toPath())) {
                text = readAtMost(in, MAX_STATE_BYTES);
            }
            if (text == null) return HomeSetupState.UNREADABLE;
            JSONObject json = new JSONObject(text);
            HomeSetupState.Journal journal = HomeSetupState.Journal.valueOf(json.getString(JOURNAL));
            String stock = optName(json, STOCK, false);
            if (stock != null && !StockLaunchers.known(stock)) return HomeSetupState.UNREADABLE;
            String stockHome = optName(json, STOCK_HOME, true);
            String homeBefore = json.has(HOME_BEFORE) ? json.getString(HOME_BEFORE) : null;
            if (homeBefore != null && !HomeSetupCommands.isComponent(homeBefore) && !TvFacts.chooser(homeBefore)) {
                return HomeSetupState.UNREADABLE;
            }
            boolean helperOff = json.getBoolean(HELPER_OFF);
            Map<String, HomeSetupState.PackageState> packages = new LinkedHashMap<>();
            JSONObject listed = json.getJSONObject(PACKAGES);
            for (Iterator<String> names = listed.keys(); names.hasNext(); ) {
                String name = names.next();
                if (!HomeSetupCommands.isPackage(name)) return HomeSetupState.UNREADABLE;
                packages.put(name, HomeSetupState.PackageState.valueOf(listed.getString(name)));
            }
            long bootCount = json.has(BOOT_COUNT) ? json.getLong(BOOT_COUNT) : HomeSetupState.NONE;
            long keyProvedAt = json.has(KEY_PROVED_AT) ? json.getLong(KEY_PROVED_AT) : HomeSetupState.NONE;
            boolean unseen = json.getBoolean(UNSEEN);
            HomeSetupState.Reason reason = json.has(REASON)
                    ? HomeSetupState.Reason.valueOf(json.getString(REASON)) : null;
            boolean cannot = json.getBoolean(CANNOT);
            if (journal != HomeSetupState.Journal.NONE && stock == null) return HomeSetupState.UNREADABLE;
            return new HomeSetupState(true, journal, stock, stockHome, homeBefore, helperOff, packages, bootCount,
                    keyProvedAt, unseen, reason, cannot);
        } catch (IOException | JSONException | RuntimeException unreadable) {
            return HomeSetupState.UNREADABLE;
        }
    }

    /** A name field: null when absent; a component or a package as asked, otherwise an error. */
    private static String optName(JSONObject json, String key, boolean component) throws JSONException {
        if (!json.has(key)) return null;
        String value = json.getString(key);
        boolean fits = component ? HomeSetupCommands.isComponent(value) : HomeSetupCommands.isPackage(value);
        if (!fits) throw new JSONException("not a name: " + key);
        return value;
    }

    /** At most {@code limit} bytes of UTF-8 text; null when there are more. */
    static String readAtMost(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
            if (out.size() > limit) return null;
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    @Override
    public String toString() {
        return "HomeSetupStore{" + dir + "}";
    }
}

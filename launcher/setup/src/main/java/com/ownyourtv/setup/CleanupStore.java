package com.ownyourtv.setup;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The clean-up's own record, {@code cleanup.json}, in the assistant's folder beside {@code state.json} (D.b step 3).
 * Its own file, so that {@code state.json} stays as the release before reads and writes it: that reader makes any
 * unknown value unreadable, and its writer drops unknown fields.
 *
 * <p>Versioned ({@value #VERSION}). Written whole each time, as {@link HomeSetupStore} writes. Read tolerantly: no
 * file is {@link CleanupState#EMPTY}; a file that is there and is not as written (another version, an unknown journal,
 * a name that is not a package name) is {@link CleanupState#UNREADABLE}, for this file only, and nothing is written
 * over it, except by {@link #putBackWithoutNotes} after a put-back that did without it.
 *
 * <p><b>One writer: the launcher's worker thread for the assistant</b>, as for {@code state.json}. Free of Android.
 */
public final class CleanupStore {
    static final String FILE = "cleanup.json";
    static final int VERSION = 1;
    static final String KEY_VERSION = "version";
    static final String KEY_JOURNAL = "journal";
    static final String KEY_FOLDER = "folder";
    static final String KEY_GROUPS = "groups";
    static final String KEY_PACKAGES = "packages";
    static final String KEY_NAME = "name";
    static final String KEY_BEFORE = "before";
    static final String KEY_SENT = "sent";
    static final String KEY_OFF = "off";
    static final String KEY_REFUSED = "refused";
    static final String KEY_NOTES_LOST = "notes_lost";
    /** No record of ours is this large; a larger one is unreadable. */
    private static final int MAX_BYTES = 32 * 1024;

    private final File dir;

    /** @param dir the assistant's folder, {@link HomeSetupStore#dir()} */
    public CleanupStore(File dir) {
        this.dir = dir;
    }

    /** What {@code cleanup.json} says; never throws. */
    public CleanupState read() {
        return readState(new File(dir, FILE));
    }

    /** A new offer for {@code folder}, written with the takeover's "done". */
    public CleanupState offer(String folder) throws IOException {
        current();
        return write(CleanupState.offer(folder));
    }

    /** The viewer kept everything (or the rules refused the run before any change). */
    public CleanupState declined() throws IOException {
        return write(current().journal(CleanupState.Journal.DECLINED));
    }

    /** "Started": the ticked groups and the list, before the first switch-off. */
    public CleanupState started(List<String> groups, List<String> list) throws IOException {
        return write(current().started(groups, list));
    }

    /** {@code pkg}'s switch-off is about to be sent. */
    public CleanupState sent(String pkg) throws IOException {
        return write(current().sent(pkg));
    }

    /** "Done", with the read-back's counts. */
    public CleanupState done(int off, int refused) throws IOException {
        return write(current().done(off, refused));
    }

    /** The journal moves to {@code next}, everything else kept. */
    public CleanupState journal(CleanupState.Journal next) throws IOException {
        return write(current().journal(next));
    }

    /**
     * After a put-back that found no readable record and switched the tagged model's apps on from what the TV showed:
     * the record says "put back", the notes lost. The one write allowed over an unreadable record.
     */
    public CleanupState putBackWithoutNotes() throws IOException {
        return write(CleanupState.putBackWithoutNotes());
    }

    private CleanupState current() throws IOException {
        CleanupState state = read();
        if (!state.readable()) throw new IOException("the clean-up record cannot be read; it is left as it is");
        return state;
    }

    private CleanupState write(CleanupState state) throws IOException {
        HomeSetupStore.writeWhole(dir, FILE, toJson(state));
        return state;
    }

    static String toJson(CleanupState state) throws IOException {
        try {
            JSONObject json = new JSONObject();
            json.put(KEY_VERSION, VERSION);
            json.put(KEY_JOURNAL, state.journal().name());
            if (state.folder() != null) json.put(KEY_FOLDER, state.folder());
            JSONArray groups = new JSONArray();
            for (String group : state.groups()) groups.put(group);
            json.put(KEY_GROUPS, groups);
            // An array, not an object: the list's order is the order of the switch-offs.
            JSONArray packages = new JSONArray();
            for (Map.Entry<String, CleanupState.Entry> e : state.packages().entrySet()) {
                JSONObject entry = new JSONObject();
                entry.put(KEY_NAME, e.getKey());
                entry.put(KEY_BEFORE, e.getValue().before().name());
                entry.put(KEY_SENT, e.getValue().sent());
                packages.put(entry);
            }
            json.put(KEY_PACKAGES, packages);
            json.put(KEY_OFF, state.off());
            json.put(KEY_REFUSED, state.refused());
            json.put(KEY_NOTES_LOST, state.notesLost());
            return json.toString();
        } catch (JSONException cannotHappen) {
            throw new IOException("clean-up record not written");
        }
    }

    /** {@code file} as a state: EMPTY when it is not there, UNREADABLE when it is there and not as written. */
    static CleanupState readState(File file) {
        if (!file.exists()) return CleanupState.EMPTY;
        try {
            if (!file.isFile() || file.length() > MAX_BYTES) return CleanupState.UNREADABLE;
            String text;
            try (InputStream in = Files.newInputStream(file.toPath())) {
                text = HomeSetupStore.readAtMost(in, MAX_BYTES);
            }
            if (text == null) return CleanupState.UNREADABLE;
            JSONObject json = new JSONObject(text);
            if (json.getInt(KEY_VERSION) != VERSION) return CleanupState.UNREADABLE;
            CleanupState.Journal journal = CleanupState.Journal.valueOf(json.getString(KEY_JOURNAL));
            if (journal == CleanupState.Journal.NONE) return CleanupState.UNREADABLE;
            String folder = json.has(KEY_FOLDER) ? json.getString(KEY_FOLDER) : null;
            if (folder != null && !folder.matches("[A-Za-z0-9._-]+")) return CleanupState.UNREADABLE;
            List<String> groups = new ArrayList<>();
            JSONArray listed = json.getJSONArray(KEY_GROUPS);
            for (int i = 0; i < listed.length(); i++) {
                String group = listed.getString(i);
                if (!group.matches("[A-Za-z0-9_]+")) return CleanupState.UNREADABLE;
                groups.add(group);
            }
            Map<String, CleanupState.Entry> packages = new LinkedHashMap<>();
            JSONArray entries = json.getJSONArray(KEY_PACKAGES);
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                String name = entry.getString(KEY_NAME);
                if (!HomeSetupCommands.isPackage(name) || packages.containsKey(name)) return CleanupState.UNREADABLE;
                packages.put(name, new CleanupState.Entry(
                        HomeSetupState.PackageState.valueOf(entry.getString(KEY_BEFORE)), entry.getBoolean(KEY_SENT)));
            }
            int off = json.getInt(KEY_OFF);
            int refused = json.getInt(KEY_REFUSED);
            if (off < 0 || refused < 0) return CleanupState.UNREADABLE;
            boolean notesLost = json.getBoolean(KEY_NOTES_LOST);
            if (folder == null && journal != CleanupState.Journal.PUT_BACK) return CleanupState.UNREADABLE;
            return new CleanupState(true, journal, folder, groups, packages, off, refused, notesLost);
        } catch (IOException | JSONException | RuntimeException unreadable) {
            return CleanupState.UNREADABLE;
        }
    }

    @Override
    public String toString() {
        return "CleanupStore{" + dir + "}";
    }
}

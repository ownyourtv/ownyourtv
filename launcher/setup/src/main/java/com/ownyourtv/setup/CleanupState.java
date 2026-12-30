package com.ownyourtv.setup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What {@code cleanup.json} says (D.b step 3): the clean-up's own record, beside {@code state.json} and never inside
 * it. The tagged model's folder, a journal, the family groups the viewer ticked, and per package whether it was
 * enabled before and whether the switch-off was sent; the counts for Done. Immutable; {@link CleanupStore} reads and
 * writes it. A file that is there and cannot be read is {@link #UNREADABLE}, never taken for {@link #EMPTY}.
 */
public final class CleanupState {
    /** Where the clean-up got to. Written before each part it names, so it may be behind, never ahead. */
    public enum Journal {
        /** No record: never offered on this TV (or the record is gone). */
        NONE,
        /** Offered after the takeover's "done", not answered yet. */
        OFFERED,
        /** The viewer kept everything; not offered again. Also a run the rules refused before any change. */
        DECLINED,
        /** The list is recorded and the switch-offs are under way. */
        STARTED,
        /** Read back, Home checked, the buttons set up: finished. */
        DONE,
        /** Being put back (before the takeover's own put-back). */
        PUTTING_BACK,
        /** Put back. */
        PUT_BACK
    }

    /** One package of the run's list. Immutable. */
    public static final class Entry {
        final HomeSetupState.PackageState before;
        final boolean sent;

        Entry(HomeSetupState.PackageState before, boolean sent) {
            this.before = before;
            this.sent = sent;
        }

        /** Its state before the run (first record wins). */
        public HomeSetupState.PackageState before() {
            return before;
        }

        /** True once its switch-off was about to be sent (written before the command). */
        public boolean sent() {
            return sent;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Entry && ((Entry) other).before == before && ((Entry) other).sent == sent;
        }

        @Override
        public int hashCode() {
            return before.hashCode() * 2 + (sent ? 1 : 0);
        }
    }

    public static final CleanupState EMPTY = new CleanupState(true, Journal.NONE, null,
            Collections.emptyList(), Collections.emptyMap(), 0, 0, false);
    public static final CleanupState UNREADABLE = new CleanupState(false, Journal.NONE, null,
            Collections.emptyList(), Collections.emptyMap(), 0, 0, false);

    private final boolean readable;
    private final Journal journal;
    private final String folder;
    private final List<String> groups;
    private final Map<String, Entry> packages;
    private final int off;
    private final int refused;
    private final boolean notesLost;

    CleanupState(boolean readable, Journal journal, String folder, List<String> groups, Map<String, Entry> packages,
                 int off, int refused, boolean notesLost) {
        this.readable = readable;
        this.journal = journal;
        this.folder = folder;
        this.groups = Collections.unmodifiableList(new ArrayList<>(groups));
        this.packages = Collections.unmodifiableMap(new LinkedHashMap<>(packages));
        this.off = off;
        this.refused = refused;
        this.notesLost = notesLost;
    }

    /** False for {@link #UNREADABLE}. */
    public boolean readable() {
        return readable;
    }

    public Journal journal() {
        return journal;
    }

    /** The tagged model's folder; null with no record. */
    public String folder() {
        return folder;
    }

    /** The family groups the viewer ticked. */
    public List<String> groups() {
        return groups;
    }

    /** The run's list with each package's entry, in the order it is switched off. */
    public Map<String, Entry> packages() {
        return packages;
    }

    /** On {@link Journal#DONE}: how many apps the read-back showed switched off. */
    public int off() {
        return off;
    }

    /** On {@link Journal#DONE}: how many of the list did not switch off (they stay on). */
    public int refused() {
        return refused;
    }

    /**
     * True after a put-back found the record unreadable and switched the tagged model's apps on from what the TV
     * showed: the put-back may not be complete (the mock's board 11f).
     */
    public boolean notesLost() {
        return notesLost;
    }

    /** True while an offer waits for the viewer's answer. */
    public boolean offered() {
        return readable && journal == Journal.OFFERED;
    }

    /** True while a clean-up or its put-back is unfinished: the dialog opens and recovery finishes it. */
    public boolean unfinished() {
        return readable && (journal == Journal.STARTED || journal == Journal.PUTTING_BACK);
    }

    /**
     * True when the clean-up changed this TV, or may have (an unreadable record): the put-back has a part of its own,
     * its confirmation says so (board 11e), a new offer is not written over the record, and the takeover's "offer
     * again" is not taken (the put-back row stays).
     */
    public boolean cleanedUp() {
        return !readable || journal == Journal.STARTED || journal == Journal.DONE || journal == Journal.PUTTING_BACK;
    }

    /** The packages whose switch-off was sent, in order: what the put-back switches on again. */
    public List<String> switchedOff() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> e : packages.entrySet()) {
            if (e.getValue().sent) out.add(e.getKey());
        }
        return out;
    }

    /** The packages whose switch-off was not sent yet, in order: what an interrupted run still switches off. */
    public List<String> remaining() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> e : packages.entrySet()) {
            if (!e.getValue().sent) out.add(e.getKey());
        }
        return out;
    }

    // ---- Changes, for the store ----

    /** A new offer for the model of {@code modelFolder}; nothing of an earlier record is kept. */
    static CleanupState offer(String modelFolder) {
        return new CleanupState(true, Journal.OFFERED, modelFolder, Collections.emptyList(), Collections.emptyMap(),
                0, 0, false);
    }

    CleanupState journal(Journal next) {
        return new CleanupState(true, next, folder, groups, packages, off, refused, notesLost);
    }

    /** "Started": the ticked groups and the list, every package enabled before and not sent yet. */
    CleanupState started(List<String> ticked, List<String> list) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String pkg : list) entries.put(pkg, new Entry(HomeSetupState.PackageState.ENABLED, false));
        return new CleanupState(true, Journal.STARTED, folder, ticked, entries, 0, 0, false);
    }

    /** {@code pkg}'s switch-off is about to be sent. */
    CleanupState sent(String pkg) {
        Map<String, Entry> entries = new LinkedHashMap<>(packages);
        Entry was = entries.get(pkg);
        if (was == null) throw new IllegalArgumentException("not in the list");
        entries.put(pkg, new Entry(was.before, true));
        return new CleanupState(true, journal, folder, groups, entries, off, refused, notesLost);
    }

    CleanupState done(int switchedOff, int stayedOn) {
        return new CleanupState(true, Journal.DONE, folder, groups, packages, switchedOff, stayedOn, notesLost);
    }

    /** After a put-back without a readable record: "put back", the notes lost. */
    static CleanupState putBackWithoutNotes() {
        return new CleanupState(true, Journal.PUT_BACK, null, Collections.emptyList(), Collections.emptyMap(), 0, 0,
                true);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof CleanupState)) return false;
        CleanupState o = (CleanupState) other;
        return readable == o.readable && journal == o.journal && (folder == null ? o.folder == null
                : folder.equals(o.folder)) && groups.equals(o.groups) && packages.equals(o.packages) && off == o.off
                && refused == o.refused && notesLost == o.notesLost;
    }

    @Override
    public int hashCode() {
        return journal.hashCode() * 31 + packages.hashCode() + (readable ? 1 : 0);
    }

    @Override
    public String toString() {
        if (!readable) return "CleanupState{unreadable}";
        return "CleanupState{" + journal + ", " + packages.size() + " packages, " + switchedOff().size() + " sent"
                + (journal == Journal.DONE ? ", " + off + " off, " + refused + " refused" : "")
                + (notesLost ? ", notes lost" : "") + "}";
    }
}

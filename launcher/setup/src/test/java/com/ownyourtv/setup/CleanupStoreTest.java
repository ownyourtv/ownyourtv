package com.ownyourtv.setup;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@code cleanup.json}: versioned, its own file beside {@code state.json}, read back as written, unreadable for this
 * file only when it is not as written, and never written over then; {@code state.json} as the release before (113)
 * wrote it is still read.
 */
public class CleanupStoreTest {
    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private CleanupStore store;

    @Before
    public void make() throws IOException {
        dir = new File(temp.newFolder(), "oytv-setup");
        store = new CleanupStore(dir);
    }

    private void file(String text) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Files.write(new File(dir, CleanupStore.FILE).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void noFileIsEmpty() {
        assertSame(CleanupState.EMPTY, store.read());
        assertFalse(store.read().offered());
        assertFalse(store.read().unfinished());
        assertFalse(store.read().cleanedUp());
    }

    @Test
    public void theJournalIsWrittenAndReadBackInItsOrder() throws IOException {
        assertEquals(CleanupState.Journal.OFFERED, store.offer("xiaomi-mitv-afmu0").journal());
        assertTrue(store.read().offered());
        store.started(Collections.singletonList("casting"), Arrays.asList("b.second", "a.first", "c.third"));
        CleanupState started = store.read();
        assertEquals(CleanupState.Journal.STARTED, started.journal());
        assertTrue(started.unfinished());
        assertTrue(started.cleanedUp());
        assertEquals("the list's order is kept (the order of the switch-offs)",
                Arrays.asList("b.second", "a.first", "c.third"), started.remaining());
        assertEquals(HomeSetupState.PackageState.ENABLED, started.packages().get("a.first").before());
        store.sent("b.second");
        store.sent("a.first");
        CleanupState sent = store.read();
        assertEquals(Arrays.asList("b.second", "a.first"), sent.switchedOff());
        assertEquals(Collections.singletonList("c.third"), sent.remaining());
        store.done(2, 1);
        CleanupState done = store.read();
        assertEquals(CleanupState.Journal.DONE, done.journal());
        assertEquals(2, done.off());
        assertEquals(1, done.refused());
        assertFalse(done.unfinished());
        assertEquals(Collections.singletonList("casting"), done.groups());
        assertEquals("xiaomi-mitv-afmu0", done.folder());
        store.journal(CleanupState.Journal.PUTTING_BACK);
        assertTrue(store.read().unfinished());
        store.journal(CleanupState.Journal.PUT_BACK);
        assertFalse(store.read().cleanedUp());
        assertEquals(Arrays.asList("b.second", "a.first"), store.read().switchedOff());
    }

    @Test
    public void aNewOfferStartsAFreshRecord() throws IOException {
        store.offer("xiaomi-mitv-afmu0");
        store.started(Collections.emptyList(), Collections.singletonList("a.first"));
        store.sent("a.first");
        store.journal(CleanupState.Journal.PUT_BACK);
        CleanupState offered = store.offer("xiaomi-mitv-afmu0");
        assertEquals(Collections.emptyList(), offered.switchedOff());
        assertEquals(offered, store.read());
        assertEquals(CleanupState.Journal.DECLINED, store.declined().journal());
        assertFalse(store.read().offered());
    }

    @Test
    public void aFileNotAsWrittenIsUnreadableAndIsNotWrittenOver() throws IOException {
        store.offer("xiaomi-mitv-afmu0");
        String good = new String(Files.readAllBytes(new File(dir, CleanupStore.FILE).toPath()),
                StandardCharsets.UTF_8);
        for (String bad : new String[]{"", "{", "not json", good.replace("\"version\":1", "\"version\":2"),
                good.replace("OFFERED", "LATER"), good.replace("OFFERED", "NONE"),
                good.replace("\"journal\"", "\"jornal\""), good.replace("\"off\":0", "\"off\":-1"),
                good.replace("xiaomi-mitv-afmu0", "../x y"), good.replace("\"notes_lost\":false", "\"notes_lost\":1")}) {
            file(bad);
            CleanupState read = store.read();
            assertFalse(bad, read.readable());
            assertTrue("an unreadable record counts as cleaned up: its put-back part runs", read.cleanedUp());
            try {
                store.declined();
                fail("written over an unreadable record");
            } catch (IOException expected) {
                // left as it is
            }
            try {
                store.offer("xiaomi-mitv-afmu0");
                fail("written over an unreadable record");
            } catch (IOException expected) {
                // left as it is
            }
            assertEquals(bad, new String(Files.readAllBytes(new File(dir, CleanupStore.FILE).toPath()),
                    StandardCharsets.UTF_8));
        }
    }

    @Test
    public void aBadPackageNameMakesTheRecordUnreadable() throws IOException {
        store.offer("xiaomi-mitv-afmu0");
        store.started(Collections.emptyList(), Collections.singletonList("a.first"));
        String good = new String(Files.readAllBytes(new File(dir, CleanupStore.FILE).toPath()),
                StandardCharsets.UTF_8);
        file(good.replace("a.first", "a.first; reboot"));
        assertFalse(store.read().readable());
        file(good.replace("ENABLED", "MAYBE"));
        assertFalse(store.read().readable());
    }

    @Test
    public void onlyTheNotesLostPutBackWritesOverAnUnreadableRecord() throws IOException {
        file("{ cut sho");
        CleanupState after = store.putBackWithoutNotes();
        assertEquals(after, store.read());
        assertTrue(store.read().readable());
        assertTrue(store.read().notesLost());
        assertEquals(CleanupState.Journal.PUT_BACK, store.read().journal());
        assertFalse(store.read().cleanedUp());
    }

    @Test
    public void theCleanUpNeverTouchesStateJson() throws IOException {
        HomeSetupStore takeover = new HomeSetupStore(dir);
        takeover.prepare(TestStates.STOCK, TestStates.STOCK + "/.MainActivity", TestStates.STOCK + "/.MainActivity",
                true, new java.util.LinkedHashMap<>());
        takeover.journal(HomeSetupState.Journal.DONE);
        HomeSetupState before = takeover.read();
        store.offer("xiaomi-mitv-afmu0");
        store.started(Collections.emptyList(), Collections.singletonList("a.first"));
        store.done(1, 0);
        assertEquals(before, takeover.read());
        file("garbage");
        assertTrue("an unreadable cleanup.json leaves state.json readable", takeover.read().readable());
    }

    @Test
    public void stateJsonAsTheReleaseBeforeWroteItIsStillRead() throws IOException {
        // Version 113's record after a takeover, as HomeSetupStore wrote it (no field of the clean-up's).
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Files.write(new File(dir, HomeSetupStore.STATE).toPath(), ("{\"journal\":\"DONE\","
                + "\"stock\":\"com.google.android.apps.tv.launcherx\","
                + "\"stock_home\":\"com.google.android.apps.tv.launcherx/.MainActivity\","
                + "\"home_before\":\"com.google.android.apps.tv.launcherx/.MainActivity\",\"helper_off\":true,"
                + "\"packages\":{\"com.google.android.apps.tv.launcherx\":\"ENABLED\","
                + "\"com.google.android.tungsten.setupwraith\":\"ENABLED\"},\"boot_count\":12,"
                + "\"key_proved_at\":1234,\"unseen\":false,\"cannot\":false}").getBytes(StandardCharsets.UTF_8));
        HomeSetupState read = new HomeSetupStore(dir).read();
        assertTrue(read.readable());
        assertEquals(HomeSetupState.Journal.DONE, read.journal());
        assertEquals(12, read.bootCount());
        assertSame("no cleanup.json beside it", CleanupState.EMPTY, store.read());
    }

    /** Test-only access to the takeover record's stock launcher. */
    private static final class TestStates {
        static final String STOCK = "com.google.android.apps.tv.launcherx";
    }
}

package com.ownyourtv.update;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class UsageStoreTest {
    private static final String ID = "0123456789abcdef";
    private static final String WHOLE = "{\"checked\":20815,\"used\":20814,\"used_ends\":1800000000000,"
            + "\"waits\":true,\"report\":\"" + ID + "\"}";
    private static final UsageState STATE = new UsageState(20_815, 20_814, true, 1_800_000_000_000L, ID);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private UsageStore store;

    @Before
    public void make() {
        dir = new File(temp.getRoot(), "oytv-update");
        store = new UsageStore(dir);
    }

    private void writeFile(String text) throws IOException {
        if (!dir.isDirectory()) assertTrue(dir.mkdirs());
        Files.write(new File(dir, "usage.json").toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void noFolderAndNoFileReadAsNeverCounted() {
        assertEquals(UsageState.NEVER_COUNTED, store.read());
        assertTrue(dir.mkdirs());
        assertEquals(UsageState.NEVER_COUNTED, store.read());
        assertEquals(UsageState.NEVER_COUNTED, UsageStore.view(dir).read());
        assertEquals(-1, store.read().checkedDay());
        assertEquals(-1, store.read().usedDay());
    }

    @Test
    public void everyFieldRoundTripsAndTheViewReadsTheSame() throws IOException {
        for (UsageState state : new UsageState[]{STATE, UsageState.NEVER_COUNTED,
                new UsageState(0, -1, false, 0, null), new UsageState(99_999, 99_999, false, 1, ID)}) {
            store.write(state);
            assertEquals(state, store.read());
            assertEquals(state, UsageStore.view(dir).read());
        }
        assertFalse("written whole, nothing left over", new File(dir, "usage.json.tmp").exists());
    }

    @Test
    public void theFileIsAsDescribed() throws IOException {
        writeFile(WHOLE);
        assertEquals(STATE, store.read());
        writeFile(WHOLE.replace("}", ",\"later\":1}"));
        assertEquals("unknown fields are ignored", STATE, store.read());
    }

    @Test
    public void anUnreadableFileReadsAsNeverCounted() throws IOException {
        for (String garbage : new String[]{"", "not json", "[]", "{}", WHOLE.replace("20815", "\"20815\""),
                WHOLE.replace("20815", "-2"), WHOLE.replace("20814", "100000"), WHOLE.replace("20814", "1.5"),
                WHOLE.replace("1800000000000", "-1"), WHOLE.replace("true", "1"),
                WHOLE.replace(ID, ID.toUpperCase()), WHOLE.replace(ID, "0123")}) {
            writeFile(garbage);
            assertEquals(garbage, UsageState.NEVER_COUNTED, store.read());
        }
    }

    @Test
    public void theUpdatersOwnFilesAreNotTouched() throws IOException {
        UpdateStore updates = new UpdateStore(dir);
        updates.setWaiting(101);
        store.write(STATE);
        assertEquals(101, updates.read().waitingCode());
        updates.removeLeftovers();
        updates.clearWaiting();
        assertEquals(STATE, store.read());
    }

    @Test
    public void aFailedWriteIsSaid() throws IOException {
        File blocked = new File(temp.getRoot(), "blocked");
        assertTrue(blocked.createNewFile());
        UsageStore onAFile = new UsageStore(blocked);
        try {
            onAFile.write(STATE);
            fail("written into a file");
        } catch (IOException expected) {
            // the folder is a file
        }
        assertEquals(UsageState.NEVER_COUNTED, onAFile.read());
    }
}

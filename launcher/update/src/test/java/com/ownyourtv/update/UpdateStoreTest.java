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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class UpdateStoreTest {
    private static final String SHA = "9f2c".repeat(16);

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private UpdateStore store;

    @Before
    public void make() {
        dir = new File(temp.getRoot(), "oytv-update");
        store = new UpdateStore(dir);
    }

    private static Release release(long code) {
        return new Release(code, "https://files.example.com/ownyourtv-" + code + ".apk", SHA);
    }

    private void writeState(String text) throws IOException {
        if (!dir.isDirectory()) assertTrue(dir.mkdirs());
        Files.write(new File(dir, UpdateStore.STATE).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private void putApk() throws IOException {
        if (!dir.isDirectory()) assertTrue(dir.mkdirs());
        Files.write(store.apk().toPath(), new byte[]{1, 2, 3});
    }

    @Test
    public void theFilesAreInTheGivenFolder() {
        assertEquals(new File(dir, "update.apk"), store.apk());
        assertEquals(new File(dir, "update.apk.part"), store.part());
    }

    @Test
    public void noFolderAndNoFileReadAsEmpty() throws IOException {
        assertEquals(UpdateState.EMPTY, store.read());
        assertTrue(dir.mkdirs());
        assertEquals(UpdateState.EMPTY, store.read());
        assertEquals(UpdateState.NONE, UpdateStore.view(dir).waitingVersion(100));
    }

    @Test
    public void aVerifiedFileRoundTrips() throws IOException {
        putApk();
        store.recordFile(release(101));
        UpdateState state = store.read();
        assertEquals(101, state.fileCode());
        assertEquals(SHA, state.fileSha256());
        assertTrue(state.holds(release(101)));
        assertFalse(state.holds(release(102)));
        assertFalse(state.holds(new Release(101, release(101).url(), "0".repeat(64))));
        assertEquals(UpdateState.NONE, state.waitingCode());
        assertFalse(new File(dir, UpdateStore.STATE + UpdateStore.TEMP_SUFFIX).exists());
    }

    @Test
    public void theNoteRoundTripsAndIsCleared() throws IOException {
        store.setWaiting(101);
        assertEquals(101, store.read().waitingCode());
        store.setWaiting(102);
        assertEquals(102, store.read().waitingCode());
        store.clearWaiting();
        assertEquals(UpdateState.EMPTY, store.read());
        store.clearWaiting();
        assertEquals(UpdateState.EMPTY, store.read());
    }

    @Test
    public void theFileAndTheNoteAreKeptApart() throws IOException {
        putApk();
        store.recordFile(release(101));
        store.setWaiting(101);
        UpdateState both = store.read();
        assertEquals(101, both.fileCode());
        assertEquals(101, both.waitingCode());

        store.clearWaiting();
        assertEquals(101, store.read().fileCode());

        store.setWaiting(101);
        store.deleteFile();
        assertFalse(store.apk().exists());
        assertEquals(UpdateState.NONE, store.read().fileCode());
        assertEquals(101, store.read().waitingCode());
    }

    @Test
    public void deletingTheFileTakesThePartToo() throws IOException {
        putApk();
        Files.write(store.part().toPath(), new byte[]{4});
        store.recordFile(release(101));
        store.deleteFile();
        assertFalse(store.apk().exists());
        assertFalse(store.part().exists());
        assertEquals(UpdateState.EMPTY, UpdateStore.readState(dir));
        // Nothing there: nothing to do, no error.
        store.deleteFile();
    }

    @Test
    public void aRecordWithoutItsFileDoesNotCount() throws IOException {
        putApk();
        store.recordFile(release(101));
        store.setWaiting(101);
        assertTrue(store.apk().delete());
        UpdateState state = store.read();
        assertEquals(UpdateState.NONE, state.fileCode());
        assertNull(state.fileSha256());
        assertFalse(state.holds(release(101)));
        assertEquals(101, state.waitingCode());
    }

    @Test
    public void aFileWithoutARecordIsNotOne() throws IOException {
        putApk();
        assertEquals(UpdateState.EMPTY, store.read());
    }

    @Test
    public void anUnreadableStateReadsAsEmpty() throws IOException {
        putApk();
        for (String garbage : new String[]{"", "not json", "[]", "null", "{\"file\":5}", "{\"file\":{}}",
                "{\"file\":{\"code\":101}}", "{\"file\":{\"sha256\":\"" + SHA + "\"}}",
                "{\"file\":{\"code\":0,\"sha256\":\"" + SHA + "\"}}",
                "{\"file\":{\"code\":101,\"sha256\":\"" + SHA.toUpperCase() + "\"}}",
                "{\"file\":{\"code\":101,\"sha256\":\"" + SHA + "\"},\"waiting\":\"102\"}",
                "{\"waiting\":0}", "{\"waiting\":2100000001}", "{\"waiting\":101.5}", "{\"waiting\":null}"}) {
            writeState(garbage);
            assertEquals(garbage, UpdateState.EMPTY, store.read());
            assertEquals(garbage, UpdateState.NONE, UpdateStore.view(dir).waitingVersion(100));
        }
    }

    @Test
    public void aStateOverFourKilobytesIsUnreadable() throws IOException {
        String head = "{\"waiting\":101,\"pad\":\"";
        writeState(head + "x".repeat(4096 - head.length() - 2) + "\"}");
        assertEquals(101, store.read().waitingCode());
        writeState(head + "x".repeat(4097 - head.length() - 2) + "\"}");
        assertEquals(UpdateState.EMPTY, store.read());
    }

    @Test
    public void unknownFieldsInTheStateAreIgnored() throws IOException {
        writeState("{\"waiting\":101,\"later\":true}");
        assertEquals(101, store.read().waitingCode());
    }

    @Test
    public void leftoversAreRemovedAndTheRestKept() throws IOException {
        putApk();
        store.recordFile(release(101));
        Files.write(store.part().toPath(), new byte[]{9});
        File tempState = new File(dir, UpdateStore.STATE + UpdateStore.TEMP_SUFFIX);
        Files.write(tempState.toPath(), new byte[]{9});
        store.removeLeftovers();
        assertFalse(store.part().exists());
        assertFalse(tempState.exists());
        assertTrue(store.apk().exists());
        assertEquals(101, store.read().fileCode());
        // Nothing left over: nothing to do, no error.
        store.removeLeftovers();
        new UpdateStore(new File(temp.getRoot(), "missing")).removeLeftovers();
    }

    @Test
    public void theViewOffersOnlyAHigherVersion() throws IOException {
        UpdateStore.View view = UpdateStore.view(dir);
        store.setWaiting(101);
        assertEquals(101, view.waitingVersion(100));
        assertEquals(UpdateState.NONE, view.waitingVersion(101));
        assertEquals(UpdateState.NONE, view.waitingVersion(102));
        store.clearWaiting();
        assertEquals(UpdateState.NONE, view.waitingVersion(100));
    }

    @Test
    public void theViewReadsTheNoteWithoutTheFile() throws IOException {
        store.setWaiting(105);
        assertFalse(store.apk().exists());
        assertEquals(105, UpdateStore.view(dir).waitingVersion(100));
    }

    @Test
    public void onlyAVersionCodeIsNoted() throws IOException {
        for (long bad : new long[]{0, -1, 2_100_000_001L}) {
            try {
                store.setWaiting(bad);
                fail("noted " + bad);
            } catch (IllegalArgumentException expected) {
                // nothing written
            }
        }
        assertEquals(UpdateState.EMPTY, store.read());
    }

    @Test
    public void aFailedWriteLeavesTheStoreAsItWas() throws IOException {
        File blocked = new File(temp.getRoot(), "blocked");
        assertTrue(blocked.createNewFile());
        UpdateStore onAFile = new UpdateStore(blocked);
        try {
            onAFile.setWaiting(101);
            fail("written into a file");
        } catch (IOException expected) {
            // the folder is a file
        }
        assertEquals(UpdateState.EMPTY, onAFile.read());
    }
}

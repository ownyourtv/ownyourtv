package com.ownyourtv.setup;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.ownyourtv.setup.HomeSetupState.Journal;
import static com.ownyourtv.setup.HomeSetupState.PackageState;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HomeSetupStoreTest {
    private static final String LAUNCHERX = "com.google.android.apps.tv.launcherx";
    private static final String LAUNCHERX_HOME = "com.google.android.apps.tv.launcherx/.home.HomeActivity";
    private static final String TVLAUNCHER = "com.google.android.tvlauncher";
    private static final String HELPER = StockLaunchers.SETUP_HELPER;

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private HomeSetupStore store;

    @Before
    public void make() {
        dir = new File(temp.getRoot(), "oytv-setup");
        store = new HomeSetupStore(dir);
    }

    private static Map<String, PackageState> states(Object... pairs) {
        Map<String, PackageState> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], (PackageState) pairs[i + 1]);
        return out;
    }

    private void writeState(String text) throws IOException {
        if (!dir.isDirectory()) assertTrue(dir.mkdirs());
        Files.write(new File(dir, HomeSetupStore.STATE).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] stateBytes() throws IOException {
        return Files.readAllBytes(new File(dir, HomeSetupStore.STATE).toPath());
    }

    @Test
    public void noFolderAndNoFileReadAsEmpty() {
        assertEquals(HomeSetupState.EMPTY, store.read());
        assertTrue(dir.mkdirs());
        assertEquals(HomeSetupState.EMPTY, store.read());
        assertTrue(store.read().readable());
        assertFalse(store.read().unfinished());
    }

    @Test
    public void aRunIsWrittenWholeAndReadBack() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true,
                states(LAUNCHERX, PackageState.ENABLED, HELPER, PackageState.ENABLED));
        HomeSetupState prepared = store.read();
        assertEquals(Journal.PREPARED, prepared.journal());
        assertEquals(LAUNCHERX, prepared.stock());
        assertEquals(LAUNCHERX_HOME, prepared.stockHome());
        assertEquals(LAUNCHERX_HOME, prepared.homeBefore());
        assertTrue(prepared.helperOff());
        assertEquals(PackageState.ENABLED, prepared.originalOf(HELPER));
        assertTrue(prepared.unfinished());
        assertFalse(prepared.unseen());

        assertFalse("nothing changed yet: no put-back offered", prepared.takenOver());

        store.helperSeenOff(7);
        HomeSetupState helperOff = store.read();
        assertEquals(Journal.HELPER_OFF, helperOff.journal());
        assertEquals(7, helperOff.bootCount());
        assertTrue("the Restart step is a result", helperOff.unseen());
        assertTrue(helperOff.unfinished());
        assertTrue("the helper is off: put-back offered", helperOff.takenOver());

        store.journal(Journal.SWITCHING_OFF);
        HomeSetupState switching = store.read();
        assertEquals(7, switching.bootCount());
        assertTrue(switching.unfinished());
        assertTrue(switching.takenOver());

        store.done();
        HomeSetupState done = store.read();
        assertEquals(Journal.DONE, done.journal());
        assertTrue(done.unseen());
        assertFalse(done.unfinished());
        assertTrue(done.takenOver());
        store.seen();
        assertFalse(store.read().unseen());
        assertFalse("no temporary file left", new File(dir, HomeSetupStore.STATE + HomeSetupStore.TEMP_SUFFIX)
                .exists());
    }

    @Test
    public void eachWriteReplacesTheWholeFile() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, false, states(LAUNCHERX, PackageState.ENABLED));
        byte[] first = stateBytes();
        store.keyProved(1234);
        byte[] second = stateBytes();
        assertFalse(java.util.Arrays.equals(first, second));
        // Exactly what the state says, nothing appended.
        assertArrayEquals(HomeSetupStore.toJson(store.read()).getBytes(StandardCharsets.UTF_8), second);
        assertEquals(1234, store.read().keyProvedAt());
    }

    @Test
    public void theFirstRecordWinsAndLaterRunsOnlyAdd() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true,
                states(LAUNCHERX, PackageState.ENABLED, HELPER, PackageState.ENABLED));
        store.putBack(HomeSetupState.Reason.STOCK_KEPT, true);
        // A second run on a TV where the helper is off now and another launcher is Home: neither changes the record.
        store.prepare(TVLAUNCHER, TVLAUNCHER + "/.MainActivity", TVLAUNCHER + "/.MainActivity", false,
                states(HELPER, PackageState.DISABLED, TVLAUNCHER, PackageState.ENABLED, LAUNCHERX,
                        PackageState.DISABLED));
        HomeSetupState second = store.read();
        assertEquals(PackageState.ENABLED, second.originalOf(HELPER));
        assertEquals(PackageState.ENABLED, second.originalOf(LAUNCHERX));
        assertEquals(PackageState.ENABLED, second.originalOf(TVLAUNCHER));
        assertEquals(LAUNCHERX_HOME, second.homeBefore());
        // The run's own choices are this run's.
        assertEquals(TVLAUNCHER, second.stock());
        assertFalse(second.helperOff());
        assertEquals(Journal.PREPARED, second.journal());
        assertNull("the earlier reason goes", second.reason());
        assertFalse(second.unseen());
    }

    @Test
    public void putBackKeepsTheJournalOpenWhenNotComplete() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, states());
        store.putBack(HomeSetupState.Reason.NOT_VERIFIED, false);
        assertEquals(Journal.PUTTING_BACK, store.read().journal());
        assertEquals(HomeSetupState.Reason.NOT_VERIFIED, store.read().reason());
        assertTrue(store.read().unseen());
        assertTrue(store.read().unfinished());
        store.putBack(HomeSetupState.Reason.NOT_VERIFIED, true);
        assertEquals(Journal.PUT_BACK, store.read().journal());
        assertFalse(store.read().unfinished());
        assertFalse(store.read().takenOver());
    }

    @Test
    public void resetKeepsTheOriginalState() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, states(HELPER, PackageState.ENABLED));
        store.reset();
        assertEquals(Journal.NONE, store.read().journal());
        assertEquals(PackageState.ENABLED, store.read().originalOf(HELPER));
        store.rememberCannot(true);
        assertTrue(store.read().cannot());
    }

    @Test
    public void aHelperThatCameBackLeavesNoRunAndRemembersCannotInOneWrite() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true,
                states(LAUNCHERX, PackageState.ENABLED, HELPER, PackageState.ENABLED));
        store.keyProved(42);
        store.helperSeenOff(7);
        byte[] before = stateBytes();
        HomeSetupState written = store.helperCameBack();
        assertFalse(java.util.Arrays.equals(before, stateBytes()));
        HomeSetupState state = store.read();
        assertEquals(written, state);
        assertEquals(Journal.NONE, state.journal());
        assertTrue(state.cannot());
        assertEquals(HomeSetupState.NONE, state.bootCount());
        assertFalse(state.unseen());
        assertNull(state.reason());
        assertFalse(state.unfinished());
        assertFalse(state.takenOver());
        // The original state and the key's proof are kept.
        assertEquals(PackageState.ENABLED, state.originalOf(HELPER));
        assertEquals(42, state.keyProvedAt());
        assertEquals(LAUNCHERX, state.stock());
    }

    @Test
    public void anUnreadableFileIsNotEmptyAndIsNotWrittenOver() throws IOException {
        String[] broken = {
                "", "{", "not json", "[]", "{}",
                "{\"journal\":\"WHATEVER\",\"helper_off\":true,\"packages\":{},\"unseen\":false,\"cannot\":false}",
                // A journal name this build does not know (the earlier draft's "taken over") is unreadable too.
                "{\"journal\":\"TAKEN_OVER\",\"stock\":\"" + LAUNCHERX + "\",\"helper_off\":true,\"packages\":{},"
                        + "\"boot_count\":5,\"unseen\":true,\"cannot\":false}",
                "{\"journal\":\"PUT_BACK\",\"stock\":\"" + LAUNCHERX + "\",\"helper_off\":true,\"packages\":{},"
                        + "\"unseen\":true,\"reason\":\"NOT_KEPT_AFTER_RESTART\",\"cannot\":false}",
                "{\"journal\":\"PREPARED\",\"helper_off\":true,\"packages\":{},\"unseen\":false,\"cannot\":false}",
                "{\"journal\":\"PREPARED\",\"stock\":\"com.example.launcher\",\"helper_off\":true,\"packages\":{},"
                        + "\"unseen\":false,\"cannot\":false}",
                "{\"journal\":\"PREPARED\",\"stock\":\"" + LAUNCHERX + "\",\"stock_home\":\"x; reboot\","
                        + "\"helper_off\":true,\"packages\":{},\"unseen\":false,\"cannot\":false}",
                "{\"journal\":\"PREPARED\",\"stock\":\"" + LAUNCHERX + "\",\"helper_off\":true,"
                        + "\"packages\":{\"bad name\":\"ENABLED\"},\"unseen\":false,\"cannot\":false}",
                "{\"journal\":\"PREPARED\",\"stock\":\"" + LAUNCHERX + "\",\"helper_off\":true,"
                        + "\"packages\":{\"" + HELPER + "\":\"MAYBE\"},\"unseen\":false,\"cannot\":false}",
        };
        for (String text : broken) {
            writeState(text);
            HomeSetupState state = store.read();
            assertEquals(text, HomeSetupState.UNREADABLE, state);
            assertFalse(text, state.readable());
            assertFalse(text, state.unfinished());
            try {
                store.journal(Journal.NONE);
                fail("written over an unreadable record: " + text);
            } catch (IOException expected) {
                assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), stateBytes());
            }
        }
        assertFalse(HomeSetupState.UNREADABLE.equals(HomeSetupState.EMPTY));
    }

    @Test
    public void discardDeletesOnlyAnUnreadableRecord() throws IOException {
        assertFalse("nothing there", store.discardUnreadable());
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, states(HELPER, PackageState.ENABLED));
        assertFalse("a readable record stays", store.discardUnreadable());
        assertEquals(Journal.PREPARED, store.read().journal());
        writeState("{cut");
        // Every other write still refuses it.
        for (int i = 0; i < 3; i++) {
            try {
                if (i == 0) store.reset();
                if (i == 1) store.seen();
                if (i == 2) store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, states());
                fail("written over an unreadable record");
            } catch (IOException expected) {
                assertArrayEquals("{cut".getBytes(StandardCharsets.UTF_8), stateBytes());
            }
        }
        assertTrue(store.discardUnreadable());
        assertEquals(HomeSetupState.EMPTY, store.read());
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, LAUNCHERX_HOME, true, states());
        assertEquals(Journal.PREPARED, store.read().journal());
    }

    @Test
    public void aFolderInPlaceOfTheFileIsUnreadableAndIsNotDiscarded() throws IOException {
        assertTrue(new File(dir, HomeSetupStore.STATE).mkdirs());
        try {
            store.discardUnreadable();
            fail("a folder discarded");
        } catch (IOException expected) {
            assertTrue(new File(dir, HomeSetupStore.STATE).isDirectory());
        }
    }

    @Test
    public void aFolderInPlaceOfTheFileIsUnreadable() {
        assertTrue(new File(dir, HomeSetupStore.STATE).mkdirs());
        assertEquals(HomeSetupState.UNREADABLE, store.read());
    }

    @Test
    public void aRecordWithEveryFieldSurvivesTheRoundTrip() throws IOException {
        store.prepare(LAUNCHERX, LAUNCHERX_HOME, "android/com.android.internal.app.ResolverActivity", true,
                states(LAUNCHERX, PackageState.ENABLED, HELPER, PackageState.ABSENT));
        store.keyProved(99);
        store.rememberCannot(true);
        store.putBack(HomeSetupState.Reason.HELPER_CAME_BACK, false);
        HomeSetupState before = store.read();
        HomeSetupState after = HomeSetupStore.readState(new File(dir, HomeSetupStore.STATE));
        assertEquals(before, after);
        assertEquals("android/com.android.internal.app.ResolverActivity", after.homeBefore());
        assertEquals(PackageState.ABSENT, after.originalOf(HELPER));
        assertEquals(HomeSetupState.Reason.HELPER_CAME_BACK, after.reason());
        assertTrue(after.cannot());
    }
}

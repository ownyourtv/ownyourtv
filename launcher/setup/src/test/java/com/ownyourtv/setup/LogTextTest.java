package com.ownyourtv.setup;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** What of an error message may reach the log. */
public class LogTextTest {
    @Test
    public void pathsAreLeftOut() {
        assertEquals("key: (path) (No such file or directory)",
                LogText.safe("key: /data/user/0/com.ownyourtv.launcher/files/adb/adbkey (No such file or directory)"));
        assertEquals("(path) -> (path): Permission denied", LogText.safe(
                "/data/user/0/x/no_backup/oytv-setup/state.json.tmp -> /data/user/0/x/no_backup/oytv-setup/state.json:"
                        + " Permission denied"));
        assertEquals("cannot open (path)", LogText.safe("cannot open C:\\Users\\someone\\AppData\\x.json"));
    }

    @Test
    public void componentsAndOrdinaryMessagesStay() {
        assertEquals("Read timed out", LogText.safe("Read timed out"));
        assertEquals("command: Connection lost while writing to device",
                LogText.safe("command: Connection lost while writing to device"));
        assertEquals("com.ownyourtv.launcher/com.gathin.tvhome.MainActivity",
                LogText.safe("com.ownyourtv.launcher/com.gathin.tvhome.MainActivity"));
    }

    @Test
    public void bannerAndLengthAndEmpty() {
        assertFalse(LogText.safe("failed: device::ro.product.model=x;features=y").contains("ro.product"));
        assertEquals("no message", LogText.safe(null));
        assertEquals("no message", LogText.of(new java.io.IOException("  ")));
        assertEquals("a b", LogText.safe("a\n  b"));
        assertEquals(LogText.MAX + 3, LogText.safe(new String(new char[400]).replace('\0', 'y')).length());
    }
}

package com.ownyourtv.update;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class UpdateConfigTest {
    @Test
    public void theContractsTimeouts() {
        UpdateConfig config = UpdateConfig.of("https://platform.example.com");
        assertEquals(6000, config.connectTimeoutMs());
        assertEquals(6000, config.readTimeoutMs());
        assertEquals(30_000, config.fileStallMs());
        assertEquals(16 * 1024, UpdateConfig.MAX_BODY_BYTES);
        assertEquals(32L * 1024 * 1024, UpdateConfig.MAX_FILE_BYTES);
    }

    @Test
    public void theAddressIsTrimmedWithoutTrailingSlashes() {
        UpdateConfig config = UpdateConfig.of("  http://192.168.1.50:8787//  ");
        assertEquals("http://192.168.1.50:8787", config.platform());
        assertTrue(config.enabled());
    }

    @Test
    public void noAddressIsNoUpdater() {
        for (String none : new String[]{null, "", "   ", "/"}) {
            UpdateConfig config = UpdateConfig.of(none);
            assertFalse(String.valueOf(none), config.enabled());
            assertEquals("", config.platform());
        }
    }

    @Test
    public void aTimeoutIsNeverZero() {
        int[][] bad = {{0, 1, 1}, {1, 0, 1}, {1, 1, 0}, {-1, 1, 1}};
        for (int[] t : bad) {
            try {
                new UpdateConfig("https://platform.example.com", t[0], t[1], t[2]);
                fail(t[0] + " " + t[1] + " " + t[2]);
            } catch (IllegalArgumentException expected) {
                // 0 would wait forever
            }
        }
    }
}

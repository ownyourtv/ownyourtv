package com.ownyourtv.launcher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A focused row of Launcher settings keeps room from the screen's edges: what is asked to be on screen, and the one
 * hook line in upstream's page, which nothing else would miss after a merge from upstream.
 */
public class SettingsFocusRoomTest {
    @Test public void theRowAndItsRoomAboveAndBelow() {
        assertArrayEquals(new int[]{0, -96, 1632, 104 + 48}, SettingsFocusRoom.wanted(1632, 104, 96, 48));
        assertArrayEquals("no room asked: the row alone", new int[]{0, 0, 388, 104},
                SettingsFocusRoom.wanted(388, 104, 0, 0));
        assertEquals(24, SettingsFocusRoom.ROOM_BELOW_DP);
        assertEquals("room for a group's heading above its row", 48, SettingsFocusRoom.ROOM_ABOVE_DP);
    }

    @Test public void thePageAsksForItOnceRightAfterItsContentIsSet() throws IOException {
        String page = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/gathin/tvhome/LauncherSettingsActivity.java")), StandardCharsets.UTF_8);
        String hook = "com.ownyourtv.launcher.SettingsFocusRoom.keep(this);";
        int at = page.indexOf(hook);
        assertTrue("the hook line", at >= 0 && page.indexOf(hook, at + 1) < 0);
        int content = page.indexOf("setContentView(R.layout.activity_launcher_settings);");
        assertTrue("after the content is set", content >= 0 && content < at);
    }
}

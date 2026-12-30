package com.ownyourtv.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The launcher's lines about Home's ad slot (the slot's fit, the focus) go out on the tag oytv-home, the tag the ad
 * SDK uses for its own lines about the slot, so that {@code adb logcat -s oytv-home} shows both. The launcher's
 * constant is held to that literal here; the SDK holds its own. This module's tests need nothing inside the SDK,
 * because the app is built against the SDK's published file, where everything but the public face is renamed.
 */
public class HomeLogTagTest {
    @Test public void theLauncherAndTheSdkLogHomesSlotOnOneTag() {
        // The ad SDK's own constant for this tag is held to the same literal on its side.
        assertEquals("oytv-home", HomeAdHost.LOG_TAG);
    }
}

package com.ownyourtv.update;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * The call's status mapping, path and body limit, without a socket. The HTTP exchange itself ({@link ReleaseApi#ask})
 * is thin and is checked against the stub and on the TV, not here.
 */
public class ReleaseApiTest {
    private static final String SHA = "9f2c".repeat(16);
    private static final String OFFER = "{\"code\":101,\"url\":\"https://files.example.com/ownyourtv-101.apk\","
            + "\"sha256\":\"" + SHA + "\"}";

    /** {@code base} with an unknown field added so that the whole body is exactly {@code bytes} long. */
    private static String sized(String base, int bytes) {
        String head = base.substring(0, base.length() - 1) + ",\"pad\":\"";
        int fill = bytes - head.length() - 2;
        char[] pad = new char[fill];
        Arrays.fill(pad, 'x');
        String out = head + new String(pad) + "\"}";
        assertEquals(bytes, out.length());
        return out;
    }

    @Test
    public void twoHundredWithAValidBodyIsAnOffer() {
        ReleaseAnswer answer = ReleaseApi.answer(200, OFFER);
        assertEquals(ReleaseAnswer.Kind.OFFER, answer.kind());
        assertEquals(101, answer.release().code());
        assertEquals(SHA, answer.release().sha256());
    }

    @Test
    public void twoHundredAndFourIsNothingWhateverItsBody() {
        assertEquals(ReleaseAnswer.Kind.NOTHING, ReleaseApi.answer(204, null).kind());
        assertEquals(ReleaseAnswer.Kind.NOTHING, ReleaseApi.answer(204, OFFER).kind());
        assertNull(ReleaseApi.answer(204, null).release());
    }

    @Test
    public void everyOtherStatusFails() {
        for (int status : new int[]{-1, 100, 201, 202, 206, 301, 302, 304, 307, 308, 400, 401, 403, 404, 409, 410,
                429, 500, 502, 503}) {
            assertEquals("status " + status, ReleaseAnswer.Kind.FAILED, ReleaseApi.answer(status, OFFER).kind());
        }
    }

    @Test
    public void aBrokenBodyFails() {
        for (String body : new String[]{null, "", "not json", "[1,2]", "{}", "{\"error\":\"bad_request\"}",
                "{\"code\":101}", OFFER.replace("101,", "100.5,"), OFFER.replace(SHA, SHA.toUpperCase())}) {
            assertEquals(String.valueOf(body), ReleaseAnswer.Kind.FAILED, ReleaseApi.answer(200, body).kind());
        }
    }

    @Test
    public void thePathCarriesOnlyTheApplicationTheCodeAndTheLevel() {
        assertEquals("/client/release?app=com.ownyourtv.launcher&code=100&sdk=34",
                ReleaseApi.path("com.ownyourtv.launcher", 100, 34));
        assertEquals("/client/release?app=a+b%26c%3Dd&code=1&sdk=26", ReleaseApi.path("a b&c=d", 1, 26));
        assertEquals("/client/release?app=x&code=2100000000&sdk=1", ReleaseApi.path("x", 2_100_000_000L, 1));
    }

    @Test
    public void argumentsNotAsDescribedMakeNoPath() {
        assertNull(ReleaseApi.path(null, 100, 34));
        assertNull(ReleaseApi.path("", 100, 34));
        assertNull(ReleaseApi.path("com.ownyourtv.launcher", 0, 34));
        assertNull(ReleaseApi.path("com.ownyourtv.launcher", 100, 0));
    }

    @Test
    public void noUpdaterOrABadArgumentFailsWithoutARequest() {
        // An empty platform, or arguments that make no path, never reach the network: there is nothing to connect to.
        assertEquals(ReleaseAnswer.Kind.FAILED, new ReleaseApi(UpdateConfig.of("")).ask("x", 1, 34).kind());
        assertEquals(ReleaseAnswer.Kind.FAILED, new ReleaseApi(UpdateConfig.of("  /")).ask("x", 1, 34).kind());
        assertEquals(ReleaseAnswer.Kind.FAILED, new ReleaseApi(UpdateConfig.of(null)).ask("x", 1, 34).kind());
        assertEquals(ReleaseAnswer.Kind.FAILED,
                new ReleaseApi(UpdateConfig.of("http://192.168.1.50:8787")).ask("", 1, 34).kind());
        assertEquals(ReleaseAnswer.Kind.FAILED,
                new ReleaseApi(UpdateConfig.of("ftp://192.168.1.50")).ask("x", 1, 34).kind());
    }

    @Test
    public void aBodyOfSixteenKilobytesIsReadAndOneByteMoreIsNot() throws Exception {
        String exactly = sized(OFFER, 16 * 1024);
        String read = ReleaseApi.readAtMost(new ByteArrayInputStream(exactly.getBytes(StandardCharsets.UTF_8)),
                UpdateConfig.MAX_BODY_BYTES);
        assertEquals(exactly, read);
        assertEquals(ReleaseAnswer.Kind.OFFER, ReleaseApi.answer(200, read).kind());
        String over = sized(OFFER, 16 * 1024 + 1);
        assertNull(ReleaseApi.readAtMost(new ByteArrayInputStream(over.getBytes(StandardCharsets.UTF_8)),
                UpdateConfig.MAX_BODY_BYTES));
    }
}

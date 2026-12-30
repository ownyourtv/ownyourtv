package com.ownyourtv.update;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class ReleaseTest {
    private static final String SHA = "0123456789abcdef".repeat(4);
    private static final String URL = "https://files.example.com/ownyourtv-101.apk";

    private static JSONObject offer() throws Exception {
        JSONObject json = new JSONObject();
        json.put("code", 101);
        json.put("url", URL);
        json.put("sha256", SHA);
        return json;
    }

    private static JSONObject with(String field, Object value) throws Exception {
        JSONObject json = offer();
        json.put(field, value);
        return json;
    }

    private static JSONObject without(String field) throws Exception {
        JSONObject json = offer();
        json.remove(field);
        return json;
    }

    @Test
    public void theContractsExample() throws Exception {
        Release release = Release.read(offer());
        assertNotNull(release);
        assertEquals(101, release.code());
        assertEquals(URL, release.url());
        assertEquals(SHA, release.sha256());
    }

    @Test
    public void unknownFieldsAreIgnored() throws Exception {
        JSONObject json = offer();
        json.put("name", "1.0.1");
        json.put("min_sdk", 26);
        json.put("notes", new JSONObject().put("en", "Fixes"));
        assertNotNull(Release.read(json));
    }

    @Test
    public void eachFieldIsRequired() throws Exception {
        for (String field : new String[]{"code", "url", "sha256"}) {
            assertNull(field, Release.read(without(field)));
            assertNull(field, Release.read(with(field, JSONObject.NULL)));
        }
        assertNull(Release.read(new JSONObject()));
    }

    @Test
    public void theCodeIsAWholeNumberFromOneTo2100000000() throws Exception {
        assertEquals(1, Release.read(with("code", 1)).code());
        assertEquals(2_100_000_000L, Release.read(with("code", 2_100_000_000)).code());
        assertEquals(2_100_000_000L, Release.read(with("code", 2_100_000_000L)).code());
        for (Object bad : new Object[]{0, -1, 2_100_000_001, 2_100_000_001L, Long.MAX_VALUE, 101.0, 101.5,
                "101", true}) {
            assertNull(String.valueOf(bad), Release.read(with("code", bad)));
        }
    }

    @Test
    public void theCodeAsTheServerWritesIt() throws Exception {
        assertEquals(2_100_000_000L, Release.read(new JSONObject("{\"code\":2100000000,\"url\":\"" + URL
                + "\",\"sha256\":\"" + SHA + "\"}")).code());
        assertNull(Release.read(new JSONObject("{\"code\":2100000001,\"url\":\"" + URL + "\",\"sha256\":\"" + SHA
                + "\"}")));
        assertNull(Release.read(new JSONObject("{\"code\":101.0,\"url\":\"" + URL + "\",\"sha256\":\"" + SHA
                + "\"}")));
        assertNull(Release.read(new JSONObject("{\"code\":1e2,\"url\":\"" + URL + "\",\"sha256\":\"" + SHA
                + "\"}")));
    }

    @Test
    public void theUrlIsAnAbsoluteHttpOrHttpsAddress() throws Exception {
        for (String good : new String[]{URL, "http://192.168.1.50:8787/files/ownyourtv-101.apk",
                "https://cdn.example.org/a/b.apk?sig=abc%20def&x=1", "HTTPS://files.example.com/x.apk",
                "https://files.example.com"}) {
            assertEquals(good, good, Release.read(with("url", good)).url());
        }
        for (Object bad : new Object[]{"", "files.example.com/x.apk", "/x.apk", "ftp://files.example.com/x.apk",
                "file:///sdcard/x.apk", "content://downloads/x.apk", "https:///x.apk", "https://",
                "https://files.example.com/a b.apk", "https://files.example.com/é.apk",
                "https://files.example.com/x.apk\n", "https://files.example.com/{x}.apk", 7}) {
            assertNull(String.valueOf(bad), Release.read(with("url", bad)));
        }
    }

    @Test
    public void theUrlCarriesNoUserInfo() throws Exception {
        for (String bad : new String[]{"https://user:pass@files.example.com/x.apk",
                "https://user@files.example.com/x.apk", "http://:pass@192.168.1.50:8787/x.apk",
                "https://@files.example.com/x.apk", "https://us%40er:p@files.example.com/x.apk"}) {
            assertNull(bad, Release.read(with("url", bad)));
        }
        // An @ after the host is part of the path or the query, not user info.
        assertNotNull(Release.read(with("url", "https://files.example.com/a@b.apk?by=x@y")));
    }

    @Test
    public void theUrlIsAtMost2048Characters() throws Exception {
        String head = "https://files.example.com/";
        String exactly = head + "a".repeat(2048 - head.length());
        assertEquals(2048, exactly.length());
        assertNotNull(Release.read(with("url", exactly)));
        assertNull(Release.read(with("url", exactly + "a")));
    }

    @Test
    public void theHashIsExactly64LowerCaseHexDigits() throws Exception {
        assertNotNull(Release.read(with("sha256", "f".repeat(64))));
        for (Object bad : new Object[]{"", SHA.substring(1), SHA + "0", SHA.toUpperCase(),
                "A" + SHA.substring(1), "g" + SHA.substring(1), " " + SHA.substring(1), 1234}) {
            assertNull(String.valueOf(bad), Release.read(with("sha256", bad)));
        }
    }

    @Test
    public void toStringNamesOnlyTheCode() throws Exception {
        assertEquals("Release{101}", Release.read(offer()).toString());
    }
}

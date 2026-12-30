package com.ownyourtv.update;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/** The call's path and status mapping, without a socket; the exchange itself is checked against the stub. */
public class UsageApiTest {
    private static final String APP = "com.ownyourtv.launcher";
    private static final String ID = "0123456789abcdef";

    private static UsageRules.Report report(String id, int checked, Integer used) {
        return new UsageRules.Report(id, checked, used);
    }

    @Test
    public void thePathCarriesTheAskerTheDaysAndTheReportsId() {
        assertEquals("/client/usage?app=com.ownyourtv.launcher&code=155&sdk=34&rd=-1&id=0123456789abcdef",
                UsageApi.path(APP, 155, 34, report(ID, -1, null)));
        assertEquals("/client/usage?app=com.ownyourtv.launcher&code=155&sdk=34&rd=20815&id=0123456789abcdef&ud=-1",
                UsageApi.path(APP, 155, 34, report(ID, 20_815, -1)));
        assertEquals("/client/usage?app=a+b%26c&code=1&sdk=26&rd=0&id=0123456789abcdef&ud=20814",
                UsageApi.path("a b&c", 1, 26, report(ID, 0, 20_814)));
    }

    @Test
    public void argumentsNotAsDescribedMakeNoPath() {
        assertNull(UsageApi.path(null, 155, 34, report(ID, -1, null)));
        assertNull(UsageApi.path(APP, 0, 34, report(ID, -1, null)));
        assertNull(UsageApi.path(APP, 155, 0, report(ID, -1, null)));
        for (String id : new String[]{null, "", "0123456789abcde", "0123456789abcdef0", "0123456789ABCDEF",
                "0123456789abcdeg"}) {
            assertNull(String.valueOf(id), UsageApi.path(APP, 155, 34, report(id, -1, null)));
        }
    }

    @Test
    public void twoHundredWithBothNumbersIsAnAnswer() {
        UsageApi.Answer answer = UsageApi.answer(200, "{\"day\":20815,\"ends\":3600,\"later\":true}");
        assertEquals(20_815, answer.day());
        assertEquals(3600, answer.endsSeconds());
        assertNotNull(UsageApi.answer(200, "{\"day\":0,\"ends\":1}"));
        assertNotNull(UsageApi.answer(200, "{\"day\":99999,\"ends\":86400}"));
    }

    @Test
    public void everyOtherStatusFails() {
        for (int status : new int[]{-1, 201, 204, 301, 302, 307, 400, 401, 403, 404, 405, 429, 500, 503}) {
            assertNull("status " + status, UsageApi.answer(status, "{\"day\":20815,\"ends\":3600}"));
        }
    }

    @Test
    public void aBrokenBodyFails() {
        for (String body : new String[]{null, "", "not json", "[1,2]", "{}", "{\"day\":20815}", "{\"ends\":3600}",
                "{\"day\":-1,\"ends\":3600}", "{\"day\":100000,\"ends\":3600}", "{\"day\":\"20815\",\"ends\":3600}",
                "{\"day\":20815.5,\"ends\":3600}", "{\"day\":20815,\"ends\":0}", "{\"day\":20815,\"ends\":86401}"}) {
            assertNull(String.valueOf(body), UsageApi.answer(200, body));
        }
    }

    @Test
    public void noUpdaterOrABadArgumentFailsWithoutARequest() {
        assertNull(new UsageApi(UpdateConfig.of("")).send(APP, 155, 34, report(ID, -1, null)));
        assertNull(new UsageApi(UpdateConfig.of("http://192.168.1.50:8787")).send("", 155, 34, report(ID, -1, null)));
        assertNull(new UsageApi(UpdateConfig.of("ftp://192.168.1.50")).send(APP, 155, 34, report(ID, -1, null)));
    }
}

package com.ownyourtv.setup;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The clean-up's pure rules (D.b step 3): the asset and the model match, the list, each guard, the read-back and the
 * put-back's lists. The guards' answers follow the formats the box and tools/disable.sh's tests give: the Home list as
 * the box printed it in check 0 (TvFactsReaderTest), {@code settings get} as Android prints it ({@code null} when
 * unset), and the TV-input loop's lines as tools/disable.sh reads them; the box's own answers to the clean-up's reads
 * are captured in its box check.
 */
public class CleanupRulesTest {
    static final String OURS = "com.ownyourtv.launcher";
    static final String TWILIGHT = "twilight";
    static final String AFMU0 = "MiTV-AFMU0";
    static final String ASSET = "src/main/assets/oytv-cleanup.json";

    /** A model of the asset's shape, small enough to read. */
    static final String SMALL = "{\"version\": 1, \"models\": [{\"folder\": \"xiaomi-mitv-afmu0\", \"device\": "
            + "\"twilight\", \"model\": \"MiTV-AFMU0\", \"packages\": [\"com.miui.tv.analytics\", "
            + "\"com.xiaomi.statistic\", \"com.google.android.marvin.talkback\", \"com.mitv.tvhome.atv\"], "
            + "\"family\": [{\"group\": \"casting\", \"label\": \"Casting to this TV (Mi cast, screen sharing)\", "
            + "\"packages\": [\"com.xiaomi.mitv.smartshare\", \"com.xiaomi.statistic\"]}, {\"group\": \"usb_media\", "
            + "\"label\": \"Photos and videos from USB\", \"packages\": [\"com.mitv.gallery\"]}], \"app_keys\": "
            + "[\"KEYCODE_BUTTON_3:com.google.android.youtube.tv\", \"KEYCODE_ALL_APPS:home\"]}]}";

    /** What the handler guard's line answers: Live TV opens channels, the TV's Settings opens Settings. */
    static final String HANDLERS = "1 activities found:\n"
            + "  Activity #0:\n"
            + "    priority=0 preferredOrder=0 match=0x208000 specificIndex=-1 isDefault=true\n"
            + "    com.google.android.tv/com.android.tv.MainActivity\n"
            + "==\n"
            + "2 activities found:\n"
            + "  Activity #0:\n"
            + "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            + "    com.android.tv.settings/.MainSettings\n"
            + "  Activity #1:\n"
            + "    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n"
            + "    com.mitv.tvhome.atv/.SettingsShortcut\n";

    static CleanupModels.Model small() {
        CleanupModels.Model model = CleanupModels.parse(SMALL).forTv(TWILIGHT, AFMU0);
        assertNotNull(model);
        return model;
    }

    // ---- the asset and the match ----

    @Test
    public void theRealAssetTagsTheTestBoxOnly() throws IOException {
        String text = new String(Files.readAllBytes(Paths.get(ASSET)), StandardCharsets.UTF_8);
        CleanupModels models = CleanupModels.parse(text);
        assertFalse("the asset parses", models.all().isEmpty());
        CleanupModels.Model box = models.forTv(TWILIGHT, AFMU0);
        assertNotNull(box);
        assertEquals("xiaomi-mitv-afmu0", box.folder());
        assertEquals("board 10e: the tested list switches off 15 apps", 15, box.packages().size());
        assertEquals(Arrays.asList("casting", "streaming", "usb_media"),
                Arrays.asList(box.family().get(0).id(), box.family().get(1).id(), box.family().get(2).id()));
        assertEquals("Casting to this TV (Mi cast, screen sharing)", box.family().get(0).label());
        assertTrue(box.appKeys().contains("KEYCODE_ALL_APPS:home"));
        for (CleanupModels.Model m : models.all()) {
            assertEquals(m.folder(), Collections.emptyList(), CleanupRules.core(m.allPackages()));
            assertFalse(m.allPackages().contains(OURS));
            assertFalse(m.allPackages().contains(StockLaunchers.SETUP_HELPER));
            for (String stock : StockLaunchers.KNOWN) assertFalse(m.allPackages().contains(stock));
        }
    }

    @Test
    public void bothDeviceAndModelMustMatchExactly() {
        CleanupModels models = CleanupModels.parse(SMALL);
        assertNotNull(models.forTv(TWILIGHT, AFMU0));
        assertNull(models.forTv(TWILIGHT, "MiTV-AFMU1"));
        assertNull(models.forTv("twilight2", AFMU0));
        assertNull(models.forTv("Twilight", AFMU0));
        assertNull(models.forTv(TWILIGHT, null));
        assertSame(models.forTv(TWILIGHT, AFMU0), models.byFolder("xiaomi-mitv-afmu0"));
        assertNull(models.byFolder("another"));
    }

    @Test
    public void anAssetNotAsWrittenTagsNothing() {
        for (String bad : new String[]{null, "", "not json", "{\"version\": 2, \"models\": []}",
                "{\"models\": []}", SMALL.replace("\"version\": 1", "\"version\": 2"),
                SMALL.replace("com.miui.tv.analytics", "com.miui.tv.analytics; reboot"),
                SMALL.replace("com.miui.tv.analytics", "com.miui.tv.analytics extra"),
                SMALL.replace("\"device\": \"twilight\", ", ""),
                SMALL.replace("\"label\": \"Photos and videos from USB\"", "\"label\": \" \""),
                SMALL.replace("\"app_keys\": ", "\"keys\": ")}) {
            assertTrue(String.valueOf(bad), CleanupModels.parse(bad).all().isEmpty());
        }
    }

    // ---- the list ----

    @Test
    public void theListIsTheTestedListAndOnlyTheTickedGroups() {
        CleanupModels.Model model = small();
        assertEquals(model.packages(), CleanupRules.wanted(model, Collections.emptyList()));
        assertEquals(Arrays.asList("com.miui.tv.analytics", "com.xiaomi.statistic",
                "com.google.android.marvin.talkback", "com.mitv.tvhome.atv", "com.xiaomi.mitv.smartshare"),
                CleanupRules.wanted(model, Collections.singletonList("casting")));
        assertEquals("an unknown group adds nothing", model.packages(),
                CleanupRules.wanted(model, Collections.singletonList("nothing")));
    }

    @Test
    public void theCorePatternRefusesWhatToolsDisableRefuses() {
        assertEquals(Arrays.asList("com.android.providers.settings", "android.ext.services", "com.cltv.mal",
                "com.android.permissioncontroller"),
                CleanupRules.core(Arrays.asList("com.android.providers.settings", "com.android.providers.calendar",
                        "android.ext.services", "com.cltv.mal", "com.cltv.fast", "com.android.permissioncontroller",
                        "com.android.location.fused.overlay", "com.miui.tv.analytics")));
    }

    @Test
    public void onlyEnabledPackagesThatAreNotOursAndCannotBeHomeAreCandidates() {
        TvFacts facts = new TvFacts(34, AFMU0, TWILIGHT, OURS + "/com.gathin.tvhome.MainActivity",
                Arrays.asList(OURS + "/com.gathin.tvhome.MainActivity", "com.mitv.tvhome.atv/.Launcher",
                        "com.android.tv.settings/.system.FallbackHome"),
                set("com.miui.tv.analytics", "com.mitv.tvhome.atv", "com.google.android.marvin.talkback", OURS),
                set("com.xiaomi.statistic", StockLaunchers.SETUP_HELPER),
                Collections.emptyList(), "0", null);
        List<String> wanted = Arrays.asList("com.miui.tv.analytics", "com.xiaomi.statistic", "com.not.installed",
                "com.mitv.tvhome.atv", "com.google.android.marvin.talkback", OURS, StockLaunchers.SETUP_HELPER);
        Set<String> home = CleanupRules.homePackages("activities found:\n"
                + "    " + OURS + "/com.gathin.tvhome.MainActivity\n"
                + "    com.mitv.tvhome.atv/.Launcher$Home\n"
                + "    com.android.tv.settings/.system.FallbackHome\n", OURS);
        assertEquals("a candidate whose class holds a $ counts too",
                set(OURS, "com.mitv.tvhome.atv", "com.android.tv.settings"), home);
        assertEquals("already off, not installed, a Home candidate, ours and the helper are left out",
                Arrays.asList("com.miui.tv.analytics", "com.google.android.marvin.talkback"),
                CleanupRules.candidates(wanted, facts, OURS, home));
    }

    @Test
    public void aHomeListWithoutOursWasNotAnswered() {
        assertNull(CleanupRules.homePackages("", OURS));
        assertNull(CleanupRules.homePackages(null, OURS));
        assertNull(CleanupRules.homePackages("    com.mitv.tvhome.atv/.Launcher\n", OURS));
    }

    // ---- the guards ----

    @Test
    public void whatTheViewerUsesIsKept() {
        Set<String> inUse = CleanupRules.inUse(
                "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService:"
                        + "com.ownyourtv.launcher/com.gathin.tvhome.InputKeyService",
                "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME",
                "com.google.android.apps.tv.dreamx/.service.Backdrop,com.android.dreams.basic/.Colors");
        assertEquals(set("com.google.android.marvin.talkback", OURS, "com.google.android.inputmethod.latin",
                "com.google.android.apps.tv.dreamx", "com.android.dreams.basic"), inUse);
        assertEquals("settings get prints null when unset", set(), CleanupRules.inUse("null\n", "null\n", "null"));
        assertEquals("an inner class", set("com.a.b"), CleanupRules.inUse("com.a.b/com.a.b.Outer$Inner", "null",
                "null"));
    }

    @Test
    public void theBoxsAnswersOfWhatTheViewerUses() {
        // Captured on the box (D.b step 3 box check, 7 Dec 2026).
        String afterPutBack = "\n";
        String fresh = "null\n";
        String helperOn = "com.ownyourtv.launcher/com.gathin.tvhome.InputKeyService\n";
        String keyboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME\n";
        String screensaver = "null\n";
        assertEquals("an empty value after our put-back: nothing in use from it",
                set("com.google.android.inputmethod.latin"), CleanupRules.inUse(afterPutBack, keyboard, screensaver));
        assertEquals(set("com.google.android.inputmethod.latin"), CleanupRules.inUse(fresh, keyboard, screensaver));
        assertEquals(set(OURS, "com.google.android.inputmethod.latin"),
                CleanupRules.inUse(helperOn, keyboard, screensaver));
        assertEquals("blank is empty", set(), CleanupRules.inUse("   ", "null", ""));
    }

    @Test
    public void aReadOfWhatTheViewerUsesThatFailedOrIsNotAListStopsTheGuard() {
        String talkBack = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService";
        assertNull("a failed read", CleanupRules.inUse(null, "null", "null"));
        assertEquals("TalkBack listed: kept", set("com.google.android.marvin.talkback"),
                CleanupRules.inUse(talkBack, "", "null"));
        assertNull("not a component", CleanupRules.inUse(talkBack, "not a component", "null"));
        assertNull(CleanupRules.inUse(talkBack, "null", "$(reboot)/x"));
        assertNull(CleanupRules.inUse(talkBack + ":", "null", "null"));
    }

    @Test
    public void theInputsAndSettingsAppsAreKept() {
        assertEquals(set("com.google.android.tv", "com.android.tv.settings", "com.mitv.tvhome.atv"),
                CleanupRules.handlers(HANDLERS));
        assertNull("no Settings app answered: the guard could not run", CleanupRules.handlers("==\n"));
        assertNull("no split line", CleanupRules.handlers("    com.google.android.tv/com.android.tv.MainActivity\n"));
        assertNull(CleanupRules.handlers(""));
        assertNull(CleanupRules.handlers(null));
        assertEquals("a handler whose class holds a $ is kept, as disable.sh's NAME_RE takes it",
                set("com.vendor.input", "com.android.tv.settings"),
                CleanupRules.handlers("    com.vendor.input/com.vendor.input.Main$Channel\n==\n"
                        + "    com.android.tv.settings/.MainSettings\n"));
    }

    @Test
    public void theTvInputLoopKeepsFlaggedHungAndUnreadablePackages() {
        List<String> asked = Arrays.asList("com.mediatek.tvinput", "com.a.hung", "com.a.nochk", "com.a.passes");
        String answer = "com.mediatek.tvinput\r\nHUNG com.a.hung\nNOCHK com.a.nochk\nNOCHK com.not.asked\ngarbage\n";
        assertEquals(set("com.mediatek.tvinput", "com.a.hung", "com.a.nochk"),
                CleanupRules.tvInputKept(answer, asked));
        assertEquals(set(), CleanupRules.tvInputKept("", asked));
    }

    @Test
    public void thePlanLeavesOutEveryKeptPackageInOrder() {
        List<String> candidates = Arrays.asList("a.one", "a.two", "a.three", "a.four", "a.five");
        assertEquals(Arrays.asList("a.one", "a.five"),
                CleanupRules.plan(candidates, set("a.two"), set("a.three"), set("a.four")));
    }

    // ---- the read-back and the put-back ----

    @Test
    public void onlyTheDisabledListCounts() {
        assertEquals(Arrays.asList("a.one", "a.three"),
                CleanupRules.off(Arrays.asList("a.one", "a.two", "a.three"), set("a.three", "a.one", "b.other")));
    }

    @Test
    public void ourHelpersLeaveTheCurrentListAndEveryOtherEntryStays() {
        List<String> helpers = Arrays.asList(OURS + "/com.gathin.tvhome.InputKeyService",
                OURS + "/com.gathin.tvhome.HomeKeyService");
        assertEquals(Arrays.asList("com.google.android.marvin.talkback/.TalkBackService",
                "com.example.app/com.example.app.Outer$Inner"),
                CleanupRules.withoutHelpers("com.google.android.marvin.talkback/.TalkBackService:"
                        + OURS + "/com.gathin.tvhome.InputKeyService:com.example.app/com.example.app.Outer$Inner:"
                        + OURS + "/com.gathin.tvhome.HomeKeyService\n", helpers));
        assertEquals(Collections.emptyList(),
                CleanupRules.withoutHelpers(OURS + "/com.gathin.tvhome.InputKeyService", helpers));
        assertNull("not listed: nothing to write", CleanupRules.withoutHelpers("com.a.b/.C", helpers));
        assertNull(CleanupRules.withoutHelpers("null", helpers));
        assertNull(CleanupRules.withoutHelpers("", helpers));
        assertTrue(CleanupRules.listed("com.a.b/.C:" + helpers.get(0), helpers.get(0)));
        assertFalse(CleanupRules.listed("com.gathin.tvhome/com.gathin.tvhome.InputKeyService", helpers.get(0)));
    }

    @Test
    public void withoutNotesThePutBackSwitchesOnEveryAppOfTheModelThatIsOff() {
        // As tools/restore.sh without a record: whoever switched it off; never the stock launcher or the helper.
        CleanupModels.Model model = small();
        assertEquals(Arrays.asList("com.miui.tv.analytics", "com.xiaomi.statistic", "com.mitv.gallery"),
                CleanupRules.withoutNotes(model, set("com.miui.tv.analytics", "com.xiaomi.statistic",
                        "com.mitv.gallery", "com.google.android.apps.tv.launcherx", StockLaunchers.SETUP_HELPER,
                        "com.other.app")));
        assertEquals("no tagged model: nothing", Collections.emptyList(),
                CleanupRules.withoutNotes(null, set("com.miui.tv.analytics")));
    }

    @Test
    public void theAppKeysAreTheModels() {
        assertEquals(Arrays.asList("KEYCODE_BUTTON_3:com.google.android.youtube.tv", "KEYCODE_ALL_APPS:home"),
                small().appKeys());
    }

    static Set<String> set(String... names) {
        return new LinkedHashSet<>(Arrays.asList(names));
    }
}

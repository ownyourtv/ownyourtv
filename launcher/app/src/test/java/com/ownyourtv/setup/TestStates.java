package com.ownyourtv.setup;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records for the app's JVM tests of "Set up as Home". The record's constructor is the module's own (its store makes
 * them from {@code state.json}), and the store's JSON is Android's stub on the JVM, so this test-only helper sits in
 * the module's package. Test sources only; never in the APK.
 */
public final class TestStates {
    public static final String STOCK = "com.google.android.apps.tv.launcherx";

    private TestStates() {
    }

    /** A readable record of a run with {@code journal}, the setup helper on before it, boot 5. */
    public static HomeSetupState of(HomeSetupState.Journal journal, boolean unseen) {
        return of(journal, unseen, null);
    }

    public static HomeSetupState of(HomeSetupState.Journal journal, boolean unseen, HomeSetupState.Reason reason) {
        Map<String, HomeSetupState.PackageState> original = new LinkedHashMap<>();
        original.put(STOCK, HomeSetupState.PackageState.ENABLED);
        original.put(StockLaunchers.SETUP_HELPER, HomeSetupState.PackageState.ENABLED);
        return new HomeSetupState(true, journal, STOCK, STOCK + "/.MainActivity", STOCK + "/.MainActivity", true,
                original, 5, HomeSetupState.NONE, unseen, reason, false);
    }

    /** No run, and "Cannot" remembered. */
    public static HomeSetupState cannot() {
        return new HomeSetupState(true, HomeSetupState.Journal.NONE, null, null, null, false, new LinkedHashMap<>(),
                HomeSetupState.NONE, HomeSetupState.NONE, false, null, true);
    }

    /** {@code state} marked seen. */
    public static HomeSetupState seen(HomeSetupState state) {
        return state.seen();
    }

    /** The test box's tagged model (D.b step 3): a list of 15, three family groups, its remote's app buttons. */
    public static CleanupModels.Model model() {
        List<String> list = new java.util.ArrayList<>();
        for (int i = 1; i <= 15; i++) list.add("com.example.app" + i);
        return new CleanupModels.Model("xiaomi-mitv-afmu0", "twilight", "MiTV-AFMU0", list, Arrays.asList(
                new CleanupModels.Group("casting", "Casting to this TV (Mi cast, screen sharing)",
                        Collections.singletonList("com.xiaomi.mitv.smartshare")),
                new CleanupModels.Group("streaming", "Disney+, HBO Max and YouTube Music",
                        Collections.singletonList("com.disney.disneyplus")),
                new CleanupModels.Group("usb_media", "Photos and videos from USB",
                        Collections.singletonList("com.mitv.gallery"))),
                Arrays.asList("KEYCODE_BUTTON_3:com.google.android.youtube.tv", "KEYCODE_ALL_APPS:home"));
    }

    /** The clean-up offered for {@link #model()}. */
    public static CleanupState offered() {
        return CleanupState.offer("xiaomi-mitv-afmu0");
    }

    /** The clean-up started with one package, its switch-off not sent. */
    public static CleanupState started() {
        return offered().started(Collections.emptyList(), Collections.singletonList("com.example.app1"));
    }

    /** The clean-up done: {@code off} switched off, {@code refused} stayed on. */
    public static CleanupState cleaned(int off, int refused) {
        return started().sent("com.example.app1").done(off, refused);
    }

    /** {@code cleanup} with its journal at {@code journal}. */
    public static CleanupState cleanup(CleanupState cleanup, CleanupState.Journal journal) {
        return cleanup.journal(journal);
    }

    /** Put back without a readable record. */
    public static CleanupState notesLost() {
        return CleanupState.putBackWithoutNotes();
    }

    /** A takeover decision for the stock launcher, as the rules make it. */
    public static HomeSetupRules.Go go(boolean helperOff, boolean helperDisabled) {
        return new HomeSetupRules.Go(STOCK, STOCK + "/.MainActivity", helperOff, helperDisabled);
    }

    /** The rules' decision to go on with {@link #go}. */
    public static HomeSetupRules.Decision decision(boolean helperOff) {
        return HomeSetupRules.Decision.go(go(helperOff, false));
    }
}

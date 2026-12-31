package com.ownyourtv.launcher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The launcher's half of the wiring of the divided dialog queue that the rule classes cannot hold, read from its
 * source, since {@link HomeDialogs} needs a running Android: when it starts watching its dialogs' lifecycle, that each
 * start checks and marks in one call, the order Home's resume keeps, which entry of the SDK's public face
 * ({@link com.ownyourtv.sdk.OwnYourTvSdk}) the launcher asks each question of, the host's two answers, the single
 * opener of the launcher's dialogs, Home's hook lines, the order of "Home in front", and Home's moments passed on to the
 * SDK's face. The SDK's half (each entry of the face passed on to its own entry inside the SDK, the SDK's own opener)
 * is the SDK's DialogQueueWiringTest, in the SDK's tests. This module's tests read none of the SDK's source and need
 * nothing inside the SDK, because the app is to be built against the SDK's published file, where everything but the
 * public face is renamed. Where a test here names an entry of the face, the SDK's test holds the same name on its
 * side. The rule classes are tested without their source (HomeDialogRulesTest here, the SDK's own in the SDK).
 */
public class DialogQueueWiringTest {
    private static final String DIR = "src/main/java/com/ownyourtv/launcher/";
    private static final String MAIN_ACTIVITY = "src/main/java/com/gathin/tvhome/MainActivity.java";

    /** A launcher file of this module. */
    private static String source(String name) throws IOException {
        return new String(Files.readAllBytes(Paths.get(DIR + name + ".java")), StandardCharsets.UTF_8);
    }

    /** The body of the method whose declaration starts with {@code signature}, braces matched. */
    private static String body(String source, String signature) {
        int at = source.indexOf(signature);
        assertTrue("no " + signature, at >= 0);
        int open = source.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            if (c == '}' && --depth == 0) return source.substring(open + 1, i);
        }
        throw new AssertionError("unbalanced " + signature);
    }

    private static String firstStatement(String body) {
        return body.trim().split(";", 2)[0].trim();
    }

    /**
     * Behaviour 7: the launcher watches for its dialogs before it starts the first one, at each of its entries, and its
     * watch starts the SDK's first (the SDK's test holds that the face's watchPages is the SDK's own watch, and that
     * the SDK's entries watch too).
     */
    @Test public void eachSideWatchesItsDialogsBeforeItCanStartOne() throws IOException {
        String launcher = source("HomeDialogs");
        for (String entry : new String[]{"public static void showIfNeeded(Activity home)",
                "static void updateWaiting(Activity home)",
                "private static void start(Activity from, HomeDialogRules.Dialog dialog)"}) {
            assertTrue(entry, firstStatement(body(launcher, entry)).startsWith("track("));
        }
        String track = body(launcher, "private static void track(Activity any)");
        // The SDK's DialogQueueWiringTest holds the face's "public static void watchPages(Activity any)" on its side.
        assertEquals("the SDK's watch first, before the launcher's own returns early", "OwnYourTvSdk.watchPages(any)",
                firstStatement(track));
    }

    /**
     * Behaviour 8: the launcher checks and marks a start in one call, in the turn that starts the activity (the SDK's
     * test holds the same of the SDK's own start).
     */
    @Test public void eachStartIsCheckedAndMarkedInOneCall() throws IOException {
        String start = body(source("HomeDialogs"),
                "private static void start(Activity from, HomeDialogRules.Dialog dialog)");
        // The launcher's own rules: startNow checks and marks; their mayStart only checks.
        assertTrue(start.contains("if (!rules.startNow(dialog)) return;"));
        assertFalse(start.contains("rules.mayStart("));
        assertTrue(start.indexOf("rules.startNow(") < start.indexOf("from.startActivity("));
    }

    /**
     * Behaviours 9 and 12: Home's resume starts Set up as Home and gives the SDK no turn when it is due, its start
     * refused or not; it never starts the update dialog.
     */
    @Test public void homesResumeGivesTheSdkItsTurnOnlyWhenNothingOfTheLaunchersIsDue() throws IOException {
        String resume = body(source("HomeDialogs"), "public static void showIfNeeded(Activity home)");
        String homeSetup = resume.substring(resume.indexOf("case HOME_SETUP:"), resume.indexOf("case SDK:"));
        assertFalse(homeSetup.contains("OwnYourTvSdk"));
        assertTrue("Set up as Home is started", homeSetup.contains("start(home, HomeDialogRules.Dialog.HOME_SETUP);"));
        assertTrue(homeSetup.indexOf("start(") < homeSetup.indexOf("break;"));
        String sdk = resume.substring(resume.indexOf("case SDK:"), resume.indexOf("case NOTHING:"));
        // The SDK's DialogQueueWiringTest holds the face's "public static void offerPageOverHome(Activity home)".
        assertTrue(sdk.contains("OwnYourTvSdk.offerPageOverHome(home)"));
        assertEquals("one turn for the SDK", 1, resume.split("OwnYourTvSdk\\.", -1).length - 1);
        assertFalse("never the update dialog at a resume", resume.contains("UPDATE"));
    }

    /**
     * The host's two answers to the SDK are the launcher's queue's own, each from its own entry (the SDK's test holds
     * that each reaches its own parameter of the SDK's rules, as host.dialogOpenOrOnItsWay() and host.dialogDue(home)).
     */
    @Test public void theLaunchersAnswersReachTheirOwnParameters() throws IOException {
        String host = source("LauncherHost");
        // The same two names, dialogOpenOrOnItsWay and dialogDue, are held on the SDK's side by its test.
        assertEquals("return HomeDialogs.dialogOpenOrOnItsWay()",
                firstStatement(body(host, "public boolean dialogOpenOrOnItsWay()")));
        assertEquals("return HomeDialogs.dialogDue(context)",
                firstStatement(body(host, "public boolean dialogDue(Context context)")));
    }

    /**
     * The launcher's questions to the SDK, as HomeDialogs really asks them: each answer from its own entry of the
     * SDK's face (an "open" answered with "on its way" would let the update open over an open page). The SDK's test
     * holds that each of those entries of the face is the SDK's own.
     */
    @Test public void theLauncherAsksEachQuestionOfItsOwnEntry() throws IOException {
        String launcher = source("HomeDialogs");
        String adapter = body(launcher, "private static HomeDialogRules.Sdk sdk(Context context)");
        // The SDK's DialogQueueWiringTest holds the face's pageOpenOrOnItsWay, pageDueOverHome and pageOnItsWay.
        assertEquals("return OwnYourTvSdk.pageOpenOrOnItsWay()",
                firstStatement(body(adapter, "public boolean pageOpenOrOnItsWay()")));
        assertEquals("return OwnYourTvSdk.pageDueOverHome(context)",
                firstStatement(body(adapter, "public boolean pageDueOverHome()")));
        assertEquals("return rules.onItsWay(OwnYourTvSdk.pageOnItsWay())",
                firstStatement(body(launcher, "static boolean pageOnItsWay()")));
        assertTrue(body(launcher, "static void updateWaiting(Activity home)").contains("sdk(home)"));
    }

    /** Home's five hook lines in upstream's MainActivity reach HomeDialogs (a revert to the earnings alone fails). */
    @Test public void homesHookLinesCallHomeDialogs() throws IOException {
        String home = new String(Files.readAllBytes(Paths.get(MAIN_ACTIVITY)), StandardCharsets.UTF_8);
        for (String line : new String[]{
                "        if (startPending == null) HomeDialogs.showIfNeeded(this);",
                "        if (startPending == null) HomeDialogs.get(this).homeResumed(this);",
                "        if (event.getAction() == KeyEvent.ACTION_DOWN) HomeDialogs.get(this).homeKeyPressed(this);"}) {
            assertEquals(line, 1, home.split(Pattern.quote(line), -1).length - 1);
        }
        String pause = "        HomeDialogs.get(this).homePaused(this);";
        assertEquals("onPause and onDestroy", 2, home.split(Pattern.quote(pause), -1).length - 1);
        assertTrue(body(home, "protected void onPause()").contains(pause.trim()));
        assertTrue(body(home, "protected void onDestroy()").contains(pause.trim()));
        for (String moment : new String[]{"homeResumed", "homePaused", "homeKeyPressed", "offerPageOverHome"}) {
            assertFalse("Home's moments go through HomeDialogs only", home.contains("OwnYourTvSdk." + moment));
        }
    }

    /**
     * A computer's install: MainActivity hands every start over before it does anything else with it (an intent that asks
     * for the settings page returns early), tells a Home made again from its saved state from a start, and asks before
     * each thing Home itself opens with no key pressed. The extra's name is what PROMPT.md, the typed commands and the
     * install scripts send, whatever the app's id; one class knows it.
     */
    @Test public void aComputersInstallReachesTheQueueAndHoldsWhatHomeOpensByItself() throws IOException {
        assertEquals("com.ownyourtv.launcher.COMPUTER_INSTALL", HomeDialogs.EXTRA_COMPUTER_INSTALL);
        String home = new String(Files.readAllBytes(Paths.get(MAIN_ACTIVITY)), StandardCharsets.UTF_8);
        assertFalse("read in one class", home.contains("COMPUTER_INSTALL"));
        assertTrue("before anything can open", body(home, "protected void onCreate(Bundle savedInstanceState)").trim()
                .startsWith("super.onCreate(savedInstanceState);\n"
                        + "        HomeDialogs.homeStarted(getIntent(), savedInstanceState != null);"));
        assertTrue("before the early returns", body(home, "protected void onNewIntent(Intent intent)").trim()
                .startsWith("super.onNewIntent(intent);\n        HomeDialogs.homeStarted(intent, false);"));
        assertTrue("the boot's app", body(home, "protected void onResume()")
                .contains("if (HomeDialogs.holdsHome(this)) {"));
        assertEquals("the app on wake", "if (HomeDialogs.holdsHome(this)) return",
                firstStatement(body(home, "private void openStartAppOnWake()")));
        assertEquals("the question about another app's card", "if (HomeDialogs.computerInstall()) return",
                firstStatement(body(home, "private void showCardPrompt()")));
        assertTrue("the idle clock", home.contains("showIdleClock = () -> { if (HomeDialogs.computerInstall()) "
                + "restartIdleClock(); else startActivity(new Intent(this, ClockActivity.class)); };"));
        assertFalse("Setup's hold is asked through the queue", home.contains("HomeSetup.get("));

        String launcher = source("HomeDialogs");
        assertEquals("a run's safe point", "if (rules.computerInstall()) return false",
                firstStatement(body(launcher, "static boolean openHomeSetupOverHome()")));
        assertEquals("return rules.computerInstall() || HomeSetup.get(context).holdsHome()",
                firstStatement(body(launcher, "public static boolean holdsHome(Context context)")));
        assertFalse("the settings row's press is never held", body(launcher,
                "static void openHomeSetup(Activity from, boolean putBack)").contains("computerInstall"));
        assertFalse(body(launcher, "private static void start(Activity from, HomeDialogRules.Dialog dialog)")
                .contains("computerInstall"));
        // Who is Home is asked once, with what is due, and every look at what is due ends the install once it is ours.
        assertEquals("each look at what is due goes through due()", 1, launcher.split("setup\\.due\\(\\)", -1).length - 1);
        assertTrue(body(launcher, "private static HomeSetupDue.Due due(HomeSetup setup)")
                .contains("if (setup.oursIsHome()) rules.oursBecameHome();"));
        assertTrue(body(launcher, "public static void showIfNeeded(Activity home)")
                .contains("rules.atResume(due(setup))"));
        assertTrue(body(launcher, "static void updateWaiting(Activity home)")
                .contains("() -> due(HomeSetup.get(home))"));
        assertEquals("return rules.dialogDue(due(HomeSetup.get(context)))",
                firstStatement(body(launcher, "static boolean dialogDue(Context context)")));
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            files.filter(path -> path.toString().endsWith(".java")).forEach(path -> {
                try {
                    boolean named = new String(Files.readAllBytes(path), StandardCharsets.UTF_8)
                            .contains("\"com.ownyourtv.launcher.COMPUTER_INSTALL\"");
                    assertEquals(path.toString(), path.endsWith("HomeDialogs.java"), named);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    /**
     * Single owners: HomeDialogs alone starts the launcher's two dialogs (the SDK's test holds that no file of the SDK
     * starts them).
     */
    @Test public void eachDialogHasOneOpener() throws IOException {
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java"))) {
            files.filter(path -> path.toString().endsWith(".java")).forEach(path -> {
                String name = path.getFileName().toString();
                String text;
                try {
                    text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
                boolean starts = text.contains("HomeSetupActivity.class") || text.contains("UpdatePromptActivity.class");
                assertEquals(name, name.equals("HomeDialogs.java"), starts);
            });
        }
    }

    /**
     * Home's moments reach the SDK's face as before: the same moment, the same Home, after the launcher's flag. The
     * SDK's test holds that each moment of the face is the earnings' own.
     */
    @Test public void homesMomentsArePassedOnToTheEarnings() throws IOException {
        String launcher = source("HomeDialogs");
        // The SDK's DialogQueueWiringTest holds the face's homeResumed, homePaused and homeKeyPressed on its side.
        String[][] moments = {{"public void homeResumed(Activity home)", "rules.homeResumed(home)",
                "OwnYourTvSdk.homeResumed(home)"},
                {"public void homePaused(Activity home)", "rules.homePaused(home)",
                "OwnYourTvSdk.homePaused(home)"},
                {"public void homeKeyPressed(Activity home)", "rules.keyPressed(home)",
                "OwnYourTvSdk.homeKeyPressed(home)"}};
        for (String[] moment : moments) {
            String body = body(launcher, moment[0]);
            assertTrue(moment[0], body.indexOf(moment[1]) >= 0 && body.indexOf(moment[1]) < body.indexOf(moment[2]));
        }
    }

    /**
     * "Home in front" is three calls in today's order: the SDK's slot is told at Home first (before the boot's app may
     * be opened), then the queue's turn and the earnings' moment (only when Home stays), and the slot's resume last.
     * HomeAdHost passes each straight to its own entry of the SDK's slot.
     */
    @Test public void homeInFrontKeepsItsOrder() throws IOException {
        String home = new String(Files.readAllBytes(Paths.get(MAIN_ACTIVITY)), StandardCharsets.UTF_8);
        String resume = body(home, "protected void onResume()");
        String[] order = {"adHost.atHome();", "HomeDialogs.showIfNeeded(this);",
                "HomeDialogs.get(this).homeResumed(this);", "adHost.onResume();"};
        int last = -1;
        for (String call : order) {
            int at = resume.indexOf(call);
            assertTrue(call + " after the one before", at > last);
            assertEquals(call + " once", at, resume.lastIndexOf(call));
            last = at;
        }
        String host = source("HomeAdHost");
        assertEquals("home.atHome()", body(host, "public void atHome()").trim().replace(";", ""));
        assertEquals("home.onResume()", body(host, "public void onResume()").trim().replace(";", ""));
    }
}

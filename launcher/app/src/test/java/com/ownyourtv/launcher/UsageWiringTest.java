package com.ownyourtv.launcher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * "A key pressed on Home has the use reported once a day", as far as it is wiring that needs a running Android and so
 * is read from the source: the hook line in upstream's file, which nothing else would miss after a merge from upstream;
 * that the main process only reads, and only at Home's resume; and that the job makes the usage report and no update
 * run. When a key schedules the job, and what a report says, is the update module's, and is tested there.
 */
public class UsageWiringTest {
    private static final String DIR = "src/main/java/com/ownyourtv/launcher/";
    private static final String MAIN_ACTIVITY = "src/main/java/com/gathin/tvhome/MainActivity.java";

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** The part of {@code text} that starts at {@code from} and ends before the next {@code to}. */
    private static String part(String text, String from, String to) {
        int start = text.indexOf(from);
        int end = text.indexOf(to, start + from.length());
        assertTrue(from + " ... " + to, start >= 0 && end > start);
        return text.substring(start, end);
    }

    /**
     * A key going down on Home, before anything there can take it. Not onUserInteraction, which Android also calls
     * when Home leaves the screen with no key pressed.
     */
    @Test public void aKeyPressedOnHomeReachesTheRuleThroughOneHookLine() throws IOException {
        String home = read(MAIN_ACTIVITY);
        String call = "HomeUpdate.keyAtHome(";
        assertEquals("one hook line", home.indexOf(call), home.lastIndexOf(call));
        String beforeAnyReturn = part(home, "public boolean dispatchKeyEvent(KeyEvent event) {", "return ");
        assertTrue(beforeAnyReturn.contains("if (event.getAction() == KeyEvent.ACTION_DOWN) "
                + "com.ownyourtv.launcher.HomeUpdate.keyAtHome(this);"));
        String key = part(read(DIR + "HomeUpdate.java"), "public static void keyAtHome(Context context) {", "\n    }");
        assertTrue("the rule first", key.contains(
                "if (!UsageRules.keySchedulesUse(counted, useScheduled, System.currentTimeMillis())) return;"));
        assertTrue(key.indexOf("useScheduled = true;") < key.indexOf("UpdateJob.scheduleUsed("));
        assertFalse("no file at a key", key.contains("UsageStore"));
    }

    /** The read is the one Home's resume makes off the main thread, after the "no updater" answer. */
    @Test public void howTheTvWasCountedIsReadAtHomesResume() throws IOException {
        String source = read(DIR + "HomeUpdate.java");
        String atHome = part(source, "public static void atHome(Activity home)", "\n    }\n");
        int noUpdater = atHome.indexOf("if (!enabled(app)) {");
        int offMain = atHome.indexOf("reader.execute(() -> {");
        int read = atHome.indexOf("UsageState usage = UsageStore.view(dir).read();");
        assertTrue(noUpdater >= 0 && noUpdater < offMain && offMain < read);
        String told = part(atHome, "main.post(() -> {", "});");
        assertTrue(told.contains("counted = usage;") && told.contains("useScheduled = false;"));
        assertEquals("the only read", source.indexOf("UsageStore.view("), source.lastIndexOf("UsageStore.view("));
    }

    @Test public void theJobReportsTheUseAndRunsNoUpdate() throws IOException {
        String job = read(DIR + "UpdateJob.java");
        assertTrue(job.contains("static final int USED_ID = 0x0a26;"));
        assertTrue(job.contains("private static final String USED = \"USED\";"));
        String schedule = part(job, "static void scheduleUsed(Context context) {", "\n    }");
        assertTrue("skipped while one is pending", schedule.indexOf("if (pending(context, USED_ID)) return;") >= 0
                && schedule.indexOf("if (pending(context, USED_ID)) return;") < schedule.indexOf("schedule(context, "));
        assertTrue(schedule.contains(
                "builder(context, USED_ID, USED).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)"));
        assertTrue("told apart before the update runs' triggers", part(job,
                "public boolean onStartJob(JobParameters params) {", "UpdateRules.Trigger trigger = trigger(params);")
                .contains("if (params.getJobId() == USED_ID) return reportUse(params);"));
        String run = part(job, "private boolean reportUse(JobParameters params) {", "\n    }\n");
        assertTrue(run.contains("if (!HomeUpdate.enabled(this)) return false;"));
        assertTrue(run.contains("Usage.reportUse(app, HomeUpdate.config(app), HomeUpdate.dir(app));"));
        assertFalse(run.contains("Updater.run(") || run.contains("UpdateRetryRules"));
    }

    /** No two of the jobs share an id, and none takes the two that are not theirs (the ad SDK's, and a retired one). */
    @Test public void everyJobHasAnIdOfItsOwn() throws IOException {
        Matcher id = Pattern.compile("static final int [A-Z]+_ID = (0x[0-9a-f]+);")
                .matcher(read(DIR + "UpdateJob.java"));
        Set<String> ids = new HashSet<>();
        while (id.find()) assertTrue(id.group(1) + " twice", ids.add(id.group(1)));
        assertEquals(6, ids.size());
        assertFalse(ids.contains("0x0a24") || ids.contains("0x0a1f"));
    }
}

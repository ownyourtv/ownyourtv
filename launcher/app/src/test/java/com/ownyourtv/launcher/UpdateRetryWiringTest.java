package com.ownyourtv.launcher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * "An update that is already downloaded is tried about a minute after Home left the screen", as far as it is wiring
 * that needs a running Android and so is read from the source: the two hook lines in upstream's files (Home's pause,
 * and the start of the launcher's clock screensaver, which the sponsored one extends), which nothing else would miss
 * after a merge from upstream; and that the two jobs and the end of every run go through
 * {@link UpdateRetryRules}, where what is decided is tested. What a run does when it comes is the update module's, and
 * is tested there.
 */
public class UpdateRetryWiringTest {
    private static final String DIR = "src/main/java/com/ownyourtv/launcher/";
    private static final String MAIN_ACTIVITY = "src/main/java/com/gathin/tvhome/MainActivity.java";
    private static final String CLOCK = "src/main/java/com/gathin/tvhome/ClockDream.java";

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

    private static int count(String text, String what) {
        int found = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length())) found++;
        return found;
    }

    /** Home's pause is the one place that schedules the try, and a build with no updater does nothing. */
    @Test public void homesPauseSchedulesTheTry() throws IOException {
        String home = read(MAIN_ACTIVITY);
        String hook = "com.ownyourtv.launcher.HomeUpdate.leftHome(this);";
        assertEquals("one hook line", 1, count(home, hook));
        assertTrue(part(home, "protected void onPause()", "protected void onStop()").contains(hook));
        String left = part(read(DIR + "HomeUpdate.java"), "public static void leftHome(Context context)", "\n    }");
        assertTrue(left.contains("if (enabled(app)) UpdateJob.tryAfterHomeLeft(app);"));
    }

    /** Both of the launcher's screensavers start as before, and then drop the try: the sponsored one through the clock. */
    @Test public void theLaunchersOwnScreensaversDropTheTry() throws IOException {
        String clock = read(CLOCK);
        String hook = "com.ownyourtv.launcher.HomeUpdate.screensaverStarted(this);";
        assertEquals("one hook line", 1, count(clock, hook));
        String started = part(clock, "public void onDreamingStarted()", "\n    }");
        int base = started.indexOf("super.onDreamingStarted();");
        int scene = started.indexOf("scene.start();");
        assertTrue("the screensaver's own start first", base >= 0 && base < scene && scene < started.indexOf(hook));
        String sponsored = read(DIR + "SponsoredDream.java");
        assertTrue(sponsored.contains("class SponsoredDream extends ClockDream"));
        assertTrue(part(sponsored, "public void onDreamingStarted()", "\n    }").contains("super.onDreamingStarted();"));
        String dropped = part(read(DIR + "HomeUpdate.java"), "public static void screensaverStarted(Context context)", "\n    }");
        assertTrue(dropped.contains("if (enabled(app)) UpdateJob.dropTryAfterHomeLeft(app, "));
    }

    /**
     * The try and the retry are two jobs, and everything that is decided about them is {@link UpdateRetryRules}'s
     * (tested there, with both orders of the two runs and the viewer's own check); this file only hands Android's job
     * list to those rules: each job under its own id and with its own wait, both needing a network.
     */
    @Test public void theTwoJobsGoThroughTheRules() throws IOException {
        String job = read(DIR + "UpdateJob.java");
        String left = part(job, "static void tryAfterHomeLeft(Context context) {", "\n    }");
        assertTrue(left.contains("if (UpdateRetryRules.homeLeft(retryJobs(context)))"));
        String jobs = part(job, "private static UpdateRetryRules.Jobs retryJobs(Context context) {", "\n    }\n");
        assertTrue(jobs.contains("return job == UpdateRetryRules.Job.LEFT ? LEFT_ID : RETRY_ID;"));
        assertTrue(jobs.contains(".setMinimumLatency(left ? MINUTE_MS : HOUR_MS)"));
        assertTrue(jobs.contains(".setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)"));
        assertTrue(jobs.contains("builder(context, id(job), UpdateRules.Trigger.RETRY)"));
        assertTrue(job.contains("private static final long MINUTE_MS = 60_000L;"));
        assertTrue(job.contains("private static final long HOUR_MS = 60 * 60_000L;"));
        assertTrue(job.contains("static final int LEFT_ID = 0x0a25;"));
        String dropped = part(job, "static void dropTryAfterHomeLeft(Context context, String why) {", "\n    }");
        assertTrue(dropped.contains("if (UpdateRetryRules.tryNotWanted(retryJobs(context)))"));
        String ended = part(job, "private void ended(JobParameters params", "\n    }");
        assertTrue("the end of every run goes to the one rule, whatever job it was",
                ended.contains("UpdateRetryRules.runEnded(retryJobs(this), end);") && !ended.contains("getJobId()"));
        assertEquals("the two jobs are scheduled and cancelled through the rules only", 0,
                count(job, "scheduleRetry(") + count(job, "cancel(this, ") + count(job, "pending(this, "));
        assertTrue(job.contains("new int[]{DAILY_ID, BOOT_ID, RETRY_ID, VIEWER_ID, LEFT_ID, USED_ID}"));
        String start = part(job, "public boolean onStartJob(JobParameters params) {", "running.add(params);");
        assertTrue("a try left over after the waiting ended asks nothing",
                start.contains("if (params.getJobId() == LEFT_ID && !UpdateRetryRules.tryMayRun(retryJobs(this))) {"));
        String viewer = part(job, "static void scheduleViewer(Context context) {", "\n    }");
        assertTrue("no second viewer's run while one is pending or under way",
                viewer.indexOf("if (pending(context, VIEWER_ID)) return;") >= 0
                        && viewer.indexOf("if (pending(context, VIEWER_ID)) return;") < viewer.indexOf("schedule("));
        String atHome = part(read(DIR + "HomeUpdate.java"), "public static void atHome(Activity home)", "\n    }");
        assertTrue("back at Home, the try is dropped", atHome.contains("UpdateJob.dropTryAfterHomeLeft(app, "));
    }
}

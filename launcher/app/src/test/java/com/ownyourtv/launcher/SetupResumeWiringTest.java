package com.ownyourtv.launcher;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * OwnYourTV opened by itself after the setup's restart, as far as it is wiring that needs a running Android and so is
 * read from the source. When it is due, the tries and the one start are the setup module's, and are tested there.
 */
public class SetupResumeWiringTest {
    private static final String DIR = "src/main/java/com/ownyourtv/launcher/";

    private static String read(String name) throws IOException {
        return new String(Files.readAllBytes(Paths.get(DIR + name)), StandardCharsets.UTF_8);
    }

    private static String part(String text, String from, String to) {
        int start = text.indexOf(from);
        int end = text.indexOf(to, start + from.length());
        assertTrue(from + " ... " + to, start >= 0 && end > start);
        return text.substring(start, end);
    }

    /** Also in a build without the updater, whose receiver ends right after its own question. */
    @Test public void theStartOfTheTvAsksForItBeforeAnythingOfTheUpdater() throws IOException {
        String boot = part(read("UpdateReceiver.java"),
                "if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {", "UpdateJob.scheduleDaily(context);");
        assertTrue(boot.indexOf("SetupResumeJob.atBoot(context);") > 0);
        assertTrue(boot.indexOf("SetupResumeJob.atBoot(context);") < boot.indexOf("HomeUpdate.enabled(context)"));
    }

    @Test public void withNoSetupWaitingTheStartOfTheTvOnlyLooksForTheRecord() throws IOException {
        String job = read("SetupResumeJob.java");
        String atBoot = part(job, "static void atBoot(Context context) {", "\n    }\n");
        assertTrue(atBoot.indexOf("if (!due(context)) return;") < atBoot.indexOf("JobScheduler jobs"));
        assertFalse("the main process's state is not made in the update process", atBoot.contains("HomeSetup.get("));
        assertTrue(part(job, "private static boolean due(Context context) {", "\n    }\n").contains(
                "HomeSetupResume.due(HomeSetup.store(context).read(), HomeSetup.bootCount(context))"));
    }

    @Test public void theJobAsksTheRecordAndTheMainThreadAndNeverMakesTheTvAsk() throws IOException {
        String job = read("SetupResumeJob.java");
        String wanted = part(job, "public boolean wanted()", "\n        }\n");
        assertTrue(wanted.contains("if (!due(app)) return false;"));
        assertTrue(wanted.contains("!HomeDialogs.computerInstall() && HomeSetup.get(app).mayGoOnByItself()"));
        assertTrue(wanted.contains("main.post(nobodyOpenedIt);"));
        assertTrue(job.contains("shell.openRemembered();"));
        assertFalse("never the connection that may ask", job.contains(".open()"));
        assertFalse("a key is never made here", job.contains("generate"));
    }

    @Test public void itsJobIsOneOfItsOwn() {
        for (int id : new int[]{UpdateJob.DAILY_ID, UpdateJob.BOOT_ID, UpdateJob.RETRY_ID, UpdateJob.VIEWER_ID,
                UpdateJob.LEFT_ID, UpdateJob.USED_ID, 0x0a24, 0x0a1f}) {
            assertFalse(Integer.toHexString(id), id == SetupResumeJob.ID);
        }
        assertEquals(0x0a27, SetupResumeJob.ID);
    }
}

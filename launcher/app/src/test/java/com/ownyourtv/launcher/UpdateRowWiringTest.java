package com.ownyourtv.launcher;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The "Software update" row of Launcher settings, as far as it is wiring that needs a running Android and so is read
 * from the source: the hook lines in upstream's settings page and the row in its layout, which nothing else would miss
 * after a merge from upstream; that the update process says how the viewer's run ended, on the one action the row and
 * the update dialog both listen for; and that the row's four texts take the two arguments the row hands them, which
 * only a TV would show otherwise. What the row says when is {@link UpdateRowRules}', tested without its source.
 */
public class UpdateRowWiringTest {
    private static final String DIR = "src/main/java/com/ownyourtv/launcher/";
    private static final String SETTINGS = "src/main/java/com/gathin/tvhome/LauncherSettingsActivity.java";
    private static final String LAYOUT = "src/main/res/layout/activity_launcher_settings.xml";
    private static final String STRINGS = "src/main/res/values/ownyourtv.xml";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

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

    private static Document xml(String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File(path));
    }

    /** The settings page makes the row once, shows it again at every resume, and lets it go when the page goes. */
    @Test public void thePageMakesTheRowShowsItAgainAndLetsItGo() throws IOException {
        String page = read(SETTINGS);
        String made = "updateRow = new UpdateRow(this, findViewById(R.id.oytv_update_row));";
        assertEquals("one line makes the row", 1, count(page, made));
        assertTrue(part(page, "protected void onCreate(Bundle state)", "protected void onResume()").contains(made));
        String resumed = part(page, "protected void onResume()", "protected void onPause()");
        assertTrue("shown again at every resume", resumed.contains("updateRow.refresh();"));
        String destroyed = part(page, "protected void onDestroy()", "\n    }");
        int stop = destroyed.indexOf("updateRow.stop();");
        assertTrue("the row lets go before the page is gone",
                stop >= 0 && stop < destroyed.indexOf("super.onDestroy();"));
    }

    /** The row is a settings row directly after "Set up as Home", hidden until the code shows it and names it. */
    @Test public void theRowFollowsSetUpAsHomeAndIsHiddenUntilTheCodeShowsIt() throws Exception {
        NodeList views = xml(LAYOUT).getElementsByTagName("TextView");
        Element before = null;
        for (int i = 0; i < views.getLength(); i++) {
            Element view = (Element) views.item(i);
            if ("@+id/oytv_home_setup_row".equals(view.getAttributeNS(ANDROID, "id"))) before = view;
        }
        assertNotNull("the Set up as Home row", before);
        Node next = before.getNextSibling();
        while (next != null && next.getNodeType() != Node.ELEMENT_NODE) next = next.getNextSibling();
        assertNotNull("a row after Set up as Home", next);
        Element row = (Element) next;
        assertEquals("@+id/oytv_update_row", row.getAttributeNS(ANDROID, "id"));
        assertEquals("@style/SettingsRow", row.getAttribute("style"));
        assertEquals("14dp", row.getAttributeNS(ANDROID, "layout_marginTop"));
        assertEquals("gone", row.getAttributeNS(ANDROID, "visibility"));
        assertFalse("its label is set in code", row.hasAttributeNS(ANDROID, "text"));
    }

    /**
     * The viewer's job says how its run ended, the receiver says only that it ended, and the word goes to this app
     * alone with the End's name in it, which is what the row reads back.
     */
    @Test public void theUpdateProcessSaysHowTheViewersRunEnded() throws IOException {
        String ended = part(read(DIR + "UpdateJob.java"), "private void ended(", "\n    }");
        String told = "HomeUpdate.viewerRunEnded(this, end);";
        int when = ended.indexOf("if (trigger == UpdateRules.Trigger.VIEWER && end != Updater.End.INSTALL_STARTED) {");
        assertTrue("only the viewer's run, and not one whose installer is still to answer",
                when >= 0 && when < ended.indexOf(told));
        assertTrue(read(DIR + "UpdateReceiver.java")
                .contains("if (trigger == UpdateRules.Trigger.VIEWER) HomeUpdate.viewerRunEnded(context, null);"));
        String home = read(DIR + "HomeUpdate.java");
        String sent = part(home, "static void viewerRunEnded(Context context, Updater.End endOrNull) {", "\n    }");
        assertTrue(sent.contains("new Intent(endedAction(app)).setPackage(app.getPackageName())"));
        assertTrue(sent.contains("if (endOrNull != null) told.putExtra(EXTRA_END, endOrNull.name());"));
        assertTrue(part(home, "static Updater.End endOf(Intent told) {", "\n    }")
                .contains("endNamed(told == null ? null : told.getStringExtra(EXTRA_END))"));
    }

    /**
     * One action, named in one place; the row and the dialog listen for it through the one registration, which takes
     * the word only from a sender that holds the app's own signature permission, on every Android version.
     */
    @Test public void theRowAndTheDialogListenForTheOneAction() throws IOException {
        String home = read(DIR + "HomeUpdate.java");
        String row = read(DIR + "UpdateRow.java");
        String dialog = read(DIR + "UpdatePromptActivity.java");
        assertEquals("the action and its permission", 2, count(home, "UPDATE_RUN_ENDED"));
        assertEquals(0, count(row, "UPDATE_RUN_ENDED") + count(dialog, "UPDATE_RUN_ENDED"));
        assertTrue(row.contains("if (!HomeUpdate.listenForViewerRun(page, ended)) ended = null;"));
        // The dialog's "ended" is also its "waiting" flag (Back and the buttons do nothing meanwhile): a refused
        // receiver must not clear it.
        assertTrue(dialog.contains("        HomeUpdate.listenForViewerRun(this, ended);"));
        assertEquals("cleared only when the dialog goes", 1, count(dialog, "ended = null;"));
        // ("unregisterReceiver(" holds the other word, so it is taken off the count.)
        assertEquals("no registration of their own", 0, count(row + dialog, "registerReceiver(")
                - count(row + dialog, "unregisterReceiver("));
        String listen = part(home, "static boolean listenForViewerRun(Context context, BroadcastReceiver receiver) {", "\n    }\n");
        assertTrue(listen.contains("new IntentFilter(endedAction(context))"));
        assertTrue(listen.contains("context.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_NOT_EXPORTED);"));
        assertTrue(listen.contains("context.registerReceiver(receiver, filter, permission, null);"));
        assertEquals("every registration names the permission", 2, count(listen, "registerReceiver("));
        assertTrue(home.contains("return context.getPackageName() + \".oytv.permission.UPDATE_RUN_ENDED\";"));
        String manifest = read("src/main/AndroidManifest.xml");
        assertTrue("declared at signature level", manifest.contains(
                "android:name=\"${applicationId}.oytv.permission.UPDATE_RUN_ENDED\"\n        android:protectionLevel=\"signature\" />"));
        assertTrue("and held by the app itself", manifest.contains(
                "<uses-permission android:name=\"${applicationId}.oytv.permission.UPDATE_RUN_ENDED\" />"));
        assertTrue(row.contains("runEnded(HomeUpdate.endOf(intent));"));
        // The row asks for the same run as the dialog's "Update now", and only when its rules say a check starts.
        String pressed = part(row, "private void pressed() {", "\n    }\n");
        int asks = pressed.indexOf("HomeUpdate.updateNow(page);");
        assertTrue(pressed.indexOf("if (!rules.pressed()) return;") >= 0
                && pressed.indexOf("if (!rules.pressed()) return;") < asks);
        assertTrue(dialog.contains("HomeUpdate.updateNow(this);"));
    }

    /**
     * The four texts, formatted as the row formats every one of them, with the version's name and its code: the words
     * the viewer reads, and no text that asks for an argument the row does not hand it.
     */
    @Test public void theFourTextsTakeTheVersionsNameAndCode() throws Exception {
        assertTrue(read(DIR + "UpdateRow.java")
                .contains("row.setText(page.getString(rules.text(), versionName, versionCode));"));
        String[][] texts = {
                {"oytv_update_row_version", "Software update: version 0.1.0 (150)"},
                {"oytv_update_row_checking", "Software update: checking\u2026"},
                {"oytv_update_row_up_to_date", "Software update: up to date, version 0.1.0 (150)"},
                {"oytv_update_row_failed", "Software update: could not check, try again later"}};
        NodeList strings = xml(STRINGS).getElementsByTagName("string");
        for (String[] text : texts) {
            String words = null;
            for (int i = 0; i < strings.getLength(); i++) {
                Element string = (Element) strings.item(i);
                if (!text[0].equals(string.getAttribute("name"))) continue;
                assertEquals(text[0], "false", string.getAttribute("translatable"));
                words = string.getTextContent();
            }
            assertNotNull(text[0], words);
            assertEquals(text[0], text[1], String.format(words, "0.1.0", 150L));
        }
    }
}

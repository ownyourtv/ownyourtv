package com.ownyourtv.launcher;

import android.content.SharedPreferences;

import com.ownyourtv.sdk.Host;
import com.ownyourtv.sdk.HomePlacement;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The launcher's answers to the SDK, by themselves: the manifest line that names them, the screensaver's name stored in
 * the TV's settings, and the Home layout key and the slot known outside Home, which must be equal and differ exactly
 * where the key the ad code built from the same settings before did.
 */
public class LauncherHostTest {
    // --- The manifest line -------------------------------------------------------------------------------------------

    @Test public void theManifestNamesTheLaunchersHostWhichTheSdkCanMake() throws Exception {
        NodeList lines = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(file("src/main/AndroidManifest.xml")).getElementsByTagName("meta-data");
        String named = null;
        int found = 0;
        for (int i = 0; i < lines.getLength(); i++) {
            Element line = (Element) lines.item(i);
            if (!"com.ownyourtv.sdk.HOST".equals(line.getAttribute("android:name"))) continue;
            found++;
            assertEquals("directly under <application>", "application", line.getParentNode().getNodeName());
            named = line.getAttribute("android:value");
        }
        assertEquals("one host line", 1, found);
        assertEquals(LauncherHost.class.getName(), named);
        // What the SDK asks of the class it names (its own test holds that it makes such a class and its keep rule
        // keeps it): a public class implementing Host, made with its public constructor and no argument.
        Class<?> type = Class.forName(named);
        assertTrue(Host.class.isAssignableFrom(type));
        assertTrue(Modifier.isPublic(type.getModifiers()));
        assertTrue(Modifier.isPublic(type.getConstructor().getModifiers()));
        assertTrue(type.getConstructor().newInstance() instanceof LauncherHost);
    }

    // --- The screensaver ---------------------------------------------------------------------------------------------

    @Test public void theScreensaverIsTheSponsoredDreamUnderTheNameStoredOnTheTv() {
        assertEquals("com.ownyourtv.launcher.SponsoredDream", LauncherHost.SCREENSAVER_CLASS);
        assertEquals(SponsoredDream.class.getName(), LauncherHost.SCREENSAVER_CLASS);
    }

    // --- The Home layout ---------------------------------------------------------------------------------------------

    @Test public void theLayoutKeyReadsTheTemplateAndTheColumnsAndRowsHomeDrawsWithIt() {
        Map<String, Object> settings = new HashMap<>();
        String none = LauncherHost.homeLayout(prefs(settings));
        settings.put("settings_revision", 3L);
        assertEquals("the change count is not part of it", none, LauncherHost.homeLayout(prefs(settings)));
        settings.put("wallpaper_choice", "aurora");
        assertEquals("nor is any other setting", none, LauncherHost.homeLayout(prefs(settings)));
        settings.put(LauncherHost.COLUMNS_KEY, 5);
        String five = LauncherHost.homeLayout(prefs(settings));
        assertNotEquals("a stored value is not the same as none", none, five);
        settings.put(LauncherHost.ROWS_BELOW_DOCK_KEY, 1);
        String fiveOne = LauncherHost.homeLayout(prefs(settings));
        assertNotEquals(five, fiveOne);
        assertEquals(fiveOne, LauncherHost.homeLayout(prefs(clean(5, 1))));
        assertNotEquals(fiveOne, LauncherHost.homeLayout(prefs(clean(1, 5))));
        settings.put(HomeTemplate.KEY, "rich");
        String rich = LauncherHost.homeLayout(prefs(settings));
        assertNotEquals("the template is part of it", fiveOne, rich);
        Map<String, Object> richDefaults = new HashMap<>();
        richDefaults.put(HomeTemplate.KEY, "rich");
        richDefaults.put(RichChoices.COLUMNS_KEY, RichChoices.DEFAULT_COLUMNS);
        richDefaults.put(RichChoices.ROWS_BELOW_KEY, RichChoices.DEFAULT_ROWS_BELOW);
        assertEquals("Rich draws its own, defaults when none are saved", rich,
                LauncherHost.homeLayout(prefs(richDefaults)));
        settings.put(RichChoices.COLUMNS_KEY, 7);
        settings.put(RichChoices.ROWS_BELOW_KEY, 2);
        String richSeven = LauncherHost.homeLayout(prefs(settings));
        assertNotEquals(rich, richSeven);
        settings.put(LauncherHost.COLUMNS_KEY, 4);
        assertEquals("Clean's choices are not Rich's", richSeven, LauncherHost.homeLayout(prefs(settings)));
        settings.put(RichChoices.COLUMNS_KEY, 12);
        assertEquals("out of Rich's range reads as its default, as Home draws it", LauncherHost.homeLayout(prefs(
                richDefaultsWithRows(2))), LauncherHost.homeLayout(prefs(settings)));
        settings.put(HomeTemplate.KEY, "something else");
        assertEquals("an unknown template is Clean", LauncherHost.homeLayout(prefs(clean(4, 1))),
                LauncherHost.homeLayout(prefs(settings)));
        assertEquals("upstream's keys", "columns", LauncherHost.COLUMNS_KEY);
        assertEquals("upstream's keys", "rows_below_dock", LauncherHost.ROWS_BELOW_DOCK_KEY);
        assertEquals("upstream's preferences", "launcher_settings", LauncherHost.SETTINGS_NAME);
    }

    @Test public void theLayoutKeyIsNeverNull() {
        Map<String, Object> unknown = new HashMap<>();
        unknown.put(HomeTemplate.KEY, "unknown");
        Map<String, Object> rich = new HashMap<>();
        rich.put(HomeTemplate.KEY, HomeTemplate.RICH.value());
        for (Map<String, Object> settings : Arrays.asList(new HashMap<String, Object>(), clean(4, 0), unknown, rich)) {
            assertNotNull(LauncherHost.homeLayout(prefs(settings)));
        }
    }

    @Test public void cleanWithAndWithoutAStoredValueDiffer() {
        assertNotEquals(LauncherHost.homeLayout(prefs(new HashMap<>())), LauncherHost.homeLayout(prefs(clean(4, 0))));
        Map<String, Object> columnsOnly = new HashMap<>();
        columnsOnly.put(LauncherHost.COLUMNS_KEY, 4);
        assertNotEquals(LauncherHost.homeLayout(prefs(columnsOnly)), LauncherHost.homeLayout(prefs(clean(4, 0))));
    }

    @Test public void outsideHomeRichHostsItsBannerAndCleanIsNotKnown() {
        Map<String, Object> settings = clean(4, 0);
        assertNull(LauncherHost.placementOutsideHome(prefs(settings)));
        assertNull("nothing stored is Clean", LauncherHost.placementOutsideHome(prefs(new HashMap<>())));
        settings.put(HomeTemplate.KEY, "unknown");
        assertNull(LauncherHost.placementOutsideHome(prefs(settings)));
        settings.put(HomeTemplate.KEY, HomeTemplate.CLEAN.value());
        assertNull(LauncherHost.placementOutsideHome(prefs(settings)));
        settings.put(HomeTemplate.KEY, HomeTemplate.RICH.value());
        assertSame(HomePlacement.BANNER_4_1, LauncherHost.placementOutsideHome(prefs(settings)));
    }

    private static Map<String, Object> clean(int columns, int rows) {
        Map<String, Object> settings = new HashMap<>();
        settings.put(LauncherHost.COLUMNS_KEY, columns);
        settings.put(LauncherHost.ROWS_BELOW_DOCK_KEY, rows);
        return settings;
    }

    private static Map<String, Object> richDefaultsWithRows(int rows) {
        Map<String, Object> settings = new HashMap<>();
        settings.put(HomeTemplate.KEY, "rich");
        settings.put(RichChoices.ROWS_BELOW_KEY, rows);
        return settings;
    }

    /** Launcher settings holding {@code values}; only getString and getInt are answered, which is all it reads. */
    private static SharedPreferences prefs(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (!name.equals("getString") && !name.equals("getInt")) {
                        throw new UnsupportedOperationException(name);
                    }
                    Object value = values.get((String) args[0]);
                    return value != null ? value : args[1];
                });
    }

    /** A file of the app module, from the module's folder or the launcher's. */
    private static File file(String path) {
        File file = new File(path);
        if (!file.isFile()) file = new File("app/" + path);
        if (!file.isFile()) {
            throw new IllegalStateException(path + " not found from " + new File(".").getAbsolutePath());
        }
        return file;
    }
}

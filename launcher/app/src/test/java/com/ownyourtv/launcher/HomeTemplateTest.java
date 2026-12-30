package com.ownyourtv.launcher;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class HomeTemplateTest {
    @Test public void theStoredValuesParseBack() {
        assertEquals("clean", HomeTemplate.CLEAN.value());
        assertEquals("rich", HomeTemplate.RICH.value());
        for (HomeTemplate template : HomeTemplate.values()) {
            assertSame(template, HomeTemplate.parse(template.value()));
        }
    }

    @Test public void nothingOrAnUnknownValueIsClean() {
        assertSame(HomeTemplate.CLEAN, HomeTemplate.parse(null));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.parse(""));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.parse("RICH"));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.parse(" rich"));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.parse("cinematic"));
    }

    @Test public void itIsReadFromItsOwnKey() {
        assertEquals("oytv_home_template", HomeTemplate.KEY);
        assertSame(HomeTemplate.RICH, HomeTemplate.read(settings(Collections.singletonMap(HomeTemplate.KEY, "rich"))));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.read(settings(Collections.singletonMap(HomeTemplate.KEY, "clean"))));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.read(settings(Collections.emptyMap())));
        assertSame(HomeTemplate.CLEAN, HomeTemplate.read(settings(Collections.singletonMap("columns", "rich"))));
    }

    @Test public void cleanChangesNothingAndIgnoresRichsChoices() {
        HomeTemplate.Layout chosen = new HomeTemplate.Layout(6, 2, false, true, true, false, false, true, true);
        assertSame(chosen, HomeTemplate.CLEAN.apply(chosen, 4, 3));
        assertSame(chosen, HomeTemplate.CLEAN.apply(chosen, RichChoices.DEFAULT_COLUMNS, RichChoices.DEFAULT_ROWS_BELOW));
    }

    @Test public void richTakesItsOwnColumnsAndRowsAndForcesTheRest() {
        HomeTemplate.Layout upstreamDefault = new HomeTemplate.Layout(4, 0, true, false, false, true, false, false, true);
        HomeTemplate.Layout everythingElse = new HomeTemplate.Layout(7, 3, false, true, true, true, true, true, true);
        // A theme with dock_title false: Rich still needs the big app name as the band's content without a banner.
        HomeTemplate.Layout noDockTitle = new HomeTemplate.Layout(5, 1, true, false, false, false, false, false, true);
        int[][] richChoices = {{6, 0}, {4, 0}, {7, 3}, {5, 2}};
        for (HomeTemplate.Layout chosen : new HomeTemplate.Layout[]{upstreamDefault, everythingElse, noDockTitle}) {
            for (int[] choice : richChoices) {
                HomeTemplate.Layout rich = HomeTemplate.RICH.apply(chosen, choice[0], choice[1]);
                assertEquals(choice[0], rich.columns);
                assertEquals(choice[1], rich.rowsBelowDock);
                assertTrue(rich.dockRow);
                assertFalse(rich.singleRow);
                assertFalse(rich.appLibrary);
                assertTrue(rich.dockTitle);
                assertEquals(chosen.alwaysShowNames, rich.alwaysShowNames);
                assertFalse(rich.cinematicHome);
                assertFalse(rich.racePanel);
            }
        }
    }

    @Test public void richsDefaultIsSixPerRowWithNoRowsBelow() {
        HomeTemplate.Layout chosen = new HomeTemplate.Layout(4, 2, true, false, false, true, false, false, true);
        HomeTemplate.Layout rich = HomeTemplate.RICH.apply(chosen, RichChoices.DEFAULT_COLUMNS,
                RichChoices.DEFAULT_ROWS_BELOW);
        assertEquals(6, rich.columns);
        assertEquals(0, rich.rowsBelowDock);
    }

    @Test public void theSettingsRowsSaveToTheChosenTemplatesKeys() {
        assertEquals("columns", HomeTemplateChoice.keyFor(HomeTemplate.CLEAN, "columns", RichChoices.COLUMNS_KEY));
        assertEquals(RichChoices.COLUMNS_KEY,
                HomeTemplateChoice.keyFor(HomeTemplate.RICH, "columns", RichChoices.COLUMNS_KEY));
        assertEquals("rows_below_dock",
                HomeTemplateChoice.keyFor(HomeTemplate.CLEAN, "rows_below_dock", RichChoices.ROWS_BELOW_KEY));
        assertEquals(RichChoices.ROWS_BELOW_KEY,
                HomeTemplateChoice.keyFor(HomeTemplate.RICH, "rows_below_dock", RichChoices.ROWS_BELOW_KEY));
    }

    /** Preferences holding {@code values}; only getString is answered, which is all HomeTemplate reads. */
    private static SharedPreferences settings(Map<String, String> values) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("getString")) throw new UnsupportedOperationException(method.getName());
                    String value = values.get((String) args[0]);
                    return value != null ? value : (String) args[1];
                });
    }
}

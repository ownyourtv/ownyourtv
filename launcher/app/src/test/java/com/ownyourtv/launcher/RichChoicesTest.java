package com.ownyourtv.launcher;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RichChoicesTest {
    @Test public void theKeysAreRichsOwn() {
        assertEquals("oytv_rich_columns", RichChoices.COLUMNS_KEY);
        assertEquals("oytv_rich_rows_below", RichChoices.ROWS_BELOW_KEY);
    }

    @Test public void nothingSavedIsSixPerRowAndNoRowsBelow() {
        SharedPreferences settings = settings(new HashMap<>());
        assertEquals(6, RichChoices.columns(settings));
        assertEquals(0, RichChoices.rowsBelow(settings));
        assertFalse(RichChoices.anySaved(settings));
    }

    @Test public void savedChoicesInTheSettingsRangesAreRead() {
        for (int columns = 4; columns <= 7; columns++) {
            assertEquals(columns, RichChoices.columns(settings(one(RichChoices.COLUMNS_KEY, columns))));
        }
        for (int rows = 0; rows <= 3; rows++) {
            assertEquals(rows, RichChoices.rowsBelow(settings(one(RichChoices.ROWS_BELOW_KEY, rows))));
        }
    }

    @Test public void outOfRangeValuesReadAsTheDefault() {
        for (int columns : new int[]{-1, 0, 1, 3, 8, 12}) {
            assertEquals(6, RichChoices.columns(settings(one(RichChoices.COLUMNS_KEY, columns))));
        }
        for (int rows : new int[]{-1, 4, 9}) {
            assertEquals(0, RichChoices.rowsBelow(settings(one(RichChoices.ROWS_BELOW_KEY, rows))));
        }
    }

    @Test public void cleansChoicesAreNotRichs() {
        Map<String, Object> values = new HashMap<>();
        values.put("columns", 4);
        values.put("rows_below_dock", 2);
        SharedPreferences settings = settings(values);
        assertEquals(6, RichChoices.columns(settings));
        assertEquals(0, RichChoices.rowsBelow(settings));
        assertFalse(RichChoices.anySaved(settings));
    }

    @Test public void followThemeForgetsBothAndLeavesTheRest() {
        Map<String, Object> values = new HashMap<>();
        values.put(RichChoices.COLUMNS_KEY, 5);
        values.put(RichChoices.ROWS_BELOW_KEY, 2);
        values.put("columns", 7);
        values.put(HomeTemplate.KEY, "rich");
        SharedPreferences settings = settings(values);
        assertTrue(RichChoices.anySaved(settings));
        RichChoices.forget(settings);
        assertFalse(RichChoices.anySaved(settings));
        assertEquals(6, RichChoices.columns(settings));
        assertEquals(0, RichChoices.rowsBelow(settings));
        assertEquals(7, values.get("columns"));
        assertEquals("rich", values.get(HomeTemplate.KEY));
    }

    @Test public void eitherChoiceAloneCountsAsSaved() {
        assertTrue(RichChoices.anySaved(settings(one(RichChoices.COLUMNS_KEY, 6))));
        assertTrue(RichChoices.anySaved(settings(one(RichChoices.ROWS_BELOW_KEY, 0))));
    }

    private static Map<String, Object> one(String key, Object value) {
        Map<String, Object> values = new HashMap<>();
        values.put(key, value);
        return values;
    }

    /** Preferences over {@code values}: getInt, contains, and an editor that removes keys. */
    private static SharedPreferences settings(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getInt": {
                            Object value = values.get((String) args[0]);
                            return value != null ? value : args[1];
                        }
                        case "contains":
                            return values.containsKey((String) args[0]);
                        case "edit":
                            return editor(values);
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private static SharedPreferences.Editor editor(Map<String, Object> values) {
        Set<String> removed = new HashSet<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "remove":
                            removed.add((String) args[0]);
                            return proxy;
                        case "apply":
                            values.keySet().removeAll(removed);
                            return null;
                        case "commit":
                            values.keySet().removeAll(removed);
                            return true;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }
}

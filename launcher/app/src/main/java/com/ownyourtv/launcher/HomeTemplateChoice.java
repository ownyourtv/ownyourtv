package com.ownyourtv.launcher;

import android.content.SharedPreferences;
import android.widget.TextView;

/**
 * The "Home layout" row of Launcher settings: one button per {@link HomeTemplate}, the chosen one selected. Choosing
 * another template saves it and calls back, so the page can rebuild Home and read its other choices again (Rich has
 * its own apps per row and rows below the dock). The page's "Apps per row" and "Rows below dock" rows show in both
 * templates and save to the chosen template's keys ({@link #columnsKey}, {@link #rowsBelowKey}), so Clean's choices
 * are never written while Rich is chosen. Called on the main thread.
 */
public final class HomeTemplateChoice {
    private final SharedPreferences settings;
    private final TextView[] buttons;
    private HomeTemplate template;

    /**
     * @param settings the launcher's settings preferences, where the template is saved
     * @param buttons  one button per template, in {@link HomeTemplate} order
     * @param onChange run after another template was chosen and saved
     */
    public HomeTemplateChoice(SharedPreferences settings, TextView[] buttons, Runnable onChange) {
        HomeTemplate[] templates = HomeTemplate.values();
        if (buttons.length != templates.length) throw new IllegalArgumentException("one button per template");
        this.settings = settings;
        this.buttons = buttons.clone();
        template = HomeTemplate.read(settings);
        for (int i = 0; i < templates.length; i++) {
            HomeTemplate value = templates[i];
            this.buttons[i].setOnClickListener(v -> {
                if (value == template) return;
                template = value;
                this.settings.edit().putString(HomeTemplate.KEY, value.value()).apply();
                onChange.run();
            });
        }
    }

    /** The buttons, in {@link HomeTemplate} order (the page reverses their row in Hebrew). */
    public TextView[] buttons() {
        return buttons.clone();
    }

    /** The key "Apps per row" saves to: Rich's own while Rich is chosen, otherwise {@code cleanKey} (upstream's). */
    public String columnsKey(String cleanKey) {
        return keyFor(template, cleanKey, RichChoices.COLUMNS_KEY);
    }

    /** The key "Rows below dock" saves to: Rich's own while Rich is chosen, otherwise {@code cleanKey} (upstream's). */
    public String rowsBelowKey(String cleanKey) {
        return keyFor(template, cleanKey, RichChoices.ROWS_BELOW_KEY);
    }

    /** Shows the chosen template. */
    public void refresh() {
        for (int i = 0; i < buttons.length; i++) buttons[i].setSelected(template.ordinal() == i);
    }

    /** Puts the focus on the chosen template's button. */
    public void requestFocus() {
        buttons[template.ordinal()].requestFocus();
    }

    /** {@code richKey} in Rich, {@code cleanKey} in Clean. */
    static String keyFor(HomeTemplate template, String cleanKey, String richKey) {
        return template == HomeTemplate.RICH ? richKey : cleanKey;
    }
}

package com.ownyourtv.launcher;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.gathin.tvhome.R;

/**
 * The launcher's own dialogs ({@link HomeSetupActivity}, {@link UpdatePromptActivity}) mirrored like Launcher
 * settings, by upstream's two switches: {@code rtl_menu_bar} lays the page out right to left, and {@code rtl_app_grid}
 * right-aligns its text, which is not translated yet and would otherwise stay on the left in its own direction.
 *
 * <p>The launcher's own copy of the rule the ad pages follow for themselves: each side keeps one, so neither names the
 * other's. Called again after a dialog adds views.
 */
final class DialogMirror {
    private DialogMirror() {
    }

    /** Mirrors {@code page}: its layout direction, then the alignment of every text in it. */
    static void mirror(Activity page) {
        View content = page.findViewById(android.R.id.content);
        if (page.getResources().getBoolean(R.bool.rtl_menu_bar)) content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if (page.getResources().getBoolean(R.bool.rtl_app_grid)) alignRight(content);
    }

    /** Right-aligns every text under {@code view}. */
    private static void alignRight(View view) {
        if (view instanceof TextView) {
            // Only the horizontal part: a button's text stays centred vertically.
            TextView text = (TextView) view;
            text.setGravity(Gravity.RIGHT | (text.getGravity() & Gravity.VERTICAL_GRAVITY_MASK));
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) alignRight(group.getChildAt(i));
        }
    }
}

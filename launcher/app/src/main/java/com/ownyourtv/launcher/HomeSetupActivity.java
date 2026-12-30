package com.ownyourtv.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.gathin.tvhome.LauncherSettingsActivity;
import com.gathin.tvhome.R;

/**
 * "Set up as Home" (D.b step 2): a centred dialog over the dimmed screen behind (oytv_launcher_dialog_theme), in the
 * approved mock's look. A view only: {@link HomeSetup} holds the session and its state machine, and this instance
 * attaches to it, draws its current {@link HomeSetupPage.Page}, and hands it the presses, the Back key, and the
 * window's focus, front and sight changes ({@link HomeSetup.Dialog}). Home coming to the front destroys it (Home's task
 * is cleared); the session goes on and a new instance shows it. {@link HomeDialogs} opens it. Never recreated by a
 * change a TV goes through (configChanges, as the link dialog), so a remote reconnecting cannot interrupt a run's
 * dialog.
 *
 * <p>The clean-up's offer (D.b step 3) has rows with a tick: Select on a row hands its index to {@link HomeSetup}, and
 * the page that comes back differs only in that tick, so only the ticks are redrawn and the focus stays on the row.
 */
public final class HomeSetupActivity extends Activity implements HomeSetup.Dialog {
    private HomeSetup setup;
    private View card;
    private TextView title;
    private TextView text;
    private TextView rowsLabel;
    private ScrollView scroll;
    private LinearLayout rows;
    private LinearLayout lines;
    private TextView textAfter;
    private TextView address;
    private View choices;
    private TextView dismiss;
    private TextView action;
    /** The page on screen, so a page is laid out (and its focus placed) once. */
    private HomeSetupPage.Page shown;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LauncherSettingsActivity.localized(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.oytv_activity_home_setup);
        card = findViewById(R.id.oytv_home_setup_card);
        title = findViewById(R.id.oytv_home_setup_title);
        text = findViewById(R.id.oytv_home_setup_text);
        rowsLabel = findViewById(R.id.oytv_home_setup_rows_label);
        scroll = findViewById(R.id.oytv_home_setup_scroll);
        // ScrollView makes itself focusable; only the rows take focus.
        scroll.setFocusable(false);
        rows = findViewById(R.id.oytv_home_setup_rows);
        lines = findViewById(R.id.oytv_home_setup_lines);
        textAfter = findViewById(R.id.oytv_home_setup_text_after);
        address = findViewById(R.id.oytv_home_setup_address);
        choices = findViewById(R.id.oytv_home_setup_choices);
        dismiss = findViewById(R.id.oytv_home_setup_dismiss);
        action = findViewById(R.id.oytv_home_setup_action);
        dismiss.setOnClickListener(v -> pressed(shown == null ? null : shown.left));
        action.setOnClickListener(v -> pressed(shown == null ? null : shown.right));
        setup = HomeSetup.get(this);
        setup.attach(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        setup.inFront(this, true);
    }

    @Override
    protected void onPause() {
        setup.inFront(this, false);
        super.onPause();
    }

    @Override
    protected void onStop() {
        setup.outOfSight(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (setup != null) setup.detach(this);
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        setup.focus(this, hasFocus);
    }

    @Override
    public void onBackPressed() {
        setup.back(this);
    }

    private void pressed(HomeSetupPage.Button button) {
        if (button != null) setup.press(this, button.press);
    }

    // ---- HomeSetup.Dialog ----

    @Override
    public void show(HomeSetupPage.Page page) {
        if (isFinishing() || isDestroyed() || page.equals(shown)) return;
        if (page.sameButTicks(shown)) {
            // Only a tick changed: the rows stay, and so does the focus.
            shown = page;
            for (int i = 0; i < page.rows.size(); i++) tick(rows.getChildAt(i), page.rows.get(i).ticked);
            return;
        }
        shown = page;
        ViewGroup.LayoutParams params = card.getLayoutParams();
        params.width = getResources().getDimensionPixelSize(page.wide ? R.dimen.oytv_launcher_dialog_width_code
                : R.dimen.oytv_launcher_dialog_width);
        card.setLayoutParams(params);
        title.setText(page.title);
        setText(text, page.text);
        if (page.text != 0 && !page.counts.isEmpty()) text.setText(withCounts(page));
        setText(rowsLabel, page.rowsLabel);
        rows.removeAllViews();
        for (int i = 0; i < page.rows.size(); i++) rows.addView(row(page.rows.get(i), i));
        rows.setVisibility(page.rows.isEmpty() ? View.GONE : View.VISIBLE);
        scroll.scrollTo(0, 0);
        setText(textAfter, page.textAfter);
        address.setVisibility(page.address ? View.VISIBLE : View.GONE);
        lines.removeAllViews();
        for (HomeSetupPage.Line line : page.lines) lines.addView(line(line));
        lines.setVisibility(page.lines.isEmpty() ? View.GONE : View.VISIBLE);
        setButton(dismiss, page.left);
        setButton(action, page.right);
        choices.setVisibility(page.left == null && page.right == null ? View.GONE : View.VISIBLE);
        DialogMirror.mirror(this);
        switch (page.focus) {
            case LEFT:
                dismiss.requestFocus();
                break;
            case RIGHT:
                action.requestFocus();
                break;
            case NONE:
            default:
                // No buttons: no view has the focus; the window keeps it, so Back and the focus signals still arrive.
                break;
        }
    }

    @Override
    public void close() {
        finish();
    }

    @Override
    public void openSettings() {
        try {
            startActivity(LauncherSettingsActivity.systemSettings(this));
        } catch (ActivityNotFoundException | SecurityException notThere) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }

    // ---- Drawing ----

    /** The page's text with its counts, each a plural, joined by a space, in its one {@code %1$s}. */
    private String withCounts(HomeSetupPage.Page page) {
        String[] sentences = new String[page.counts.size()];
        for (int i = 0; i < sentences.length; i++) {
            HomeSetupPage.Count count = page.counts.get(i);
            sentences[i] = getResources().getQuantityString(count.plural, count.count, count.count);
        }
        return getString(page.text, TextUtils.join(" ", sentences));
    }

    /** A row of the clean-up's offer (oytv_cleanup_row): its text, its tick, and Select hands its index over. */
    private View row(HomeSetupPage.Row row, int index) {
        View view = LayoutInflater.from(this).inflate(R.layout.oytv_cleanup_row, rows, false);
        ((TextView) view.findViewById(R.id.oytv_cleanup_row_text)).setText(row.label);
        tick(view, row.ticked);
        view.setOnClickListener(v -> setup.toggle(this, index));
        view.setAccessibilityDelegate(TICK_STATE);
        return view;
    }

    /**
     * A row is read as a check box, ticked or not (its tick is the row's activated state), so TalkBack says "ticked"
     * or "not ticked"; the click's own event, sent after the tick changed, carries the new state.
     */
    private static final View.AccessibilityDelegate TICK_STATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(CheckBox.class.getName());
            info.setCheckable(true);
            info.setChecked(host.isActivated());
            // The row's own node carries its label, so TalkBack reads the group's text with its state.
            info.setText(label(host));
        }

        @Override
        public void onInitializeAccessibilityEvent(View host, AccessibilityEvent event) {
            super.onInitializeAccessibilityEvent(host, event);
            event.setClassName(CheckBox.class.getName());
            event.setChecked(host.isActivated());
        }

        @Override
        public void onPopulateAccessibilityEvent(View host, AccessibilityEvent event) {
            super.onPopulateAccessibilityEvent(host, event);
            CharSequence label = label(host);
            if (label != null && !event.getText().contains(label)) event.getText().add(label);
        }

        private CharSequence label(View row) {
            TextView text = row.findViewById(R.id.oytv_cleanup_row_text);
            return text == null ? null : text.getText();
        }
    };

    private void tick(View row, boolean ticked) {
        if (row == null) return;
        row.setActivated(ticked);
        ((TextView) row.findViewById(R.id.oytv_cleanup_row_box)).setText(ticked ? getString(R.string.oytv_home_setup_tick) : "");
    }

    private static void setText(TextView view, int resource) {
        view.setVisibility(resource == 0 ? View.GONE : View.VISIBLE);
        if (resource != 0) view.setText(resource);
    }

    private static void setButton(TextView button, HomeSetupPage.Button which) {
        button.setVisibility(which == null ? View.GONE : View.VISIBLE);
        if (which != null) button.setText(which.text);
    }

    /** One line as the mock draws it: its mark (a number, a dot, a tick or nothing) and its 18sp text. */
    private View line(HomeSetupPage.Line line) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(8);
        row.setLayoutParams(rowParams);
        int textColor;
        switch (line.mark) {
            case NUMBER:
                row.addView(mark(String.valueOf(line.number), 0xFF8AB4F8, dp(18), true));
                textColor = 0xFFD7DCE2;
                break;
            case DOT: {
                View dot = new View(this);
                LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(6), dp(6));
                dotParams.topMargin = dp(10);
                dotParams.setMarginEnd(dp(12));
                dot.setLayoutParams(dotParams);
                dot.setBackgroundResource(R.drawable.oytv_launcher_dialog_dot);
                row.addView(dot);
                textColor = 0xFFD7DCE2;
                break;
            }
            case DONE:
                row.addView(mark(getString(R.string.oytv_home_setup_tick), 0xFFB4BCC6, dp(22), false));
                textColor = 0xFFB4BCC6;
                break;
            case NOW:
                row.addView(mark("", Color.TRANSPARENT, dp(22), false));
                textColor = 0xFFE8EAED;
                break;
            case WAIT:
            default:
                row.addView(mark("", Color.TRANSPARENT, dp(22), false));
                textColor = 0xFF9AA4B0;
                break;
        }
        TextView words = new TextView(this);
        words.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        words.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        words.setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 3,
                getResources().getDisplayMetrics()), 1f);
        words.setTextColor(textColor);
        words.setText(line.text);
        row.addView(words);
        return row;
    }

    private TextView mark(String value, int color, int width, boolean medium) {
        TextView mark = new TextView(this);
        mark.setLayoutParams(new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT));
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        mark.setTextColor(color);
        mark.setGravity(Gravity.START);
        if (medium) mark.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        mark.setText(value);
        return mark;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

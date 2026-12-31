package com.ownyourtv.launcher;

import com.gathin.tvhome.R;
import com.ownyourtv.setup.CleanupModels;
import com.ownyourtv.setup.HomeSetupRules;
import com.ownyourtv.setup.HomeSetupRun;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.HomeSetupSteps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What "Set up as Home" shows for a step: title, texts, lines, buttons and the first focus, as resource ids (the
 * approved texts, word for word). Pure: no Android, so it runs in JVM tests. {@link HomeSetupActivity} draws the {@link Page} and hands
 * the {@link Press} of a button to {@link HomeSetup}.
 *
 * <p>Focus starts on the choice that changes nothing ("Not now", "Back", "Close", "Keep everything"), except on Done,
 * where it starts on "Switch it off" (leaving debugging open is the riskier state). A step with no buttons (the
 * "Working" lines, the wait for the TV's answer, "Restarting…", "Switching USB debugging off…") has no focus.
 *
 * <p>D.b step 3 adds the clean-up's offer (boards 10e and 10f: rows with a tick, the texts from the asset), its
 * "Working" lines (10g), Done's counts (10h, 10i), and the put-back's two texts (11e, 11f). A count is drawn with a
 * plural ({@link Count}): a page's {@link Page#counts} fill its text's one {@code %1$s}, joined by a space.
 *
 * <p>Done names what the TV did not give OwnYourTV ({@link Missing}), on the wider card, and nothing extra when nothing
 * is missing.
 */
final class HomeSetupPage {
    /** What a "Working" step is doing, for its title and lines. */
    enum Work {
        /** Reading the TV, before Confirm: "Setting up…", "Keep the TV on." */
        READING,
        /** The takeover on a TV without the restart: four lines. */
        TAKEOVER,
        /** The takeover on a TV with the setup helper, before the restart: three lines (two if it was off already). */
        TAKEOVER_RESTART,
        /** After the restart, or an interrupted run taken up again: "Finishing…", two lines. */
        FINISHING,
        /** The TV's own Home being put back: "Putting the TV's home screen back…" */
        PUTTING_BACK,
        /** The clean-up (D.b step 3): "Switching off apps…", four lines. */
        CLEANUP
    }

    /**
     * A permission OwnYourTV does not have after the setup, in the order the page names them, and the line that says
     * what does not work without it. The host asks Android each time Done is drawn; nothing about it is stored.
     */
    enum Missing {
        /** Location: since Android 10 needed to read the Wi-Fi network's name, its one use here. */
        LOCATION(R.string.oytv_home_setup_missing_location),
        /** "Install unknown apps", for OwnYourTV's own updates. */
        UPDATES(R.string.oytv_home_setup_missing_updates),
        /** {@code WRITE_SECURE_SETTINGS}: the TV's screensaver choice, and the remote-button helpers. */
        SECURE_SETTINGS(R.string.oytv_home_setup_missing_secure_settings);

        final int text;

        Missing(int text) {
            this.text = text;
        }
    }

    /** What a button does. */
    enum Press {
        NOT_NOW,
        CONTINUE,
        BACK,
        OPEN_SETTINGS,
        TRY_AGAIN,
        CHECK_AGAIN,
        CLOSE,
        CONFIRM,
        RESTART_NOW,
        KEEP_IT_ON,
        SWITCH_IT_OFF,
        PUT_IT_BACK,
        /** "Keep everything" on the clean-up's offer. */
        KEEP_EVERYTHING,
        /** "Switch them off" on the clean-up's offer. */
        SWITCH_THEM_OFF
    }

    /** The button that has the focus first. */
    enum Focus {
        LEFT,
        RIGHT,
        NONE
    }

    /** How a line is marked. */
    enum Mark {
        /** A numbered instruction. */
        NUMBER,
        /** A bullet. */
        DOT,
        /** A "Working" line done (a tick). */
        DONE,
        /** The "Working" line under way. */
        NOW,
        /** A "Working" line still to come. */
        WAIT
    }

    /** One line under the title. */
    static final class Line {
        final Mark mark;
        /** For {@link Mark#NUMBER}: its number; 0 otherwise. */
        final int number;
        final int text;

        Line(Mark mark, int number, int text) {
            this.mark = mark;
            this.number = number;
            this.text = text;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Line)) return false;
            Line o = (Line) other;
            return mark == o.mark && number == o.number && text == o.text;
        }

        @Override
        public int hashCode() {
            return Objects.hash(mark, number, text);
        }

        @Override
        public String toString() {
            return mark + (number > 0 ? " " + number : "") + " " + text;
        }
    }

    /** A button: its text and what it does. */
    static final class Button {
        final int text;
        final Press press;

        Button(int text, Press press) {
            this.text = text;
            this.press = press;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Button && ((Button) other).text == text && ((Button) other).press == press;
        }

        @Override
        public int hashCode() {
            return Objects.hash(text, press);
        }

        @Override
        public String toString() {
            return press.toString();
        }
    }

    /** A count, drawn as the plural {@code plural} of {@code count}. */
    static final class Count {
        final int plural;
        final int count;

        Count(int plural, int count) {
            this.plural = plural;
            this.count = count;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Count && ((Count) other).plural == plural && ((Count) other).count == count;
        }

        @Override
        public int hashCode() {
            return Objects.hash(plural, count);
        }

        @Override
        public String toString() {
            return plural + "(" + count + ")";
        }
    }

    /** A row of the clean-up's offer: a family group's text (the asset's), ticked or not. Focusable; Select ticks it. */
    static final class Row {
        final String label;
        final boolean ticked;

        Row(String label, boolean ticked) {
            this.label = label;
            this.ticked = ticked;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Row && ((Row) other).label.equals(label) && ((Row) other).ticked == ticked;
        }

        @Override
        public int hashCode() {
            return Objects.hash(label, ticked);
        }

        @Override
        public String toString() {
            return (ticked ? "[x] " : "[ ] ") + label;
        }
    }

    /** One step as drawn. Immutable; equal pages draw alike. */
    static final class Page {
        final int title;
        /** The text under the title, before the lines; 0 for none. */
        final int text;
        final List<Line> lines;
        /** The text after the lines; 0 for none. */
        final int textAfter;
        /** Whether the address of the computer route follows the texts. */
        final boolean address;
        /** The wider card (the steps with instructions or a list). */
        final boolean wide;
        /** The button on the left (the choice that changes nothing), or null. */
        final Button left;
        /** The button on the right (the action, or the only button), or null. */
        final Button right;
        final Focus focus;
        /** The counts that fill {@link #text}'s {@code %1$s}, joined by a space; empty for a plain text. */
        final List<Count> counts;
        /** The text over the rows ("Also switch off:"), or on Done over the lines of what is missing; 0 for none. */
        final int rowsLabel;
        /** The clean-up offer's rows; empty on every other page. */
        final List<Row> rows;

        Page(int title, int text, List<Line> lines, int textAfter, boolean address, boolean wide, Button left,
             Button right, Focus focus) {
            this(title, text, Collections.emptyList(), lines, textAfter, address, wide, left, right, focus, 0,
                    Collections.emptyList());
        }

        Page(int title, int text, List<Count> counts, List<Line> lines, int textAfter, boolean address, boolean wide,
             Button left, Button right, Focus focus, int rowsLabel, List<Row> rows) {
            this.counts = Collections.unmodifiableList(new ArrayList<>(counts));
            this.rowsLabel = rowsLabel;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            this.title = title;
            this.text = text;
            this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
            this.textAfter = textAfter;
            this.address = address;
            this.wide = wide;
            this.left = left;
            this.right = right;
            this.focus = focus;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Page)) return false;
            Page o = (Page) other;
            return sameButTicks(o) && rows.equals(o.rows);
        }

        /**
         * True when {@code o} is this page with at most other ticks on its rows: the dialog then only redraws the ticks
         * and the focus stays on the row.
         */
        boolean sameButTicks(Page o) {
            if (o == null || title != o.title || text != o.text || !counts.equals(o.counts) || !lines.equals(o.lines)
                    || textAfter != o.textAfter || address != o.address || wide != o.wide
                    || !Objects.equals(left, o.left) || !Objects.equals(right, o.right) || focus != o.focus
                    || rowsLabel != o.rowsLabel || rows.size() != o.rows.size()) {
                return false;
            }
            for (int i = 0; i < rows.size(); i++) {
                if (!rows.get(i).label.equals(o.rows.get(i).label)) return false;
            }
            return true;
        }

        @Override
        public int hashCode() {
            return Objects.hash(title, text, counts, lines, textAfter, address, wide, left, right, focus, rowsLabel,
                    rows);
        }

        @Override
        public String toString() {
            return "Page{" + title + ", " + lines.size() + " lines, " + rows.size() + " rows, " + left + " | " + right
                    + ", " + focus + "}";
        }
    }

    private static final List<Line> NO_LINES = Collections.emptyList();
    private static final List<Row> NO_ROWS = Collections.emptyList();

    private HomeSetupPage() {
    }

    /**
     * The page for the step {@code steps} is on.
     *
     * @param work    on Working, what is being done (null: reading)
     * @param stage   on Working, the run's last stage, or null before the first
     * @param missing on Done, the permissions OwnYourTV does not have; not looked at on any other step
     */
    static Page of(HomeSetupSteps steps, Work work, HomeSetupRun.Stage stage, Set<Missing> missing) {
        switch (steps.step()) {
            case INTRO:
                return two(R.string.oytv_home_setup_intro_title, R.string.oytv_home_setup_intro_text,
                        button(R.string.oytv_home_setup_not_now, Press.NOT_NOW),
                        button(R.string.oytv_home_setup_continue, Press.CONTINUE));
            case DEBUGGING:
                return new Page(R.string.oytv_home_setup_debugging_title, 0, Arrays.asList(
                        new Line(Mark.NUMBER, 1, R.string.oytv_home_setup_debugging_1),
                        new Line(Mark.NUMBER, 2, R.string.oytv_home_setup_debugging_2),
                        new Line(Mark.NUMBER, 3, R.string.oytv_home_setup_debugging_3)),
                        R.string.oytv_home_setup_debugging_text, false, true,
                        button(R.string.oytv_home_setup_back, Press.BACK),
                        button(R.string.oytv_home_setup_open_settings, Press.OPEN_SETTINGS), Focus.LEFT);
            case ALLOW:
                if (steps.waiting()) {
                    return none(R.string.oytv_home_setup_allow_title, R.string.oytv_home_setup_allow_waiting);
                }
                return two(R.string.oytv_home_setup_allow_title, R.string.oytv_home_setup_allow_text,
                        button(R.string.oytv_home_setup_back, Press.BACK),
                        button(R.string.oytv_home_setup_continue, Press.CONTINUE));
            case NOT_ALLOWED: {
                boolean tick = steps.notAllowed() == HomeSetupSteps.NotAllowed.TICK_MISSING;
                return two(tick ? R.string.oytv_home_setup_tick_title : R.string.oytv_home_setup_not_allowed_title,
                        tick ? R.string.oytv_home_setup_tick_text : R.string.oytv_home_setup_not_allowed_text,
                        button(R.string.oytv_home_setup_back, Press.BACK),
                        button(R.string.oytv_home_setup_try_again, Press.TRY_AGAIN));
            }
            case WIFI: {
                Button back = button(R.string.oytv_home_setup_back, Press.BACK);
                Button check = button(R.string.oytv_home_setup_check_again, Press.CHECK_AGAIN);
                if (steps.wifi() == HomeSetupRules.Wifi.NO_OWNER_READ) {
                    return new Page(R.string.oytv_home_setup_computer_title, R.string.oytv_home_setup_wifi_no_owner_text,
                            NO_LINES, 0, true, false, back, check, Focus.LEFT);
                }
                return two(R.string.oytv_home_setup_wifi_title, R.string.oytv_home_setup_wifi_text, back, check);
            }
            case CANNOT:
                return cannot(steps);
            case CONFIRM: {
                List<Line> lines = new ArrayList<>();
                lines.add(new Line(Mark.DOT, 0, R.string.oytv_home_setup_confirm_home));
                if (steps.helperOff()) lines.add(new Line(Mark.DOT, 0, R.string.oytv_home_setup_confirm_helper));
                return new Page(R.string.oytv_home_setup_confirm_title, R.string.oytv_home_setup_confirm_text, lines,
                        steps.helperOff() ? R.string.oytv_home_setup_confirm_after_helper
                                : R.string.oytv_home_setup_confirm_after,
                        false, true, button(R.string.oytv_home_setup_not_now, Press.NOT_NOW),
                        button(R.string.oytv_home_setup_confirm_action, Press.CONFIRM), Focus.LEFT);
            }
            case WORKING:
                return working(work == null ? Work.READING : work, stage, steps.helperOff());
            case CLEANUP:
                return cleanup(steps);
            case RESTART: {
                if (steps.restarting()) {
                    return none(R.string.oytv_home_setup_restart_title, R.string.oytv_home_setup_restarting);
                }
                int text = steps.restartRefused() ? R.string.oytv_home_setup_restart_refused
                        : steps.restartNotDone() ? R.string.oytv_home_setup_restart_not_done
                        : R.string.oytv_home_setup_restart_text;
                return one(R.string.oytv_home_setup_restart_title, text, false,
                        button(R.string.oytv_home_setup_restart_now, Press.RESTART_NOW));
            }
            case DONE:
                if (steps.waiting()) return none(R.string.oytv_home_setup_done_title, R.string.oytv_home_setup_switching_off);
                if (steps.debuggingOff()) {
                    return done(R.string.oytv_home_setup_debugging_off, Collections.emptyList(), missing, null,
                            button(R.string.oytv_home_setup_close, Press.CLOSE));
                }
                if (steps.debuggingStillOn()) {
                    // "Close" keeps debugging on, as "Keep it on" does: the key goes, the result is seen.
                    return two(R.string.oytv_home_setup_still_on_title, R.string.oytv_home_setup_still_on_text,
                            button(R.string.oytv_home_setup_close, Press.KEEP_IT_ON),
                            button(R.string.oytv_home_setup_check_again, Press.CHECK_AGAIN));
                }
                Button keep = button(R.string.oytv_home_setup_keep_it_on, Press.KEEP_IT_ON);
                Button switchOff = button(R.string.oytv_home_setup_switch_it_off, Press.SWITCH_IT_OFF);
                if (steps.cleanedOff() >= 0) {
                    // Boards 10h and 10i: the clean-up's counts in the text.
                    List<Count> counts = new ArrayList<>();
                    counts.add(new Count(R.plurals.oytv_cleanup_done_off, steps.cleanedOff()));
                    if (steps.cleanupRefused() > 0) {
                        counts.add(new Count(R.plurals.oytv_cleanup_done_refused, steps.cleanupRefused()));
                    }
                    return done(R.string.oytv_cleanup_done_text, counts, missing, keep, switchOff);
                }
                return done(R.string.oytv_home_setup_done_text, Collections.emptyList(), missing, keep, switchOff);
            case PUT_BACK: {
                Button close = button(R.string.oytv_home_setup_close, Press.CLOSE);
                if (steps.putBackStopped()) {
                    // Stopped in the clean-up's part: the settings row reads "Put the TV's home screen back".
                    return one(R.string.oytv_home_setup_not_back_title, steps.putBackStoppedInCleanup()
                            ? R.string.oytv_cleanup_not_back_text : R.string.oytv_home_setup_not_back_text, true, close);
                }
                if (steps.notesLost()) {
                    return one(R.string.oytv_home_setup_back_title, R.string.oytv_cleanup_notes_lost_text, false, close);
                }
                boolean asked = steps.reason() == null || steps.reason() == HomeSetupState.Reason.ASKED;
                return one(R.string.oytv_home_setup_back_title,
                        asked ? R.string.oytv_home_setup_back_text : R.string.oytv_home_setup_back_failed_text, false,
                        close);
            }
            case PUT_BACK_CONFIRM:
                return two(R.string.oytv_home_setup_put_back_title, steps.cleanedUp()
                                ? R.string.oytv_cleanup_put_back_text : R.string.oytv_home_setup_put_back_text,
                        button(R.string.oytv_home_setup_not_now, Press.NOT_NOW),
                        button(R.string.oytv_home_setup_put_it_back, Press.PUT_IT_BACK));
            case FINISHED:
            default:
                return null;
        }
    }

    /**
     * The clean-up's offer (boards 10e, 10f): the list's size, the family groups as rows (none ticked at first), focus
     * on "Keep everything".
     */
    private static Page cleanup(HomeSetupSteps steps) {
        CleanupModels.Model model = steps.cleanupModel();
        List<Row> rows = new ArrayList<>();
        int size = 0;
        if (model != null) {
            size = model.packages().size();
            for (int i = 0; i < model.family().size(); i++) {
                rows.add(new Row(model.family().get(i).label(), steps.ticked(i)));
            }
        }
        return new Page(R.string.oytv_cleanup_offer_title, R.string.oytv_cleanup_offer_text,
                Collections.singletonList(new Count(R.plurals.oytv_cleanup_apps, size)), NO_LINES, 0, false, true,
                button(R.string.oytv_cleanup_keep_everything, Press.KEEP_EVERYTHING),
                button(R.string.oytv_cleanup_switch_them_off, Press.SWITCH_THEM_OFF), Focus.LEFT,
                rows.isEmpty() ? 0 : R.string.oytv_cleanup_also, rows);
    }

    /**
     * "All set": {@code text} with its counts, and under it what is missing, a line each, on the wider card. The focus
     * is on the button on the right. Nothing missing: no label and no line.
     */
    private static Page done(int text, List<Count> counts, Set<Missing> missing, Button left, Button right) {
        List<Line> lines = new ArrayList<>();
        for (Missing permission : Missing.values()) {
            if (missing.contains(permission)) lines.add(new Line(Mark.DOT, 0, permission.text));
        }
        boolean some = !lines.isEmpty();
        return new Page(R.string.oytv_home_setup_done_title, text, counts, lines, 0, false, some, left, right,
                Focus.RIGHT, some ? R.string.oytv_home_setup_missing : 0, NO_ROWS);
    }

    /** Cannot, by its reason. */
    private static Page cannot(HomeSetupSteps steps) {
        Button close = button(R.string.oytv_home_setup_close, Press.CLOSE);
        HomeSetupSteps.Why why = steps.cannot();
        if (why == null) why = HomeSetupSteps.Why.UNKNOWN_HOME;
        switch (why) {
            case STOPPED:
                return new Page(R.string.oytv_home_setup_stopped_title, R.string.oytv_home_setup_stopped_text, NO_LINES,
                        steps.restartAdvised() ? R.string.oytv_home_setup_restart_once : 0, false, false, null, close,
                        Focus.RIGHT);
            case INTERRUPTED:
                return one(R.string.oytv_home_setup_interrupted_title, R.string.oytv_home_setup_interrupted_text,
                        false, close);
            case RECORD_UNREADABLE:
                return one(R.string.oytv_home_setup_unreadable_title, R.string.oytv_home_setup_unreadable_text, true,
                        close);
            case NOT_TAKEN_OVER:
                return one(R.string.oytv_home_setup_not_taken_over_title,
                        R.string.oytv_home_setup_not_taken_over_text, true, close);
            default:
                // The rules' reasons, and the setup helper found on again after the restart: the computer route.
                return one(R.string.oytv_home_setup_computer_title, R.string.oytv_home_setup_cannot_text, true, close);
        }
    }

    /** Working: the lines of what is being done, the one under way and the ones done before it. */
    private static Page working(Work work, HomeSetupRun.Stage stage, boolean helperOff) {
        switch (work) {
            case PUTTING_BACK:
                return none(R.string.oytv_home_setup_putting_back, R.string.oytv_home_setup_keep_on);
            case TAKEOVER: {
                int[] lines = {R.string.oytv_home_setup_line_start, R.string.oytv_home_setup_line_preparing,
                        R.string.oytv_home_setup_line_switching, R.string.oytv_home_setup_line_checking};
                return lines(R.string.oytv_home_setup_setting_up, lines, takeoverIndex(stage));
            }
            case TAKEOVER_RESTART: {
                int[] lines = helperOff
                        ? new int[]{R.string.oytv_home_setup_line_start, R.string.oytv_home_setup_line_preparing,
                                R.string.oytv_home_setup_line_helper}
                        : new int[]{R.string.oytv_home_setup_line_start, R.string.oytv_home_setup_line_preparing};
                return lines(R.string.oytv_home_setup_setting_up, lines, Math.min(takeoverIndex(stage), lines.length - 1));
            }
            case CLEANUP: {
                int[] lines = {R.string.oytv_cleanup_line_checking_apps, R.string.oytv_cleanup_line_switching,
                        R.string.oytv_cleanup_line_buttons, R.string.oytv_home_setup_line_checking};
                return lines(R.string.oytv_cleanup_working, lines, cleanupIndex(stage));
            }
            case FINISHING: {
                int[] lines = {R.string.oytv_home_setup_line_switching, R.string.oytv_home_setup_line_checking};
                return lines(R.string.oytv_home_setup_finishing, lines, stage == HomeSetupRun.Stage.VERIFYING ? 1 : 0);
            }
            case READING:
            default:
                return none(R.string.oytv_home_setup_setting_up, R.string.oytv_home_setup_keep_on);
        }
    }

    /** The line under way in a takeover, by the run's stage: the start check, preparing, the switch, the checks. */
    private static int takeoverIndex(HomeSetupRun.Stage stage) {
        if (stage == null) return 0;
        switch (stage) {
            case PERMISSIONS:
            case COMPILE:
                return 1;
            case SWITCHING_OFF_HELPER:
            case SWITCHING:
                return 2;
            case VERIFYING:
                return 3;
            case SAVING:
            case START_CHECK:
            default:
                return 0;
        }
    }

    /** The clean-up's line under way, by the run's stage: checking, switching off (Home again too), buttons, checking. */
    private static int cleanupIndex(HomeSetupRun.Stage stage) {
        if (stage == null) return 0;
        switch (stage) {
            case CLEANUP_SWITCHING:
            case CLEANUP_HOME:
                return 1;
            case CLEANUP_BUTTONS:
                return 2;
            case CLEANUP_VERIFYING:
                return 3;
            case CLEANUP_CHECKING:
            default:
                return 0;
        }
    }

    private static Page lines(int title, int[] texts, int now) {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            lines.add(new Line(i < now ? Mark.DONE : i == now ? Mark.NOW : Mark.WAIT, 0, texts[i]));
        }
        return new Page(title, 0, lines, R.string.oytv_home_setup_keep_on, false, false, null, null, Focus.NONE);
    }

    /** Title, text and two buttons, focus on the left one (the choice that changes nothing). */
    private static Page two(int title, int text, Button left, Button right) {
        return new Page(title, text, NO_LINES, 0, false, false, left, right, Focus.LEFT);
    }

    /** Title, text, maybe the address, and one button, which has the focus. */
    private static Page one(int title, int text, boolean address, Button only) {
        return new Page(title, text, NO_LINES, 0, address, false, null, only, Focus.RIGHT);
    }

    /** Title and text, no buttons. */
    private static Page none(int title, int text) {
        return new Page(title, text, NO_LINES, 0, false, false, null, null, Focus.NONE);
    }

    private static Button button(int text, Press press) {
        return new Button(text, press);
    }
}

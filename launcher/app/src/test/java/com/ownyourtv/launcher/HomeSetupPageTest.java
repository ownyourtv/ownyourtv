package com.ownyourtv.launcher;

import com.gathin.tvhome.R;
import com.ownyourtv.launcher.HomeSetupPage.Focus;
import com.ownyourtv.launcher.HomeSetupPage.Line;
import com.ownyourtv.launcher.HomeSetupPage.Mark;
import com.ownyourtv.launcher.HomeSetupPage.Missing;
import com.ownyourtv.launcher.HomeSetupPage.Page;
import com.ownyourtv.launcher.HomeSetupPage.Press;
import com.ownyourtv.launcher.HomeSetupPage.Work;
import com.ownyourtv.setup.CleanupModels;
import com.ownyourtv.setup.CleanupState;
import com.ownyourtv.setup.HomeSetupRules;
import com.ownyourtv.setup.HomeSetupRun;
import com.ownyourtv.setup.HomeSetupState;
import com.ownyourtv.setup.HomeSetupSteps;
import com.ownyourtv.setup.TestStates;
import com.ownyourtv.setup.TvFacts;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Every step and variant of "Set up as Home" maps to its texts, buttons and first focus (the approved mock, boards 1 to
 * 11d, and the step's plan): focus on the choice that changes nothing, except "Switch it off" on Done.
 */
public class HomeSetupPageTest {
    private static Page page(HomeSetupSteps steps) {
        return page(steps, null, null);
    }

    private static Page page(HomeSetupSteps steps, Work work, HomeSetupRun.Stage stage) {
        return HomeSetupPage.of(steps, work, stage, Collections.emptySet());
    }

    /** With {@code missing} of the permissions not given. */
    private static Page page(HomeSetupSteps steps, Missing... missing) {
        return HomeSetupPage.of(steps, null, null, new HashSet<>(Arrays.asList(missing)));
    }

    private static HomeSetupSteps intro() {
        return HomeSetupSteps.start(HomeSetupSteps.Start.OFFER);
    }

    private static HomeSetupSteps debugging() {
        HomeSetupSteps s = intro();
        s.onContinue();
        return s;
    }

    private static HomeSetupSteps allow() {
        HomeSetupSteps s = debugging();
        s.onPort(true);
        return s;
    }

    private static HomeSetupSteps reading() {
        HomeSetupSteps s = allow();
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        return s;
    }

    private static HomeSetupSteps decided(HomeSetupRules.Decision decision) {
        HomeSetupSteps s = reading();
        s.onDecision(decision);
        return s;
    }

    private static HomeSetupRules.Decision decide(TvFacts facts) {
        return HomeSetupRules.decide(facts, "com.ownyourtv.launcher",
                "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity");
    }

    private static TvFacts facts(String home, List<String> owners) {
        return new TvFacts(34, "model", "twilight", home, Arrays.asList(TestStates.STOCK + "/.MainActivity",
                "com.ownyourtv.launcher/com.gathin.tvhome.MainActivity",
                "com.google.android.tungsten.setupwraith/.MainActivity"),
                new java.util.HashSet<>(Arrays.asList(TestStates.STOCK, "com.google.android.tungsten.setupwraith")),
                Collections.emptySet(), owners, "0", null);
    }

    private static HomeSetupSteps resumed(HomeSetupState.Journal journal, boolean unseen, HomeSetupState.Reason why) {
        return HomeSetupSteps.resume(TestStates.of(journal, unseen, why), false, 5);
    }

    private static HomeSetupSteps restart() {
        return resumed(HomeSetupState.Journal.HELPER_OFF, true, null);
    }

    private static HomeSetupSteps done() {
        return resumed(HomeSetupState.Journal.DONE, true, null);
    }

    private static void buttons(Page page, Press left, int leftText, Press right, int rightText, Focus focus) {
        assertEquals(left, page.left == null ? null : page.left.press);
        if (left != null) assertEquals(leftText, page.left.text);
        assertEquals(right, page.right == null ? null : page.right.press);
        if (right != null) assertEquals(rightText, page.right.text);
        assertEquals(focus, page.focus);
    }

    private static void close(Page page) {
        buttons(page, null, 0, Press.CLOSE, R.string.oytv_home_setup_close, Focus.RIGHT);
    }

    @Test public void introOffersNotNowAndContinue() {
        Page page = page(intro());
        assertEquals(R.string.oytv_home_setup_intro_title, page.title);
        assertEquals(R.string.oytv_home_setup_intro_text, page.text);
        assertFalse(page.wide);
        buttons(page, Press.NOT_NOW, R.string.oytv_home_setup_not_now, Press.CONTINUE,
                R.string.oytv_home_setup_continue, Focus.LEFT);
    }

    @Test public void debuggingHasItsThreeNumberedSteps() {
        Page page = page(debugging());
        assertEquals(R.string.oytv_home_setup_debugging_title, page.title);
        assertEquals(Arrays.asList(new Line(Mark.NUMBER, 1, R.string.oytv_home_setup_debugging_1),
                new Line(Mark.NUMBER, 2, R.string.oytv_home_setup_debugging_2),
                new Line(Mark.NUMBER, 3, R.string.oytv_home_setup_debugging_3)), page.lines);
        assertEquals(R.string.oytv_home_setup_debugging_text, page.textAfter);
        assertTrue(page.wide);
        buttons(page, Press.BACK, R.string.oytv_home_setup_back, Press.OPEN_SETTINGS,
                R.string.oytv_home_setup_open_settings, Focus.LEFT);
    }

    @Test public void allowAndItsWait() {
        HomeSetupSteps s = allow();
        Page page = page(s);
        assertEquals(R.string.oytv_home_setup_allow_title, page.title);
        assertEquals(R.string.oytv_home_setup_allow_text, page.text);
        buttons(page, Press.BACK, R.string.oytv_home_setup_back, Press.CONTINUE, R.string.oytv_home_setup_continue,
                Focus.LEFT);
        s.onContinue();
        Page waiting = page(s);
        assertEquals(R.string.oytv_home_setup_allow_title, waiting.title);
        assertEquals(R.string.oytv_home_setup_allow_waiting, waiting.text);
        buttons(waiting, null, 0, null, 0, Focus.NONE);
    }

    @Test public void notAllowedAndTheTickMissing() {
        HomeSetupSteps refused = allow();
        refused.onContinue();
        refused.onNotAllowed(HomeSetupSteps.NotAllowed.REFUSED);
        Page page = page(refused);
        assertEquals(R.string.oytv_home_setup_not_allowed_title, page.title);
        assertEquals(R.string.oytv_home_setup_not_allowed_text, page.text);
        buttons(page, Press.BACK, R.string.oytv_home_setup_back, Press.TRY_AGAIN, R.string.oytv_home_setup_try_again,
                Focus.LEFT);

        HomeSetupSteps tick = allow();
        tick.onContinue();
        tick.onConnected();
        tick.onNotAllowed(HomeSetupSteps.NotAllowed.TICK_MISSING);
        Page again = page(tick);
        assertEquals(R.string.oytv_home_setup_tick_title, again.title);
        assertEquals(R.string.oytv_home_setup_tick_text, again.text);
        buttons(again, Press.BACK, R.string.oytv_home_setup_back, Press.TRY_AGAIN, R.string.oytv_home_setup_try_again,
                Focus.LEFT);
    }

    @Test public void wifiAndNoOwnerRead() {
        Page helper = page(decided(decide(facts(TestStates.STOCK + "/.MainActivity",
                Collections.singletonList("com.google.android.tungsten.setupwraith:10031")))));
        assertEquals(R.string.oytv_home_setup_wifi_title, helper.title);
        assertEquals(R.string.oytv_home_setup_wifi_text, helper.text);
        assertFalse(helper.address);
        buttons(helper, Press.BACK, R.string.oytv_home_setup_back, Press.CHECK_AGAIN,
                R.string.oytv_home_setup_check_again, Focus.LEFT);

        Page cable = page(decided(decide(facts(TestStates.STOCK + "/.MainActivity", Collections.emptyList()))));
        assertEquals(R.string.oytv_home_setup_computer_title, cable.title);
        assertEquals(R.string.oytv_home_setup_wifi_no_owner_text, cable.text);
        assertTrue(cable.address);
        buttons(cable, Press.BACK, R.string.oytv_home_setup_back, Press.CHECK_AGAIN,
                R.string.oytv_home_setup_check_again, Focus.LEFT);
    }

    @Test public void cannotByItsReason() {
        Page unknown = page(decided(decide(facts("com.example.other/.Home",
                Collections.singletonList("android.uid.system:1000")))));
        assertEquals(R.string.oytv_home_setup_computer_title, unknown.title);
        assertEquals(R.string.oytv_home_setup_cannot_text, unknown.text);
        assertTrue(unknown.address);
        close(unknown);

        HomeSetupSteps stopped = decided(TestStates.decision(true));
        stopped.onConfirm();
        stopped.onRunEnded(HomeSetupRun.Outcome.NOT_STARTED, HomeSetupState.EMPTY);
        Page early = page(stopped);
        assertEquals(R.string.oytv_home_setup_stopped_title, early.title);
        assertEquals(R.string.oytv_home_setup_stopped_text, early.text);
        assertEquals("no restart when OwnYourTV was not started", 0, early.textAfter);
        close(early);

        HomeSetupSteps started = decided(TestStates.decision(true));
        started.onConfirm();
        started.onRunEnded(HomeSetupRun.Outcome.STOPPED, HomeSetupState.EMPTY);
        Page restartOnce = page(started);
        assertEquals(R.string.oytv_home_setup_stopped_text, restartOnce.text);
        assertEquals(R.string.oytv_home_setup_restart_once, restartOnce.textAfter);
        close(restartOnce);

        HomeSetupSteps lost = decided(TestStates.decision(true));
        lost.onConfirm();
        lost.onRunEnded(HomeSetupRun.Outcome.INTERRUPTED, HomeSetupState.EMPTY);
        Page interrupted = page(lost);
        assertEquals(R.string.oytv_home_setup_interrupted_title, interrupted.title);
        assertEquals(R.string.oytv_home_setup_interrupted_text, interrupted.text);
        assertFalse(interrupted.address);
        close(interrupted);

        Page unreadable = page(HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST, true));
        assertEquals(R.string.oytv_home_setup_unreadable_title, unreadable.title);
        assertEquals(R.string.oytv_home_setup_unreadable_text, unreadable.text);
        assertTrue(unreadable.address);
        close(unreadable);

        HomeSetupSteps nothing = HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST);
        nothing.onPutBackConfirmed();
        nothing.onPort(true);
        nothing.onContinue();
        nothing.onConnected();
        nothing.onKeyProved();
        nothing.onRunEnded(HomeSetupRun.Outcome.NOTHING, HomeSetupState.EMPTY);
        Page computer = page(nothing);
        assertEquals(R.string.oytv_home_setup_not_taken_over_title, computer.title);
        assertEquals(R.string.oytv_home_setup_not_taken_over_text, computer.text);
        assertTrue(computer.address);
        close(computer);

        // After the restart (boot 6 > 5) the setup helper was on again.
        HomeSetupSteps cameBack = HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.HELPER_OFF, true), false, 6);
        cameBack.onRunEnded(HomeSetupRun.Outcome.HELPER_CAME_BACK, HomeSetupState.EMPTY);
        Page helper = page(cameBack);
        assertEquals(R.string.oytv_home_setup_computer_title, helper.title);
        assertEquals(R.string.oytv_home_setup_cannot_text, helper.text);
        close(helper);
    }

    @Test public void confirmWithAndWithoutTheSetupHelper() {
        Page both = page(decided(TestStates.decision(true)));
        assertEquals(R.string.oytv_home_setup_confirm_title, both.title);
        assertEquals(R.string.oytv_home_setup_confirm_text, both.text);
        assertEquals(Arrays.asList(new Line(Mark.DOT, 0, R.string.oytv_home_setup_confirm_home),
                new Line(Mark.DOT, 0, R.string.oytv_home_setup_confirm_helper)), both.lines);
        assertEquals(R.string.oytv_home_setup_confirm_after_helper, both.textAfter);
        assertTrue(both.wide);
        buttons(both, Press.NOT_NOW, R.string.oytv_home_setup_not_now, Press.CONFIRM,
                R.string.oytv_home_setup_confirm_action, Focus.LEFT);

        Page stockOnly = page(decided(TestStates.decision(false)));
        assertEquals(Collections.singletonList(new Line(Mark.DOT, 0, R.string.oytv_home_setup_confirm_home)),
                stockOnly.lines);
        assertEquals(R.string.oytv_home_setup_confirm_after, stockOnly.textAfter);
    }

    @Test public void workingBeforeTheRestart() {
        HomeSetupSteps s = decided(TestStates.decision(true));
        s.onConfirm();
        Page first = page(s, Work.TAKEOVER_RESTART, HomeSetupRun.Stage.START_CHECK);
        assertEquals(R.string.oytv_home_setup_setting_up, first.title);
        assertEquals(Arrays.asList(new Line(Mark.NOW, 0, R.string.oytv_home_setup_line_start),
                new Line(Mark.WAIT, 0, R.string.oytv_home_setup_line_preparing),
                new Line(Mark.WAIT, 0, R.string.oytv_home_setup_line_helper)), first.lines);
        assertEquals(R.string.oytv_home_setup_keep_on, first.textAfter);
        buttons(first, null, 0, null, 0, Focus.NONE);
        // Board 8a.
        Page helper = page(s, Work.TAKEOVER_RESTART, HomeSetupRun.Stage.SWITCHING_OFF_HELPER);
        assertEquals(Arrays.asList(new Line(Mark.DONE, 0, R.string.oytv_home_setup_line_start),
                new Line(Mark.DONE, 0, R.string.oytv_home_setup_line_preparing),
                new Line(Mark.NOW, 0, R.string.oytv_home_setup_line_helper)), helper.lines);
        assertEquals(1, page(s, Work.TAKEOVER_RESTART, HomeSetupRun.Stage.COMPILE).lines.stream()
                .filter(line -> line.mark == Mark.DONE).count());
    }

    @Test public void workingWithoutTheRestartAndAfterIt() {
        HomeSetupSteps s = decided(TestStates.decision(false));
        s.onConfirm();
        // Board 8c.
        Page direct = page(s, Work.TAKEOVER, HomeSetupRun.Stage.SWITCHING);
        assertEquals(R.string.oytv_home_setup_setting_up, direct.title);
        assertEquals(Arrays.asList(new Line(Mark.DONE, 0, R.string.oytv_home_setup_line_start),
                new Line(Mark.DONE, 0, R.string.oytv_home_setup_line_preparing),
                new Line(Mark.NOW, 0, R.string.oytv_home_setup_line_switching),
                new Line(Mark.WAIT, 0, R.string.oytv_home_setup_line_checking)), direct.lines);
        assertEquals(Mark.NOW, page(s, Work.TAKEOVER, HomeSetupRun.Stage.VERIFYING).lines.get(3).mark);

        // Board 8b: after the restart.
        HomeSetupSteps after = HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.HELPER_OFF, true), false, 6);
        Page finishing = page(after, Work.FINISHING, null);
        assertEquals(R.string.oytv_home_setup_finishing, finishing.title);
        assertEquals(Arrays.asList(new Line(Mark.NOW, 0, R.string.oytv_home_setup_line_switching),
                new Line(Mark.WAIT, 0, R.string.oytv_home_setup_line_checking)), finishing.lines);
        assertEquals(R.string.oytv_home_setup_keep_on, finishing.textAfter);
        Page checking = page(after, Work.FINISHING, HomeSetupRun.Stage.VERIFYING);
        assertEquals(Arrays.asList(new Line(Mark.DONE, 0, R.string.oytv_home_setup_line_switching),
                new Line(Mark.NOW, 0, R.string.oytv_home_setup_line_checking)), checking.lines);
    }

    @Test public void workingWhileReadingAndPuttingBack() {
        Page reading = page(reading());
        assertEquals(R.string.oytv_home_setup_setting_up, reading.title);
        assertEquals(R.string.oytv_home_setup_keep_on, reading.text);
        assertTrue(reading.lines.isEmpty());
        buttons(reading, null, 0, null, 0, Focus.NONE);

        // Board 8d.
        Page back = page(reading(), Work.PUTTING_BACK, HomeSetupRun.Stage.PUTTING_BACK);
        assertEquals(R.string.oytv_home_setup_putting_back, back.title);
        assertEquals(R.string.oytv_home_setup_keep_on, back.text);
        buttons(back, null, 0, null, 0, Focus.NONE);
    }

    @Test public void restartAndItsVariants() {
        HomeSetupSteps s = restart();
        Page page = page(s);
        assertEquals(R.string.oytv_home_setup_restart_title, page.title);
        assertEquals(R.string.oytv_home_setup_restart_text, page.text);
        buttons(page, null, 0, Press.RESTART_NOW, R.string.oytv_home_setup_restart_now, Focus.RIGHT);

        s.onRestartNow();
        Page restarting = page(s);
        assertEquals(R.string.oytv_home_setup_restart_title, restarting.title);
        assertEquals(R.string.oytv_home_setup_restarting, restarting.text);
        buttons(restarting, null, 0, null, 0, Focus.NONE);

        s.onRunEnded(HomeSetupRun.Outcome.RESTARTING, HomeSetupState.EMPTY);
        s.onRestartTimedOut();
        Page notDone = page(s);
        assertEquals(R.string.oytv_home_setup_restart_not_done, notDone.text);
        buttons(notDone, null, 0, Press.RESTART_NOW, R.string.oytv_home_setup_restart_now, Focus.RIGHT);

        s.onRestartNow();
        s.onRunEnded(HomeSetupRun.Outcome.RESTART_REFUSED, HomeSetupState.EMPTY);
        Page refused = page(s);
        assertEquals(R.string.oytv_home_setup_restart_refused, refused.text);
        buttons(refused, null, 0, Press.RESTART_NOW, R.string.oytv_home_setup_restart_now, Focus.RIGHT);
    }

    @Test public void doneFocusesSwitchItOff() {
        HomeSetupSteps s = done();
        Page page = page(s);
        assertEquals(R.string.oytv_home_setup_done_title, page.title);
        assertEquals(R.string.oytv_home_setup_done_text, page.text);
        buttons(page, Press.KEEP_IT_ON, R.string.oytv_home_setup_keep_it_on, Press.SWITCH_IT_OFF,
                R.string.oytv_home_setup_switch_it_off, Focus.RIGHT);

        s.onSwitchItOff();
        Page switching = page(s);
        assertEquals(R.string.oytv_home_setup_done_title, switching.title);
        assertEquals(R.string.oytv_home_setup_switching_off, switching.text);
        buttons(switching, null, 0, null, 0, Focus.NONE);

        s.onDebuggingOff(HomeSetupRules.Debugging.STILL_ON);
        Page stillOn = page(s);
        assertEquals(R.string.oytv_home_setup_still_on_title, stillOn.title);
        assertEquals(R.string.oytv_home_setup_still_on_text, stillOn.text);
        buttons(stillOn, Press.KEEP_IT_ON, R.string.oytv_home_setup_close, Press.CHECK_AGAIN,
                R.string.oytv_home_setup_check_again, Focus.LEFT);

        s.onCheckAgain();
        s.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF);
        Page off = page(s);
        assertEquals(R.string.oytv_home_setup_done_title, off.title);
        assertEquals(R.string.oytv_home_setup_debugging_off, off.text);
        close(off);
    }

    // ---- Done names what is missing ----

    /** {@code page} is {@code whole}, the page with nothing missing, plus the label and {@code texts} as its lines. */
    private static void names(Page whole, Page page, Integer... texts) {
        assertEquals(R.string.oytv_home_setup_missing, page.rowsLabel);
        List<Line> lines = new ArrayList<>();
        for (int text : texts) lines.add(new Line(Mark.DOT, 0, text));
        assertEquals(lines, page.lines);
        assertTrue("the wider card", page.wide);
        assertEquals(whole.title, page.title);
        assertEquals(whole.text, page.text);
        assertEquals(whole.counts, page.counts);
        assertEquals(whole.left, page.left);
        assertEquals(whole.right, page.right);
        assertEquals(whole.focus, page.focus);
        assertEquals(0, page.textAfter);
        assertTrue(page.rows.isEmpty());
    }

    private static void showsNothingExtra(Page page) {
        assertEquals(0, page.rowsLabel);
        assertTrue(page.lines.isEmpty());
        assertFalse(page.wide);
    }

    @Test public void doneNamesEachMissingPermissionAndWhatDoesNotWork() {
        int[] texts = {R.string.oytv_home_setup_missing_location, R.string.oytv_home_setup_missing_updates,
                R.string.oytv_home_setup_missing_secure_settings};
        assertEquals(texts.length, Missing.values().length);
        Page whole = page(done());
        showsNothingExtra(whole);
        for (int i = 0; i < texts.length; i++) names(whole, page(done(), Missing.values()[i]), texts[i]);
        names(whole, page(done(), Missing.SECURE_SETTINGS, Missing.UPDATES, Missing.LOCATION), texts[0], texts[1],
                texts[2]);
    }

    @Test public void doneAfterTheCleanUpNamesThemUnderItsCounts() {
        Page whole = page(cleaned(13, 2));
        showsNothingExtra(whole);
        assertEquals(2, whole.counts.size());
        names(whole, page(cleaned(13, 2), Missing.UPDATES), R.string.oytv_home_setup_missing_updates);
    }

    @Test public void theClosingPageNamesThemTooAndTheOnesBetweenDoNot() {
        HomeSetupSteps s = done();
        s.onSwitchItOff();
        showsNothingExtra(page(s, Missing.values()));
        s.onDebuggingOff(HomeSetupRules.Debugging.STILL_ON);
        showsNothingExtra(page(s, Missing.values()));
        s.onCheckAgain();
        s.onDebuggingOff(HomeSetupRules.Debugging.PROVED_OFF);
        showsNothingExtra(page(s));
        names(page(s), page(s, Missing.LOCATION), R.string.oytv_home_setup_missing_location);
    }

    @Test public void noOtherStepNamesThem() {
        for (HomeSetupSteps s : new HomeSetupSteps[]{intro(), debugging(), allow(), reading(), restart(), offer(),
                decided(TestStates.decision(true)),
                resumed(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.ASKED)}) {
            assertEquals(page(s), page(s, Missing.values()));
        }
    }

    @Test public void putBackAndItsResults() {
        Page ask = page(HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST));
        assertEquals(R.string.oytv_home_setup_put_back_title, ask.title);
        assertEquals(R.string.oytv_home_setup_put_back_text, ask.text);
        buttons(ask, Press.NOT_NOW, R.string.oytv_home_setup_not_now, Press.PUT_IT_BACK,
                R.string.oytv_home_setup_put_it_back, Focus.LEFT);

        Page asked = page(resumed(HomeSetupState.Journal.PUT_BACK, true, HomeSetupState.Reason.ASKED));
        assertEquals(R.string.oytv_home_setup_back_title, asked.title);
        assertEquals(R.string.oytv_home_setup_back_text, asked.text);
        close(asked);

        for (HomeSetupState.Reason why : new HomeSetupState.Reason[]{HomeSetupState.Reason.STOCK_KEPT,
                HomeSetupState.Reason.NOT_VERIFIED, HomeSetupState.Reason.HELPER_CAME_BACK,
                HomeSetupState.Reason.INTERRUPTED}) {
            Page failed = page(resumed(HomeSetupState.Journal.PUT_BACK, true, why));
            assertEquals(why.toString(), R.string.oytv_home_setup_back_title, failed.title);
            assertEquals(why.toString(), R.string.oytv_home_setup_back_failed_text, failed.text);
            close(failed);
        }

        Page notBack = page(resumed(HomeSetupState.Journal.PUTTING_BACK, true, HomeSetupState.Reason.ASKED));
        assertEquals(R.string.oytv_home_setup_not_back_title, notBack.title);
        assertEquals(R.string.oytv_home_setup_not_back_text, notBack.text);
        assertTrue(notBack.address);
        close(notBack);
    }

    @Test public void aFinishedDialogShowsNothing() {
        HomeSetupSteps s = intro();
        s.onNotNow();
        assertNull(page(s));
    }

    @Test public void equalStepsMakeEqualPages() {
        assertEquals(page(intro()), page(intro()));
        assertFalse(page(intro()).equals(page(debugging())));
    }

    // ---- The clean-up (D.b step 3): boards 10e to 10i, 11e, 11f ----

    private static final CleanupModels.Model MODEL = TestStates.model();

    private static HomeSetupSteps offer() {
        HomeSetupSteps s = HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.DONE, true), false, 5,
                TestStates.offered(), MODEL);
        assertEquals(HomeSetupSteps.Step.CLEANUP, s.step());
        return s;
    }

    @Test public void theOfferHasTheListsSizeTheGroupsAsRowsNoneTickedAndFocusOnKeepEverything() {
        Page page = page(offer());
        assertEquals(R.string.oytv_cleanup_offer_title, page.title);
        assertEquals(R.string.oytv_cleanup_offer_text, page.text);
        assertEquals(1, page.counts.size());
        assertEquals(R.plurals.oytv_cleanup_apps, page.counts.get(0).plural);
        assertEquals("board 10e: 15 apps", 15, page.counts.get(0).count);
        assertEquals(R.string.oytv_cleanup_also, page.rowsLabel);
        assertEquals(Arrays.asList("Casting to this TV (Mi cast, screen sharing)",
                "Disney+, HBO Max and YouTube Music", "Photos and videos from USB"),
                Arrays.asList(page.rows.get(0).label, page.rows.get(1).label, page.rows.get(2).label));
        for (HomeSetupPage.Row row : page.rows) assertFalse(row.ticked);
        assertTrue("the wider card", page.wide);
        buttons(page, Press.KEEP_EVERYTHING, R.string.oytv_cleanup_keep_everything, Press.SWITCH_THEM_OFF,
                R.string.oytv_cleanup_switch_them_off, Focus.LEFT);
    }

    @Test public void aTickedRowChangesOnlyItsTick() {
        HomeSetupSteps s = offer();
        Page before = page(s);
        s.onToggle(0);
        Page after = page(s);
        assertTrue(after.rows.get(0).ticked);
        assertFalse(after.rows.get(1).ticked);
        assertFalse(after.equals(before));
        assertTrue(after.sameButTicks(before));
        assertFalse(after.sameButTicks(page(intro())));
    }

    @Test public void theCleanUpsWorkingLines() {
        int[] texts = {R.string.oytv_cleanup_line_checking_apps, R.string.oytv_cleanup_line_switching,
                R.string.oytv_cleanup_line_buttons, R.string.oytv_home_setup_line_checking};
        HomeSetupRun.Stage[] stages = {HomeSetupRun.Stage.CLEANUP_CHECKING, HomeSetupRun.Stage.CLEANUP_SWITCHING,
                HomeSetupRun.Stage.CLEANUP_HOME, HomeSetupRun.Stage.CLEANUP_BUTTONS,
                HomeSetupRun.Stage.CLEANUP_VERIFYING};
        int[] now = {0, 1, 1, 2, 3};
        HomeSetupSteps s = offer();
        s.onSwitchThemOff();
        for (int i = 0; i < stages.length; i++) {
            Page page = page(s, Work.CLEANUP, stages[i]);
            assertEquals(R.string.oytv_cleanup_working, page.title);
            assertEquals(R.string.oytv_home_setup_keep_on, page.textAfter);
            assertEquals(Focus.NONE, page.focus);
            for (int j = 0; j < texts.length; j++) {
                assertEquals(texts[j], page.lines.get(j).text);
                assertEquals(stages[i] + " line " + j, j < now[i] ? Mark.DONE : j == now[i] ? Mark.NOW : Mark.WAIT,
                        page.lines.get(j).mark);
            }
        }
    }

    @Test public void doneSaysHowManyWereSwitchedOffAndHowManyStayOn() {
        Page page = page(cleaned(15, 0));
        assertEquals(R.string.oytv_cleanup_done_text, page.text);
        assertEquals(Collections.singletonList(R.plurals.oytv_cleanup_done_off), plurals(page));
        assertEquals(15, page.counts.get(0).count);
        buttons(page, Press.KEEP_IT_ON, R.string.oytv_home_setup_keep_it_on, Press.SWITCH_IT_OFF,
                R.string.oytv_home_setup_switch_it_off, Focus.RIGHT);
        Page some = page(cleaned(13, 2));
        assertEquals(Arrays.asList(R.plurals.oytv_cleanup_done_off, R.plurals.oytv_cleanup_done_refused),
                plurals(some));
        assertEquals(2, some.counts.get(1).count);
        Page kept = page(HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.DONE, true), false, 5,
                TestStates.cleanup(TestStates.offered(), CleanupState.Journal.DECLINED), MODEL));
        assertEquals("kept: Done as today", R.string.oytv_home_setup_done_text, kept.text);
        assertTrue(kept.counts.isEmpty());
    }

    @Test public void thePutBackOfACleanedTvSaysTheAppsComeBack() {
        Page cleaned = page(HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST, false,
                TestStates.cleaned(3, 0), MODEL));
        assertEquals(R.string.oytv_home_setup_put_back_title, cleaned.title);
        assertEquals(R.string.oytv_cleanup_put_back_text, cleaned.text);
        buttons(cleaned, Press.NOT_NOW, R.string.oytv_home_setup_not_now, Press.PUT_IT_BACK,
                R.string.oytv_home_setup_put_it_back, Focus.LEFT);
        Page plain = page(HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST, false,
                TestStates.cleanup(TestStates.offered(), CleanupState.Journal.DECLINED), MODEL));
        assertEquals(R.string.oytv_home_setup_put_back_text, plain.text);
    }

    @Test public void aPutBackWithoutTheNotesSaysSomeMayStillBeOff() {
        Page lost = page(HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED), false, 5, TestStates.notesLost(), MODEL));
        assertEquals(R.string.oytv_home_setup_back_title, lost.title);
        assertEquals(R.string.oytv_cleanup_notes_lost_text, lost.text);
        close(lost);
        Page usual = page(HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED), false, 5, TestStates.cleanup(TestStates.cleaned(1, 0),
                CleanupState.Journal.PUT_BACK), MODEL));
        assertEquals(R.string.oytv_home_setup_back_text, usual.text);
    }

    /** Done after this session's clean-up. */
    private static HomeSetupSteps cleaned(int off, int refused) {
        HomeSetupSteps s = offer();
        s.onSwitchThemOff();
        s.onRunEnded(HomeSetupRun.Outcome.CLEANED, TestStates.of(HomeSetupState.Journal.DONE, true),
                TestStates.cleaned(off, refused));
        return s;
    }

    @Test public void doneAfterAResumeShowsNoOldCounts() {
        Page page = page(HomeSetupSteps.resume(TestStates.of(HomeSetupState.Journal.DONE, true), false, 5,
                TestStates.cleaned(15, 0), MODEL));
        assertEquals(R.string.oytv_home_setup_done_text, page.text);
        assertTrue(page.counts.isEmpty());
    }

    @Test public void aPutBackStoppedInTheCleanUpsPartNamesTheRowAsItReads() {
        HomeSetupSteps s = HomeSetupSteps.start(HomeSetupSteps.Start.PUT_BACK_REQUEST, false,
                TestStates.cleaned(2, 0), MODEL);
        s.onPutBackConfirmed();
        s.onPort(true);
        s.onContinue();
        s.onConnected();
        s.onKeyProved();
        s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK_STOPPED, TestStates.of(HomeSetupState.Journal.PUTTING_BACK, false,
                HomeSetupState.Reason.ASKED), TestStates.cleanup(TestStates.cleaned(2, 0),
                CleanupState.Journal.PUTTING_BACK));
        Page page = page(s);
        assertEquals(R.string.oytv_home_setup_not_back_title, page.title);
        assertEquals(R.string.oytv_cleanup_not_back_text, page.text);
        assertTrue(page.address);
        close(page);
    }

    @Test public void aPutBackFinishedByRecoveryAfterTheCleanUpsPartEndsAsAsked() {
        HomeSetupSteps s = HomeSetupSteps.resume(TestStates.seen(TestStates.of(HomeSetupState.Journal.DONE, true)),
                false, 5, TestStates.cleanup(TestStates.cleaned(2, 0), CleanupState.Journal.PUTTING_BACK), MODEL);
        s.startEffects();
        s.onRunEnded(HomeSetupRun.Outcome.PUT_BACK, TestStates.of(HomeSetupState.Journal.PUT_BACK, true,
                HomeSetupState.Reason.ASKED), TestStates.cleanup(TestStates.cleaned(2, 0),
                CleanupState.Journal.PUT_BACK));
        assertEquals("board 11b, not 11c", R.string.oytv_home_setup_back_text, page(s).text);
    }

    private static List<Integer> plurals(Page page) {
        List<Integer> out = new java.util.ArrayList<>();
        for (HomeSetupPage.Count count : page.counts) out.add(count.plural);
        return out;
    }
}

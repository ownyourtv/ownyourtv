package com.ownyourtv.setup;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The clean-up's decisions, pure (D.b step 3): which tagged model this TV is, the list to switch off and every guard
 * of the computer route before it (tools/disable.sh, tools/check.py, PROMPT.md), the read-back's verdict, and what the
 * put-back switches on. No Android and no I/O: {@link CleanupRun} reads the TV and carries the answers out. Stateless.
 */
public final class CleanupRules {
    /**
     * Android's core packages and the TV middleware (#884, #1578): tools/disable.sh's {@code CORE_RE}, the same in
     * disable.ps1 and recovery.py (tests/test_core_packages.py holds this copy equal to them).
     */
    static final String CORE_RE = "^(android|android\\.ext\\.(services|shared)|com\\.android\\.sdksandbox|com\\.android\\.location\\.fused|com\\.android\\.systemui|com\\.android\\.shell|com\\.android\\.phone|com\\.android\\.settings|com\\.android\\.tv\\.settings|com\\.(google\\.)?android\\.(permissioncontroller|packageinstaller|ext\\.services|ext\\.shared|modulemetadata)|com\\.google\\.android\\.overlay\\.modules.*|com\\.android\\.providers\\..*|com\\.cltv\\.mal|com\\.mediatek\\.(tis|tv\\.service|tv\\.agent))$";
    /** The content providers tested lists do turn off: tools/disable.sh's {@code CORE_OK}. */
    static final String CORE_OK = "^com\\.android\\.providers\\.(calendar|contacts|userdictionary|blockednumber)$";
    private static final Pattern CORE = Pattern.compile(CORE_RE);
    /**
     * tools/disable.sh's {@code NAME_RE}: the package of a line that starts (after its indent) with
     * {@code <package>/}, whatever follows the slash (an inner class's {@code $} included).
     */
    private static final Pattern LINE_PACKAGE =
            Pattern.compile("([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/.*");
    /** One entry of a {@code settings get} component list: {@code pkg/cls}, an inner class's {@code $} allowed. */
    private static final Pattern SETTING_ENTRY =
            Pattern.compile("([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");
    private static final Pattern CORE_EXCEPTION = Pattern.compile(CORE_OK);

    private CleanupRules() {
    }

    /** The core packages among {@code names}: any at all refuses the whole run, with no override. */
    public static List<String> core(Collection<String> names) {
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (CORE.matcher(name).matches() && !CORE_EXCEPTION.matcher(name).matches()) out.add(name);
        }
        return out;
    }

    /** The tested list and the packages of the ticked groups, in that order, without repeats. */
    public static List<String> wanted(CleanupModels.Model model, Collection<String> ticked) {
        Set<String> out = new LinkedHashSet<>(model.packages());
        for (CleanupModels.Group group : model.family()) {
            if (ticked.contains(group.id())) out.addAll(group.packages());
        }
        return new ArrayList<>(out);
    }

    /**
     * The first, cheap cut, from what {@code facts} hold: only packages listed as enabled (not installed or already off
     * → nothing to do), never ours, the stock launchers or the setup helper (the takeover's), and never a package with
     * a Home candidate ({@code home}, {@link #homePackages}: any app that can be Home stays).
     */
    public static List<String> candidates(List<String> wanted, TvFacts facts, String ours, Set<String> home) {
        List<String> out = new ArrayList<>();
        for (String pkg : wanted) {
            if (!facts.enabled().contains(pkg) || facts.disabled().contains(pkg)) continue;
            if (pkg.equals(ours) || StockLaunchers.known(pkg) || StockLaunchers.SETUP_HELPER.equals(pkg)) continue;
            if (home.contains(pkg)) continue;
            out.add(pkg);
        }
        return out;
    }

    /**
     * The packages of every Home candidate in the Home list's answer ({@link HomeSetupCommands#HOME_LIST}), taken as
     * {@link #handlers} takes them (whatever the class); null when OwnYourTV ({@code ours}) is not among them, which a
     * working answer on a TV it is Home of always has: the guard could not run.
     */
    public static Set<String> homePackages(String answer, String ours) {
        Set<String> out = linePackages(answer);
        return out.contains(ours) ? out : null;
    }

    /**
     * What the viewer uses now: the packages of the accessibility services on (TalkBack), the keyboard and the
     * screensaver, as {@code settings get} printed them. {@code null}, an empty or a blank answer is nothing in use
     * from that setting (the box answers an empty line once our helper left the list, and the computer route writes
     * '' too). Null when any of the three is Java's null (a read that did not end with exit code 0) or a non-empty
     * answer that is not a well-formed list of components: the guard could not run, and nothing is taken for "not in
     * use".
     */
    public static Set<String> inUse(String accessibility, String inputMethod, String screensaver) {
        Set<String> out = new LinkedHashSet<>();
        for (String value : new String[]{accessibility, inputMethod, screensaver}) {
            if (value == null) return null;
            String trimmed = value.trim();
            if (trimmed.equals("null") || trimmed.isEmpty()) continue;
            for (String entry : trimmed.split("[:,]", -1)) {
                Matcher m = SETTING_ENTRY.matcher(entry.trim());
                if (!m.matches()) return null;
                out.add(m.group(1));
            }
        }
        return out;
    }

    /** The package of every line that starts with {@code <package>/}, in order (tools/disable.sh's NAME_RE). */
    static Set<String> linePackages(String answer) {
        Set<String> out = new LinkedHashSet<>();
        if (answer == null) return out;
        for (String raw : answer.split("\r?\n")) {
            Matcher m = LINE_PACKAGE.matcher(raw.trim());
            if (m.matches()) out.add(m.group(1));
        }
        return out;
    }

    /**
     * The apps that answer the channel {@code VIEW} intent and {@code android.settings.SETTINGS}
     * ({@link HomeSetupCommands#HANDLERS}); null when the answer has no Settings app at all, which a working query
     * always has (tools/disable.sh: the firmware has no {@code cmd}, or answered nothing): the guard could not run.
     */
    public static Set<String> handlers(String answer) {
        if (answer == null) return null;
        Set<String> inputs = new LinkedHashSet<>();
        Set<String> settings = new LinkedHashSet<>();
        boolean second = false;
        for (String raw : answer.split("\r?\n")) {
            String line = raw.trim();
            if (line.equals(HomeSetupCommands.HANDLERS_SPLIT)) {
                second = true;
                continue;
            }
            (second ? settings : inputs).addAll(linePackages(line));
        }
        if (!second || settings.isEmpty()) return null;
        Set<String> out = new LinkedHashSet<>(inputs);
        out.addAll(settings);
        return out;
    }

    /**
     * The TV-input loop's answer ({@link HomeSetupCommands#tvInputLoop}): the packages it kept, a flagged name (it asks
     * for {@code TV_INPUT_HARDWARE}, or serves the TV input service), and every "HUNG" or "NOCHK" one (its dump could
     * not be read: kept, never passed). Only names that were asked about count.
     */
    public static Set<String> tvInputKept(String answer, Collection<String> asked) {
        Set<String> out = new LinkedHashSet<>();
        if (answer == null) return out;
        for (String raw : answer.split("\r?\n")) {
            String line = raw.trim();
            if (line.startsWith("HUNG ")) line = line.substring(5).trim();
            else if (line.startsWith("NOCHK ")) line = line.substring(6).trim();
            if (asked.contains(line)) out.add(line);
        }
        return out;
    }

    /** {@code candidates} without every package a guard keeps, in order: the list the run switches off. */
    public static List<String> plan(List<String> candidates, Set<String> inUse, Set<String> handlers,
                                    Set<String> tvInput) {
        List<String> out = new ArrayList<>();
        for (String pkg : candidates) {
            if (inUse.contains(pkg) || handlers.contains(pkg) || tvInput.contains(pkg)) continue;
            out.add(pkg);
        }
        return out;
    }

    /** The read-back: the packages of {@code list} the disabled list shows off. Only the read-back counts. */
    public static List<String> off(Collection<String> list, Set<String> disabled) {
        List<String> out = new ArrayList<>();
        for (String pkg : list) {
            if (disabled.contains(pkg)) out.add(pkg);
        }
        return out;
    }

    /**
     * The accessibility list {@code value} ({@code settings get}) without {@code helpers}, as {@code ServiceRepair}
     * builds its "others": every other entry kept in order. Null when none of the helpers is listed (nothing to write).
     */
    public static List<String> withoutHelpers(String value, Collection<String> helpers) {
        List<String> others = new ArrayList<>();
        boolean found = false;
        for (String entry : entries(value)) {
            if (isHelper(entry, helpers)) {
                found = true;
            } else {
                others.add(entry);
            }
        }
        return found ? others : null;
    }

    /** True when the accessibility list {@code value} holds {@code helper}. */
    public static boolean listed(String value, String helper) {
        return withoutHelpers(value, Collections.singletonList(helper)) != null;
    }

    private static boolean isHelper(String entry, Collection<String> helpers) {
        for (String helper : helpers) {
            if (entry.equals(helper) || TvFactsReader.sameComponent(entry, helper)) return true;
        }
        return false;
    }

    private static List<String> entries(String value) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.equals("null")) return out;
        for (String entry : trimmed.split(":")) {
            if (!entry.trim().isEmpty()) out.add(entry.trim());
        }
        return out;
    }

    /**
     * The put-back without a readable record, as the computer route's without one (tools/restore.sh,
     * tools/recovery.py): every package of the tagged model's list and groups that is disabled now is switched on,
     * whoever switched it off (board 11f says some may not be as they were); never the stock launchers or the setup
     * helper (the takeover's own put-back has those).
     */
    public static List<String> withoutNotes(CleanupModels.Model model, Set<String> disabled) {
        List<String> out = new ArrayList<>();
        if (model == null) return out;
        for (String pkg : model.allPackages()) {
            if (!disabled.contains(pkg)) continue;
            if (StockLaunchers.known(pkg) || StockLaunchers.SETUP_HELPER.equals(pkg)) continue;
            out.add(pkg);
        }
        return out;
    }
}

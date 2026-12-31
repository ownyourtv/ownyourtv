package com.ownyourtv.setup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the TV with the read-only commands of PROMPT.md steps 1, 3 and 5d ({@link HomeSetupCommands}) through a
 * {@link Shell}, and parses their answers. The parsers are pure static functions, tested with the box's real answers;
 * each keeps only names that fit the command patterns and ignores every other line.
 */
public final class TvFactsReader {
    /** A component anywhere in a line, as the TV prints them (Home answers, activity records). */
    private static final Pattern COMPONENT_IN_LINE =
            Pattern.compile("(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*/[A-Za-z0-9_.]+)");
    private static final Pattern PACKAGE_LINE = Pattern.compile("package:(\\S+)");
    /**
     * A well-formed owner, such as {@code cname=android.uid.system:1000} or
     * {@code cname=com.google.android.tungsten.setupwraith:10031}. The box also prints a stray {@code cname=[^}
     * (the command's own text, echoed in the dump), which this does not match.
     */
    private static final Pattern WIFI_OWNER = Pattern.compile("cname=([A-Za-z0-9_.]+(?::[0-9]+)?)");

    private final Shell shell;

    public TvFactsReader(Shell shell) {
        this.shell = shell;
    }

    /**
     * Reads everything {@link TvFacts} holds, one command each. A command that fails on the TV leaves its part empty;
     * only a broken connection throws.
     *
     * @throws IOException when the connection failed; nothing was changed on the TV
     */
    public TvFacts read() throws IOException {
        int sdk = sdk(out(HomeSetupCommands.SDK));
        String model = out(HomeSetupCommands.MODEL).trim();
        String device = out(HomeSetupCommands.DEVICE).trim();
        String home = home(out(HomeSetupCommands.HOME_QUERY));
        List<String> candidates = components(out(HomeSetupCommands.HOME_LIST));
        Set<String> enabled = enabledPackages();
        Set<String> disabled = disabledPackages();
        List<String> owners = wifiOwners(out(HomeSetupCommands.WIFI_OWNERS));
        String adbWifi = out(HomeSetupCommands.ADB_WIFI).trim();
        String focused = focused(out(HomeSetupCommands.FOCUSED_APP));
        return new TvFacts(sdk, model, device, home, candidates, enabled, disabled, owners, adbWifi, focused);
    }

    /** The Home query alone: the component on its last line, or null. */
    public String home() throws IOException {
        return home(out(HomeSetupCommands.HOME_QUERY));
    }

    /** The focused app alone, or null. */
    public String focused() throws IOException {
        return focused(out(HomeSetupCommands.FOCUSED_APP));
    }

    /**
     * The enabled packages alone.
     *
     * @throws IOException also when the TV did not answer the list (see {@link #list})
     */
    public Set<String> enabledPackages() throws IOException {
        return packages(list(HomeSetupCommands.ENABLED_PACKAGES));
    }

    /**
     * The disabled packages alone.
     *
     * @throws IOException also when the TV did not answer the list (see {@link #list})
     */
    public Set<String> disabledPackages() throws IOException {
        return packages(list(HomeSetupCommands.DISABLED_PACKAGES));
    }

    /** Standard output of {@code command}; a command the TV refused still gives what it printed. */
    private String out(String command) throws IOException {
        return shell.run(command).output();
    }

    /**
     * A package list's output. {@code pm list packages} ends with exit code 0 also when it lists nothing, so any other
     * exit code is a list that was not answered: a failure like a lost connection, never an empty list. What is
     * switched off is decided from these lists, and a list that failed must not pass for "nothing is switched off".
     */
    private String list(String command) throws IOException {
        Shell.Result result = shell.run(command);
        if (result.exitCode() != 0) throw new IOException("read: the TV did not answer a package list");
        return result.output();
    }

    // ---- The parsers ----

    /** {@code getprop ro.build.version.sdk}: the number, or {@link TvFacts#UNKNOWN_SDK}. */
    static int sdk(String text) {
        String value = text == null ? "" : text.trim();
        if (!value.matches("[0-9]{1,3}")) return TvFacts.UNKNOWN_SDK;
        return Integer.parseInt(value);
    }

    /**
     * The Home query's answer: the component on its last non-empty line (as build-and-install.sh's {@code tail -n 1}),
     * or null when that line holds none ("No activity found", an error, nothing). Android's chooser answers
     * {@code android/com.android.internal.app.ResolverActivity}, which is kept as it is.
     */
    static String home(String text) {
        String last = lastLine(text);
        if (last == null) return null;
        if (TvFacts.chooser(last)) return last;
        return HomeSetupCommands.isComponent(last) ? last : null;
    }

    /** The last non-empty line, trimmed (line ends of either kind), or null. */
    static String lastLine(String text) {
        if (text == null) return null;
        String[] lines = text.split("\r?\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty()) return line;
        }
        return null;
    }

    /**
     * The Home list's components: every line that is a component alone (after its indent), in order, without
     * repeats. The lines around them ("2 activities found:", "Activity #0:", "priority=0 ...") are skipped.
     */
    static List<String> components(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("\r?\n")) {
            String line = raw.trim();
            if ((HomeSetupCommands.isComponent(line) || TvFacts.chooser(line)) && !out.contains(line)) out.add(line);
        }
        return out;
    }

    /** {@code pm list packages}: the names after {@code package:} that fit the package pattern. */
    static Set<String> packages(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        for (String raw : text.split("\r?\n")) {
            Matcher m = PACKAGE_LINE.matcher(raw.trim());
            if (m.matches() && HomeSetupCommands.isPackage(m.group(1))) out.add(m.group(1));
        }
        return out;
    }

    /**
     * The owners in {@code grep -o 'cname=[^ ]*'}'s answer, in order, without repeats: the well-formed ones, and any
     * other {@code cname=} value that names the setup helper (an owner of a form not seen yet must not hide it; only
     * the helper's name matters to the rules, and it can only block).
     */
    static List<String> wifiOwners(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("\r?\n")) {
            String line = raw.trim();
            Matcher m = WIFI_OWNER.matcher(line);
            String owner = m.matches() ? m.group(1)
                    : line.startsWith("cname=") && line.contains("setupwraith") ? "setupwraith (unusual form)" : null;
            if (owner != null && !out.contains(owner)) out.add(owner);
        }
        return out;
    }

    /**
     * The focused app's component: from the {@code mFocusedApp} line when there is one (the ground truth per
     * docs/TROUBLESHOOTING.md), otherwise from the first {@code topResumedActivity} line; null when neither names one
     * ({@code mFocusedApp=null}). The record looks like {@code ActivityRecord{31d18de u0 pkg/cls t723}}.
     */
    static String focused(String text) {
        if (text == null) return null;
        String focusedLine = null;
        String resumedLine = null;
        for (String raw : text.split("\r?\n")) {
            String line = raw.trim();
            if (focusedLine == null && line.startsWith("mFocusedApp")) focusedLine = line;
            if (resumedLine == null && line.startsWith("topResumedActivity")) resumedLine = line;
        }
        String component = componentIn(focusedLine);
        return component != null ? component : componentIn(resumedLine);
    }

    /** The first component inside a record line ({@code ... u0 pkg/cls t12}), or null. */
    static String componentIn(String line) {
        if (line == null) return null;
        Matcher m = COMPONENT_IN_LINE.matcher(line);
        while (m.find()) {
            String found = m.group(1);
            if (HomeSetupCommands.isComponent(found)) return found;
        }
        return null;
    }

    /** {@code grep -c}'s answer: true for a count of 1 or more, false for 0 and for anything that is not a count. */
    static boolean counted(String text) {
        return text != null && text.trim().matches("[1-9][0-9]*");
    }

    /**
     * {@code appops get <package> REQUEST_INSTALL_PACKAGES}: true when it is allowed ({@code
     * REQUEST_INSTALL_PACKAGES: allow}, on some versions with {@code ; time=...} after it). Not given, it reads
     * {@code No operations.} and {@code Default mode: default}.
     */
    static boolean installAllowed(String text) {
        return text != null && text.contains("REQUEST_INSTALL_PACKAGES: allow");
    }

    /**
     * {@code am start -W}'s answer, as PROMPT.md 5c and 5g read it: {@code Status: ok}, no line that starts with
     * {@code Error}, and the {@code Activity:} line. A {@code Warning: Activity not started, intent has been delivered
     * to currently running top-most instance} line is fine (that Home was already on screen).
     */
    static AmStart amStart(String text) {
        boolean ok = false;
        boolean error = false;
        String activity = null;
        if (text != null) {
            for (String raw : text.split("\r?\n")) {
                String line = raw.trim();
                if (line.equals("Status: ok")) ok = true;
                // build-and-install.sh: grep -qi '^Error'. An indented one counts too (stricter, never looser).
                if (line.regionMatches(true, 0, "Error", 0, 5)) error = true;
                if (activity == null && line.startsWith("Activity:")) {
                    String named = line.substring("Activity:".length()).trim();
                    activity = HomeSetupCommands.isComponent(named) ? named : null;
                }
            }
        }
        return new AmStart(ok, error, activity);
    }

    /**
     * True when {@code a} and {@code b} name the same component, the short form ({@code pkg/.Cls}) and the full one
     * ({@code pkg/pkg.Cls}) alike.
     */
    static boolean sameComponent(String a, String b) {
        String fullA = full(a);
        return fullA != null && fullA.equals(full(b));
    }

    /** {@code pkg/.Cls} as {@code pkg/pkg.Cls}; null when not a component. */
    static String full(String component) {
        String pkg = HomeSetupCommands.packageOf(component);
        if (pkg == null) return null;
        String cls = component.substring(pkg.length() + 1);
        return cls.startsWith(".") ? pkg + "/" + pkg + cls : component;
    }

    /** What {@code am start -W} said. Immutable. */
    static final class AmStart {
        final boolean statusOk;
        final boolean errorLine;
        /** The component of the {@code Activity:} line, or null. */
        final String activity;

        AmStart(boolean statusOk, boolean errorLine, String activity) {
            this.statusOk = statusOk;
            this.errorLine = errorLine;
            this.activity = activity;
        }

        /** {@code Status: ok}, no {@code Error} line, and the {@code Activity:} line names {@code component}. */
        boolean started(String component) {
            return statusOk && !errorLine && activity != null && sameComponent(activity, component);
        }

        /** {@code Status: ok}, no {@code Error} line, and the {@code Activity:} line names an activity of {@code pkg}. */
        boolean startedIn(String pkg) {
            return statusOk && !errorLine && pkg != null && pkg.equals(HomeSetupCommands.packageOf(activity));
        }
    }
}

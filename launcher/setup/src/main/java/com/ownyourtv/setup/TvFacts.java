package com.ownyourtv.setup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What the TV said about itself, read once ({@link TvFactsReader}): the answers of PROMPT.md's step 3 and 5d, parsed.
 * Immutable. Only names that fit {@link HomeSetupCommands}'s patterns are kept, so nothing in here can carry anything
 * into a command line.
 */
public final class TvFacts {
    /** An SDK level that could not be read. */
    public static final int UNKNOWN_SDK = -1;

    private final int sdk;
    private final String model;
    private final String device;
    private final String home;
    private final List<String> homeCandidates;
    private final Set<String> enabled;
    private final Set<String> disabled;
    private final List<String> wifiOwners;
    private final String adbWifi;
    private final String focused;

    /**
     * @param home           the Home query's answer: a component, or null when it named none
     * @param homeCandidates the Home list's components, in the TV's order
     * @param wifiOwners     the well-formed owner names of the saved Wi-Fi networks ({@code cname=<owner>})
     * @param adbWifi        {@code adb_wifi_enabled} as the TV printed it, trimmed ({@code "null"} when unset)
     * @param focused        the focused app's component, or null
     */
    public TvFacts(int sdk, String model, String device, String home, List<String> homeCandidates,
                   Set<String> enabled, Set<String> disabled, List<String> wifiOwners, String adbWifi,
                   String focused) {
        this.sdk = sdk;
        this.model = model == null ? "" : model;
        this.device = device == null ? "" : device;
        this.home = HomeSetupCommands.isComponent(home) || chooser(home) ? home : null;
        this.homeCandidates = Collections.unmodifiableList(onlyComponents(homeCandidates));
        this.enabled = Collections.unmodifiableSet(onlyPackages(enabled));
        this.disabled = Collections.unmodifiableSet(onlyPackages(disabled));
        this.wifiOwners = Collections.unmodifiableList(wifiOwners == null ? new ArrayList<>()
                : new ArrayList<>(wifiOwners));
        this.adbWifi = adbWifi == null ? "" : adbWifi;
        this.focused = HomeSetupCommands.isComponent(focused) ? focused : null;
    }

    public int sdk() {
        return sdk;
    }

    /** {@code ro.product.model}; empty when not read. Never logged by this module. */
    public String model() {
        return model;
    }

    /** {@code ro.product.device}; empty when not read. */
    public String device() {
        return device;
    }

    /** The component that answers Home now; null when the TV named none. */
    public String home() {
        return home;
    }

    /** The package that answers Home now ({@link StockLaunchers#CHOOSER} for the chooser); null when none. */
    public String homePackage() {
        return chooser(home) ? StockLaunchers.CHOOSER : HomeSetupCommands.packageOf(home);
    }

    /**
     * True for Android's chooser ({@code android/com.android.internal.app.ResolverActivity}): its package has no dot,
     * so it is not a component in {@link HomeSetupCommands}'s sense, and it never goes into a command.
     */
    static boolean chooser(String component) {
        return component != null && component.matches("android/[A-Za-z0-9_.]+");
    }

    /** Every component that can be Home, in the TV's order. */
    public List<String> homeCandidates() {
        return homeCandidates;
    }

    /** True when one of the Home candidates belongs to {@code pkg}. */
    public boolean candidate(String pkg) {
        return !candidatesOf(pkg).isEmpty();
    }

    /** The Home candidates that belong to {@code pkg}. */
    public List<String> candidatesOf(String pkg) {
        List<String> out = new ArrayList<>();
        for (String component : homeCandidates) {
            if (component.startsWith(pkg + "/")) out.add(component);
        }
        return out;
    }

    /** The enabled packages ({@code pm list packages -e --user 0}). */
    public Set<String> enabled() {
        return enabled;
    }

    /** The disabled packages ({@code pm list packages -d --user 0}). */
    public Set<String> disabled() {
        return disabled;
    }

    /** The state of {@code pkg}, from the two package lists. */
    public HomeSetupState.PackageState stateOf(String pkg) {
        if (disabled.contains(pkg)) return HomeSetupState.PackageState.DISABLED;
        if (enabled.contains(pkg)) return HomeSetupState.PackageState.ENABLED;
        return HomeSetupState.PackageState.ABSENT;
    }

    /**
     * True when the setup helper is on and could take Home: it is a Home candidate and not disabled (PROMPT.md 5d's
     * condition).
     */
    public boolean helperOnAndCandidate() {
        return candidate(StockLaunchers.SETUP_HELPER) && !disabled.contains(StockLaunchers.SETUP_HELPER);
    }

    /** The saved Wi-Fi networks' owners; empty when none could be read. */
    public List<String> wifiOwners() {
        return wifiOwners;
    }

    /** {@code adb_wifi_enabled} as printed; "1" means Wireless debugging is on. */
    public String adbWifi() {
        return adbWifi;
    }

    /** The focused app's component, or null when none was read. */
    public String focused() {
        return focused;
    }

    private static List<String> onlyComponents(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String name : in) {
            if (HomeSetupCommands.isComponent(name) && !out.contains(name)) out.add(name);
        }
        return out;
    }

    private static Set<String> onlyPackages(Set<String> in) {
        Set<String> out = new LinkedHashSet<>();
        if (in == null) return out;
        for (String name : in) {
            if (HomeSetupCommands.isPackage(name)) out.add(name);
        }
        return out;
    }

    @Override
    public String toString() {
        // Package and component names only: no model, no Wi-Fi owner.
        return "TvFacts{sdk " + sdk + ", home " + home + ", " + homeCandidates.size() + " candidates, "
                + disabled.size() + " disabled}";
    }
}

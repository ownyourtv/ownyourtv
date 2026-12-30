package com.ownyourtv.update;

/**
 * When the launcher updates itself, as pure decisions (the ad server contract, section 8.1, "What the
 * launcher does with the answer" and "When it is installed"). No Android and no I/O: the update run gathers the facts,
 * asks here, and carries out the answer. A run asks in up to three steps, since the later ones depend on a file that
 * may have to be downloaded first:
 *
 * <ol>
 *   <li>{@link #plan}: from the server's answer and the file on disk, whether there is anything to install and where
 *       its file comes from;</li>
 *   <li>{@link #install}: once a file whose SHA-256 is the stated one is there, whether and how to install it now;</li>
 *   <li>{@link #afterInstall}: what the installer's outcome leaves to do.</li>
 * </ol>
 *
 * And for the launcher's main process, which only reads: {@link #waitingVersion}, whether the "waiting for the viewer"
 * note still offers a version. Stateless and thread-safe.
 */
public final class UpdateRules {
    /** Android installs the launcher's own update without asking from this API level on (Android 12). */
    static final int SILENT_INSTALL_SDK = 31;

    private UpdateRules() {
    }

    /** What started the run. */
    public enum Trigger {
        /** The TV started. */
        BOOT,
        /** The daily request. */
        DAILY,
        /**
         * The request while a verified file waits for Home to leave the screen: hourly, and sooner once Home has left
         * it (the host's timing).
         */
        RETRY,
        /** The viewer pressed "Update now" in the dialog over Home, or "Software update" in Launcher settings. */
        VIEWER
    }

    /** Whether Home is on screen at the moment of deciding. */
    public enum Screen {
        /** Home is in front: the viewer is looking at it. */
        HOME_IN_FRONT,
        /**
         * The launcher is not in front: another app is, or another app's screensaver, or the screen is off. (A
         * screensaver of the launcher's own is the launcher in front.)
         */
        HOME_NOT_IN_FRONT
    }

    /** Whether "install unknown apps" is allowed for the launcher. */
    public enum UnknownApps {
        ALLOWED,
        NOT_ALLOWED
    }

    /** What the installer reported. */
    public enum InstallerOutcome {
        /** The new version is installed (the process usually dies with the replacement before it hears this). */
        SUCCESS,
        /** Android wants the viewer to confirm the install. */
        NEEDS_CONFIRMATION,
        /** Anything else: refused, aborted, an invalid or incompatible file, no space. */
        FAILED
    }

    /** Step 1: what to do with the server's answer. */
    public enum Plan {
        /**
         * The call failed: nothing is installed in this run, and the file on disk and the note are kept for the next.
         */
        TRY_LATER,
        /**
         * {@code 204}, or an offer whose code is not above the installed one: nothing is installed; delete the file on
         * disk and clear the note.
         */
        NOTHING_TO_INSTALL,
        /** An offer above the installed code, and the file on disk was verified as exactly it: go on with that file. */
        USE_STORED_FILE,
        /** An offer above the installed code with no file of exactly it on disk: delete what is there and download. */
        DOWNLOAD
    }

    /** Step 2: what to do with a file whose SHA-256 is the stated one. */
    public enum Install {
        /** The file's own version code is not the offered one: delete the file; the run ends as a failure. */
        DELETE_WRONG_FILE,
        /** Install now; Android may ask the viewer to confirm, and the dialog's host shows that. */
        NOW_WITH_CONFIRMATION,
        /** Install now, without asking the viewer. */
        NOW_SILENTLY,
        /** Home is on screen: do not install; ask the server again in an hour, or sooner once Home has left it. */
        AGAIN_IN_AN_HOUR,
        /** Android would ask the viewer: do not install; note the offered code as waiting for the viewer. */
        LEAVE_TO_VIEWER
    }

    /** Step 3: what is left after the installer's outcome. */
    public enum AfterInstall {
        /** Installed: nothing more. */
        DONE,
        /** The viewer asked for the update: show Android's confirmation. */
        SHOW_CONFIRMATION,
        /** Not started by the viewer: abandon the attempt and note the offered code as waiting for the viewer. */
        LEAVE_TO_VIEWER,
        /** Failed: keep the file; nothing more in this run (the next daily request tries again). */
        KEEP_FILE
    }

    /**
     * Step 1.
     *
     * @param installedCode the installed version code
     * @param answer        the release call's answer in this run
     * @param stored        what {@code state.json} says about the file on disk ({@link UpdateStore#read()})
     */
    public static Plan plan(long installedCode, ReleaseAnswer answer, UpdateState stored) {
        switch (answer.kind()) {
            case FAILED:
                return Plan.TRY_LATER;
            case NOTHING:
                return Plan.NOTHING_TO_INSTALL;
            default: {
                Release offer = answer.release();
                if (offer.code() <= installedCode) return Plan.NOTHING_TO_INSTALL;
                return stored.holds(offer) ? Plan.USE_STORED_FILE : Plan.DOWNLOAD;
            }
        }
    }

    /**
     * Step 2, for a file on disk whose SHA-256 is {@code offer}'s.
     *
     * @param fileCode the version code read from the file itself
     * @param offer    this run's offer (never an older answer's)
     * @param trigger  what started the run
     * @param screen   whether Home is in front now
     * @param unknown  whether "install unknown apps" is allowed for the launcher
     * @param sdk      the Android API level
     */
    public static Install install(long fileCode, Release offer, Trigger trigger, Screen screen, UnknownApps unknown,
                                  int sdk) {
        if (fileCode != offer.code()) return Install.DELETE_WRONG_FILE;
        // The viewer asked for it, in the dialog over Home or in Launcher settings: the launcher being in front is
        // expected.
        if (trigger == Trigger.VIEWER) return Install.NOW_WITH_CONFIRMATION;
        if (sdk >= SILENT_INSTALL_SDK && unknown == UnknownApps.ALLOWED) {
            return screen == Screen.HOME_IN_FRONT ? Install.AGAIN_IN_AN_HOUR : Install.NOW_SILENTLY;
        }
        return Install.LEAVE_TO_VIEWER;
    }

    /** Step 3, from the installer's outcome in a run started by {@code trigger}. */
    public static AfterInstall afterInstall(InstallerOutcome outcome, Trigger trigger) {
        switch (outcome) {
            case SUCCESS:
                return AfterInstall.DONE;
            case NEEDS_CONFIRMATION:
                return trigger == Trigger.VIEWER ? AfterInstall.SHOW_CONFIRMATION : AfterInstall.LEAVE_TO_VIEWER;
            default:
                return AfterInstall.KEEP_FILE;
        }
    }

    /**
     * The reader's rule: the version the note offers the viewer, or {@link UpdateState#NONE}. A note counts only while
     * its code is above the installed one, so no dialog offers a version that is already installed.
     *
     * @param noteCode      the note's version code ({@link UpdateState#waitingCode()}), or NONE
     * @param installedCode the installed version code
     */
    public static long waitingVersion(long noteCode, long installedCode) {
        return noteCode != UpdateState.NONE && noteCode > installedCode ? noteCode : UpdateState.NONE;
    }
}

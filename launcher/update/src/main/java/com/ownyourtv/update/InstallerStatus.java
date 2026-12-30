package com.ownyourtv.update;

import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

/**
 * The installer's status for one attempt, read from the intent Android sends to the status {@code IntentSender}
 * ({@link SessionInstaller}): what it means for {@link UpdateRules#afterInstall}, and what is needed to act on it and
 * to log it (the session, Android's status number and message, and Android's confirmation when it wants the viewer's).
 */
public final class InstallerStatus {
    private final UpdateRules.InstallerOutcome outcome;
    private final int session;
    private final int status;
    private final String message;
    private final Intent confirmation;

    InstallerStatus(UpdateRules.InstallerOutcome outcome, int session, int status, String message, Intent confirmation) {
        this.outcome = outcome;
        this.session = session;
        this.status = status;
        this.message = message;
        this.confirmation = confirmation;
    }

    /**
     * Reads Android's extras from {@code intent}. A status that is missing reads as a failure, and so does a request
     * for the viewer's confirmation that carries no confirmation to show. Never throws.
     */
    @SuppressWarnings("deprecation")   // the typed getParcelableExtra is API 33; the old one still works there
    public static InstallerStatus read(Intent intent) {
        try {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            int session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, SessionInstaller.NO_SESSION);
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Intent confirmation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : intent.getParcelableExtra(Intent.EXTRA_INTENT);
            return new InstallerStatus(outcome(status, confirmation != null), session, status, message, confirmation);
        } catch (RuntimeException unreadable) {
            return new InstallerStatus(UpdateRules.InstallerOutcome.FAILED, SessionInstaller.NO_SESSION,
                    PackageInstaller.STATUS_FAILURE, "status not readable", null);
        }
    }

    /**
     * What Android's status number means: success; the viewer's confirmation, when there is one to show; anything else
     * (refused, aborted, an invalid or incompatible file, no space, an unknown number) is a failure.
     */
    static UpdateRules.InstallerOutcome outcome(int status, boolean hasConfirmation) {
        if (status == PackageInstaller.STATUS_SUCCESS) return UpdateRules.InstallerOutcome.SUCCESS;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && hasConfirmation) {
            return UpdateRules.InstallerOutcome.NEEDS_CONFIRMATION;
        }
        return UpdateRules.InstallerOutcome.FAILED;
    }

    public UpdateRules.InstallerOutcome outcome() {
        return outcome;
    }

    /** The attempt's session id, or {@link SessionInstaller#NO_SESSION} when Android did not name it. */
    public int session() {
        return session;
    }

    /** Android's status number ({@code PackageInstaller.STATUS_…}), for the log. */
    public int status() {
        return status;
    }

    /** Android's message, for the log; may be null. */
    public String message() {
        return message;
    }

    /** Android's confirmation for the viewer (NEEDS_CONFIRMATION only); null otherwise. */
    public Intent confirmation() {
        return confirmation;
    }

    @Override
    public String toString() {
        return "InstallerStatus{" + outcome + ", " + status + "}";
    }
}

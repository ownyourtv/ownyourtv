package com.ownyourtv.update;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The update process's side of counting TVs (the ad server contract, section 8.2): the module's entry for it. A report
 * says on which of the server's days this TV was last counted as running, and, while a use waits, as used. All the
 * decisions are {@link UsageRules}'s.
 *
 * <ul>
 *   <li><b>A check</b> ({@link #report}): {@link Updater}'s, once in every update run.</li>
 *   <li><b>A use</b> ({@link #reportUse}): the host's, from a job of its own, after a key on Home. It is written down
 *       before the call, so a use whose report was not answered goes out with the next one.</li>
 * </ul>
 *
 * One report at a time in the process, under a lock of its own: a second waits for the first. It does not wait for an
 * update run, and an update run is not refused because of it. Blocking (a request of at most a few seconds): never on
 * the main thread. Never throws.
 */
public final class Usage {
    /** The call: {@link UsageApi#send}. */
    @FunctionalInterface
    interface Sender {
        UsageApi.Answer send(String app, long installedCode, int sdk, UsageRules.Report report);
    }

    /** One report at a time in the process; it also guards the store. */
    private static final Object LOCK = new Object();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UsageStore store;
    private final String app;
    private final long installedCode;
    private final int sdk;
    private final Sender sender;
    private final Supplier<String> newId;
    private final LongSupplier clock;
    private final Consumer<String> log;

    /**
     * @param newId a new report's id: 16 random hexadecimal digits in lower case
     * @param clock the wall clock, in milliseconds
     */
    Usage(UsageStore store, String app, long installedCode, int sdk, Sender sender, Supplier<String> newId,
          LongSupplier clock, Consumer<String> log) {
        this.store = store;
        this.app = app;
        this.installedCode = installedCode;
        this.sdk = sdk;
        this.sender = sender;
        this.newId = newId;
        this.clock = clock;
        this.log = log;
    }

    /**
     * Reports now. With no updater in the build it does nothing.
     *
     * @param dir the updater's folder, as in {@link Updater#run}
     */
    public static void report(Context context, UpdateConfig config, File dir) {
        if (config.enabled()) production(context, config, dir).report(false);
    }

    /** Home was used: notes that a use waits, then reports now. With no updater in the build it does nothing. */
    public static void reportUse(Context context, UpdateConfig config, File dir) {
        if (config.enabled()) production(context, config, dir).report(true);
    }

    /** One report; {@code used} notes a use first. An error ends the report, never the caller. */
    void report(boolean used) {
        synchronized (LOCK) {
            try {
                UsageState state = store.read();
                send(UsageRules.tried(used ? state.withUseWaiting() : state, newId));
            } catch (IOException notWritten) {
                // Not sent without its id on disk: it could be counted twice. Answered but not stored: the id is
                // still there, and the server knows it.
                log.accept("usage: not written");
            } catch (RuntimeException unexpected) {
                log.accept("usage: ended early by an error");
            }
        }
    }

    /** Stores {@code tried}, sends its report and stores what the answer makes of it. Inside LOCK. */
    private void send(UsageState tried) throws IOException {
        store.write(tried);
        UsageApi.Answer answer = sender.send(app, installedCode, sdk, UsageRules.report(tried));
        String what = tried.useWaits() ? "a check and a use" : "a check";
        if (answer == null) {
            log.accept("usage: " + what + ", no answer");
            return;
        }
        store.write(UsageRules.after(tried, answer, clock.getAsLong()));
        log.accept("usage: " + what + " reported");
    }

    /** 16 random hexadecimal digits in lower case: a report's id. */
    static String randomId() {
        return String.format(Locale.ROOT, "%016x", RANDOM.nextLong());
    }

    private static Usage production(Context context, UpdateConfig config, File dir) {
        Context app = context.getApplicationContext();
        return new Usage(new UsageStore(dir), app.getPackageName(), AndroidFacts.installedCode(app),
                Build.VERSION.SDK_INT, new UsageApi(config)::send, Usage::randomId, System::currentTimeMillis,
                line -> Log.i(Updater.LOG_TAG, line));
    }
}

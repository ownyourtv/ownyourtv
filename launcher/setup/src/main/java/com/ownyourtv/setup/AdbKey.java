package com.ownyourtv.setup;

import java.io.File;
import java.io.IOException;

/**
 * The assistant's own ADB key: two files in a folder the host gives (the launcher passes
 * {@code getNoBackupFilesDir()/oytv-setup}, so they are not in a backup): {@code adbkey}, the private key, and
 * {@code adbkey.pub}, the public key in ADB's format, as the computer's {@code adb} keeps them. The TV remembers the
 * public half once the viewer ticks "Always allow"; the private half never leaves these files and is never logged.
 * Deleting both makes the remembered public half useless (docs/install/on-tv-setup.md). Same writer as
 * {@link HomeSetupStore}: the host's one worker thread.
 */
public final class AdbKey {
    static final String PRIVATE = "adbkey";
    static final String PUBLIC = "adbkey.pub";

    private final File dir;

    /** @param dir the key's folder; created when the key is generated */
    public AdbKey(File dir) {
        this.dir = dir;
    }

    public File privateFile() {
        return new File(dir, PRIVATE);
    }

    public File publicFile() {
        return new File(dir, PUBLIC);
    }

    /** True when both halves are there. */
    public boolean exists() {
        return privateFile().isFile() && publicFile().isFile();
    }

    /**
     * Makes a new key, replacing any half that was there (a key with one half missing cannot be told apart from a
     * damaged one). Slow (an RSA key: up to a second on a TV): never on the main thread.
     *
     * @throws IOException when it could not be written; no half of it is left behind then
     */
    public void generate() throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder for the key");
        delete();
        try {
            DadbShell.generateKey(privateFile(), publicFile());
        } catch (IOException | RuntimeException failed) {
            delete();
            // No message of the failure: it may name the key's file.
            throw new IOException("key not generated");
        }
        if (!exists()) {
            delete();
            throw new IOException("key not generated");
        }
    }

    /** Deletes both halves; true when neither is there afterwards. */
    public boolean delete() {
        //noinspection ResultOfMethodCallIgnored
        privateFile().delete();
        //noinspection ResultOfMethodCallIgnored
        publicFile().delete();
        return !privateFile().exists() && !publicFile().exists();
    }

    @Override
    public String toString() {
        return "AdbKey{" + dir + "}";
    }
}

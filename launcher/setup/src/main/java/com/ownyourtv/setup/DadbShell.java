package com.ownyourtv.setup;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

import dadb.AdbConnection;
import dadb.AdbKeyPair;
import dadb.AdbShellResponse;
import dadb.AdbShellStream;
import dadb.AdbStream;

/**
 * The TV's own ADB as a {@link Shell}, through the library dadb 2.0.0: <b>the only class that names dadb</b>
 * (tests/test_home_setup_module.py holds every other file to that).
 *
 * <p><b>This class owns the network socket.</b> It connects it itself (with a connect timeout and a read timeout per
 * read) and hands it to {@code AdbConnection.Companion.connect(socket, key, writeTimeout)}, instead of
 * {@code Dadb.create}: closing a {@code Dadb} cannot end a wait for the TV's "Allow USB debugging?" (its connection
 * does not exist yet while the handshake waits), and a {@code Dadb} opens a new connection by itself after a
 * failure. {@link #cancel()} closes the socket from any thread, which ends a blocked handshake or read at once; a
 * cancelled shell never connects or runs anything again, so a late "Allow" for an attempt that was given up moves
 * nothing on.
 *
 * <p><b>{@code AdbConnection} is internal to the library</b> (Kotlin {@code internal} in spirit: public in the
 * bytecode and reachable from Java, but not an API dadb promises to keep). Nothing outside this file may name it, the
 * version is pinned exactly in build.gradle, and a change of version is a reviewed change with
 * {@code DadbShellTest} and the box check run again. Commands run as {@code shell,v2,raw:<command>}, read whole with
 * {@code AdbShellStream.readAll()}: the exit code and both outputs, as {@code adb shell} gives them.
 *
 * <p>{@link #open()} offers the whole key: the TV may ask "Allow USB debugging?" and shows the public half's
 * fingerprint, so it is called with the viewer at the dialog. {@link #openRemembered()} never makes the TV ask: a TV
 * that remembers the key lets it in by its signature, and when it does not, the connection is closed before the public
 * half is sent. (Sending an empty public half instead was tried on a TV and crashed its ADB service: never do that.)
 *
 * <p>Errors are reported as {@link IOException}s whose message says where it happened and what the library said;
 * never a class name (the release build merges classes). One thread uses a shell; only {@link #cancel()} and
 * {@link #close()} may come from another.
 */
public final class DadbShell implements Shell {
    /** The TV's own ADB, reached from the TV itself. */
    public static final String LOCAL_HOST = "127.0.0.1";
    public static final int ADB_PORT = 5555;
    /** A write that does not go through in this time is a failure (dadb's own limit). */
    static final long WRITE_TIMEOUT_MS = 10_000;
    private static final String SHELL_V2 = "shell,v2,raw:";

    /** {@link #openRemembered()}: the TV does not remember the key, or there is none. */
    public static final class NotRemembered extends IOException {
        NotRemembered(String message) {
            super(message);
        }
    }

    private final String host;
    private final int port;
    private final AdbKey key;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    private final Object lock = new Object();
    private Socket socket;
    private AdbConnection connection;
    private boolean cancelled;

    /**
     * Nothing is connected yet: {@link #open()} does that.
     *
     * @param connectTimeoutMs bound on the socket's connect, at least 1
     * @param readTimeoutMs    bound on each read (the TV's answer to the key, and every read of a command's output),
     *                         at least 1; a command that prints nothing for this long fails
     */
    public DadbShell(String host, int port, AdbKey key, int connectTimeoutMs, int readTimeoutMs) {
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0) {
            // 0 means "wait forever" to a socket; a silent TV must never hold the assistant.
            throw new IllegalArgumentException("timeouts must be positive");
        }
        this.host = host;
        this.port = port;
        this.key = key;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    /**
     * Connects and goes through the handshake. Blocks while the TV asks the viewer "Allow USB debugging?", up to the
     * read timeout; {@link #cancel()} ends the wait at once.
     *
     * @throws IOException when the port is closed, the TV refused the key, the wait timed out, the key cannot be
     *                     read, the shell was cancelled or opened already
     */
    public void open() throws IOException {
        open(new Socket());
    }

    /**
     * As {@link #open()}, but the TV never asks the viewer anything: for a moment when nobody may be at the screen.
     *
     * @throws NotRemembered when there is no key, or the TV would have asked about it
     * @throws IOException   as {@link #open()} throws it
     */
    public void openRemembered() throws IOException {
        if (!key.exists()) {
            cancel();
            throw new NotRemembered("key: none");
        }
        SignatureOnlySocket only = new SignatureOnlySocket();
        try {
            open(only);
        } catch (IOException failed) {
            if (only.refused) throw new NotRemembered("connect: the TV does not remember the key");
            throw failed;
        }
    }

    private void open(Socket fresh) throws IOException {
        synchronized (lock) {
            if (cancelled) throw new IOException("connect: cancelled");
            if (socket != null) throw new IOException("connect: opened already");
            socket = fresh;
        }
        AdbKeyPair keyPair;
        try {
            keyPair = AdbKeyPair.read(key.privateFile(), key.publicFile());
        } catch (Exception unreadable) {
            cancel();
            throw failure("key", unreadable);
        }
        AdbConnection made;
        try {
            fresh.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            fresh.setSoTimeout(readTimeoutMs);
            fresh.setTcpNoDelay(true);
            made = AdbConnection.Companion.connect(fresh, keyPair, WRITE_TIMEOUT_MS);
        } catch (Exception failed) {
            cancel();
            throw failure(cancelledAlready() ? "connect: cancelled" : "connect", failed);
        }
        synchronized (lock) {
            if (!cancelled) {
                connection = made;
                return;
            }
        }
        // Cancelled while the answer was on its way: the attempt was given up, so its connection goes too.
        closeQuietly(made);
        throw new IOException("connect: cancelled");
    }

    @Override
    public Result run(String command) throws IOException {
        AdbConnection current;
        synchronized (lock) {
            if (cancelled) throw new IOException("command: cancelled");
            current = connection;
        }
        if (current == null) throw new IOException("command: not connected");
        try (AdbStream stream = current.open(SHELL_V2 + command);
             AdbShellStream shell = new AdbShellStream(stream)) {
            AdbShellResponse response = shell.readAll();
            return new Result(response.getExitCode(), response.getOutput(), response.getErrorOutput());
        } catch (Exception failed) {
            throw failure(cancelledAlready() ? "command: cancelled" : "command", failed);
        }
    }

    /**
     * Gives the attempt up, from any thread: closes the socket, which ends a blocked handshake or read at once with an
     * {@link IOException} in the thread that waits. The shell runs nothing afterwards. Never throws; repeating it does
     * nothing.
     */
    public void cancel() {
        Socket open;
        AdbConnection made;
        synchronized (lock) {
            cancelled = true;
            open = socket;
            made = connection;
            connection = null;
        }
        if (made != null) closeQuietly(made);
        if (open != null) {
            try {
                open.close();
            } catch (IOException | RuntimeException ignored) {
                // Closed already.
            }
        }
    }

    /** As {@link #cancel()}: the connection ends and the shell runs nothing more. */
    @Override
    public void close() {
        cancel();
    }

    /** True once {@link #cancel()} or {@link #close()} was called. */
    public boolean cancelled() {
        synchronized (lock) {
            return cancelled;
        }
    }

    private boolean cancelledAlready() {
        synchronized (lock) {
            return cancelled;
        }
    }

    /**
     * A socket that never sends the public half of a key. In ADB's handshake the client signs the TV's token; only
     * when the TV asks for more does it send the public half, and that message is what makes the TV ask the viewer.
     * The library sends it by itself, so it is stopped here, before its first byte: the write fails, and so does every
     * later one. ADB's messages have a header of 24 bytes, little-endian: command, two arguments, the payload's length,
     * its sum, and the command inverted.
     */
    private static final class SignatureOnlySocket extends Socket {
        private static final int HEADER = 24;
        private static final int AUTH = 0x48545541;
        private static final int AUTH_PUBLIC_KEY = 3;

        volatile boolean refused;

        @Override
        public OutputStream getOutputStream() throws IOException {
            OutputStream out = super.getOutputStream();
            return new OutputStream() {
                private final byte[] header = new byte[HEADER];
                private int have;
                private long payloadLeft;

                @Override
                public void write(int b) throws IOException {
                    write(new byte[]{(byte) b}, 0, 1);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    if (refused) throw new IOException("the key's public half is not sent");
                    for (int i = offset, end = offset + length; i < end; ) {
                        if (payloadLeft > 0) {
                            int skipped = (int) Math.min(payloadLeft, end - i);
                            payloadLeft -= skipped;
                            i += skipped;
                            continue;
                        }
                        header[have++] = bytes[i++];
                        if (have < HEADER) continue;
                        have = 0;
                        payloadLeft = number(12) & 0xffffffffL;
                        if (number(0) == AUTH && number(4) == AUTH_PUBLIC_KEY) {
                            refused = true;
                            throw new IOException("the key's public half is not sent");
                        }
                    }
                    out.write(bytes, offset, length);
                }

                @Override
                public void flush() throws IOException {
                    out.flush();
                }

                @Override
                public void close() throws IOException {
                    out.close();
                }

                private int number(int at) {
                    return header[at] & 0xff | (header[at + 1] & 0xff) << 8 | (header[at + 2] & 0xff) << 16
                            | (header[at + 3] & 0xff) << 24;
                }
            };
        }
    }

    /**
     * Writes a new key pair to the two files, in ADB's formats ({@link AdbKey#generate()} calls it, so that the
     * library stays inside this file).
     */
    static void generateKey(File privateFile, File publicFile) throws IOException {
        try {
            AdbKeyPair.generate(privateFile, publicFile);
        } catch (Exception failed) {
            throw failure("key generation", failed);
        }
    }

    /** {@code AdbConnection.close()} may throw anything; a close never fails the caller. */
    private static void closeQuietly(AdbConnection made) {
        try {
            made.close();
        } catch (Exception ignored) {
            // Closed already, or the socket went first.
        }
    }

    /** Where it happened and the library's message, and the deepest cause's message when it differs. */
    static IOException failure(String where, Exception failed) {
        String message = message(failed);
        Throwable root = failed;
        for (int depth = 0; root.getCause() != null && root.getCause() != root && depth < 10; depth++) {
            root = root.getCause();
        }
        String rootMessage = root == failed ? null : message(root);
        String text = where + ": " + message
                + (rootMessage == null || rootMessage.equals(message) ? "" : " (" + rootMessage + ")");
        return new IOException(text, failed);
    }

    /** The library's message, safe for the log ({@link LogText}: no file path, no connect banner, short). */
    static String message(Throwable t) {
        return LogText.of(t);
    }

    @Override
    public String toString() {
        return "DadbShell{" + host + ":" + port + "}";
    }
}

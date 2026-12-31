package com.ownyourtv.setup;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * {@link DadbShell} against a small stand-in for the TV's ADB on a local socket. It speaks just enough of the protocol:
 * it answers the connect with a token to sign; then, per scenario, it accepts the signature and serves one
 * {@code shell,v2,raw:} exchange, or it asks again and records the public key that arrives, then stays silent (as the
 * TV does while its "Allow USB debugging?" is open, and after a Cancel).
 */
public class DadbShellTest {
    private static final int CNXN = 0x4e584e43;
    private static final int AUTH = 0x48545541;
    private static final int OPEN = 0x4e45504f;
    private static final int OKAY = 0x59414b4f;
    private static final int CLSE = 0x45534c43;
    private static final int WRTE = 0x45545257;
    private static final int AUTH_TOKEN = 1;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSA_PUBLIC = 3;

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private static AdbKey key;
    private StandIn tv;

    @Before
    public void make() throws IOException {
        if (key == null) {
            // One key for the whole class: generating RSA keys is the slow part.
            java.io.File dir = Files.createTempDirectory("oytv-setup-key").toFile();
            key = new AdbKey(dir);
            key.generate();
            dir.deleteOnExit();
            key.privateFile().deleteOnExit();
            key.publicFile().deleteOnExit();
        }
        tv = new StandIn();
    }

    @After
    public void stop() throws IOException {
        tv.close();
    }

    private DadbShell shell(int readTimeoutMs) {
        return new DadbShell("127.0.0.1", tv.port(), key, 2000, readTimeoutMs);
    }

    // ---- The tests ----

    @Test
    public void aCommandRoundTrip() throws IOException {
        tv.start(Scenario.ACCEPT);
        DadbShell shell = shell(5000);
        shell.open();
        Shell.Result result = shell.run("cmd package resolve-activity --brief");
        assertEquals(0, result.exitCode());
        assertEquals("priority=0\ncom.ownyourtv.launcher/com.gathin.tvhome.MainActivity\n", result.output());
        assertEquals("", result.errorOutput());
        Shell.Result second = shell.run("echo second");
        assertEquals(3, second.exitCode());
        assertEquals("err\n", second.errorOutput());
        assertEquals(Arrays.asList("shell,v2,raw:cmd package resolve-activity --brief", "shell,v2,raw:echo second"),
                tv.opened);
        shell.close();
        assertTrue(shell.cancelled());
        try {
            shell.run("echo after");
            fail("a closed shell ran a command");
        } catch (IOException expected) {
            assertEquals("command: cancelled", expected.getMessage());
        }
    }

    @Test
    public void cancelEndsTheSilentWaitAtOnce() throws Exception {
        tv.start(Scenario.ASK_AGAIN_THEN_SILENT);
        DadbShell shell = shell(30_000);
        AtomicReference<IOException> failure = new AtomicReference<>();
        CountDownLatch ended = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                shell.open();
            } catch (IOException e) {
                failure.set(e);
            } finally {
                ended.countDown();
            }
        });
        worker.start();
        assertTrue("the TV was offered the key", tv.keyOffered.await(10, TimeUnit.SECONDS));
        Thread.sleep(200); // the client is in its blocking read now
        long start = System.nanoTime();
        shell.cancel();
        assertTrue("the wait ended", ended.await(5, TimeUnit.SECONDS));
        long tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue("cancel took " + tookMs + " ms", tookMs < 500);
        assertNotNull(failure.get());
        assertTrue(failure.get().getMessage(), failure.get().getMessage().startsWith("connect: cancelled"));
        assertTrue(tv.disconnected.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void theWholeKeyOffersThePublicHalf() throws Exception {
        tv.start(Scenario.ASK_AGAIN_THEN_SILENT);
        DadbShell shell = shell(30_000);
        Thread worker = opening(shell);
        assertTrue(tv.keyOffered.await(10, TimeUnit.SECONDS));
        byte[] file = Files.readAllBytes(key.publicFile().toPath());
        byte[] expected = Arrays.copyOf(file, file.length + 1); // dadb sends the file and a NUL
        assertArrayEquals(expected, tv.publicKey.get());
        shell.cancel();
        worker.join(5000);
        assertFalse(worker.isAlive());
    }

    @Test
    public void aRememberedKeyIsLetInByItsSignatureAlone() throws Exception {
        tv.start(Scenario.ACCEPT);
        DadbShell shell = shell(5000);
        shell.openRemembered();
        assertEquals("the connection works as any other", 3, shell.run("echo second").exitCode());
        assertEquals("a long command too", 0, shell.run("echo " + new String(new char[20_000]).replace('\0', 'x'))
                .exitCode());
        assertEquals(null, tv.publicKey.get());
        shell.close();
    }

    @Test
    public void aTvThatWouldAskIsLeftBeforeThePublicHalfIsSent() throws Exception {
        tv.start(Scenario.ASK_AGAIN_THEN_SILENT);
        DadbShell shell = shell(30_000);
        try {
            shell.openRemembered();
            fail("connected with a key the TV does not remember");
        } catch (DadbShell.NotRemembered expected) {
            assertEquals("connect: the TV does not remember the key", expected.getMessage());
        }
        assertTrue("signed", tv.signed.await(5, TimeUnit.SECONDS));
        assertTrue("and gone at once", tv.disconnected.await(5, TimeUnit.SECONDS));
        assertEquals("not a byte of the message that makes the TV ask", 0, tv.afterTheSecondToken.get());
        assertEquals(1, tv.keyOffered.getCount());
        assertTrue(shell.cancelled());
    }

    @Test
    public void withoutAKeyNothingIsConnected() throws IOException {
        DadbShell shell = new DadbShell("127.0.0.1", tv.port(), new AdbKey(temp.newFolder("no-key")), 2000, 5000);
        try {
            shell.openRemembered();
            fail("opened without a key");
        } catch (DadbShell.NotRemembered expected) {
            assertEquals("key: none", expected.getMessage());
        }
        assertTrue(shell.cancelled());
    }

    @Test
    public void aLateAnswerToAGivenUpAttemptIsThrownAway() throws Exception {
        tv.start(Scenario.ACCEPT_LATE);
        DadbShell shell = shell(30_000);
        AtomicReference<IOException> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                shell.open();
            } catch (IOException e) {
                failure.set(e);
            }
        });
        worker.start();
        assertTrue(tv.signed.await(10, TimeUnit.SECONDS));
        shell.cancel();
        tv.answerNow.countDown(); // the viewer's late "Allow"
        worker.join(5000);
        assertFalse(worker.isAlive());
        assertNotNull("the attempt did not move on", failure.get());
        try {
            shell.run("echo ok");
            fail("a cancelled shell ran a command");
        } catch (IOException expected) {
            // refused
        }
        try {
            shell.open();
            fail("a cancelled shell connected again");
        } catch (IOException expected) {
            assertEquals("connect: cancelled", expected.getMessage());
        }
        Thread.sleep(200);
        assertTrue("no command reached the TV", tv.opened.isEmpty());
    }

    @Test
    public void aClosedPortFailsAtOnce() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        DadbShell shell = new DadbShell("127.0.0.1", port, key, 2000, 5000);
        try {
            shell.open();
            fail("connected to a closed port");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("connect"));
            assertFalse("no class name in the message", expected.getMessage().contains("Exception"));
        }
    }

    @Test
    public void aMissingKeyIsReportedAsTheKeysFailure() throws IOException {
        tv.start(Scenario.ACCEPT);
        AdbKey none = new AdbKey(temp.newFolder("none"));
        DadbShell shell = new DadbShell("127.0.0.1", tv.port(), none, 2000, 5000);
        try {
            shell.open();
            fail("opened without a key");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().startsWith("key: "));
        }
        assertTrue(shell.cancelled());
    }

    @Test
    public void cancelBeforeOpenConnectsNothing() throws IOException {
        tv.start(Scenario.ACCEPT);
        DadbShell shell = shell(5000);
        shell.cancel();
        shell.cancel();
        try {
            shell.open();
            fail("opened after cancel");
        } catch (IOException expected) {
            assertEquals("connect: cancelled", expected.getMessage());
        }
    }

    @Test
    public void theKeyIsGeneratedAndDeleted() throws IOException {
        AdbKey fresh = new AdbKey(temp.newFolder("key"));
        assertFalse(fresh.exists());
        fresh.generate();
        assertTrue(fresh.exists());
        String pub = new String(Files.readAllBytes(fresh.publicFile().toPath()), StandardCharsets.UTF_8);
        assertTrue(pub, pub.endsWith(" unknown@unknown"));
        assertTrue(fresh.delete());
        assertFalse(fresh.privateFile().exists());
        assertFalse(fresh.publicFile().exists());
    }

    @Test
    public void aMessageForTheLogLeavesTheBannerOutAndIsShort() {
        String banner = DadbShell.message(new IOException(
                "Connection failed: AdbMessage(payload=device::ro.product.name=x;ro.product.model=y;features=z)"));
        assertFalse(banner, banner.contains("ro.product"));
        assertTrue(banner, banner.contains("device::(banner)"));
        assertEquals("no message", DadbShell.message(new IOException()));
        String longer = DadbShell.message(new IOException(new String(new char[500]).replace('\0', 'x')));
        assertEquals(LogText.MAX + 3, longer.length());
    }

    @Test(expected = IllegalArgumentException.class)
    public void aZeroTimeoutIsRefused() {
        new DadbShell("127.0.0.1", 5555, key, 1000, 0);
    }

    private static Thread opening(DadbShell shell) {
        Thread worker = new Thread(() -> {
            try {
                shell.open();
            } catch (IOException expected) {
                // cancelled
            }
        });
        worker.start();
        return worker;
    }

    // ---- The stand-in ----

    private enum Scenario {
        /** Accepts the signature and serves shell commands. */
        ACCEPT,
        /** Refuses the signature, records the public key, then says nothing more. */
        ASK_AGAIN_THEN_SILENT,
        /** Waits after the signature until the test releases it, then accepts. */
        ACCEPT_LATE
    }

    private static final class Message {
        final int command;
        final int arg0;
        final int arg1;
        final byte[] payload;

        Message(int command, int arg0, int arg1, byte[] payload) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload;
        }
    }

    private static final class StandIn implements AutoCloseable {
        final ServerSocket server;
        final List<String> opened = new CopyOnWriteArrayList<>();
        final AtomicReference<byte[]> publicKey = new AtomicReference<>();
        final AtomicReference<Integer> signatureLength = new AtomicReference<>(0);
        /** 1 once anything came after the TV asked for more than the signature. */
        final java.util.concurrent.atomic.AtomicInteger afterTheSecondToken =
                new java.util.concurrent.atomic.AtomicInteger();
        final CountDownLatch keyOffered = new CountDownLatch(1);
        final CountDownLatch signed = new CountDownLatch(1);
        final CountDownLatch answerNow = new CountDownLatch(1);
        final CountDownLatch disconnected = new CountDownLatch(1);
        private Thread thread;

        StandIn() throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        }

        int port() {
            return server.getLocalPort();
        }

        void start(Scenario scenario) {
            thread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    serve(scenario, new DataInputStream(client.getInputStream()), client.getOutputStream());
                } catch (IOException ended) {
                    // The client went.
                } finally {
                    disconnected.countDown();
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        private void serve(Scenario scenario, DataInputStream in, OutputStream out) throws IOException {
            Message connect = read(in);
            if (connect.command != CNXN) throw new IOException("expected CNXN");
            write(out, AUTH, AUTH_TOKEN, 0, new byte[20]);
            Message signature = read(in);
            if (signature.command != AUTH || signature.arg0 != AUTH_SIGNATURE) throw new IOException("expected a signature");
            signatureLength.set(signature.payload.length);
            signed.countDown();
            switch (scenario) {
                case ASK_AGAIN_THEN_SILENT: {
                    write(out, AUTH, AUTH_TOKEN, 0, new byte[20]);
                    int first = in.read();
                    if (first < 0) return; // the client left without a word
                    afterTheSecondToken.incrementAndGet();
                    Message key = read(new DataInputStream(new java.io.SequenceInputStream(
                            new java.io.ByteArrayInputStream(new byte[]{(byte) first}), in)));
                    if (key.command != AUTH || key.arg0 != AUTH_RSA_PUBLIC) throw new IOException("expected a key");
                    publicKey.set(key.payload);
                    keyOffered.countDown();
                    drain(in);
                    return;
                }
                case ACCEPT_LATE:
                    try {
                        answerNow.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    accept(out);
                    serveShell(in, out);
                    return;
                case ACCEPT:
                default:
                    accept(out);
                    serveShell(in, out);
            }
        }

        private static void accept(OutputStream out) throws IOException {
            write(out, CNXN, 0x01000000, 256 * 1024,
                    "device::ro.product.name=stand-in;features=shell_v2,cmd".getBytes(StandardCharsets.UTF_8));
        }

        /** Answers each OPEN with one shell v2 exchange: the output for the command, then its exit code. */
        private void serveShell(DataInputStream in, OutputStream out) throws IOException {
            int remote = 100;
            while (true) {
                Message m;
                try {
                    m = read(in);
                } catch (EOFException closed) {
                    return;
                }
                if (m.command != OPEN) continue; // OKAY and CLSE from the client
                String destination = new String(m.payload, StandardCharsets.UTF_8).replace("\0", "");
                opened.add(destination);
                int local = m.arg0;
                remote++;
                write(out, OKAY, remote, local, new byte[0]);
                ByteArrayOutputStream packets = new ByteArrayOutputStream();
                if (destination.endsWith("echo second")) {
                    packet(packets, 2, "err\n".getBytes(StandardCharsets.UTF_8));
                    packet(packets, 3, new byte[]{3});
                } else if (destination.endsWith("echo ok")) {
                    packet(packets, 1, "ok\n".getBytes(StandardCharsets.UTF_8));
                    packet(packets, 3, new byte[]{0});
                } else {
                    packet(packets, 1, "priority=0\ncom.ownyourtv.launcher/com.gathin.tvhome.MainActivity\n"
                            .getBytes(StandardCharsets.UTF_8));
                    packet(packets, 3, new byte[]{0});
                }
                write(out, WRTE, remote, local, packets.toByteArray());
                write(out, CLSE, remote, local, new byte[0]);
            }
        }

        private static void packet(ByteArrayOutputStream out, int id, byte[] data) {
            out.write(id);
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.length).array(), 0, 4);
            out.write(data, 0, data.length);
        }

        private static void drain(InputStream in) throws IOException {
            byte[] buffer = new byte[256];
            //noinspection StatementWithEmptyBody
            while (in.read(buffer) != -1) {
                // Silent: wait for the client to close.
            }
        }

        private static Message read(DataInputStream in) throws IOException {
            byte[] header = new byte[24];
            in.readFully(header);
            ByteBuffer b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            int command = b.getInt();
            int arg0 = b.getInt();
            int arg1 = b.getInt();
            int length = b.getInt();
            byte[] payload = new byte[length];
            in.readFully(payload);
            return new Message(command, arg0, arg1, payload);
        }

        private static synchronized void write(OutputStream out, int command, int arg0, int arg1, byte[] payload)
                throws IOException {
            int checksum = 0;
            for (byte x : payload) checksum += x & 0xff;
            ByteBuffer b = ByteBuffer.allocate(24 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(command).putInt(arg0).putInt(arg1).putInt(payload.length).putInt(checksum)
                    .putInt(command ^ 0xffffffff).put(payload);
            out.write(b.array());
            out.flush();
        }

        @Override
        public void close() throws IOException {
            server.close();
            if (thread != null) thread.interrupt();
        }
    }
}

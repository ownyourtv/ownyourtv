package com.ownyourtv.update;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The download's core, {@link ApkDownload#store}, on streams in memory: no socket. */
public class ApkDownloadTest {
    private static final long CAP = 1000;

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File dir;
    private File part;
    private File apk;

    @Before
    public void files() {
        dir = new File(temp.getRoot(), "oytv-update");
        part = new File(dir, UpdateStore.PART);
        apk = new File(dir, UpdateStore.APK);
    }

    private static byte[] bytes(int n) {
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) out[i] = (byte) (i * 31 + 7);
        return out;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return ApkDownload.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private ApkDownload.Result store(byte[] data, long statedLength, String sha256) {
        return ApkDownload.store(new ByteArrayInputStream(data), statedLength, CAP, sha256, part, apk);
    }

    private void assertNoFile() {
        assertFalse("no .part", part.exists());
        assertFalse("no final file", apk.exists());
    }

    /** Gives {@code before} bytes, then fails as a cut transfer does. */
    private static final class CutStream extends InputStream {
        private final InputStream data;

        CutStream(byte[] before) {
            data = new ByteArrayInputStream(before);
        }

        @Override
        public int read() throws IOException {
            int b = data.read();
            if (b < 0) throw new IOException("connection reset");
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            int n = data.read(buf, off, Math.min(len, 100));
            if (n < 0) throw new IOException("connection reset");
            return n;
        }
    }

    /** Counts what was read from it. */
    private static final class CountingStream extends ByteArrayInputStream {
        int reads;

        CountingStream(byte[] data) {
            super(data);
        }

        @Override
        public synchronized int read(byte[] buf, int off, int len) {
            reads++;
            return super.read(buf, off, len);
        }

        @Override
        public synchronized int read() {
            reads++;
            return super.read();
        }
    }

    @Test
    public void theStatedFileIsKeptUnderItsFinalName() throws Exception {
        byte[] data = bytes(700);
        assertEquals(ApkDownload.Result.VERIFIED, store(data, 700, sha256(data)));
        assertArrayEquals(data, Files.readAllBytes(apk.toPath()));
        assertFalse(part.exists());
    }

    @Test
    public void withoutAStatedLengthTheFileIsKeptToo() throws Exception {
        byte[] data = bytes(700);
        assertEquals(ApkDownload.Result.VERIFIED, store(data, -1, sha256(data)));
        assertArrayEquals(data, Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void aWrongHashLeavesNoFile() throws Exception {
        byte[] data = bytes(700);
        assertEquals(ApkDownload.Result.WRONG_HASH, store(data, 700, sha256(bytes(699))));
        assertNoFile();
        assertEquals(ApkDownload.Result.WRONG_HASH, store(data, 700, "0".repeat(64)));
        assertNoFile();
    }

    @Test
    public void exactlyAtTheCapIsAccepted() throws Exception {
        byte[] data = bytes((int) CAP);
        assertEquals(ApkDownload.Result.VERIFIED, store(data, CAP, sha256(data)));
        assertEquals(CAP, apk.length());
        assertEquals(ApkDownload.Result.VERIFIED, store(data, -1, sha256(data)));
    }

    @Test
    public void oneByteOverTheCapIsAnError() throws Exception {
        byte[] data = bytes((int) CAP + 1);
        assertEquals(ApkDownload.Result.TOO_LARGE, store(data, -1, sha256(data)));
        assertNoFile();
        // A server that states a length within the cap and sends more.
        assertEquals(ApkDownload.Result.TOO_LARGE, store(data, CAP, sha256(data)));
        assertNoFile();
    }

    @Test
    public void aStatedLengthOverTheCapIsRefusedBeforeReading() throws Exception {
        byte[] data = bytes(10);
        CountingStream in = new CountingStream(data);
        assertEquals(ApkDownload.Result.TOO_LARGE,
                ApkDownload.store(in, CAP + 1, CAP, sha256(data), part, apk));
        assertEquals(0, in.reads);
        assertNoFile();
    }

    @Test
    public void theRealCapIs32Megabytes() {
        assertEquals(32L * 1024 * 1024, UpdateConfig.MAX_FILE_BYTES);
        CountingStream in = new CountingStream(new byte[0]);
        assertEquals(ApkDownload.Result.TOO_LARGE, ApkDownload.store(in, UpdateConfig.MAX_FILE_BYTES + 1,
                UpdateConfig.MAX_FILE_BYTES, "0".repeat(64), part, apk));
        assertEquals(0, in.reads);
    }

    @Test
    public void aCutTransferLeavesNoFile() throws Exception {
        byte[] whole = bytes(700);
        byte[] before = new byte[350];
        System.arraycopy(whole, 0, before, 0, before.length);
        ApkDownload.Result result = ApkDownload.store(new CutStream(before), 700, CAP, sha256(whole), part, apk);
        assertEquals(ApkDownload.Result.FAILED, result);
        assertNoFile();
    }

    @Test
    public void aFileThereBeforeIsGoneAfterAFailure() throws Exception {
        assertTrue(dir.mkdirs());
        Files.write(apk.toPath(), bytes(5));
        Files.write(part.toPath(), bytes(3));
        byte[] data = bytes(700);
        assertEquals(ApkDownload.Result.FAILED,
                ApkDownload.store(new CutStream(bytes(10)), -1, CAP, sha256(data), part, apk));
        assertNoFile();
    }

    @Test
    public void aFileThereBeforeIsReplacedBySuccess() throws Exception {
        assertTrue(dir.mkdirs());
        Files.write(apk.toPath(), bytes(5));
        byte[] data = bytes(700);
        assertEquals(ApkDownload.Result.VERIFIED, store(data, 700, sha256(data)));
        assertArrayEquals(data, Files.readAllBytes(apk.toPath()));
    }

    @Test
    public void theFolderIsMadeWhenMissing() throws Exception {
        assertFalse(dir.exists());
        byte[] data = bytes(10);
        assertEquals(ApkDownload.Result.VERIFIED, store(data, 10, sha256(data)));
        assertTrue(apk.isFile());
    }

    @Test
    public void theHashIsLowerCaseHex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                sha256Unchecked("abc".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                sha256Unchecked(new byte[0]));
    }

    @Test
    public void anEmptyFileIsJudgedByItsHashLikeAnyOther() throws Exception {
        assertEquals(ApkDownload.Result.VERIFIED, store(new byte[0], 0, sha256(new byte[0])));
        assertEquals(0, apk.length());
    }

    @Test
    public void noUpdaterFailsWithoutARequestAndLeavesNoFile() throws Exception {
        UpdateStore store = new UpdateStore(dir);
        assertTrue(dir.mkdirs());
        Files.write(apk.toPath(), bytes(5));
        Files.write(part.toPath(), bytes(3));
        Release release = new Release(101, "http://192.168.1.50:8787/files/ownyourtv-101.apk", "0".repeat(64));
        assertEquals(ApkDownload.Result.FAILED, new ApkDownload(UpdateConfig.of("")).fetch(release, store));
        assertNoFile();
    }

    @Test
    public void aFileAddressThatIsNotHttpFailsWithoutARequest() {
        UpdateStore store = new UpdateStore(dir);
        Release release = new Release(101, "ftp://192.168.1.50/ownyourtv-101.apk", "0".repeat(64));
        assertEquals(ApkDownload.Result.FAILED,
                new ApkDownload(UpdateConfig.of("http://192.168.1.50:8787")).fetch(release, store));
        assertNoFile();
    }

    private static String sha256Unchecked(byte[] bytes) {
        try {
            return sha256(bytes);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}

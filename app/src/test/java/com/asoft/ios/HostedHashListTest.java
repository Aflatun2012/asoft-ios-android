package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The chunk hash list ("oneios-hash-list-1"). The vectors were made by tmp-hosted-setup/hashlist_vectors.py with
 * hashlib and struct, not with this class, from the files data() makes; the writer has to give the same bytes.
 */
public class HostedHashListTest {
    private static final int SMALL = 4096;
    private static final int REAL = 1 << 20;

    // TWO_AND_A_HALF: 10240 bytes in chunks of 4096
    private static final String TWO_AND_A_HALF_FILE = "ca3688e1b637d3b581ed97bc2b257b8f30c76c5e60c471447fe9658a17b47fcd";
    private static final String TWO_AND_A_HALF_LIST_SHA = "70138cd205c83dd0f2c0efccf734eaad9a3077dab651b67c00ea2875f1d1e14b";
    private static final String TWO_AND_A_HALF_LIST = "4f49484c31000000001000000100000000280000000000000300000000000000ef20d765238e53a6b873430ef98a03265abd88ca15a1f9f858681be95bf1d8ea941f0e1c5cfb47d5231a791d0835820444521eded3abb40a13f2e2e0fa2c63371ab9641f63acf5fbe2dc8cbeac26b7e9bb4e6d6d8bb4eafc0df829dba0a1fec3";
    // EXACT_MULTIPLE: 12288 bytes in chunks of 4096
    private static final String EXACT_MULTIPLE_FILE = "7baa16f2f1c4aa56714578d98b0415381ffe02eece160e43a85cc4f3a3d255bc";
    private static final String EXACT_MULTIPLE_LIST_SHA = "c994826c008e507e8bceb3bca3d1c486129e137e0aabac8a7c46ff8640214643";
    private static final String EXACT_MULTIPLE_LIST = "4f49484c31000000001000000100000000300000000000000300000000000000ef20d765238e53a6b873430ef98a03265abd88ca15a1f9f858681be95bf1d8ea941f0e1c5cfb47d5231a791d0835820444521eded3abb40a13f2e2e0fa2c633767285058c86c28c95a3752f99a7db993cba68925114dd19380a34d6e51570eea";
    // ONE_BYTE: 1 bytes in chunks of 4096
    private static final String ONE_BYTE_FILE = "6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d";
    private static final String ONE_BYTE_LIST_SHA = "e40673ed6b3c0f4d3db226a44f7273282771fddb0bcd95476fe847b1a0228b42";
    private static final String ONE_BYTE_LIST = "4f49484c310000000010000001000000010000000000000001000000000000006e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d";
    // EMPTY: 0 bytes in chunks of 4096
    private static final String EMPTY_FILE = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String EMPTY_LIST_SHA = "a980c6a0c932d4fa1ffd0583bff2c449253e50b9da13ac243a89cefecc39bb8c";
    private static final String EMPTY_LIST = "4f49484c31000000001000000100000000000000000000000000000000000000";
    // REAL_CHUNK: 3145745 bytes in chunks of 1048576
    private static final String REAL_CHUNK_FILE = "08aeadf68ebb7236291ad7588d0c0cc5f0971a8d54e0e3c0ceba61a57fde6ef7";
    private static final String REAL_CHUNK_LIST_SHA = "ea6cbff9ea54ae6e32e651c5f5ae3f64e8e88105f6e22702fee6b59151c89329";
    private static final String REAL_CHUNK_LIST = "4f49484c310000000000100001000000110030000000000004000000000000005acd99c2a12233aff2e8b2305468b661222cf62cf05e73c337de8c1f1e0e5fb116268e949cae0e1779c790bb53f64cb133e905bddd7489f29013685e6314d2058d294045f4d504271566c38488c128551a57c9d650e53d4f1270d8f15b160bbf5168ab9f4f02518e8e1f85346685ec469427b8f3a250f4f96669b1ccdaec117e";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** The test files: byte i is the low byte of a 32-bit mix of i (the same function as the script's mix()). */
    private static byte[] data(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            long h = (i * 0x9E3779B1L) & 0xffffffffL;
            h ^= h >>> 15;
            h = (h * 0x85EBCA6BL) & 0xffffffffL;
            h ^= h >>> 13;
            b[i] = (byte) h;
        }
        return b;
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    private File file(String name, int size) throws IOException {
        File f = new File(tmp.getRoot(), name);
        Files.write(f.toPath(), data(size));
        return f;
    }

    private File listOf(File src, int chunk) throws IOException {
        File list = new File(src.getPath() + ".hashes");
        HostedHashList.write(src, list, chunk, p -> {
        }, () -> false);
        return list;
    }

    private void expect(String name, int size, int chunk, String fileSha, String listSha, String listHex) throws IOException {
        File src = file(name, size), list = new File(tmp.getRoot(), name + ".hashes");
        HostedHashList.Result r = HostedHashList.write(src, list, chunk, p -> {
        }, () -> false);
        assertArrayEquals(name + ": the list's bytes", unhex(listHex), Files.readAllBytes(list.toPath()));
        assertEquals(size, r.size);
        assertEquals((size + chunk - 1) / chunk, r.chunks);
        assertEquals(fileSha, r.fileSha256);
        assertEquals(listSha, r.listSha256);
        assertEquals(list.length(), HostedHashList.listSize(size, chunk));
        assertFalse("the .part is renamed", new File(list.getPath() + ".part").exists());
        HostedHashList.checkHeader(list, size, chunk);
        HostedHashList.verify(list, src, p -> {
        }, () -> false);
    }

    @Test
    public void twoAndAHalfChunksGiveThePythonList() throws IOException {
        expect("a", 10240, SMALL, TWO_AND_A_HALF_FILE, TWO_AND_A_HALF_LIST_SHA, TWO_AND_A_HALF_LIST);
    }

    @Test
    public void anExactMultipleHasNoEmptyLastChunk() throws IOException {
        expect("b", 12288, SMALL, EXACT_MULTIPLE_FILE, EXACT_MULTIPLE_LIST_SHA, EXACT_MULTIPLE_LIST);
    }

    @Test
    public void oneByteIsOneChunk() throws IOException {
        expect("c", 1, SMALL, ONE_BYTE_FILE, ONE_BYTE_LIST_SHA, ONE_BYTE_LIST);
    }

    @Test
    public void anEmptyFileIsJustTheHeader() throws IOException {
        expect("d", 0, SMALL, EMPTY_FILE, EMPTY_LIST_SHA, EMPTY_LIST);
        assertEquals(32, HostedHashList.listSize(0, SMALL));
    }

    @Test
    public void theRealChunkSizeOnThreeMiBAndSeventeenBytes() throws IOException {
        expect("e", 3 * REAL + 17, REAL, REAL_CHUNK_FILE, REAL_CHUNK_LIST_SHA, REAL_CHUNK_LIST);
    }

    @Test
    public void listSizesAreThePinnedOnes() {
        assertEquals(316192, HostedHashList.listSize(10359930880L, REAL));
        assertEquals(187936, HostedHashList.listSize(6157238272L, REAL));
        assertEquals(544, HostedHashList.listSize(16777216L, REAL));
    }

    @Test
    public void theHeaderFieldsAreAtTheirOffsets() throws IOException {
        File list = listOf(file("h", 10240), SMALL);
        byte[] b = Files.readAllBytes(list.toPath());
        assertEquals(32 + 3 * 32, b.length);
        assertArrayEquals(new byte[] {'O', 'I', 'H', 'L', '1', 0, 0, 0}, java.util.Arrays.copyOf(b, 8));
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(SMALL, bb.getInt(8));
        assertEquals(1, bb.getInt(12));
        assertEquals(10240, bb.getLong(16));
        assertEquals(3, bb.getLong(24));
    }

    @Test
    public void anExistingListIsReplaced() throws IOException {
        File src = file("r", 12288), list = new File(tmp.getRoot(), "r.hashes");
        Files.write(list.toPath(), new byte[] {1, 2, 3});
        HostedHashList.write(src, list, SMALL, null, null);
        assertArrayEquals(unhex(EXACT_MULTIPLE_LIST), Files.readAllBytes(list.toPath()));
    }

    @Test
    public void aMissingSourceIsAnIoError() {
        assertThrows(FileNotFoundException.class,
                () -> HostedHashList.write(new File(tmp.getRoot(), "nope"), new File(tmp.getRoot(), "nope.hashes"), SMALL, null, null));
    }

    // -- verify and the header checks ---------------------------------------------------------------------

    @Test
    public void verifyPassesAndNamesTheFirstBadChunk() throws IOException {
        File src = file("v", 12288);
        File list = listOf(src, SMALL);
        HostedHashList.verify(list, src, p -> {
        }, () -> false);
        flip(src, 2 * SMALL + 100);
        IOException e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, p -> {
        }, () -> false));
        assertTrue(e.getMessage(), e.getMessage().contains("chunk 2 (bytes 8192 to 12287)"));
        // two bad chunks: the first one is named
        flip(src, 5);
        e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, p -> {
        }, () -> false));
        assertTrue(e.getMessage(), e.getMessage().contains("chunk 0 "));
    }

    @Test
    public void theLastShortChunkIsCheckedToo() throws IOException {
        File src = file("s", 10240);
        File list = listOf(src, SMALL);
        flip(src, 10239);
        IOException e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, null, null));
        assertTrue(e.getMessage(), e.getMessage().contains("chunk 2 (bytes 8192 to 10239)"));
    }

    @Test
    public void aTruncatedOrLongerFileFailsTheHeader() throws IOException {
        File src = file("t", 12288);
        File list = listOf(src, SMALL);
        try (RandomAccessFile f = new RandomAccessFile(src, "rw")) {
            f.setLength(10000);
        }
        IOException e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, null, null));
        assertTrue(e.getMessage(), e.getMessage().contains("12288 bytes, it is 10000"));
        Files.write(src.toPath(), data(12289));
        e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, null, null));
        assertTrue(e.getMessage(), e.getMessage().contains("12288 bytes, it is 12289"));
    }

    private void header(String what, Consumer<ByteBuffer> change, String message) throws IOException {
        File src = file("w", 10240);
        File list = listOf(src, SMALL);
        byte[] b = Files.readAllBytes(list.toPath());
        change.accept(ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN));
        Files.write(list.toPath(), b);
        IOException e = assertThrows(what, IOException.class, () -> HostedHashList.checkHeader(list, 10240, SMALL));
        assertTrue(what + ": " + e.getMessage(), e.getMessage().contains(message));
        // verify refuses the same list before it reads the image
        assertThrows(what, IOException.class, () -> HostedHashList.verify(list, src, null, null));
    }

    @Test
    public void aWrongHeaderIsRefusedFieldByField() throws IOException {
        header("magic", b -> b.put(0, (byte) 'X'), "wrong magic");
        header("chunk size", b -> b.putInt(8, 8192), "chunk size 8192, expected 4096");
        header("algorithm", b -> b.putInt(12, 2), "hash algorithm 2");
        header("size", b -> b.putLong(16, 10241), "it says the file is 10241 bytes, it is 10240");
        header("count", b -> b.putLong(24, 4), "4 chunks, expected 3");
    }

    @Test
    public void aListOfTheWrongLengthOrNoListIsRefused() throws IOException {
        File src = file("l", 10240);
        File list = listOf(src, SMALL);
        byte[] b = Files.readAllBytes(list.toPath());
        Files.write(list.toPath(), java.util.Arrays.copyOf(b, b.length - 1));
        IOException e = assertThrows(IOException.class, () -> HostedHashList.checkHeader(list, 10240, SMALL));
        assertTrue(e.getMessage(), e.getMessage().contains("127 bytes, expected 128"));
        Files.write(list.toPath(), java.util.Arrays.copyOf(b, 20));
        e = assertThrows(IOException.class, () -> HostedHashList.checkHeader(list, 10240, SMALL));
        assertTrue(e.getMessage(), e.getMessage().contains("shorter than its 32-byte header"));
        assertTrue(list.delete());
        e = assertThrows(IOException.class, () -> HostedHashList.checkHeader(list, 10240, SMALL));
        assertTrue(e.getMessage(), e.getMessage().contains("is missing"));
    }

    @Test
    public void aHeaderWithChunkSizeZeroIsNotReadAsAList() throws IOException {
        File src = file("z", 10240);
        File list = listOf(src, SMALL);
        byte[] b = Files.readAllBytes(list.toPath());
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(8, 0);
        Files.write(list.toPath(), b);
        IOException e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, null, null));
        assertTrue(e.getMessage(), e.getMessage().contains("not one a list has"));
    }

    // -- stopping, progress, threads ---------------------------------------------------------------------------

    @Test
    public void aStopEndsTheWriteWithNoListAndNoPart() throws IOException {
        File src = file("c1", 3 * REAL + 17), list = new File(tmp.getRoot(), "c1.hashes");
        AtomicInteger reads = new AtomicInteger();
        IOException e = assertThrows(IOException.class,
                () -> HostedHashList.write(src, list, REAL, p -> {
                }, () -> reads.incrementAndGet() > 1));
        assertEquals("stopped", e.getMessage());
        assertFalse(list.exists());
        assertFalse(new File(list.getPath() + ".part").exists());
    }

    @Test
    public void aStopEndsTheVerify() throws IOException {
        File src = file("c2", 3 * REAL + 17);
        File list = listOf(src, REAL);
        IOException e = assertThrows(IOException.class, () -> HostedHashList.verify(list, src, p -> {
        }, () -> true));
        assertEquals("stopped", e.getMessage());
    }

    @Test
    public void progressCountsTheBytesReadAndEndsAtTheSize() throws IOException {
        File src = file("p", 3 * REAL + 17);
        List<Long> seen = new ArrayList<>();
        HostedHashList.write(src, new File(tmp.getRoot(), "p.hashes"), REAL, seen::add, () -> false);
        assertFalse(seen.isEmpty());
        long last = 0;
        for (long s : seen) {
            assertTrue(s > last);
            last = s;
        }
        assertEquals(3 * REAL + 17, last);
    }

    @Test
    public void threeWritersAtOnceDoNotMixTheirResults() throws Exception {
        File a = file("ta", 10240), b = file("tb", 12288), c = file("tc", 3 * REAL + 17);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int round = 0; round < 3; round++) {
                List<Future<HostedHashList.Result>> out = new ArrayList<>();
                int[] chunks = {SMALL, SMALL, REAL};
                File[] src = {a, b, c};
                for (int i = 0; i < 3; i++) {
                    int k = i;
                    Callable<HostedHashList.Result> job = () -> HostedHashList.write(src[k], new File(src[k].getPath() + ".hashes"), chunks[k],
                            p -> {
                            }, () -> false);
                    out.add(pool.submit(job));
                }
                assertEquals(TWO_AND_A_HALF_FILE, out.get(0).get().fileSha256);
                assertEquals(TWO_AND_A_HALF_LIST_SHA, out.get(0).get().listSha256);
                assertEquals(EXACT_MULTIPLE_FILE, out.get(1).get().fileSha256);
                assertEquals(EXACT_MULTIPLE_LIST_SHA, out.get(1).get().listSha256);
                assertEquals(REAL_CHUNK_FILE, out.get(2).get().fileSha256);
                assertEquals(REAL_CHUNK_LIST_SHA, out.get(2).get().listSha256);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void flip(File f, long at) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.seek(at);
            int v = r.read();
            r.seek(at);
            r.write(v ^ 0x01);
        }
    }
}

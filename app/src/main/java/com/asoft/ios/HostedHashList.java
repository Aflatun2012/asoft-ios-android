package com.asoft.ios;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * OneiOS's chunk hash list ("oneios-hash-list-1", docs/image-format.md section 4): the SHA-256 of every chunk of an
 * image, so that the booter can check what the guest reads without hashing 10 GB at each start. The phone makes the
 * lists itself, in the same pass that gives the image's own SHA-256, because the pins name both.
 *
 *   offset  size  field
 *   0       8     magic "OIHL1\0\0\0"
 *   8       4     chunk size in bytes, little endian
 *   12      4     hash algorithm: 1 = SHA-256
 *   16      8     size of the file in bytes
 *   24      8     number of chunks = ceil(size / chunk)
 *   32      32*n  SHA-256 of chunk 0, 1, ...; the last chunk is the file's remaining bytes, not padded
 *
 * No Android classes: it runs on a PC JVM for the tests. Every method works on its own buffers, so three images can
 * be written from three threads at once.
 */
final class HostedHashList {
    private HostedHashList() {}

    static final byte[] MAGIC = {'O', 'I', 'H', 'L', '1', 0, 0, 0};
    static final int HEADER = 32;
    static final int HASH = 32;
    static final int SHA256 = 1;
    /** A chunk this big is no list a phone makes (the pins say 1 MiB); a header that says more is damaged. */
    private static final long MAX_CHUNK = 1L << 30;
    private static final int BUFFER = 1 << 20;

    /** What a finished list says about its file, for the pins. */
    static final class Result {
        final long size;
        final long chunks;
        /** SHA-256 of the whole file, hex. */
        final String fileSha256;
        /** SHA-256 of the list file, hex. */
        final String listSha256;

        Result(long size, long chunks, String fileSha256, String listSha256) {
            this.size = size;
            this.chunks = chunks;
            this.fileSha256 = fileSha256;
            this.listSha256 = listSha256;
        }
    }

    /** One chunk's digest, in order. */
    private interface Sink {
        void chunk(byte[] digest) throws IOException;
    }

    static long chunks(long fileSize, int chunk) {
        return fileSize / chunk + (fileSize % chunk == 0 ? 0 : 1);
    }

    /** The size of the list of a file of @fileSize bytes. */
    static long listSize(long fileSize, int chunk) {
        return HEADER + (long) HASH * chunks(fileSize, chunk);
    }

    static String hex(byte[] b) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            out[2 * i] = digits[(b[i] >> 4) & 0xf];
            out[2 * i + 1] = digits[b[i] & 0xf];
        }
        return new String(out);
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static byte[] header(long size, int chunk, long count) {
        ByteBuffer b = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        b.put(MAGIC).putInt(chunk).putInt(SHA256).putLong(size).putLong(count);
        return b.array();
    }

    /**
     * Reads @src once, front to back: every chunk's SHA-256 goes to @sink, and @whole (when not null) takes all the
     * bytes. A file that is not @size bytes long when the read ends changed under it, and no list may describe that.
     */
    private static void scan(File src, long size, int chunk, MessageDigest whole, Sink sink, LongConsumer progress,
            BooleanSupplier cancelled) throws IOException {
        MessageDigest one = sha256();
        byte[] buf = new byte[BUFFER];
        long done = 0, inChunk = 0;
        try (FileInputStream in = new FileInputStream(src)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    throw new IOException("stopped");
                }
                if (done + r > size) {
                    throw new IOException(src.getName() + " grew while it was read");
                }
                int at = 0;
                while (at < r) {
                    int n = (int) Math.min(r - at, chunk - inChunk);
                    one.update(buf, at, n);
                    at += n;
                    inChunk += n;
                    if (inChunk == chunk) {
                        sink.chunk(one.digest());
                        inChunk = 0;
                    }
                }
                if (whole != null) {
                    whole.update(buf, 0, r);
                }
                done += r;
                if (progress != null) {
                    progress.accept(done);
                }
            }
        }
        if (inChunk > 0) {
            sink.chunk(one.digest());
        }
        if (done != size) {
            throw new IOException(src.getName() + " is " + done + " bytes, it was " + size + " when the list began");
        }
    }

    /**
     * The hash list of @src into @list (through @list + ".part", renamed when whole, so a stop or a crash never leaves
     * a short list under the real name), and the file's own SHA-256 from the same read. @progress gets the bytes of
     * @src read so far; a true from @cancelled ends it with IOException("stopped").
     */
    static Result write(File src, File list, int chunk, LongConsumer progress, BooleanSupplier cancelled) throws IOException {
        if (chunk <= 0) {
            throw new IOException("bad chunk size " + chunk);
        }
        if (!src.isFile()) {
            throw new FileNotFoundException(src.getPath());
        }
        long size = src.length();
        long count = chunks(size, chunk);
        File part = new File(list.getPath() + ".part");
        File parent = list.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        MessageDigest whole = sha256(), listDigest = sha256();
        long[] written = {0};
        try {
            try (FileOutputStream fo = new FileOutputStream(part);
                 BufferedOutputStream out = new BufferedOutputStream(fo, 64 << 10)) {
                byte[] head = header(size, chunk, count);
                out.write(head);
                listDigest.update(head);
                scan(src, size, chunk, whole, d -> {
                    out.write(d);
                    listDigest.update(d);
                    written[0]++;
                }, progress, cancelled);
                out.flush();
                fo.getFD().sync();
            }
            Files.move(part.toPath(), list.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            part.delete();      // nothing to delete once it has been renamed
        }
        return new Result(size, written[0], hex(whole.digest()), hex(listDigest.digest()));
    }

    /** The header's fields, as read; checkHeader and verify decide what they mean. */
    private static final class Head {
        long chunk, algorithm, size, count;
    }

    private static Head readHead(File list) throws IOException {
        if (!list.isFile()) {
            throw new IOException(list.getName() + " is missing");
        }
        if (list.length() < HEADER) {
            throw new IOException(list.getName() + " is " + list.length() + " bytes, shorter than its " + HEADER + "-byte header");
        }
        byte[] h = new byte[HEADER];
        try (RandomAccessFile f = new RandomAccessFile(list, "r")) {
            f.readFully(h);
        }
        if (!Arrays.equals(Arrays.copyOf(h, MAGIC.length), MAGIC)) {
            throw new IOException(list.getName() + " is not a hash list (wrong magic)");
        }
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        Head out = new Head();
        out.chunk = b.getInt(8) & 0xffffffffL;
        out.algorithm = b.getInt(12) & 0xffffffffL;
        out.size = b.getLong(16);
        out.count = b.getLong(24);
        return out;
    }

    /** The header of @list against the file it is for: chunk size, algorithm, size, count, and the list's own length. */
    static void checkHeader(File list, long fileSize, int chunk) throws IOException {
        Head h = readHead(list);
        String n = list.getName();
        if (h.chunk != chunk) {
            throw new IOException(n + ": chunk size " + h.chunk + ", expected " + chunk);
        }
        if (h.algorithm != SHA256) {
            throw new IOException(n + ": hash algorithm " + h.algorithm + ", expected " + SHA256 + " (SHA-256)");
        }
        if (h.size != fileSize) {
            throw new IOException(n + ": it says the file is " + h.size + " bytes, it is " + fileSize);
        }
        long count = chunks(fileSize, chunk);
        if (h.count != count) {
            throw new IOException(n + ": " + h.count + " chunks, expected " + count);
        }
        if (list.length() != HEADER + (long) HASH * count) {
            throw new IOException(n + " is " + list.length() + " bytes, expected " + (HEADER + (long) HASH * count));
        }
    }

    /**
     * Every chunk of @src against @list, after the header: the exception names the first chunk that does not match
     * (and the bytes it covers), so a log line says where a damaged image went wrong.
     */
    static void verify(File list, File src, LongConsumer progress, BooleanSupplier cancelled) throws IOException {
        Head h = readHead(list);
        if (h.chunk <= 0 || h.chunk > MAX_CHUNK) {
            throw new IOException(list.getName() + ": chunk size " + h.chunk + " is not one a list has");
        }
        if (!src.isFile()) {
            throw new IOException(src.getName() + " is missing");
        }
        int chunk = (int) h.chunk;
        long size = src.length();
        checkHeader(list, size, chunk);
        long[] index = {0};
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(list), 64 << 10))) {
            in.readFully(new byte[HEADER]);
            byte[] want = new byte[HASH];
            scan(src, size, chunk, null, d -> {
                in.readFully(want);
                if (!MessageDigest.isEqual(want, d)) {
                    long from = index[0] * chunk;
                    throw new IOException(src.getName() + ": chunk " + index[0] + " (bytes " + from + " to "
                            + (Math.min(size, from + chunk) - 1) + ") does not match " + list.getName());
                }
                index[0]++;
            }, progress, cancelled);
        }
    }
}

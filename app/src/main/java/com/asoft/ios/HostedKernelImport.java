package com.asoft.ios;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * The hosted kernel collection (kernel.kc), taken from a file the user built on a PC (option D of
 * notes/HOSTED-XNU-APP-PLAN.md). OneiOS's rule (docs/building.md) is that the kernel of its own build links Apple's corecrypto
 * and is built locally and never released, so the user builds it once on a PC (kernel/build-hosted.sh and
 * kernel/prelink/build.sh) and hands the file over, with kernel.kc.hashes from the same build if they have it. A kernel made on
 * the phone (HostedKernelJob, from a kernel kit whose kernel links no corecrypto) is the other way to get one; a file brought
 * here always wins over it, and takes the same checks.
 *
 * What is checked is what a wrong file would trip over, not a signature (there is none): the size band, the Mach-O
 * header (64-bit ARM, an MH_FILESET collection) and that the build the set is for (24A446) is named inside it; the hash
 * list is made here with the same writer as the images' (HostedHashList) and, when the user brought theirs, has to be
 * byte for byte the same. Plain facts, unit-tested (HostedKernelImportTest).
 */
final class HostedKernelImport {
    private HostedKernelImport() {}

    static final String KERNEL = "kernel.kc", HASHES = "kernel.kc.hashes", IMPORT_DIR = "import";
    /** The kernel collection of 24A446 is 95.8 MB; anything outside this band is another file. */
    static final long MIN_BYTES = 8L << 20, MAX_BYTES = 1L << 30;
    /** What a stop for want of the kernel starts with (the setup screen shows the message alone, no record). */
    static final String NEEDED = "The kernel is not here yet:";

    private static final int MH_MAGIC_64 = 0xfeedfacf, CPU_TYPE_ARM64 = 0x0100000c, MH_FILESET = 0xc;

    /** Where the user puts the files (adb push, or the picker's copy): files/hosted27/import. */
    static File importDir(File root) {
        return new File(root, IMPORT_DIR);
    }

    /**
     * What the setup says when no kernel has been brought and none can be made: what would bring one, in words for the screen. With
     * a plan that has the kernel kit it names the kit's file (the release's name) as the first way, and the PC-built kernel as the other.
     */
    static String neededText(File dir, HostedSetupPlan plan) {
        if (plan == null || plan.kernelKit == null) {
            return neededText(dir);
        }
        String url = plan.kernelKit.kit.url;
        String name = url.substring(url.lastIndexOf('/') + 1);
        return NEEDED + " the setup makes iOS 27's kernel on this phone from Apple's kernelcache and a helper file, " + name + " (about "
                + Math.round(plan.kernelKit.kit.size / 1e6) + " MB, downloaded by the setup once it is published, or copied to " + dir.getPath()
                + " as it is); or choose a kernel.kc that was built on a PC (OneiOS's kernel/build-hosted.sh, then kernel/prelink/build.sh), or "
                + "copy kernel.kc (and kernel.kc.hashes) to " + dir.getPath() + ". Then tap Resume.";
    }

    /** What the setup says when no kernel has been brought: how to bring one, in words for the screen. */
    static String neededText(File dir) {
        return NEEDED + " iOS 27's kernel (kernel.kc) is built on a PC, because it contains Apple's corecrypto, which may not be "
                + "shipped. Build it there once (OneiOS's kernel/build-hosted.sh, then kernel/prelink/build.sh) and choose the "
                + "file here, or copy kernel.kc (and kernel.kc.hashes) to " + dir.getPath() + ", then tap Resume.";
    }

    /** Why the first bytes of a file are not a 64-bit ARM Mach-O kernel collection, null when they are. */
    static String headerProblem(byte[] head) {
        if (head.length < 16) {
            return "is too short to be a kernel";
        }
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != MH_MAGIC_64) {
            return "is not a 64-bit Mach-O file";
        }
        if (b.getInt(4) != CPU_TYPE_ARM64) {
            return "is not for 64-bit ARM";
        }
        if (b.getInt(12) != MH_FILESET) {
            return "is a Mach-O file but not a kernel collection (MH_FILESET); is it the bare xnu.macho and not the prelinked kernel.kc?";
        }
        return null;
    }

    /**
     * Why @kernel cannot be the kernel collection for @build (the text starts with the file's name), null when it can.
     * Reads the file once, 4 MiB at a time, for the build string.
     */
    static String problem(File kernel, String build, BooleanSupplier cancelled) throws IOException {
        String n = kernel.getName() + " ";
        if (!kernel.isFile()) {
            return n + "is not a file";
        }
        long len = kernel.length();
        if (len < MIN_BYTES || len > MAX_BYTES) {
            return n + "is " + len + " bytes; the kernel collection of this build is about 96 MB";
        }
        byte[] head = new byte[16];
        try (InputStream in = new FileInputStream(kernel)) {
            new java.io.DataInputStream(in).readFully(head);
        }
        String h = headerProblem(head);
        if (h != null) {
            return n + h;
        }
        if (!contains(kernel, build.getBytes(StandardCharsets.US_ASCII), cancelled)) {
            return n + "does not name the build " + build + ": it was made for another iOS 27 build";
        }
        return null;
    }

    /** Whether @needle is somewhere in @f (read in 4 MiB pieces that overlap by the needle's length). */
    static boolean contains(File f, byte[] needle, BooleanSupplier cancelled) throws IOException {
        byte[] buf = new byte[(4 << 20) + needle.length];
        int keep = 0;
        try (InputStream in = new FileInputStream(f)) {
            while (true) {
                if (cancelled.getAsBoolean()) {
                    throw new IOException("stopped");
                }
                int n = in.read(buf, keep, buf.length - keep);
                if (n < 0) {
                    return false;
                }
                int have = keep + n;
                if (indexOf(buf, have, needle) >= 0) {
                    return true;
                }
                keep = Math.min(have, needle.length - 1);
                System.arraycopy(buf, have - keep, buf, 0, keep);
            }
        }
    }

    static int indexOf(byte[] b, int len, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= len; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (b[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** What taking the kernel gave. */
    static final class Taken {
        final long size;
        final String sha256, listSha256;
        /** The list that came with the kernel was there and the same as the one made here. */
        final boolean listChecked;

        Taken(long size, String sha256, String listSha256, boolean listChecked) {
            this.size = size;
            this.sha256 = sha256;
            this.listSha256 = listSha256;
            this.listChecked = listChecked;
        }
    }

    /**
     * Takes @kernel (and its @hashes from the same build, or null) into @imageDir as kernel.kc and kernel.kc.hashes: checked
     * (problem), copied through a .part file, the hash list made beside it with HostedHashList and compared with the user's
     * list when there is one. A bad file or list leaves @imageDir as it was. The files in @imageDir that were there before
     * are replaced only when everything checks out.
     */
    static Taken take(File kernel, File hashes, File imageDir, int chunk, String build, LongConsumer progress, BooleanSupplier cancelled)
            throws IOException {
        String why = problem(kernel, build, cancelled);
        if (why != null) {
            throw new IOException(why);
        }
        imageDir.mkdirs();
        File k = new File(imageDir, KERNEL), kPart = new File(imageDir, KERNEL + ".part");
        File l = new File(imageDir, HASHES), lPart = new File(imageDir, HASHES + ".part");
        try {
            copy(kernel, kPart, progress, cancelled);
            HostedHashList.Result r = HostedHashList.write(kPart, lPart, chunk, progress, cancelled);
            boolean checked = false;
            if (hashes != null && hashes.isFile()) {
                if (!Arrays.equals(Files.readAllBytes(hashes.toPath()), Files.readAllBytes(lPart.toPath()))) {
                    throw new IOException(hashes.getName() + " is not the hash list of " + kernel.getName()
                            + ": the copy is damaged, or the two files are of different builds. Copy both again.");
                }
                checked = true;
            }
            Files.move(kPart.toPath(), k.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.move(lPart.toPath(), l.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return new Taken(r.size, r.fileSha256, r.listSha256, checked);
        } finally {
            kPart.delete();
            lPart.delete();
        }
    }

    private static void copy(File from, File to, LongConsumer progress, BooleanSupplier cancelled) throws IOException {
        byte[] buf = new byte[1 << 20];
        long done = 0;
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled.getAsBoolean()) {
                    throw new IOException("stopped");
                }
                out.write(buf, 0, n);
                done += n;
                progress.accept(done);
            }
        }
    }
}

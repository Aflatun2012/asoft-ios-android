package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Random;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The kernel a user brings from a PC (HostedKernelImport): what it refuses and what it takes. */
public class HostedKernelImportTest {
    private static final int CHUNK = 1 << 20;
    private File dir;

    @Before
    public void dir() throws IOException {
        dir = Files.createTempDirectory("kernelimport").toFile();
    }

    @After
    public void clean() {
        delete(dir);
    }

    // (Installer's static state needs Android: a plain walk instead)
    private static void delete(File f) {
        File[] l = f.listFiles();
        if (l != null) {
            for (File x : l) {
                delete(x);
            }
        }
        f.delete();
    }

    /** A file shaped like the kernel collection: the Mach-O header, noise, the build string, noise. */
    private File kernel(String name, int magic, int cpu, int fileType, String build, int size) throws IOException {
        byte[] b = new byte[size];
        new Random(24).nextBytes(b);
        ByteBuffer h = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(0, magic);
        h.putInt(4, cpu);
        h.putInt(8, 0x80000002);
        h.putInt(12, fileType);
        if (build != null) {
            byte[] s = ("xnu-12377.1.9~1/RELEASE_ARM64E " + build + " ").getBytes(StandardCharsets.US_ASCII);
            // across a 4 MiB read boundary when the file is big enough: the scan must see it
            System.arraycopy(s, 0, b, size > (4 << 20) ? (4 << 20) - 10 : 100, s.length);
        }
        File f = new File(dir, name);
        Files.write(f.toPath(), b);
        return f;
    }

    private File good(String name) throws IOException {
        return kernel(name, 0xfeedfacf, 0x0100000c, 0xc, "24A446", 9 << 20);
    }

    @Test
    public void aKernelCollectionOfThisBuildPasses() throws IOException {
        assertNull(HostedKernelImport.problem(good("kernel.kc"), "24A446", () -> false));
    }

    @Test
    public void whatIsNotTheKernelIsRefusedWithAReason() throws IOException {
        assertTrue(HostedKernelImport.problem(kernel("a", 0x12345678, 0x0100000c, 0xc, "24A446", 9 << 20), "24A446", () -> false)
                .contains("not a 64-bit Mach-O"));
        assertTrue(HostedKernelImport.problem(kernel("b", 0xfeedfacf, 7, 0xc, "24A446", 9 << 20), "24A446", () -> false)
                .contains("not for 64-bit ARM"));
        // the bare xnu.macho (an executable) is what a user may bring by mistake
        assertTrue(HostedKernelImport.problem(kernel("c", 0xfeedfacf, 0x0100000c, 2, "24A446", 9 << 20), "24A446", () -> false)
                .contains("xnu.macho"));
        assertTrue(HostedKernelImport.problem(kernel("d", 0xfeedfacf, 0x0100000c, 0xc, "24A5000", 9 << 20), "24A446", () -> false)
                .contains("another iOS 27 build"));
        assertTrue(HostedKernelImport.problem(kernel("e", 0xfeedfacf, 0x0100000c, 0xc, "24A446", 1 << 20), "24A446", () -> false)
                .contains("about 96 MB"));
        assertTrue(HostedKernelImport.problem(new File(dir, "none"), "24A446", () -> false).contains("not a file"));
    }

    @Test
    public void theBuildStringIsFoundAcrossAReadBoundaryAndNotInvented() throws IOException {
        File f = new File(dir, "x");
        byte[] b = new byte[(4 << 20) + 100];
        byte[] n = "24A446".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(n, 0, b, (4 << 20) - 3, n.length);
        Files.write(f.toPath(), b);
        assertTrue(HostedKernelImport.contains(f, n, () -> false));
        Files.write(f.toPath(), new byte[(4 << 20) + 100]);
        assertFalse(HostedKernelImport.contains(f, n, () -> false));
        assertThrows(IOException.class, () -> HostedKernelImport.contains(f, n, () -> true));
    }

    @Test
    public void takingMakesTheCopyAndItsHashList() throws IOException {
        File k = good("brought.kc");
        File image = new File(dir, "image");
        HostedKernelImport.Taken t = HostedKernelImport.take(k, null, image, CHUNK, "24A446", p -> {
        }, () -> false);
        assertArrayEquals(Files.readAllBytes(k.toPath()), Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        File list = new File(image, "kernel.kc.hashes");
        assertEquals(HostedHashList.listSize(k.length(), CHUNK), list.length());
        HostedHashList.verify(list, new File(image, "kernel.kc"), p -> {
        }, () -> false);
        assertEquals(k.length(), t.size);
        assertEquals(Unpack.sha256(k), t.sha256);
        assertFalse(t.listChecked);
        assertFalse(new File(image, "kernel.kc.part").exists());
        assertFalse(new File(image, "kernel.kc.hashes.part").exists());
    }

    @Test
    public void aListFromThePcMustBeTheSameAsTheOneMadeHere() throws IOException {
        File k = good("brought.kc");
        File theirs = new File(dir, "brought.kc.hashes");
        HostedHashList.write(k, theirs, CHUNK, p -> {
        }, () -> false);
        File image = new File(dir, "image");
        assertTrue(HostedKernelImport.take(k, theirs, image, CHUNK, "24A446", p -> {
        }, () -> false).listChecked);
        // a list with one flipped hash: refused, and the image folder keeps what it had
        byte[] bad = Files.readAllBytes(theirs.toPath());
        bad[40] ^= 1;
        Files.write(theirs.toPath(), bad);
        File old = new File(image, "kernel.kc");
        byte[] before = Files.readAllBytes(old.toPath());
        IOException e = assertThrows(IOException.class, () -> HostedKernelImport.take(k, theirs, image, CHUNK, "24A446", p -> {
        }, () -> false));
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().contains("not the hash list"));
        assertArrayEquals(before, Files.readAllBytes(old.toPath()));
        assertFalse(new File(image, "kernel.kc.part").exists());
    }

    @Test
    public void theNeededTextNamesTheFolderAndStartsWithTheMarker() {
        String t = HostedKernelImport.neededText(new File("/data/x/import"));
        assertTrue(t.startsWith(HostedKernelImport.NEEDED));
        assertTrue(t.contains("import"));
    }
}

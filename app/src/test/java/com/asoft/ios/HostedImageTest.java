package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** HostedImage: the image set against its manifest.json, by sizes. */
public class HostedImageTest {
    private File dir;

    @Before
    public void dir() throws IOException {
        dir = Files.createTempDirectory("hostedimage").toFile();
    }

    @After
    public void clean() {
        delete(dir);
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                delete(k);
            }
        }
        f.delete();
    }

    private static String entry(String path, long size, String role) {
        return "{\"path\":\"" + path + "\",\"size\":" + size + ",\"sha256\":\"00\",\"role\":\"" + role + "\"}";
    }

    /** The five roles xnuhost cannot boot without, plus a trust cache in a subfolder, as the real manifest has them. */
    private static String manifest(String... extraEntries) {
        StringBuilder b = new StringBuilder("{\"format\":1,\"name\":\"oneios-image\",\"os\":\"iOS\",\"version\":\"27.0.1\","
                + "\"build\":\"24A446\",\"device\":\"iPhone18,2\",\"files\":[");
        String[] base = {entry("os.img", 8, "os"), entry("systemos.img", 6, "systemos"), entry("app.img", 4, "app"),
                entry("kernel.kc", 5, "kernel"), entry("data.seed", 7, "data-seed"), entry("trust/app.trustcache", 3, "trust-app")};
        for (int i = 0; i < base.length; i++) {
            b.append(i > 0 ? "," : "").append(base[i]);
        }
        for (String e : extraEntries) {
            b.append(",").append(e);
        }
        return b.append("]}").toString();
    }

    private void file(String path, int size) throws IOException {
        File f = new File(dir, path);
        f.getParentFile().mkdirs();
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.setLength(size);
        }
    }

    private void fullSet() throws IOException {
        file("os.img", 8);
        file("systemos.img", 6);
        file("app.img", 4);
        file("kernel.kc", 5);
        file("data.seed", 7);
        file("trust/app.trustcache", 3);
        Files.write(new File(dir, "manifest.json").toPath(), manifest().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void aCompleteSetPasses() throws IOException {
        fullSet();
        HostedImage.Check c = HostedImage.check(dir);
        assertTrue(c.problem, c.ok);
        assertEquals("", c.problem);
        assertEquals("iOS 27.0.1 (24A446) for iPhone18,2", c.name);
        assertEquals(6, c.files);
        assertEquals(33, c.bytes);
    }

    @Test
    public void noFolderNoSet() {
        HostedImage.Check c = HostedImage.check(new File(dir, "image"));
        assertFalse(c.ok);
        assertTrue(c.problem, c.problem.startsWith("No image set"));
    }

    @Test
    public void noManifestNoSet() throws IOException {
        file("os.img", 8);
        HostedImage.Check c = HostedImage.check(dir);
        assertFalse(c.ok);
        assertTrue(c.problem, c.problem.contains("manifest.json is missing"));
    }

    @Test
    public void aMissingFileIsNamedWithItsSize() throws IOException {
        fullSet();
        new File(dir, "os.img").delete();
        HostedImage.Check c = HostedImage.check(dir);
        assertFalse(c.ok);
        assertEquals(1, c.problems.size());
        assertTrue(c.problem, c.problem.startsWith("os.img is missing"));
    }

    @Test
    public void aCopyThatStoppedHalfwayHasTheWrongSize() throws IOException {
        fullSet();
        file("systemos.img", 3);
        HostedImage.Check c = HostedImage.check(dir);
        assertFalse(c.ok);
        assertTrue(c.problem, c.problem.contains("systemos.img is 3 bytes, the manifest says 6"));
    }

    @Test
    public void severalProblemsAreCounted() throws IOException {
        fullSet();
        new File(dir, "os.img").delete();
        new File(dir, "kernel.kc").delete();
        file("data.seed", 1);
        HostedImage.Check c = HostedImage.check(dir);
        assertEquals(3, c.problems.size());
        assertTrue(c.problem, c.problem.endsWith("(and 2 more)"));
    }

    @Test
    public void aFolderInsteadOfAFileIsMissing() throws IOException {
        fullSet();
        File f = new File(dir, "app.img");
        f.delete();
        f.mkdirs();
        HostedImage.Check c = HostedImage.check(dir);
        assertFalse(c.ok);
        assertTrue(c.problem, c.problem.startsWith("app.img is missing"));
    }

    @Test
    public void theRequiredRolesMustBeListed() throws IOException {
        // a manifest without the kernel: all its files are there, xnuhost still has nothing to boot
        String m = manifest().replace("\"role\":\"kernel\"", "\"role\":\"other\"");
        file("os.img", 8);
        file("systemos.img", 6);
        file("app.img", 4);
        file("kernel.kc", 5);
        file("data.seed", 7);
        file("trust/app.trustcache", 3);
        HostedImage.Check c = HostedImage.parse(dir, m);
        assertFalse(c.ok);
        assertTrue(c.problem, c.problem.contains("lists no kernel file"));
    }

    @Test
    public void unsafePathsInTheManifestAreRefusedNotFollowed() throws IOException {
        fullSet();
        for (String bad : new String[] {"../x", "/etc/passwd", "a/../b", "a//b", "", ".", "a\\\\b"}) {
            HostedImage.Check c = HostedImage.parse(dir, manifest(entry(bad, 1, "x")));
            assertFalse(bad, c.ok);
            assertTrue(bad + ": " + c.problem, c.problem.contains("bad path"));
        }
        assertTrue(HostedImage.safePath("overlay/userland/bin/oneios-seed"));
        assertFalse(HostedImage.safePath(null));
    }

    @Test
    public void aManifestThatIsNotOneIsRefused() {
        assertFalse(HostedImage.parse(dir, "not json").ok);
        assertFalse(HostedImage.parse(dir, "[]").ok);
        assertFalse(HostedImage.parse(dir, "{\"format\":2,\"files\":[]}").ok);
        assertTrue(HostedImage.parse(dir, "{\"format\":1}").problem.contains("lists no files"));
        assertTrue(HostedImage.parse(dir, "{\"format\":1,\"files\":[3]}").problem.contains("not a file"));
    }

    @Test
    public void sizesPastFourGigabytesAreRead() throws IOException {
        // os.img of the real set is 10,359,930,880 bytes: a double holds it exactly
        HostedImage.Check c = HostedImage.parse(dir, manifest().replace("\"path\":\"os.img\",\"size\":8", "\"path\":\"os.img\",\"size\":10359930880"));
        assertEquals(10359930880L + 25, c.bytes);
        assertTrue(c.problem, c.problem.contains("os.img is missing (10.4 GB)"));
    }

    @Test
    public void theRealManifestsFirstLinesDescribeTheSet() {
        HostedImage.Check c = HostedImage.parse(dir, "{\"format\":1,\"os\":\"iOS\",\"version\":\"27.0.1\",\"files\":[]}");
        assertEquals("iOS 27.0.1", c.name);
    }
}

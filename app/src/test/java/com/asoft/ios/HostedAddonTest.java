package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Random;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** HostedAddon: the pins, the list text, the state of the two files beside the kernel, and laying them. */
public class HostedAddonTest {
    private static final String H1 = "4735440ddfb804e51753761c537514a2f14fb2b8";
    private static final String H2 = "cc90871362f97bdbded0f94c2c5d22e638e17d70";
    private static final String N1 = "addons/NativeAdrenoMetal.bundle/NativeAdrenoMetal";
    private static final String N2 = "addons/NativeAdrenoMetal.bundle/libvulkan_freedreno.dylib";
    /** The bytes of D:\asoft-android\tmp-oneios-sync\metal\phone-ready\cand0\kernel.kc.gpuaddon.cdhashes, spelled out. */
    private static final String CAND0_LIST = H1 + " " + N1 + "\n" + H2 + " " + N2 + "\n";
    /** The shipped add-on c9436ae8: cand0 + sapd and its two hook libraries (the App Store). */
    private static final String SHIPPED_LIST = CAND0_LIST + "8381a31b9e0319c014abfb0e5a4105d9e67cf7af oneios/sapd/sapd-ios\n"
            + "716f33888167b2745fc577c77c34a1139623a64b oneios/sapd/lib/libhakios-mescal.dylib\n"
            + "ea0b7c63618650800d1f282fda2daa2cbff9f8ae oneios/sapd/lib/libhakios-store.dylib\n";

    private File dir, image, tmp;
    private byte[] bytes;
    private String sha;

    @Before
    public void dir() throws Exception {
        dir = Files.createTempDirectory("hostedaddon").toFile();
        image = new File(dir, "image");
        tmp = new File(dir, "addon-tmp");
        assertTrue(image.mkdirs());
        bytes = new byte[100_000];
        new Random(7).nextBytes(bytes);
        sha = hex(MessageDigest.getInstance("SHA-256").digest(bytes));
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

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x));
        }
        return s.toString();
    }

    private static String json(String body) {
        return "{\"format\": 1, \"gpu_addon\": " + body + "}";
    }

    private String entry(String size, String sha256, String cdhashes) {
        return "{\"file\": \"kernel.kc.gpuaddon\", \"size\": " + size + ", \"sha256\": \"" + sha256 + "\", \"cdhashes\": " + cdhashes + "}";
    }

    private static final String GOOD_HASHES = "[{\"cdhash\": \"" + H1 + "\", \"name\": \"" + N1 + "\"}, {\"cdhash\": \"" + H2
            + "\", \"name\": \"" + N2 + "\"}]";

    private HostedAddon.Pins pins() {
        HostedAddon.Pins p = HostedAddon.parse(json(entry(Integer.toString(bytes.length), sha, GOOD_HASHES)));
        assertNotNull(p);
        assertNull(p.problem);
        return p;
    }

    private HostedAddon.Source source() {
        return () -> new ByteArrayInputStream(bytes);
    }

    private void kernel() throws IOException {
        Files.write(new File(image, "kernel.kc").toPath(), new byte[] {1, 2, 3});
    }

    private File addon() {
        return new File(image, HostedAddon.ADDON);
    }

    private File list() {
        return new File(image, HostedAddon.LIST);
    }

    // -- parse

    @Test
    public void parseGivesThePinsOfAGoodEntry() {
        HostedAddon.Pins p = pins();
        assertEquals(bytes.length, p.size);
        assertEquals(sha, p.sha256);
        assertEquals(2, p.entries.size());
        assertEquals(H2, p.entries.get(1).cdhash);
        assertEquals(N2, p.entries.get(1).name);
    }

    @Test
    public void parseGivesNullWithoutAnEntryOrWithoutAReadableFile() {
        assertNull(HostedAddon.parse("{\"format\": 1, \"engine\": {}}"));
        assertNull(HostedAddon.parse(""));
        assertNull(HostedAddon.parse(null));
        assertNull(HostedAddon.parse("not json"));
    }

    private void malformed(String runtimeJson, String wordsIn) {
        HostedAddon.Pins p = HostedAddon.parse(runtimeJson);
        assertNotNull(p);
        assertNotNull("expected a problem", p.problem);
        assertTrue(p.problem, p.problem.contains(wordsIn));
    }

    @Test
    public void parseNamesEachKindOfMalformedEntry() {
        String s = "c9436ae8ab4dcc9c5f4df39738e4551a08da051a46422a7b0c09b39d7f5f4b51";
        malformed(json("[]"), "not an object");
        malformed(json(entry("0", s, GOOD_HASHES)), "size");
        malformed(json(entry("-5", s, GOOD_HASHES)), "size");
        malformed(json(entry("12.5", s, GOOD_HASHES)), "size");
        malformed(json(entry("\"12\"", s, GOOD_HASHES)), "size");
        malformed(json("{\"file\": \"kernel.kc.gpuaddon\", \"sha256\": \"" + s + "\", \"cdhashes\": " + GOOD_HASHES + "}"), "size");
        malformed(json(entry("12", s.substring(1), GOOD_HASHES)), "sha256");
        malformed(json(entry("12", s.toUpperCase(), GOOD_HASHES)), "sha256");
        malformed(json(entry("12", s.replace('9', 'g'), GOOD_HASHES)), "sha256");
        malformed(json(entry("12", s, "[]")), "no CDHash");
        malformed(json(entry("12", s, "\"x\"")), "no CDHash");
        malformed(json(entry("12", s, "[\"x\"]")), "not an object");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1.substring(1) + "\", \"name\": \"a\"}]")), "40");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1.toUpperCase() + "\", \"name\": \"a\"}]")), "40");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \"\"}]")), "empty");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\"}]")), "empty");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \" a\"}]")), "space");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \"a \"}]")), "space");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \"a\\nb\"}]")), "control");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \"a\\tb\"}]")), "control");
        malformed(json(entry("12", s, "[{\"cdhash\": \"" + H1 + "\", \"name\": \"a\\u0001b\"}]")), "control");
        malformed(json(entry("12", s, GOOD_HASHES).replace("kernel.kc.gpuaddon", "other")), "not kernel.kc.gpuaddon");
    }

    // -- listText

    @Test
    public void theListTextIsExactlyWhatTheCandidateShips() {
        assertEquals(CAND0_LIST, HostedAddon.listText(pins()));
    }

    @Test
    public void theRealRuntimeJsonCarriesThePinsOfTheShippedAddon() throws IOException {
        File f = null;
        for (String p : new String[] {"src/main/assets/hosted/runtime.json", "app/src/main/assets/hosted/runtime.json"}) {
            if (new File(p).isFile()) {
                f = new File(p);
            }
        }
        assertNotNull("runtime.json not found", f);
        HostedAddon.Pins p = HostedAddon.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        assertNotNull(p);
        assertNull(p.problem);
        assertEquals(13966168L, p.size);
        assertEquals("c9436ae8ab4dcc9c5f4df39738e4551a08da051a46422a7b0c09b39d7f5f4b51", p.sha256);
        assertEquals(SHIPPED_LIST, HostedAddon.listText(p));
    }

    // -- state

    @Test
    public void stateIsAbsentCurrentOrOther() throws Exception {
        HostedAddon.Pins p = pins();
        assertEquals(HostedAddon.State.ABSENT, HostedAddon.state(image, p));
        Files.write(addon().toPath(), bytes);
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
        Files.write(list().toPath(), CAND0_LIST.getBytes(StandardCharsets.UTF_8));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, p));
        // the list alone
        assertTrue(addon().delete());
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
    }

    @Test
    public void stateIsOtherForAnotherSizeAnotherHashOrAnotherList() throws Exception {
        HostedAddon.Pins p = pins();
        Files.write(list().toPath(), CAND0_LIST.getBytes(StandardCharsets.UTF_8));
        Files.write(addon().toPath(), Arrays.copyOf(bytes, bytes.length - 1));
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
        byte[] other = bytes.clone();
        other[5] ^= 1;
        Files.write(addon().toPath(), other);
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
        Files.write(addon().toPath(), bytes);
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, p));
        Files.write(list().toPath(), (CAND0_LIST + "\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
        Files.write(list().toPath(), CAND0_LIST.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, p));
    }

    // -- lay

    @Test
    public void nothingIsLaidWithoutAKernel() throws Exception {
        assertFalse(HostedAddon.lay(image, tmp, pins(), source()));
        assertFalse(addon().exists());
        assertFalse(list().exists());
        assertFalse(tmp.exists());
    }

    @Test
    public void nothingIsLaidWithoutASourceOrWithBadPins() throws Exception {
        kernel();
        assertFalse(HostedAddon.lay(image, tmp, pins(), null));
        assertFalse(HostedAddon.lay(image, tmp, null, source()));
        assertFalse(HostedAddon.lay(image, tmp, HostedAddon.Pins.problem("x"), source()));
        assertFalse(addon().exists());
        assertFalse(list().exists());
    }

    @Test
    public void bothFilesAreLaidWhenNeitherIsThere() throws Exception {
        kernel();
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        assertArrayEquals(bytes, Files.readAllBytes(addon().toPath()));
        assertArrayEquals(CAND0_LIST.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(list().toPath()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
        assertNoPartIn(image);
        assertEquals(0, tmp.list().length);
    }

    @Test
    public void theListIsThereBeforeTheAddOnAndNoTempFileIsLeftInTheImage() throws Exception {
        kernel();
        HostedAddon.Source breaking = () -> new InputStream() {
            int n;

            @Override
            public int read() throws IOException {
                return read(new byte[1], 0, 1);
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (n > 0) {
                    throw new IOException("the source breaks");
                }
                n++;
                return Math.min(len, 10);
            }
        };
        try {
            HostedAddon.lay(image, tmp, pins(), breaking);
            fail("expected an IOException");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("breaks"));
        }
        assertTrue(list().isFile());
        assertEquals(CAND0_LIST, new String(Files.readAllBytes(list().toPath()), StandardCharsets.UTF_8));
        assertFalse(addon().exists());
        assertNoPartIn(image);
        assertEquals(Arrays.asList("kernel.kc", HostedAddon.LIST), sorted(image.list()));
        assertEquals(0, tmp.list().length);
    }

    @Test
    public void aStaleAddOnIsReplaced() throws Exception {
        kernel();
        Files.write(addon().toPath(), new byte[] {9, 9, 9});
        Files.write(list().toPath(), "old\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, pins()));
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
        assertArrayEquals(bytes, Files.readAllBytes(addon().toPath()));
    }

    @Test
    public void aListAloneIsCompletedAndAnAddOnAloneGetsItsList() throws Exception {
        kernel();
        Files.write(list().toPath(), CAND0_LIST.getBytes(StandardCharsets.UTF_8));
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
        assertTrue(list().delete());
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
    }

    @Test
    public void otherBytesFromTheSourceAreRefusedAndLeaveNoAddOn() throws Exception {
        kernel();
        byte[] other = bytes.clone();
        other[0] ^= 1;
        Files.write(addon().toPath(), new byte[] {1});
        try {
            HostedAddon.lay(image, tmp, pins(), () -> new ByteArrayInputStream(other));
            fail("expected an IOException");
        } catch (IOException e) {
            String m = e.getMessage();
            assertTrue(m, m.contains(sha.substring(0, 8)));
            assertTrue(m, m.contains(hex(sha256(other)).substring(0, 8)));
        }
        assertFalse(addon().exists());
        assertNoPartIn(image);
        assertEquals(0, tmp.list().length);
    }

    @Test
    public void aShortOrALongSourceIsRefused() throws Exception {
        kernel();
        for (byte[] wrong : new byte[][] {Arrays.copyOf(bytes, bytes.length - 1), Arrays.copyOf(bytes, bytes.length + 5)}) {
            try {
                HostedAddon.lay(image, tmp, pins(), () -> new ByteArrayInputStream(wrong));
                fail("expected an IOException");
            } catch (IOException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("not the pinned one"));
            }
            assertFalse(addon().exists());
        }
    }

    @Test
    public void whenCurrentNothingIsDoneAndTheFilesAreUntouched() throws Exception {
        kernel();
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        assertTrue(addon().setLastModified(1_000_000_000L));
        assertTrue(list().setLastModified(2_000_000_000L));
        HostedAddon.Source never = () -> {
            throw new IOException("must not be opened");
        };
        assertFalse(HostedAddon.lay(image, tmp, pins(), never));
        assertEquals(1_000_000_000L, addon().lastModified());
        assertEquals(2_000_000_000L, list().lastModified());
    }

    // -- stampPart

    @Test
    public void stampPartTellsLengthAndTimeOfEachFileOrADashForAMissingOne() throws Exception {
        assertEquals(RootedRuntime.NO_ADDON, HostedAddon.stampPart(image));
        Files.write(addon().toPath(), new byte[7]);
        assertTrue(addon().setLastModified(5000));
        assertEquals("7:5000:-:-", HostedAddon.stampPart(image));
        Files.write(list().toPath(), new byte[3]);
        assertTrue(list().setLastModified(9000));
        assertEquals("7:5000:3:9000", HostedAddon.stampPart(image));
        assertTrue(addon().delete());
        assertEquals("-:-:3:9000", HostedAddon.stampPart(image));
    }

    private static byte[] sha256(byte[] b) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }

    private static java.util.List<String> sorted(String[] names) {
        String[] c = names.clone();
        Arrays.sort(c);
        return Arrays.asList(c);
    }

    private static void assertNoPartIn(File folder) {
        for (String n : folder.list()) {
            assertFalse(n, n.endsWith(".part") || n.endsWith(".tmp") || n.endsWith(".progress"));
        }
    }

    // -- where the bytes come from: the debug asset, the download

    private static final String URL = "https://example.invalid/releases/download/hosted27-gpu-addon-24A446-c9436ae8/hosted27-gpu-addon-24A446.bin";

    private String hostedJson(String url, String size, String sha256) {
        return "{\"format\": 1, \"gpuAddon\": {\"file\": \"kernel.kc.gpuaddon\", \"url\": \"" + url + "\", \"size\": " + size
                + ", \"sha256\": \"" + sha256 + "\"}}";
    }

    private static File find(String... names) {
        for (String n : names) {
            if (new File(n).isFile()) {
                return new File(n);
            }
        }
        return null;
    }

    private java.util.List<String> said = new java.util.ArrayList<>();

    private HostedAddon.Result obtain(HostedAddon.Source asset, HostedAddon.Source net) throws IOException {
        return HostedAddon.obtain(image, tmp, pins(), asset, net, said::add);
    }

    @Test
    public void downloadUrlIsTheEntryWhenItPinsTheSameFileAsRuntimeJson() throws Exception {
        assertEquals(URL, HostedAddon.downloadUrl(hostedJson(URL, Integer.toString(bytes.length), sha), pins()));
    }

    @Test
    public void downloadUrlRefusesAMissingEntryABadAddressAndAnotherFile() throws Exception {
        String[] bad = {
                "{\"format\": 1}",
                "not json",
                hostedJson("ftp://example.invalid/x", Integer.toString(bytes.length), sha),
                hostedJson("/sdcard/x", Integer.toString(bytes.length), sha),
                hostedJson(URL, Integer.toString(bytes.length + 1), sha),
                hostedJson(URL, Integer.toString(bytes.length), sha.replace(sha.charAt(0), sha.charAt(0) == 'a' ? 'b' : 'a')),
        };
        for (String b : bad) {
            try {
                HostedAddon.downloadUrl(b, pins());
                fail("expected an IOException for " + b);
            } catch (IOException e) {
                assertNotNull(e.getMessage());
            }
        }
    }

    @Test
    public void theRealHostedPinsNameTheDownloadOfTheRealRuntimePins() throws Exception {
        File rt = find("src/main/assets/hosted/runtime.json", "app/src/main/assets/hosted/runtime.json");
        File hp = find("../setup/hosted27.json", "setup/hosted27.json");
        assertNotNull(rt);
        assertNotNull(hp);
        HostedAddon.Pins p = HostedAddon.parse(new String(Files.readAllBytes(rt.toPath()), StandardCharsets.UTF_8));
        String url = HostedAddon.downloadUrl(new String(Files.readAllBytes(hp.toPath()), StandardCharsets.UTF_8), p);
        // the kits' scheme: the release tag is the file's name without its extension, a dash and the first eight digits of the SHA-256
        String name = url.substring(url.lastIndexOf('/') + 1);
        String tag = url.substring(0, url.lastIndexOf('/')).substring(url.substring(0, url.lastIndexOf('/')).lastIndexOf('/') + 1);
        assertEquals(name.substring(0, name.lastIndexOf('.')) + "-" + p.sha256.substring(0, 8), tag);
        assertTrue(url, url.startsWith("https://github.com/alpersamur3/asoft-ios-android/releases/download/"));
    }

    @Test
    public void aReleaseDownloadsTheAddOnWhenItIsWanted() throws Exception {
        kernel();
        assertEquals(HostedAddon.Result.LAID, obtain(null, source()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
        assertArrayEquals(bytes, Files.readAllBytes(addon().toPath()));
        assertEquals(HostedAddon.listText(pins()), new String(Files.readAllBytes(list().toPath()), StandardCharsets.UTF_8));
        assertEquals(0, tmp.list().length);
        assertNoPartIn(image);
        assertTrue(said.isEmpty());
    }

    @Test
    public void nothingIsFetchedWhenTheFilesAreAlreadyCurrent() throws Exception {
        kernel();
        assertTrue(HostedAddon.lay(image, tmp, pins(), source()));
        long when = addon().lastModified();
        HostedAddon.Source net = () -> {
            throw new AssertionError("the network must not be asked");
        };
        assertEquals(HostedAddon.Result.IN_PLACE, obtain(null, net));
        assertEquals(when, addon().lastModified());
    }

    @Test
    public void anotherVersionBesideTheKernelIsReplacedByTheDownload() throws Exception {
        kernel();
        byte[] older = new byte[5000];
        new Random(3).nextBytes(older);
        Files.write(addon().toPath(), older);
        Files.write(list().toPath(), "0000000000000000000000000000000000000000 old\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(HostedAddon.State.OTHER, HostedAddon.state(image, pins()));
        assertEquals(HostedAddon.Result.LAID, obtain(null, source()));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
        assertArrayEquals(bytes, Files.readAllBytes(addon().toPath()));
    }

    @Test
    public void aDownloadWithTheWrongSizeIsDeletedNeverLaidAndLeavesTheOlderAddOn() throws Exception {
        kernel();
        byte[] older = {9, 9, 9};
        Files.write(addon().toPath(), older);
        for (byte[] wrong : new byte[][] {Arrays.copyOf(bytes, bytes.length - 1), Arrays.copyOf(bytes, bytes.length + 5), new byte[0]}) {
            said.clear();
            assertEquals(HostedAddon.Result.UNAVAILABLE, obtain(null, () -> new ByteArrayInputStream(wrong)));
            assertEquals(1, said.size());
            assertTrue(said.get(0), said.get(0).contains("not the pinned one"));
            assertArrayEquals(older, Files.readAllBytes(addon().toPath()));
            assertFalse(list().exists());
            assertEquals(0, tmp.list().length);
            assertNoPartIn(image);
        }
    }

    @Test
    public void aDownloadWithTheWrongHashIsDeletedAndNeverLaid() throws Exception {
        kernel();
        byte[] other = bytes.clone();
        other[bytes.length / 2] ^= 1;
        assertEquals(HostedAddon.Result.UNAVAILABLE, obtain(null, () -> new ByteArrayInputStream(other)));
        assertTrue(said.get(0), said.get(0).contains(hex(sha256(other)).substring(0, 8)));
        assertFalse(addon().exists());
        assertFalse(list().exists());
        assertEquals(0, tmp.list().length);
    }

    @Test
    public void aDownloadThatFailsIsNotAnExceptionAndLaysNothing() throws Exception {
        kernel();
        assertEquals(HostedAddon.Result.UNAVAILABLE, obtain(null, () -> {
            throw new java.net.UnknownHostException("github.com");
        }));
        assertEquals(HostedAddon.Result.UNAVAILABLE, obtain(null, () -> new java.io.InputStream() {
            int n;

            @Override
            public int read() throws IOException {
                if (n++ > 1000) {
                    throw new java.net.SocketTimeoutException("slow");
                }
                return 1;
            }
        }));
        assertEquals(HostedAddon.Result.UNAVAILABLE, obtain(null, null));
        assertEquals(2, said.size());
        assertFalse(addon().exists());
        assertFalse(list().exists());
        assertEquals(0, tmp.list().length);
    }

    @Test
    public void aDebugBuildsAssetIsLaidAndTheNetworkIsNotAsked() throws Exception {
        kernel();
        HostedAddon.Source net = () -> {
            throw new AssertionError("the network must not be asked");
        };
        assertEquals(HostedAddon.Result.LAID, obtain(source(), net));
        assertEquals(HostedAddon.State.CURRENT, HostedAddon.state(image, pins()));
    }

    @Test
    public void aWrongAssetIsStillAnErrorAsInLay() throws Exception {
        kernel();
        byte[] other = bytes.clone();
        other[0] ^= 1;
        try {
            obtain(() -> new ByteArrayInputStream(other), source());
            fail("expected an IOException");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("not the pinned one"));
        }
        assertFalse(addon().exists());
    }

    @Test
    public void obtainDoesNothingWithoutAKernelOrWithBadPins() throws Exception {
        assertEquals(HostedAddon.Result.NOTHING, obtain(null, source()));
        kernel();
        assertEquals(HostedAddon.Result.NOTHING, HostedAddon.obtain(image, tmp, null, null, source(), said::add));
        HostedAddon.Pins bad = HostedAddon.parse(json("{\"file\": \"x\"}"));
        assertEquals(HostedAddon.Result.NOTHING, HostedAddon.obtain(image, tmp, bad, null, source(), said::add));
        assertFalse(addon().exists());
    }
}

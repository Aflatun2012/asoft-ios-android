package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * The manifest writer against the manifest OneiOS's own tool wrote for the reference set (a copy of it is a test
 * resource: it holds only hashes, no Apple bytes): the same facts must give the same bytes, and Python's json.dumps
 * is matched on the awkward cases.
 */
public class HostedManifestTest {
    private static final File PINS = new File("../setup/hosted27.json");
    private static final File REFERENCE = new File("src/test/resources/hosted27-reference-manifest.json");
    private static final String REFERENCE_SHA = "c52d3aedb70b240b6ff7a6205256e0f16de2da32c9f70197e899d17886fa5620";
    /** The phone's manifest of the set that has the awake keys patched out: the reference with only data.seed's hash changed. */
    private static final String PATCHED_SEED_SHA = "8e2042f6926b84fe79d80e87ffb188b8686b7fb8f64a2b914e5fdd8c46f32d2e";
    private static final String PATCHED_MANIFEST_SHA = "0b232093c4fc27f44fbeb7fb69cb8a102488555e8d22debeabf6e38a8fa32e3e";

    private static String sha(byte[] b) throws Exception {
        return HostedHashList.hex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    private static byte[] reference() throws IOException {
        return Files.readAllBytes(REFERENCE.toPath());
    }

    private static HostedManifest.Facts referenceFacts() throws IOException {
        return HostedManifestFacts.from(MiniJson.parse(new String(reference(), StandardCharsets.UTF_8)));
    }

    @Test
    public void theReferenceManifestComesOutByteForByte() throws Exception {
        assertEquals(REFERENCE_SHA, sha(reference()));
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        byte[] made = HostedManifest.build(plan, referenceFacts());
        assertEquals(new String(reference(), StandardCharsets.UTF_8), new String(made, StandardCharsets.UTF_8));
        assertArrayEquals(reference(), made);
        assertEquals(REFERENCE_SHA, sha(made));
    }

    @Test
    public void thePhonesManifestIsTheReferenceWithOneHashChanged() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        HostedManifest.Facts f = referenceFacts();
        HostedManifest.Facts phone = new HostedManifest.Facts(HostedManifestFacts.withSha(f.seed, PATCHED_SEED_SHA), f.seedInfo, f.kernel,
                f.kernelList, f.overlay, f.hookInfo);
        byte[] made = HostedManifest.build(plan, phone);
        assertEquals(PATCHED_MANIFEST_SHA, sha(made));
    }

    @Test
    public void aChangedSeedHashChangesOnlyItsOwnLine() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        HostedManifest.Facts f = referenceFacts();
        String other = "00" + f.seed.sha256.substring(2);
        HostedManifest.Facts m = new HostedManifest.Facts(HostedManifestFacts.withSha(f.seed, other), f.seedInfo, f.kernel, f.kernelList,
                f.overlay, f.hookInfo);
        String[] a = new String(HostedManifest.build(plan, referenceFacts()), StandardCharsets.UTF_8).split("\n");
        String[] b = new String(HostedManifest.build(plan, m), StandardCharsets.UTF_8).split("\n");
        assertEquals(a.length, b.length);
        List<Integer> differ = new ArrayList<>();
        for (int i = 0; i < a.length; i++) {
            if (!a[i].equals(b[i])) {
                differ.add(i);
            }
        }
        assertEquals(1, differ.size());
        assertTrue(b[differ.get(0)], b[differ.get(0)].contains(other));
        assertTrue(a[differ.get(0) - 1], a[differ.get(0) - 1].contains("\"size\": 1268551680"));
    }

    @Test
    public void aDifferentSeedReportShowsInTheSeedEntryOnly() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        HostedManifest.Facts f = referenceFacts();
        Map<String, Object> info = new LinkedHashMap<>(f.seedInfo);
        info.put("entries", 20863.0);
        String[] a = new String(HostedManifest.build(plan, f), StandardCharsets.UTF_8).split("\n");
        String[] b = new String(HostedManifest.build(plan, new HostedManifest.Facts(f.seed, info, f.kernel, f.kernelList, f.overlay,
                f.hookInfo)), StandardCharsets.UTF_8).split("\n");
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            if (!a[i].equals(b[i])) {
                n++;
                assertTrue(b[i], b[i].contains("\"entries\": 20863"));
            }
        }
        assertEquals(1, n);
    }

    @Test
    public void theFilesAreSortedByPathAndTheHashListsAreEntriesOfTheirOwn() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        Object doc = MiniJson.parse(new String(HostedManifest.build(plan, referenceFacts()), StandardCharsets.UTF_8));
        List<?> files = (List<?>) ((Map<?, ?>) doc).get("files");
        assertEquals(22, files.size());
        String last = "";
        int hashes = 0;
        for (Object o : files) {
            Map<?, ?> f = (Map<?, ?>) o;
            String path = MiniJson.str(f, "path");
            assertTrue(last + " before " + path, last.compareTo(path) < 0);
            last = path;
            if ("hashes".equals(f.get("role"))) {
                hashes++;
                assertEquals("oneios-hash-list-1", f.get("format"));
            }
        }
        assertEquals(4, hashes);
    }

    // -- the file's own acceptance --------------------------------------------------------------------------

    @Test
    public void hostedImageReadsTheManifestAndOnlyMissesTheFiles() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        File empty = Files.createTempDirectory("hostedmanifest").toFile();
        HostedImage.Check c = HostedImage.parse(empty, new String(HostedManifest.build(plan, referenceFacts()), StandardCharsets.UTF_8));
        assertEquals("iOS 27.0.1 (24A446) for iPhone18,2", c.name);
        assertEquals(22, c.files);
        for (String p : c.problems) {
            assertTrue(p, p.contains("is missing"));
        }
        // no role missing: only files are
        assertFalse(c.problem, c.problem.contains("lists no"));
        empty.delete();
    }

    @Test
    public void theBlocksXnuhostReadsAreThere() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        Map<?, ?> doc = (Map<?, ?>) MiniJson.parse(new String(HostedManifest.build(plan, referenceFacts()), StandardCharsets.UTF_8));
        assertEquals(1.0, doc.get("format"));
        assertEquals("oneios-image", doc.get("name"));
        assertEquals("24A446", doc.get("build"));
        Map<?, ?> data = (Map<?, ?>) doc.get("data");
        assertEquals("1B7DB2B7-5ECA-4FDA-98AF-55DF8632E355", data.get("volume_uuid"));
        assertEquals("Data", data.get("volume_name"));
        assertEquals(16.0, data.get("store_gib"));
        for (Object o : (List<?>) doc.get("files")) {
            Map<?, ?> f = (Map<?, ?>) o;
            if (f.containsKey("apfs")) {
                Map<?, ?> v = (Map<?, ?>) ((List<?>) ((Map<?, ?>) f.get("apfs")).get("volumes")).get(0);
                assertEquals(36, MiniJson.str(v, "uuid").length());
            }
        }
    }

    // -- problems -------------------------------------------------------------------------------------------

    private static HostedManifest.Facts withOverlay(HostedManifest.Facts f, List<HostedManifest.FileFact> overlay) {
        return new HostedManifest.Facts(f.seed, f.seedInfo, f.kernel, f.kernelList, overlay, f.hookInfo);
    }

    @Test
    public void theReferenceFactsHaveNoProblems() throws Exception {
        assertEquals(new ArrayList<String>(), HostedManifest.problems(HostedSetupPlan.load(PINS), referenceFacts()));
    }

    @Test
    public void tooManyFilesAndTooLongPathsAreRefused() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        HostedManifest.Facts f = referenceFacts();
        List<HostedManifest.FileFact> many = new ArrayList<>(f.overlay);
        for (int i = 0; i < 50; i++) {
            many.add(new HostedManifest.FileFact("overlay/extra/file" + i, 1, f.seed.sha256));
        }
        List<String> p = HostedManifest.problems(plan, withOverlay(f, many));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("xnuhost reads at most 64")));
        assertThrows(IOException.class, () -> HostedManifest.build(plan, withOverlay(f, many)));

        StringBuilder longName = new StringBuilder("overlay/");
        while (longName.length() < 96) {
            longName.append('x');
        }
        List<HostedManifest.FileFact> one = new ArrayList<>(f.overlay);
        one.add(new HostedManifest.FileFact(longName.toString(), 1, f.seed.sha256));
        p = HostedManifest.problems(plan, withOverlay(f, one));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("not a path xnuhost accepts")));
        // 95 characters are still fine
        one.set(one.size() - 1, new HostedManifest.FileFact(longName.substring(0, 95), 1, f.seed.sha256));
        assertEquals(new ArrayList<String>(), HostedManifest.problems(plan, withOverlay(f, one)));
    }

    @Test
    public void xnuhostsPathRule() {
        assertTrue(HostedManifest.pathOk("overlay/userland/bin/oneios-seed"));
        assertTrue(HostedManifest.pathOk("trust/os.root_hash"));
        assertFalse(HostedManifest.pathOk(""));
        assertFalse(HostedManifest.pathOk("/abs"));
        assertFalse(HostedManifest.pathOk("a//b"));
        assertFalse(HostedManifest.pathOk("a/.hidden"));
        assertFalse(HostedManifest.pathOk("../x"));
        assertFalse(HostedManifest.pathOk("a b"));
        assertFalse(HostedManifest.pathOk("device-iphone18,2.toml"));
    }

    @Test
    public void whatWasNotMeasuredOrIsNotATarOfVarIsRefused() throws Exception {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        HostedManifest.Facts f = referenceFacts();
        Map<String, Object> notTar = new LinkedHashMap<>(f.seedInfo);
        notTar.put("format", "apfs-raw");
        List<String> p = HostedManifest.problems(plan, new HostedManifest.Facts(f.seed, notTar, f.kernel, f.kernelList, f.overlay, f.hookInfo));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("seed.json is not a tar of /private/var")));
        p = HostedManifest.problems(plan, new HostedManifest.Facts(f.seed, f.seedInfo, null, f.kernelList, f.overlay, f.hookInfo));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("kernel.kc was not measured")));
        Map<String, Object> other = new LinkedHashMap<>(f.hookInfo);
        other.put("build", "24A447");
        p = HostedManifest.problems(plan, new HostedManifest.Facts(f.seed, f.seedInfo, f.kernel, f.kernelList, f.overlay, other));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("the hook ran for build 24A447")));
        p = HostedManifest.problems(plan, withOverlay(f, new ArrayList<>()));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("the overlay has no files")));
        p = HostedManifest.problems(plan, new HostedManifest.Facts(HostedManifestFacts.withSha(f.seed, "xyz"), f.seedInfo, f.kernel,
                f.kernelList, f.overlay, f.hookInfo));
        assertTrue(p.toString(), p.stream().anyMatch(s -> s.contains("data.seed has no size or no SHA-256")));
    }

    // -- Python's json.dumps ----------------------------------------------------------------------------------

    @Test
    public void dumpsWritesWhatPythonWritesOnTheAwkwardCases() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("a", new ArrayList<>());
        d.put("b", new LinkedHashMap<>());
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("d", MiniJson.JNULL);
        inner.put("e", true);
        inner.put("f", false);
        d.put("c", Arrays.asList(1.0, 2L, inner));
        d.put("g", "café 😀 \u007f \u0001 \" \\ / \n\r\t\b\f");
        d.put("h", 33104.0);
        d.put("i", Arrays.asList(new ArrayList<>()));
        Map<String, Object> j = new LinkedHashMap<>();
        j.put("k", new LinkedHashMap<>());
        d.put("j", j);
        d.put("l", Arrays.asList(new LinkedHashMap<>()));
        String want = "{\n  \"a\": [],\n  \"b\": {},\n  \"c\": [\n    1,\n    2,\n    {\n      \"d\": null,\n      \"e\": true,\n"
                + "      \"f\": false\n    }\n  ],\n"
                + "  \"g\": \"caf\\u00e9 \\ud83d\\ude00 \\u007f \\u0001 \\\" \\\\ / \\n\\r\\t\\b\\f\",\n"
                + "  \"h\": 33104,\n  \"i\": [\n    []\n  ],\n  \"j\": {\n    \"k\": {}\n  },\n  \"l\": [\n    {}\n  ]\n}";
        assertEquals(want, HostedManifest.dumps(d));
    }

    @Test
    public void bigWholeNumbersAreWrittenWithoutAFraction() {
        // MiniJson reads every number as a double: the IPSW's size and the seed's must not come out as 1.2708916186E10
        assertEquals("12708916186", HostedManifest.dumps(12708916186.0));
        assertEquals("1268551680", HostedManifest.dumps(1268551680L));
        assertEquals("-3", HostedManifest.dumps(-3.0));
    }
}

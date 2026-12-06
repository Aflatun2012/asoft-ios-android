package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class RootedRuntimeTest {
    private static final String H1 = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String H2 = "2222222222222222222222222222222222222222222222222222222222222222";

    @Test
    public void theMappingIsTheSpecifiedOne() {
        Map<String, String> m = new LinkedHashMap<>();
        for (RootedRuntime.Part p : RootedRuntime.PARTS) {
            m.put(p.source, p.name);
            assertEquals(p.source, p.library, !p.source.contains("/"));
        }
        Map<String, String> want = new LinkedHashMap<>();
        want.put("libxnuhost.so", "bin/xnuhost");
        want.put("liboneiosaudio.so", "bin/oneios-audio");
        want.put("liboneiosdisplay.so", "bin/oneios-display");
        want.put("liboneios-display.so", "bin/liboneios-display.so");
        want.put("liboneioscamera.so", "bin/oneios-camera");
        want.put("rooted-runtime/oneios-display.dex", "lib/oneios-display.dex");
        want.put("rooted-runtime/oneios-net.sh", "bin/oneios-net.sh");
        assertEquals(want, m);
    }

    @Test
    public void everyNameFitsTheListRulesAndNoneIsTheConfigFile() {
        Set<String> seen = new HashSet<>();
        for (RootedRuntime.Part p : RootedRuntime.PARTS) {
            assertTrue(p.name, seen.add(p.name));
            assertTrue(p.name, p.name.length() <= 200 && !p.name.contains(".."));
            for (String seg : p.name.split("/", -1)) {
                assertTrue(p.name, seg.matches("[A-Za-z0-9_][A-Za-z0-9._+-]*"));
            }
            assertFalse(p.name.equals("xnuhost.conf") || p.name.endsWith("/xnuhost.conf"));
        }
        assertTrue(seen.contains(RootedRuntime.ENGINE_NAME));
        assertFalse(seen.contains(RootedRuntime.JSON_NAME));
        assertTrue(RootedRuntime.PARTS.size() + 1 <= 256);
    }

    @Test
    public void onlyBinFilesAreExecutable() {
        assertTrue(RootedRuntime.executable("bin/xnuhost"));
        assertTrue(RootedRuntime.executable("bin/oneios-net.sh"));
        assertFalse(RootedRuntime.executable("lib/oneios-display.dex"));
        assertFalse(RootedRuntime.executable("runtime.json"));
        assertFalse(RootedRuntime.executable(null));
    }

    @Test
    public void missingPartsAreSaidInWords() {
        assertNull(RootedRuntime.missingText(null));
        assertNull(RootedRuntime.missingText(Collections.<String>emptyList()));
        String t = RootedRuntime.missingText(Arrays.asList("liboneioscamera.so", "rooted-runtime/oneios-net.sh"));
        assertTrue(t, t.contains("liboneioscamera.so, rooted-runtime/oneios-net.sh"));
        assertTrue(t, t.contains("cannot be made"));
    }

    @Test
    public void theVersionIsTheEngineCommitsHead() {
        String json = "{\"engine\": {\"source\": {\"commit\": \"bfdc036caa18657921ea2e37f65a63974194a163\"}}}";
        assertEquals("bfdc036caa18", RootedRuntime.version(json));
        assertNull(RootedRuntime.version(null));
        assertNull(RootedRuntime.version("not json"));
        assertNull(RootedRuntime.version("{\"engine\": {}}"));
        assertNull(RootedRuntime.version("{\"engine\": {\"source\": {\"commit\": \"xyz\"}}}"));
        assertNull(RootedRuntime.version("{\"engine\": {\"source\": {\"commit\": \"zzzzzzzzzzzzzz\"}}}"));
        assertEquals("abcdef1", RootedRuntime.version("{\"engine\": {\"source\": {\"commit\": \"ABCDEF1\"}}}"));
    }

    @Test
    public void runtimeJsonIsWhatRootedSetReads() throws Exception {
        RootedSet.Runtime r = RootedSet.runtime(RootedRuntime.json("bfdc036caa18"));
        assertEquals("bfdc036caa18", r.version);
        assertEquals(RootedSet.SESSION_ABI, r.sessionAbi);
        assertEquals("bin/xnuhost", r.xnuhost);
        assertEquals(Arrays.asList(1), r.imageFormats);
        // the image set the app makes (format 1) fits it
        RootedSet.Image i = RootedSet.image(
                "{\"format\": 1, \"version\": \"27.0.1\", \"build\": \"24A446\", \"device\": \"iPhone18,2\"}");
        assertNull(RootedSet.mismatch(r, i));
        assertFalse(RootedRuntime.json("x").contains("xnuhost.conf"));
    }

    @Test
    public void theListIsSortedWithTwoSpaces() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("runtime.json", H2);
        m.put("bin/xnuhost", H1);
        String text = RootedRuntime.listText(m);
        assertEquals(H1 + "  bin/xnuhost\n" + H2 + "  runtime.json\n", text);
        for (String line : text.split("\n")) {
            assertTrue(line, line.matches("[0-9a-f]{64}  [A-Za-z0-9_][A-Za-z0-9._+/-]*"));
        }
        assertEquals("", RootedRuntime.listText(Collections.<String, String>emptyMap()));
    }

    @Test
    public void theListHashIsTheHashOfItsText() {
        String text = RootedRuntime.listText(Collections.singletonMap("bin/xnuhost", H1));
        String sha = RootedRuntime.listSha(text);
        assertTrue(RootedLauncher.isHex64(sha));
        assertEquals(RootedRoot.sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)), sha);
        assertFalse(sha.equals(RootedRuntime.listSha(text + "\n")));
    }

    @Test
    public void theFolderIsRebuiltOnlyWhenWhatTheAppCarriesChanged() {
        assertFalse(RootedRuntime.changed("a\n", "a\n", true));
        assertTrue(RootedRuntime.changed("a\n", "b\n", true));
        assertTrue(RootedRuntime.changed("a\n", null, true));
        assertTrue(RootedRuntime.changed("a\n", "a\n", false));
    }

    @Test
    public void rootCopiesWhenTheStageHoldsAnotherList() {
        assertFalse(RootedRuntime.stageDiffers(H1, H1));
        assertTrue(RootedRuntime.stageDiffers(H2, H1));
        assertTrue(RootedRuntime.stageDiffers(null, H1));
        // nothing known of the app's list: nothing to compare
        assertFalse(RootedRuntime.stageDiffers(H1, null));
    }

    @Test
    public void theImageStampNamesTheGpuAddonOnlyWhenOneIsThere() {
        // a set without the add-on keeps the stamp it always had
        assertEquals("1234:99", RootedRuntime.imageStamp(1234, 99, RootedRuntime.NO_ADDON));
        assertEquals("1234:99", RootedRuntime.imageStamp(1234, 99, null));
        assertEquals("1234:99:7:5:3:4", RootedRuntime.imageStamp(1234, 99, "7:5:3:4"));
        // the add-on laid, replaced or taken away changes it, so root lists again
        assertTrue(RootedRuntime.listImage(true, true, "1234:99", RootedRuntime.imageStamp(1234, 99, "7:5:3:4")));
        assertTrue(RootedRuntime.listImage(true, true, "1234:99:7:5:3:4", RootedRuntime.imageStamp(1234, 99, "7:6:3:4")));
        assertFalse(RootedRuntime.listImage(true, true, "1234:99:7:5:3:4", RootedRuntime.imageStamp(1234, 99, "7:5:3:4")));
    }

    @Test
    public void theImageListRunsWhenThereAreNoListsOrTheImageChanged() {
        String now = RootedRuntime.imageStamp(1234, 99, RootedRuntime.NO_ADDON);
        assertEquals("1234:99", now);
        assertTrue(RootedRuntime.listImage(true, false, "", now));
        assertTrue(RootedRuntime.listImage(true, false, now, now));
        assertFalse(RootedRuntime.listImage(true, true, now, now));
        // lists present, a stamp kept earlier differs: the image was made again
        assertTrue(RootedRuntime.listImage(true, true, "1234:98", now));
        // lists present, no stamp ever kept: not forced
        assertFalse(RootedRuntime.listImage(true, true, "", now));
        assertFalse(RootedRuntime.listImage(true, true, null, now));
        // an old stage that does not say: not run
        assertFalse(RootedRuntime.listImage(false, false, "x", now));
    }
}

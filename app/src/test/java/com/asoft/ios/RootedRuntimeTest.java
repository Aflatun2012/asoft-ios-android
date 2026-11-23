package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The runtime package's manifest and the order of the verbs that stage it. No Apple file, no binary: made-up bytes. */
public class RootedRuntimeTest {
    static final String SHA_A = "a788e460e980c2f6daaf08239d4c0d1043009a81cc9846d33be129b3f56b45ca";
    static final String SHA_B = "adb41327520ea8b350e8aaf9bde4f19eb8ae1118f1f45bcbcdd4a4803834faac";
    static final String SHA_C = "c4eb8412836d07e4dfe09a6e44f13d25356c6f9036101e4f1e1cab051a69a1fc";

    /** A manifest in the shape OneiOS's package tool writes (made-up hashes). */
    static String manifest(String extra, String files) {
        return "{\"format\": 1, \"name\": \"oneios-runtime\", \"version\": \"0.1.30-s25\", \"arch\": \"arm64\","
                + " \"session_abi\": 1, \"image_formats\": [1], \"xnuhost\": \"bin/xnuhost\","
                + " \"git\": {\"commit\": \"c2d281a\", \"dirty\": true}, \"min_oneos_fork\": \"0.4.74\", \"placeholder\": false,"
                + " \"kernel\": null," + extra + " \"files\": [" + files + "]}";
    }

    static String file(String path, long size, String sha, String mode) {
        return "{\"path\": \"" + path + "\", \"size\": " + size + ", \"sha256\": \"" + sha + "\", \"mode\": \"" + mode + "\"}";
    }

    static final String FILES = file("NOTICE", 547, SHA_A, "0644") + "," + file("xnuhost.conf", 569, SHA_B, "0644") + ","
            + file("bin/xnuhost", 12153448, SHA_C, "0755");

    private static RootedRuntime.Manifest ok() throws Exception {
        return RootedRuntime.parse(manifest("", FILES));
    }

    private static void refused(String text, String contains) {
        try {
            RootedRuntime.parse(text);
            fail("accepted: " + text);
        } catch (RootedRuntime.Problem p) {
            assertTrue(p.getMessage(), p.getMessage().contains(contains));
        }
    }

    @Test
    public void aPackageOfTheShapeOneiOSWritesIsRead() throws Exception {
        RootedRuntime.Manifest m = ok();
        assertEquals("0.1.30-s25", m.version);
        assertEquals(1, m.sessionAbi);
        assertEquals("bin/xnuhost", m.xnuhost);
        assertEquals(Arrays.asList(1), m.imageFormats);
        assertEquals("1", m.formats());
        assertFalse(m.placeholder);
        assertEquals(3, m.files.size());
        assertEquals(547 + 569 + 12153448L, m.bytes());
        assertEquals("0755", m.files.get(2).mode);
        // keys this app does not act on are ignored, not refused
        assertNull(RootedRuntime.contractProblem(m));
    }

    @Test
    public void severalImageFormatsAreKeptOnceEach() throws Exception {
        RootedRuntime.Manifest m = RootedRuntime.parse(manifest("", FILES).replace("[1]", "[1, 2, 2]"));
        assertEquals("1,2", m.formats());
    }

    @Test
    public void aWrongFormatOrNameIsRefused() {
        refused(manifest("", FILES).replace("\"format\": 1", "\"format\": 2"), "format 2");
        refused(manifest("", FILES).replace("\"format\": 1", "\"format\": 0"), "format 0");
        refused(manifest("", FILES).replace("oneios-runtime", "oneios-image"), "not a oneios-runtime");
        refused(manifest("", FILES).replace("arm64", "x86_64"), "not arm64");
        refused("[]", "not a JSON object");
        refused("not json", "not a JSON object");
    }

    @Test
    public void filesAreChecked() {
        refused(manifest("", file("../evil", 1, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")), "not a plain relative path");
        refused(manifest("", file("runtime.json", 1, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")), "lists itself");
        refused(manifest("", file("a", 1, SHA_A, "0644") + "," + file("a", 1, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")),
                "twice");
        refused(manifest("", file("a", 1, SHA_A, "0644") + "," + file("a/b", 1, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")),
                "both a file and a folder");
        refused(manifest("", file("a", 1, "xyz", "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")), "no sha256");
        refused(manifest("", file("a", 1, SHA_A, "0666") + "," + file("bin/xnuhost", 5, SHA_C, "0755")), "mode");
        refused(manifest("", file("a", -1, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0755")), "size");
        refused(manifest("", ""), "lists no files");
    }

    @Test
    public void xnuhostHasToBeOneOfTheFilesAndExecutable() {
        refused(manifest("", file("NOTICE", 5, SHA_A, "0644")), "not one of its files");
        refused(manifest("", file("NOTICE", 5, SHA_A, "0644") + "," + file("bin/xnuhost", 5, SHA_C, "0644")), "not mode 0755");
        refused(manifest("", FILES).replace("\"xnuhost\": \"bin/xnuhost\"", "\"xnuhost\": \"\""), "names no xnuhost");
    }

    @Test
    public void aPlaceholderOrAnotherAbiCannotStartASession() throws Exception {
        RootedRuntime.Manifest p = RootedRuntime.parse(manifest("", FILES).replace("\"placeholder\": false", "\"placeholder\": true"));
        assertTrue(RootedRuntime.contractProblem(p).contains("placeholder"));
        RootedRuntime.Manifest abi = RootedRuntime.parse(manifest("", FILES).replace("\"session_abi\": 1", "\"session_abi\": 2"));
        assertTrue(RootedRuntime.contractProblem(abi).contains("session ABI 2"));
    }

    private static RootedRuntime.Manifest withFork(String json) throws Exception {
        return RootedRuntime.parse(manifest("", FILES).replace("\"min_oneos_fork\": \"0.4.74\"", json));
    }

    @Test
    public void aRuntimeWithoutAMinimumForkHasNoContractProblemFromIt() throws Exception {
        RootedRuntime.Manifest none = withFork("\"min_oneos_fork\": null");
        assertNull(none.minOneosFork);
        assertNull(RootedRuntime.contractProblem(none));
        RootedRuntime.Manifest absent = RootedRuntime.parse(manifest("", FILES).replace(" \"min_oneos_fork\": \"0.4.74\",", ""));
        assertNull(absent.minOneosFork);
        assertNull(RootedRuntime.contractProblem(absent));
        assertEquals("0.4.74", ok().minOneosFork);
    }

    @Test
    public void aRuntimeNeedingANewerForkThanTheScriptsAreCannotStartASession() throws Exception {
        assertNull(RootedRuntime.contractProblem(withFork("\"min_oneos_fork\": \"0.4.74\"")));
        assertNull(RootedRuntime.contractProblem(withFork("\"min_oneos_fork\": \"" + RootedRuntime.ONEOS_FORK + "\"")));
        for (String need : new String[] {"0.4.87", "0.5.0"}) {
            String why = RootedRuntime.contractProblem(withFork("\"min_oneos_fork\": \"" + need + "\""));
            assertNotNull(need, why);
            assertTrue(why, why.contains(need) && why.contains(RootedRuntime.ONEOS_FORK) && why.contains("0.1.30-s25"));
        }
    }

    @Test
    public void aMinimumForkThatIsNotAPlainWordIsRefused() {
        refused(manifest("", FILES).replace("\"min_oneos_fork\": \"0.4.74\"", "\"min_oneos_fork\": 7"), "min_oneos_fork");
        refused(manifest("", FILES).replace("\"min_oneos_fork\": \"0.4.74\"", "\"min_oneos_fork\": \"a b\""), "min_oneos_fork 'a b'");
    }

    @Test
    public void versionsAreComparedNumberByNumber() {
        assertTrue(RootedRuntime.versionAtLeast("0.4.74", "0.4.74"));
        assertTrue(RootedRuntime.versionAtLeast("0.4.74-s25", "0.4.74"));
        assertTrue(RootedRuntime.versionAtLeast("0.5.0", "0.4.74"));
        assertTrue(RootedRuntime.versionAtLeast("0.4.100", "0.4.74"));
        assertFalse(RootedRuntime.versionAtLeast("0.4.73", "0.4.74"));
        assertFalse(RootedRuntime.versionAtLeast("0.4", "0.4.74"));
        assertFalse(RootedRuntime.versionAtLeast("dev", "0.4.74"));
        assertFalse(RootedRuntime.versionAtLeast("0.4.74", "dev"));
    }

    @Test
    public void theStagingGoesInOrderAndFinishCountsTheManifest() throws Exception {
        RootedRuntime.Manifest m = ok();
        List<String[]> scripts = new ArrayList<>();
        scripts.add(new String[] {"oneios_switch.sh", "40000", SHA_A});
        scripts.add(new String[] {"oneios_return.sh", "30000", SHA_B});
        List<RootedRuntime.Step> plan = RootedRuntime.plan(m, scripts);
        List<String> verbs = new ArrayList<>();
        for (RootedRuntime.Step s : plan) {
            verbs.add(s.verb.word);
        }
        assertEquals(Arrays.asList("begin", "script", "script", "receive", "receive", "receive", "receive", "finish"), verbs);
        assertEquals(Arrays.asList("runtime"), plan.get(0).args);
        assertEquals(Arrays.asList("oneios_switch.sh", "40000", SHA_A), plan.get(1).args);
        // the manifest itself goes first, with its own size and hash
        byte[] text = m.text.getBytes(StandardCharsets.UTF_8);
        assertEquals(Arrays.asList("runtime", "runtime.json", Integer.toString(text.length), RootedRoot.sha256(text), "0644"), plan.get(3).args);
        assertEquals(Arrays.asList("runtime", "bin/xnuhost", "12153448", SHA_C, "0755"), plan.get(6).args);
        // 3 files and the manifest
        assertEquals(Arrays.asList("runtime", "4", "0.1.30-s25", "1", "bin/xnuhost", "1", "0"), plan.get(7).args);
        for (RootedRuntime.Step s : plan) {
            assertTrue(s.verb + " " + s.args, RootedLauncher.problems(s.verb, s.args).isEmpty());
        }
        assertNotNull(plan.get(6).file);
        assertEquals("bin/xnuhost", plan.get(6).file.path);
    }

    @Test
    public void thePlanNeverTouchesTheImageSetOrTheData() throws Exception {
        for (RootedRuntime.Step s : RootedRuntime.plan(ok(), new ArrayList<String[]>())) {
            if (!s.args.isEmpty() && (s.verb == RootedLauncher.Verb.BEGIN || s.verb == RootedLauncher.Verb.RECEIVE
                    || s.verb == RootedLauncher.Verb.FINISH)) {
                assertEquals(s.verb.word, "runtime", s.args.get(0));
            }
            assertFalse(s.verb.word, s.verb == RootedLauncher.Verb.SWITCH || s.verb == RootedLauncher.Verb.RETURN);
        }
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** What the screen and the home line make of one status, the app's script hashes and the preflight's answer. */
public class RootedCheckTest {
    static final String H1 = "1111111111111111111111111111111111111111111111111111111111111111";
    static final String H2 = "2222222222222222222222222222222222222222222222222222222222222222";
    static final String H3 = "3333333333333333333333333333333333333333333333333333333333333333";
    static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    static final String RUNTIME = "{ \"format\": 1, \"name\": \"oneios-runtime\", \"version\": \"0.1.0\","
            + " \"session_abi\": 1, \"image_formats\": [1], \"xnuhost\": \"bin/xnuhost\" }";
    static final String IMAGE = "{ \"format\": 1, \"name\": \"oneios-image\", \"version\": \"27.0.1\","
            + " \"build\": \"24A5\", \"device\": \"iPhone18,2\","
            + " \"files\": [ { \"path\": \"os.img\", \"size\": 9876543210, \"sha256\": \"" + HASH + "\" } ] }";

    /** This build's scripts, as {@code RootedJob} hands them over. */
    static Map<String, String> mine() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("asoft_session.sh", H1);
        m.put("asoft_return.sh", H2);
        m.put("boot.path", H3);
        return m;
    }

    /** A status of a set-up stage whose scripts are this build's; json = the text of the file, or "none"/"untrusted"/"toolarge". */
    static RootedStatus status(String stage, String session, String runtimeJson, String manifestJson) {
        List<String> results = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        results.add("stage " + stage);
        if (stage.equals("present")) {
            results.add("script asoft_session.sh " + H1);
            results.add("script asoft_return.sh " + H2);
            results.add("script boot.path " + H3);
            results.add("runtime present");
            results.add("image present");
            json(results, rows, "runtime.json", runtimeJson);
            json(results, rows, "manifest.json", manifestJson);
            results.add("session " + session);
        }
        return RootedStatus.parse(results, rows);
    }

    private static void json(List<String> results, List<String> rows, String file, String text) {
        if (text.equals("none") || text.equals("untrusted")) {
            results.add("json " + file + " " + text);
        } else if (text.equals("toolarge")) {
            results.add("json " + file + " toolarge 70000");
        } else if (text.equals("broken")) {
            results.add("json " + file + " 500");
            rows.add(file + " {}");
        } else {
            results.add("json " + file + " " + text.length());
            rows.add(file + " " + text);
        }
    }

    static RootedCheck good() {
        return RootedCheck.of(status("present", "none returned", RUNTIME, IMAGE), mine());
    }

    @Test
    public void noStageIsNotSetUpAndNotAProblemOfTheSet() {
        RootedCheck c = RootedCheck.of(status("none", null, null, null), mine());
        assertFalse(c.setUp());
        assertNull(c.setProblem);
        assertNull(c.runtime);
        assertNull(c.image);
        assertEquals(Arrays.asList("asoft_session.sh", "asoft_return.sh", "boot.path"), c.toPut);
        assertTrue("a start may go on: it makes the stage", c.mayStart());
        assertFalse(c.ready());
        assertEquals("Nothing is prepared for this mode on this phone yet.", c.notReady());
    }

    @Test
    public void aSetUpStageWithAGoodSetAwaitsItsPreflight() {
        RootedCheck c = good();
        assertTrue(c.setUp());
        assertTrue(c.toPut.isEmpty());
        assertNull(c.setProblem);
        assertEquals("0.1.0", c.runtime.version);
        assertEquals("bin/xnuhost", c.runtime.xnuhost);
        assertEquals("27.0.1", c.image.version);
        assertEquals(9876543210L, c.image.bytes);
        assertFalse(c.preflightAsked);
        assertFalse(c.preflightPassed);
        assertNull(c.preflightSays);
        assertTrue(c.mayStart());
        assertFalse(c.ready());
        assertEquals("Not checked yet.", c.notReady());
    }

    @Test
    public void aPassedPreflightMakesItReady() {
        RootedCheck c = good().withPreflight(true, "ignored");
        assertTrue(c.preflightAsked);
        assertTrue(c.preflightPassed);
        assertNull(c.preflightSays);
        assertTrue(c.ready());
        assertTrue(c.mayStart());
        assertNull(c.notReady());
    }

    @Test
    public void aRefusedPreflightIsTheReasonAndNotReady() {
        RootedCheck c = good().withPreflight(false, "battery too low and not charging");
        assertTrue(c.preflightAsked);
        assertFalse(c.preflightPassed);
        assertEquals("battery too low and not charging", c.preflightSays);
        assertFalse(c.ready());
        assertEquals("battery too low and not charging", c.notReady());
        assertNotNull(good().withPreflight(false, null).notReady());
        assertFalse(good().withPreflight(false, "").notReady().isEmpty());
    }

    @Test
    public void aScriptOfAnotherHashIsStillToPut() {
        Map<String, String> other = mine();
        other.put("asoft_return.sh", H3);
        RootedCheck c = RootedCheck.of(status("present", "none never", RUNTIME, IMAGE), other);
        assertEquals(Arrays.asList("asoft_return.sh"), c.toPut);
        assertFalse(c.setUp());
        assertFalse(c.ready());
        assertTrue(c.notReady(), c.notReady().contains("scripts"));
        // even when the preflight passed earlier
        assertFalse(c.withPreflight(true, null).ready());
    }

    @Test
    public void aSetChangedSinceRootListedItOwesSetUpAgain() {
        RootedCheck c = good().withPreflight(false, "image: kernel.kc changed since the image was installed");
        assertTrue(c.setUp());
        RootedCheck owed = c.withListOwed();
        assertFalse(owed.setUp());
        assertFalse(owed.ready());
        assertTrue(owed.toDo.contains(RootedCheck.LIST_THE_SET));
        assertEquals(owed.toDo, owed.withListOwed().toDo);
        assertFalse(RootedCheck.of(status("none", null, null, null), mine()).withListOwed().toDo.contains(RootedCheck.LIST_THE_SET));
    }

    @Test
    public void anOpenSessionIsNeitherReadyNorStartable() {
        RootedCheck c = RootedCheck.of(status("present", "open running", RUNTIME, IMAGE), mine()).withPreflight(true, null);
        assertTrue(c.status.sessionOpen);
        assertFalse(c.ready());
        assertFalse(c.mayStart());
        assertNotNull(c.notReady());
        assertTrue(c.notReady(), c.notReady().toLowerCase().contains("session"));
    }

    @Test
    public void everyStateOfTheJsonOfTheSetIsASentence() {
        for (String bad : new String[] {"none", "untrusted", "toolarge", "broken"}) {
            RootedCheck r = RootedCheck.of(status("present", "none never", bad, IMAGE), mine());
            assertNotNull(bad, r.setProblem);
            assertTrue(bad + ": " + r.setProblem, r.setProblem.contains("runtime"));
            assertNull(r.runtime);
            assertEquals("the image is still read", "27.0.1", r.image.version);
            assertFalse(r.mayStart());
            assertFalse(r.withPreflight(true, null).ready());
            RootedCheck m = RootedCheck.of(status("present", "none never", RUNTIME, bad), mine());
            assertNotNull(bad, m.setProblem);
            assertTrue(bad + ": " + m.setProblem, m.setProblem.contains("manifest.json") || m.setProblem.contains("image"));
            assertNull(m.image);
            assertFalse(m.mayStart());
        }
    }

    @Test
    public void aFileTheSetCannotUseIsTheProblem() {
        RootedCheck c = RootedCheck.of(status("present", "none never", "{\"version\": \"1\"}", IMAGE), mine());
        assertNotNull(c.setProblem);
        assertTrue(c.setProblem, c.setProblem.startsWith("runtime.json"));
        RootedCheck n = RootedCheck.of(status("present", "none never", "[1, 2]", IMAGE), mine());
        assertNotNull(n.setProblem);
        RootedCheck i = RootedCheck.of(status("present", "none never", RUNTIME, "{\"format\": 1}"), mine());
        assertNotNull(i.setProblem);
        assertTrue(i.setProblem, i.setProblem.startsWith("manifest.json"));
    }

    @Test
    public void aRuntimeThatDoesNotFitTheImageIsAProblem() {
        String abi2 = RUNTIME.replace("\"session_abi\": 1", "\"session_abi\": 2");
        RootedCheck a = RootedCheck.of(status("present", "none never", abi2, IMAGE), mine());
        assertEquals(RootedSet.mismatch(a.runtime, a.image), a.setProblem);
        assertNotNull(a.setProblem);
        assertEquals("both are still read", "0.1.0", a.runtime.version);
        String f2 = IMAGE.replace("\"format\": 1", "\"format\": 2");
        RootedCheck b = RootedCheck.of(status("present", "none never", RUNTIME, f2), mine());
        assertEquals(RootedSet.mismatch(b.runtime, b.image), b.setProblem);
        assertNotNull(b.setProblem);
        assertFalse(b.mayStart());
    }

    @Test
    public void theReasonsComeInTheDocumentedOrder() {
        // not set up beats everything
        RootedCheck none = RootedCheck.of(status("none", null, null, null), mine()).withPreflight(false, "refused");
        assertEquals("Nothing is prepared for this mode on this phone yet.", none.notReady());
        // scripts to put beat a problem of the set
        Map<String, String> other = mine();
        other.put("asoft_session.sh", H3);
        RootedCheck scripts = RootedCheck.of(status("present", "none never", "none", IMAGE), other).withPreflight(false, "refused");
        assertTrue(scripts.notReady(), scripts.notReady().contains("scripts"));
        // a problem of the set beats the preflight's refusal
        RootedCheck set = RootedCheck.of(status("present", "none never", "none", IMAGE), mine()).withPreflight(false, "refused");
        assertEquals(set.setProblem, set.notReady());
        // then the refusal, then "not checked yet"
        assertEquals("refused", good().withPreflight(false, "refused").notReady());
        assertEquals("Not checked yet.", good().notReady());
    }

    @Test
    public void theImageSetIsTheAppsOwnAndNothingNamesTheOldPlace() {
        RootedCheck c = RootedCheck.of(status("present", "none never", RUNTIME, "none"), mine());
        assertEquals(RootedCheck.IMAGE_NOT_READY, c.setProblem);
        assertFalse(c.setProblem.contains("/data/local/tmp"));
        RootedCheck r = RootedCheck.of(status("present", "none never", "none", IMAGE), mine());
        assertTrue(r.setProblem, r.setProblem.contains("Set up"));
        assertFalse(r.setProblem.contains("/data/local/tmp"));
    }

    private static RootedStatus withRows(String... more) {
        List<String> results = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        results.add("stage present");
        results.add("script asoft_session.sh " + H1);
        results.add("script asoft_return.sh " + H2);
        results.add("script boot.path " + H3);
        results.add("runtime present");
        results.add("image present");
        json(results, rows, "runtime.json", RUNTIME);
        json(results, rows, "manifest.json", IMAGE);
        results.add("session none returned");
        results.addAll(Arrays.asList(more));
        return RootedStatus.parse(results, rows);
    }

    @Test
    public void whatRootStillOwesKeepsTheSetUpButtonAndSaysWhy() {
        String app = H1;
        RootedCheck ok = RootedCheck.of(withRows("runtime-list " + app, "image-lists present", "store given"), mine(), app);
        assertTrue(ok.toDo.isEmpty());
        assertTrue(ok.setUp());
        // an old stage that says none of the new rows is not owed anything (the runtime list is compared only when asked)
        assertTrue(RootedCheck.of(withRows(), mine(), null).setUp());
        RootedCheck owed = RootedCheck.of(withRows("runtime-list " + H2, "image-lists none", "store owed"), mine(), app);
        assertEquals(Arrays.asList("copy this app's runtime", "list the image set", "give the Data store back"), owed.toDo);
        assertFalse(owed.setUp());
        assertEquals("Root still has to copy this app's runtime and list the image set and give the Data store back (Set up does it).",
                owed.notReady());
        assertEquals(Arrays.asList("copy this app's runtime"),
                RootedCheck.of(withRows("runtime-list none"), mine(), app).toDo);
    }

    @Test
    public void aBuildThatCannotMakeTheRuntimeIsNotReady() {
        RootedCheck c = RootedCheck.of(withRows("runtime-list " + H1), mine(), H1).withPreflight(true, null)
                .withBuildProblem("This build lacks parts.");
        assertFalse(c.setUp());
        assertFalse(c.ready());
        assertFalse(c.mayStart());
        assertEquals("This build lacks parts.", c.notReady());
    }
}

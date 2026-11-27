package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class RootedStatusTest {
    private static final String H1 = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String H2 = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String H3 = "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd";

    private static List<String> l(String... a) {
        return new ArrayList<>(Arrays.asList(a));
    }

    private static RootedStatus parse(List<String> results, List<String> rows) {
        return RootedStatus.parse(results, rows);
    }

    private static List<String> fullResults() {
        return l("stage present",
                "script asoft_session.sh " + H1,
                "script asoft_return.sh " + H2,
                "script boot.path none",
                "tools busybox /data/adb/ksu/bin/busybox resetprop none",
                "device SM-S938B pa3q SM8750",
                "runtime present",
                "image present",
                "json runtime.json 13",
                "json manifest.json 7",
                "session none returned",
                "outcome inplace 1700000000 0123-abcd");
    }

    @Test
    public void stageNone() {
        RootedStatus s = parse(l("stage none"), l());
        assertTrue(s.answered);
        assertFalse(s.stagePresent);
        assertTrue(s.scripts.isEmpty());
        assertNull(s.busybox);
        assertNull(s.resetprop);
        assertNull(s.model);
        assertFalse(s.runtimePresent);
        assertFalse(s.imagePresent);
        assertEquals("missing", s.runtimeJson.state);
        assertEquals("missing", s.manifestJson.state);
        assertEquals(-1, s.runtimeJson.bytes);
        assertNull(s.runtimeJson.text);
        assertFalse(s.sessionOpen);
        assertNull(s.sessionState);
        assertNull(s.lastReturn);
        assertEquals(0, s.lastReturnAt);
        assertNull(s.lastReturnDetail);
    }

    @Test
    public void nothingAnswered() {
        RootedStatus s = parse(l(), l());
        assertFalse(s.answered);
        assertFalse(s.stagePresent);
        RootedStatus n = parse(null, null);
        assertFalse(n.answered);
        assertNotNull(n.runtimeJson);
        assertNotNull(n.manifestJson);
        assertNotNull(n.scripts);
    }

    @Test
    public void fullAnswerInTheOrderOfTheSpecification() {
        RootedStatus s = parse(fullResults(),
                l("runtime.json {\"a\":1,\"b\":", "runtime.json 2}", "manifest.json {\"c\":3}"));
        assertTrue(s.answered);
        assertTrue(s.stagePresent);
        assertEquals(2, s.scripts.size());
        assertEquals(H1, s.scripts.get("asoft_session.sh"));
        assertEquals(H2, s.scripts.get("asoft_return.sh"));
        assertFalse(s.scripts.containsKey("boot.path"));
        assertEquals("/data/adb/ksu/bin/busybox", s.busybox);
        assertNull(s.resetprop);
        assertEquals("SM-S938B", s.model);
        assertEquals("pa3q", s.device);
        assertEquals("SM8750", s.soc);
        assertTrue(s.runtimePresent);
        assertTrue(s.imagePresent);
        assertEquals("ok", s.runtimeJson.state);
        assertEquals(13, s.runtimeJson.bytes);
        assertEquals("{\"a\":1,\"b\":2}", s.runtimeJson.text);
        assertEquals("ok", s.manifestJson.state);
        assertEquals("{\"c\":3}", s.manifestJson.text);
        assertFalse(s.sessionOpen);
        assertEquals("returned", s.sessionState);
        assertEquals("inplace", s.lastReturn);
        assertEquals(1700000000L, s.lastReturnAt);
        assertEquals("0123-abcd", s.lastReturnDetail);
    }

    @Test
    public void jsonChunksJoinWithNothingBetween() {
        RootedStatus s = parse(l("stage present", "json runtime.json 8", "json manifest.json 3"),
                l("runtime.json abcd", "manifest.json x y", "runtime.json efgh"));
        assertEquals("ok", s.runtimeJson.state);
        assertEquals("abcdefgh", s.runtimeJson.text);
        assertEquals("ok", s.manifestJson.state);
        assertEquals("x y", s.manifestJson.text);
    }

    @Test
    public void rowsInAnotherOrder() {
        List<String> r = fullResults();
        Collections.reverse(r);
        RootedStatus s = parse(r, l("manifest.json 1234567", "runtime.json abcdefg", "runtime.json hijklm"));
        assertTrue(s.answered);
        assertTrue(s.stagePresent);
        assertEquals(H1, s.scripts.get("asoft_session.sh"));
        assertEquals("pa3q", s.device);
        assertEquals("ok", s.runtimeJson.state);
        assertEquals("ok", s.manifestJson.state);
        assertEquals("inplace", s.lastReturn);
    }

    @Test
    public void chunksKeepLeadingAndTrailingSpaces() {
        RootedStatus s = parse(l("stage present", "json runtime.json 9", "json manifest.json 3"),
                l("runtime.json  {  ", "runtime.json   ", "runtime.json }  ", "manifest.json    "));
        assertEquals("ok", s.runtimeJson.state);
        assertEquals(" {" + "    " + "}  ", s.runtimeJson.text);
        assertEquals("ok", s.manifestJson.state);
        assertEquals("   ", s.manifestJson.text);
    }

    @Test
    public void aChunkThatIsOnlySpaces() {
        RootedStatus s = parse(l("json runtime.json 3"), l("runtime.json    "));
        assertEquals("ok", s.runtimeJson.state);
        assertEquals("   ", s.runtimeJson.text);
    }

    @Test
    public void aChunkRowWithoutItsSpaceIsIgnored() {
        RootedStatus s = parse(l("json runtime.json 0"), l("runtime.json", "runtime.jsonx abc"));
        assertEquals("ok", s.runtimeJson.state);
        assertEquals("", s.runtimeJson.text);
    }

    @Test
    public void byteMismatchIsBroken() {
        RootedStatus s = parse(l("json runtime.json 5", "json manifest.json 2"), l("runtime.json abcd", "manifest.json abc"));
        assertEquals("broken", s.runtimeJson.state);
        assertEquals(5, s.runtimeJson.bytes);
        assertNull(s.runtimeJson.text);
        assertEquals("broken", s.manifestJson.state);
        RootedStatus none = parse(l("json runtime.json 4"), l());
        assertEquals("broken", none.runtimeJson.state);
    }

    @Test
    public void toolargeUntrustedNone() {
        RootedStatus s = parse(l("json runtime.json toolarge 70000", "json manifest.json untrusted"),
                l("runtime.json ignored", "manifest.json ignored"));
        assertEquals("toolarge", s.runtimeJson.state);
        assertEquals(70000, s.runtimeJson.bytes);
        assertNull(s.runtimeJson.text);
        assertEquals("untrusted", s.manifestJson.state);
        assertEquals(-1, s.manifestJson.bytes);
        assertNull(s.manifestJson.text);
        RootedStatus n = parse(l("json runtime.json none", "json manifest.json none"), l());
        assertEquals("none", n.runtimeJson.state);
        assertEquals("none", n.manifestJson.state);
        assertEquals(-1, n.runtimeJson.bytes);
    }

    @Test
    public void jsonWithoutARowIsMissing() {
        RootedStatus s = parse(l("stage present", "json runtime.json 2"), l("runtime.json {}"));
        assertEquals("ok", s.runtimeJson.state);
        assertEquals("missing", s.manifestJson.state);
        RootedStatus c = parse(l("stage present"), l("runtime.json {}"));
        assertEquals("missing", c.runtimeJson.state);
    }

    @Test
    public void sessionRows() {
        RootedStatus a = parse(l("stage present", "session open running"), l());
        assertTrue(a.sessionOpen);
        assertEquals("running", a.sessionState);
        RootedStatus b = parse(l("session open unknown"), l());
        assertTrue(b.sessionOpen);
        assertEquals("unknown", b.sessionState);
        RootedStatus c = parse(l("session none never"), l());
        assertFalse(c.sessionOpen);
        assertEquals("never", c.sessionState);
        RootedStatus d = parse(l("session none failed"), l());
        assertFalse(d.sessionOpen);
        assertEquals("failed", d.sessionState);
        for (String w : new String[] {"starting", "returning", "returned"}) {
            assertEquals(w, parse(l("session open " + w), l()).sessionState);
        }
    }

    @Test
    public void malformedSessionRows() {
        String[] bad = {"session", "session maybe running", "session maybe", "session  open running",
                "session open running ", "session OPEN running"};
        for (String b : bad) {
            RootedStatus s = parse(l(b), l());
            assertFalse(b, s.sessionOpen);
            assertNull(b, s.sessionState);
        }
    }

    @Test
    public void sessionRowsFailSafe() {
        String[] openUnknown = {"session open rebooting", "session open", "session open bogus", "session open RUNNING"};
        for (String b : openUnknown) {
            RootedStatus s = parse(l(b), l());
            assertTrue(b, s.sessionOpen);
            assertEquals(b, "unknown", s.sessionState);
        }
        RootedStatus weird = parse(l("session none weird"), l());
        assertFalse(weird.sessionOpen);
        assertNull(weird.sessionState);
        RootedStatus bare = parse(l("session none"), l());
        assertFalse(bare.sessionOpen);
        assertNull(bare.sessionState);
        RootedStatus never = parse(l("session open never"), l());
        assertTrue(never.sessionOpen);
        assertEquals("never", never.sessionState);
        RootedStatus extra = parse(l("session open running extra"), l());
        assertTrue(extra.sessionOpen);
        assertEquals("running", extra.sessionState);
    }

    @Test
    public void outcomeRows() {
        RootedStatus a = parse(l("outcome failsafe 2 y z  w"), l());
        assertEquals("failsafe", a.lastReturn);
        assertEquals(2, a.lastReturnAt);
        assertEquals("y z  w", a.lastReturnDetail);
        RootedStatus b = parse(l("outcome reboot 3 asked"), l());
        assertEquals("reboot", b.lastReturn);
        assertEquals("asked", b.lastReturnDetail);
        RootedStatus c = parse(l("outcome inplace 1"), l());
        assertEquals("inplace", c.lastReturn);
        assertEquals(1, c.lastReturnAt);
        assertNull(c.lastReturnDetail);
        RootedStatus d = parse(l("outcome inplace 1 "), l());
        assertEquals("inplace", d.lastReturn);
        assertNull(d.lastReturnDetail);
        RootedStatus e = parse(l("outcome none"), l());
        assertNull(e.lastReturn);
        assertEquals(0, e.lastReturnAt);
        RootedStatus f = parse(l("outcome inplace 5 x", "outcome none"), l());
        assertNull(f.lastReturn);
    }

    @Test
    public void causeRows() {
        RootedStatus a = parse(l("outcome inplace 9 boot-id", "cause keys 8 booted"), l());
        assertEquals("keys", a.lastCause.word);
        assertEquals(8, a.lastCause.at);
        assertTrue(a.lastCause.booted);
        assertNull(a.lastCause.detail);
        assertEquals("inplace", a.lastReturn);
        RootedStatus b = parse(l("cause noready 8 notbooted 600"), l());
        assertEquals("noready", b.lastCause.word);
        assertFalse(b.lastCause.booted);
        assertEquals("600", b.lastCause.detail);
        assertEquals("a test  asked", parse(l("cause asked 8 booted a test  asked"), l()).lastCause.detail);
        // no row (an older script), "none", and lines of another form: nothing is said
        assertNull(parse(l("outcome inplace 9 boot-id"), l()).lastCause);
        assertNull(parse(l("cause none"), l()).lastCause);
        for (String bad : new String[] {"cause", "cause garbage", "cause keys", "cause keys 8", "cause keys 8 maybe", "cause  keys 8 booted",
                "cause KEYS 8 booted", "cause inplace 8 booted"}) {
            assertNull(bad, parse(l(bad), l()).lastCause);
        }
        // a later well-formed row replaces an earlier one; a malformed one does not; "none" does
        assertEquals("guest", parse(l("cause keys 8 booted", "cause guest 9 booted"), l()).lastCause.word);
        assertEquals("keys", parse(l("cause keys 8 booted", "cause garbage"), l()).lastCause.word);
        assertNull(parse(l("cause keys 8 booted", "cause none"), l()).lastCause);
    }

    @Test
    public void malformedOutcomeRows() {
        String[] bad = {"outcome", "outcome garbage", "outcome garbage 1 x", "outcome inplace", "outcome inplace x y",
                "outcome inplace -1 y", "outcome inplace 1234567890123456789 y", "outcome  inplace 1 y",
                "outcome INPLACE 1 y", "outcome inplace1 1 y"};
        for (String b : bad) {
            RootedStatus s = parse(l(b), l());
            assertNull(b, s.lastReturn);
            assertEquals(b, 0, s.lastReturnAt);
            assertNull(b, s.lastReturnDetail);
        }
        RootedStatus keep = parse(l("outcome reboot 3 asked", "outcome garbage"), l());
        assertEquals("reboot", keep.lastReturn);
    }

    @Test
    public void toolsAndDeviceRows() {
        RootedStatus a = parse(l("tools busybox /b resetprop /r"), l());
        assertEquals("/b", a.busybox);
        assertEquals("/r", a.resetprop);
        RootedStatus b = parse(l("tools busybox none resetprop none", "device unknown unknown unknown"), l());
        assertNull(b.busybox);
        assertNull(b.resetprop);
        assertNull(b.model);
        assertNull(b.device);
        assertNull(b.soc);
        RootedStatus c = parse(l("device SM-S928B unknown SM8650"), l());
        assertEquals("SM-S928B", c.model);
        assertNull(c.device);
        assertEquals("SM8650", c.soc);
    }

    @Test
    public void malformedKnownRowsLeaveFieldsUnsaid() {
        String[] bad = {"stage", "stage maybe", "stage present extra", "stage  present", "stage present ",
                "tools", "tools busybox /b", "tools busybox /b resetprop", "tools resetprop /r busybox /b",
                "tools busybox /b resetprop /r extra",
                "device", "device a b", "device a b c d", "runtime", "runtime maybe", "image", "image yes",
                "script", "script a", "script a b c", "json", "json runtime.json", "json other.json 5",
                "json runtime.json toolarge", "json runtime.json toolarge x", "json runtime.json x",
                "json runtime.json 1234567890123456789", "json runtime.json -5", "json runtime.json untrusted extra",
                "", " "};
        for (String b : bad) {
            RootedStatus s = parse(l(b), l());
            assertFalse(b, s.answered);
            assertFalse(b, s.stagePresent);
            assertNull(b, s.busybox);
            assertNull(b, s.resetprop);
            assertNull(b, s.model);
            assertFalse(b, s.runtimePresent);
            assertFalse(b, s.imagePresent);
            assertTrue(b, s.scripts.isEmpty());
            assertEquals(b, "missing", s.runtimeJson.state);
        }
    }

    @Test
    public void scriptRowsKeepOnlyRealHashes() {
        RootedStatus s = parse(l("script asoft_session.sh " + H3.toUpperCase(),
                "script asoft_return.sh " + H1.substring(1),
                "script boot.path " + H1 + "0",
                "script x none",
                "script y " + H3), l());
        assertEquals(1, s.scripts.size());
        assertEquals(H3, s.scripts.get("y"));
        RootedStatus later = parse(l("script a " + H1, "script a none", "script b " + H2, "script b " + H3), l());
        assertFalse(later.scripts.containsKey("a"));
        assertEquals(H3, later.scripts.get("b"));
    }

    @Test
    public void unknownRowsAndWordsAreIgnored() {
        List<String> r = fullResults();
        r.add(1, "ready yes");
        r.add("future thing 1 2 3");
        r.add("stage present");
        r.add("json zzz.json 5");
        RootedStatus s = parse(r, l("zzz.json hello", "unknown row", "", "|"));
        assertTrue(s.answered);
        assertEquals(H1, s.scripts.get("asoft_session.sh"));
        assertEquals("pa3q", s.device);
    }

    @Test
    public void neverThrowsOnOddInput() {
        List<String> r = new ArrayList<>();
        r.add(null);
        r.add("");
        r.add("   ");
        r.add("json");
        r.add("outcome ");
        r.add("outcome  ");
        r.add("\u0000\n");
        List<String> rows = new ArrayList<>();
        rows.add(null);
        rows.add("");
        RootedStatus s = parse(r, rows);
        assertFalse(s.answered);
        assertNotNull(s.runtimeJson);
    }

    @Test
    public void scriptsToPut() {
        RootedStatus s = parse(l("stage present", "script asoft_session.sh " + H1, "script asoft_return.sh " + H2,
                "script boot.path none"), l());
        Map<String, String> mine = new LinkedHashMap<>();
        mine.put("boot.path", H3);
        mine.put("asoft_return.sh", H3);
        mine.put("asoft_session.sh", H1);
        assertEquals(l("boot.path", "asoft_return.sh"), s.scriptsToPut(mine));
        mine.put("asoft_return.sh", H2);
        mine.put("boot.path", H1);
        assertEquals(l("boot.path"), s.scriptsToPut(mine));
        assertEquals(l(), s.scriptsToPut(new LinkedHashMap<String, String>()));
        assertEquals(l(), s.scriptsToPut(null));
        RootedStatus none = parse(l("stage none"), l());
        Map<String, String> two = new LinkedHashMap<>();
        two.put("asoft_session.sh", H1);
        two.put("asoft_return.sh", H2);
        assertEquals(l("asoft_session.sh", "asoft_return.sh"), none.scriptsToPut(two));
    }

    // ---- the rows of one setup (R-14)

    @Test
    public void appPathIsAScriptRow() {
        RootedStatus s = parse(l("stage present", "script app.path " + H1), l());
        assertEquals(H1, s.scripts.get("app.path"));
        assertEquals(Arrays.asList("app.path"), s.scriptsToPut(Collections.singletonMap("app.path", H2)).subList(0, 1));
        assertTrue(s.scriptsToPut(Collections.singletonMap("app.path", H1)).isEmpty());
    }

    @Test
    public void theNewRowsAreRead() {
        RootedStatus s = parse(l("stage present", "runtime-list " + H1, "image-lists present", "store owed"), l());
        assertEquals(H1, s.runtimeList);
        assertTrue(s.imageListsSaid);
        assertTrue(s.imageListsPresent);
        assertEquals("owed", s.store);
        assertTrue(s.storeOwed());
        s = parse(l("stage present", "runtime-list none", "image-lists none", "store given"), l());
        assertNull(s.runtimeList);
        assertTrue(s.imageListsSaid);
        assertFalse(s.imageListsPresent);
        assertFalse(s.storeOwed());
        assertEquals("given", s.store);
        assertEquals("none", parse(l("stage present", "store none"), l()).store);
    }

    @Test
    public void anOldStageWithoutTheNewRowsIsNotSaidToOweAnything() {
        RootedStatus s = parse(fullResults(), l("runtime.json {}", "manifest.json {}"));
        assertNull(s.runtimeList);
        assertFalse(s.imageListsSaid);
        assertFalse(s.imageListsPresent);
        assertNull(s.store);
        assertFalse(s.storeOwed());
    }

    @Test
    public void malformedNewRowsAreIgnored() {
        RootedStatus s = parse(l("stage present", "runtime-list nothex", "runtime-list " + H1 + " extra",
                "image-lists maybe", "store pending", "store", "image-lists"), l());
        assertNull(s.runtimeList);
        assertFalse(s.imageListsSaid);
        assertNull(s.store);
        // a later good row replaces an earlier one
        s = parse(l("stage present", "store owed", "store given"), l());
        assertEquals("given", s.store);
    }
}

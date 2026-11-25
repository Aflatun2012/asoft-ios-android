package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** The starts that follow a "phone restarted" record (RestartTrace): which start of a guest it is, and what the engine is given. */
public class RestartTraceTest {
    private static final String IOS26_START = "11-16 00:08:22 start iOS 26 from /data/local/tmp/asoft/ios26: wanted a boot, saves [] -> boot";
    private static final String WATCH_START = "11-16 00:09:00 start watchOS from /data/local/tmp/asoft/watchos: wanted a boot, saves [] -> boot";
    private static final String RECORD = "11-16 00:08:11 app exit: the phone restarted while the iOS 26 setup was running"
            + " (Second boot: DataMigration and the wallpaper (about an hour)): no record";

    /** A reporter's app log (0.1.7), the lines before the record. */
    private static List<String> before() {
        return new ArrayList<>(Arrays.asList(
                "11-15 23:55:35 start iOS 26 from /data/local/tmp/asoft/ios26: wanted a boot, saves [] -> boot",
                "11-15 23:55:35 gpu: compatibility mode (no sparse binds from host memory)",
                "11-15 23:55:35 iOS 26 QEMU pid 10939"));
    }

    private static List<String> withRecord() {
        List<String> l = before();
        l.add(RECORD);
        return l;
    }

    // -- which start

    @Test
    public void beforeTheRecordNothingIsArmed() {
        assertEquals(0, RestartTrace.armedStart(before(), "iOS 26"));
    }

    @Test
    public void theFirstStartAfterTheRecordIsOneForTheGuestItNames() {
        List<String> l = withRecord();
        assertEquals(1, RestartTrace.armedStart(l, "iOS 26"));
        assertEquals(0, RestartTrace.armedStart(l, "watchOS"));
        assertEquals(0, RestartTrace.armedStart(l, "iOS 16"));
    }

    @Test
    public void eachStartAfterTheRecordCountsUntilTheLimit() {
        List<String> l = withRecord();
        l.add(IOS26_START);
        assertEquals(2, RestartTrace.armedStart(l, "iOS 26"));
        l.add(IOS26_START);
        assertEquals(3, RestartTrace.armedStart(l, "iOS 26"));
        l.add(IOS26_START);
        assertEquals(0, RestartTrace.armedStart(l, "iOS 26"));
    }

    @Test
    public void aNewRecordStartsTheCountAgain() {
        List<String> l = withRecord();
        l.add(IOS26_START);
        l.add(IOS26_START);
        l.add(IOS26_START);
        assertEquals(0, RestartTrace.armedStart(l, "iOS 26"));
        l.add("11-16 02:00:00 app exit: the phone restarted while iOS 26 was running: no record");
        assertEquals(1, RestartTrace.armedStart(l, "iOS 26"));
    }

    @Test
    public void anotherGuestsStartDoesNotCount() {
        List<String> l = withRecord();
        l.add(WATCH_START);
        assertEquals(1, RestartTrace.armedStart(l, "iOS 26"));
        l.add(IOS26_START);
        l.add(WATCH_START);
        assertEquals(2, RestartTrace.armedStart(l, "iOS 26"));
    }

    @Test
    public void theLastRecordThatNamesTheGuestIsTheOneThatCounts() {
        List<String> l = withRecord();
        l.add(IOS26_START);
        // a record of another guest later does not disarm or reset this one
        l.add("11-16 03:00:00 app exit: the phone restarted while watchOS was running: no record");
        assertEquals(2, RestartTrace.armedStart(l, "iOS 26"));
        assertEquals(1, RestartTrace.armedStart(l, "watchOS"));
    }

    @Test
    public void theLinesTheAppWritesItselfRoundTrip() {
        List<String> l = new ArrayList<>();
        l.add("11-23 10:00:00 " + RestartTrace.restartLine("iOS 26 was running"));
        assertEquals(1, RestartTrace.armedStart(l, "iOS 26"));
        l.add("11-23 10:01:00 " + RestartTrace.startLine("iOS 26") + "/x: wanted a boot");
        assertEquals(2, RestartTrace.armedStart(l, "iOS 26"));
    }

    @Test
    public void linesWithoutAStampWorkToo() {
        List<String> l = new ArrayList<>();
        l.add(RestartTrace.restartLine("watchOS was running"));
        assertEquals(1, RestartTrace.armedStart(l, "watchOS"));
        l.add(RestartTrace.startLine("watchOS") + "/x: wanted a boot");
        assertEquals(2, RestartTrace.armedStart(l, "watchOS"));
    }

    @Test
    public void noLogMeansNothingIsArmed() {
        assertEquals(0, RestartTrace.armedStart(null, "iOS 26"));
        assertEquals(0, RestartTrace.armedStart(Collections.<String>emptyList(), "iOS 26"));
    }

    @Test
    public void theStartLineIsWhatStart26Writes() {
        assertEquals("start iOS 26 from ", RestartTrace.startLine("iOS 26"));
        assertEquals("app exit: the phone restarted while iOS 26 was running: no record",
                RestartTrace.restartLine("iOS 26 was running"));
    }

    // -- which activity names which guest

    @Test
    public void aGuestsOwnRecordNamesIt() {
        assertTrue(RestartTrace.names("iOS 26 was running", "iOS 26"));
        assertFalse(RestartTrace.names("iOS 26 was running", "watchOS"));
        assertTrue(RestartTrace.names("watchOS was running", "watchOS"));
    }

    @Test
    public void aSetupNamesTheGuestsItBuilds() {
        String both = "the iOS 26 and watchOS setup was running (First boot of the watch)";
        assertTrue(RestartTrace.names(both, "iOS 26"));
        assertTrue(RestartTrace.names(both, "watchOS"));
        assertFalse(RestartTrace.names(both, "iOS 16"));
        String one = "the iOS 16 setup was running (Build the iOS disk)";
        assertTrue(RestartTrace.names(one, "iOS 16"));
        assertFalse(RestartTrace.names(one, "iOS 26"));
    }

    @Test
    public void otherActivitiesNameNothing() {
        for (String os : new String[] {"iOS 16", "iOS 26", "watchOS"}) {
            assertFalse(RestartTrace.names("an import from the PC was running", os));
            assertFalse(RestartTrace.names("an .ipa install into iOS 26 was running", os));
        }
    }

    // -- the environment

    @Test
    public void notArmedAddsNothingEvenWithOverrides() {
        assertTrue(RestartTrace.envAdditions(false, Collections.<String, String>emptyMap()).isEmpty());
        Map<String, String> ov = new LinkedHashMap<>();
        ov.put("env.REIMS_VGPU_LOG", "trace");
        assertTrue(RestartTrace.envAdditions(false, ov).isEmpty());
    }

    @Test
    public void armedAddsTheThreeVariablesAndTheTwoBudgets() {
        Map<String, String> add = RestartTrace.envAdditions(true, Collections.<String, String>emptyMap());
        assertEquals(5, add.size());
        assertEquals("info,reims_vgpu_core::iosurface::table=debug,reims_vgpu_vulkan::os=debug,reims_vgpu_vulkan::gpu::device=debug",
                add.get("REIMS_VGPU_LOG"));
        assertEquals("1", add.get("METAL2VULKAN_LOG_MEMORY"));
        assertEquals("1", add.get("REIMS_VGPU_STATS"));
        assertEquals("50000", add.get("REIMS_VGPU_LOG_LINES"));
        assertEquals("50000", add.get("METAL2VULKAN_LOG_MEMORY_LINES"));
    }

    /** A budget is a positive whole number: the engine takes anything else as "no limit". */
    @Test
    public void theBudgetIsAPositiveNumberAboveTheS25BootsLines() {
        assertTrue(RestartTrace.LINES > 3321 * 5);
        Map<String, String> add = RestartTrace.envAdditions(true, Collections.<String, String>emptyMap());
        for (String name : new String[] {RestartTrace.LOG_LINES, RestartTrace.MEMORY_LINES}) {
            assertTrue(add.get(name), add.get(name).matches("[1-9][0-9]*"));
        }
    }

    @Test
    public void aBudgetTheTestFileSetsIsNotAdded() {
        Map<String, String> ov = new LinkedHashMap<>();
        ov.put("env.METAL2VULKAN_LOG_MEMORY_LINES", "0");
        Map<String, String> add = RestartTrace.envAdditions(true, ov);
        assertEquals(4, add.size());
        assertFalse(add.containsKey("METAL2VULKAN_LOG_MEMORY_LINES"));
        assertEquals("50000", add.get("REIMS_VGPU_LOG_LINES"));
    }

    @Test
    public void aVariableTheTestFileSetsIsNotAdded() {
        Map<String, String> ov = new LinkedHashMap<>();
        ov.put("env.REIMS_VGPU_LOG", "trace");
        Map<String, String> add = RestartTrace.envAdditions(true, ov);
        assertEquals(4, add.size());
        assertFalse(add.containsKey("REIMS_VGPU_LOG"));
        assertEquals("1", add.get("METAL2VULKAN_LOG_MEMORY"));
        assertEquals("1", add.get("REIMS_VGPU_STATS"));
    }

    @Test
    public void describeNamesTheStartAndEachVariable() {
        Map<String, String> add = RestartTrace.envAdditions(true, Collections.<String, String>emptyMap());
        String s = RestartTrace.describe(2, add);
        assertTrue(s, s.contains("start 2 of 3"));
        for (Map.Entry<String, String> e : add.entrySet()) {
            assertTrue(s, s.contains(e.getKey() + "=" + e.getValue()));
        }
        assertTrue(RestartTrace.describe(1, Collections.<String, String>emptyMap()).contains("nothing added"));
    }
}

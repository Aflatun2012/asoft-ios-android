package com.asoft.ios;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * More evidence for a start that follows a "phone restarted" record of the same guest (GitHub issue #92: the whole
 * phone restarts during an iOS 26 or watchOS boot and the logs end before the cause). The app's log has that record
 * (AppExit); the next starts of the guest then sync the logs every 100 ms, open QEMU's stderr O_DSYNC and make the
 * engine name its GPU steps. The three variables: REIMS_VGPU_LOG's filter makes reims print its debug lines of
 * "iosurface::table" (a surface mapped and made), "os" (an import of a view before the runtime imports it) and
 * "gpu::device" (a buffer or texture made over a surface); METAL2VULKAN_LOG_MEMORY prints one line per
 * VkDeviceMemory allocated, imported or freed, written after the Vulkan call returned, and makes and destroys one
 * query buffer per memory that has a device address; REIMS_VGPU_STATS prints one line per display per second, a
 * heartbeat. The engine reads them once at its start, so they stay for the whole run and the filter is kept
 * narrow. Two more variables give the two logs a budget of lines, so that a run that does not restart stops adding
 * them (measured on the S25: 5,660 lines, 830 KB, in a boot to the lock screen, then 27-43 KB a second while iOS
 * draws): lines and not seconds, because a slow phone may reach iOS's first GPU work after any number of minutes,
 * and only GPU work spends lines. The engine of 0.1.7 does not know the two and ignores them. What the engine of
 * 0.1.7 cannot say: a line before the Vulkan import of host memory, and one for a queue submit. No Android here
 * (RestartTraceTest).
 */
final class RestartTrace {
    private RestartTrace() {}

    /** How many starts of a guest after a "phone restarted" record that names it run with the trace. */
    static final int STARTS = 3;
    /** How much of the app's log's end is read for the records (a reporter's log with six restarts was 28 KB). */
    static final int LOG_TAIL = 256 << 10;
    static final String LOG = "REIMS_VGPU_LOG", MEMORY = "METAL2VULKAN_LOG_MEMORY", STATS = "REIMS_VGPU_STATS";
    /** The budgets: reims' lines that only a target=level pair of the filter lets through, and the memory log's lines. */
    static final String LOG_LINES = "REIMS_VGPU_LOG_LINES", MEMORY_LINES = "METAL2VULKAN_LOG_MEMORY_LINES";
    /**
     * Each log's budget of lines, after which it writes one closing line and no more: about nine times what the S25's
     * boot to the lock screen wrote of each (2,200 and 3,321), 15 MB for the two at the 147 bytes a line measured.
     */
    static final int LINES = 50000;
    /**
     * On top of info, reims' debug lines of three modules, each written before the step it names: a surface about to
     * be mapped and made ("map surface 12", then "map: surface 12 made"), an import of a view, a buffer or texture
     * about to be made over a surface. Not the whole of iosurface (its "retain surface" comes with every use).
     */
    static final String LOG_FILTER = "info,reims_vgpu_core::iosurface::table=debug,reims_vgpu_vulkan::os=debug,"
            + "reims_vgpu_vulkan::gpu::device=debug";

    private static final String RESTARTED = "app exit: the phone restarted while ";
    private static final String NO_RECORD = ": no record";
    private static final Pattern STAMP = Pattern.compile("^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d ");

    /** The app's log line AppExit writes when the marker of a run is older than the phone's last start. */
    static String restartLine(String activity) {
        return RESTARTED + activity + NO_RECORD;
    }

    /** The beginning of the app's log line of a guest's start (Guest.start26 adds where it starts from). */
    static String startLine(String osName) {
        return "start " + osName + " from ";
    }

    /** Whether @activity (AppExit's words: "iOS 26 was running", "the iOS 26 and watchOS setup was running (...)") names @osName. */
    static boolean names(String activity, String osName) {
        if (activity.startsWith(osName + " was running")) {
            return true;
        }
        String setup = " setup was running";
        int end = activity.indexOf(setup);
        if (activity.startsWith("the ") && end >= 4) {
            for (String part : activity.substring(4, end).split(" and ")) {
                if (part.equals(osName)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A log line without its "MM-dd HH:mm:ss " stamp (a line without one is taken whole). */
    private static String text(String line) {
        return STAMP.matcher(line).replaceFirst("");
    }

    /**
     * Which start of @osName this is after a restart record that names it: 1 for the first, up to STARTS; 0 when
     * there is no such record or STARTS starts have followed it. @lines: the app's log, oldest first, read before
     * this start writes its own line.
     */
    static int armedStart(List<String> lines, String osName) {
        if (lines == null || lines.isEmpty()) {
            return 0;
        }
        int record = -1;
        for (int i = lines.size() - 1; i >= 0; i--) {
            String t = text(lines.get(i));
            if (t.startsWith(RESTARTED)) {
                String activity = t.substring(RESTARTED.length());
                if (activity.endsWith(NO_RECORD)) {
                    activity = activity.substring(0, activity.length() - NO_RECORD.length());
                }
                if (names(activity, osName)) {
                    record = i;
                    break;
                }
            }
        }
        if (record < 0) {
            return 0;
        }
        int n = 0;
        String start = startLine(osName);
        for (int i = record + 1; i < lines.size(); i++) {
            if (text(lines.get(i)).startsWith(start)) {
                n++;
            }
        }
        return n < STARTS ? n + 1 : 0;
    }

    /**
     * What the start adds to QEMU's environment: nothing unless @armed. @overrides: the start's ios26.txt settings
     * (debug builds; keys "env.NAME"): a variable the test file sets stays as the file has it.
     */
    static Map<String, String> envAdditions(boolean armed, Map<String, String> overrides) {
        Map<String, String> add = new LinkedHashMap<>();
        if (!armed) {
            return add;
        }
        String lines = Integer.toString(LINES);
        String[][] all = {{LOG, LOG_FILTER}, {MEMORY, "1"}, {STATS, "1"}, {LOG_LINES, lines}, {MEMORY_LINES, lines}};
        for (String[] kv : all) {
            if (!overrides.containsKey("env." + kv[0])) {
                add.put(kv[0], kv[1]);
            }
        }
        return add;
    }

    /** The app's log line that says this start runs with the trace. */
    static String describe(int nth, Map<String, String> added) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : added.entrySet()) {
            sb.append(sb.length() == 0 ? "" : ", ").append(e.getKey()).append('=').append(e.getValue());
        }
        return "restart trace: start " + nth + " of " + STARTS + " after the phone restarted during a run of this guest: the logs are"
                + " synced every 100 ms, QEMU's stderr is written through to the disk (O_DSYNC), the engine names its GPU steps ("
                + (added.isEmpty() ? "nothing added: the test file sets them" : sb) + ")";
    }
}

package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the last iOS sessions left behind, as the root script's read-only `logs` verb gives it: for each log its
 * size, the time of its last line and its last lines (`@@RESULT log <id> <size> <mtime>`, then `| <id> <line>`),
 * and how the last one ended. Also the words for it: the log names, and a one-line account of how xnuhost's log ends
 * ([ending]). Pure (RootedLogsTest).
 */
final class RootedLogs {
    private RootedLogs() {}

    static final class Entry {
        final String id;
        final long size, mtimeSec;
        final List<String> lines = new ArrayList<>();

        Entry(String id, long size, long mtimeSec) {
            this.id = id;
            this.size = size;
            this.mtimeSec = mtimeSec;
        }

        String title() {
            return RootedLogs.title(id);
        }
    }

    /** The logs of a `logs` answer, in the script's order (this session's first). */
    static List<Entry> parse(List<String> results, List<String> rows) {
        Map<String, Entry> byId = new LinkedHashMap<>();
        for (String r : results) {
            String[] w = r.trim().split(" +");
            if (w.length >= 4 && w[0].equals("log") && RootedLauncher.validLogId(w[1])) {
                byId.put(w[1], new Entry(w[1], num(w[2]), num(w[3])));
            }
        }
        for (String row : rows) {
            int sp = row.indexOf(' ');
            if (sp <= 0) {
                continue;
            }
            Entry e = byId.get(row.substring(0, sp));
            if (e != null) {
                e.lines.add(row.substring(sp + 1));
            }
        }
        return new ArrayList<>(byId.values());
    }

    /** True when the answer says a session is open. */
    static boolean sessionOpen(List<String> results) {
        for (String r : results) {
            String[] w = r.trim().split(" +");
            if (w.length >= 2 && w[0].equals("session")) {
                return w[1].equals("open");
            }
        }
        return false;
    }

    static String title(String id) {
        switch (id) {
            case "session":
                return "iOS session (xnuhost)";
            case "switch":
                return "The switch";
            case "return":
                return "The return";
            case "display":
                return "Display helper";
            case "feeder":
                return "Watchdog feeder";
            default:
                return id.startsWith("xnuhost-") ? "Earlier session " + id.substring(8) : id;
        }
    }

    /** A `logfile` answer's rows: (`@@RESULT chunk <id> <size> <start> <end>`, then `| line`). */
    static final class Chunk {
        final String id;
        final long size, start, end;
        final List<String> lines;

        Chunk(String id, long size, long start, long end, List<String> lines) {
            this.id = id;
            this.size = size;
            this.start = start;
            this.end = end;
            this.lines = lines;
        }
    }

    static Chunk chunk(List<String> results, List<String> rows) {
        for (String r : results) {
            String[] w = r.trim().split(" +");
            if (w.length >= 5 && w[0].equals("chunk")) {
                return new Chunk(w[1], num(w[2]), num(w[3]), num(w[4]), new ArrayList<>(rows));
            }
        }
        return null;
    }

    private static final Pattern STAMP = Pattern.compile("^\\[ *[0-9]+\\.[0-9]{3}\\] ");

    /**
     * How the log that ends with @lines ended, in a line, or "" when it says nothing of an end: a kernel panic, the
     * reason xnuhost gave for stopping ("stopping: ..."), or its exit code, as the switch script reads the same log.
     */
    static String ending(List<String> lines) {
        String panic = "", why = "", code = "", err = "";
        for (String raw : lines) {
            String line = STAMP.matcher(raw).replaceFirst("");
            if (line.startsWith("guest ")) {
                String t = line.replaceFirst("^guest +", "");
                Matcher m = Pattern.compile("^panic\\(cpu [0-9]+ caller 0x[0-9a-f]+\\): (.*)$").matcher(t);
                if (panic.isEmpty() && m.matches()) {
                    panic = m.group(1);
                }
            } else if (line.startsWith("xnuhost I ")) {
                String t = line.substring(10);
                if (t.startsWith("xnuhost: session ABI ")) {
                    panic = why = code = err = "";
                } else if (t.startsWith("stopping: ")) {
                    why = t.substring(10).replaceFirst(" \\(reason [0-9]+, code [0-9]+\\)$", "");
                } else if (t.matches("^exit [0-9]+$")) {
                    code = t.substring(5);
                }
            } else if (line.startsWith("xnuhost E ")) {
                err = line.substring(10);
            }
        }
        if (!panic.isEmpty()) {
            return "iOS stopped: kernel panic: " + panic;
        }
        if (!why.isEmpty()) {
            return "iOS stopped: " + why + (code.isEmpty() ? "" : " (xnuhost exit " + code + ")");
        }
        if (!code.isEmpty()) {
            return "xnuhost ended with exit " + code + (err.isEmpty() ? "" : ": " + err);
        }
        if (!err.isEmpty()) {
            return "xnuhost ended: " + err;
        }
        return "";
    }

    /** How the last return went, for the screen: "inplace" and the like in words. */
    static String returnWords(String kind) {
        if (kind == null) {
            return "";
        }
        switch (kind) {
            case "inplace":
                return "Back in Android, in place.";
            case "reboot":
                return "Back in Android by a restart of the phone.";
            case "failsafe":
                return "Back in Android by the fail-safe restart.";
            default:
                return kind;
        }
    }

    private static long num(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

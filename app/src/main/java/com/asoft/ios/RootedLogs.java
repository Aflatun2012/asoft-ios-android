package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The logs of the last sessions as the root script gives them (R-4.11 {@code logs}, R-4.12 {@code logfile}, the
 * session row of R-4.4, the outcome of a return in R-7.40), read from the rows of a {@link RootedReply}, and the words
 * the screen uses for them. It is pure (no files, no Android, no processes). Covered by {@code RootedLogsTest}.
 */
final class RootedLogs {
    private RootedLogs() {}

    /** One log of a {@code logs} answer. */
    static final class Log {
        /** As R-4.11 lists them. */
        final String id;
        /** Bytes. */
        final long length;
        /** Epoch seconds. */
        final long changedSec;
        /** Its last lines, in order. */
        final List<String> lastLines;

        private Log(String id, long length, long changedSec, List<String> lastLines) {
            this.id = id;
            this.length = length;
            this.changedSec = changedSec;
            this.lastLines = lastLines;
        }

        String heading() {
            return RootedLogs.heading(id);
        }
    }

    /** One window of a log, a {@code logfile} answer. */
    static final class Piece {
        final String id;
        /** The file's size. */
        final long total;
        /** First byte of the first line given. */
        final long offset;
        /** The byte after the last line given. */
        final long upTo;
        final List<String> lines;

        private Piece(String id, long total, long offset, long upTo, List<String> lines) {
            this.id = id;
            this.total = total;
            this.offset = offset;
            this.upTo = upTo;
            this.lines = lines;
        }
    }

    /** The logs of a {@code logs} answer, in the order of its rows. */
    static List<Log> list(List<String> results, List<String> rows) {
        Map<String, long[]> numbers = new LinkedHashMap<>();
        if (results != null) {
            for (String row : results) {
                String[] w = words(row);
                if (w.length >= 4 && w[0].equals("log") && RootedLauncher.validLogId(w[1])) {
                    numbers.put(w[1], new long[] {number(w[2]), number(w[3])});
                }
            }
        }
        Map<String, List<String>> lines = new LinkedHashMap<>();
        for (String id : numbers.keySet()) {
            lines.put(id, new ArrayList<String>());
        }
        if (rows != null) {
            for (String row : rows) {
                int space = row == null ? -1 : row.indexOf(' ');
                if (space < 0) {
                    continue;
                }
                List<String> own = lines.get(row.substring(0, space));
                if (own != null) {
                    own.add(row.substring(space + 1));
                }
            }
        }
        List<Log> out = new ArrayList<>();
        for (Map.Entry<String, long[]> e : numbers.entrySet()) {
            out.add(new Log(e.getKey(), e.getValue()[0], e.getValue()[1],
                    Collections.unmodifiableList(lines.get(e.getKey()))));
        }
        return out;
    }

    /** Whether the answer's session row says open (read by {@link RootedStatus}, which owns that rule). */
    static boolean saysOpen(List<String> results) {
        return RootedStatus.parse(results, Collections.<String>emptyList()).sessionOpen;
    }

    /** The screen's name for a log id. */
    static String heading(String id) {
        if (id == null) {
            return "";
        }
        switch (id) {
            case "session":
                return "iOS session (xnuhost)";
            case "start":
                return "The start";
            case "return":
                return "The return";
            case "display":
                return "Screen helper";
            case "feeder":
                return "Watchdog keeper";
            default:
                String prefix = "xnuhost-";
                if (id.startsWith(prefix) && RootedLauncher.validLogId(id)) {
                    return "An earlier session (" + id.substring(prefix.length()) + ")";
                }
                return id;
        }
    }

    /** The window of a {@code logfile} answer; null when the answer has no chunk row. */
    static Piece piece(List<String> results, List<String> rows) {
        if (results == null) {
            return null;
        }
        for (String row : results) {
            String[] w = words(row);
            if (w.length > 0 && w[0].equals("chunk")) {
                // Only the first chunk row counts; a short one or one with a bad id means no piece.
                if (w.length < 5 || !RootedLauncher.validLogId(w[1])) {
                    return null;
                }
                List<String> copy = new ArrayList<>();
                if (rows != null) {
                    for (String r : rows) {
                        if (r != null) {
                            copy.add(r);
                        }
                    }
                }
                return new Piece(w[1], number(w[2]), number(w[3]), number(w[4]), Collections.unmodifiableList(copy));
            }
        }
        return null;
    }

    /** How a session ended, from the lines of its log; "" when nothing says. */
    static String howEnded(List<String> lines) {
        RootedBootStage.Reading r = RootedBootStage.follow(lines, 0);
        String ended = r.howEnded();
        if (!ended.isEmpty()) {
            return ended;
        }
        if (!r.lastFault.isEmpty()) {
            return "The engine ended: " + r.lastFault;
        }
        return "";
    }

    /** The screen's line for the kind of return {@code return.outcome} names. */
    static String returnLine(String kind) {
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

    /** The words of a row, separated by one or more spaces. */
    private static String[] words(String row) {
        List<String> out = new ArrayList<>();
        if (row != null) {
            int at = 0;
            while (at < row.length()) {
                if (row.charAt(at) == ' ') {
                    at++;
                    continue;
                }
                int end = row.indexOf(' ', at);
                if (end < 0) {
                    end = row.length();
                }
                out.add(row.substring(at, end));
                at = end;
            }
        }
        return out.toArray(new String[0]);
    }

    /** A decimal long (ASCII digits only); anything else reads as 0. */
    private static long number(String s) {
        if (s.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return 0;
            }
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

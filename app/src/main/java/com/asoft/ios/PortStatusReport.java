package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The "how did it go" report of the rooted mode: the person answers in the app, row by row, what worked on their phone (the
 * ten rows of a port's [status]), and the app writes a prefilled GitHub issue from those answers, which they read and submit
 * themselves; the app sends nothing. The issue holds a short table, the phone's model, device, SoC, Android and app version,
 * the port's id, tier, revision and where it came from, one free line, and exactly one machine line,
 * {@code asoft-port-status-1: boot=ok touch=ok ...}, that tools/port-request/status.py turns into a [status] block for the
 * port file. The words of the machine line are the schema's (ok, partial, no, untested). Nothing in it tells one phone from
 * another of its kind: no serial, IMEI, MAC, phone number or account, and a free line that looks like one is left out
 * ({@link PortFilter}). Pure; covered by PortStatusReportTest. The screen is RootedReportDialog's; the link is CrashText's.
 */
final class PortStatusReport {
    private PortStatusReport() {
    }

    /** The machine line's name; the line is "asoft-port-status-1: row=word row=word ..." in the order of the rows. */
    static final String LINE_NAME = "asoft-port-status-1:";
    /** The words of a row, as [status] has them. */
    static final String OK = "ok", PARTIAL = "partial", NO = "no", UNTESTED = "untested";
    static final String[] WORDS = {OK, PARTIAL, NO, UNTESTED};
    /** What the four choices of a row say, in the order of WORDS. */
    static final String[] CHOICES = {"Works", "Partly", "Does not work", "Did not test"};
    static final String MENU_ITEM = "Report how it went";
    static final String QUIET_LINE = "How did it go? Send a report to the project.";
    static final String TITLE_PREFIX = "Rooted mode report: ";
    /** The free line is cut to this many characters. */
    static final int MAX_NOTE = 200;
    static final String INTRO = "This comes from the app's \"how did it go\" report of the rooted mode: the answers were given in the app, and"
            + " the issue was read and submitted by the person who tested.";

    private static final String[][] LABELS = {
        {"boot", "Boot"}, {"touch", "Touch"}, {"gpu3d", "3D graphics"}, {"audio", "Sound"}, {"wifi", "Wi-Fi"},
        {"calls", "Phone calls"}, {"sms", "SMS"}, {"data", "Mobile data"}, {"camera", "Camera"}, {"return", "Back to Android"},
    };

    /** The row's name on screen: "gpu3d" is "3D graphics", "return" is "Back to Android". */
    static String label(String row) {
        for (String[] l : LABELS) {
            if (l[0].equals(row)) {
                return l[1];
            }
        }
        return row;
    }

    /** The word of choice number @index (0 Works, 1 Partly, 2 Does not work, 3 Did not test); untested for any other number. */
    static String word(int index) {
        return index >= 0 && index < WORDS.length ? WORDS[index] : UNTESTED;
    }

    /** The choice number of @word; the last (Did not test) for a word that is none of the four. */
    static int index(String word) {
        for (int i = 0; i < WORDS.length; i++) {
            if (WORDS[i].equals(word)) {
                return i;
            }
        }
        return WORDS.length - 1;
    }

    /** What a row's word says in the table. */
    static String choiceText(String word) {
        return CHOICES[index(word)];
    }

    /** Every row "untested": what the form starts with. */
    static Map<String, String> allUntested() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String row : PortFile.STATUS_ROWS) {
            m.put(row, UNTESTED);
        }
        return m;
    }

    /** What the report is made of; "" where it is not known. */
    static final class In {
        String model = "", device = "", soc = "", android = "", app = "";
        /** The port the phone has; null when it has none. */
        PortFile port;
        /** Row to word; a row that is missing or has another word reads "untested". */
        Map<String, String> answers = allUntested();
        /** The person's free line, as typed. */
        String note = "";
    }

    /** The machine line for @answers: all ten rows in the order of [status], a word that is none of the four as untested. */
    static String machineLine(Map<String, String> answers) {
        StringBuilder b = new StringBuilder(LINE_NAME);
        for (String row : PortFile.STATUS_ROWS) {
            String w = answers == null ? null : answers.get(row);
            b.append(' ').append(row).append('=').append(w != null && isWord(w) ? w : UNTESTED);
        }
        return b.toString();
    }

    private static boolean isWord(String w) {
        for (String x : WORDS) {
            if (x.equals(w)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The row words of a machine line, in the order of the rows; null when @line is not exactly "asoft-port-status-1:" and the
     * ten rows each once, in order, with one of the four words.
     */
    static Map<String, String> parseMachineLine(String line) {
        if (line == null || !line.startsWith(LINE_NAME + " ")) {
            return null;
        }
        String[] parts = line.substring(LINE_NAME.length() + 1).split(" ", -1);
        if (parts.length != PortFile.STATUS_ROWS.length) {
            return null;
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < parts.length; i++) {
            String row = PortFile.STATUS_ROWS[i];
            if (!parts[i].startsWith(row + "=") || !isWord(parts[i].substring(row.length() + 1))) {
                return null;
            }
            out.put(row, parts[i].substring(row.length() + 1));
        }
        return out;
    }

    /**
     * The free line as it may go into the report: control characters (line ends, tabs) made into spaces, the machine line's
     * name taken out, cut to {@link #MAX_NOTE}; "" when it looks like something that tells one phone or person from another
     * ({@link PortFilter}: a serial, an IMEI, a MAC, a phone number).
     */
    static String cleanNote(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.replaceAll("[\\p{Cntrl}\\s]+", " ").replace(LINE_NAME, "").trim();
        if (!PortFilter.passes(s)) {
            return "";
        }
        if (s.length() > MAX_NOTE) {
            s = s.substring(0, MAX_NOTE - 1).trim() + "…";
        }
        return s;
    }

    /** True when @raw has something in it that {@link #cleanNote} leaves out because of what it looks like (not because it is empty). */
    static boolean noteLeftOut(String raw) {
        if (raw == null) {
            return false;
        }
        String s = raw.replaceAll("[\\p{Cntrl}\\s]+", " ").replace(LINE_NAME, "").trim();
        return !s.isEmpty() && !PortFilter.passes(s);
    }

    /** "Rooted mode report: SM-S938B" */
    static String title(String model) {
        return TITLE_PREFIX + (model == null || model.trim().isEmpty() ? "unknown phone" : model.trim());
    }

    /** "samsung/pa3q, tier works, revision 1, came with the app" (or "read from GitHub on 2026-12-10"); "none" without a port. */
    static String portLine(PortFile port) {
        if (port == null) {
            return "none";
        }
        return PortRemote.key(port) + ", tier " + port.tier + ", revision " + port.revision + ", "
                + (port.fromGithub() ? "read from GitHub on " + StartChoice.fetchedDate(port.fetchedAt) : "came with the app");
    }

    /** The fact lines under the table: the phone, Android, the app and the port. */
    static List<String> facts(In in) {
        List<String> f = new ArrayList<>();
        f.add("- Phone: " + or(in.model, "unknown") + " (" + or(in.device, "?") + ", " + or(in.soc, "?") + ")");
        f.add("- Android: " + or(in.android, "unknown"));
        f.add("- App: " + or(in.app, "unknown"));
        f.add("- Port: " + portLine(in.port));
        return f;
    }

    private static String or(String s, String other) {
        return s == null || s.trim().isEmpty() ? other : s.trim();
    }

    /** The table of the answers, with its header, one line each. */
    static List<String> table(Map<String, String> answers) {
        List<String> t = new ArrayList<>();
        t.add("| Part | How it went |");
        t.add("|---|---|");
        for (String row : PortFile.STATUS_ROWS) {
            String w = answers == null ? null : answers.get(row);
            t.add("| " + label(row) + " | " + choiceText(w == null ? UNTESTED : w) + " |");
        }
        return t;
    }

    /** The body with @note (already clean; "" for none) and, when @withTable, the table. */
    static String body(In in, String note, boolean withTable) {
        StringBuilder b = new StringBuilder(INTRO).append("\n\n");
        if (withTable) {
            for (String l : table(in.answers)) {
                b.append(l).append('\n');
            }
            b.append('\n');
        }
        if (!note.isEmpty()) {
            b.append("Anything else: ").append(note).append("\n\n");
        }
        for (String l : facts(in)) {
            b.append(l).append('\n');
        }
        return b.append('\n').append(machineLine(in.answers)).append('\n').toString();
    }

    /**
     * The body whose issue link (CrashText.issueUrl) stays within @maxUrl (CrashReport.MAX_URL): what goes first is the free
     * line (shortened, then left out), then the table (the machine line says all of it); the facts and the machine line always
     * stay. The title is the caller's and is never cut.
     */
    static String fit(String repo, In in, int maxUrl) {
        String title = title(in.model);
        String note = cleanNote(in.note);
        while (true) {
            String full = body(in, note, true);
            if (CrashText.issueUrl(repo, title, full).length() <= maxUrl) {
                return full;
            }
            if (note.isEmpty()) {
                break;
            }
            note = note.length() <= 40 ? "" : note.substring(0, note.length() - 20).trim() + "…";
        }
        return body(in, "", false);
    }

    // ---- when the app offers it (RootedPrefs keeps the two times, in epoch seconds)

    /** The menu's "Report how it went": a rooted session was started at least once on this phone (a failed start counts). */
    static boolean menuEntry(long lastStartAt) {
        return lastStartAt > 0;
    }

    /**
     * The quiet line on the rooted screen: a session was started since the last report was opened, and none is open now (it
     * came back, or the start failed). No pop-up: it is one line among the page's rows.
     */
    static boolean quietLine(long lastStartAt, long reportedAt, boolean sessionOpen) {
        return lastStartAt > 0 && lastStartAt > reportedAt && !sessionOpen;
    }
}

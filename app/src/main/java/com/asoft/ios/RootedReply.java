package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;

/**
 * What one verb of the root script answered (R-4.2): the lines of one answer, taken as they arrive and held apart by
 * kind (steps, result rows, data rows, the closing line, everything else), and the words for "did it work" and "what
 * went wrong". It is pure (no files, no Android, no processes). Covered by {@code RootedReplyTest}.
 */
final class RootedReply {
    static final int CODE_DONE = 0;
    static final int CODE_REFUSED = 2;
    static final int CODE_USAGE = 3;
    static final int CODE_FAILED = 4;

    private static final int TEXT_MAX = 500;
    private static final int ROWS_MAX = 4000;
    private static final int OTHER_MAX = 200;
    private static final int LIST_MAX = 1000;

    /** The last other line that came, also when it was not kept (cut at 500); null while none came. */
    private String lastOther;

    /** The texts of the {@code @@STEP} lines, in order. */
    final List<String> steps = new ArrayList<>();
    /** The rows of the {@code @@RESULT} lines, in order. */
    final List<String> results = new ArrayList<>();
    /** The texts of the {@code | } data rows, in order (at most 4000). */
    final List<String> rows = new ArrayList<>();
    /** Every line that is none of the kinds of R-4.2 (at most 200, each cut at 500 characters). */
    final List<String> otherLines = new ArrayList<>();
    /** The text after the closing tag of that kind; null while none came. */
    String okText;
    String refusedText;
    String failedText;

    /** Takes one line. Returns the step's text for a {@code @@STEP} line, otherwise null. */
    String add(String line) {
        if (line == null) {
            return null;
        }
        String s = stripLineEnd(line);
        if (s.equals("|")) {
            addRow("");
            return null;
        }
        if (s.startsWith("| ")) {
            addRow(s.substring(2));
            return null;
        }
        int space = s.indexOf(' ');
        String tag = space < 0 ? s : s.substring(0, space);
        String text = space < 0 ? "" : cut(s.substring(space + 1).trim());
        switch (tag) {
            case "@@STEP":
                if (steps.size() < LIST_MAX) {
                    steps.add(text);
                }
                return text;
            case "@@RESULT":
                if (results.size() < LIST_MAX) {
                    results.add(text);
                }
                return null;
            case "@@OK":
                okText = text;
                return null;
            case "@@REFUSED":
                refusedText = text;
                return null;
            case "@@FAILED":
                failedText = text;
                return null;
            default:
                lastOther = cut(s);
                if (otherLines.size() < OTHER_MAX) {
                    otherLines.add(lastOther);
                }
                return null;
        }
    }

    /** True when the exit code is {@link #CODE_DONE} and an {@code @@OK} line came. */
    boolean worked(Integer exit) {
        return exit != null && exit == CODE_DONE && okText != null;
    }

    /** Null when it worked; otherwise one line saying why not. */
    String trouble(Integer exit) {
        if (worked(exit)) {
            return null;
        }
        if (refusedText != null) {
            return refusedText.isEmpty() ? "it was refused" : refusedText;
        }
        if (failedText != null) {
            return failedText.isEmpty() ? "it failed" : "failed: " + failedText;
        }
        if (exit == null) {
            return "it was stopped before it had answered";
        }
        String out = "exit " + exit;
        if (lastOther != null) {
            out += ": " + lastOther;
        }
        return out;
    }

    private void addRow(String text) {
        if (rows.size() < ROWS_MAX) {
            rows.add(text);
        }
    }

    private static String stripLineEnd(String line) {
        int end = line.length();
        while (end > 0 && (line.charAt(end - 1) == '\n' || line.charAt(end - 1) == '\r')) {
            end--;
        }
        return line.substring(0, end);
    }

    private static String cut(String s) {
        if (s.length() <= TEXT_MAX) {
            return s;
        }
        // Never leave the first half of a surrogate pair at the end.
        int end = Character.isHighSurrogate(s.charAt(TEXT_MAX - 1)) ? TEXT_MAX - 1 : TEXT_MAX;
        return s.substring(0, end);
    }
}

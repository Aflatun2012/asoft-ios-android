package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small part of TOML that port files and their schema use: tables ({@code [name]}, the name may have dots but is read
 * as one word), {@code key = value} lines, comments, and as values a basic string, an integer, true or false, or a
 * one-line array of strings or integers. Anything else is refused with its line number, so a port file that reaches for
 * more fails where it is, not later. Pure. Covered by PortTomlTest.
 */
final class PortToml {
    private PortToml() {
    }

    /** What was read: tables in file order; the keys before the first table are in the table named "". */
    static final class Doc {
        final Map<String, Map<String, Object>> tables = new LinkedHashMap<>();

        Map<String, Object> table(String name) {
            return tables.get(name);
        }
    }

    /** Reads @text; throws IllegalArgumentException("line N: ...") on the first thing that is not in the subset. */
    static Doc parse(String text) {
        Doc doc = new Doc();
        Map<String, Object> current = new LinkedHashMap<>();
        doc.tables.put("", current);
        String[] lines = (text == null ? "" : text).split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            int no = i + 1;
            String line = stripComment(lines[i], no).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.charAt(0) == '[') {
                if (!line.endsWith("]") || line.startsWith("[[")) {
                    throw fail(no, "a table header is [name]");
                }
                String name = line.substring(1, line.length() - 1).trim();
                if (!name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) {
                    throw fail(no, "the table name \"" + name + "\" is not letters, digits, _ . -");
                }
                if (doc.tables.containsKey(name)) {
                    throw fail(no, "the table [" + name + "] is there twice");
                }
                current = new LinkedHashMap<>();
                doc.tables.put(name, current);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                throw fail(no, "expected key = value");
            }
            String key = line.substring(0, eq).trim();
            if (!key.matches("[A-Za-z0-9_-]+")) {
                throw fail(no, "the key \"" + key + "\" is not letters, digits, _ -");
            }
            if (current.containsKey(key)) {
                throw fail(no, "the key " + key + " is there twice");
            }
            current.put(key, value(line.substring(eq + 1).trim(), no));
        }
        return doc;
    }

    private static IllegalArgumentException fail(int line, String what) {
        return new IllegalArgumentException("line " + line + ": " + what);
    }

    /** The line without its comment: a # outside a string starts it. */
    private static String stripComment(String line, int no) {
        boolean inString = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        if (inString) {
            throw fail(no, "a string is not closed");
        }
        return line;
    }

    private static Object value(String s, int no) {
        if (s.isEmpty()) {
            throw fail(no, "no value after =");
        }
        if (s.charAt(0) == '[') {
            if (!s.endsWith("]")) {
                throw fail(no, "an array is [a, b] on one line");
            }
            List<Object> items = new ArrayList<>();
            String inner = s.substring(1, s.length() - 1).trim();
            int pos = 0;
            while (pos < inner.length()) {
                int[] end = new int[1];
                Object item = scalar(inner, pos, no, end);
                if (item instanceof Boolean) {
                    throw fail(no, "an array holds strings or integers");
                }
                boolean text = item instanceof String;
                if (!items.isEmpty() && text != (items.get(0) instanceof String)) {
                    throw fail(no, "an array holds strings or integers, not both");
                }
                items.add(item);
                pos = end[0];
                while (pos < inner.length() && inner.charAt(pos) == ' ') {
                    pos++;
                }
                if (pos < inner.length()) {
                    if (inner.charAt(pos) != ',') {
                        throw fail(no, "expected , between the items of an array");
                    }
                    pos++;
                    while (pos < inner.length() && inner.charAt(pos) == ' ') {
                        pos++;
                    }
                    if (pos >= inner.length()) {
                        throw fail(no, "an array ends with an item, not a comma");
                    }
                }
            }
            return items;
        }
        int[] end = new int[1];
        Object v = scalar(s, 0, no, end);
        if (end[0] != s.length()) {
            throw fail(no, "something after the value: " + s.substring(end[0]).trim());
        }
        return v;
    }

    /** One string, integer or boolean starting at @from; @end[0] is where it stopped. */
    private static Object scalar(String s, int from, int no, int[] end) {
        char c = s.charAt(from);
        if (c == '"') {
            StringBuilder b = new StringBuilder();
            int i = from + 1;
            while (true) {
                if (i >= s.length()) {
                    throw fail(no, "a string is not closed");
                }
                char d = s.charAt(i++);
                if (d == '"') {
                    break;
                }
                if (d == '\\') {
                    if (i >= s.length()) {
                        throw fail(no, "a string is not closed");
                    }
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"':
                        case '\\':
                            b.append(e);
                            break;
                        case 'n':
                            b.append('\n');
                            break;
                        case 't':
                            b.append('\t');
                            break;
                        default:
                            throw fail(no, "the escape \\" + e + " is not read here");
                    }
                } else {
                    b.append(d);
                }
            }
            end[0] = i;
            return b.toString();
        }
        int i = from;
        while (i < s.length() && s.charAt(i) != ',' && s.charAt(i) != ' ') {
            i++;
        }
        String word = s.substring(from, i);
        end[0] = i;
        if (word.equals("true")) {
            return Boolean.TRUE;
        }
        if (word.equals("false")) {
            return Boolean.FALSE;
        }
        if (word.matches("-?[0-9]{1,9}")) {
            return Long.valueOf(word);
        }
        throw fail(no, "\"" + word + "\" is not a string, an integer, true or false");
    }
}

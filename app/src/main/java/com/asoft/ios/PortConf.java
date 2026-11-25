package com.asoft.ios;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One phone's port as the rooted mode's engine and scripts read it: the resolved values of every key of the format, flat,
 * as {@code port.conf}. Lines {@code table.key=value} and nothing else: no comment, no blank line, no space around the =,
 * LF line ends and an LF after the last line; the value is empty or made of letters, digits and {@code _ . / : @ + , -},
 * a list is its items joined by commas. The file is never run or sourced by a reader; each reads it line by line against
 * these rules and refuses it whole when a line breaks them. The first lines are the port's own (format, id, device, SoC),
 * then the panel, then each data table of the format in the order of the schema; every key is there. Pure. Covered by
 * PortConfTest.
 */
final class PortConf {
    /** At most this many bytes, lines, characters in a line and in a value. */
    static final int MAX_BYTES = 8192;
    static final int MAX_LINES = 120;
    static final int MAX_LINE = 650;
    static final int MAX_VALUE = 600;
    private static final Pattern LINE = Pattern.compile("[a-z][a-z0-9_]*[.][a-z][a-z0-9_]*=[A-Za-z0-9_./:@+,-]*");

    /** The keys and values in file order. */
    final Map<String, String> values;

    private PortConf(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(values);
    }

    /** The file's text. */
    String text() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : values.entrySet()) {
            b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return b.toString();
    }

    byte[] bytes() {
        return text().getBytes(StandardCharsets.UTF_8);
    }

    /** The value of @key; null when the file has no such key. */
    String get(String key) {
        return values.get(key);
    }

    /**
     * Resolves a phone: @deviceTables are the tables of its port file, @layers the layer files it uses (any order), @path the
     * port file's path under ports/ ("device/samsung/pa3q/port.toml"), @reviewed the words of its [port] reviewed. What is
     * wrong goes to @bad; the result is null then.
     */
    static PortConf resolve(PortSchema schema, String path, Map<String, Map<String, Object>> deviceTables, List<PortLayer> layers,
            List<String> reviewed, List<String> bad) {
        List<PortLayer> ordered = new ArrayList<>();
        for (String kind : PortLayer.KINDS) {
            for (PortLayer l : layers) {
                if (l.kind.equals(kind)) {
                    ordered.add(l);
                }
            }
        }
        Map<String, String> out = new LinkedHashMap<>();
        Map<String, Object> match = deviceTables.get("match");
        Map<String, Object> panel = deviceTables.get("panel");
        String[] parts = path.split("/");
        out.put("port.format", "1");
        out.put("port.id", parts.length == 4 ? parts[1] + "/" + parts[2] : "");
        out.put("port.device", (String) match.get("device"));
        out.put("port.soc", (String) match.get("soc"));
        for (String key : new String[] {"width", "height", "hz", "scale"}) {
            out.put("panel." + key, String.valueOf(panel.get(key)));
        }
        for (String table : schema.dataTables()) {
            for (PortSchema.Field f : schema.fields.get(table).values()) {
                Object v = null;
                Map<String, Object> own = deviceTables.get(table);
                if (own != null) {
                    v = own.get(f.key);
                }
                for (int i = 0; v == null && i < ordered.size(); i++) {
                    Map<String, Object> t = ordered.get(i).tables.get(table);
                    v = t == null ? null : t.get(f.key);
                }
                if (v == null) {
                    v = f.defaultValue;
                }
                if (PortSchema.looser(f, v) && !reviewed.contains(f.review)) {
                    bad.add("[" + table + "] " + f.key + " is looser than the default, and [port] reviewed does not name " + f.review);
                }
                out.put(table + "." + f.key, flat(v));
            }
        }
        List<String> text = checkText(new PortConf(out).text());
        if (!text.isEmpty()) {
            bad.addAll(text);
        }
        return bad.isEmpty() ? new PortConf(out) : null;
    }

    private static String flat(Object v) {
        if (v instanceof List) {
            List<String> items = new ArrayList<>();
            for (Object o : (List<?>) v) {
                items.add(String.valueOf(o));
            }
            return String.join(",", items);
        }
        return String.valueOf(v);
    }

    /** What is wrong with @text as a port.conf under the rules above, one sentence each with the line number; empty when nothing is. */
    static List<String> checkText(String text) {
        List<String> bad = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            bad.add("port.conf is empty");
            return bad;
        }
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            bad.add("port.conf is more than " + MAX_BYTES + " bytes");
        }
        if (!text.endsWith("\n")) {
            bad.add("port.conf does not end with a line feed");
        }
        String[] lines = text.split("\n", -1);
        int count = lines.length - 1;
        if (count > MAX_LINES) {
            bad.add("port.conf has " + count + " lines, at most " + MAX_LINES + " are allowed");
        }
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            String line = lines[i];
            int no = i + 1;
            if (!LINE.matcher(line).matches()) {
                bad.add("line " + no + " is not table.key=value with letters, digits and _ . / : @ + , - in the value");
                continue;
            }
            if (line.length() > MAX_LINE || line.length() - line.indexOf('=') - 1 > MAX_VALUE) {
                bad.add("line " + no + " is too long");
            }
            String key = line.substring(0, line.indexOf('='));
            String value = line.substring(line.indexOf('=') + 1);
            if (value.contains("..") || value.contains("//")) {
                bad.add("line " + no + " has .. or // in its value");
            }
            Integer first = seen.put(key, no);
            if (first != null) {
                bad.add("line " + no + ": " + key + " is there twice (line " + first + ")");
            }
        }
        return bad;
    }

    /** The keys and values of @text, which must pass {@link #checkText}; null when it does not. */
    static Map<String, String> parse(String text) {
        if (!checkText(text).isEmpty()) {
            return null;
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            out.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return out;
    }
}

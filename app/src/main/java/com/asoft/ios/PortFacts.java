package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The facts of one port request: named sections of lines, in the order they were added. A line goes in through {@link #add},
 * which asks {@link PortFilter} first, so a line about the owner or the unit cannot get into the facts (only the count of those
 * dropped is kept). {@link #lines()} is the text that is shown to the user and packed into the issue: a "[section]" line, then
 * the section's lines. {@link #parse} reads that text back (it does not filter: it reads what a request wrote). Pure. Covered
 * by PortFactsTest and PortRequestTest.
 */
final class PortFacts {
    static final String HEADER = "# asoft port request, format 1";

    /** The sections, in the order a request writes them. */
    static final String REQUEST = "request", PHONE = "phone", HOST = "host", ROOT = "root", CPU = "cpu", THERMAL = "thermal",
            INPUT = "input", DISPLAY = "display", GPU = "gpu", HAL = "hal", INIT = "init", NODES = "nodes", RADIO = "radio",
            WIFI = "wifi";

    private final Map<String, List<String>> sections = new LinkedHashMap<>();
    private int dropped;

    /** Adds @line to @section unless the privacy filter refuses it; true when it was added. */
    boolean add(String section, String line) {
        if (!PortFilter.passes(line) || !PortFilter.passes(section)) {
            dropped++;
            return false;
        }
        List<String> l = sections.get(section);
        if (l == null) {
            l = new ArrayList<>();
            sections.put(section, l);
        }
        l.add(line);
        return true;
    }

    /** The count of lines the privacy filter refused (what they said is not kept). */
    int dropped() {
        return dropped;
    }

    /** The lines of @section; empty when there is none. */
    List<String> section(String name) {
        List<String> l = sections.get(name);
        return l == null ? Collections.<String>emptyList() : Collections.unmodifiableList(l);
    }

    boolean has(String name) {
        return sections.containsKey(name);
    }

    List<String> names() {
        return new ArrayList<>(sections.keySet());
    }

    /** The value of the first "key=value" line of @section; null when there is none. */
    String get(String section, String key) {
        String prefix = key + "=";
        for (String l : section(section)) {
            if (l.startsWith(prefix)) {
                return l.substring(prefix.length());
            }
        }
        return null;
    }

    /** The same facts with @section's lines replaced by @lines (put last when it was not there; removed when @lines is empty). */
    PortFacts with(String section, List<String> lines) {
        PortFacts f = new PortFacts();
        f.dropped = dropped;
        for (Map.Entry<String, List<String>> e : sections.entrySet()) {
            if (!e.getKey().equals(section)) {
                f.sections.put(e.getKey(), new ArrayList<>(e.getValue()));
            } else if (lines != null && !lines.isEmpty()) {
                f.sections.put(section, new ArrayList<>(lines));
            }
        }
        if (!sections.containsKey(section) && lines != null && !lines.isEmpty()) {
            f.sections.put(section, new ArrayList<>(lines));
        }
        return f;
    }

    /** The same facts with only the sections named, in the order they have. */
    PortFacts only(String... names) {
        java.util.List<String> keep = java.util.Arrays.asList(names);
        PortFacts f = new PortFacts();
        f.dropped = dropped;
        for (Map.Entry<String, List<String>> e : sections.entrySet()) {
            if (keep.contains(e.getKey())) {
                f.sections.put(e.getKey(), new ArrayList<>(e.getValue()));
            }
        }
        return f;
    }

    /** The text: the header, then every section as "[name]" and its lines. */
    List<String> lines() {
        List<String> out = new ArrayList<>();
        out.add(HEADER);
        for (Map.Entry<String, List<String>> e : sections.entrySet()) {
            out.add("[" + e.getKey() + "]");
            out.addAll(e.getValue());
        }
        return out;
    }

    /** What {@link #lines()} gave, read back. Lines before the first "[section]" other than the header are refused. */
    static PortFacts parse(List<String> lines) {
        PortFacts f = new PortFacts();
        String current = null;
        for (String l : lines) {
            if (l.equals(HEADER) || l.isEmpty()) {
                continue;
            }
            if (l.startsWith("[") && l.endsWith("]")) {
                current = l.substring(1, l.length() - 1);
                if (!f.sections.containsKey(current)) {
                    f.sections.put(current, new ArrayList<String>());
                }
            } else if (current == null) {
                throw new IllegalArgumentException("a line before the first section: " + l);
            } else {
                f.sections.get(current).add(l);
            }
        }
        return f;
    }
}

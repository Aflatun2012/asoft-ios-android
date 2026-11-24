package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The format of a port file, read from ports/schema/port-1.toml (which says how it is laid out), and the check of a parsed
 * file against it: every table and key it has is one the format names, every required one is there, and each value has
 * the type, the words, the size and the shape the format gives it. Pure. Covered by PortSchemaTest.
 */
final class PortSchema {
    /** One key of the format. */
    static final class Field {
        final String table;
        final String key;
        final String type;
        final boolean required;
        final List<Object> values;
        final Long min;
        final Long max;
        final Long itemMin;
        final Long itemMax;
        final Pattern pattern;

        Field(String table, String key, Map<String, Object> spec) {
            this.table = table;
            this.key = key;
            for (String k : spec.keySet()) {
                if (!ALLOWED.contains(k)) {
                    throw new IllegalArgumentException("[" + table + "." + key + "] has the unknown setting " + k);
                }
            }
            Object t = spec.get("type");
            if (!(t instanceof String) || !TYPES.contains(t)) {
                throw new IllegalArgumentException("[" + table + "." + key + "] has no type of string, int, strings, ints");
            }
            type = (String) t;
            required = Boolean.TRUE.equals(spec.get("required"));
            values = spec.get("values") instanceof List ? castList(spec.get("values")) : null;
            min = number(spec, "min");
            max = number(spec, "max");
            itemMin = number(spec, "item_min");
            itemMax = number(spec, "item_max");
            Object p = spec.get("pattern");
            pattern = p instanceof String ? Pattern.compile((String) p) : null;
        }

        private static Long number(Map<String, Object> spec, String name) {
            Object v = spec.get(name);
            return v instanceof Long ? (Long) v : null;
        }

        @SuppressWarnings("unchecked")
        private static List<Object> castList(Object o) {
            return (List<Object>) o;
        }
    }

    private static final List<String> TYPES = java.util.Arrays.asList("string", "int", "strings", "ints");
    private static final List<String> ALLOWED = java.util.Arrays.asList("type", "required", "values", "min", "max", "item_min",
            "item_max", "pattern");

    /** Table name to whether the table must be there. */
    final Map<String, Boolean> tables = new LinkedHashMap<>();
    /** Table name to its keys. */
    final Map<String, Map<String, Field>> fields = new LinkedHashMap<>();

    /** Reads the schema file's text; throws IllegalArgumentException when the schema itself is wrong. */
    static PortSchema parse(String text) {
        PortToml.Doc doc = PortToml.parse(text);
        PortSchema s = new PortSchema();
        Map<String, Object> declared = doc.table("tables");
        if (declared == null || declared.isEmpty()) {
            throw new IllegalArgumentException("the schema has no [tables]");
        }
        for (Map.Entry<String, Object> t : declared.entrySet()) {
            if (!(t.getValue() instanceof Boolean)) {
                throw new IllegalArgumentException("[tables] " + t.getKey() + " is true or false");
            }
            s.tables.put(t.getKey(), (Boolean) t.getValue());
            s.fields.put(t.getKey(), new LinkedHashMap<String, Field>());
        }
        for (Map.Entry<String, Map<String, Object>> e : doc.tables.entrySet()) {
            String name = e.getKey();
            if (name.isEmpty() || name.equals("tables")) {
                if (name.isEmpty() && !e.getValue().isEmpty()) {
                    throw new IllegalArgumentException("the schema has keys outside any table");
                }
                continue;
            }
            int dot = name.indexOf('.');
            if (dot <= 0 || dot == name.length() - 1) {
                throw new IllegalArgumentException("[" + name + "] is not [table.key]");
            }
            String table = name.substring(0, dot), key = name.substring(dot + 1);
            Map<String, Field> into = s.fields.get(table);
            if (into == null) {
                throw new IllegalArgumentException("[" + name + "]: the table " + table + " is not in [tables]");
            }
            into.put(key, new Field(table, key, e.getValue()));
        }
        return s;
    }

    /** What is wrong with @doc under this format, one sentence each; empty when nothing is. */
    List<String> check(PortToml.Doc doc) {
        List<String> bad = new ArrayList<>();
        Map<String, Object> root = doc.table("");
        if (root != null && !root.isEmpty()) {
            bad.add("keys before the first table: " + String.join(", ", root.keySet()) + " (they belong in a table)");
        }
        for (String name : doc.tables.keySet()) {
            if (!name.isEmpty() && !tables.containsKey(name)) {
                bad.add("[" + name + "] is not a table of this format");
            }
        }
        for (Map.Entry<String, Boolean> t : tables.entrySet()) {
            Map<String, Object> got = doc.table(t.getKey());
            Map<String, Field> known = fields.get(t.getKey());
            if (got == null) {
                if (t.getValue()) {
                    bad.add("[" + t.getKey() + "] is missing");
                }
                continue;
            }
            for (String key : got.keySet()) {
                if (!known.containsKey(key)) {
                    bad.add("[" + t.getKey() + "] " + key + " is not a key of this format");
                }
            }
            for (Field f : known.values()) {
                Object v = got.get(f.key);
                if (v == null) {
                    if (f.required) {
                        bad.add("[" + f.table + "] " + f.key + " is missing");
                    }
                    continue;
                }
                checkValue(f, v, bad);
            }
        }
        return bad;
    }

    private static void checkValue(Field f, Object v, List<String> bad) {
        String at = "[" + f.table + "] " + f.key;
        boolean list = f.type.equals("strings") || f.type.equals("ints");
        boolean ints = f.type.equals("int") || f.type.equals("ints");
        if (list != (v instanceof List)) {
            bad.add(at + " is " + (list ? "a list" : "not a list") + " in this format");
            return;
        }
        if (!list) {
            checkOne(f, at, v, ints, bad);
            if (v instanceof Long && f.min != null && (Long) v < f.min) {
                bad.add(at + " is " + v + ", at least " + f.min + " is needed");
            }
            if (v instanceof Long && f.max != null && (Long) v > f.max) {
                bad.add(at + " is " + v + ", at most " + f.max + " is allowed");
            }
            if (v instanceof String && f.min != null && ((String) v).length() < f.min) {
                bad.add(at + " is shorter than " + f.min + " characters");
            }
            if (v instanceof String && f.max != null && ((String) v).length() > f.max) {
                bad.add(at + " is longer than " + f.max + " characters");
            }
            return;
        }
        List<?> items = (List<?>) v;
        if (f.min != null && items.size() < f.min) {
            bad.add(at + " has " + items.size() + " items, at least " + f.min + " are needed");
        }
        if (f.max != null && items.size() > f.max) {
            bad.add(at + " has " + items.size() + " items, at most " + f.max + " are allowed");
        }
        for (Object item : items) {
            checkOne(f, at, item, ints, bad);
            if (item instanceof Long && f.itemMin != null && (Long) item < f.itemMin) {
                bad.add(at + " has " + item + ", at least " + f.itemMin + " is needed");
            }
            if (item instanceof Long && f.itemMax != null && (Long) item > f.itemMax) {
                bad.add(at + " has " + item + ", at most " + f.itemMax + " is allowed");
            }
        }
    }

    /** One value: its type, the words allowed and the shape. */
    private static void checkOne(Field f, String at, Object v, boolean wantsInt, List<String> bad) {
        if (wantsInt ? !(v instanceof Long) : !(v instanceof String)) {
            bad.add(at + " is " + (wantsInt ? "a whole number" : "a string") + " in this format");
            return;
        }
        if (f.values != null && !f.values.contains(v)) {
            bad.add(at + ": " + (v instanceof String ? "\"" + v + "\"" : v) + " is not one of " + describe(f.values));
        }
        if (f.pattern != null && v instanceof String && !f.pattern.matcher((String) v).matches()) {
            bad.add(at + ": \"" + v + "\" does not have the shape " + f.pattern.pattern());
        }
    }

    private static String describe(List<Object> values) {
        List<String> words = new ArrayList<>();
        for (Object o : values) {
            words.add(String.valueOf(o));
        }
        return String.join(", ", words);
    }
}

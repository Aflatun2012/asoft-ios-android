package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The format of a port file, read from ports/schema/port-1.toml (which says how it is laid out), and the check of a parsed
 * file against it: every table and key it has is one the format names, every required one is there, and each value has
 * the type, the words, the size, the shape and the order the format gives it. A device file (a phone's port) and a layer
 * file (what several phones share) are held to the same keys; the tables of scope "both" are the data the rooted mode's
 * engine and scripts read, and each key of them has a role (what it is for) and a default. Pure. Covered by PortSchemaTest.
 */
final class PortSchema {
    /** Which kind of file is being checked. */
    enum Kind { DEVICE, LAYER }

    /** What a key of a data table is for. A write role names something root writes to, so it must say where (a pattern). */
    static final List<String> ROLES = Collections.unmodifiableList(Arrays.asList("id", "number", "limit", "zone-type",
            "input-name", "service-name", "package-name", "device-node", "hal-select", "read-temp", "read-node", "read-dir",
            "write-limit", "write-switch", "write-restore", "write-feed"));
    static final List<String> WRITE_ROLES = Collections.unmodifiableList(Arrays.asList("write-limit", "write-switch",
            "write-restore", "write-feed"));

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
        /** What it is for (a data table's keys only). */
        final String role;
        /** The value when no file gives the key; null for keys that have none. */
        final Object defaultValue;
        final String order;
        final String review;
        /** True for a key of a table of scope both: the strings may not hold .. or //. */
        final boolean data;

        Field(String table, String key, Map<String, Object> spec, boolean data) {
            this.table = table;
            this.key = key;
            this.data = data;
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
            Object r = spec.get("role");
            role = r instanceof String ? (String) r : null;
            defaultValue = spec.get("default");
            Object o = spec.get("order");
            order = o instanceof String ? (String) o : null;
            Object v = spec.get("review");
            review = v instanceof String ? (String) v : null;
            if (role != null && !ROLES.contains(role)) {
                throw new IllegalArgumentException("[" + table + "." + key + "] has the role " + role + ", not one of "
                        + String.join(", ", ROLES));
            }
            if (order != null && !Arrays.asList("asc", "strict", "desc").contains(order)) {
                throw new IllegalArgumentException("[" + table + "." + key + "] order is asc, strict or desc");
            }
            if (order != null && !type.equals("ints") && !type.equals("strings")) {
                throw new IllegalArgumentException("[" + table + "." + key + "] has an order but is not a list");
            }
        }

        boolean isList() {
            return type.equals("strings") || type.equals("ints");
        }

        boolean isInt() {
            return type.equals("int") || type.equals("ints");
        }

        boolean writes() {
            return role != null && WRITE_ROLES.contains(role);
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

    private static final List<String> TYPES = Arrays.asList("string", "int", "strings", "ints");
    private static final List<String> ALLOWED = Arrays.asList("type", "required", "values", "min", "max", "item_min",
            "item_max", "pattern", "role", "default", "order", "review");
    private static final List<String> SCOPES = Arrays.asList("device", "layer", "both");

    /** Table name to whether the table must be there (in a file of the kind its scope names). */
    final Map<String, Boolean> tables = new LinkedHashMap<>();
    /** Table name to its scope: device, layer or both. */
    final Map<String, String> scopes = new LinkedHashMap<>();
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
            s.scopes.put(t.getKey(), "device");
            s.fields.put(t.getKey(), new LinkedHashMap<String, Field>());
        }
        Map<String, Object> scope = doc.table("scope");
        if (scope != null) {
            for (Map.Entry<String, Object> e : scope.entrySet()) {
                if (!s.tables.containsKey(e.getKey())) {
                    throw new IllegalArgumentException("[scope] " + e.getKey() + " is not a table of [tables]");
                }
                if (!(e.getValue() instanceof String) || !SCOPES.contains(e.getValue())) {
                    throw new IllegalArgumentException("[scope] " + e.getKey() + " is device, layer or both");
                }
                s.scopes.put(e.getKey(), (String) e.getValue());
            }
        }
        for (Map.Entry<String, Map<String, Object>> e : doc.tables.entrySet()) {
            String name = e.getKey();
            if (name.isEmpty() || name.equals("tables") || name.equals("scope")) {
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
            into.put(key, new Field(table, key, e.getValue(), s.scopes.get(table).equals("both")));
        }
        s.checkData();
        return s;
    }

    /** The rules a data table's keys must obey themselves: a role, a default that passes the key's own check, a pattern for a write role. */
    private void checkData() {
        for (String table : dataTables()) {
            for (Field f : fields.get(table).values()) {
                String at = "[" + table + "." + f.key + "]";
                if (f.role == null) {
                    throw new IllegalArgumentException(at + " has no role");
                }
                if (f.writes() && f.pattern == null) {
                    throw new IllegalArgumentException(at + " has the write role " + f.role + " but no pattern that says where");
                }
                if (f.defaultValue == null) {
                    throw new IllegalArgumentException(at + " has no default");
                }
                List<String> bad = new ArrayList<>();
                checkValue(f, f.defaultValue, bad);
                if (!bad.isEmpty()) {
                    throw new IllegalArgumentException(at + " has a default that its own rules refuse: " + bad.get(0));
                }
            }
        }
    }

    /** The tables of scope both, in the order of [tables]. */
    List<String> dataTables() {
        List<String> out = new ArrayList<>();
        for (String t : tables.keySet()) {
            if (scopes.get(t).equals("both")) {
                out.add(t);
            }
        }
        return out;
    }

    /** What is wrong with @doc as a device file under this format, one sentence each; empty when nothing is. */
    List<String> check(PortToml.Doc doc) {
        return check(doc, Kind.DEVICE);
    }

    /** What is wrong with @doc as a file of the kind @kind under this format, one sentence each; empty when nothing is. */
    List<String> check(PortToml.Doc doc, Kind kind) {
        List<String> bad = new ArrayList<>();
        Map<String, Object> root = doc.table("");
        if (root != null && !root.isEmpty()) {
            bad.add("keys before the first table: " + String.join(", ", root.keySet()) + " (they belong in a table)");
        }
        String mine = kind == Kind.DEVICE ? "device" : "layer";
        for (String name : doc.tables.keySet()) {
            if (name.isEmpty()) {
                continue;
            }
            String scope = scopes.get(name);
            if (scope == null) {
                bad.add("[" + name + "] is not a table of this format");
            } else if (!scope.equals("both") && !scope.equals(mine)) {
                bad.add("[" + name + "] is only for a " + scope + " file");
            }
        }
        for (Map.Entry<String, Boolean> t : tables.entrySet()) {
            String scope = scopes.get(t.getKey());
            if (!scope.equals("both") && !scope.equals(mine)) {
                continue;
            }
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

    /** Whether @v (a value of @f) is looser than the key's default and so needs the file's reviewed word; false for a key with no review word. */
    static boolean looser(Field f, Object v) {
        if (f.review == null || f.defaultValue == null) {
            return false;
        }
        if (v instanceof Long && f.defaultValue instanceof Long) {
            return (Long) v > (Long) f.defaultValue;
        }
        if (v instanceof List && f.defaultValue instanceof List) {
            List<?> a = (List<?>) v, b = (List<?>) f.defaultValue;
            for (int i = 0; i < a.size() && i < b.size(); i++) {
                if (a.get(i) instanceof Long && b.get(i) instanceof Long && (Long) a.get(i) > (Long) b.get(i)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void checkValue(Field f, Object v, List<String> bad) {
        String at = "[" + f.table + "] " + f.key;
        boolean list = f.isList();
        boolean ints = f.isInt();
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
        int before = bad.size();
        for (Object item : items) {
            checkOne(f, at, item, ints, bad);
            if (item instanceof Long && f.itemMin != null && (Long) item < f.itemMin) {
                bad.add(at + " has " + item + ", at least " + f.itemMin + " is needed");
            }
            if (item instanceof Long && f.itemMax != null && (Long) item > f.itemMax) {
                bad.add(at + " has " + item + ", at most " + f.itemMax + " is allowed");
            }
        }
        if (f.order != null && bad.size() == before) {
            checkOrder(f, at, items, bad);
        }
    }

    /** The items of a list that has an order: integers by value, strings by their place in the allowed words or by the number before the first colon. */
    private static void checkOrder(Field f, String at, List<?> items, List<String> bad) {
        double prev = 0;
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            double now;
            if (item instanceof Long) {
                now = (Long) item;
            } else if (f.values != null) {
                now = f.values.indexOf(item);
            } else {
                String s = (String) item;
                int colon = s.indexOf(':');
                try {
                    now = Double.parseDouble(colon < 0 ? s : s.substring(0, colon));
                } catch (NumberFormatException e) {
                    bad.add(at + ": \"" + s + "\" has no number to put in order");
                    return;
                }
            }
            if (i > 0) {
                boolean right = f.order.equals("strict") ? now > prev : f.order.equals("asc") ? now >= prev : now <= prev;
                if (!right) {
                    bad.add(at + " is not in order (" + (f.order.equals("strict") ? "each item above the one before"
                            : f.order.equals("asc") ? "no item below the one before" : "no item above the one before") + ")");
                    return;
                }
            }
            prev = now;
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
        if (f.data && v instanceof String && (((String) v).contains("..") || ((String) v).contains("//"))) {
            bad.add(at + ": \"" + v + "\" holds .. or //");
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

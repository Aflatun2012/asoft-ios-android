package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A layer file of ports/: the part of the rooted mode's data that several phones share, one file for a maker's ROM
 * (vendor/&lt;name&gt;/rom.toml) or a SoC family (soc/&lt;name&gt;/_family.toml), later GPU and modem families. It holds a
 * [layer] table and the data tables of the format, nothing of a phone (no [match], no [status]). A port names the layers it
 * takes values from in its [port] uses; the value of a key is the phone's own, else the vendor layer's, then the SoC
 * layer's, the GPU layer's, the modem layer's, then the schema's default. Pure. Covered by PortLayerTest.
 */
final class PortLayer {
    /** The kinds in the order that decides which layer wins (first wins). */
    static final List<String> KINDS = Collections.unmodifiableList(Arrays.asList("vendor", "soc", "gpu", "modem"));

    /** The file's path under ports/ ("vendor/samsung-oneui/rom.toml"). */
    final String path;
    /** The path without .toml: what a port's uses names. */
    final String id;
    final String kind;
    final String about;
    /** The data tables the file has (table to key to value), in file order. */
    final Map<String, Map<String, Object>> tables;

    /** The result of reading one layer file: the layer, or what is wrong with it. */
    static final class Result {
        final PortLayer layer;
        final List<String> problems;

        Result(PortLayer layer, List<String> problems) {
            this.layer = layer;
            this.problems = Collections.unmodifiableList(problems);
        }
    }

    private PortLayer(String path, String kind, String about, Map<String, Map<String, Object>> tables) {
        this.path = path;
        this.id = path.substring(0, path.length() - ".toml".length());
        this.kind = kind;
        this.about = about;
        this.tables = tables;
    }

    /** True when @path has the shape of a layer file's place: kind/name/file.toml with a kind that is one of KINDS. */
    static boolean isLayerPath(String path) {
        String[] parts = path.split("/");
        return parts.length == 3 && KINDS.contains(parts[0]) && parts[2].endsWith(".toml");
    }

    /** Reads @text as the layer file at @path under @schema. */
    static Result parse(String path, String text, PortSchema schema) {
        List<String> bad = new ArrayList<>();
        PortToml.Doc doc;
        try {
            doc = PortToml.parse(text);
        } catch (IllegalArgumentException e) {
            bad.add(e.getMessage());
            return new Result(null, bad);
        }
        bad.addAll(schema.check(doc, PortSchema.Kind.LAYER));
        if (!bad.isEmpty()) {
            return new Result(null, bad);
        }
        String[] parts = path.split("/");
        String kind = (String) doc.table("layer").get("kind");
        if (!isLayerPath(path)) {
            bad.add("the file is " + path + ", not <kind>/<name>/<file>.toml with a kind of " + String.join(", ", KINDS));
        } else if (!parts[0].equals(kind)) {
            bad.add("the folder says " + parts[0] + " but [layer] kind is " + kind);
        }
        if (!bad.isEmpty()) {
            return new Result(null, bad);
        }
        Map<String, Map<String, Object>> data = new LinkedHashMap<>();
        for (String table : schema.dataTables()) {
            if (doc.table(table) != null) {
                data.put(table, doc.table(table));
            }
        }
        return new Result(new PortLayer(path, kind, (String) doc.table("layer").get("about"), data), bad);
    }
}

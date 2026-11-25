package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The ports the rooted mode has: every port file under ports/ that reads without a problem. The app's own list is made
 * from PortData (the files of the repository's ports/ folder, put into the build by app/build.gradle), so the gate and the
 * files cannot differ. A file with a problem is left out and named in {@link #problems}; the other phones are not
 * affected (a layer file with a problem takes away the phones that use it, and only those). Pure. Covered by PortCatalogTest.
 */
final class PortCatalog {
    final List<PortFile> ports;
    final List<String> problems;

    private PortCatalog(List<PortFile> ports, List<String> problems) {
        this.ports = Collections.unmodifiableList(ports);
        this.problems = Collections.unmodifiableList(problems);
    }

    private static PortCatalog builtin;

    /** The ports of this build. */
    static synchronized PortCatalog builtin() {
        if (builtin == null) {
            Map<String, String> files = new TreeMap<>();
            for (String[] f : PortData.FILES) {
                files.put(f[0], f[1]);
            }
            builtin = of(PortData.SCHEMA, files);
        }
        return builtin;
    }

    /** The ports in @files (path under ports/ to text), by the schema text @schema, in the order of their paths. */
    static PortCatalog of(String schemaText, Map<String, String> files) {
        List<PortFile> ports = new ArrayList<>();
        List<String> bad = new ArrayList<>();
        PortSchema schema;
        try {
            schema = PortSchema.parse(schemaText);
        } catch (IllegalArgumentException e) {
            bad.add("the schema: " + e.getMessage());
            return new PortCatalog(ports, bad);
        }
        // the layer files first: a port takes values from them
        Map<String, PortLayer> layers = new TreeMap<>();
        for (Map.Entry<String, String> f : new TreeMap<>(files).entrySet()) {
            if (f.getKey().startsWith("device/")) {
                continue;
            }
            if (!PortLayer.isLayerPath(f.getKey())) {
                bad.add(f.getKey() + ": the file is not in a place the format knows (device/<maker>/<device>/port.toml, or <kind>/<name>/<file>.toml)");
                continue;
            }
            PortLayer.Result r = PortLayer.parse(f.getKey(), f.getValue(), schema);
            for (String p : r.problems) {
                bad.add(f.getKey() + ": " + p);
            }
            if (r.layer != null) {
                layers.put(r.layer.id, r.layer);
            }
        }
        for (Map.Entry<String, String> f : new TreeMap<>(files).entrySet()) {
            if (!f.getKey().startsWith("device/")) {
                continue;
            }
            PortFile.Result r = PortFile.parse(f.getKey(), f.getValue(), schema, layers);
            for (String p : r.problems) {
                bad.add(f.getKey() + ": " + p);
            }
            if (r.port == null) {
                continue;
            }
            PortFile clash = clashWith(ports, r.port);
            if (clash != null) {
                bad.add(f.getKey() + ": it matches the same phone as " + clash.path + ", which came first");
                continue;
            }
            ports.add(r.port);
        }
        return new PortCatalog(ports, bad);
    }

    /** A port already taken that would also accept a phone this one accepts; null when there is none. */
    private static PortFile clashWith(List<PortFile> taken, PortFile port) {
        for (PortFile other : taken) {
            if (!other.device.equals(port.device) || !other.soc.equals(port.soc)) {
                continue;
            }
            for (String a : other.modelPrefixes) {
                for (String b : port.modelPrefixes) {
                    if (a.startsWith(b) || b.startsWith(a)) {
                        return other;
                    }
                }
            }
        }
        return null;
    }

    /** The port that takes @phone (model starts with a prefix, device and SoC the same); null when none does. */
    PortFile find(RootedDevice.Phone phone) {
        if (phone == null) {
            return null;
        }
        for (PortFile p : ports) {
            for (String prefix : p.modelPrefixes) {
                if (phone.model.startsWith(prefix) && phone.device.equals(p.device) && phone.soc.equals(p.soc)) {
                    return p;
                }
            }
        }
        return null;
    }

    /**
     * The lines of the phone list in the session script, "&lt;model prefix&gt; &lt;device&gt; &lt;SoC&gt;" one per prefix, in
     * the order of the port files' paths.
     */
    List<String> devicesBlock() {
        List<String> lines = new ArrayList<>();
        for (PortFile p : ports) {
            for (String prefix : p.modelPrefixes) {
                lines.add(prefix + " " + p.device + " " + p.soc);
            }
        }
        return lines;
    }
}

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
 * affected (a layer file with a problem takes away the phones that use it, and only those).
 *
 * Ports read from GitHub (PortBundle, kept by PortBundleStore) are added by {@link #merged}: every file of the bundle is read
 * with the build's own schema, never one from the network; one that does not read is left out and named in the problems. A
 * fetched port is used when the build has no port for that phone's folder, or when its [port] revision is higher than the
 * build's port of the same folder; otherwise the build's own stays. It is resolved against the bundle's layer files (the
 * build's layer where the bundle has none of that name); a build port is resolved against the build's layers, as before. A
 * fetched port that carries `reviewed = ["thermal"]` is refused (a maintainer's review of looser temperature steps belongs
 * to a build), and one of a format this build does not read says to update the app ({@link #refusalFor}). Pure. Covered by
 * PortCatalogTest and PortCatalogMergeTest.
 */
final class PortCatalog {
    /** What to tell the person when the fetched port for their phone is of a format this build does not read. */
    static final String UPDATE_THE_APP = "A port for this phone is on GitHub, in a format this version of the app does not read: update the app.";
    /** ... and when it needs a review that only comes with a build. */
    static final String NEEDS_A_BUILD = "A port for this phone is on GitHub, but it needs a version of the app that carries it.";

    final List<PortFile> ports;
    final List<String> problems;
    private final List<Refusal> refusals;

    /** A fetched port that was refused for a reason a person can act on (update the app), for the phone its [match] names. */
    private static final class Refusal {
        final String device;
        final String soc;
        final String text;

        Refusal(String device, String soc, String text) {
            this.device = device;
            this.soc = soc;
            this.text = text;
        }
    }

    private PortCatalog(List<PortFile> ports, List<String> problems) {
        this(ports, problems, new ArrayList<Refusal>());
    }

    private PortCatalog(List<PortFile> ports, List<String> problems, List<Refusal> refusals) {
        this.ports = Collections.unmodifiableList(ports);
        this.problems = Collections.unmodifiableList(problems);
        this.refusals = refusals;
    }

    private static PortCatalog builtin;
    private static PortCatalog current;
    private static Map<String, String> fetchedFiles;
    private static long fetchedAt;

    /** The files of this build's ports/ (path under ports/ to text). */
    private static Map<String, String> buildFiles() {
        Map<String, String> files = new TreeMap<>();
        for (String[] f : PortData.FILES) {
            files.put(f[0], f[1]);
        }
        return files;
    }

    /** The ports of this build alone. */
    static synchronized PortCatalog builtin() {
        if (builtin == null) {
            builtin = of(PortData.SCHEMA, buildFiles());
        }
        return builtin;
    }

    /** The ports the app uses now: the build's, and the ones read from GitHub that {@link #merged} takes (see {@link #useFetched}). */
    static synchronized PortCatalog current() {
        if (current == null) {
            current = fetchedFiles == null ? builtin() : merged(PortData.SCHEMA, buildFiles(), fetchedFiles, fetchedAt);
        }
        return current;
    }

    /**
     * Sets the files of the bundle the app last read from GitHub and when (epoch milliseconds, above 0); null files: none.
     * What {@link #current} answers changes with it.
     */
    static synchronized void useFetched(Map<String, String> files, long at) {
        fetchedFiles = files == null || files.isEmpty() || at <= 0 ? null : new TreeMap<>(files);
        fetchedAt = fetchedFiles == null ? 0 : at;
        current = null;
    }

    /** When the bundle in use was read from GitHub (epoch milliseconds); 0 when none is in use. */
    static synchronized long fetchedAtNow() {
        return fetchedFiles == null ? 0 : fetchedAt;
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
        Map<String, PortLayer> layers = readLayers(schema, files, "", bad);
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

    /** The layer files among @files that read under @schema, by id; what is wrong with the others goes to @bad, each line after @from. */
    private static Map<String, PortLayer> readLayers(PortSchema schema, Map<String, String> files, String from, List<String> bad) {
        Map<String, PortLayer> layers = new TreeMap<>();
        for (Map.Entry<String, String> f : new TreeMap<>(files).entrySet()) {
            if (f.getKey().startsWith("device/")) {
                continue;
            }
            if (!PortLayer.isLayerPath(f.getKey())) {
                bad.add(from + f.getKey() + ": the file is not in a place the format knows (device/<maker>/<device>/port.toml, or <kind>/<name>/<file>.toml)");
                continue;
            }
            PortLayer.Result r = PortLayer.parse(f.getKey(), f.getValue(), schema);
            for (String p : r.problems) {
                bad.add(from + f.getKey() + ": " + p);
            }
            if (r.layer != null) {
                layers.put(r.layer.id, r.layer);
            }
        }
        return layers;
    }

    /**
     * The ports of @buildFiles with the ones of @fetched (the files of a bundle, read from GitHub at @at, epoch milliseconds,
     * above 0) that the rules in the class comment take. Both are read by the build's schema @schemaText.
     */
    static PortCatalog merged(String schemaText, Map<String, String> buildFiles, Map<String, String> fetched, long at) {
        PortCatalog base = of(schemaText, buildFiles);
        if (fetched == null || fetched.isEmpty() || at <= 0) {
            return base;
        }
        PortSchema schema;
        try {
            schema = PortSchema.parse(schemaText);
        } catch (IllegalArgumentException e) {
            return base;
        }
        final String from = "GitHub: ";
        List<String> bad = new ArrayList<>(base.problems);
        List<Refusal> refusals = new ArrayList<>();
        Map<String, PortLayer> layers = readLayers(schema, buildFiles, "", new ArrayList<String>());
        layers.putAll(readLayers(schema, fetched, from, bad));
        List<PortFile> ports = new ArrayList<>(base.ports);
        for (Map.Entry<String, String> f : new TreeMap<>(fetched).entrySet()) {
            String path = f.getKey();
            if (!path.startsWith("device/")) {
                continue;
            }
            if (!PortBundle.isBundlePath(path)) {
                bad.add(from + path + ": the file is not in a place the format knows");
                continue;
            }
            if (formatIsNewer(f.getValue())) {
                bad.add(from + path + ": a format this build does not read; the app needs an update");
                refusals.add(refusal(f.getValue(), UPDATE_THE_APP));
                continue;
            }
            PortFile.Result r = PortFile.parse(path, f.getValue(), schema, layers, at);
            for (String p : r.problems) {
                bad.add(from + path + ": " + p);
            }
            PortFile port = r.port;
            if (port == null) {
                continue;
            }
            if (port.reviewed.contains("thermal")) {
                bad.add(from + path + ": it carries reviewed = [\"thermal\"], which only a build may carry; this port needs a version of the app that carries it");
                refusals.add(new Refusal(port.device, port.soc, NEEDS_A_BUILD));
                continue;
            }
            PortFile own = byPath(ports, path);
            if (own != null && port.revision <= own.revision) {
                continue;
            }
            List<PortFile> others = new ArrayList<>(ports);
            if (own != null) {
                others.remove(own);
            }
            PortFile clash = clashWith(others, port);
            if (clash != null) {
                bad.add(from + path + ": it matches the same phone as " + clash.path + ", which came first");
                continue;
            }
            others.add(port);
            ports = others;
        }
        Collections.sort(ports, new java.util.Comparator<PortFile>() {
            @Override
            public int compare(PortFile a, PortFile b) {
                return a.path.compareTo(b.path);
            }
        });
        return new PortCatalog(ports, bad, refusals);
    }

    private static PortFile byPath(List<PortFile> ports, String path) {
        for (PortFile p : ports) {
            if (p.path.equals(path)) {
                return p;
            }
        }
        return null;
    }

    /** True when the text's [port] format is a whole number above the one this build reads. */
    private static boolean formatIsNewer(String text) {
        try {
            Map<String, Object> port = PortToml.parse(text).table("port");
            Object format = port == null ? null : port.get("format");
            return format instanceof Long && (Long) format > 1;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The phone a file's [match] names, with @text; a file that cannot be read that far names no phone. */
    private static Refusal refusal(String fileText, String text) {
        try {
            Map<String, Object> m = PortToml.parse(fileText).table("match");
            if (m != null && m.get("device") instanceof String && m.get("soc") instanceof String) {
                return new Refusal((String) m.get("device"), (String) m.get("soc"), text);
            }
        } catch (IllegalArgumentException e) {
            // names no phone
        }
        return new Refusal("", "", text);
    }

    /**
     * What to tell a person on @phone whose port came from GitHub and was refused for a reason they can act on (the app needs
     * an update, or a build must carry it); null when no such port names this phone's device and SoC.
     */
    String refusalFor(RootedDevice.Phone phone) {
        if (phone == null) {
            return null;
        }
        for (Refusal r : refusals) {
            if (!r.device.isEmpty() && r.device.equals(phone.device) && r.soc.equals(phone.soc)) {
                return r.text;
            }
        }
        return null;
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

package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;

/** The repository's ports/ folder as the JVM tests read it (from app/ the tests run in, or from the repository's root). */
final class PortFiles {
    private PortFiles() {
    }

    static File dir() {
        for (String p : new String[] {"../ports", "ports", "../../ports"}) {
            File f = new File(p);
            if (new File(f, "schema/port-1.toml").isFile()) {
                return f;
            }
        }
        throw new IllegalStateException("ports/ not found from " + new File(".").getAbsolutePath());
    }

    /** The text of a file under ports/, with LF line ends. */
    static String text(String rel) throws IOException {
        return new String(Files.readAllBytes(new File(dir(), rel).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    static String schema() throws IOException {
        return text("schema/port-1.toml");
    }

    /** Every port file and layer file of ports/ (the schema and flags.json are not): path under ports/ to text. */
    static Map<String, String> all() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (String top : new String[] {"device", "vendor", "soc", "gpu", "modem"}) {
            collect(new File(dir(), top), top, out);
        }
        return out;
    }

    /** The port files of ports/device. */
    static Map<String, String> devices() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, String> e : all().entrySet()) {
            if (e.getKey().startsWith("device/")) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** The layer files of ports/ (vendor, soc, gpu, modem). */
    static Map<String, String> layers() throws IOException {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, String> e : all().entrySet()) {
            if (!e.getKey().startsWith("device/")) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** The layer files of ports/ read under the schema, by id. A layer with a problem fails the test that asks. */
    static Map<String, PortLayer> readLayers(PortSchema schema) throws IOException {
        Map<String, PortLayer> out = new TreeMap<>();
        for (Map.Entry<String, String> e : layers().entrySet()) {
            PortLayer.Result r = PortLayer.parse(e.getKey(), e.getValue(), schema);
            if (r.layer == null) {
                throw new IllegalStateException(e.getKey() + ": " + r.problems);
            }
            out.put(r.layer.id, r.layer);
        }
        return out;
    }

    /** @text as the port file at @path, with the repository's layers and schema. */
    static PortFile.Result parse(String path, String text) throws IOException {
        PortSchema schema = PortSchema.parse(schema());
        return PortFile.parse(path, text, schema, readLayers(schema));
    }

    /** What the S25's port.conf must be: today's values of the names the rooted mode had in its code (the test resource). */
    static String goldenS25() throws IOException {
        try (java.io.InputStream in = PortFiles.class.getResourceAsStream("s25-port.conf")) {
            if (in == null) {
                throw new IllegalStateException("s25-port.conf is not among the test resources");
            }
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) {
                b.write(buf, 0, n);
            }
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void collect(File folder, String rel, Map<String, String> out) throws IOException {
        File[] list = folder.listFiles();
        if (list == null) {
            return;
        }
        for (File f : list) {
            if (f.isDirectory()) {
                collect(f, rel + "/" + f.getName(), out);
            } else if (f.getName().endsWith(".toml")) {
                out.put(rel + "/" + f.getName(), text(rel + "/" + f.getName()));
            }
        }
    }

    /** The S25's port text with @from replaced by @to (it must be there), as a port at the S25's path. */
    static String s25With(String from, String to) throws IOException {
        String base = text("device/samsung/pa3q/port.toml");
        if (!base.contains(from)) {
            throw new IllegalArgumentException("the S25's port has no \"" + from + "\"");
        }
        return base.replace(from, to);
    }
}

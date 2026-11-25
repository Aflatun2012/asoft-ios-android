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

    /** Every port.toml under ports/device: path under ports/ to text. */
    static Map<String, String> all() throws IOException {
        Map<String, String> out = new TreeMap<>();
        collect(new File(dir(), "device"), "device", out);
        return out;
    }

    private static void collect(File folder, String rel, Map<String, String> out) throws IOException {
        File[] list = folder.listFiles();
        if (list == null) {
            return;
        }
        for (File f : list) {
            if (f.isDirectory()) {
                collect(f, rel + "/" + f.getName(), out);
            } else if (f.getName().equals("port.toml")) {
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

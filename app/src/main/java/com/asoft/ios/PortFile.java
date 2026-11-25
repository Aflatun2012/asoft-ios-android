package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One phone's port as a port file gives it (ports/device/<maker>/<device>/port.toml), checked against the format. Immutable.
 * {@link #parse} does the reading and every check; a file with a problem has no PortFile, so a mistake in one file takes
 * away that phone only. Pure. Covered by PortSchemaTest and PortCatalogTest.
 */
final class PortFile {
    static final String[] STATUS_ROWS = {"boot", "touch", "gpu3d", "audio", "wifi", "calls", "sms", "data", "camera", "return"};
    static final String OK = "ok";

    /** The file's path under ports/ ("device/samsung/pa3q/port.toml"). */
    final String path;
    final String name;
    final String maintainer;
    final String tier;
    final String runtime;
    /** The SDK levels it was run on, lowest and highest; 0 and 0 when nobody has run it. */
    final int sdkLow;
    final int sdkHigh;
    /** The maintainer's "broken with this version" reason; null when there is none. */
    final String needsUpdate;
    final List<String> modelPrefixes;
    final String device;
    final String soc;
    final int width;
    final int height;
    final int hz;
    final int scale;
    /** The ten rows of [status] in the order of STATUS_ROWS. */
    final Map<String, String> status;
    /** A few words for some rows. */
    final Map<String, String> notes;

    /** The result of reading one file: the port, or what is wrong with it. */
    static final class Result {
        final PortFile port;
        final List<String> problems;

        Result(PortFile port, List<String> problems) {
            this.port = port;
            this.problems = Collections.unmodifiableList(problems);
        }
    }

    private PortFile(String path, Map<String, Map<String, Object>> t) {
        this.path = path;
        Map<String, Object> p = t.get("port");
        name = (String) p.get("name");
        maintainer = (String) p.get("maintainer");
        tier = (String) p.get("tier");
        runtime = (String) p.get("runtime");
        List<?> sdk = (List<?>) p.get("tested_sdk");
        sdkLow = sdk.isEmpty() ? 0 : ((Long) sdk.get(0)).intValue();
        sdkHigh = sdk.isEmpty() ? 0 : ((Long) sdk.get(1)).intValue();
        needsUpdate = (String) p.get("needs_update");
        Map<String, Object> m = t.get("match");
        List<String> prefixes = new ArrayList<>();
        for (Object o : (List<?>) m.get("model_prefix")) {
            prefixes.add((String) o);
        }
        modelPrefixes = Collections.unmodifiableList(prefixes);
        device = (String) m.get("device");
        soc = (String) m.get("soc");
        Map<String, Object> d = t.get("panel");
        width = ((Long) d.get("width")).intValue();
        height = ((Long) d.get("height")).intValue();
        hz = ((Long) d.get("hz")).intValue();
        scale = ((Long) d.get("scale")).intValue();
        Map<String, String> s = new LinkedHashMap<>();
        for (String row : STATUS_ROWS) {
            s.put(row, (String) t.get("status").get(row));
        }
        status = Collections.unmodifiableMap(s);
        Map<String, String> n = new LinkedHashMap<>();
        if (t.get("notes") != null) {
            for (String row : STATUS_ROWS) {
                Object word = t.get("notes").get(row);
                if (word != null) {
                    n.put(row, (String) word);
                }
            }
        }
        notes = Collections.unmodifiableMap(n);
    }

    /** True when the port says the phone was run on at least one Android version. */
    boolean hasTestedSdk() {
        return sdkHigh > 0;
    }

    /** Whether @sdk is inside what the port was run on; true when nothing is recorded (nothing to compare with). */
    boolean sdkTested(int sdk) {
        return !hasTestedSdk() || (sdk >= sdkLow && sdk <= sdkHigh);
    }

    /** "SDK 37" or "SDK 36 to 37". */
    String testedRange() {
        return sdkLow == sdkHigh ? "SDK " + sdkLow : "SDK " + sdkLow + " to " + sdkHigh;
    }

    /** Reads @text as the file at @path ("device/<maker>/<device>/port.toml") under @schema. */
    static Result parse(String path, String text, PortSchema schema) {
        List<String> bad = new ArrayList<>();
        PortToml.Doc doc;
        try {
            doc = PortToml.parse(text);
        } catch (IllegalArgumentException e) {
            bad.add(e.getMessage());
            return new Result(null, bad);
        }
        bad.addAll(schema.check(doc));
        if (!bad.isEmpty()) {
            return new Result(null, bad);
        }
        // what the format cannot say by itself
        List<?> sdk = (List<?>) doc.table("port").get("tested_sdk");
        if (sdk.size() == 1) {
            bad.add("[port] tested_sdk is [] or [lowest, highest]");
        } else if (sdk.size() == 2 && (Long) sdk.get(0) > (Long) sdk.get(1)) {
            bad.add("[port] tested_sdk has the lowest after the highest");
        }
        String device = (String) doc.table("match").get("device");
        String[] parts = path.split("/");
        if (parts.length != 4 || !parts[0].equals("device") || !parts[3].equals("port.toml")) {
            bad.add("the file is " + path + ", not device/<maker>/<device>/port.toml");
        } else if (!parts[2].equals(device)) {
            bad.add("the folder is " + parts[2] + " but [match] device is " + device);
        }
        Map<String, Object> notes = doc.table("notes");
        if (notes != null) {
            for (String row : notes.keySet()) {
                if ("ok".equals(doc.table("status").get(row))) {
                    bad.add("[notes] " + row + " is for a row that is not ok, and [status] says ok");
                }
            }
        }
        if (!bad.isEmpty()) {
            return new Result(null, bad);
        }
        return new Result(new PortFile(path, doc.tables), bad);
    }
}

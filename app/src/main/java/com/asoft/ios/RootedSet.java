package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The facts the app needs from the set's two JSON files (runtime.json and manifest.json) to choose the arguments of
 * {@code preflight} and {@code start}. Keys the app does not know are ignored; a known key of the wrong shape is a
 * {@link Problem}. It is pure (the JSON arrives as text from {@code status}). Covered by {@code RootedSetTest}.
 */
final class RootedSet {
    private RootedSet() {}

    /** The session ABI this app's scripts speak (R-1.8). */
    static final int SESSION_ABI = 1;

    private static final int NUMBER_MAX = 9999;
    private static final int FORMATS_MAX = 16;
    private static final long SIZE_SUM_MAX = 1L << 53;

    /** What runtime.json says. */
    static final class Runtime {
        final String version;
        final int sessionAbi;
        final List<Integer> imageFormats;
        final String xnuhost;

        private Runtime(String version, int sessionAbi, List<Integer> imageFormats, String xnuhost) {
            this.version = version;
            this.sessionAbi = sessionAbi;
            this.imageFormats = imageFormats;
            this.xnuhost = xnuhost;
        }
    }

    /** What manifest.json says. */
    static final class Image {
        final int format;
        final String version;
        final String build;
        final String device;
        /** The sum of the files' sizes; -1 when the list or a size is missing or unusable. */
        final long bytes;

        private Image(int format, String version, String build, String device, long bytes) {
            this.format = format;
            this.version = version;
            this.build = build;
            this.device = device;
            this.bytes = bytes;
        }
    }

    /** A file that cannot be used; the message is one short English sentence for the screen. */
    static final class Problem extends Exception {
        private static final long serialVersionUID = 1L;

        Problem(String message) {
            super(message);
        }
    }

    /** Reads runtime.json. */
    static Runtime runtime(String json) throws Problem {
        Map<?, ?> m = object(json, "runtime.json");
        String version = word(m, "version", "runtime.json", false);
        int abi = whole(m, "session_abi", "runtime.json");
        Object list = m.get("image_formats");
        if (!(list instanceof List) || ((List<?>) list).isEmpty() || ((List<?>) list).size() > FORMATS_MAX) {
            throw new Problem("runtime.json: image_formats must be a list of 1 to " + FORMATS_MAX + " whole numbers.");
        }
        List<Integer> formats = new ArrayList<>();
        for (Object o : (List<?>) list) {
            if (!(o instanceof Double) || !isWhole((Double) o, 1, NUMBER_MAX)) {
                throw new Problem("runtime.json: image_formats must hold whole numbers from 1 to " + NUMBER_MAX + ".");
            }
            formats.add(((Double) o).intValue());
        }
        Object host = m.get("xnuhost");
        if (!(host instanceof String) || !RootedLauncher.validXnuhost((String) host)) {
            throw new Problem("runtime.json: xnuhost must be the engine's file name relative to runtime/.");
        }
        return new Runtime(version, abi, Collections.unmodifiableList(formats), (String) host);
    }

    /** Reads manifest.json. */
    static Image image(String json) throws Problem {
        Map<?, ?> m = object(json, "manifest.json");
        int format = whole(m, "format", "manifest.json");
        String version = word(m, "version", "manifest.json", true);
        String build = word(m, "build", "manifest.json", true);
        String device = word(m, "device", "manifest.json", true);
        return new Image(format, version, build, device, totalBytes(m.get("files")));
    }

    /** Why this runtime cannot start this image with this app, in one sentence; null when it can. */
    static String mismatch(Runtime r, Image i) {
        if (r == null || i == null) {
            return "The runtime or the image is missing.";
        }
        if (r.sessionAbi != SESSION_ABI) {
            return "The runtime in this set was made for session ABI " + r.sessionAbi + "; this app needs " + SESSION_ABI + ".";
        }
        if (!r.imageFormats.contains(i.format)) {
            return "This runtime cannot start an image of format " + i.format + " (it takes " + r.imageFormats + ").";
        }
        return null;
    }

    private static Map<?, ?> object(String json, String file) throws Problem {
        Object o = MiniJson.parse(json);
        if (!(o instanceof Map)) {
            throw new Problem(file + " is not a JSON object.");
        }
        return (Map<?, ?>) o;
    }

    private static int whole(Map<?, ?> m, String key, String file) throws Problem {
        Object o = m.get(key);
        if (!(o instanceof Double) || !isWhole((Double) o, 1, NUMBER_MAX)) {
            throw new Problem(file + ": " + key + " must be a whole number from 1 to " + NUMBER_MAX + ".");
        }
        return ((Double) o).intValue();
    }

    // [0-9A-Za-z][0-9A-Za-z._-]{0,39}, and with a comma too for the image's words.
    private static String word(Map<?, ?> m, String key, String file, boolean comma) throws Problem {
        Object o = m.get(key);
        if (!(o instanceof String) || !isSetWord((String) o, comma)) {
            throw new Problem(file + ": " + key + " must be a short word of letters, digits and . _ -"
                    + (comma ? " ," : "") + ".");
        }
        return (String) o;
    }

    private static boolean isSetWord(String s, boolean comma) {
        if (s.isEmpty() || s.length() > 40 || !isAlnum(s.charAt(0))) {
            return false;
        }
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!isAlnum(c) && c != '.' && c != '_' && c != '-' && !(comma && c == ',')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAlnum(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isWhole(double d, long lo, long hi) {
        return !Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d) && d >= lo && d <= hi;
    }

    // The sum of files[].size, or -1 unless every entry is an object with a whole, non-negative size.
    private static long totalBytes(Object files) {
        if (!(files instanceof List)) {
            return -1;
        }
        long sum = 0;
        for (Object f : (List<?>) files) {
            if (!(f instanceof Map)) {
                return -1;
            }
            Object size = ((Map<?, ?>) f).get("size");
            if (!(size instanceof Double) || !isWhole((Double) size, 0, SIZE_SUM_MAX)) {
                return -1;
            }
            sum += ((Double) size).longValue();
            if (sum > SIZE_SUM_MAX) {
                return -1;
            }
        }
        return sum;
    }
}

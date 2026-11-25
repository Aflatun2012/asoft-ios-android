package com.asoft.ios;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The maintainer's flags file on GitHub, ports/flags.json: a way to warn about a port or to stop it without waiting for a new
 * app. It can only restrict: an entry gives a "warn" text, a "block" reason, or both, for a port by its folder
 * ("samsung/pa3q"); nothing in it can start a phone that has no port, clear a port's own needs_update, or change a port's
 * data, and any other key is ignored. It is read when a rooted Start is asked for ({@link #fetch}); when it cannot be read
 * (no network, a bad answer, a file that does not parse) the flags of the app's own port files are what counts. The request
 * is a plain GET of one file with a generic user agent: nothing about the phone or the person is in it. Pure but for
 * {@link #fetch}. Covered by PortRemoteTest.
 */
final class PortRemote {
    private PortRemote() {
    }

    static final String URL = "https://raw.githubusercontent.com/" + CrashReport.REPO + "/main/ports/flags.json";
    static final int FORMAT = 1;
    static final int MAX_BYTES = 16 * 1024;
    static final int MAX_TEXT = 300;
    static final int MAX_PORTS = 100;
    static final int TIMEOUT_MS = 3000;
    static final String USER_AGENT = "ASoftware-Android-ports";

    /** What the file says about one port; each part is null when it says nothing. */
    static final class Flag {
        final String block;
        final String warn;

        Flag(String block, String warn) {
            this.block = block;
            this.warn = warn;
        }
    }

    /** The file as it was read: a flag per port folder. */
    static final class Flags {
        private final Map<String, Flag> byPort;

        Flags(Map<String, Flag> byPort) {
            this.byPort = Collections.unmodifiableMap(byPort);
        }

        /** The flag for @portKey ("samsung/pa3q"); null when the file has none. */
        Flag of(String portKey) {
            return byPort.get(portKey);
        }

        int size() {
            return byPort.size();
        }

        Map<String, Flag> all() {
            return byPort;
        }
    }

    /** "samsung/pa3q" for the port file "device/samsung/pa3q/port.toml". */
    static String key(PortFile port) {
        String p = port.path;
        return p.startsWith("device/") && p.endsWith("/port.toml") ? p.substring("device/".length(), p.length() - "/port.toml".length()) : p;
    }

    /** The flag for @port in @flags; null when there is no file or it has none. */
    static Flag flagOf(Flags flags, PortFile port) {
        return flags == null || port == null ? null : flags.of(key(port));
    }

    // ---- reading the file ----

    /**
     * The flags in @json; null when it is not a file of this format (not JSON, no "format": 1, no "ports" object): the caller
     * then counts as if there were no file. An entry that is not an object is skipped; in an entry only "block" and "warn" are
     * read and only as non-empty strings (cut to {@link #MAX_TEXT}, line ends and control characters made into spaces).
     */
    static Flags parse(String json) {
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map)) {
            return null;
        }
        Map<?, ?> top = (Map<?, ?>) root;
        if (MiniJson.num(top, "format", -1) != FORMAT || !(top.get("ports") instanceof Map)) {
            return null;
        }
        Map<String, Flag> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) top.get("ports")).entrySet()) {
            if (out.size() >= MAX_PORTS) {
                break;
            }
            if (!(e.getKey() instanceof String) || !((String) e.getKey()).matches("[a-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,40}")
                    || !(e.getValue() instanceof Map)) {
                continue;
            }
            Map<?, ?> entry = (Map<?, ?>) e.getValue();
            String block = text(entry.get("block"));
            String warn = text(entry.get("warn"));
            if (block != null || warn != null) {
                out.put((String) e.getKey(), new Flag(block, warn));
            }
        }
        return new Flags(out);
    }

    private static String text(Object o) {
        if (!(o instanceof String)) {
            return null;
        }
        String s = ((String) o).replaceAll("[\\p{Cntrl}]+", " ").trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT - 1).trim() + "…" : s;
    }

    // ---- the last answer ----

    private static volatile Flags last;

    /** What the last {@link #fetch} of this run of the app read; null when it read nothing (or has not been asked). */
    static Flags last() {
        return last;
    }

    /** Sets what the other screens see (fetch does; a test does). */
    static void remember(Flags flags) {
        last = flags;
    }

    // ---- reading it from GitHub ----

    /** Reads the file from GitHub now (blocking, at most a few seconds); null when it could not be read. Remembers the answer. */
    static Flags fetch() {
        return fetch(URL, TIMEOUT_MS);
    }

    static Flags fetch(String url, int timeoutMs) {
        Flags f;
        try {
            f = parse(get(url, timeoutMs));
        } catch (IOException | RuntimeException e) {
            f = null;
        }
        remember(f);
        return f;
    }

    private static String get(String url, int timeoutMs) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setConnectTimeout(timeoutMs);
            h.setReadTimeout(timeoutMs);
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("User-Agent", USER_AGENT);
            if (h.getResponseCode() != 200) {
                throw new IOException("HTTP " + h.getResponseCode());
            }
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] b = new byte[4096];
                for (int n; (n = in.read(b)) > 0; ) {
                    body.write(b, 0, n);
                    if (body.size() > MAX_BYTES) {
                        throw new IOException("answer too long");
                    }
                }
            }
            return body.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }
}

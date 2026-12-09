package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The port files on GitHub in one file, ports/bundle.json (made by tools/ports-bundle.py): {"format": 1, "files": {"<path under
 * ports/>": "<text>"}}. It holds device files and layer files only; the schema is never in it, and the app never reads one
 * from the network. This class only reads the file's shape: a path the format knows, a text of a sensible size. Whether a
 * port in it reads, and whether it may be used, is PortCatalog's (it checks every file with the build's own schema). A file
 * that is not of this format, or is too long, gives no bundle; an entry of a wrong shape is left out and named in
 * {@link Parsed#problems}. The request that fetches it is a plain GET (PortBundleStore): nothing about the phone or the
 * person goes with it. Pure. Covered by PortBundleTest.
 */
final class PortBundle {
    private PortBundle() {
    }

    static final String URL = "https://raw.githubusercontent.com/" + CrashReport.REPO + "/main/ports/bundle.json";
    static final int FORMAT = 1;
    /** The answer, the number of files and the size of one. A port file is about 3 KB. */
    static final int MAX_BYTES = 512 * 1024;
    static final int MAX_FILES = 200;
    static final int MAX_FILE_CHARS = 64 * 1024;

    /** The rooted screen's button on the page of a phone that has no port. */
    static final String CHECK_BUTTON = "Check for a port";

    /** What to tell a person whose app is older than the file's format. */
    static final String UPDATE_THE_APP = "The ports on GitHub are in a format this version of the app does not read: update the app.";

    private static final Pattern PATH = Pattern.compile("device/[a-z0-9_-]{1,40}/[A-Za-z0-9_-]{1,40}/port\\.toml"
            + "|(?:vendor|soc|gpu|modem)/[a-z0-9_-]{1,40}/[a-z0-9_][a-z0-9_-]{0,40}\\.toml");

    /** What reading the file gave. */
    static final class Parsed {
        /** The files (path to text with LF line ends), sorted by path; null when the answer is no bundle of this format. */
        final Map<String, String> files;
        /** Why there is no bundle (files is null), or what was left out (files is not); one sentence each. */
        final List<String> problems;
        /** The file says it is of a newer format than this app reads. */
        final boolean updateTheApp;

        Parsed(Map<String, String> files, List<String> problems, boolean updateTheApp) {
            this.files = files == null ? null : Collections.unmodifiableMap(files);
            this.problems = Collections.unmodifiableList(problems);
            this.updateTheApp = updateTheApp;
        }
    }

    /** True when @path is a place a bundle may hold a file: device/<maker>/<device>/port.toml or <kind>/<name>/<file>.toml. */
    static boolean isBundlePath(String path) {
        return path != null && PATH.matcher(path).matches();
    }

    /** Reads @json as a bundle. */
    static Parsed parse(String json) {
        List<String> bad = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            bad.add("the answer is empty");
            return new Parsed(null, bad, false);
        }
        if (json.length() > MAX_BYTES) {
            bad.add("the answer is more than " + MAX_BYTES + " characters");
            return new Parsed(null, bad, false);
        }
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map)) {
            bad.add("the answer is not a JSON object");
            return new Parsed(null, bad, false);
        }
        Map<?, ?> top = (Map<?, ?>) root;
        double format = MiniJson.num(top, "format", -1);
        if (format > FORMAT && format == Math.floor(format)) {
            bad.add(UPDATE_THE_APP);
            return new Parsed(null, bad, true);
        }
        if (format != FORMAT) {
            bad.add("the answer is not a bundle of format " + FORMAT);
            return new Parsed(null, bad, false);
        }
        if (!(top.get("files") instanceof Map)) {
            bad.add("the answer has no \"files\" object");
            return new Parsed(null, bad, false);
        }
        Map<String, String> files = new TreeMap<>();
        int seen = 0;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) top.get("files")).entrySet()) {
            if (++seen > MAX_FILES) {
                bad.add("more than " + MAX_FILES + " files: the rest are left out");
                break;
            }
            String path = String.valueOf(e.getKey());
            if (!isBundlePath(path)) {
                bad.add(shown(path) + ": not a place the format knows (device/<maker>/<device>/port.toml, or <kind>/<name>/<file>.toml)");
            } else if (!(e.getValue() instanceof String)) {
                bad.add(path + ": the text is not a string");
            } else if (((String) e.getValue()).length() > MAX_FILE_CHARS) {
                bad.add(path + ": the file is more than " + MAX_FILE_CHARS + " characters");
            } else {
                files.put(path, ((String) e.getValue()).replace("\r\n", "\n"));
            }
        }
        return new Parsed(files, bad, false);
    }

    /** The bundle is read again when the last answer is a day old (or there is none, or the clock was set back). */
    static final long EVERY_MS = 24 * 3600_000L;

    static boolean due(long nowMs, long lastAnswerMs) {
        return lastAnswerMs <= 0 || nowMs < lastAnswerMs || nowMs - lastAnswerMs >= EVERY_MS;
    }

    /**
     * What the "Check for a port" button says after it asked GitHub: @reached is false when no answer came, @parsed is the
     * file as read (null when none came), @catalog the ports the app uses now (the new bundle already in it), @phone this phone.
     */
    static String checkWords(boolean reached, Parsed parsed, PortCatalog catalog, RootedDevice.Phone phone) {
        if (!reached || parsed == null) {
            return "Could not read the ports on GitHub. Check the connection and try again.";
        }
        if (parsed.updateTheApp) {
            return UPDATE_THE_APP;
        }
        if (parsed.files == null) {
            return "The file on GitHub is not a list of ports this app can read. Nothing was changed.";
        }
        PortFile port = catalog.find(phone);
        if (port != null) {
            return "Found a port for this phone: " + port.name + ", " + port.tier + ".";
        }
        String refused = catalog.refusalFor(phone);
        if (refused != null) {
            return refused;
        }
        return "There is no port for this phone on GitHub yet.";
    }

    private static String shown(String s) {
        String t = s.replaceAll("[\\p{Cntrl}]+", " ");
        return t.length() > 60 ? t.substring(0, 59) + "…" : t;
    }
}

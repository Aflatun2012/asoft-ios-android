package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The image set of iOS 27 (OneiOS's, 23 files: three APFS images, their chunk hashes, the trust caches, the Data seed,
 * the prelinked kernel and the userland overlay) in files/hosted27/image, checked against its own manifest.json at every
 * start: every file the manifest lists is there, a regular file, with the size the manifest says. The sizes catch a
 * copy that stopped halfway or a file that is not the one named; the hashes (a minute of reading 17.9 GB) are for the
 * install's last step, not for each start. Plain facts, unit-tested (HostedImageTest).
 */
final class HostedImage {
    private HostedImage() {}

    static final String MANIFEST = "manifest.json";
    /** The files without which xnuhost has nothing to boot: the manifest must list one of each of these roles. */
    static final String[] REQUIRED_ROLES = {"os", "systemos", "app", "kernel", "data-seed"};

    /** What the check found. */
    static final class Check {
        /** Every listed file is there at its size and the roles are all listed. */
        final boolean ok;
        /** The first thing wrong, in words for the screen ("" when ok). */
        final String problem;
        /** Everything wrong, one line each (at most 12). */
        final List<String> problems;
        /** "iOS 27.0.1 (24A446) for iPhone18,2" from the manifest; "" when there is none. */
        final String name;
        /** The sum of the listed files' sizes, bytes. */
        final long bytes;
        final int files;

        Check(List<String> problems, String name, long bytes, int files) {
            this.ok = problems.isEmpty();
            this.problems = problems;
            this.problem = problems.isEmpty() ? "" : problems.get(0) + (problems.size() > 1 ? " (and " + (problems.size() - 1) + " more)" : "");
            this.name = name;
            this.bytes = bytes;
            this.files = files;
        }
    }

    private static final int MAX_PROBLEMS = 12;

    static File dir(File hostedRoot) {
        return new File(hostedRoot, "image");
    }

    /** Checks the set in @dir (files/hosted27/image). */
    static Check check(File dir) {
        List<String> problems = new ArrayList<>();
        if (!dir.isDirectory()) {
            problems.add("No image set: " + dir.getPath() + " is not there");
            return new Check(problems, "", 0, 0);
        }
        File mf = new File(dir, MANIFEST);
        String text;
        try {
            // 10 KB; a manifest that is not (a huge file) is refused before it is read
            if (!mf.isFile() || mf.length() > (4 << 20)) {
                problems.add(MANIFEST + " is missing from the image set");
                return new Check(problems, "", 0, 0);
            }
            text = new String(Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            problems.add(MANIFEST + " could not be read: " + e.getMessage());
            return new Check(problems, "", 0, 0);
        }
        return parse(dir, text);
    }

    /** The manifest's text against the files in @dir. */
    static Check parse(File dir, String text) {
        return parse(dir, null, text);
    }

    /**
     * The manifest's text against the set as an update will leave it: a file that is in @over (what the update made again, laid
     * out as the set is) counts in place of the one in @dir. @over null: the files in @dir alone.
     */
    static Check parse(File dir, File over, String text) {
        List<String> problems = new ArrayList<>();
        Object root = MiniJson.parse(text);
        if (!(root instanceof Map)) {
            problems.add(MANIFEST + " is not a readable manifest");
            return new Check(problems, "", 0, 0);
        }
        Map<?, ?> m = (Map<?, ?>) root;
        if (MiniJson.num(m, "format", -1) != 1) {
            problems.add(MANIFEST + " is of a format this app does not know (format " + (int) MiniJson.num(m, "format", -1) + ")");
            return new Check(problems, "", 0, 0);
        }
        String name = describe(m);
        Object list = m.get("files");
        if (!(list instanceof List) || ((List<?>) list).isEmpty()) {
            problems.add(MANIFEST + " lists no files");
            return new Check(problems, name, 0, 0);
        }
        long bytes = 0;
        int files = 0;
        List<String> roles = new ArrayList<>();
        for (Object o : (List<?>) list) {
            if (!(o instanceof Map)) {
                add(problems, MANIFEST + " has an entry that is not a file");
                continue;
            }
            Map<?, ?> f = (Map<?, ?>) o;
            String path = MiniJson.str(f, "path");
            double size = MiniJson.num(f, "size", -1);
            if (!safePath(path) || size < 0) {
                add(problems, MANIFEST + " has an entry with a bad path or size (\"" + path + "\")");
                continue;
            }
            files++;
            bytes += (long) size;
            roles.add(MiniJson.str(f, "role"));
            File file = new File(dir, path);
            if (over != null && new File(over, path).isFile()) {
                file = new File(over, path);
            }
            if (!file.isFile()) {
                add(problems, path + " is missing (" + gb((long) size) + ")");
            } else if (file.length() != (long) size) {
                add(problems, path + " is " + file.length() + " bytes, the manifest says " + (long) size);
            }
        }
        for (String r : REQUIRED_ROLES) {
            if (!roles.contains(r)) {
                add(problems, MANIFEST + " lists no " + r + " file");
            }
        }
        return new Check(problems, name, bytes, files);
    }

    private static void add(List<String> problems, String s) {
        if (problems.size() < MAX_PROBLEMS) {
            problems.add(s);
        }
    }

    /** A relative path inside the set: no leading slash, no backslash, no "." or ".." part, not empty. */
    static boolean safePath(String p) {
        if (p == null || p.isEmpty() || p.startsWith("/") || p.indexOf('\\') >= 0 || p.indexOf('\0') >= 0) {
            return false;
        }
        for (String part : p.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    /** "iOS 27.0.1 (24A446) for iPhone18,2"; "" when the manifest does not say. */
    static String describe(Map<?, ?> m) {
        String os = MiniJson.str(m, "os"), version = MiniJson.str(m, "version"), build = MiniJson.str(m, "build"),
                device = MiniJson.str(m, "device");
        if (os.isEmpty() || version.isEmpty()) {
            return "";
        }
        return os + " " + version + (build.isEmpty() ? "" : " (" + build + ")") + (device.isEmpty() ? "" : " for " + device);
    }

    static String gb(long bytes) {
        return bytes >= 1_000_000_000L ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
                : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}

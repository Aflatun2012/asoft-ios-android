package com.asoft.ios;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The OneiOS runtime package (xnuhost and the helpers it starts: a folder with its `runtime.json`) as the rooted
 * mode stages it: the manifest read and checked, and the order of root verbs that put the files in the phone's
 * stage (begin, the two session scripts, the manifest, every file, finish). The package is an input of the build,
 * never part of the repository: `-PoneiosRuntime=<folder>` copies it into the APK's assets (`rooted-runtime/`),
 * and without it the app stages nothing and only adopts the runtime already on the phone. Root checks every file's
 * size and SHA-256 again and only `finish` puts anything in place; the image set and the guest's data are not touched.
 *
 * The manifest rules are those of OneOS's manifest reader (Apache-2.0, see ROOTED-MODE-CREDITS.md). Pure but for
 * [bundled(Context)] (RootedRuntimeTest).
 */
final class RootedRuntime {
    private RootedRuntime() {}

    static final String ASSET_DIR = "rooted-runtime", MANIFEST = "runtime.json";
    /** The session contract with xnuhost (OneiOS's oneos/interface.md) and the manifest format this build reads. */
    static final int SESSION_ABI = 1, FORMAT = 1;

    /**
     * The version of the OneOS fork (branch s25-ultra) the session scripts in assets/rooted were adapted from; a runtime's
     * `min_oneos_fork` is compared with it. Raise it only together with a port of the scripts.
     */
    static final String ONEOS_FORK = "0.4.86";

    static final class File {
        final String path, sha256, mode;
        final long size;

        File(String path, long size, String sha256, String mode) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
            this.mode = mode;
        }
    }

    static final class Manifest {
        final String version, xnuhost, text;
        /** The lowest OneOS fork whose session scripts can run this runtime; null = the manifest names none. */
        final String minOneosFork;
        final int sessionAbi;
        final List<Integer> imageFormats;
        final boolean placeholder;
        final List<File> files;

        Manifest(String version, int sessionAbi, String xnuhost, List<Integer> imageFormats, String minOneosFork,
                boolean placeholder, List<File> files, String text) {
            this.version = version;
            this.sessionAbi = sessionAbi;
            this.xnuhost = xnuhost;
            this.imageFormats = imageFormats;
            this.minOneosFork = minOneosFork;
            this.placeholder = placeholder;
            this.files = files;
            this.text = text;
        }

        long bytes() {
            long n = 0;
            for (File f : files) {
                n += f.size;
            }
            return n;
        }

        String formats() {
            StringBuilder b = new StringBuilder();
            for (int f : imageFormats) {
                if (b.length() > 0) {
                    b.append(',');
                }
                b.append(f);
            }
            return b.toString();
        }
    }

    /** A manifest this app cannot take, with the reason in words. */
    static final class Problem extends Exception {
        Problem(String message) {
            super(message);
        }
    }

    private static final Pattern WORD = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$");
    private static final Pattern HEX64 = Pattern.compile("^[0-9a-f]{64}$");
    private static final long MAX_FILE = 16L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 4096;

    /** The manifest @text says, or why it is not one this app takes. */
    static Manifest parse(String text) throws Problem {
        if (text.length() > 4 * 1024 * 1024) {
            throw new Problem("runtime.json is too long");
        }
        Object root = MiniJson.parse(text);
        if (!(root instanceof Map)) {
            throw new Problem("runtime.json is not a JSON object");
        }
        Map<?, ?> m = (Map<?, ?>) root;
        int format = whole(m, "format", "runtime.json has no format");
        if (format != FORMAT) {
            throw new Problem("runtime.json is format " + format + "; this app reads format " + FORMAT
                    + (format > FORMAT ? " (update the app)" : ""));
        }
        String version = MiniJson.str(m, "version");
        if (!WORD.matcher(version).matches()) {
            throw new Problem("runtime.json: version '" + clip(version) + "' is not a plain word");
        }
        Object name = m.get("name");
        if (name != null && !"oneios-runtime".equals(name)) {
            throw new Problem("runtime.json is not a oneios-runtime");
        }
        Object arch = m.get("arch");
        if (arch != null && !"arm64".equals(arch)) {
            throw new Problem("runtime.json: arch '" + clip(String.valueOf(arch)) + "' is not arm64");
        }
        if (!(m.get("files") instanceof List) || ((List<?>) m.get("files")).isEmpty()) {
            throw new Problem("runtime.json lists no files");
        }
        List<?> list = (List<?>) m.get("files");
        if (list.size() > MAX_FILES) {
            throw new Problem("runtime.json lists " + list.size() + " files");
        }
        List<File> files = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof Map)) {
                throw new Problem("runtime.json: files[" + i + "] is not an object");
            }
            Map<?, ?> o = (Map<?, ?>) list.get(i);
            String path = MiniJson.str(o, "path");
            if (!RootedLauncher.validPath(path)) {
                throw new Problem("runtime.json: '" + clip(path) + "' is not a plain relative path");
            }
            if (path.equals(MANIFEST)) {
                throw new Problem("runtime.json lists itself");
            }
            if (!seen.add(path)) {
                throw new Problem("runtime.json lists " + path + " twice");
            }
            double size = MiniJson.num(o, "size", -1);
            if (size < 0 || size > MAX_FILE || size != Math.rint(size)) {
                throw new Problem("runtime.json: " + path + " has no usable size");
            }
            String sha = MiniJson.str(o, "sha256").toLowerCase(Locale.ROOT);
            if (!HEX64.matcher(sha).matches()) {
                throw new Problem("runtime.json: " + path + " has no sha256");
            }
            Object md = o.get("mode");
            String mode = md == null ? "0644" : String.valueOf(md);
            if (!mode.equals("0644") && !mode.equals("0755")) {
                throw new Problem("runtime.json: " + path + " has mode '" + clip(mode) + "' (0644 or 0755)");
            }
            files.add(new File(path, (long) size, sha, mode));
        }
        for (File f : files) {
            String dir = f.path.contains("/") ? f.path.substring(0, f.path.lastIndexOf('/')) : "";
            while (!dir.isEmpty()) {
                if (seen.contains(dir)) {
                    throw new Problem("runtime.json: " + dir + " is both a file and a folder");
                }
                dir = dir.contains("/") ? dir.substring(0, dir.lastIndexOf('/')) : "";
            }
        }
        int abi = whole(m, "session_abi", "runtime.json has no session_abi");
        String xnuhost = MiniJson.str(m, "xnuhost");
        if (xnuhost.isEmpty()) {
            throw new Problem("runtime.json names no xnuhost: this runtime cannot start iOS");
        }
        File xf = null;
        for (File f : files) {
            if (f.path.equals(xnuhost)) {
                xf = f;
            }
        }
        if (xf == null) {
            throw new Problem("runtime.json: xnuhost '" + clip(xnuhost) + "' is not one of its files");
        }
        if (!xf.mode.equals("0755")) {
            throw new Problem("runtime.json: xnuhost " + xnuhost + " is not mode 0755");
        }
        if (!(m.get("image_formats") instanceof List) || ((List<?>) m.get("image_formats")).isEmpty()) {
            throw new Problem("runtime.json has no image_formats");
        }
        List<Integer> formats = new ArrayList<>();
        for (Object o : (List<?>) m.get("image_formats")) {
            if (!(o instanceof Double) || (Double) o < 0 || (Double) o > 9999 || (Double) o != Math.rint((Double) o)) {
                throw new Problem("runtime.json: image_formats holds '" + clip(String.valueOf(o)) + "'");
            }
            int v = (int) (double) (Double) o;
            if (!formats.contains(v)) {
                formats.add(v);
            }
        }
        Object fork = m.get("min_oneos_fork");
        String minFork = null;
        if (fork != null && fork != MiniJson.JNULL) {
            String f = MiniJson.str(fork);
            if (!WORD.matcher(f).matches()) {
                throw new Problem("runtime.json: min_oneos_fork '" + clip(fork instanceof String ? f : String.valueOf(fork))
                        + "' is not a plain word");
            }
            minFork = f;
        }
        Object ph = m.get("placeholder");
        if (ph != null && !(ph instanceof Boolean)) {
            throw new Problem("runtime.json: placeholder is not true or false");
        }
        return new Manifest(version, abi, xnuhost, formats, minFork, Boolean.TRUE.equals(ph), files, text);
    }

    private static int whole(Map<?, ?> m, String key, String missing) throws Problem {
        double d = MiniJson.num(m, key, -1);
        if (d < 0 || d > Integer.MAX_VALUE || d != Math.rint(d)) {
            throw new Problem(missing);
        }
        return (int) d;
    }

    private static String clip(String s) {
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    /** Why this package could not start a session on this app's contract; null when it could. */
    static String contractProblem(Manifest m) {
        if (m.sessionAbi != SESSION_ABI) {
            return "The runtime " + m.version + " speaks session ABI " + m.sessionAbi + ", this app speaks " + SESSION_ABI + ".";
        }
        if (m.placeholder) {
            return "The runtime " + m.version + " carries a placeholder instead of xnuhost.";
        }
        if (m.minOneosFork != null && !versionAtLeast(ONEOS_FORK, m.minOneosFork)) {
            return "The runtime " + m.version + " needs the session scripts of OneOS fork " + m.minOneosFork
                    + " or newer; this app's are " + ONEOS_FORK + "'s.";
        }
        return null;
    }

    /**
     * Whether version @have is at least @need, number by number, each looked at up to its first `-` ("0.4.74-s25" is 0.4.74);
     * a missing part is 0. A version with a part that is not a plain whole number (or longer than 9 digits) is never enough.
     */
    static boolean versionAtLeast(String have, String need) {
        int[] h = versionParts(have), n = versionParts(need);
        if (h == null || n == null) {
            return false;
        }
        for (int i = 0; i < Math.max(h.length, n.length); i++) {
            int a = i < h.length ? h[i] : 0, b = i < n.length ? n[i] : 0;
            if (a != b) {
                return a > b;
            }
        }
        return true;
    }

    private static int[] versionParts(String v) {
        if (v == null) {
            return null;
        }
        int dash = v.indexOf('-');
        String[] parts = (dash >= 0 ? v.substring(0, dash) : v).split("\\.", -1);
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("^[0-9]{1,9}$")) {
                return null;
            }
            out[i] = Integer.parseInt(parts[i]);
        }
        return out;
    }

    // --- the plan: the verbs that stage it, in order --------------------------------------------------

    /** One root verb of the staging. @asset is the file it carries (a path in the runtime folder), else null. */
    static final class Step {
        final RootedLauncher.Verb verb;
        final List<String> args;
        /** The runtime file this step sends; null: no file. */
        final File file;
        /** The manifest text (receive runtime.json), or a session script's name; else null. */
        final String inline;

        Step(RootedLauncher.Verb verb, List<String> args, File file, String inline) {
            this.verb = verb;
            this.args = args;
            this.file = file;
            this.inline = inline;
        }
    }

    /**
     * The verbs, in order: begin, the session scripts (@scripts: name, bytes, SHA-256 each), the manifest, every file,
     * finish. The finish count is the files and the manifest.
     */
    static List<Step> plan(Manifest m, List<String[]> scripts) {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(RootedLauncher.Verb.BEGIN, list("runtime"), null, null));
        for (String[] s : scripts) {
            steps.add(new Step(RootedLauncher.Verb.SCRIPT, list(s[0], s[1], s[2]), null, s[0]));
        }
        byte[] text = m.text.getBytes(StandardCharsets.UTF_8);
        steps.add(new Step(RootedLauncher.Verb.RECEIVE,
                list("runtime", MANIFEST, Integer.toString(text.length), RootedRoot.sha256(text), "0644"), null, MANIFEST));
        for (File f : m.files) {
            steps.add(new Step(RootedLauncher.Verb.RECEIVE,
                    list("runtime", f.path, Long.toString(f.size), f.sha256, f.mode), f, null));
        }
        steps.add(new Step(RootedLauncher.Verb.FINISH, list("runtime", Integer.toString(m.files.size() + 1), m.version,
                Integer.toString(m.sessionAbi), m.xnuhost, m.formats(), m.placeholder ? "1" : "0"), null, null));
        return steps;
    }

    private static List<String> list(String... s) {
        List<String> l = new ArrayList<>();
        for (String x : s) {
            l.add(x);
        }
        return l;
    }

    /** Where the files and the session scripts come from while staging. */
    interface Source {
        InputStream open(File f) throws IOException;

        byte[] script(String name) throws IOException;
    }

    interface Listener {
        void step(String text);

        /** @done of @total bytes of the package have gone to root. */
        void bytes(long done, long total);

        boolean stopped();
    }

    /** The session scripts as the plan wants them: name, size, SHA-256 (from the app's own assets). */
    static List<String[]> scriptsOf(Source src) throws IOException {
        List<String[]> out = new ArrayList<>();
        for (String name : RootedLauncher.SESSION_SCRIPTS) {
            byte[] b = src.script(name);
            String why = RootedRoot.scriptProblem(b);
            if (why != null) {
                throw new IOException(name + ": " + why.replace("the root script", "the script"));
            }
            out.add(new String[] {name, Integer.toString(b.length), RootedRoot.sha256(b)});
        }
        return out;
    }

    /**
     * Stages @m through @root: nothing replaces the runtime on the phone until the last verb. Each file is hashed as
     * it is read, and what does not match its manifest is never sent whole to a root that would accept it.
     * Throws IOException with the one-line reason.
     */
    static void stage(Manifest m, Source src, RootedRoot.Runner root, Listener l) throws IOException {
        String contract = contractProblem(m);
        if (contract != null) {
            throw new IOException(contract);
        }
        List<Step> steps = plan(m, scriptsOf(src));
        long total = m.bytes(), done = 0;
        int index = 0;
        for (final Step s : steps) {
            if (l.stopped()) {
                throw new IOException("stopped");
            }
            RootedShell.Feed feed = null;
            long before = done;
            if (s.verb == RootedLauncher.Verb.SCRIPT) {
                l.step("Putting the session script " + s.inline + " in place…");
                final byte[] b = src.script(s.inline);
                feed = out -> out.write(b);
            } else if (s.verb == RootedLauncher.Verb.RECEIVE && s.file == null) {
                l.step("Sending runtime.json…");
                final byte[] b = s.inline == null ? new byte[0] : m.text.getBytes(StandardCharsets.UTF_8);
                feed = out -> out.write(b);
            } else if (s.verb == RootedLauncher.Verb.RECEIVE) {
                index++;
                l.step("Sending " + s.file.path + " (" + index + " of " + m.files.size() + ")");
                final File f = s.file;
                final long base = before;
                feed = out -> copy(src, f, out, base, total, l);
                done += f.size;
            } else if (s.verb == RootedLauncher.Verb.FINISH) {
                l.step("Putting the runtime " + m.version + " in place…");
            } else {
                l.step("Starting to stage the runtime…");
            }
            RootedRoot.Result r = root.run(s.verb, s.args, feed, s.verb == RootedLauncher.Verb.FINISH ? 600_000 : 120_000);
            if (!r.ok()) {
                throw new IOException(r.problem());
            }
            l.bytes(done, total);
        }
    }

    private static void copy(Source src, File f, java.io.OutputStream out, long base, long total, Listener l) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        long n = 0;
        try (InputStream in = src.open(f)) {
            byte[] buf = new byte[1 << 16];
            int k;
            while ((k = in.read(buf)) > 0) {
                if (l.stopped()) {
                    throw new IOException("stopped");
                }
                n += k;
                if (n > f.size) {
                    throw new IOException(f.path + " is larger than runtime.json says");
                }
                md.update(buf, 0, k);
                out.write(buf, 0, k);
                l.bytes(base + n, total);
            }
        }
        if (n != f.size) {
            throw new IOException(f.path + " has " + n + " bytes, runtime.json says " + f.size);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) {
            hex.append(String.format("%02x", b & 0xff));
        }
        if (!hex.toString().equals(f.sha256)) {
            // Root checks the same on its side and refuses; stopping here says it in words.
            throw new IOException(f.path + " does not match its SHA-256 in runtime.json");
        }
    }

    // --- the one inside this APK -------------------------------------------------------------------

    /** The runtime package bundled into this APK, or null when the build carried none. */
    static Manifest bundled(Context c) {
        try (InputStream in = c.getAssets().open(ASSET_DIR + "/" + MANIFEST)) {
            return parse(new String(RootedRoot.readAll(in), StandardCharsets.UTF_8));
        } catch (IOException | Problem e) {
            return null;
        }
    }

    static Source assets(final Context c) {
        return new Source() {
            @Override
            public InputStream open(File f) throws IOException {
                return c.getAssets().open(ASSET_DIR + "/" + f.path);
            }

            @Override
            public byte[] script(String name) throws IOException {
                try (InputStream in = c.getAssets().open("rooted/" + name)) {
                    return RootedRoot.readAll(in);
                }
            }
        };
    }
}

package com.asoft.ios;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes the image set's manifest.json the way OneiOS's imagetool.py (make_manifest) does, byte for byte:
 * json.dumps(manifest, indent=2) + "\n". The phone has no Python at hand, so the constants come from the plan
 * (HostedSetupPlan.manifest and files[].entry, copied from the reference set's manifest), the measured parts from what
 * the steps made (HostedManifest.Facts), and this class writes them in the order make_manifest does: the keys in
 * insertion order, the files sorted by path, the hash lists as entries of their own, tweaks.info the hook's
 * hook-info.json read back and written as it was.
 *
 * Python's json.dumps with indent=2 writes "," + newline between items, ": " between a key and its value, "[]" and "{}"
 * for empty ones, integers without a fraction and every character outside ASCII 0x20-0x7e as \\uXXXX (ensure_ascii),
 * which is all dumps() below does. No Android classes: it runs on a PC JVM for the tests (HostedManifestTest).
 *
 * xnuhost reads the manifest with a small scanner (runtime/xnuhost/src/imageset.c): format 1, name oneios-image, a build,
 * the data block, at most 64 files, each with a path of at most 95 characters of [A-Za-z0-9._+-] in plain segments, a
 * size, a SHA-256, a role, an optional hash list and the first APFS volume's uuid. problems() checks those first.
 */
final class HostedManifest {
    private HostedManifest() {}

    /** xnuhost's limits: XH_IMAGESET_FILES, and char path[96] (one is the terminator). */
    static final int MAX_FILES = 64, MAX_PATH = 95;

    /** One file the steps measured: its path in the set, size and SHA-256 (lower case hex). */
    static final class FileFact {
        final String path;
        final long size;
        final String sha256;

        FileFact(String path, long size, String sha256) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    /** What the setup measured and the job reported: everything in the manifest that is not a constant of the plan. */
    static final class Facts {
        /** data.seed. */
        final FileFact seed;
        /** seed.json as the job wrote it, in its order: format, root, entries, added, changed (the data-seed entry's tail). */
        final Map<String, Object> seedInfo;
        /** The kernel collection and its chunk hash list. */
        final FileFact kernel, kernelList;
        /** The files of overlay/ (path "overlay/userland/..."). */
        final List<FileFact> overlay;
        /** hook-info.json as the hook wrote it (tweaks.info). */
        final Map<String, Object> hookInfo;
        /**
         * The whole tweaks block to write as it is, or null for the plan's (hook, hook_sha256, commit, dirty) with hookInfo. An
         * update that keeps the set's seed (HostedSetupCore.updateManifest) passes the block of the manifest that was there: it
         * says which hook made that seed, and the plan of a later build names another.
         */
        final Map<String, Object> tweaks;

        Facts(FileFact seed, Map<String, Object> seedInfo, FileFact kernel, FileFact kernelList, List<FileFact> overlay,
                Map<String, Object> hookInfo) {
            this(seed, seedInfo, kernel, kernelList, overlay, hookInfo, null);
        }

        Facts(FileFact seed, Map<String, Object> seedInfo, FileFact kernel, FileFact kernelList, List<FileFact> overlay,
                Map<String, Object> hookInfo, Map<String, Object> tweaks) {
            this.seed = seed;
            this.seedInfo = seedInfo;
            this.kernel = kernel;
            this.kernelList = kernelList;
            this.overlay = overlay;
            this.hookInfo = hookInfo;
            this.tweaks = tweaks;
        }
    }

    // -- the checks ---------------------------------------------------------------------------------------

    /** xnuhost's path_ok: relative, plain segments of [A-Za-z0-9._+-] that do not start with a dot, at most 95 characters. */
    static boolean pathOk(String path) {
        if (path == null || path.isEmpty() || path.length() > MAX_PATH || path.startsWith("/")) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.charAt(0) == '.') {
                return false;
            }
            for (int i = 0; i < segment.length(); i++) {
                char c = segment.charAt(i);
                if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z') && !(c >= '0' && c <= '9') && c != '.' && c != '_' && c != '+'
                        && c != '-') {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isHex(String s, int len) {
        if (s == null || s.length() != len) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) {
                return false;
            }
        }
        return true;
    }

    private static void add(List<String> out, String text) {
        if (out.size() < 12) {
            out.add(text);
        }
    }

    private static void fact(List<String> out, FileFact f, String what) {
        if (f == null) {
            add(out, what + " was not measured");
            return;
        }
        if (f.size < 0 || !isHex(f.sha256, 64)) {
            add(out, what + " has no size or no SHA-256");
        }
    }

    /**
     * Why the manifest cannot be written for @plan and @facts (what xnuhost would refuse, or what the pins and the job's
     * output disagree on); empty when it can. At most 12 lines.
     */
    static List<String> problems(HostedSetupPlan plan, Facts facts) {
        List<String> out = new ArrayList<>();
        if (plan.manifest == null) {
            add(out, "the plan has no manifest block");
            return out;
        }
        if (facts == null) {
            add(out, "nothing was measured");
            return out;
        }
        HostedSetupPlan.ManifestPins pins = plan.manifest;
        fact(out, facts.seed, pins.dataSeed);
        fact(out, facts.kernel, pins.kernel);
        fact(out, facts.kernelList, pins.kernel + ".hashes");
        if (facts.seed != null && !pins.dataSeed.equals(facts.seed.path)) {
            add(out, "the seed is named " + facts.seed.path + ", the pins say " + pins.dataSeed);
        }
        if (facts.kernel != null && !pins.kernel.equals(facts.kernel.path)) {
            add(out, "the kernel is named " + facts.kernel.path + ", the pins say " + pins.kernel);
        }
        if (facts.kernelList != null && !(pins.kernel + ".hashes").equals(facts.kernelList.path)) {
            add(out, "the kernel's hash list is named " + facts.kernelList.path);
        }
        Map<String, Object> info = facts.seedInfo;
        if (info == null || !"tar".equals(info.get("format")) || !"/private/var".equals(info.get("root"))) {
            add(out, "seed.json is not a tar of /private/var");
        } else {
            for (String k : new String[] {"entries", "added", "changed"}) {
                Object v = info.get(k);
                double d = v instanceof Number ? ((Number) v).doubleValue() : -1;
                if (d < 0 || d != Math.rint(d)) {
                    add(out, "seed.json has no whole number \"" + k + "\"");
                }
            }
        }
        if (facts.hookInfo == null) {
            add(out, "the hook's hook-info.json is missing");
        } else if (!plan.build.equals(facts.hookInfo.get("build"))) {
            add(out, "the hook ran for build " + facts.hookInfo.get("build") + ", the plan is for " + plan.build);
        }
        if (facts.overlay == null || facts.overlay.isEmpty()) {
            add(out, "the overlay has no files");
        } else {
            for (FileFact f : facts.overlay) {
                if (!f.path.startsWith("overlay/")) {
                    add(out, f.path + " is not under overlay/");
                }
                fact(out, f, f.path);
            }
        }
        // the whole file list: unique, xnuhost's paths, at most its 64
        Set<String> seen = new HashSet<>();
        int count = 0;
        List<String> names = new ArrayList<>();
        for (HostedSetupPlan.FileSpec f : plan.files) {
            names.add(f.path);
            if (f.hashes != null) {
                names.add(f.hashes.path);
            }
        }
        names.add(pins.dataSeed);
        names.add(pins.kernel);
        names.add(pins.kernel + ".hashes");
        if (facts.overlay != null) {
            for (FileFact f : facts.overlay) {
                names.add(f.path);
            }
        }
        for (String n : names) {
            count++;
            if (!seen.add(n)) {
                add(out, n + " is listed twice");
            }
            if (!pathOk(n)) {
                add(out, n + " is not a path xnuhost accepts (at most " + MAX_PATH + " characters of A-Z a-z 0-9 . _ + -, plain segments)");
            }
        }
        if (count > MAX_FILES) {
            add(out, "the set has " + count + " files, xnuhost reads at most " + MAX_FILES);
        }
        for (HostedSetupPlan.FileSpec f : plan.files) {
            if (f.entry == null) {
                add(out, f.path + " has no manifest entry in the plan");
            }
        }
        return out;
    }

    // -- building -----------------------------------------------------------------------------------------

    private static Map<String, Object> entry(String path, long size, String sha256) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("path", path);
        e.put("size", size);
        e.put("sha256", sha256);
        return e;
    }

    private static Map<String, Object> hashEntry(String path, long size, String sha256) {
        Map<String, Object> e = entry(path, size, sha256);
        e.put("role", "hashes");
        e.put("format", "oneios-hash-list-1");
        return e;
    }

    /** The manifest as the object json.dumps would be given: insertion order is the order of the keys. */
    static Map<String, Object> document(HostedSetupPlan plan, Facts facts) throws IOException {
        List<String> bad = problems(plan, facts);
        if (!bad.isEmpty()) {
            throw new IOException("manifest.json cannot be made: " + String.join("; ", bad));
        }
        HostedSetupPlan.ManifestPins pins = plan.manifest;
        List<Map<String, Object>> files = new ArrayList<>();
        for (HostedSetupPlan.FileSpec f : plan.files) {
            Map<String, Object> e = entry(f.path, f.size, f.sha256);
            e.put("role", f.role);
            e.putAll(f.entry);
            files.add(e);
            if (f.hashes != null) {
                files.add(hashEntry(f.hashes.path, f.hashes.size, f.hashes.sha256));
            }
        }
        Map<String, Object> seed = entry(facts.seed.path, facts.seed.size, facts.seed.sha256);
        seed.put("role", "data-seed");
        seed.putAll(facts.seedInfo);
        files.add(seed);
        Map<String, Object> kernel = entry(facts.kernel.path, facts.kernel.size, facts.kernel.sha256);
        kernel.put("role", "kernel");
        kernel.put("format", "kernel-collection");
        kernel.put("read_only", Boolean.TRUE);
        kernel.put("hashes", facts.kernelList.path);
        files.add(kernel);
        files.add(hashEntry(facts.kernelList.path, facts.kernelList.size, facts.kernelList.sha256));
        for (FileFact f : facts.overlay) {
            Map<String, Object> e = entry(f.path, f.size, f.sha256);
            e.put("role", "overlay");
            files.add(e);
        }
        Collections.sort(files, (a, b) -> compareBytes((String) a.get("path"), (String) b.get("path")));

        Map<String, Object> tweaks = new LinkedHashMap<>();
        if (facts.tweaks != null) {
            tweaks.putAll(facts.tweaks);
        } else {
            tweaks.put("hook", pins.hook);
            tweaks.put("hook_sha256", pins.hookSha256);
            tweaks.put("commit", pins.commit);
            tweaks.put("dirty", pins.dirty);
            tweaks.put("info", facts.hookInfo);
        }
        Map<String, Object> doc = new LinkedHashMap<>(pins.head);
        doc.put("tweaks", tweaks);
        doc.put("files", files);
        return doc;
    }

    /** Python sorts strings by code point; for the ASCII paths of a set that is the UTF-8 byte order. */
    private static int compareBytes(String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.UTF_8), y = b.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            int d = (x[i] & 0xff) - (y[i] & 0xff);
            if (d != 0) {
                return d;
            }
        }
        return x.length - y.length;
    }

    /** manifest.json's bytes: json.dumps(manifest, indent=2) + "\n". */
    static byte[] build(HostedSetupPlan plan, Facts facts) throws IOException {
        return (dumps(document(plan, facts)) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    // -- Python's json.dumps(obj, indent=2) ----------------------------------------------------------------

    static String dumps(Object v) {
        StringBuilder b = new StringBuilder();
        write(b, v, 0);
        return b.toString();
    }

    private static void indent(StringBuilder b, int level) {
        for (int i = 0; i < level; i++) {
            b.append("  ");
        }
    }

    private static void write(StringBuilder b, Object v, int level) {
        if (v == null || v == MiniJson.JNULL) {
            b.append("null");
        } else if (v instanceof Boolean) {
            b.append((Boolean) v ? "true" : "false");
        } else if (v instanceof String) {
            quote(b, (String) v);
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            // MiniJson reads every number as a double: a whole one was an int in the file (Python writes it without ".0")
            if (d == Math.rint(d) && Math.abs(d) < 9007199254740992.0) {
                b.append((long) d);
            } else {
                b.append(d);
            }
        } else if (v instanceof Number) {
            b.append(((Number) v).longValue());
        } else if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            if (m.isEmpty()) {
                b.append("{}");
                return;
            }
            b.append("{\n");
            int i = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                indent(b, level + 1);
                quote(b, String.valueOf(e.getKey()));
                b.append(": ");
                write(b, e.getValue(), level + 1);
                b.append(++i < m.size() ? ",\n" : "\n");
            }
            indent(b, level);
            b.append('}');
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            if (l.isEmpty()) {
                b.append("[]");
                return;
            }
            b.append("[\n");
            for (int i = 0; i < l.size(); i++) {
                indent(b, level + 1);
                write(b, l.get(i), level + 1);
                b.append(i + 1 < l.size() ? ",\n" : "\n");
            }
            indent(b, level);
            b.append(']');
        } else {
            throw new IllegalArgumentException("cannot write a " + v.getClass().getName() + " as JSON");
        }
    }

    /** Python's ensure_ascii string: \" \\ \n \r \t \b \f short, anything else outside 0x20-0x7e as \\u00xx (UTF-16 units, so pairs for astral characters). */
    private static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    b.append("\\\"");
                    break;
                case '\\':
                    b.append("\\\\");
                    break;
                case '\n':
                    b.append("\\n");
                    break;
                case '\r':
                    b.append("\\r");
                    break;
                case '\t':
                    b.append("\\t");
                    break;
                case '\b':
                    b.append("\\b");
                    break;
                case '\f':
                    b.append("\\f");
                    break;
                default:
                    if (c < 0x20 || c > 0x7e) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        b.append('"');
    }
}

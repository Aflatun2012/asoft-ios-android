package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The runtime the app carries for the rooted mode (R-14.1, R-14.5): the engine and its helpers from the native
 * library folder, two assets, and a runtime.json the app writes. They are laid out for root in
 * {@code files/rooted/runtime/}, with the list {@code files/rooted/runtime.sha256} (lines {@code <hex>  <name>});
 * root copies that folder into its own stage with {@code runtime none}.
 *
 * The first half of this class is pure (the mapping, the list text, the runtime.json text, the "changed?" decision) and
 * is covered by {@code RootedRuntimeTest}; {@link #plan} and {@link #build} are the thin Android part.
 */
final class RootedRuntime {
    private RootedRuntime() {}

    /** Under the app's files folder. */
    static final String FOLDER = "rooted";
    static final String RUNTIME_DIR = "runtime";
    static final String LIST_FILE = "runtime.sha256";
    static final String JSON_NAME = "runtime.json";
    static final String ENGINE_NAME = "bin/xnuhost";
    /** What the app's own assets/hosted/runtime.json says about the engine (its commit gives the version). */
    static final String HOSTED_JSON_ASSET = "hosted/runtime.json";

    /** Where one runtime file comes from. */
    static final class Part {
        /** True: a file of the native library folder; false: an asset. */
        final boolean library;
        /** The library's file name, or the asset's path. */
        final String source;
        /** The name in the runtime, relative to runtime/. */
        final String name;

        private Part(boolean library, String source, String name) {
            this.library = library;
            this.source = source;
            this.name = name;
        }
    }

    /** Every file the runtime is made of, besides runtime.json. */
    static final List<Part> PARTS = Collections.unmodifiableList(java.util.Arrays.asList(
            new Part(true, "libxnuhost.so", "bin/xnuhost"),
            new Part(true, "liboneiosaudio.so", "bin/oneios-audio"),
            new Part(true, "liboneiosdisplay.so", "bin/oneios-display"),
            new Part(true, "liboneios-display.so", "bin/liboneios-display.so"),
            new Part(true, "liboneioscamera.so", "bin/oneios-camera"),
            new Part(false, "rooted-runtime/oneios-display.dex", "lib/oneios-display.dex"),
            new Part(false, "rooted-runtime/oneios-net.sh", "bin/oneios-net.sh")));

    // ---- pure part

    /** Files under bin/ get the owner-execute bit; nothing else does. */
    static boolean executable(String name) {
        return name != null && name.startsWith("bin/");
    }

    /** One sentence naming the parts a build lacks; null when none is missing. @param missing the {@link Part#source}s. */
    static String missingText(List<String> missing) {
        if (missing == null || missing.isEmpty()) {
            return null;
        }
        return "This build of the app does not carry everything the rooted mode's runtime needs ("
                + String.join(", ", missing) + " missing), so the runtime cannot be made. "
                + "Install a build that has them.";
    }

    /**
     * The version word for runtime.json: the first 12 characters of the engine's commit in the hosted runtime.json
     * ({@code engine.source.commit}); null when the text has none or it is not a hex word.
     */
    static String version(String hostedJson) {
        if (hostedJson == null) {
            return null;
        }
        Object root = MiniJson.parse(hostedJson);
        if (!(root instanceof Map)) {
            return null;
        }
        Object engine = ((Map<?, ?>) root).get("engine");
        Object source = engine instanceof Map ? ((Map<?, ?>) engine).get("source") : null;
        if (!(source instanceof Map)) {
            return null;
        }
        String commit = MiniJson.str((Map<?, ?>) source, "commit");
        if (commit.length() < 7) {
            return null;
        }
        String head = commit.substring(0, Math.min(12, commit.length())).toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return null;
            }
        }
        return head;
    }

    /** The runtime.json the app writes: the form {@link RootedSet#runtime} reads. */
    static String json(String version) {
        return "{\n"
                + "  \"format\": 1,\n"
                + "  \"name\": \"oneios-runtime\",\n"
                + "  \"version\": \"" + version + "\",\n"
                + "  \"session_abi\": " + RootedSet.SESSION_ABI + ",\n"
                + "  \"image_formats\": [1],\n"
                + "  \"xnuhost\": \"" + ENGINE_NAME + "\"\n"
                + "}\n";
    }

    /** The list text: {@code <hex>  <name>} per line, sorted by name, LF at each line's end. */
    static String listText(Map<String, String> shaByName) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(shaByName).entrySet()) {
            b.append(e.getValue()).append("  ").append(e.getKey()).append('\n');
        }
        return b.toString();
    }

    /** SHA-256 (hex) of the list text as UTF-8: what the stage's {@code runtime-list} row carries once root copied it. */
    static String listSha(String listText) {
        return RootedRoot.sha256(listText.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Whether the folder must be rebuilt: the list it would write differs from the one there (null: none there), or a
     * file the list names is gone.
     */
    static boolean changed(String wantedList, String haveList, boolean allFilesThere) {
        return haveList == null || !haveList.equals(wantedList) || !allFilesThere;
    }

    /** True when the stage's {@code runtime-list} differs from the SHA-256 of the list the app carries. */
    static boolean stageDiffers(String stageListSha, String wantedListSha) {
        return wantedListSha != null && !wantedListSha.equals(stageListSha);
    }

    /**
     * The marker of the image set root listed: the manifest's length and mtime, and then @addonPart (HostedAddon.stampPart)
     * when the GPU add-on or its list is in the folder. Root refuses a start when the folder holds a file its lists do not
     * name, so laying or replacing the add-on must make root list again; a set without the add-on keeps exactly the stamp it
     * always had (no needless listing after an app update on a phone that has none).
     */
    static String imageStamp(long manifestLength, long manifestModified, String addonPart) {
        String s = manifestLength + ":" + manifestModified;
        return addonPart == null || addonPart.equals(NO_ADDON) ? s : s + ":" + addonPart;
    }

    /** HostedAddon.stampPart of a folder with neither file. */
    static final String NO_ADDON = "-:-:-:-";

    /**
     * Whether {@code image-list} is to run: the stage says it has no lists, or it has (said "present") but the image
     * set changed since this app last had them made (a stamp kept then differs from {@code nowStamp}). A stamp never
     * kept (an empty string) does not force a run.
     */
    static boolean listImage(boolean listsSaid, boolean listsPresent, String keptStamp, String nowStamp) {
        if (listsSaid && !listsPresent) {
            return true;
        }
        return listsSaid && keptStamp != null && !keptStamp.isEmpty() && !keptStamp.equals(nowStamp);
    }

    // ---- Android part

    /** What the app would write: the list, its hash, and where each file comes from (null source: runtime.json). */
    static final class Plan {
        /** Why no runtime can be made (words for the screen); null when the plan is whole. */
        final String problem;
        final String listText;
        final String listSha;
        /** Name to SHA-256, sorted by name. */
        final Map<String, String> shas;
        final byte[] json;

        private Plan(String problem, String listText, String listSha, Map<String, String> shas, byte[] json) {
            this.problem = problem;
            this.listText = listText;
            this.listSha = listSha;
            this.shas = shas;
            this.json = json;
        }

        static Plan problem(String text) {
            return new Plan(text, null, null, Collections.<String, String>emptyMap(), null);
        }
    }

    static File folder(Context c) {
        return new File(c.getFilesDir(), FOLDER);
    }

    static File runtimeDir(Context c) {
        return new File(folder(c), RUNTIME_DIR);
    }

    static File listFile(Context c) {
        return new File(folder(c), LIST_FILE);
    }

    /** Reads what this build carries and says what the runtime would be; writes nothing. Never throws. */
    static Plan plan(Context c) {
        List<String> missing = new ArrayList<>();
        Map<String, String> shas = new LinkedHashMap<>();
        File libs = new File(c.getApplicationInfo().nativeLibraryDir);
        for (Part p : PARTS) {
            String sha = null;
            try {
                if (p.library) {
                    File f = new File(libs, p.source);
                    if (f.isFile()) {
                        try (InputStream in = new FileInputStream(f)) {
                            sha = sha256(in);
                        }
                    }
                } else {
                    try (InputStream in = c.getAssets().open(p.source)) {
                        sha = sha256(in);
                    }
                }
            } catch (IOException e) {
                sha = null;
            }
            if (sha == null) {
                missing.add(p.source);
            } else {
                shas.put(p.name, sha);
            }
        }
        String why = missingText(missing);
        if (why != null) {
            return Plan.problem(why);
        }
        String version;
        try (InputStream in = c.getAssets().open(HOSTED_JSON_ASSET)) {
            version = version(new String(RootedRoot.readAll(in), StandardCharsets.UTF_8));
        } catch (IOException e) {
            version = null;
        }
        if (version == null) {
            return Plan.problem("The engine's version is not in this build's assets/" + HOSTED_JSON_ASSET
                    + ", so the runtime cannot be made.");
        }
        byte[] json = json(version).getBytes(StandardCharsets.UTF_8);
        shas.put(JSON_NAME, RootedRoot.sha256(json));
        String list = listText(shas);
        return new Plan(null, list, listSha(list), Collections.unmodifiableMap(new TreeMap<>(shas)), json);
    }

    /**
     * Makes {@code files/rooted/runtime/} and its list as {@code plan} says, unless they already are so. Returns true
     * when it rebuilt. The list is written last, so a rebuild that stopped halfway is made again next time.
     */
    static boolean build(Context c, Plan plan) throws IOException {
        if (plan.problem != null) {
            throw new IOException(plan.problem);
        }
        File dir = runtimeDir(c);
        File list = listFile(c);
        String have = null;
        if (list.isFile()) {
            try (InputStream in = new FileInputStream(list)) {
                have = new String(RootedRoot.readAll(in), StandardCharsets.UTF_8);
            }
        }
        boolean there = dir.isDirectory();
        for (String name : plan.shas.keySet()) {
            if (!new File(dir, name).isFile()) {
                there = false;
                break;
            }
        }
        if (!changed(plan.listText, have, there)) {
            return false;
        }
        File parent = folder(c);
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot make " + parent.getPath());
        }
        File fresh = new File(parent, RUNTIME_DIR + ".new");
        deleteTree(fresh);
        list.delete();
        Map<String, Part> byName = new LinkedHashMap<>();
        for (Part p : PARTS) {
            byName.put(p.name, p);
        }
        File libs = new File(c.getApplicationInfo().nativeLibraryDir);
        for (Map.Entry<String, String> e : plan.shas.entrySet()) {
            String name = e.getKey();
            File out = new File(fresh, name);
            File folder = out.getParentFile();
            if (!folder.isDirectory() && !folder.mkdirs()) {
                throw new IOException("cannot make " + folder.getPath());
            }
            String got;
            Part p = byName.get(name);
            if (p == null) {
                try (OutputStream o = new FileOutputStream(out)) {
                    o.write(plan.json);
                }
                got = RootedRoot.sha256(plan.json);
            } else if (p.library) {
                try (InputStream in = new FileInputStream(new File(libs, p.source))) {
                    got = copy(in, out);
                }
            } else {
                try (InputStream in = c.getAssets().open(p.source)) {
                    got = copy(in, out);
                }
            }
            if (!got.equals(e.getValue())) {
                deleteTree(fresh);
                throw new IOException(name + " changed while the runtime was being made; try again.");
            }
            out.setReadable(true, true);
            out.setWritable(true, true);
            out.setExecutable(executable(name), true);
        }
        deleteTree(dir);
        if (!fresh.renameTo(dir)) {
            throw new IOException("cannot move " + fresh.getPath() + " into place");
        }
        try (OutputStream o = new FileOutputStream(list)) {
            o.write(plan.listText.getBytes(StandardCharsets.UTF_8));
        }
        list.setReadable(true, true);
        list.setWritable(true, true);
        return true;
    }

    private static String copy(InputStream in, File out) throws IOException {
        try (OutputStream o = new FileOutputStream(out)) {
            MessageDigest d = digest();
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) {
                d.update(b, 0, n);
                o.write(b, 0, n);
            }
            return hex(d.digest());
        }
    }

    private static String sha256(InputStream in) throws IOException {
        MessageDigest d = digest();
        byte[] b = new byte[1 << 16];
        int n;
        while ((n = in.read(b)) > 0) {
            d.update(b, 0, n);
        }
        return hex(d.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] d) {
        StringBuilder s = new StringBuilder();
        for (byte x : d) {
            s.append(String.format(java.util.Locale.ROOT, "%02x", x & 0xff));
        }
        return s.toString();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteTree(k);
            }
        }
        f.delete();
    }
}

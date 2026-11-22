package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the phone fetches from Apple for the hosted XNU mode and the image set it makes of it: setup/hosted27.json,
 * read and checked here once so that the steps (HostedSetupCore) can trust it. The file pins one build (iOS 27.0.1,
 * iPhone18,2): the IPSW's URL, the 13 members the phone takes out of it (size, CRC-32 and a SHA-384 or SHA-256 each;
 * the two AEA images have none of their own), and the files of the set with their size and SHA-256, the three images
 * with the SHA-256 of their chunk hash list too (HostedHashList).
 *
 * The file also carries what the later steps need to finish the set on the phone (K2): "manifest" (the constants of
 * manifest.json, in its order, and files[].entry, what the manifest lists for each of these files), "seed" (the
 * constants of the seed job) and "kit" (the OneiOS files and signed binaries the job runs, as one tar and one pin each).
 * A plan without them still reads (the four K1 steps do not need them); the steps that do, ask for them (need*).
 *
 * Every check is on the file's own consistency, so a pin that was mistyped is caught on the first read and not after
 * 11 GB: hex lengths, paths, roles, that every member lands somewhere and every file comes from a member. No Android
 * classes (MiniJson, not org.json): it runs on a PC JVM for the tests.
 */
final class HostedSetupPlan {
    static final int CHUNK = 1 << 20;
    /** The only format this reader knows. */
    static final int FORMAT = 1;
    /** The roles the steps cannot do without: the three images. */
    static final String[] IMAGE_ROLES = {"os", "systemos", "app"};

    /** One member of the IPSW's zip. */
    static final class Member {
        /** Its name in the zip ("Firmware/043-69297-793.dmg.trustcache"). */
        final String name;
        final String role;
        final String component;
        /** Its size once unpacked (the zip entry's own size; an AEA member is the encrypted file's). */
        final long bytes;
        /** 0 stored, 8 deflated. */
        final int method;
        /** Its size inside the zip when deflated, else 0. */
        final long zipBytes;
        /** Eight hex digits, lower case. */
        final String crc32;
        /** SHA-384 of the unpacked bytes (hex), or null. */
        final String sha384;
        /** SHA-256 of the unpacked bytes (hex), or null. */
        final String sha256;
        /** An AEA image: no hash of its own, the decrypted image is pinned in files. */
        final boolean aea;
        /** Where it goes in the image set, or null for an input. */
        final String to;
        /** Kept for the later steps and not part of the set (kernel, device tree, the two plists). */
        final boolean input;

        Member(String name, String role, String component, long bytes, int method, long zipBytes, String crc32, String sha384,
                String sha256, boolean aea, String to, boolean input) {
            this.name = name;
            this.role = role;
            this.component = component;
            this.bytes = bytes;
            this.method = method;
            this.zipBytes = zipBytes;
            this.crc32 = crc32;
            this.sha384 = sha384;
            this.sha256 = sha256;
            this.aea = aea;
            this.to = to;
            this.input = input;
        }

        /** The name without its folder: what the member is called once it is fetched. */
        String leaf() {
            return name.substring(name.lastIndexOf('/') + 1);
        }

        /** "SHA-384" or "SHA-256", whichever the pin is; null for an AEA member. */
        String algorithm() {
            return sha384 != null ? "SHA-384" : sha256 != null ? "SHA-256" : null;
        }

        /** The pinned digest of the unpacked bytes (hex), or null. */
        String digest() {
            return sha384 != null ? sha384 : sha256;
        }

        /** What the member takes from the download: its zip size when deflated, else its own. */
        long downloadBytes() {
            return method == 8 ? zipBytes : bytes;
        }
    }

    /** A chunk hash list's pins. */
    static final class Hashes {
        final String path;
        final long size;
        final String sha256;

        Hashes(String path, long size, String sha256) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    /** One file of the image set. */
    static final class FileSpec {
        final String path;
        final String role;
        final long size;
        final String sha256;
        /** Its chunk hash list (the three images), else null. */
        final Hashes hashes;
        /**
         * What manifest.json lists for it after path, size, sha256 and role (which are the fields above), in the manifest's
         * order (source, format, read_only, hashes, apfs), as MiniJson read it; null when the plan has none.
         */
        final Map<String, Object> entry;

        FileSpec(String path, String role, long size, String sha256, Hashes hashes) {
            this(path, role, size, sha256, hashes, null);
        }

        FileSpec(String path, String role, long size, String sha256, Hashes hashes, Map<String, Object> entry) {
            this.path = path;
            this.role = role;
            this.size = size;
            this.sha256 = sha256;
            this.hashes = hashes;
            this.entry = entry == null ? null : Collections.unmodifiableMap(entry);
        }
    }

    /** The keys of manifest.json up to "tweaks", in the order Python's json.dumps writes them (files come after). */
    static final String[] MANIFEST_KEYS = {"format", "name", "id", "os", "version", "build", "device", "board", "arch", "chip_id",
            "board_id", "profile", "source", "stage", "chunk", "data", "kernel", "tweaks"};
    /** The only value besides "" that the seed job's ROOTTWEAK_ARGS knows (the job script refuses any other). */
    static final String NO_AWAKE = "--no-awake";

    /** The constants of manifest.json: what is the same in every set of this build; the job and the measured files add the rest. */
    static final class ManifestPins {
        /** format ... kernel in manifest.json's order (MiniJson's values: numbers are Double); "tweaks" is not in it. */
        final Map<String, Object> head;
        /** data.seed's and the kernel's names in the set. */
        final String dataSeed, kernel;
        /** tweaks: hook, hook_sha256, commit, dirty (the manifest's "info" is the job's hook-info.json). */
        final String hook, hookSha256, commit;
        final boolean dirty;

        ManifestPins(Map<String, Object> head, String dataSeed, String kernel, String hook, String hookSha256, String commit,
                boolean dirty) {
            this.head = Collections.unmodifiableMap(head);
            this.dataSeed = dataSeed;
            this.kernel = kernel;
            this.hook = hook;
            this.hookSha256 = hookSha256;
            this.commit = commit;
            this.dirty = dirty;
        }
    }

    /** The seed job's constants (the job script's placeholders). */
    static final class Seed {
        /** The profile's [data] epoch: every member the hook added gets this mtime. */
        final long epoch;
        /** 2 or 3: the UI scale the image is made for. */
        final int scale;
        /** What tree-copy of /private/var must report. */
        final long entries;
        /** "" or "--no-awake" (the SpringBoard keys that keep the guest's display awake are left out). */
        final String roottweakArgs;
        /** What the job gives for each known roottweakArgs (reproduced on a PC); empty when the plan pins none. */
        final List<Expect> expect;

        Seed(long epoch, int scale, long entries, String roottweakArgs, List<Expect> expect) {
            this.epoch = epoch;
            this.scale = scale;
            this.entries = entries;
            this.roottweakArgs = roottweakArgs;
            this.expect = Collections.unmodifiableList(expect);
        }

        /** The pinned result for @args ("" or "--no-awake"), or null. */
        Expect expectFor(String args) {
            for (Expect x : expect) {
                if (x.roottweakArgs.equals(args)) {
                    return x;
                }
            }
            return null;
        }
    }

    /**
     * What the seed job gives for one roottweakArgs: the seed's size and SHA-256 and every overlay file (paths as the set
     * has them, "overlay/userland/..."). The app compares the phone's result with it and only says so: a difference is a
     * note in the log, never a stop.
     */
    static final class Expect {
        final String roottweakArgs;
        final String seedSha256;
        final long seedBytes;
        final List<KitFile> overlay;

        Expect(String roottweakArgs, String seedSha256, long seedBytes, List<KitFile> overlay) {
            this.roottweakArgs = roottweakArgs;
            this.seedSha256 = seedSha256;
            this.seedBytes = seedBytes;
            this.overlay = Collections.unmodifiableList(overlay);
        }
    }

    /** One file of the kit tar. */
    static final class KitFile {
        final String path;
        final long size;
        final String sha256;

        KitFile(String path, long size, String sha256) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    /** The kit: one tar of the OneiOS files and signed iOS binaries the seed job runs, and a pin for each file in it. */
    static final class Kit {
        final String url;
        final long size;
        final String sha256;
        final List<KitFile> files;

        Kit(String url, long size, String sha256, List<KitFile> files) {
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
            this.files = Collections.unmodifiableList(files);
        }

        KitFile file(String path) {
            for (KitFile f : files) {
                if (f.path.equals(path)) {
                    return f;
                }
            }
            return null;
        }
    }

    /**
     * What makes the kernel collection on the phone (the "kernelKit" block): one tar, the kernelcache member the job reads
     * and what the job must give back. The tar is the kit's shape (HostedKit takes it): OneiOS's prelink tool built for the
     * helper VM, the hosted kernel xnu.macho (built with a stand-in where UniXNU links Apple's corecrypto, so it holds none),
     * the prelink's data files. The result is pinned byte for byte: the kernel collection, its chunk hash list and the one
     * line the audit leaves.
     */
    static final class KernelKit {
        /** The tar and its files, as for the kit. */
        final Kit kit;
        /** The IPSW member (its plan name) whose IM4P the job decodes: the kernelcache. */
        final String member;
        /** SHA-256 of the decoded kernelcache (what OneiOS's profile pins and the job checks). */
        final String decodedSha256;
        /** The collection the job must make, its hash list and the audit summary (size and SHA-256 each). */
        final KitFile kernel, hashes, summary;

        KernelKit(Kit kit, String member, String decodedSha256, KitFile kernel, KitFile hashes, KitFile summary) {
            this.kit = kit;
            this.member = member;
            this.decodedSha256 = decodedSha256;
            this.kernel = kernel;
            this.hashes = hashes;
            this.summary = summary;
        }
    }

    final String url;
    final long ipswBytes;
    final String id, version, build, device;
    final int chunk;
    final List<Member> members;
    final List<FileSpec> files;
    /** The K2 blocks; null when the file has none (needManifest(), needSeed() and needKit() say so in words). */
    final ManifestPins manifest;
    final Seed seed;
    final Kit kit;
    /** The kernel job's pins; null when the file has none (needKernelKit() says so). */
    final KernelKit kernelKit;

    private HostedSetupPlan(String url, long ipswBytes, String id, String version, String build, String device, int chunk,
            List<Member> members, List<FileSpec> files, ManifestPins manifest, Seed seed, Kit kit, KernelKit kernelKit) {
        this.url = url;
        this.ipswBytes = ipswBytes;
        this.id = id;
        this.version = version;
        this.build = build;
        this.device = device;
        this.chunk = chunk;
        this.members = Collections.unmodifiableList(members);
        this.files = Collections.unmodifiableList(files);
        this.manifest = manifest;
        this.seed = seed;
        this.kit = kit;
        this.kernelKit = kernelKit;
    }

    ManifestPins needManifest() throws IOException {
        if (manifest == null) {
            throw bad("it has no \"manifest\" block (the pins of this build are older than the manifest step)");
        }
        return manifest;
    }

    Seed needSeed() throws IOException {
        if (seed == null) {
            throw bad("it has no \"seed\" block");
        }
        return seed;
    }

    Kit needKit() throws IOException {
        if (kit == null) {
            throw bad("it has no \"kit\" block");
        }
        return kit;
    }

    KernelKit needKernelKit() throws IOException {
        if (kernelKit == null) {
            throw bad("it has no \"kernelKit\" block");
        }
        return kernelKit;
    }

    /** The member that goes to @to in the set, or null. */
    Member memberFor(String to) {
        for (Member m : members) {
            if (to.equals(m.to)) {
                return m;
            }
        }
        return null;
    }

    Member memberByRole(String role) {
        for (Member m : members) {
            if (m.role.equals(role)) {
                return m;
            }
        }
        return null;
    }

    FileSpec file(String path) {
        for (FileSpec f : files) {
            if (f.path.equals(path)) {
                return f;
            }
        }
        return null;
    }

    /** The files with a chunk hash list: the three images, in the file's order. */
    List<FileSpec> images() {
        List<FileSpec> out = new ArrayList<>();
        for (FileSpec f : files) {
            if (f.hashes != null) {
                out.add(f);
            }
        }
        return out;
    }

    /** Bytes the 13 members take from the download (zip sizes: the deflated ones are smaller than they unpack to). */
    long downloadBytes() {
        long n = 0;
        for (Member m : members) {
            n += m.downloadBytes();
        }
        return n;
    }

    /** "iOS 27.0.1 (24A446) for iPhone18,2", for the screens. */
    String title() {
        return "iOS " + version + " (" + build + ") for " + device;
    }

    // -- reading ----------------------------------------------------------------------------------------------

    static HostedSetupPlan load(File f) throws IOException {
        if (!f.isFile() || f.length() > (4 << 20)) {
            throw bad(f.getPath() + " is not there or is too big to be the plan");
        }
        return parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    private static IOException bad(String what) {
        return new IOException("hosted27.json: " + what);
    }

    /** Whether @s (already lower-cased) is exactly @len hex digits; Character.digit would take other scripts' digits too. */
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

    /** A string field that must be there; @what says whose it is. */
    private static String text(Map<?, ?> m, String key, String what) throws IOException {
        String s = MiniJson.str(m, key);
        if (s.isEmpty()) {
            throw bad(what + " has no \"" + key + "\"");
        }
        return s;
    }

    /** A whole number field (not a fraction, not negative, within a double's exact range). */
    private static long whole(Map<?, ?> m, String key, String what) throws IOException {
        Object o = m.get(key);
        if (!(o instanceof Double)) {
            throw bad(what + " has no number \"" + key + "\"");
        }
        double d = (Double) o;
        if (d != Math.rint(d) || d < 0 || d > 9007199254740992.0) {
            throw bad(what + ": \"" + key + "\" is not a whole number of bytes (" + o + ")");
        }
        return (long) d;
    }

    /** A hex field of exactly @len digits, lower-cased; null when the key is absent and @required is false. */
    private static String hex(Map<?, ?> m, String key, int len, String what, boolean required) throws IOException {
        if (!m.containsKey(key)) {
            if (required) {
                throw bad(what + " has no \"" + key + "\"");
            }
            return null;
        }
        String s = MiniJson.str(m, key);
        if (!isHex(s.toLowerCase(Locale.ROOT), len)) {
            throw bad(what + ": \"" + key + "\" is not " + len + " hex digits (\"" + s + "\")");
        }
        return s.toLowerCase(Locale.ROOT);
    }

    private static String path(Map<?, ?> m, String key, String what) throws IOException {
        String p = text(m, key, what);
        if (!HostedImage.safePath(p)) {
            throw bad(what + ": \"" + p + "\" is not a safe relative path");
        }
        return p;
    }

    private static Map<?, ?> object(Object o, String what) throws IOException {
        if (!(o instanceof Map)) {
            throw bad(what + " is not an object");
        }
        return (Map<?, ?>) o;
    }

    private static List<?> array(Object o, String what) throws IOException {
        if (!(o instanceof List) || ((List<?>) o).isEmpty()) {
            throw bad(what + " is not a list with something in it");
        }
        return (List<?>) o;
    }

    /** The plan of @json, every consistency check made; an IOException says what is wrong. */
    static HostedSetupPlan parse(String json) throws IOException {
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map)) {
            throw bad("it is not a JSON object");
        }
        Map<?, ?> top = (Map<?, ?>) root;
        if (MiniJson.num(top, "format", -1) != FORMAT) {
            throw bad("format " + (int) MiniJson.num(top, "format", -1) + " is not the one this app reads (" + FORMAT + ")");
        }
        String id = text(top, "id", "the plan"), version = text(top, "version", "the plan"),
                build = text(top, "build", "the plan"), device = text(top, "device", "the plan");
        if (whole(top, "chunk", "the plan") != CHUNK) {
            throw bad("chunk is not " + CHUNK);
        }
        Map<?, ?> source = object(top.get("source"), "\"source\"");
        String url = text(source, "url", "\"source\"");
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw bad("the IPSW's url \"" + url + "\" is not an http(s) address");
        }
        long ipswBytes = whole(source, "bytes", "\"source\"");
        if (ipswBytes <= 0) {
            throw bad("the IPSW's size is 0");
        }

        List<Member> members = new ArrayList<>();
        Set<String> names = new HashSet<>(), leaves = new HashSet<>(), roles = new HashSet<>(), targets = new HashSet<>();
        for (Object o : array(source.get("members"), "\"source.members\"")) {
            Map<?, ?> m = object(o, "a member");
            String name = path(m, "name", "a member");
            String what = "member " + name;
            String role = text(m, "role", what);
            if (!names.add(name)) {
                throw bad(what + " is listed twice");
            }
            if (!roles.add(role)) {
                throw bad("two members have the role " + role);
            }
            String leaf = name.substring(name.lastIndexOf('/') + 1);
            if (!leaves.add(leaf)) {
                throw bad(what + ": another member is called " + leaf + " too (they are fetched into one folder)");
            }
            long bytes = whole(m, "bytes", what);
            if (bytes <= 0) {
                throw bad(what + " has no size");
            }
            long method = whole(m, "method", what);
            if (method != 0 && method != 8) {
                throw bad(what + ": zip method " + method + " is neither stored (0) nor deflated (8)");
            }
            long zipBytes = m.containsKey("zipBytes") ? whole(m, "zipBytes", what) : 0;
            if (method == 8 && zipBytes <= 0) {
                throw bad(what + " is deflated and has no zipBytes");
            }
            if (method == 0 && zipBytes != 0) {
                throw bad(what + " is stored and has zipBytes");
            }
            String crc = hex(m, "crc32", 8, what, true);
            String sha384 = hex(m, "sha384", 96, what, false), sha256 = hex(m, "sha256", 64, what, false);
            boolean aea = MiniJson.bool(m, "aea"), input = MiniJson.bool(m, "input");
            if (name.endsWith(".aea") != aea) {
                throw bad(what + (aea ? " has aea:true but is not an .aea file" : " is an .aea file without aea:true"));
            }
            if (!aea && sha384 == null && sha256 == null) {
                throw bad(what + " has neither sha384 nor sha256");
            }
            String to = m.containsKey("to") ? path(m, "to", what) : null;
            if ((to == null) == !input) {
                throw bad(what + " must go either to a place in the set (\"to\") or be an input, not both and not neither");
            }
            if (to != null && !targets.add(to)) {
                throw bad("two members go to " + to);
            }
            if (aea && to == null) {
                throw bad(what + " is an AEA image and must go to the set");
            }
            members.add(new Member(name, role, MiniJson.str(m, "component"), bytes, (int) method, zipBytes, crc, sha384, sha256,
                    aea, to, input));
        }

        List<FileSpec> files = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        for (Object o : array(top.get("files"), "\"files\"")) {
            Map<?, ?> f = object(o, "a file");
            String path = path(f, "path", "a file");
            String what = "file " + path;
            if (!paths.add(path)) {
                throw bad(what + " is listed twice");
            }
            String role = text(f, "role", what);
            long size = whole(f, "size", what);
            String sha = hex(f, "sha256", 64, what, true);
            Hashes hashes = null;
            if (f.containsKey("hashes")) {
                Map<?, ?> h = object(f.get("hashes"), what + "'s \"hashes\"");
                String hp = path(h, "path", what + "'s hash list");
                long hs = whole(h, "size", what + "'s hash list");
                hashes = new Hashes(hp, hs, hex(h, "sha256", 64, what + "'s hash list", true));
            }
            Map<String, Object> entry = null;
            if (f.containsKey("entry")) {
                // (what it holds is checked with the other K2 blocks, after the pairs: checkEntry)
                entry = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : object(f.get("entry"), what + "'s \"entry\"").entrySet()) {
                    entry.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            files.add(new FileSpec(path, role, size, sha, hashes, entry));
        }

        // the pairs: every member that lands in the set has its file, and every file has its member
        Map<String, FileSpec> byPath = new LinkedHashMap<>();
        Set<String> listPaths = new HashSet<>();
        for (FileSpec f : files) {
            byPath.put(f.path, f);
            if (f.hashes == null) {
                continue;
            }
            if (!f.hashes.path.equals(f.path + ".hashes")) {
                throw bad("file " + f.path + ": its hash list is called " + f.hashes.path + ", not " + f.path + ".hashes");
            }
            if (!listPaths.add(f.hashes.path) || paths.contains(f.hashes.path)) {
                throw bad(f.hashes.path + " is named twice");
            }
            long want = HostedHashList.listSize(f.size, CHUNK);
            if (f.hashes.size != want) {
                throw bad("file " + f.path + ": its hash list is pinned at " + f.hashes.size + " bytes, a list of " + f.size
                        + " bytes in chunks of " + CHUNK + " is " + want);
            }
        }
        Set<String> unmade = new LinkedHashSet<>(byPath.keySet());
        for (Member m : members) {
            if (m.to == null) {
                continue;
            }
            FileSpec f = byPath.get(m.to);
            if (f == null) {
                throw bad("member " + m.name + " goes to " + m.to + ", which has no entry in \"files\"");
            }
            if (!f.role.equals(m.role)) {
                throw bad(m.to + " has the role " + f.role + ", its member " + m.name + " " + m.role);
            }
            if (!m.aea && f.size != m.bytes) {
                throw bad(m.to + " is pinned at " + f.size + " bytes, its member " + m.name + " unpacks to " + m.bytes);
            }
            unmade.remove(m.to);
        }
        if (!unmade.isEmpty()) {
            throw bad("no member makes " + unmade.iterator().next());
        }
        // the three images are what the steps are for, and each needs its hash list pin
        for (String role : IMAGE_ROLES) {
            String to = null;
            for (Member m : members) {
                if (m.role.equals(role)) {
                    to = m.to;
                }
            }
            if (to == null) {
                throw bad("no member of the role " + role + " goes to the set");
            }
            if (byPath.get(to).hashes == null) {
                throw bad(to + " is an image and has no hash list pin");
            }
        }

        // the K2 blocks: all optional, each checked when it is there
        ManifestPins manifest = top.containsKey("manifest")
                ? manifestPins(top.get("manifest"), id, version, build, device, url, ipswBytes, MiniJson.str(source, "sha256")) : null;
        Seed seed = top.containsKey("seed") ? seed(top.get("seed")) : null;
        Kit kit = top.containsKey("kit") ? kit(top.get("kit"), "kit", "kit file") : null;
        KernelKit kernelKit = top.containsKey("kernelKit") ? kernelKit(top.get("kernelKit"), build, members) : null;
        for (FileSpec f : files) {
            if (f.entry != null) {
                checkEntry(f);
            }
        }
        if (manifest != null) {
            for (FileSpec f : files) {
                if (f.entry == null) {
                    throw bad("file " + f.path + " has no \"entry\" (the manifest lists it)");
                }
                for (String own : new String[] {f.path, f.hashes == null ? null : f.hashes.path}) {
                    if (own != null && (own.equals(manifest.dataSeed) || own.equals(manifest.kernel) || own.equals(manifest.kernel + ".hashes")
                            || own.equals(HostedImage.MANIFEST) || own.startsWith("overlay/"))) {
                        throw bad(own + " is a name that a later step makes (the seed, the kernel, the manifest or overlay/)");
                    }
                }
            }
            if (kit != null) {
                HostedSetupPlan.KitFile hook = kit.file(HOOK_IN_KIT);
                if (hook == null || !hook.sha256.equals(manifest.hookSha256)) {
                    throw bad("the kit's " + HOOK_IN_KIT + " is not the hook the manifest's tweaks.hook_sha256 names");
                }
            }
        }
        return new HostedSetupPlan(url, ipswBytes, id, version, build, device, CHUNK, members, files, manifest, seed, kit, kernelKit);
    }

    /** The hook's place in the kit: the file whose SHA-256 is the manifest's tweaks.hook_sha256. */
    static final String HOOK_IN_KIT = "oneios/userland/image-hook";

    /** @o's keys, in order, are exactly @expected (the writer writes a block in the order it is pinned in). */
    private static void keysAre(Map<?, ?> o, String what, String... expected) throws IOException {
        List<String> got = new ArrayList<>();
        for (Object k : o.keySet()) {
            got.add(String.valueOf(k));
        }
        if (!got.equals(java.util.Arrays.asList(expected))) {
            throw bad(what + " has the keys " + got + ", it must have exactly the keys " + java.util.Arrays.asList(expected) + " in that order");
        }
    }

    private static boolean uuid(String s) {
        return s.length() == 36 && s.matches("[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}");
    }

    /** What the manifest lists for a file after path, size, sha256 and role: an image has its list and its APFS volume. */
    private static void checkEntry(FileSpec f) throws IOException {
        String what = "file " + f.path + "'s \"entry\"";
        Map<String, Object> m = f.entry;
        // path, size, sha256 and role are the file's own pins: the writer writes them first and the entry holds the rest
        for (String k : new String[] {"path", "size", "sha256", "role"}) {
            if (m.containsKey(k)) {
                throw bad(what + " has \"" + k + "\": the writer takes that from the file's own pins");
            }
        }
        text(m, "format", what);
        if (f.hashes == null) {
            if (m.containsKey("hashes") || m.containsKey("apfs")) {
                throw bad(what + " names a hash list or an APFS container, and the file has no hash list pin");
            }
            return;
        }
        if (!f.hashes.path.equals(MiniJson.str(m, "hashes"))) {
            throw bad(what + " names the hash list \"" + MiniJson.str(m, "hashes") + "\", the file's is " + f.hashes.path);
        }
        // xnuhost reads the first APFS volume's uuid of every image (imageset.c)
        Map<?, ?> apfs = object(m.get("apfs"), what + "'s \"apfs\"");
        Map<?, ?> volume = object(array(apfs.get("volumes"), what + "'s apfs volumes").get(0), "the first APFS volume of " + f.path);
        if (!uuid(text(volume, "uuid", "the first APFS volume of " + f.path))) {
            throw bad("the first APFS volume of " + f.path + " has no uuid");
        }
    }

    private static ManifestPins manifestPins(Object o, String id, String version, String build, String device, String url, long ipswBytes,
            String ipswSha256) throws IOException {
        Map<?, ?> m = object(o, "\"manifest\"");
        String what = "\"manifest\"";
        keysAre(m, what, MANIFEST_KEYS);
        if (whole(m, "format", what) != FORMAT) {
            throw bad(what + " is of format " + MiniJson.num(m, "format", -1) + ", not " + FORMAT);
        }
        if (!"oneios-image".equals(MiniJson.str(m, "name"))) {
            throw bad(what + ": name must be oneios-image (xnuhost refuses another)");
        }
        for (String[] same : new String[][] {{"id", id}, {"version", version}, {"build", build}, {"device", device}}) {
            if (!same[1].equals(MiniJson.str(m, same[0]))) {
                throw bad(what + " says " + same[0] + " \"" + MiniJson.str(m, same[0]) + "\", the plan \"" + same[1] + "\"");
            }
        }
        if (build.length() > 15) {
            throw bad("the build " + build + " is longer than xnuhost keeps (15)");
        }
        for (String k : new String[] {"os", "board", "arch", "stage"}) {
            text(m, k, what);
        }
        whole(m, "chip_id", what);
        whole(m, "board_id", what);
        Map<?, ?> profile = object(m.get("profile"), what + "'s profile");
        keysAre(profile, what + "'s profile", "name", "file", "sha256");
        text(profile, "name", what + "'s profile");
        text(profile, "file", what + "'s profile");
        hex(profile, "sha256", 64, what + "'s profile", true);
        Map<?, ?> source = object(m.get("source"), what + "'s source");
        keysAre(source, what + "'s source", "ipsw_url", "ipsw_size", "ipsw_sha256");
        if (!url.equals(MiniJson.str(source, "ipsw_url")) || whole(source, "ipsw_size", what + "'s source") != ipswBytes
                || !ipswSha256.equalsIgnoreCase(MiniJson.str(source, "ipsw_sha256"))) {
            throw bad(what + "'s source is not the IPSW the plan's \"source\" names");
        }
        if (whole(m, "chunk", what) != CHUNK) {
            throw bad(what + ": chunk is not " + CHUNK);
        }
        Map<?, ?> data = object(m.get("data"), what + "'s data");
        keysAre(data, what + "'s data", "seed", "volume_uuid", "volume_name", "case_sensitive", "store_gib");
        String seedName = text(data, "seed", what + "'s data");
        if (!HostedManifest.pathOk(seedName)) {
            throw bad(what + "'s data.seed \"" + seedName + "\" is not a path xnuhost accepts");
        }
        if (!uuid(text(data, "volume_uuid", what + "'s data"))) {
            throw bad(what + "'s data.volume_uuid is not a uuid");
        }
        if (text(data, "volume_name", what + "'s data").length() > 31) {
            throw bad(what + "'s data.volume_name is longer than xnuhost keeps (31)");
        }
        if (!(data.get("case_sensitive") instanceof Boolean)) {
            throw bad(what + "'s data.case_sensitive is not true or false");
        }
        long gib = whole(data, "store_gib", what + "'s data");
        if (gib < 1 || gib > 4096) {
            throw bad(what + "'s data.store_gib " + gib + " is not between 1 and 4096");
        }
        String kernel = text(m, "kernel", what);
        if (!HostedManifest.pathOk(kernel) || !HostedManifest.pathOk(kernel + ".hashes")) {
            throw bad(what + "'s kernel \"" + kernel + "\" is not a path xnuhost accepts");
        }
        Map<?, ?> tweaks = object(m.get("tweaks"), what + "'s tweaks");
        keysAre(tweaks, what + "'s tweaks", "hook", "hook_sha256", "commit", "dirty");
        String hook = text(tweaks, "hook", what + "'s tweaks");
        String hookSha = hex(tweaks, "hook_sha256", 64, what + "'s tweaks", true);
        String commit = hex(tweaks, "commit", 40, what + "'s tweaks", true);
        if (!(tweaks.get("dirty") instanceof Boolean)) {
            throw bad(what + "'s tweaks.dirty is not true or false");
        }
        Map<String, Object> head = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            if (!"tweaks".equals(e.getKey())) {
                head.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return new ManifestPins(head, seedName, kernel, hook, hookSha, commit, (Boolean) tweaks.get("dirty"));
    }

    private static Seed seed(Object o) throws IOException {
        String what = "\"seed\"";
        Map<?, ?> m = object(o, what);
        long epoch = whole(m, "epoch", what), scale = whole(m, "scale", what), entries = whole(m, "entries", what);
        if (epoch <= 0 || entries <= 0) {
            throw bad(what + " has no epoch or no entries");
        }
        if (scale != 2 && scale != 3) {
            throw bad(what + ": scale " + scale + " is not 2 or 3");
        }
        Object args = m.get("roottweakArgs");
        if (!(args instanceof String) || !(args.equals("") || args.equals(NO_AWAKE))) {
            throw bad(what + ": roottweakArgs must be \"\" or \"" + NO_AWAKE + "\" (the only ones the job script knows)");
        }
        List<Expect> expect = new ArrayList<>();
        if (m.containsKey("expect")) {
            Set<String> seen = new HashSet<>();
            for (Object o2 : array(m.get("expect"), "\"seed.expect\"")) {
                Map<?, ?> x = object(o2, "a seed.expect entry");
                Object xa = x.get("roottweakArgs");
                if (!(xa instanceof String) || !(xa.equals("") || xa.equals(NO_AWAKE))) {
                    throw bad("a seed.expect entry has roottweakArgs that is not \"\" or \"" + NO_AWAKE + "\"");
                }
                String w = "seed.expect for \"" + xa + "\"";
                if (!seen.add((String) xa)) {
                    throw bad(w + " is listed twice");
                }
                String sha = hex(x, "seedSha256", 64, w, true);
                long bytes = whole(x, "seedBytes", w);
                if (bytes <= 0) {
                    throw bad(w + " has no seedBytes");
                }
                List<KitFile> files = new ArrayList<>();
                Set<String> paths = new HashSet<>();
                for (Object f : array(x.get("overlay"), w + "'s overlay")) {
                    Map<?, ?> fm = object(f, "an overlay file of " + w);
                    String p = path(fm, "path", "an overlay file of " + w);
                    if (!p.startsWith("overlay/")) {
                        throw bad(w + ": " + p + " is not under overlay/");
                    }
                    if (!paths.add(p)) {
                        throw bad(w + ": " + p + " is listed twice");
                    }
                    files.add(new KitFile(p, whole(fm, "size", w + ": " + p), hex(fm, "sha256", 64, w + ": " + p, true)));
                }
                expect.add(new Expect((String) xa, sha, bytes, files));
            }
        }
        return new Seed(epoch, (int) scale, entries, (String) args, expect);
    }

    /** The longest name a kit file may have: the in.tar of the job (ustar) holds it as kit/PATH in at most 100 bytes. */
    static final int KIT_PATH_MAX = 96;

    private static Kit kit(Object o, String key, String label) throws IOException {
        String what = "\"" + key + "\"";
        Map<?, ?> m = object(o, what);
        String url = text(m, "url", what);
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw bad(what + "'s url \"" + url + "\" is not an http(s) address");
        }
        long size = whole(m, "size", what);
        if (size <= 0) {
            throw bad(what + " has no size");
        }
        String sha = hex(m, "sha256", 64, what, true);
        List<KitFile> files = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        for (Object f : array(m.get("files"), "\"" + key + ".files\"")) {
            Map<?, ?> k = object(f, "a " + label);
            String path = path(k, "path", "a " + label);
            String w = label + " " + path;
            if (path.getBytes(StandardCharsets.UTF_8).length > KIT_PATH_MAX) {
                throw bad(w + " has a name longer than " + KIT_PATH_MAX + " bytes (the job's tar holds it as kit/NAME)");
            }
            if (!paths.add(path)) {
                throw bad(w + " is listed twice");
            }
            files.add(new KitFile(path, whole(k, "size", w), hex(k, "sha256", 64, w, true)));
        }
        for (String p : paths) {
            for (int i = p.indexOf('/'); i >= 0; i = p.indexOf('/', i + 1)) {
                if (paths.contains(p.substring(0, i))) {
                    throw bad(label + " " + p.substring(0, i) + " is a file and a folder (" + p + " is below it)");
                }
            }
        }
        return new Kit(url, size, sha, files);
    }

    /** The files the kernel job's script refuses to start without, for @build (the plan names them so that a mistake shows on the first read). */
    static String[] kernelKitRequired(String build) {
        return new String[] {"bin/oneios-tool", "kernel/xnu.macho", "oneios/kernel/prelink/pairs-" + build + ".json",
                "oneios/kernel/prelink/stubs-" + build + ".json", "oneios/kernel/prelink/reviewed-" + build + "-v54.json",
                "oneios/kernel/unixnu/profiles/os/ios-27.0.1-" + build + "/profile.toml", "oneios/external/XnuPrelink/fileset_match.py",
                "oneios/external/XnuPrelink/kc_image.py", "oneios/external/XnuPrelink/fileset_shape.py"};
    }

    private static KitFile result(Map<?, ?> r, String key) throws IOException {
        String what = "\"kernelKit.result." + key + "\"";
        Map<?, ?> m = object(r.get(key), what);
        long size = whole(m, "size", what);
        if (size <= 0) {
            throw bad(what + " has no size");
        }
        return new KitFile(key, size, hex(m, "sha256", 64, what, true));
    }

    private static KernelKit kernelKit(Object o, String build, List<Member> members) throws IOException {
        String what = "\"kernelKit\"";
        Map<?, ?> m = object(o, what);
        Kit kit = kit(o, "kernelKit", "kernel kit file");
        for (String need : kernelKitRequired(build)) {
            if (kit.file(need) == null) {
                throw bad(what + " has no file " + need + " (the job script needs it)");
            }
        }
        Map<?, ?> kc = object(m.get("kernelcache"), what + "'s kernelcache");
        String member = text(kc, "member", what + "'s kernelcache");
        Member found = null;
        for (Member mem : members) {
            if (mem.name.equals(member)) {
                found = mem;
            }
        }
        if (found == null || !"kernelcache".equals(found.role) || !found.input) {
            throw bad(what + "'s kernelcache member \"" + member + "\" is not the plan's kernelcache input");
        }
        String decoded = hex(kc, "decodedSha256", 64, what + "'s kernelcache", true);
        Map<?, ?> r = object(m.get("result"), what + "'s result");
        KitFile kernel = result(r, "kernel"), hashes = result(r, "hashes"), summary = result(r, "summary");
        if (kernel.size < HostedKernelImport.MIN_BYTES || kernel.size > HostedKernelImport.MAX_BYTES) {
            throw bad(what + "'s kernel is " + kernel.size + " bytes, outside what a kernel collection is");
        }
        long list = HostedHashList.listSize(kernel.size, CHUNK);
        if (hashes.size != list) {
            throw bad(what + "'s hash list is pinned at " + hashes.size + " bytes, a list of " + kernel.size + " bytes in chunks of " + CHUNK
                    + " is " + list);
        }
        if (summary.size > 4096) {
            throw bad(what + "'s audit summary is " + summary.size + " bytes, it is one line");
        }
        return new KernelKit(kit, member, decoded, new KitFile("kernel.kc", kernel.size, kernel.sha256),
                new KitFile("kernel.kc.hashes", hashes.size, hashes.sha256), new KitFile("kernel.kc.binds.summary", summary.size, summary.sha256));
    }
}

package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * What the tests of the hosted setup's later steps (kit, seed, kernel, manifest) share: a small synthetic kit (the same 25
 * paths the real one has, a few bytes each, packed with TarIo as the real tar is), the real pins with their kit and a few
 * sizes replaced to match it, a recording progress, and a kernel-shaped file.
 */
final class HostedK2Fixture {
    private HostedK2Fixture() {}

    /** JUnit's working directory is the app/ module folder. */
    static final File PINS = new File("../setup/hosted27.json");

    /**
     * Where the kit tar @tarName with the SHA-256 @sha256 is published: an asset of the release of the app's repository whose tag
     * is the name without ".tar", a dash and the hash's first eight digits. The real pins must name exactly this, so pins that
     * change without their address fail the build instead of sending a phone to the kit before them.
     */
    static String releaseUrl(String tarName, String sha256) {
        String tag = tarName.substring(0, tarName.length() - ".tar".length()) + "-" + sha256.substring(0, 8);
        return "https://github.com/" + CrashReport.REPO + "/releases/download/" + tag + "/" + tarName;
    }

    /** The real kit's paths (setup/hosted27.json kit.files), in its order. */
    static final String[] KIT_PATHS = {
            "bin/NativeAdrenoMetal.build.json", "bin/NativeAdrenoMetal.bundle/Info.plist", "bin/NativeAdrenoMetal.bundle/NativeAdrenoMetal",
            "bin/NativeAdrenoMetal.bundle/libvulkan_freedreno.dylib", "bin/NativeAdrenoMetal.bundle/oneios-target", "bin/helpers/dash",
            "bin/helpers/dropbear", "bin/helpers/oneios-bootstat", "bin/helpers/oneios-init", "bin/helpers/oneios-mg",
            "bin/helpers/oneios-seed", "bin/helpers/oneios-thermal", "oneios/scripts/image/imagetool.py", "oneios/userland/config/daemons.toml",
            "oneios/userland/config/device-iphone18,2.toml", "oneios/userland/config/prefs.toml", "oneios/userland/image-hook",
            "oneios/userland/roottweak/__init__.py", "oneios/userland/roottweak/bootcheck.py", "oneios/userland/roottweak/cli.py",
            "oneios/userland/roottweak/config.py", "oneios/userland/roottweak/launchd.py", "oneios/userland/roottweak/macho.py",
            "oneios/userland/roottweak/tree.py", "oneios/userland/roottweak/tweaks.py"};

    /** What the steps report. */
    static final class Rec implements PhoneSetup.Progress {
        final List<String> steps = new CopyOnWriteArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();
        /** Called with every step line (a test that cancels at a given point). */
        volatile Consumer<String> onStep;

        @Override
        public void step(String step, int pct, String text) {
            String line = step + " " + pct + " " + text;
            steps.add(line);
            Consumer<String> c = onStep;
            if (c != null) {
                c.accept(line);
            }
        }

        @Override
        public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
        }

        @Override
        public void log(String line) {
            logs.add(line);
        }

        String last() {
            return steps.isEmpty() ? "" : steps.get(steps.size() - 1);
        }
    }

    static String sha256(byte[] b) {
        try {
            return HostedHashList.hex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A synthetic kit: a few bytes per pinned path (the hook's file has a text of its own), and the tar they pack into. */
    static final class Kit {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        File tar;
        long tarSize;
        String tarSha;

        Kit(File dir, String... except) throws IOException {
            this(dir, KIT_PATHS, except);
        }

        /** A kit of @paths (the kernel kit's, a few bytes each) instead of the helper kit's. */
        Kit(File dir, String[] paths, String[] except) throws IOException {
            Random r = new Random(27);
            for (String p : paths) {
                if (java.util.Arrays.asList(except).contains(p)) {
                    continue;
                }
                byte[] b = new byte[200 + r.nextInt(3000)];
                r.nextBytes(b);
                files.put(p, p.equals(HostedSetupPlan.HOOK_IN_KIT) ? "#!/usr/bin/env python3\n# a hook of the tests\n".getBytes(StandardCharsets.US_ASCII) : b);
            }
            pack(dir);
        }

        /** Writes the files under dir/kit-src and packs them into dir/kit.tar. */
        void pack(File dir) throws IOException {
            File src = new File(dir, "kit-src");
            HostedSetupCore.deleteTree(src);
            Map<String, Object> entries = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                File f = new File(src, e.getKey());
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), e.getValue());
                entries.put(e.getKey(), f);
            }
            tar = new File(dir, "kit.tar");
            tarSize = TarIo.write(tar, entries);
            tarSha = sha256(Files.readAllBytes(tar.toPath()));
        }

        /** The kit's files written out as a folder (what HostedKit.run leaves in setup/kit). */
        File unpacked(File into) throws IOException {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                File f = new File(into, e.getKey());
                f.getParentFile().mkdirs();
                Files.write(f.toPath(), e.getValue());
            }
            return into;
        }
    }

    /** The kernel kit's paths in the real one (setup/hosted27.json kernelKit.files), in its order. */
    static final String[] KERNEL_KIT_PATHS = {
            "bin/oneios-tool", "kernel/xnu.macho", "oneios/external/XnuPrelink/fileset_match.py", "oneios/external/XnuPrelink/fileset_shape.py",
            "oneios/external/XnuPrelink/fixtures/fileset-23F84-symbols.json", "oneios/external/XnuPrelink/fixtures/fileset-24A446-symbols.json",
            "oneios/external/XnuPrelink/kc_image.py", "oneios/kernel/prelink/lead/reviewed-lead-24A446-v54.json",
            "oneios/kernel/prelink/pairs-24A446.json", "oneios/kernel/prelink/reviewed-24A446-v54.json", "oneios/kernel/prelink/stubs-24A446.json",
            "oneios/kernel/prelink/user/reviewed-user-24A446-v54.json",
            "oneios/kernel/unixnu/profiles/os/ios-27.0.1-24A446/profile.toml"};

    /** What the kernel job gives back for a synthetic kit: a kernel-shaped file, its hash list and the audit's line, with their files. */
    static final class KernelMade {
        final File kernel, hashes, summary;
        final byte[] kernelBytes, hashesBytes, summaryBytes;

        KernelMade(File dir, int size) throws IOException {
            dir.mkdirs();
            kernel = kernel(new File(dir, "kernel.kc"), size, "24A446");
            hashes = new File(dir, "kernel.kc.hashes");
            HostedHashList.write(kernel, hashes, HostedSetupPlan.CHUNK, d -> { }, () -> false);
            summary = new File(dir, "kernel.kc.binds.summary");
            Files.write(summary.toPath(), "\"unpaired\":9,\"paired\":2711,\"stub\":93,\"absent\":1".getBytes(StandardCharsets.US_ASCII));
            kernelBytes = Files.readAllBytes(kernel.toPath());
            hashesBytes = Files.readAllBytes(hashes.toPath());
            summaryBytes = Files.readAllBytes(summary.toPath());
        }
    }

    /** @tree's kernelKit block replaced by @kit's pins and @made's result pins (the kernelcache's member is the real plan's). */
    static void useKernelKit(Map<String, Object> tree, Kit kit, String url, KernelMade made) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("url", url);
        k.put("size", (double) kit.tarSize);
        k.put("sha256", kit.tarSha);
        List<Object> files = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : kit.files.entrySet()) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("path", e.getKey());
            f.put("size", (double) e.getValue().length);
            f.put("sha256", sha256(e.getValue()));
            files.add(f);
        }
        k.put("files", files);
        Map<String, Object> kc = new LinkedHashMap<>();
        kc.put("member", "kernelcache.release.v54");
        kc.put("decodedSha256", "349c4692a6a85df0d396681f28d2d48dc04b95c6d60df0f94d84501e3d0c57e3");
        k.put("kernelcache", kc);
        Map<String, Object> result = new LinkedHashMap<>();
        for (Object[] r : new Object[][] {{"kernel", made.kernelBytes}, {"hashes", made.hashesBytes}, {"summary", made.summaryBytes}}) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("size", (double) ((byte[]) r[1]).length);
            f.put("sha256", sha256((byte[]) r[1]));
            result.put((String) r[0], f);
        }
        k.put("result", result);
        tree.put("kernelKit", k);
    }

    /** The real pins as a mutable tree. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> tree() throws IOException {
        return (Map<String, Object>) MiniJson.parse(new String(Files.readAllBytes(PINS.toPath()), StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> block(Map<String, Object> d, String key) {
        return (Map<String, Object>) d.get(key);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> file(Map<String, Object> d, String path) {
        for (Object o : (List<Object>) d.get("files")) {
            if (path.equals(((Map<String, Object>) o).get("path"))) {
                return (Map<String, Object>) o;
            }
        }
        throw new IllegalArgumentException(path);
    }

    /** @tree's kit block replaced by @kit's pins (the hook's too, so that the plan still agrees with itself). */
    static void useKit(Map<String, Object> tree, Kit kit, String url) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("url", url);
        k.put("size", (double) kit.tarSize);
        k.put("sha256", kit.tarSha);
        List<Object> files = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : kit.files.entrySet()) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("path", e.getKey());
            f.put("size", (double) e.getValue().length);
            f.put("sha256", sha256(e.getValue()));
            files.add(f);
        }
        k.put("files", files);
        tree.put("kit", k);
        byte[] hook = kit.files.get(HostedSetupPlan.HOOK_IN_KIT);
        if (hook != null) {
            block(block(tree, "manifest"), "tweaks").put("hook_sha256", sha256(hook));
        }
    }

    static HostedSetupPlan plan(Map<String, Object> tree) throws IOException {
        return HostedSetupPlan.parse(HostedManifest.dumps(tree));
    }

    /** The real plan with @kit as its kit. */
    static HostedSetupPlan plan(Kit kit) throws IOException {
        Map<String, Object> t = tree();
        useKit(t, kit, "https://example.invalid/hosted27-kit-24A446.tar");
        return plan(t);
    }

    /**
     * The real plan with small images (so that a test can make the set's files), the kit @kit, and the seed's constants as they
     * are: the images get @osSize and @systemosSize bytes and the app image 1 MiB; every list size follows.
     */
    @SuppressWarnings("unchecked")
    static HostedSetupPlan tinyPlan(Kit kit, long osSize, long systemosSize) throws IOException {
        Map<String, Object> t = tree();
        useKit(t, kit, "https://example.invalid/hosted27-kit-24A446.tar");
        long[] sizes = {osSize, systemosSize, 1 << 20};
        String[] images = {"os.img", "systemos.img", "app.img"};
        for (int i = 0; i < 3; i++) {
            Map<String, Object> f = file(t, images[i]);
            f.put("size", (double) sizes[i]);
            ((Map<String, Object>) f.get("hashes")).put("size", (double) HostedHashList.listSize(sizes[i], HostedSetupPlan.CHUNK));
        }
        for (Object m : (List<Object>) block(t, "source").get("members")) {
            if ("app".equals(((Map<String, Object>) m).get("role"))) {
                ((Map<String, Object>) m).put("bytes", (double) (1 << 20));
            }
        }
        return plan(t);
    }

    /** A file shaped like the kernel collection of 24A446: the Mach-O header (64-bit ARM, MH_FILESET), noise, the build string. */
    static File kernel(File to, int size, String build) throws IOException {
        byte[] b = new byte[size];
        new Random(24).nextBytes(b);
        ByteBuffer h = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(0, 0xfeedfacf);
        h.putInt(4, 0x0100000c);
        h.putInt(8, 0x80000002);
        h.putInt(12, 0xc);
        byte[] s = ("xnu-12377.1.9~1/RELEASE_ARM64E " + build + " ").getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(s, 0, b, 100, s.length);
        to.getParentFile().mkdirs();
        Files.write(to.toPath(), b);
        return to;
    }
}

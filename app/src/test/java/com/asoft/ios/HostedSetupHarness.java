package com.asoft.ios;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The hosted setup's K1 steps (HostedSetupCore: fetch, decrypt, hashes, verify) run for real on a PC JVM against Apple's
 * CDN, into a folder of your choice, and every file they made compared with the SHA-256 the manifest of a set made on the
 * PC (OneiOS's own build) lists. Not a unit test (it fetches 11.4 GB and needs about 30 GB of room): run it by hand,
 *
 *   java -Xmx1g -cp CLASSES:TESTCLASSES:android.jar:junit.jar com.asoft.ios.HostedSetupHarness DIR [steps]
 *
 * DIR holds root/ (files/hosted27's layout), phone/STEP.done (the markers a resume reads), harness.log and result.txt.
 * [steps] is a comma list of plan, fetch, decrypt, hashes, verify, compare, kit, manifest (default: fetch, decrypt, hashes,
 * verify, compare). "plan" reads only Apple's zip directory (about 1 MB) and compares the 13 members' sizes and CRC-32 with
 * the pins. A file DIR/STOP stops the run at its next piece of work (as Pause does in the app); running it again goes on.
 *
 * K2's two steps that a PC can run: "kit" runs the kit step (HostedKit) from the tar HOSTED_KIT names (a local path; with none
 * it asks the plan's url, which answers 404 until the kit is published) into DIR/root/setup/kit and compares the plan's kit
 * pins with HOSTED_KIT_JSON (default kit.json beside the tar). "manifest" rebuilds the manifest from the pins and the pieces of
 * a set made before and compares the bytes: (1) from the pieces of the PC set's manifest (HOSTED_REFERENCE) with that file,
 * byte for byte, with the awake-on seed of the PC original; (2) from the files measured in HOSTED_IMAGE (default
 * D:\asoft-android\tmp-hosted-image: data.seed, kernel.kc and its list, overlay/) with that folder's manifest.json, and that
 * rebuilt manifest against (1), where the only difference should be data.seed's sha256 (the phone's seed has the awake keys
 * patched out). Neither needs the network.
 *
 * K3's two steps (the kernel job, HostedKernelJob): "kernelkit" runs the kernel kit step (HostedKit with the kernel Spec) from the tar
 * HOSTED_KERNEL_KIT names (default D:\asoft-android\tmp-hosted-kernel\kit\hosted27-kernel-kit-24A446.tar) into
 * DIR/root/setup/kernelkit and compares the plan's kernelKit pins with the kit.json beside the tar; "kernelout" puts what the helper VM
 * handed back (HOSTED_KERNEL_OUT, default D:\asoft-android\tmp-hosted-kernel\out: kernel.kc, kernel.kc.hashes, kernel.kc.binds.summary, sums.txt)
 * in a kwork/ folder, runs the job's own output check (HostedKernelJob.verifyOut, the plan's pins) and takes the kernel in
 * (HostedKernelImport.take) with the job's list as the reference; "kernelintar" writes the job's in.tar exactly as the app does
 * (HostedKernelJob.inFiles and TarIo.write, over the kernel kit folder that "kernelkit" left in DIR/root and the kernelcache IM4P of
 * HOSTED_KERNEL_IM4P) to HOSTED_KERNEL_INTAR, for a PC run of the job in the real helper VM (run-vm-kernel.sh with IN_TAR). None needs the network.
 *
 * Environment: HOSTED_PLAN (default setup/hosted27.json, found from the working directory or app/), HOSTED_REFERENCE (default
 * the PC set's manifest of this machine), HOSTED_KIT, HOSTED_KIT_JSON, HOSTED_IMAGE, HOSTED_KERNEL_KIT, HOSTED_KERNEL_OUT, HOSTED_KERNEL_IM4P, HOSTED_KERNEL_INTAR.
 */
public final class HostedSetupHarness {
    private HostedSetupHarness() {}

    private static PrintStream log;

    private static void say(String s) {
        String line = String.format(Locale.ROOT, "%tT %s", System.currentTimeMillis(), s);
        System.out.println(line);
        log.println(line);
        log.flush();
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0] : "harness-run");
        dir.mkdirs();
        log = new PrintStream(new FileOutputStream(new File(dir, "harness.log"), true), true, "UTF-8");
        List<String> steps = new ArrayList<>();
        for (String s : (args.length > 1 ? args[1] : "fetch,decrypt,hashes,verify,compare").split(",")) {
            steps.add(s.trim());
        }
        File planFile = new File(System.getenv().getOrDefault("HOSTED_PLAN", findPlan()));
        File reference = new File(System.getenv().getOrDefault("HOSTED_REFERENCE", "D:\\asoft-android\\tmp-rootless\\stage\\manifest.json"));
        HostedSetupPlan plan = HostedSetupPlan.load(planFile);
        say("plan " + planFile + ": " + plan.members.size() + " members, " + plan.files.size() + " files, " + plan.downloadBytes() + " bytes to fetch");
        File root = new File(dir, "root");
        root.mkdirs();
        File marks = new File(dir, "phone");
        marks.mkdirs();
        File stop = new File(dir, "STOP");
        BooleanSupplier cancelled = stop::exists;
        IpswFetch[] current = new IpswFetch[1];
        Unpack.KeySource keys = Unpack.keySource(new File(root, "setup/keys"),
                "https://raw.githubusercontent.com/blacktop/ipsw/v3.1.739/pkg/aea/data/fcs-keys.gz",
                "5632BD384FCF07F107066DC1360804343EAA3510DE0F408ED0A1888D480F30EA", HostedSetupHarness::say);
        PhoneSetup.Progress p = new PhoneSetup.Progress() {
            String lastStep = "";
            int lastPct = -100;
            long lastFetch, lastBytes;

            @Override
            public void step(String step, int pct, String text) {
                if (!step.equals(lastStep) || pct >= lastPct + 5) {
                    lastStep = step;
                    lastPct = pct;
                    say("[" + step + (pct >= 0 ? " " + pct + "%" : "") + "] " + text);
                }
            }

            @Override
            public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
                long now = System.currentTimeMillis();
                if (now - lastFetch < 10_000) {
                    return;
                }
                long done = 0, total = 0;
                for (IpswFetch.Item it : items) {
                    done += it.done.get();
                    total += it.total;
                }
                long got = f.received.get();
                double mbps = lastFetch == 0 ? 0 : (got - lastBytes) / 1e6 / ((now - lastFetch) / 1e3);
                lastFetch = now;
                lastBytes = got;
                say(String.format(Locale.ROOT, "[fetch] %.2f of %.2f GB, %.1f MB/s, %d connections", done / 1e9, total / 1e9, mbps, f.active.get()));
            }

            @Override
            public void log(String line) {
                say("  " + line);
            }
        };
        HostedSetupCore.Env env = new HostedSetupCore.Env(root, plan, p, cancelled, current, keys, null,
                step -> new File(marks, step + ".done").delete(), plan.url);
        env.kitUrl = System.getenv("HOSTED_KIT");
        int failed = 0;
        for (String s : steps) {
            try {
                long t0 = System.currentTimeMillis();
                switch (s) {
                    case "plan": checkZipDirectory(plan); break;
                    case "compare": failed = compare(plan, root, reference, dir); break;
                    case "kernelkit": failed += kernelKit(plan, env, dir); break;
                    case "kernelintar": failed += kernelInTar(plan, env); break;
                    case "kernelout": failed += kernelOut(plan, new File(System.getenv().getOrDefault("HOSTED_KERNEL_OUT",
                            "D:\\asoft-android\\tmp-hosted-kernel\\out")), dir); break;
                    case "kernelcheck": failed += kernelCheck(plan, new File(System.getenv().getOrDefault("HOSTED_IMAGE",
                            "D:\\asoft-android\\tmp-hosted-image")), dir); break;
                    case "manifest": failed += manifest(plan, reference, new File(System.getenv().getOrDefault("HOSTED_IMAGE",
                            "D:\\asoft-android\\tmp-hosted-image")), dir); break;
                    case "fetch": case "decrypt": case "hashes": case "verify": case "kit":
                        if (new File(marks, s + ".done").isFile()) {
                            say("== " + s + ": done before");
                            continue;
                        }
                        say("== " + s);
                        runStep(env, s);
                        new File(marks, s + ".done").createNewFile();
                        say(String.format(Locale.ROOT, "== %s done in %d s, %.1f GB free on %s", s, (System.currentTimeMillis() - t0) / 1000,
                                dir.getUsableSpace() / 1e9, dir.toPath().getRoot()));
                        break;
                    default:
                        throw new IOException("no step " + s);
                }
            } catch (HostedSetupCore.Refetch r) {
                say("!! " + s + " asked to fetch again: " + r.getMessage() + " (run again)");
                System.exit(3);
            } catch (IOException e) {
                say("!! " + s + " failed: " + e.getMessage());
                e.printStackTrace(log);
                System.exit("stopped".equals(e.getMessage()) ? 2 : 1);
            }
        }
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void runStep(HostedSetupCore.Env env, String s) throws IOException {
        switch (s) {
            case "fetch": HostedSetupCore.fetch(env); break;
            case "decrypt": HostedSetupCore.decrypt(env); break;
            case "hashes": HostedSetupCore.hashes(env); break;
            case "kit": HostedKit.run(env); kitPins(env); break;
            default: HostedSetupCore.verify(env); break;
        }
    }

    /** The plan's kit pins against the kit.json that came with the tar (HOSTED_KIT_JSON, else beside HOSTED_KIT). */
    private static void kitPins(HostedSetupCore.Env env) throws IOException {
        String json = System.getenv("HOSTED_KIT_JSON");
        if (json == null && env.kitUrl != null) {
            json = new File(new File(env.kitUrl).getAbsoluteFile().getParentFile(), "kit.json").getPath();
        }
        if (json == null || !new File(json).isFile()) {
            say("no kit.json to compare the plan's kit pins with (set HOSTED_KIT_JSON)");
            return;
        }
        Object doc = MiniJson.parse(new String(Files.readAllBytes(new File(json).toPath()), StandardCharsets.UTF_8));
        if (!(doc instanceof Map)) {
            throw new IOException(json + " is not a kit.json");
        }
        Map<?, ?> m = (Map<?, ?>) doc;
        HostedSetupPlan.Kit kit = env.plan.needKit();
        int bad = 0;
        if ((long) MiniJson.num(m, "size", -1) != kit.size || !MiniJson.str(m, "sha256").equals(kit.sha256)) {
            say("FAIL the kit tar pins of the plan (" + kit.size + " bytes, " + kit.sha256 + ") are not those of " + json);
            bad++;
        }
        List<?> files = (List<?>) m.get("files");
        if (files == null || files.size() != kit.files.size()) {
            say("FAIL the plan lists " + kit.files.size() + " kit files, " + json + " " + (files == null ? 0 : files.size()));
            bad++;
        } else {
            for (Object o : files) {
                Map<?, ?> f = (Map<?, ?>) o;
                HostedSetupPlan.KitFile k = kit.file(MiniJson.str(f, "path"));
                if (k == null || k.size != (long) MiniJson.num(f, "size", -1) || !k.sha256.equals(MiniJson.str(f, "sha256"))) {
                    say("FAIL the pin of " + MiniJson.str(f, "path") + " in the plan is not that of " + json);
                    bad++;
                }
            }
        }
        if (bad > 0) {
            throw new IOException("the kit pins of the plan differ from " + json + " in " + bad + " places");
        }
        say("PASS the kit pins of the plan equal " + json + " (" + kit.files.size() + " files)");
    }

    /** The files under @dir (not the .ok/.pushed markers the PC's copy tool leaves), sorted by path. */
    private static void files(File dir, List<File> out) {
        File[] all = dir.listFiles();
        if (all == null) {
            return;
        }
        java.util.Arrays.sort(all);
        for (File f : all) {
            if (f.isDirectory()) {
                files(f, out);
            } else if (!f.getName().endsWith(".ok") && !f.getName().endsWith(".pushed") && !f.getName().endsWith(".part")) {
                out.add(f);
            }
        }
    }

    private static HostedManifest.FileFact measure(File image, File f) throws IOException {
        String rel = image.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/');
        say("  hashing " + rel + " (" + f.length() + " bytes)");
        return new HostedManifest.FileFact(rel, f.length(), Unpack.sha256(f));
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    /** The lines in which @a and @b differ, as "N: a | b". */
    private static List<String> diff(byte[] a, byte[] b) {
        String[] x = text(a).split("\n", -1), y = text(b).split("\n", -1);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String l = i < x.length ? x[i] : "(none)", r = i < y.length ? y[i] : "(none)";
            if (!l.equals(r)) {
                out.add((i + 1) + ": " + l.trim() + " | " + r.trim());
            }
        }
        return out;
    }

    /**
     * HostedManifest against the manifests of the set made on the PC (see the class comment): the number of comparisons that
     * did not hold.
     */
    private static int manifest(HostedSetupPlan plan, File reference, File image, File dir) throws IOException {
        int failed = 0;
        byte[] pc = Files.readAllBytes(reference.toPath());
        HostedManifest.Facts pieces = HostedManifestFacts.from(MiniJson.parse(text(pc)));
        byte[] again = HostedManifest.build(plan, pieces);
        boolean same = java.util.Arrays.equals(pc, again);
        say((same ? "PASS " : "FAIL ") + "the manifest rebuilt from the pieces of " + reference + " is " + (same ? "" : "not ") + "its bytes ("
                + again.length + " vs " + pc.length + ", SHA-256 " + HostedK2Fixture.sha256(again) + ")");
        if (!same) {
            failed++;
            for (String d : diff(pc, again)) {
                say("  differs at line " + d);
            }
        }
        if (!image.isDirectory()) {
            say("FAIL " + image + " is not a folder (HOSTED_IMAGE)");
            return failed + 1;
        }
        // the phone's set: the files measured, the reports of the job as the PC manifest has them (the folder holds no seed.json)
        List<File> overlay = new ArrayList<>();
        files(new File(image, "overlay"), overlay);
        List<HostedManifest.FileFact> overlayFacts = new ArrayList<>();
        for (File f : overlay) {
            overlayFacts.add(measure(image, f));
        }
        HostedManifest.Facts measured = new HostedManifest.Facts(measure(image, new File(image, "data.seed")), pieces.seedInfo,
                measure(image, new File(image, "kernel.kc")), measure(image, new File(image, "kernel.kc.hashes")), overlayFacts,
                pieces.hookInfo);
        byte[] built = HostedManifest.build(plan, measured);
        File phone = new File(image, "manifest.json");
        if (phone.isFile()) {
            byte[] have = Files.readAllBytes(phone.toPath());
            boolean ok = java.util.Arrays.equals(have, built);
            say((ok ? "PASS " : "FAIL ") + "the manifest rebuilt from the files in " + image + " is " + (ok ? "" : "not ") + phone + " ("
                    + built.length + " vs " + have.length + " bytes, SHA-256 " + HostedK2Fixture.sha256(built) + ")");
            if (!ok) {
                failed++;
                for (String d : diff(have, built)) {
                    say("  differs at line " + d);
                }
            }
        } else {
            say("no manifest.json in " + image + " to compare with");
        }
        List<String> d = diff(pc, built);
        boolean onlySeed = d.isEmpty() || d.size() == 1 && d.get(0).contains("\"sha256\"") && d.get(0).contains(measured.seed.sha256);
        say((onlySeed ? "PASS " : "FAIL ") + "rebuilt from " + image + " against the PC original: " + d.size() + " line(s) differ"
                + (d.size() == 1 ? ", " + d.get(0) : ""));
        if (!onlySeed) {
            failed++;
            for (String l : d) {
                say("  differs at line " + l);
            }
        }
        Files.write(new File(dir, "manifest-rebuilt.json").toPath(), built);
        return failed;
    }

    /**
     * The kernel import on the PC build's real kernel.kc: HostedKernelImport.take makes the copy and its hash list from the
     * file alone and compares it with the list the PC made; the copy's size and SHA-256 and the list's must equal the
     * reference set's. Returns the number of failed checks.
     */
    private static void copy(File from, File to) throws IOException {
        to.getParentFile().mkdirs();
        Files.copy(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** The kernel kit step over the tar (HOSTED_KERNEL_KIT), then the plan's kernelKit pins against the kit.json made with the tar. */
    @SuppressWarnings("unchecked")
    private static int kernelKit(HostedSetupPlan plan, HostedSetupCore.Env env, File dir) throws IOException {
        File tar = new File(System.getenv().getOrDefault("HOSTED_KERNEL_KIT", "D:\\asoft-android\\tmp-hosted-kernel\\kit\\hosted27-kernel-kit-24A446.tar"));
        File table = new File(tar.getParentFile(), "kit.json");
        env.kernelKitUrl = tar.getPath();
        HostedSetupCore.deleteTree(HostedKit.kernelDir(env.root));
        HostedKit.run(env, HostedKit.kernel(env, 100));
        int failed = 0;
        HostedSetupPlan.Kit kit = plan.needKernelKit().kit;
        String tarSha = Unpack.sha256(tar);
        boolean ok = tar.length() == kit.size && tarSha.equals(kit.sha256);
        failed += ok ? 0 : 1;
        say((ok ? "PASS " : "FAIL ") + "the tar: " + tar.length() + " bytes, " + tarSha + (ok ? "" : " (the plan pins " + kit.size + ", " + kit.sha256 + ")"));
        if (table.isFile()) {
            Map<String, Object> t = HostedSetupCore.readObject(table);
            Map<String, long[]> sizes = new java.util.LinkedHashMap<>();
            Map<String, String> shas = new java.util.LinkedHashMap<>();
            for (Object o : (List<Object>) t.get("files")) {
                Map<String, Object> f = (Map<String, Object>) o;
                sizes.put((String) f.get("path"), new long[] {((Number) f.get("bytes")).longValue()});
                shas.put((String) f.get("path"), (String) f.get("sha256"));
            }
            boolean same = sizes.size() == kit.files.size();
            for (HostedSetupPlan.KitFile k : kit.files) {
                long[] sz = sizes.get(k.path);
                same &= sz != null && sz[0] == k.size && k.sha256.equals(shas.get(k.path));
            }
            failed += same ? 0 : 1;
            say((same ? "PASS " : "FAIL ") + "the plan's " + kit.files.size() + " kernel kit files equal " + table.getName() + " (" + sizes.size() + " files)");
        } else {
            say("no " + table + ": the files are not compared with it");
        }
        say("PASS the kernel kit step left " + HostedKit.kernelDir(env.root) + " as the pins say");
        return failed;
    }

    /** The job's in.tar as the app writes it: the real prelude and script, the plan, the unpacked kernel kit, the kernelcache's IM4P. */
    private static int kernelInTar(HostedSetupPlan plan, HostedSetupCore.Env env) throws IOException {
        File im4p = new File(System.getenv().getOrDefault("HOSTED_KERNEL_IM4P", "D:\\asoft-android\\tmp-hosted-kernel\\in\\kernelcache.release.v54"));
        File to = new File(System.getenv().getOrDefault("HOSTED_KERNEL_INTAR", "D:\\asoft-android\\tmp-hosted-kernel\\in\\in.tar"));
        File base = new File(findPlan()).getParentFile();
        String prelude = new String(Files.readAllBytes(new File(base, "phone/prelude.sh").toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        String script = new String(Files.readAllBytes(new File(base, "phone/jobs/hosted27-kernel.sh").toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        Map<String, Object> files = HostedKernelJob.inFiles(prelude, script, plan, HostedKit.kernelDir(env.root), im4p);
        to.getParentFile().mkdirs();
        long n = TarIo.write(to, files);
        say("PASS " + to + ": " + files.size() + " members, " + n + " bytes; .job/disks is " + ((String) files.get(".job/disks")).length() + " bytes; "
                + "run.sh " + ((String) files.get("run.sh")).length() + " bytes");
        return 0;
    }

    /** What the helper VM handed back (HOSTED_KERNEL_OUT) through the job's own output check, the plan's pins and the taking in. */
    private static int kernelOut(HostedSetupPlan plan, File out, File dir) throws IOException {
        File answer = new File(dir, "kernel-answer"), kw = new File(answer, HostedKernelJob.KWORK), image = new File(dir, "kernel-answer-image");
        HostedSetupCore.deleteTree(answer);
        HostedSetupCore.deleteTree(image);
        for (String n : new String[] {HostedKernelJob.KERNEL, HostedKernelJob.HASHES, HostedKernelJob.SUMMARY, HostedKernelJob.SUMS}) {
            copy(new File(out, n), new File(kw, n));
        }
        int failed = 0;
        try {
            HostedKernelJob.verifyOut(answer, plan, pct -> {
            }, () -> false);
            say("PASS the job's output check (the files, sums.txt, the plan's pins for the kernel, its list and the audit line)");
        } catch (IOException e) {
            say("FAIL the job's output check: " + e.getMessage());
            failed++;
        }
        File to = new File(dir, "kernel-made");
        HostedSetupCore.deleteTree(to);
        HostedKernelJob.place(answer, to);
        HostedKernelJob.checkPins(plan, new File(to, "kernel.kc"), new File(to, "kernel.kc.hashes"), pct -> {
        }, () -> false);
        say("PASS checkPins on the placed files");
        HostedKernelImport.Taken t = HostedKernelImport.take(new File(to, "kernel.kc"), new File(to, "kernel.kc.hashes"), image, plan.chunk, plan.build, d -> {
        }, () -> false);
        failed += t.listChecked ? 0 : 1;
        say((t.listChecked ? "PASS" : "FAIL") + " taken in: " + t.size + " bytes, " + t.sha256 + ", the job's list equals the one made here (byte for byte)");
        HostedSetupPlan.KernelKit k = plan.needKernelKit();
        boolean pins = t.sha256.equals(k.kernel.sha256) && t.size == k.kernel.size && t.listSha256.equals(k.hashes.sha256);
        failed += pins ? 0 : 1;
        say((pins ? "PASS" : "FAIL") + " the taken kernel and list are the plan's result pins");
        return failed;
    }

    private static int kernelCheck(HostedSetupPlan plan, File image, File dir) throws IOException {
        File out = new File(dir, "kernel-import");
        File ref = new File(image, "kernel.kc.hashes");
        HostedKernelImport.Taken t = HostedKernelImport.take(new File(image, "kernel.kc"), ref, out, plan.chunk, plan.build, d -> {
        }, () -> false);
        int failed = 0;
        String[][] want = {{"kernel.kc", t.sha256}, {"kernel.kc.hashes", t.listSha256}};
        for (String[] w : want) {
            String ours = Unpack.sha256(new File(out, w[0])), theirs = Unpack.sha256(new File(image, w[0]));
            boolean ok = ours.equals(theirs) && ours.equals(w[1]);
            failed += ok ? 0 : 1;
            say((ok ? "PASS " : "FAIL ") + w[0] + ": " + new File(out, w[0]).length() + " bytes, " + ours + (ok ? "" : " (reference " + theirs + ")"));
        }
        say((t.listChecked ? "PASS" : "FAIL") + " the list made here equals the list that came with the kernel (byte for byte)");
        failed += t.listChecked ? 0 : 1;
        return failed;
    }

    private static String findPlan() {
        for (String p : new String[] {"setup/hosted27.json", "../setup/hosted27.json", "app/src/main/assets/setup/hosted27.json"}) {
            if (new File(p).isFile()) {
                return p;
            }
        }
        return "setup/hosted27.json";
    }

    /** Apple's zip directory against the pins: the 13 members' sizes and CRC-32 (about 1 MB of traffic). */
    private static void checkZipDirectory(HostedSetupPlan plan) throws IOException {
        IpswFetch f = new IpswFetch(plan.url, new IpswFetch.Listener() {
            @Override
            public void progress(IpswFetch.Item item) {
            }

            @Override
            public void log(String line) {
                say("  " + line);
            }
        });
        IpswFetch.Index ix = f.index();
        say("IPSW " + ix.size + " bytes (pinned " + plan.ipswBytes + "), " + ix.entries.size() + " entries");
        int bad = 0;
        for (HostedSetupPlan.Member m : plan.members) {
            IpswFetch.Entry e = ix.entries.get(m.name);
            String got = e == null ? "missing" : String.format(Locale.ROOT, "%d bytes, crc %08x, method %d, zip %d", e.usize, e.crc, e.method, e.csize);
            boolean ok = e != null && e.usize == m.bytes && String.format(Locale.ROOT, "%08x", e.crc).equals(m.crc32)
                    && e.method == m.method && (m.zipBytes == 0 || e.csize == m.zipBytes);
            say((ok ? "PASS " : "FAIL ") + m.name + ": " + got);
            bad += ok ? 0 : 1;
        }
        if (ix.size != plan.ipswBytes || bad > 0) {
            throw new IOException("the IPSW differs from the pins (" + bad + " members)");
        }
    }

    /** Every file the K1 steps made against the PC set's manifest (read here, not through the pins): size and SHA-256. */
    private static int compare(HostedSetupPlan plan, File root, File reference, File dir) throws IOException {
        Object doc = MiniJson.parse(new String(Files.readAllBytes(reference.toPath()), StandardCharsets.UTF_8));
        if (!(doc instanceof Map)) {
            throw new IOException(reference + " is not a manifest");
        }
        Object list = ((Map<?, ?>) doc).get("files");
        File image = HostedSetupCore.image(root);
        StringBuilder out = new StringBuilder();
        int failed = 0, checked = 0;
        List<String> paths = new ArrayList<>();
        for (HostedSetupPlan.FileSpec f : plan.files) {
            paths.add(f.path);
            if (f.hashes != null) {
                paths.add(f.hashes.path);
            }
        }
        for (String path : paths) {
            Map<?, ?> want = null;
            for (Object o : (List<?>) list) {
                if (o instanceof Map && path.equals(MiniJson.str((Map<?, ?>) o, "path"))) {
                    want = (Map<?, ?>) o;
                }
            }
            String line;
            if (want == null) {
                line = "FAIL " + path + ": not in the reference manifest";
                failed++;
            } else {
                File f = new File(image, path);
                if (!f.isFile()) {
                    line = "FAIL " + path + ": not made";
                    failed++;
                } else {
                    String sha = Unpack.sha256(f);
                    long size = f.length();
                    boolean ok = size == (long) MiniJson.num(want, "size", -1) && sha.equalsIgnoreCase(MiniJson.str(want, "sha256"));
                    line = (ok ? "PASS " : "FAIL ") + path + ": " + size + " bytes, " + sha
                            + (ok ? "" : " (reference " + (long) MiniJson.num(want, "size", -1) + " bytes, " + MiniJson.str(want, "sha256") + ")");
                    failed += ok ? 0 : 1;
                    checked++;
                }
            }
            say(line);
            out.append(line).append('\n');
        }
        out.append(String.format(Locale.ROOT, "%d files compared, %d failed%n", checked, failed));
        Files.write(new File(dir, "result.txt").toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        say(checked + " files compared with " + reference + ", " + failed + " failed");
        return failed;
    }
}

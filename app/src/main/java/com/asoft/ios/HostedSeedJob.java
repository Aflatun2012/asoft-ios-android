package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The seed step of the hosted setup: the Data seed (data.seed) and the overlay/ files of the image set, made in the helper
 * VM from the OS image (os.img, read-only) and the kit (HostedKit). What OneiOS's build.sh does between "the images are
 * ready" and "the manifest" runs there as one job, setup/phone/jobs/hosted27-seed.sh: copy /private/var out of an
 * apfs-fuse mount, run OneiOS's image-hook (roottweak) on the copy, give the copy our device name ("ASoftware iPhone":
 * configd's preferences.plist, the one file of the seed that is ours), pack the copy as a deterministic tar. This class
 * builds the job's in.tar (the script with its placeholders filled from the plan's seed block, the kit's files), runs it
 * the way PhoneSetup26.runJob runs the iOS 26 jobs (native engine first, once more under TCG for a failure that may be the
 * engine's), unpacks what it hands back, checks that against the job's own sums.txt and places it in image/.
 *
 * The pure parts (placeholders, the in.tar's files, the check of the output, the placement) are static and tested without
 * Android (HostedSeedJobTest); only run() needs the app. What the job hands back, in seedwork/: data.seed, seed.json (the
 * seed's report: format, root, entries, added, changed), hook-info.json (the hook's own, which becomes tweaks.info of the
 * manifest), sums.txt (sha256sum of data.seed and every overlay file) and overlay/ (a folder).
 */
final class HostedSeedJob {
    private HostedSeedJob() {}

    static final String STEP = "hosted27:seed";
    static final String JOB = "hosted27-seed";
    /** The folder the job works and answers in (a scratch folder on its own disk: the copy and the seed are too big for RAM). */
    static final String SEEDWORK = "seedwork";
    /** The script's exit codes that no second run can change: its input is not what the pins say (3) or the job is not set up right (2). */
    static final int EXIT_NOT_SET_UP = 2, EXIT_INPUT = 3;
    /** The scratch disk (the copy 1.2 GB + the seed 1.3 GB + the binaries) and the answer disk (the seed 1.3 GB, a tar). */
    static final long SCRATCH_BYTES = 8L << 30, OUT_BYTES = 2L << 30;

    /** setup/seed/: seed.json and hook-info.json, kept for the manifest step. */
    static File keep(File root) {
        return new File(root, "setup/seed");
    }

    private static File jobDir(File root) {
        return new File(root, "setup/seedjob");
    }

    /** The file beside the job's reports that keeps the recipe the seed was made by (setup/seed/recipe). */
    static final String RECIPE = "recipe";

    /**
     * What the seed job is made of, as one SHA-256: its script with the placeholders filled from the plan, the kit's files
     * (kit.sums) and the OS image it reads (the pin of os.img). The same recipe gives the same job, so a set whose seed was
     * made by this recipe is this build's, whatever came out of the helper VM (HostedCurrency); a build that changes the
     * script, a constant, the kit or the image has another one. The prelude is not in it: every job of the app starts with
     * it, and a change made there for another system must not make every iOS 27 seed look old.
     */
    static String recipe(String script, HostedSetupPlan plan) throws IOException {
        HostedSetupPlan.Kit kit = plan.needKit();
        String text = "asoft hosted27 seed recipe 1\n" + fill(script, vars(plan)) + "\n-- kit\n" + kitSums(kit) + "-- os\n"
                + plan.file("os.img").sha256 + "\n";
        try {
            return HostedHashList.hex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** The recipe the set's seed was made by, as the job that made it recorded it in @keep; null when there is no record. */
    static String madeRecipe(File keep) {
        File f = new File(keep, RECIPE);
        try {
            if (!f.isFile() || f.length() > 200) {
                return null;
            }
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim();
            return s.matches("[0-9a-f]{64}") ? s : null;
        } catch (IOException e) {
            return null;
        }
    }

    // -- the pure parts -------------------------------------------------------------------------------------

    /** The job script's placeholders ({BUILD} ...) and what the plan fills them with. */
    static Map<String, String> vars(HostedSetupPlan plan) throws IOException {
        HostedSetupPlan.Seed seed = plan.needSeed();
        Map<String, String> v = new LinkedHashMap<>();
        v.put("BUILD", plan.build);
        v.put("EPOCH", String.valueOf(seed.epoch));
        v.put("SCALE", String.valueOf(seed.scale));
        v.put("ROOTTWEAK_ARGS", seed.roottweakArgs);
        v.put("ENTRIES", String.valueOf(seed.entries));
        v.put("COMMIT", plan.needManifest().commit);
        return v;
    }

    /** @text with every {KEY} of @v replaced (a plain replace, as PhoneSetup26.fill does). */
    static String fill(String text, Map<String, String> v) {
        for (Map.Entry<String, String> e : v.entrySet()) {
            text = text.replace("{" + e.getKey() + "}", e.getValue());
        }
        return text;
    }

    /** sha256sum's lines for the kit's files (path relative to the kit folder), which the job checks when the file is there. */
    static String kitSums(HostedSetupPlan.Kit kit) {
        StringBuilder b = new StringBuilder();
        for (HostedSetupPlan.KitFile f : kit.files) {
            b.append(f.sha256).append("  ").append(f.path).append('\n');
        }
        return b.toString();
    }

    /** What the job writes out for the host to read, as .job/out lists it. */
    static final String[] OUT = {SEEDWORK + "/data.seed", SEEDWORK + "/seed.json", SEEDWORK + "/hook-info.json", SEEDWORK + "/sums.txt",
            SEEDWORK + "/overlay"};

    /**
     * The files of the job's in.tar, in the order they are written (TarIo.write, ustar: names of at most 100 bytes): the
     * job's control files, run.sh (the prelude, then the script with its placeholders filled), kit.sums and the kit's
     * files under kit/. None of the iOS 26 setup's steps or scripts: the job needs none of them.
     */
    static Map<String, Object> inFiles(String prelude, String script, HostedSetupPlan plan, File kitDir) throws IOException {
        HostedSetupPlan.Kit kit = plan.needKit();
        Map<String, String> v = vars(plan);
        Map<String, Object> files = new LinkedHashMap<>();
        files.put(".job/run", "run.sh\n");
        files.put(".job/disks", "d0 os.img\n");
        StringBuilder out = new StringBuilder();
        for (String o : OUT) {
            out.append(o).append('\n');
        }
        files.put(".job/out", out.toString());
        files.put(".job/scratch", SEEDWORK + "\n");
        files.put("run.sh", "export ASOFT_S=scripts\n" + prelude + "\n" + fill(script, v));
        files.put("kit.sums", kitSums(kit));
        for (HostedSetupPlan.KitFile f : kit.files) {
            files.put("kit/" + f.path, new File(kitDir, f.path));
        }
        return files;
    }

    /** Whether a failure of the job is worth the one retry under TCG: not when the script says its input is wrong or it is not set up right. */
    static boolean retryable(int rc) {
        return rc != EXIT_NOT_SET_UP && rc != EXIT_INPUT;
    }

    /**
     * What to tell the user about a failed job: the script's own line ("hosted27-fail STAGE: WHY") when it printed one,
     * else @fallback (Helper.Result.failure). An input that is not what the pins say (exit 3) is said as that.
     */
    static String failureText(int rc, String failLine, String fallback) {
        if (failLine == null || failLine.isEmpty()) {
            return "the helper VM's seed job failed: " + fallback;
        }
        String why = failLine.startsWith("hosted27-fail ") ? failLine.substring("hosted27-fail ".length()) : failLine;
        if (kitDamaged(why)) {
            return KIT_DAMAGED + " (" + why + ")";
        }
        if (rc == EXIT_INPUT) {
            return "iOS 27's files are not what this build expects (" + why + ")";
        }
        return "the helper VM's seed job failed (" + why + ")";
    }

    /**
     * What the job says when a kit file is not what kit.sums lists: the kit was pinned and checked on the phone before the job was
     * given it, so this is a file damaged on the way into the helper VM, not Apple's files being other than expected (exit 3 would read so).
     */
    static final String KIT_DAMAGED = "a helper file was damaged on its way into the helper VM; tap Resume to try again";

    /** Whether the script's failure text @why is the kit.sums check. */
    static boolean kitDamaged(String why) {
        return why != null && why.contains("kit.sums");
    }

    private static final Pattern SUM_LINE = Pattern.compile("^([0-9a-f]{64}) [ *](.+)$");

    private static String sha256(File f, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        MessageDigest d;
        try {
            d = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        byte[] buf = new byte[1 << 20];
        long done = 0, total = Math.max(1, f.length());
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled.getAsBoolean()) {
                    throw new IOException("stopped");
                }
                d.update(buf, 0, n);
                done += n;
                progress.accept((int) (100 * done / total));
            }
        }
        return HostedHashList.hex(d.digest());
    }

    private static void files(File base, File dir, List<String> out) {
        File[] all = dir.listFiles();
        if (all == null) {
            return;
        }
        Arrays.sort(all);
        for (File f : all) {
            if (f.isDirectory()) {
                files(base, f, out);
            } else {
                out.add(base.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/'));
            }
        }
    }

    private static IOException wrong(String why) {
        return new IOException("the seed job's answer is not what it should be: " + why);
    }

    /** One of the job's JSON reports as a map; a file that is not one is the job's answer being wrong. */
    private static Map<String, Object> report(File f) throws IOException {
        try {
            return HostedSetupCore.readObject(f);
        } catch (IOException e) {
            throw wrong(e.getMessage());
        }
    }

    /**
     * Checks what the job handed back (@dir holds the unpacked out tar, so @dir/seedwork): the files are there, seed.json
     * and hook-info.json say what the plan expects, and every file named in sums.txt has that SHA-256 in what was unpacked,
     * overlay/ having no file that sums.txt does not name. @progress gets 0-100 while data.seed is hashed. Throws an
     * IOException that names the first thing wrong; returns what was checked (for compareWithReference).
     */
    static Answer verifyOut(File dir, HostedSetupPlan plan, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        HostedSetupPlan.Seed seed = plan.needSeed();
        File sw = new File(dir, SEEDWORK);
        if (!sw.isDirectory()) {
            throw wrong("it handed back no " + SEEDWORK + " folder");
        }
        File data = new File(sw, "data.seed");
        for (String n : new String[] {"data.seed", "seed.json", "hook-info.json", "sums.txt"}) {
            if (!new File(sw, n).isFile()) {
                throw wrong(n + " is missing");
            }
        }
        // a tar is whole 512-byte blocks and ends with two empty ones
        if (data.length() < 10240 || data.length() % 512 != 0) {
            throw wrong("data.seed is " + data.length() + " bytes, not a tar");
        }
        Map<String, Object> info = report(new File(sw, "seed.json"));
        if (!"tar".equals(info.get("format")) || !"/private/var".equals(info.get("root"))) {
            throw wrong("seed.json does not say a tar of /private/var");
        }
        double[] n = new double[3];
        String[] keys = {"entries", "added", "changed"};
        for (int i = 0; i < 3; i++) {
            Object o = info.get(keys[i]);
            n[i] = o instanceof Number ? ((Number) o).doubleValue() : -1;
            if (n[i] < 0 || n[i] != Math.rint(n[i])) {
                throw wrong("seed.json has no whole number \"" + keys[i] + "\"");
            }
        }
        // what the copy had (ENTRIES) is in the seed unless the hook took some away, and the hook added some
        if (n[0] < seed.entries - 100 || n[1] <= 0 || n[0] < n[1]) {
            throw wrong("seed.json says " + (long) n[0] + " entries, " + (long) n[1] + " added; the copy of /private/var has " + seed.entries);
        }
        Map<String, Object> hook = report(new File(sw, "hook-info.json"));
        if (!plan.build.equals(hook.get("build"))) {
            throw wrong("hook-info.json is for build " + hook.get("build") + ", not " + plan.build);
        }

        // sums.txt against what was unpacked
        Map<String, String> sums = new LinkedHashMap<>();
        for (String line : new String(Files.readAllBytes(new File(sw, "sums.txt").toPath()), StandardCharsets.UTF_8).split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            Matcher m = SUM_LINE.matcher(line);
            if (!m.matches() || !HostedImage.safePath(m.group(2)) || sums.put(m.group(2), m.group(1)) != null) {
                throw wrong("a line of sums.txt is not \"sha256  path\" with a plain path, or names a path twice: " + line);
            }
        }
        List<String> overlay = new ArrayList<>();
        files(sw, new File(sw, "overlay"), overlay);
        Set<String> named = new HashSet<>(sums.keySet());
        if (!named.remove("data.seed")) {
            throw wrong("sums.txt does not name data.seed");
        }
        for (String o : overlay) {
            if (!named.remove(o)) {
                throw wrong(o + " came back but sums.txt does not name it");
            }
        }
        if (!named.isEmpty()) {
            throw wrong("sums.txt names " + named.iterator().next() + ", which did not come back");
        }
        for (String need : new String[] {"overlay/userland/owner-trust.json", "overlay/userland/xnuhost.conf"}) {
            if (!overlay.contains(need)) {
                throw wrong("the hook left no " + need + " (xnuhost reads it)");
            }
        }
        for (Map.Entry<String, String> e : sums.entrySet()) {
            File f = new File(sw, e.getKey());
            String got = sha256(f, e.getKey().equals("data.seed") ? progress : p -> { }, cancelled);
            if (!got.equals(e.getValue())) {
                throw wrong(e.getKey() + " has SHA-256 " + got.substring(0, 16) + "... where the job's sums.txt has " + e.getValue().substring(0, 16)
                        + "... (it was damaged on the way out of the helper VM)");
            }
        }
        List<HostedManifest.FileFact> facts = new ArrayList<>();
        for (String o : overlay) {
            facts.add(new HostedManifest.FileFact(o, new File(sw, o).length(), sums.get(o)));
        }
        return new Answer(sums.get("data.seed"), data.length(), facts);
    }

    /** What verifyOut checked: the seed's SHA-256 and size, and every overlay file (path "overlay/userland/..."), as hashed here. */
    static final class Answer {
        final String seedSha256;
        final long seedBytes;
        final List<HostedManifest.FileFact> overlay;

        Answer(String seedSha256, long seedBytes, List<HostedManifest.FileFact> overlay) {
            this.seedSha256 = seedSha256;
            this.seedBytes = seedBytes;
            this.overlay = overlay;
        }
    }

    /**
     * One line that says whether this phone's result is the one the PC build gave for the same arguments (the plan's
     * seed.expect, reproduced byte for byte on a PC): "matches the PC build's reference (--no-awake)", or "differs from the
     * PC build's reference (--no-awake): ..." naming what differs (the seed's size or SHA-256, each overlay file that is
     * missing, extra, of another size or another SHA-256), or "no reference for these arguments". Only a note: a difference
     * that nobody explained yet is for the log, never a reason to stop the setup.
     */
    static String compareWithReference(HostedSetupPlan plan, String seedSha256, long seedBytes, List<HostedManifest.FileFact> overlay) {
        HostedSetupPlan.Seed seed = plan.seed;
        String args = seed == null ? "" : seed.roottweakArgs;
        String label = args.isEmpty() ? "awake on" : args;
        HostedSetupPlan.Expect x = seed == null ? null : seed.expectFor(args);
        if (x == null) {
            return "no reference for these arguments (" + label + ")";
        }
        List<String> diff = new ArrayList<>();
        if (seedBytes != x.seedBytes) {
            diff.add("data.seed is " + seedBytes + " bytes, the reference " + x.seedBytes);
        }
        if (!x.seedSha256.equalsIgnoreCase(seedSha256)) {
            diff.add("data.seed has SHA-256 " + shortHash(seedSha256) + ", the reference " + shortHash(x.seedSha256));
        }
        Map<String, HostedManifest.FileFact> have = new LinkedHashMap<>();
        for (HostedManifest.FileFact f : overlay) {
            have.put(f.path, f);
        }
        for (HostedSetupPlan.KitFile want : x.overlay) {
            HostedManifest.FileFact f = have.remove(want.path);
            if (f == null) {
                diff.add(want.path + " is missing");
            } else if (f.size != want.size) {
                diff.add(want.path + " is " + f.size + " bytes, the reference " + want.size);
            } else if (!want.sha256.equalsIgnoreCase(f.sha256)) {
                diff.add(want.path + " has SHA-256 " + shortHash(f.sha256) + ", the reference " + shortHash(want.sha256));
            }
        }
        for (String extra : have.keySet()) {
            diff.add(extra + " is not in the reference");
        }
        if (diff.isEmpty()) {
            return "matches the PC build's reference (" + label + ")";
        }
        StringBuilder b = new StringBuilder("differs from the PC build's reference (" + label + "): ");
        for (int i = 0; i < Math.min(diff.size(), 6); i++) {
            b.append(i == 0 ? "" : "; ").append(diff.get(i));
        }
        if (diff.size() > 6) {
            b.append("; and ").append(diff.size() - 6).append(" more");
        }
        return b.toString();
    }

    private static String shortHash(String sha) {
        return sha == null || sha.length() < 16 ? String.valueOf(sha) : sha.substring(0, 16) + "...";
    }

    /**
     * Puts a checked answer in its place: overlay/ replaces image/overlay, data.seed becomes image/data.seed (a rename: the
     * out folder is on the same file system), seed.json and hook-info.json go to @keep for the manifest step. The reports go
     * first and the seed last, so that a stop in between leaves a set the manifest step will not accept. @recipe (the job's,
     * recipe(); null: none is kept, and one an earlier seed left goes) is written beside the reports before the seed lands,
     * so that the record never names a seed it is not of.
     */
    static void place(File dir, File image, File keep, String recipe) throws IOException {
        File sw = new File(dir, SEEDWORK);
        keep.mkdirs();
        new File(keep, RECIPE).delete();
        for (String n : new String[] {"seed.json", "hook-info.json"}) {
            Files.move(new File(sw, n).toPath(), new File(keep, n).toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        if (recipe != null) {
            Files.write(new File(keep, RECIPE).toPath(), (recipe + "\n").getBytes(StandardCharsets.US_ASCII));
        }
        image.mkdirs();
        File overlay = new File(image, "overlay");
        HostedSetupCore.deleteTree(overlay);
        Files.move(new File(sw, "overlay").toPath(), overlay.toPath());
        Files.move(new File(sw, "data.seed").toPath(), new File(image, "data.seed").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** The same with no recipe to keep. */
    static void place(File dir, File image, File keep) throws IOException {
        place(dir, image, keep, null);
    }

    // -- the job --------------------------------------------------------------------------------------------

    private static String asset(Context c, String name) throws IOException {
        try (InputStream s = c.getAssets().open(name)) {
            return new String(Io.readAll(s), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IOException("this build has no " + name + " (pull-setup.sh): " + e.getMessage());
        }
    }

    private static void qemuImg(Context c, String... args) throws IOException {
        String[] r = Emu.qemuImg(c, args);
        if (!"0".equals(r[0])) {
            throw new IOException("qemu-img " + args[0] + ": " + r[1].trim());
        }
    }

    /**
     * Runs the seed job and puts its answer in image/ (data.seed, overlay/) and setup/seed/. @cpus is the helper VM's. A
     * kit or an OS image that is not there (or not whole) any more clears the step before it and asks for a new run
     * (HostedSetupCore.Refetch). Everything the job and its unpack take is deleted again when the step ends, whatever
     * way it ends.
     */
    static void run(Context c, HostedSetupCore.Env e, int cpus) throws IOException {
        run(c, e, cpus, HostedSetupCore.image(e.root), keep(e.root));
    }

    /**
     * As above, with the answer placed in @toImage (data.seed, overlay/) and @toKeep (the reports and the recipe) instead of the
     * set and setup/seed: an update of a finished set makes its seed beside the set and puts it in place later, in one go
     * (HostedUpdate). The OS image and the kit are read from where they always are.
     */
    static void run(Context c, HostedSetupCore.Env e, int cpus, File toImage, File toKeep) throws IOException {
        HostedSetupPlan plan = e.plan;
        plan.needSeed();
        HostedSetupPlan.Kit kit = plan.needKit();
        File image = HostedSetupCore.image(e.root);
        File os = new File(image, "os.img");
        HostedSetupPlan.FileSpec osPin = plan.file("os.img");
        if (!os.isFile() || os.length() != osPin.size) {
            for (String m : new String[] {HostedSetupCore.FETCH_MARK, HostedSetupCore.DECRYPT_MARK, HostedSetupCore.HASHES_MARK,
                    HostedSetupCore.VERIFY_MARK}) {
                e.clearDone.accept(m);
            }
            throw new HostedSetupCore.Refetch("os.img is not there at its size any more: the earlier steps are run again");
        }
        if (os.length() % 512 != 0) {
            throw new IOException("os.img is " + os.length() + " bytes, not a multiple of 512: the helper VM cannot read it as a disk");
        }
        File kitDir = HostedKit.dir(e.root);
        e.progress.step(STEP, 0, "Checking the helper files");
        String why = HostedKit.problem(kitDir, kit, e.cancelled);
        if (why != null) {
            e.clearDone.accept("kit");
            throw new HostedSetupCore.Refetch("the iOS 27 helper files are not whole any more (" + why + "): they are made again");
        }

        File jd = jobDir(e.root);
        Helper.endLeftover(c, jd);
        HostedSetupCore.deleteTree(jd);
        jd.mkdirs();
        File inTar = new File(jd, "in.tar"), outRaw = new File(jd, "out.raw"), scratch = new File(jd, "scratch.qcow2");
        File unpacked = new File(jd, "out");
        try {
            String script = asset(c, "setup/phone/jobs/" + JOB + ".sh");
            String recipe = recipe(script, plan);
            TarIo.write(inTar, inFiles(asset(c, "setup/phone/prelude.sh"), script, plan, kitDir));
            try (RandomAccessFile r = new RandomAccessFile(outRaw, "rw")) {
                r.setLength(OUT_BYTES);
            }
            qemuImg(c, "create", "-q", "-f", "qcow2", scratch.getPath(), String.valueOf(SCRATCH_BYTES));
            List<Helper.Disk> all = new ArrayList<>();
            all.add(new Helper.Disk("in", inTar, "raw", true));
            all.add(new Helper.Disk("out", outRaw, "raw", false));
            all.add(new Helper.Disk("scratch", scratch, "qcow2", false));
            all.add(new Helper.Disk("d0", os, "raw", true));
            String[] fail = {null};
            Helper.Listener l = new Helper.Listener() {
                @Override
                public void progress(int pct, String text) {
                    e.progress.step(STEP, pct, text);
                }

                @Override
                public void line(String text) {
                    e.progress.log(text);
                    if (text.startsWith("hosted27")) {
                        // the script's own lines (versions, timings, what failed): the app's log keeps them for later questions
                        AppLog.note(c, "setup-hosted: seed job: " + text);
                        if (text.startsWith("hosted27-fail")) {
                            fail[0] = text;
                        }
                    }
                }
            };
            int ram = Helper.ramMiB(c, Helper.FLOOR_WORK_IN_RAM);
            Helper.Result r = Helper.run(c, "run", all, cpus, jd, l, e.cancelled, true, ram);
            if (Helper.worthRetry(r, Helper.FLOOR_WORK_IN_RAM) && retryable(r.rc) && !e.cancelled.getAsBoolean()) {
                // the native engine for Linux is young: once more under TCG (after Android's memory killer with less RAM)
                int again = Helper.retryRam(r, Helper.FLOOR_WORK_IN_RAM);
                AppLog.note(c, "setup-hosted: seed job failed (" + r.failure() + ", " + r.how() + "); again under TCG with " + again + " MiB");
                fail[0] = null;
                scratch.delete();
                qemuImg(c, "create", "-q", "-f", "qcow2", scratch.getPath(), String.valueOf(SCRATCH_BYTES));
                r = Helper.run(c, "run", all, cpus, jd, l, e.cancelled, false, again);
            }
            if (r.rc != 0) {
                throw new IOException(failureText(r.rc, fail[0], r.failure()));
            }
            if (r.outBytes <= 0) {
                throw new IOException("the helper VM's seed job handed nothing back");
            }
            AppLog.note(c, "setup-hosted: seed job rc 0 in " + r.seconds + " s" + (r.nat ? " (native)" : " (TCG)") + ", " + r.outBytes + " bytes out");
            // the disks have done their work: their room is needed for the unpack
            scratch.delete();
            inTar.delete();
            e.progress.step(STEP, 88, "Unpacking the seed");
            TarIo.read(outRaw, r.outBytes, unpacked);
            outRaw.delete();
            e.progress.step(STEP, 90, "Checking the seed");
            Answer answer = verifyOut(unpacked, plan, p -> e.progress.step(STEP, 90 + p / 10, "Checking the seed"), e.cancelled);
            // whether this phone's seed is the PC build's: a note for the log, never a stop (an unexplained difference is for later)
            String same = compareWithReference(plan, answer.seedSha256, answer.seedBytes, answer.overlay);
            e.progress.log(same);
            AppLog.note(c, "setup-hosted: seed " + same + "; recipe " + recipe.substring(0, 12));
            place(unpacked, toImage, toKeep, recipe);
            e.progress.step(STEP, 100, "The seed is made");
        } finally {
            // (on a failure too: the first runs of a new job are read from it)
            keepConsole(c, e, jd);
            HostedSetupCore.deleteTree(jd);
        }
    }

    /** The job's console (what its script printed) stays in setup/phone/logs for later questions, as the iOS 26 jobs' does. */
    private static void keepConsole(Context c, HostedSetupCore.Env e, File jd) {
        File logs = new File(e.root, "setup/phone/logs");
        logs.mkdirs();
        File serial = new File(jd, "serial.txt");
        if (serial.isFile() && !serial.renameTo(new File(logs, JOB + ".txt"))) {
            AppLog.note(c, "setup-hosted: could not keep " + serial);
        }
    }
}

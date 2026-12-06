package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The kernel step's own work on the phone: the kernel collection (kernel.kc) and its chunk hash list, made in the helper VM
 * from Apple's kernelcache (the IPSW member the fetch step brought, still an IM4P) and the kernel kit (HostedKit, the plan's
 * "kernelKit"). What OneiOS's kernel/prelink/build.sh does with the hosted kernel and Apple's kexts runs there as one job,
 * setup/phone/jobs/hosted27-kernel.sh, with the prelink tool built for the VM (Rust, static aarch64): decode the IM4P, pair
 * Apple's kernel with the hosted one, write the collection, audit every kext import, hash it in 1 MiB chunks.
 *
 * Why this can be done here and the kernel of OneiOS's own build cannot: that kernel links Apple's corecrypto (a source
 * licence that forbids passing it on). The kit's kernel links a stand-in instead (a symbol and a 32-byte field); the
 * collection carries Apple's own com.apple.kec.corecrypto, which the kernel starts as the only crypto provider. The kit is
 * still never an asset of an APK: that was decided while OneiOS's hosted machine layer in xnu.macho had no licence file (it is MIT
 * since 2026-11-29), and the kit stays a download. The kit comes from import/ or the pinned download (HostedKit).
 *
 * The pure parts (placeholders, the in.tar's files, the check of what the VM hands back, the pins) are static and tested
 * without Android (HostedKernelJobTest); only run() needs the app. The job hands back, in kwork/: kernel.kc, kernel.kc.hashes,
 * kernel.kc.binds.summary (the audit's counts) and sums.txt (sha256sum of the three). The pins say what those bytes are.
 */
final class HostedKernelJob {
    private HostedKernelJob() {}

    static final String STEP = HostedSetupCore.KERNEL;
    static final String JOB = "hosted27-kernel";
    /** The folder the job works and answers in (a scratch folder on its own disk: the decoded kernelcache and the collection are too big for RAM). */
    static final String KWORK = "kwork";
    /** Where the kernelcache's IM4P is in the job's in.tar (the script reads this name whatever the IPSW calls the member). */
    static final String INPUT = "inputs/kernelcache.im4p";
    static final String KERNEL = "kernel.kc", HASHES = "kernel.kc.hashes", SUMMARY = "kernel.kc.binds.summary", SUMS = "sums.txt";
    /** The script's exit codes that no second run can change (see HostedSeedJob). */
    static final int EXIT_NOT_SET_UP = HostedSeedJob.EXIT_NOT_SET_UP, EXIT_INPUT = HostedSeedJob.EXIT_INPUT;
    /** The scratch disk (the decoded kernelcache 78 MB, the maps and the collection 94 MB: well under 1 GB, sparse) and the answer disk (a tar of 94 MB). */
    static final long SCRATCH_BYTES = 2L << 30, OUT_BYTES = 512L << 20;

    /** setup/kerneljob: the in.tar, the disks and what the VM handed back, for the length of the step. */
    static File jobDir(File root) {
        return new File(root, "setup/kerneljob");
    }

    /** setup/kernelmade: the checked collection and its list, waiting to be taken into image/. */
    static File made(File root) {
        return new File(root, "setup/kernelmade");
    }

    // -- the step's progress windows (percent of the kernel step, in order, none overlapping): the kit 0-25 (HostedKit.kernel), the job 25-85,
    // -- unpacking its answer 86, checking it 87-89 (verifyOut), against the pins 90-94, taking it in 95-99, done 100

    static int pctJob(int p) {
        return 25 + p * 60 / 100;
    }

    static final int PCT_UNPACK = 86;

    static int pctVerify(int p) {
        return 87 + p * 2 / 100;
    }

    static int pctCheck(int p) {
        return 90 + p * 4 / 100;
    }

    static int pctTake(long done, long size) {
        return 95 + (int) Math.min(4, 5 * done / Math.max(1, size));
    }

    // -- the pure parts -------------------------------------------------------------------------------------

    /** The job script's placeholders ({BUILD} ...) and what the plan fills them with. */
    static Map<String, String> vars(HostedSetupPlan plan) throws IOException {
        HostedSetupPlan.KernelKit kk = plan.needKernelKit();
        Map<String, String> v = new LinkedHashMap<>();
        v.put("BUILD", plan.build);
        v.put("KERNELCACHE_SHA256", kk.decodedSha256);
        return v;
    }

    /** What the job writes out for the host to read, as .job/out lists it. */
    static final String[] OUT = {KWORK + "/" + KERNEL, KWORK + "/" + HASHES, KWORK + "/" + SUMMARY, KWORK + "/" + SUMS};

    /**
     * The files of the job's in.tar, in the order they are written (TarIo.write, ustar: names of at most 100 bytes): the
     * job's control files (no disks of its own: the inputs are in the tar), run.sh (the prelude, then the script with its
     * placeholders filled), kit.sums, the kit's files under kit/ and the kernelcache's IM4P as inputs/kernelcache.im4p.
     */
    static Map<String, Object> inFiles(String prelude, String script, HostedSetupPlan plan, File kitDir, File kernelcache)
            throws IOException {
        HostedSetupPlan.Kit kit = plan.needKernelKit().kit;
        Map<String, String> v = vars(plan);
        Map<String, Object> files = new LinkedHashMap<>();
        files.put(".job/run", "run.sh\n");
        files.put(".job/disks", "");
        StringBuilder out = new StringBuilder();
        for (String o : OUT) {
            out.append(o).append('\n');
        }
        files.put(".job/out", out.toString());
        files.put(".job/scratch", KWORK + "\n");
        files.put("run.sh", "export ASOFT_S=scripts\n" + prelude + "\n" + HostedSeedJob.fill(script, v));
        files.put("kit.sums", HostedSeedJob.kitSums(kit));
        for (HostedSetupPlan.KitFile f : kit.files) {
            files.put("kit/" + f.path, new File(kitDir, f.path));
        }
        files.put(INPUT, kernelcache);
        return files;
    }

    /** Whether a failure of the job is worth the one retry under TCG: not when the script says its input is wrong or it is not set up right. */
    static boolean retryable(int rc) {
        return HostedSeedJob.retryable(rc);
    }

    /**
     * What to tell the user about a failed job: the script's own line ("hosted27-fail STAGE: WHY") when it printed one, else
     * @fallback (Helper.Result.failure). An input that is not what the pins say (exit 3) is said as that.
     */
    static String failureText(int rc, String failLine, String fallback) {
        if (failLine == null || failLine.isEmpty()) {
            return "the helper VM's kernel job failed: " + fallback;
        }
        String why = failLine.startsWith("hosted27-fail ") ? failLine.substring("hosted27-fail ".length()) : failLine;
        if (HostedSeedJob.kitDamaged(why)) {
            return HostedSeedJob.KIT_DAMAGED + " (" + why + ")";
        }
        if (rc == EXIT_INPUT) {
            return "iOS 27's files are not what this build expects (" + why + ")";
        }
        return "the helper VM's kernel job failed (" + why + ")";
    }

    private static final Pattern SUM_LINE = Pattern.compile("^([0-9a-f]{64}) [ *](.+)$");

    private static IOException wrong(String why) {
        return new IOException("the kernel job's answer is not what it should be: " + why);
    }

    /** sums.txt's lines as path -> SHA-256; a line that is not "sha256  plain-path", or a path twice, is the answer being wrong. */
    static Map<String, String> parseSums(String text) throws IOException {
        Map<String, String> sums = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            Matcher m = SUM_LINE.matcher(line);
            if (!m.matches() || !HostedImage.safePath(m.group(2)) || sums.put(m.group(2), m.group(1)) != null) {
                throw wrong("a line of sums.txt is not \"sha256  path\" with a plain path, or names a path twice: " + line);
            }
        }
        return sums;
    }

    /** One file against its pin (size, SHA-256): null when it is that file, else the words. */
    private static String pinProblem(File f, HostedSetupPlan.KitFile pin, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        if (!f.isFile()) {
            return pin.path + " is missing";
        }
        if (f.length() != pin.size) {
            return pin.path + " is " + f.length() + " bytes, this build expects " + pin.size;
        }
        String got = sha(f, progress, cancelled);
        if (!got.equals(pin.sha256)) {
            return pin.path + " has SHA-256 " + got.substring(0, 16) + "..., this build expects " + pin.sha256.substring(0, 16) + "...";
        }
        return null;
    }

    private static String sha(File f, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        java.security.MessageDigest d;
        try {
            d = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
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

    /**
     * The collection and its list against the pins of the plan (the bytes this build was made for, reproduced on a PC). A file that
     * is not those bytes is not taken: another kernelcache, another kit or a damaged transfer would all show here.
     */
    static void checkPins(HostedSetupPlan plan, File kernel, File hashes, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        HostedSetupPlan.KernelKit kk = plan.needKernelKit();
        String why = pinProblem(kernel, kk.kernel, progress, cancelled);
        if (why == null) {
            why = pinProblem(hashes, kk.hashes, p -> { }, cancelled);
        }
        if (why != null) {
            throw new IOException("the kernel made on this phone is not the one this build expects: " + why);
        }
    }

    /**
     * Checks what the job handed back (@dir holds the unpacked out tar, so @dir/kwork): the four files are there, sums.txt names
     * exactly the three and each has that SHA-256 in what was unpacked (the answer was not damaged on its way out), and the
     * collection, its list and the audit's counts are the pinned bytes. @progress gets 0-100 while the collection is hashed. Throws
     * an IOException that names the first thing wrong.
     */
    static void verifyOut(File dir, HostedSetupPlan plan, IntConsumer progress, BooleanSupplier cancelled) throws IOException {
        HostedSetupPlan.KernelKit kk = plan.needKernelKit();
        File kw = new File(dir, KWORK);
        if (!kw.isDirectory()) {
            throw wrong("it handed back no " + KWORK + " folder");
        }
        for (String n : new String[] {KERNEL, HASHES, SUMMARY, SUMS}) {
            if (!new File(kw, n).isFile()) {
                throw wrong(n + " is missing");
            }
        }
        Map<String, String> sums = parseSums(new String(Files.readAllBytes(new File(kw, SUMS).toPath()), StandardCharsets.UTF_8));
        List<String> named = new ArrayList<>(sums.keySet());
        if (named.size() != 3 || !named.contains(KERNEL) || !named.contains(HASHES) || !named.contains(SUMMARY)) {
            throw wrong("sums.txt names " + named + ", not the three files the job writes");
        }
        // the answer as it came out of the VM
        for (Map.Entry<String, String> e : sums.entrySet()) {
            String got = sha(new File(kw, e.getKey()), e.getKey().equals(KERNEL) ? progress : p -> { }, cancelled);
            if (!got.equals(e.getValue())) {
                throw wrong(e.getKey() + " has SHA-256 " + got.substring(0, 16) + "... where the job's sums.txt has " + e.getValue().substring(0, 16)
                        + "... (it was damaged on the way out of the helper VM)");
            }
        }
        // and the bytes this build was made for: the sums have just said they are what the VM made, so the file's pin is a size check
        // and a comparison of the sums' own hashes
        String sumPin = pinProblem(new File(kw, SUMMARY), kk.summary, p -> { }, cancelled);
        if (sumPin != null) {
            throw new IOException("the kernel job's audit is not the one this build expects: " + sumPin);
        }
        String why = sumProblem(sums.get(KERNEL), new File(kw, KERNEL).length(), kk.kernel);
        if (why == null) {
            why = sumProblem(sums.get(HASHES), new File(kw, HASHES).length(), kk.hashes);
        }
        if (why != null) {
            throw new IOException("the kernel made on this phone is not the one this build expects: " + why);
        }
    }

    private static String sumProblem(String sha, long size, HostedSetupPlan.KitFile pin) {
        if (size != pin.size) {
            return pin.path + " is " + size + " bytes, this build expects " + pin.size;
        }
        if (!sha.equals(pin.sha256)) {
            return pin.path + " has SHA-256 " + sha.substring(0, 16) + "..., this build expects " + pin.sha256.substring(0, 16) + "...";
        }
        return null;
    }

    /** Puts the checked collection and its list in @to (a rename: the out folder is on the same file system), where the step takes them from. */
    static void place(File dir, File to) throws IOException {
        File kw = new File(dir, KWORK);
        to.mkdirs();
        Files.move(new File(kw, HASHES).toPath(), new File(to, HASHES).toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.move(new File(kw, KERNEL).toPath(), new File(to, KERNEL).toPath(), StandardCopyOption.REPLACE_EXISTING);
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

    /** The kernelcache's IM4P as the fetch step left it (inputs/<member>), or null when it is not there at its size. */
    static File kernelcache(File root, HostedSetupPlan plan) {
        HostedSetupPlan.Member m = plan.memberByRole("kernelcache");
        if (m == null) {
            return null;
        }
        File f = new File(HostedSetupCore.inputs(root), m.leaf());
        return f.isFile() && f.length() == m.bytes ? f : null;
    }

    /**
     * Runs the kernel job over the unpacked kernel kit in @kitDir and puts the checked kernel.kc and kernel.kc.hashes in @to.
     * @cpus is the helper VM's. A kernelcache that is not there (or not whole) any more clears the fetch before it and asks for a
     * new run (HostedSetupCore.Refetch). Everything the job and its unpack take is deleted again when the step ends, whatever way it ends.
     */
    static void run(Context c, HostedSetupCore.Env e, int cpus, File kitDir, File to) throws IOException {
        HostedSetupPlan plan = e.plan;
        plan.needKernelKit();
        File im4p = kernelcache(e.root, plan);
        if (im4p == null) {
            for (String m : new String[] {HostedSetupCore.FETCH_MARK, HostedSetupCore.DECRYPT_MARK, HostedSetupCore.HASHES_MARK,
                    HostedSetupCore.VERIFY_MARK}) {
                e.clearDone.accept(m);
            }
            throw new HostedSetupCore.Refetch("Apple's kernelcache is not there at its size any more: the earlier steps are run again");
        }
        File jd = jobDir(e.root);
        Helper.endLeftover(c, jd);
        HostedSetupCore.deleteTree(jd);
        jd.mkdirs();
        File inTar = new File(jd, "in.tar"), outRaw = new File(jd, "out.raw"), scratch = new File(jd, "scratch.qcow2");
        File unpacked = new File(jd, "out");
        try {
            TarIo.write(inTar, inFiles(asset(c, "setup/phone/prelude.sh"), asset(c, "setup/phone/jobs/" + JOB + ".sh"), plan, kitDir, im4p));
            try (RandomAccessFile r = new RandomAccessFile(outRaw, "rw")) {
                r.setLength(OUT_BYTES);
            }
            qemuImg(c, "create", "-q", "-f", "qcow2", scratch.getPath(), String.valueOf(SCRATCH_BYTES));
            List<Helper.Disk> all = new ArrayList<>();
            all.add(new Helper.Disk("in", inTar, "raw", true));
            all.add(new Helper.Disk("out", outRaw, "raw", false));
            all.add(new Helper.Disk("scratch", scratch, "qcow2", false));
            String[] fail = {null};
            Helper.Listener l = new Helper.Listener() {
                @Override
                public void progress(int pct, String text) {
                    // the job's own 0-100 is the middle of the kernel step (the kit came before it, the taking-in comes after)
                    e.progress.step(STEP, pctJob(pct), text);
                }

                @Override
                public void line(String text) {
                    e.progress.log(text);
                    if (text.startsWith("hosted27")) {
                        AppLog.note(c, "setup-hosted: kernel job: " + text);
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
                AppLog.note(c, "setup-hosted: kernel job failed (" + r.failure() + ", " + r.how() + "); again under TCG with " + again + " MiB");
                fail[0] = null;
                scratch.delete();
                qemuImg(c, "create", "-q", "-f", "qcow2", scratch.getPath(), String.valueOf(SCRATCH_BYTES));
                r = Helper.run(c, "run", all, cpus, jd, l, e.cancelled, false, again);
            }
            if (r.rc != 0) {
                throw new IOException(failureText(r.rc, fail[0], r.failure()));
            }
            if (r.outBytes <= 0) {
                throw new IOException("the helper VM's kernel job handed nothing back");
            }
            AppLog.note(c, "setup-hosted: kernel job rc 0 in " + r.seconds + " s" + (r.nat ? " (native)" : " (TCG)") + ", " + r.outBytes + " bytes out");
            scratch.delete();
            inTar.delete();
            e.progress.step(STEP, PCT_UNPACK, "Unpacking the kernel");
            TarIo.read(outRaw, r.outBytes, unpacked);
            outRaw.delete();
            e.progress.step(STEP, pctVerify(0), "Checking the kernel");
            verifyOut(unpacked, plan, p -> e.progress.step(STEP, pctVerify(p), "Checking the kernel"), e.cancelled);
            place(unpacked, to);
        } finally {
            // (on a failure too: the first runs of a new job are read from it)
            keepConsole(c, e, jd);
            HostedSetupCore.deleteTree(jd);
        }
    }

    /** The job's console (what its script printed) stays in setup/phone/logs for later questions, as the seed job's does. */
    private static void keepConsole(Context c, HostedSetupCore.Env e, File jd) {
        File logs = new File(e.root, "setup/phone/logs");
        logs.mkdirs();
        File serial = new File(jd, "serial.txt");
        if (serial.isFile() && !serial.renameTo(new File(logs, JOB + ".txt"))) {
            AppLog.note(c, "setup-hosted: could not keep " + serial);
        }
    }
}

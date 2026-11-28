package com.asoft.ios;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/**
 * iOS 27 for the hosted XNU mode (HostedService), made on this phone from Apple's servers: the image set
 * (HostedImage) in files/hosted27/image. The same pattern as PhoneSetup26: a table of steps, one marker file per
 * finished step (files/hosted27/setup/phone/STEP.done) so a run that stopped goes on at its step, and the work itself
 * in a class with no Android in it (HostedSetupCore) that a PC JVM can run too. What it fetches and pins is
 * assets/setup/hosted27.json (HostedSetupPlan).
 *
 *   fetch    the 13 members of Apple's iPhone18,2 27.0.1 IPSW (IpswFetch), their SHA-384 checked, the trust files, the
 *            AppOS image and the kernel inputs put in place
 *   decrypt  the two AEA images (OS, SystemOS) decrypted into os.img and systemos.img (Unpack), freeing the
 *            encrypted bytes as it goes
 *   hashes   the chunk hash lists of the three images (HostedHashList), their whole-file SHA-256 checked
 *   verify   every file made so far against the pins
 *   kit      OneiOS's text files and signed iOS binaries, as one tar from a release of this app's repository (HostedKit)
 *   seed     the Data seed and the overlay, made in the helper VM from os.img and the kit (HostedSeedJob)
 *   kernel   the kernel collection: a kernel built on a PC and brought in import/ (it wins), else made here from Apple's
 *            kernelcache and the kernel kit in the helper VM (HostedKernelJob), else the setup says what would bring one
 *            (HostedSetupCore.kernel)
 *   manifest manifest.json written from the pins and everything made, then the whole set checked (HostedManifest)
 *
 * The step table is what the screens, SetupService, the space check and the records read; nothing else lists steps.
 *
 * A finished set is not finished for good: a later build of the app may pin another kernel kit or another seed job. updateState
 * says whether the set on the phone is the one this build would make (HostedCurrency) and update() makes what is not, beside
 * the set, and puts it in place in one go (HostedUpdate), with no step marker touched: the set stays finished throughout, so a
 * Cancel or a failure of an update leaves it as it was. startRefusal is what both starts ask before iOS 27 runs.
 */
final class PhoneSetupHosted {
    private PhoneSetupHosted() {}

    /** The step ids' group, as in "hosted27:fetch" (PhoneSetup26's "ios26:fetch"). */
    static final String GROUP = "hosted27";

    /** The steps, in order, and what the screen calls them. */
    static final String[][] STEPS = {
            {"fetch", "iOS 27.0.1 from Apple, about 11.4 GB"},
            {"decrypt", "Decrypt the OS and SystemOS images"},
            {"hashes", "Chunk hashes of the three images"},
            {"verify", "Check every file against Apple's pins"},
            {"kit", "OneiOS's helper files, about 37 MB"},
            {"seed", "Make iOS's Data seed (helper VM)"},
            {"kernel", "Make iOS's kernel collection (helper VM)"},
            {"manifest", "Write the manifest and check the whole set"},
    };

    static File root(Context c) {
        return HostedRun.root(c);
    }

    static File work(Context c) {
        return new File(root(c), "setup");
    }

    private static File mark(File work, String step) {
        return new File(work, "phone/" + step + ".done");
    }

    static boolean done(Context c, String step) {
        return mark(work(c), step).isFile();
    }

    private static void setDone(Context c, String step) throws IOException {
        File m = mark(work(c), step);
        m.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(m)) {
            o.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static void clearDone(Context c, String step) {
        mark(work(c), step).delete();
    }

    /** Every step is done: the image set is made. */
    static boolean installed(Context c) {
        return allDone(c) && HostedImage.dir(root(c)).isDirectory();
    }

    /** The first step that is not done (its id, "kernel"), or null when all are: what Resume would run next. */
    static String next(Context c) {
        for (String[] s : STEPS) {
            if (!done(c, s[0])) {
                return s[0];
            }
        }
        return null;
    }

    private static boolean allDone(Context c) {
        for (String[] s : STEPS) {
            if (!done(c, s[0])) {
                return false;
            }
        }
        return true;
    }

    /** A setup was begun here (its work folder or a marker is there) and has not finished: Set up offers Resume. */
    static boolean started(Context c) {
        return work(c).isDirectory() && !allDone(c);
    }

    /**
     * What a Cancel deletes: the work folder (the kit, the seed job, the markers), the kernel inputs and the files of the
     * set that these steps make (the plan's list, the seed, the overlay and the manifest, with the decrypt's .progress and
     * .part beside them). Not the whole image folder, and not the kernel: a kernel.kc the user brought or a set that was
     * copied in by hand sits there too, and the next Set up takes the kernel as it is. Not import/ either, which is the
     * user's own.
     */
    static List<File> own(Context c) {
        List<File> out = new ArrayList<>();
        out.add(work(c));
        out.add(HostedSetupCore.inputs(root(c)));
        File image = HostedRun.image(root(c));
        for (String n : new String[] {"data.seed", HostedImage.MANIFEST}) {
            for (String suffix : new String[] {"", ".progress", ".part"}) {
                out.add(new File(image, n + suffix));
            }
        }
        out.add(new File(image, "overlay"));
        // what a kernel taken in half way leaves (the kernel itself stays)
        out.add(new File(image, HostedKernelImport.KERNEL + ".part"));
        out.add(new File(image, HostedKernelImport.HASHES + ".part"));
        try {
            for (HostedSetupPlan.FileSpec f : plan(c).files) {
                for (String suffix : new String[] {"", ".progress", ".part"}) {
                    out.add(new File(image, f.path + suffix));
                    if (f.hashes != null) {
                        out.add(new File(image, f.hashes.path + suffix));
                    }
                }
            }
        } catch (IOException e) {
            AppLog.note(c, "setup-hosted: cancel leaves the image's own files as they are (" + e.getMessage() + ")");
        }
        return out;
    }

    /** Cancel: what the setup fetched and made so far goes, the work folder with it. A finished set stays. */
    static void cancel(Context c) {
        if (installed(c)) {
            return;
        }
        for (File f : own(c)) {
            Installer.deleteTree(f);
        }
    }

    /**
     * Remove: the whole set goes, the kernel with it, and the kernel files that were brought in but not taken yet (the user
     * confirmed it). The guest's Data store of earlier runs (run/) stays, and so does the record of the seed it was started
     * from (HostedStoreSeed): only the same seed takes the store again, and a set made after this one may have another, which
     * the next start asks about before iOS 27 erases the store.
     */
    static void remove(Context c) {
        Installer.deleteTree(work(c));
        Installer.deleteTree(HostedSetupCore.inputs(root(c)));
        Installer.deleteTree(HostedRun.image(root(c)));
        Installer.deleteTree(HostedKernelImport.importDir(root(c)));
        HostedSetupCore.ownKernelFile(root(c)).delete();
        updateUnfinished = null;
        waived = null;
    }

    // -- a finished set and this build's pins -------------------------------------------------------------------

    /**
     * What the home panel and the two starts read about a finished set: whether it is the one this build would make
     * (HostedCurrency) and what an update would do about it (HostedUpdate.decide).
     */
    static final class UpdateState {
        /** Null for a set the setup did not finish here (none, a half-made one, one copied in by hand): not compared, not updated. */
        final HostedUpdate.Action action;
        /** This build's plan, for the words (null when it cannot be read). */
        final HostedSetupPlan plan;
        /** Why the last try of an update did not finish, in this run of the app; null when none failed or was cancelled. */
        final String unfinished;
        /** The user chose to start without the update that @action names. */
        final boolean waived;

        UpdateState(HostedUpdate.Action action, HostedSetupPlan plan, String unfinished, boolean waived) {
            this.action = action;
            this.plan = plan;
            this.unfinished = unfinished;
            this.waived = waived;
        }

        /** An update is to run before a start. */
        boolean needed() {
            return action != null && action.needed();
        }
    }

    /** Why the last update did not finish (a failure's words, or HostedUpdate.CANCELLED); kept for this run of the app only. */
    static volatile String updateUnfinished;
    /** The finding (HostedUpdate.Action.key) the user chose to start without updating, or null; this run of the app only. */
    private static volatile String waived;

    /** The plan and the seed job's recipe do not change while the app runs: read once. */
    private static volatile HostedSetupPlan planOnce;
    private static volatile String recipeOnce;

    private static HostedSetupPlan planOnce(Context c) {
        HostedSetupPlan p = planOnce;
        if (p == null) {
            try {
                p = plan(c);
                planOnce = p;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
        return p;
    }

    /** The recipe of this build's seed job (HostedSeedJob.recipe), or null when the build's script or plan cannot be read. */
    private static String recipeNow(Context c, HostedSetupPlan plan) {
        String r = recipeOnce;
        if (r == null && plan != null) {
            try (InputStream s = c.getAssets().open("setup/phone/jobs/" + HostedSeedJob.JOB + ".sh")) {
                r = HostedSeedJob.recipe(new String(Io.readAll(s), StandardCharsets.UTF_8).replace("\r\n", "\n"), plan);
                recipeOnce = r;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
        return r;
    }

    /**
     * Finishes what a kill left of an update (HostedUpdate.settle), before the set is read. Not while a setup or an update
     * runs: that one settles for itself. Reads and renames a few files: not on the UI thread.
     */
    static void settle(Context c) {
        if (SetupService.busy()) {
            return;
        }
        try {
            String did = HostedUpdate.settle(root(c));
            if (did != null) {
                AppLog.note(c, "setup-hosted: " + did);
            }
        } catch (IOException | RuntimeException e) {
            AppLog.note(c, "setup-hosted: an interrupted update could not be finished: " + e);
        }
    }

    /**
     * The set against this build, and what an update would do. Settles first. It reads the set's manifest (10 KB) and two
     * one-line records: not on the UI thread.
     */
    static UpdateState updateState(Context c) {
        settle(c);
        HostedSetupPlan plan = planOnce(c);
        if (!installed(c)) {
            return new UpdateState(null, plan, null, false);
        }
        File root = root(c);
        HostedCurrency.Result found = HostedCurrency.check(HostedCurrency.read(HostedRun.image(root)), plan,
                HostedSetupCore.ownKernel(root), HostedSeedJob.madeRecipe(HostedSeedJob.keep(root)), recipeNow(c, plan));
        HostedUpdate.Action a = HostedUpdate.decide(found, plan, HostedData.exists(HostedRun.data(root)));
        String w = waived;
        return new UpdateState(a, plan, a.needed() ? updateUnfinished : null, w != null && w.equals(a.key()));
    }

    /**
     * Why iOS 27 must not start from the set as it is, for both starts (HostedService, RootedJob); null when it may. A set
     * that needs its update does not start until it ran, unless the user chose to (waive), which the menu offers once a try
     * did not finish.
     */
    static String startRefusal(Context c) {
        UpdateState u = updateState(c);
        String no = HostedUpdate.startRefusal(u.action, u.waived);
        // the app's log says at every start what the set is, so that a report shows which kernel and seed ran
        AppLog.note(c, "hosted: the set against this version: " + (u.action == null ? "not compared (not made by Set up here)"
                : u.action.found.line() + (u.action.seedHeld ? "; the seed is held (a Data store is there)" : ""))
                + (no != null ? "; the start waits for the update" : u.needed() ? "; started without the update, by the user's choice" : ""));
        if (no != null) {
            return no;
        }
        // the Data store against the set's seed: the guest's kernel erases a store that was started from another one, so a start
        // that would is the user's to decide (HostedSeedAsk asks on the screens; an adb-driven start and a stale screen meet this)
        HostedStoreSeed.Finding f = HostedStoreSeed.check(root(c));
        AppLog.note(c, "hosted: the Data store against the set's seed: " + f.line());
        return f.passes() ? null : HostedStoreSeed.refusal(f);
    }

    /** The user's "Start without the update" for what @u found: it holds until the set or the build is another, or the app is started anew. */
    static void waive(Context c, UpdateState u) {
        if (u != null && u.needed()) {
            waived = u.action.key();
            AppLog.note(c, "hosted: the user starts without the update: " + u.action.found.line());
        }
    }

    /** A Cancel of a running update: the set stays (HostedUpdate drops its stage), and the panel may offer the start without it. */
    static void updateCancelled(Context c) {
        updateUnfinished = HostedUpdate.CANCELLED;
        settle(c);
    }

    /** Bytes the update needs free: the most any of its steps does (addGB and the margin); 0 when none is needed. */
    static long updateNeedBytes(Context c) {
        return updateNeedBytes(updateState(c).action);
    }

    static long updateNeedBytes(HostedUpdate.Action a) {
        double most = 0;
        if (a != null) {
            for (String s : a.steps()) {
                most = Math.max(most, addGB(s));
            }
        }
        return most == 0 ? 0 : (long) ((most + 1.5) * 1e9);
    }

    /** The update would go to the network: for the kernel kit, or for this build's helper kit when the seed is made again. */
    static boolean updateDownloadLeft(Context c) {
        UpdateState u = updateState(c);
        if (!u.needed() || u.plan == null) {
            return false;
        }
        File root = root(c);
        HostedSetupPlan plan = u.plan;
        if (u.action.kernel && localKernelKit(root, plan) == null && kernelKitAsset(c, plan) == null
                && !new File(HostedKernelJob.made(root), HostedKernelImport.KERNEL).isFile()) {
            try {
                if (HostedKit.problem(HostedKit.kernelDir(root), plan.kernelKit.kit, null) != null) {
                    return true;
                }
            } catch (IOException e) {
                return true;
            }
        }
        if (u.action.seed && localKit(root, plan) == null && kitAsset(c, plan) == null) {
            try {
                return HostedKit.problem(HostedKit.dir(root), plan.needKit(), null) != null;
            } catch (IOException e) {
                return true;
            }
        }
        return false;
    }

    /**
     * Runs the update of a finished set (HostedUpdate.run): what is not this build's is made again beside the set and put in
     * place in one go. @cpus is the helper VM's. Nothing is asked of the step markers: the set stays finished throughout, so a
     * Cancel or a failure leaves it as it was.
     */
    static void update(Context c, int cpus, PhoneSetup.Progress p, BooleanSupplier cancelled, IpswFetch[] current) throws IOException {
        try {
            String why = HostedDevice.problem(c);
            if (why != null) {
                throw new IOException(why);
            }
            File root = root(c);
            String did = HostedUpdate.settle(root);
            if (did != null) {
                AppLog.note(c, "setup-hosted: " + did);
            }
            if (!installed(c)) {
                throw new IOException("iOS 27 is not set up on this phone: Set up makes it.");
            }
            HostedImage.Check whole = HostedImage.check(HostedRun.image(root));
            if (!whole.ok) {
                throw new IOException(HostedSetupText.notWhole(whole.problem));
            }
            HostedSetupPlan plan = plan(c);
            UpdateState u = updateState(c);
            HostedUpdate.Action a = u.action;
            AppLog.note(c, "setup-hosted: update: " + (a == null ? "nothing to compare" : a.found.line() + "; steps " + a.steps()
                    + (a.seedHeld ? "; the seed is held (a Data store is there)" : "")));
            if (a == null || !a.needed()) {
                updateUnfinished = null;
                p.step(HostedSetupCore.MANIFEST, 100, HostedUpdate.DONE);
                return;
            }
            long need = updateNeedBytes(a), free = c.getFilesDir().getUsableSpace();
            if (free < need) {
                throw new IOException(OwnAnswer.noRoom(free, need));
            }
            // (no step marker is cleared: a step that finds a file gone says so and the update stops, the set as it was)
            HostedSetupCore.Env env = env(c, plan, cpus, p, cancelled, current, step -> { });
            env.seedJob = (e, toImage, toKeep) -> HostedSeedJob.run(c, e, cpus, toImage, toKeep);
            long t0 = System.currentTimeMillis();
            p.step(GROUP + ":" + a.steps().get(0), 0, "Updating iOS 27");
            HostedUpdate.run(env, a, () -> HostedData.exists(HostedRun.data(root)));
            updateUnfinished = null;
            waived = null;
            AppLog.note(c, String.format(Locale.ROOT, "setup-hosted: update done in %d s (%s), %.1f GB free",
                    (System.currentTimeMillis() - t0) / 1000, String.join(", ", a.steps()), c.getFilesDir().getUsableSpace() / 1e9));
        } catch (IOException e) {
            // (a stop is a Pause, a wait for the network or a Cancel: the service says which; a Cancel sets its own word)
            if (!"stopped".equals(e.getMessage())) {
                updateUnfinished = e.getMessage();
            }
            throw e;
        }
    }

    // -- the plan -----------------------------------------------------------------------------------------

    static HostedSetupPlan plan(Context c) throws IOException {
        try (InputStream s = c.getAssets().open("setup/hosted27.json")) {
            return HostedSetupPlan.parse(new String(Io.readAll(s), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IOException("this build has no setup/hosted27.json (pull-setup.sh): " + e.getMessage());
        }
    }

    // -- space ------------------------------------------------------------------------------------------

    /**
     * GB (10^9) each step adds on top of what is there, at most. The fetch brings 11.37 GB (the two AEA files and
     * the AppOS image); the decrypt writes 16.5 GB of images while it frees the AEA bytes behind it, so it adds 5.2 GB
     * net (and peaks about 5 GB above the fetch's end for the OS image's own 10.4 GB while 4 GB of AEA bytes are still
     * there); the lists and the check are kilobytes. The kit is a 37 MB tar and its unpacked files. The seed job peaks with
     * its scratch disk (the copy of /private/var 1.2 GB, the seed 1.3 GB and the binaries: 2.6 GB, a sparse file), the out
     * disk (the seed as a tar, 1.3 GB) and then, once the scratch disk is deleted, the unpacked answer (1.3 GB): 5.5 GB at
     * most. The kernel: the kernel kit's 40 MB tar and the 40 MB of its unpacked files (the tar goes when it is unpacked), the job's
     * in.tar (the kit and the 23 MB kernelcache, 65 MB), its scratch disk (a sparse file, 0.4 GB used) and out tar (94 MB), then the
     * unpacked collection (94 MB), its taking in (94 MB again, the .part file): 0.6 GB at most. The manifest 10 KB.
     */
    static double addGB(String step) {
        switch (step) {
            case "fetch": return 11.4;
            case "decrypt": return 5.6;
            case "seed": return 5.5;
            case "kit": return 0.1;
            case "kernel": return 0.6;
            case "manifest": return 0.05;
            default: return 0.1;
        }
    }

    /** Bytes the next step needs free (its addGB and 1.5 GB of margin), for the screen and the check; 0 when all are done. */
    static long needBytes(Context c) {
        return needBytes(step -> done(c, step));
    }

    /** As above for a given set of finished steps (the tests'). */
    static long needBytes(java.util.function.Predicate<String> done) {
        for (String[] s : STEPS) {
            if (!done.test(s[0])) {
                return (long) ((addGB(s[0]) + 1.5) * 1e9);
            }
        }
        return 0;
    }

    /**
     * The fetch, the kit step or the kernel step is not done yet and has to go to the network (a kit in import/ needs none, nor a
     * kernel brought there, nor one already in the image folder).
     */
    static boolean downloadLeft(Context c) {
        if (!done(c, "fetch")) {
            return true;
        }
        try {
            HostedSetupPlan plan = plan(c);
            if (!done(c, "kit") && localKit(root(c), plan) == null && kitAsset(c, plan) == null) {
                return true;
            }
            return !done(c, "kernel") && kernelDownloadLeft(root(c), plan) && kernelKitAsset(c, plan) == null;
        } catch (IOException e) {
            return true;
        }
    }

    /**
     * The kernel step would go to the network: the plan has a kernel kit, no kernel is in the image folder or in import/, and the kit's
     * tar is not in import/ either (a kernel made once leaves the kit folder, so the folder alone is no reason to stay offline).
     */
    static boolean kernelDownloadLeft(File root, HostedSetupPlan plan) {
        if (plan.kernelKit == null) {
            return false;
        }
        File brought = new File(HostedKernelImport.importDir(root), HostedKernelImport.KERNEL);
        return !new File(HostedRun.image(root), HostedKernelImport.KERNEL).isFile() && !brought.isFile() && localKernelKit(root, plan) == null
                && !HostedKit.kernelDir(root).isDirectory() && !new File(HostedKernelJob.made(root), HostedKernelImport.KERNEL).isFile();
    }

    /**
     * The kernel kit's tar when it is already on the phone: a file in import/ under the name the release gives it
     * (hosted27-kernel-kit-24A446.tar) is taken instead of the download, checked against the pins all the same (HostedKit). Null when
     * there is none.
     */
    static String localKernelKit(File root, HostedSetupPlan plan) {
        if (plan.kernelKit == null) {
            return null;
        }
        String url = plan.kernelKit.kit.url;
        File f = new File(HostedKernelImport.importDir(root), url.substring(url.lastIndexOf('/') + 1));
        return f.isFile() ? f.getPath() : null;
    }

    /**
     * The helper files' tar when it is already on the phone: a file in import/ under the name the release gives it
     * (hosted27-kit-24A446.tar) is taken instead of the download. Its size and SHA-256 are checked against the pins all the
     * same (HostedKit), so nothing unchecked gets in; it is how the kit gets here before it is published, or without a
     * network. Null when there is none.
     */
    static String localKit(File root, HostedSetupPlan plan) {
        try {
            String url = plan.needKit().url;
            File f = new File(HostedKernelImport.importDir(root), url.substring(url.lastIndexOf('/') + 1));
            return f.isFile() ? f.getPath() : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The helper files' tar when this build carries it: the asset hosted/<the release's file name> (pull-hosted-kit.sh puts
     * it into a debug build's assets; a release downloads it). Checked against the pins like the download. Null when the build
     * has none.
     */
    static String kitAsset(Context c, HostedSetupPlan plan) {
        try {
            return assetNamed(c, plan.needKit().url);
        } catch (IOException e) {
            return null;
        }
    }

    /** The kernel kit's tar when this build carries it, as kitAsset: hosted/<the release's file name>. Null when it has none. */
    static String kernelKitAsset(Context c, HostedSetupPlan plan) {
        return plan.kernelKit == null ? null : assetNamed(c, plan.kernelKit.kit.url);
    }

    /** hosted/<the last part of @url> when the build's assets have it, else null. */
    private static String assetNamed(Context c, String url) {
        String name = "hosted/" + url.substring(url.lastIndexOf('/') + 1);
        try (InputStream in = c.getAssets().open(name)) {
            return name;
        } catch (IOException e) {
            return null;
        }
    }

    /** The lowest free space seen since the run started, for the log's "peak" line. */
    static volatile long startFree = -1, lowestFree = -1;

    // -- the run ----------------------------------------------------------------------------------------

    /**
     * Runs the steps that are not done. @cpus is the helper VM's (the seed, the kernel). A Refetch from a step (a file it could not go on
     * from was dropped and the step that makes it cleared) goes back to the first step, once.
     */
    static void run(Context c, int cpus, PhoneSetup.Progress p, BooleanSupplier cancelled, IpswFetch[] current) throws IOException {
        String why = HostedDevice.problem(c);
        if (why != null) {
            throw new IOException(why);
        }
        work(c).mkdirs();
        HostedSetupPlan plan = plan(c);
        HostedSetupCore.Env env = env(c, plan, cpus, p, cancelled, current, step -> clearDone(c, step));
        startFree = c.getFilesDir().getUsableSpace();
        lowestFree = startFree;
        Thread sampler = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                lowestFree = Math.min(lowestFree, c.getFilesDir().getUsableSpace());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }, "setup-hosted-space");
        sampler.setDaemon(true);
        sampler.start();
        try {
            boolean refetched = false;
            for (int i = 0; i < STEPS.length; i++) {
                String[] s = STEPS[i];
                if (done(c, s[0])) {
                    continue;
                }
                p.between();
                if (cancelled.getAsBoolean()) {
                    throw new IOException("stopped");
                }
                long need = (long) ((addGB(s[0]) + 1.5) * 1e9), free = c.getFilesDir().getUsableSpace();
                if (free < need) {
                    throw new IOException(OwnAnswer.noRoom(free, need));
                }
                long t0 = System.currentTimeMillis();
                p.step(GROUP + ":" + s[0], 0, s[1]);
                try {
                    step(c, env, s[0], cpus);
                } catch (HostedSetupCore.Refetch r) {
                    // the step dropped a file it could not go on from and cleared the steps before it: back to the first, once
                    if (refetched) {
                        throw r;
                    }
                    refetched = true;
                    AppLog.note(c, "setup-hosted: " + r.getMessage());
                    i = -1;
                    continue;
                }
                setDone(c, s[0]);
                AppLog.note(c, String.format(Locale.ROOT, "setup-hosted: %s done in %d s, %.1f GB free (lowest %.1f)", s[0],
                        (System.currentTimeMillis() - t0) / 1000, c.getFilesDir().getUsableSpace() / 1e9, lowestFree / 1e9));
            }
        } finally {
            sampler.interrupt();
            lowestFree = Math.min(lowestFree, c.getFilesDir().getUsableSpace());
        }
        AppLog.note(c, String.format(Locale.ROOT, "setup-hosted: peak use %.1f GB (%.1f GB free at the start, %.1f at the lowest)",
                (startFree - lowestFree) / 1e9, startFree / 1e9, lowestFree / 1e9));
    }

    /**
     * What the steps work with on this phone, for the setup and for an update alike: the folder, the plan, where the two kits
     * come from (a file in import/, the build's own copy, else the download), the kernel job and the hold for heat and battery.
     * @clearDone: what a step's "the step before me must run again" does to the markers (the setup forgets it; an update leaves
     * the finished set's markers alone).
     */
    private static HostedSetupCore.Env env(Context c, HostedSetupPlan plan, int cpus, PhoneSetup.Progress p, BooleanSupplier cancelled,
            IpswFetch[] current, java.util.function.Consumer<String> clearDone) throws IOException {
        HostedSetupCore.Env env = new HostedSetupCore.Env(root(c), plan, p, cancelled, current, keys(c, p),
                Unpack::punchHole, clearDone, plan.url);
        env.hold = () -> holdWhileHot(c, p, cancelled);
        env.kitUrl = localKit(root(c), plan);
        env.kernelKitUrl = localKernelKit(root(c), plan);
        if (plan.kernelKit != null) {
            env.kernelJob = (e, kitDir, to) -> HostedKernelJob.run(c, e, cpus, kitDir, to);
        }
        String asset = kitAsset(c, plan);
        if (asset != null) {
            env.kitStream = () -> c.getAssets().open(asset);
        }
        // (also when import/ holds a file under the kit's name: an older kit left there is refused by its pins, and the kit step
        // then goes on to this copy; without it a build that carries the kit went to the network for it and stopped at a 404)
        String kernelAsset = kernelKitAsset(c, plan);
        if (kernelAsset != null) {
            env.kernelKitStream = () -> c.getAssets().open(kernelAsset);
        }
        return env;
    }

    private static void step(Context c, HostedSetupCore.Env env, String step, int cpus) throws IOException {
        switch (step) {
            case "fetch": HostedSetupCore.fetch(env); break;
            case "decrypt": HostedSetupCore.decrypt(env); break;
            case "hashes": HostedSetupCore.hashes(env); break;
            case "verify": HostedSetupCore.verify(env); break;
            case "kit": HostedKit.run(env); break;
            case "seed": HostedSeedJob.run(c, env, cpus); break;
            case "kernel": HostedSetupCore.kernel(env); break;
            case "manifest": HostedSetupCore.manifest(env); break;
            default: throw new IOException("no step " + step);
        }
    }

    /** The rule for the decrypt and the hashing: hold at severe heat or a low battery off the charger, with no time limit (HoldRule). */
    private static final HoldRule gate = new HoldRule(false);

    /**
     * Waits between pieces of work (a decrypt's clusters, the hashing's reports) while the phone is too hot or its battery
     * too low, and says why on the screens and the notification, as the iOS 26 setup's decrypt does.
     */
    private static void holdWhileHot(Context c, PhoneSetup.Progress p, BooleanSupplier cancelled) {
        HoldRule.waitOut(() -> gate.decide(PhoneSetup26.holdThermal(c), PhoneSetup26.lowBattery(c), android.os.SystemClock.elapsedRealtime()),
                cancelled, ms -> {
                    try {
                        Thread.sleep(ms);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }, android.os.SystemClock::elapsedRealtime, new HoldRule.Listener() {
                    @Override
                    public void held(HoldRule.Hold h) {
                        AppLog.note(c, "setup-hosted: waits: " + h.log());
                        p.hold(h.note());
                    }

                    @Override
                    public void over(long heldMs) {
                        p.hold(null);
                        AppLog.note(c, "setup-hosted: goes on after " + heldMs / 1000 + " s held");
                    }
                });
    }

    /** Apple's key service first, then the key list the iOS 26 setup pins too (asoft-setup.json shared.files.fcsKeys). */
    private static Unpack.KeySource keys(Context c, PhoneSetup.Progress p) throws IOException {
        JSONObject f;
        try {
            f = PhoneSetup.manifest(c).getJSONObject("shared").getJSONObject("files").getJSONObject("fcsKeys");
        } catch (JSONException e) {
            throw new IOException("asoft-setup.json: shared.files.fcsKeys");
        }
        File cache = new File(work(c), "keys");
        cache.mkdirs();
        return Unpack.keySource(cache, f.optString("url"), f.optString("sha256"), p::log);
    }
}

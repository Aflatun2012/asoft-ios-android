package com.asoft.ios;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

import com.asoft.ios.HostedSetupPlan.Member;

/**
 * The steps that make the hosted XNU mode's image set on the phone itself, from Apple's IPSW and with no PC and no
 * root: fetch the 13 members the plan names (HostedSetupPlan), decrypt the two AEA images, make the chunk hash
 * lists, check the whole set against the pins. They work on a plain folder (Env.root = files/hosted27):
 *
 *   image/        the set, under its final names; the images are written here directly, so that nothing is copied
 *   setup/ipsw/   the members as IpswFetch writes them, with its .done/.ok markers; only the two AEA files stay here
 *                 until they are decrypted
 *   inputs/       the kernelcache, device tree, BuildManifest.plist and Restore.plist: kept for the later steps
 *
 * Each step is safe to run again and goes on where it stopped; a stop is IOException("stopped"). What the shell
 * (PhoneSetupHosted) adds is the step markers, the space check and the service. No Android classes: the steps run on
 * a PC JVM for the tests, and a PC harness can use them as they are.
 *
 * The steps after these four are K2's, which finish the set: the kit step (HostedKit), the seed job in the helper VM
 * (HostedSeedJob, the one step that needs Android), and two that are here because they are small and pure: kernel (the
 * kernel collection: the one the user built on a PC, import/ -> image/, or the one the phone makes from Apple's kernelcache with
 * the kernel kit, the job itself being the shell's: HostedKernelJob) and manifest (writes image/manifest.json, HostedManifest,
 * and checks the whole set with HostedImage.check). They add to the folders above:
 *
 *   setup/kit/    the kit, unpacked (setup/kit.tar until it is)
 *   setup/seed/   seed.json and hook-info.json of the seed job, for the manifest
 *   setup/kernelkit/  the kernel kit, unpacked (setup/kernelkit.tar until it is), until the kernel is made
 *   import/       the kernel the user brought (kernel.kc, kernel.kc.hashes), until the kernel step takes it; the helper kit's or the
 *                 kernel kit's tar under the release's file name, which is taken instead of the download
 *   kernel.own    the SHA-256 of a kernel the user brought, once the kernel step took it in (ownKernel): what tells a set's own
 *                 kernel from one an earlier build made (HostedCurrency)
 *   setup/update/ what an update of a finished set made again, until it is put in place in one go (HostedUpdate)
 *
 * An update (HostedUpdate.run) uses two of these steps on a folder that is not the set: the kernel made into its stage
 * (kernelFromKit) and the manifest written for the set as it will be (updateManifest).
 */
final class HostedSetupCore {
    private HostedSetupCore() {}

    /** Step ids as the screens and the shell know them. */
    static final String FETCH = "hosted27:fetch", DECRYPT = "hosted27:decrypt", HASHES = "hosted27:hashes", VERIFY = "hosted27:verify";

    /** The marker names Env.clearDone takes (the shell's steps without the group). */
    static final String FETCH_MARK = "fetch", DECRYPT_MARK = "decrypt", HASHES_MARK = "hashes", VERIFY_MARK = "verify";

    /** What a step reads and writes: the folder, the pins, and how it reports and stops. */
    static final class Env {
        final File root;
        final HostedSetupPlan plan;
        final PhoneSetup.Progress progress;
        final BooleanSupplier cancelled;
        /** current[0] is the running fetcher (the service stops it), null otherwise. */
        final IpswFetch[] current;
        final Unpack.KeySource keys;
        /** Frees the decrypted encrypted bytes as the decrypt goes (null on a PC: they stay). */
        final Unpack.Hole hole;
        /** "fetch", "decrypt", "hashes", "verify": the shell forgets that step's marker. */
        final Consumer<String> clearDone;
        /** The IPSW's source: plan.url, or a local path in tests. */
        final String url;
        /**
         * Optional: called now and then between pieces of work (every cluster of a decrypt, every couple of seconds
         * of hashing) and returns when the phone may go on, as the iOS 26 setup's heat and battery hold does. Null: no
         * waiting.
         */
        volatile Runnable hold;
        /** The kit step's source: null for the plan's url, or a local path (the tests' and the PC harness'). */
        volatile String kitUrl;
        /**
         * The kit step's source when kitUrl names none: a stream of the whole tar that the shell opens (the copy a dev build
         * carries in its assets). Checked against the pins like a download. Null: the plan's url.
         */
        volatile KitStream kitStream;
        /**
         * The kernel kit's source: null for the plan's url, or a local path (the file the user put in import/ under the release's
         * name, a test's).
         */
        volatile String kernelKitUrl;
        /**
         * The kernel kit's source when kernelKitUrl names none: the copy a debug build carries in its assets (pull-hosted-kit.sh),
         * as a stream. Checked against the pins like a download. Null: the plan's url (a release always downloads it).
         */
        volatile KitStream kernelKitStream;
        /**
         * Makes the kernel collection from the unpacked kernel kit and Apple's kernelcache (the shell's: the helper VM). Null: this
         * environment cannot (a PC test without one), and the kernel step falls back to the kernel the user brings.
         */
        volatile KernelJob kernelJob;
        /**
         * Makes the Data seed and the overlay somewhere else than the set (the shell's: the helper VM), for an update of a
         * finished set. Null: this environment cannot (the setup's own seed step does not go through it).
         */
        volatile SeedJob seedJob;

        Env(File root, HostedSetupPlan plan, PhoneSetup.Progress progress, BooleanSupplier cancelled, IpswFetch[] current,
                Unpack.KeySource keys, Unpack.Hole hole, Consumer<String> clearDone, String url) {
            this.root = root;
            this.plan = plan;
            this.progress = progress;
            this.cancelled = cancelled;
            this.current = current;
            this.keys = keys;
            this.hole = hole;
            this.clearDone = clearDone;
            this.url = url;
        }
    }

    /**
     * The kernel job: runs over @kitDir (the unpacked kernel kit) and leaves the collection and its hash list as kernel.kc and
     * kernel.kc.hashes in @to. The step checks them against the plan's pins itself, whatever made them.
     */
    interface KernelJob {
        void make(Env e, File kitDir, File to) throws IOException;
    }

    /**
     * The seed job for an update: runs over the set's os.img and the unpacked kit (setup/kit) and leaves, checked against its own
     * sums, data.seed and overlay/ in @toImage and seed.json, hook-info.json and the recipe in @toKeep. Nothing of the set is written.
     */
    interface SeedJob {
        void make(Env e, File toImage, File toKeep) throws IOException;
    }

    /** Opens the kit tar from somewhere that is not a url or a path (Env.kitStream). */
    interface KitStream {
        java.io.InputStream open() throws IOException;
    }

    /**
     * A step dropped what it could not go on from and cleared the earlier step's marker: the shell runs the steps again,
     * once (a second one in the same run is an error, as with the iOS 26 setup).
     */
    static final class Refetch extends IOException {
        Refetch(String message) {
            super(message);
        }
    }

    static File image(File root) {
        return new File(root, "image");
    }

    static File ipsw(File root) {
        return new File(root, "setup/ipsw");
    }

    static File inputs(File root) {
        return new File(root, "inputs");
    }

    static void stopCheck(Env e) throws IOException {
        if (e.cancelled.getAsBoolean()) {
            throw new IOException("stopped");
        }
    }

    /** @f and everything under it (File.delete refuses a folder with files in it). */
    static void deleteTree(File f) {
        // (a link is deleted as a link: what it points to is not ours)
        File[] kids = Files.isSymbolicLink(f.toPath()) ? null : f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteTree(k);
            }
        }
        f.delete();
    }

    private static String gb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1e9);
    }

    private static File progressFile(File plain) {
        return new File(plain.getPath() + ".progress");
    }

    private static IpswFetch.Item item(Member m, File out) {
        return new IpswFetch.Item(m.name, out, IpswFetch.Kind.FILE, m.bytes);
    }

    private static void dropMarkers(Member m, File out) {
        IpswFetch.Item it = item(m, out);
        IpswFetch.okFile(it).delete();
        IpswFetch.doneFile(it).delete();
    }

    /** A folder is removed when nothing is left in it (File.delete refuses a folder with files). */
    private static void removeIfEmpty(File dir) {
        dir.delete();
    }

    private static void tidy(Env e) {
        removeIfEmpty(ipsw(e.root));
        removeIfEmpty(new File(e.root, "setup"));
    }

    /** The hex digest of @f under @algorithm ("SHA-384", "SHA-256"). */
    static String digest(File f, String algorithm) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance(algorithm);
            byte[] b = new byte[1 << 20];
            int n;
            while ((n = in.read(b)) > 0) {
                d.update(b, 0, n);
            }
            return HostedHashList.hex(d.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
    }

    // -- fetch ------------------------------------------------------------------------------------------------

    private static File placeOf(Env e, Member m) {
        return m.to != null ? new File(image(e.root), m.to) : new File(inputs(e.root), m.leaf());
    }

    /** The AEA member's decrypted image is whole: its size is the pin's and no decrypt is half way through it. */
    private static boolean decrypted(Env e, Member m) {
        File plain = placeOf(e, m);
        return plain.isFile() && !progressFile(plain).isFile() && plain.length() == e.plan.file(m.to).size;
    }

    /** The member is in its place with the pinned bytes (a file that is not, is deleted: it comes again). */
    private static boolean placed(Env e, Member m) throws IOException {
        File to = placeOf(e, m);
        if (!to.isFile()) {
            return false;
        }
        if (to.length() == m.bytes && m.digest().equalsIgnoreCase(digest(to, m.algorithm()))) {
            return true;
        }
        to.delete();
        return false;
    }

    /**
     * Fetches what the set and the later steps need from the IPSW, checks it against the pins and puts each file in its
     * place. The small members come first, so that a change on Apple's side shows before the two big images are
     * fetched, and what was placed by a stopped run is not fetched again.
     */
    static void fetch(Env e) throws IOException {
        HostedSetupPlan plan = e.plan;
        File ipsw = ipsw(e.root);
        ipsw.mkdirs();
        image(e.root).mkdirs();
        inputs(e.root).mkdirs();
        List<Member> small = new ArrayList<>(), big = new ArrayList<>();
        for (Member m : plan.members) {
            stopCheck(e);
            File out = new File(ipsw, m.leaf());
            if (m.aea ? decrypted(e, m) : placed(e, m)) {
                // done before: the member's own markers may be all that is left of its fetch
                if (!out.isFile()) {
                    dropMarkers(m, out);
                }
                continue;
            }
            IpswFetch.Item it = item(m, out);
            File ok = IpswFetch.okFile(it);
            if (ok.isFile() && (!out.isFile() || out.length() != m.bytes)) {
                // an .ok whose file went (a cleaner, a half-finished move): IpswFetch would trust it
                dropMarkers(m, out);
            }
            (m.aea ? big : small).add(m);
        }
        List<Member> want = new ArrayList<>(small);
        want.addAll(big);
        if (!want.isEmpty()) {
            e.progress.step(FETCH, -1, "Reading Apple's file list");
            download(e, want);
            int placedCount = 0;
            for (Member m : want) {
                if (m.aea) {
                    continue;
                }
                stopCheck(e);
                File out = new File(ipsw, m.leaf());
                e.progress.step(FETCH, 100 * placedCount++ / Math.max(1, small.size()), "Checking " + m.leaf());
                String got = digest(out, m.algorithm());
                if (!got.equalsIgnoreCase(m.digest())) {
                    out.delete();
                    dropMarkers(m, out);
                    throw new IOException(m.leaf() + ": damaged in transfer (" + m.algorithm() + " " + got.substring(0, 16)
                            + "..., pinned " + m.digest().substring(0, 16) + "...); it will be fetched again");
                }
                File to = placeOf(e, m);
                to.getParentFile().mkdirs();
                Files.move(out.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
                dropMarkers(m, out);
            }
        }
        tidy(e);
    }

    /** IpswFetch of @want into setup/ipsw, as the iOS 26 setup fetches an IPSW's members. */
    private static void download(Env e, List<Member> want) throws IOException {
        IpswFetch f = new IpswFetch(e.url, new IpswFetch.Listener() {
            @Override
            public void progress(IpswFetch.Item item) {
            }

            @Override
            public void log(String line) {
                e.progress.log(line);
            }
        });
        if (e.current != null) {
            e.current[0] = f;
        }
        List<IpswFetch.Item> items = new ArrayList<>();
        for (Member m : want) {
            items.add(item(m, new File(ipsw(e.root), m.leaf())));
        }
        Thread watch = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                if (e.cancelled.getAsBoolean()) {
                    f.stop();
                }
                e.progress.fetch(items, f);
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ex) {
                    break;
                }
            }
        }, "hosted27-fetch-watch");
        watch.setDaemon(true);
        watch.start();
        try {
            if (e.cancelled.getAsBoolean()) {
                throw new IOException("stopped");
            }
            IpswFetch.Index ix = f.index();
            // what Apple serves has to be what the pins were made from: the same members, sizes and CRC-32s
            for (Member m : want) {
                IpswFetch.Entry en = ix.entries.get(m.name);
                if (en == null || en.usize != m.bytes || !String.format(Locale.ROOT, "%08x", en.crc).equals(m.crc32)) {
                    throw new IOException("Apple's file list differs from the pinned one for " + m.name + " (Apple changed the IPSW?)");
                }
            }
            f.prepare(ix, items);
            f.run(items);
        } finally {
            watch.interrupt();
            try {
                watch.join(2000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            e.progress.fetch(items, f);
            if (e.current != null) {
                e.current[0] = null;
            }
        }
    }

    // -- decrypt ----------------------------------------------------------------------------------------------

    /**
     * A decrypt had begun (@plain or its .progress is there) and @aea has no readable AEA header any more: the encrypted
     * bytes behind the finished clusters are freed as it goes, and an older version took the header with the first
     * cluster, so a stopped decrypt could never resume.
     */
    static boolean headerLost(File aea, File plain) {
        if (!plain.isFile() && !progressFile(plain).isFile()) {
            return false;
        }
        try {
            Unpack.head(aea);
            return false;
        } catch (IOException ex) {
            return true;
        }
    }

    /** @m's .aea with the fetch's markers, the plain file and the decrypt's .progress: the member is fetched again. */
    private static void dropAea(Env e, Member m) {
        File aea = new File(ipsw(e.root), m.leaf()), plain = placeOf(e, m);
        aea.delete();
        dropMarkers(m, aea);
        plain.delete();
        progressFile(plain).delete();
    }

    private static Refetch refetch(Env e, Member m, String why) {
        e.clearDone.accept(FETCH_MARK);
        dropAea(e, m);
        return new Refetch(m.leaf() + why);
    }

    /**
     * The two AEA images into image/, the smaller one first. The percent counts the bytes of both together, so that
     * the bar does not run to the end twice.
     */
    static void decrypt(Env e) throws IOException {
        List<Member> aeas = new ArrayList<>();
        for (Member m : e.plan.members) {
            if (m.aea) {
                aeas.add(m);
            }
        }
        aeas.sort((a, b) -> Long.compare(a.bytes, b.bytes));
        long total = 0;
        for (Member m : aeas) {
            total += e.plan.file(m.to).size;
        }
        long base = 0;
        for (Member m : aeas) {
            stopCheck(e);
            decryptOne(e, m, base, total);
            base += e.plan.file(m.to).size;
        }
        e.progress.step(DECRYPT, 100, "Both images are decrypted");
        tidy(e);
    }

    private static void decryptOne(Env e, Member m, long base, long total) throws IOException {
        HostedSetupPlan.FileSpec spec = e.plan.file(m.to);
        File aea = new File(ipsw(e.root), m.leaf()), plain = placeOf(e, m);
        if (decrypted(e, m)) {
            if (aea.isFile()) {
                // killed between the decrypt's last cluster and the deletion of its input
                aea.delete();
                dropMarkers(m, aea);
            }
            return;
        }
        if (!aea.isFile()) {
            // gone before its decrypt finished (a storage cleaner, a cleared folder): the fetch step stays done, so a
            // plain Resume would come back here every time
            throw refetch(e, m, " is not there any more: it is downloaded again");
        }
        if (aea.length() != m.bytes) {
            throw refetch(e, m, " is " + aea.length() + " bytes, not " + m.bytes + ": it is downloaded again");
        }
        plain.getParentFile().mkdirs();
        if (headerLost(aea, plain)) {
            throw refetch(e, m, " lost its header to a decrypt that was stopped: it is downloaded again");
        }
        Unpack.AeaHead h = Unpack.head(aea);
        byte[] key = Unpack.key(h, e.keys);
        String name = plain.getName();
        Unpack.decryptAea(aea, plain, key, e.hole, done -> {
            int pct = (int) Math.min(99, 100 * (base + done) / Math.max(1, total));
            e.progress.step(DECRYPT, pct, String.format(Locale.ROOT, "Decrypting %s: %s of %s GB", name, gb(base + done), gb(total)));
            Runnable hold = e.hold;
            if (hold != null) {
                hold.run();
            }
        }, e.cancelled);
        aea.delete();
        dropMarkers(m, aea);
        if (plain.length() != spec.size) {
            // not the image the pins are for; the hashes step names it and drops it
            e.progress.log(name + " decrypted to " + plain.length() + " bytes, " + spec.size + " pinned");
        }
    }

    // -- hashes -----------------------------------------------------------------------------------------------

    /** The three images' progress in one line: workers call update() from their own threads. */
    private static final class Total {
        final Env e;
        final long[] done;
        final long total;
        long lastStepNs, lastHoldNs;
        int lastPct = -1;

        Total(Env e, int n, long total) {
            this.e = e;
            this.done = new long[n];
            this.total = total;
        }

        /**
         * The hold runs inside the lock on purpose: the other workers wait at their next report, so a hot phone stops
         * all three and not just one.
         */
        synchronized void update(int i, long bytes) {
            done[i] = bytes;
            long sum = 0;
            for (long d : done) {
                sum += d;
            }
            int pct = (int) Math.min(99, 100 * sum / Math.max(1, total));
            long now = System.nanoTime();
            if (pct != lastPct || now - lastStepNs > 500_000_000L) {
                lastPct = pct;
                lastStepNs = now;
                e.progress.step(HASHES, pct, String.format(Locale.ROOT, "Hashing the images: %s of %s GB", gb(sum), gb(total)));
            }
            Runnable hold = e.hold;
            if (hold != null && now - lastHoldNs > 2_000_000_000L) {
                hold.run();
                lastHoldNs = System.nanoTime();
            }
        }
    }

    /** The three images' chunk hash lists, made from three threads in one read of each image, then checked against the pins. */
    static void hashes(Env e) throws IOException {
        List<HostedSetupPlan.FileSpec> images = e.plan.images();
        long total = 0;
        for (HostedSetupPlan.FileSpec s : images) {
            total += s.size;
        }
        Total progress = new Total(e, images.size(), total);
        AtomicBoolean abort = new AtomicBoolean();
        AtomicReference<IOException> failure = new AtomicReference<>();
        BooleanSupplier stop = () -> abort.get() || e.cancelled.getAsBoolean();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            int index = i;
            HostedSetupPlan.FileSpec spec = images.get(i);
            Thread t = new Thread(() -> {
                try {
                    hashOne(e, spec, d -> progress.update(index, d), stop);
                } catch (IOException ex) {
                    // the first failure is the cause; the others that stop because of it say only "stopped"
                    if (failure.compareAndSet(null, ex)) {
                        abort.set(true);
                    }
                } catch (RuntimeException ex) {
                    if (failure.compareAndSet(null, new IOException(spec.path + ": " + ex))) {
                        abort.set(true);
                    }
                }
            }, "hosted27-hash-" + spec.path);
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            try {
                t.join();
            } catch (InterruptedException ex) {
                abort.set(true);
                Thread.currentThread().interrupt();
                throw new IOException("stopped");
            }
        }
        if (failure.get() != null) {
            throw failure.get();
        }
        e.progress.step(HASHES, 100, "The images' hash lists are made and match the pins");
    }

    private static void hashOne(Env e, HostedSetupPlan.FileSpec spec, LongConsumer progress, BooleanSupplier stop)
            throws IOException {
        File img = new File(image(e.root), spec.path), list = new File(image(e.root), spec.hashes.path);
        if (!img.isFile() || img.length() != spec.size) {
            // the fetch or the decrypt left something else behind: both come again
            String had = img.isFile() ? img.length() + " bytes" : "missing";
            dropImage(e, img, list);
            throw new Refetch(spec.path + " is " + had + ", Apple's iOS " + e.plan.version + " has " + spec.size + " bytes: it is made again");
        }
        HostedHashList.Result r = HostedHashList.write(img, list, e.plan.chunk, progress, stop);
        if (!r.fileSha256.equals(spec.sha256)) {
            dropImage(e, img, list);
            throw new Refetch(spec.path + " is not the one Apple's iOS " + e.plan.version + " (" + e.plan.build + ") gives: its SHA-256 is "
                    + r.fileSha256.substring(0, 16) + "..., not " + spec.sha256.substring(0, 16) + "...; it is made again");
        }
        if (list.length() != spec.hashes.size || !r.listSha256.equals(spec.hashes.sha256)) {
            // the image is right and the list is not what the pins say: no new fetch changes that
            list.delete();
            throw new IOException(list.getName() + " is not the hash list the pins expect (SHA-256 " + r.listSha256.substring(0, 16)
                    + "..., " + list.length() + " bytes)");
        }
    }

    /** An image that is not the pinned one goes with its list and its decrypt's .progress; its steps are cleared to run again. */
    private static void dropImage(Env e, File img, File list) {
        img.delete();
        progressFile(img).delete();
        list.delete();
        e.clearDone.accept(FETCH_MARK);
        e.clearDone.accept(DECRYPT_MARK);
    }

    // -- verify -----------------------------------------------------------------------------------------------

    private static final int MAX_PROBLEMS = 12;

    /**
     * Names a later step adds to image/ that this one has no pin for: the manifest, the seed, the kernel and its hash list,
     * and the GPU add-on of this build with its CDHash list (HostedAddon lays them at a start, after the setup).
     */
    private static boolean laterFile(String rel) {
        return rel.equals("manifest.json") || rel.equals("data.seed") || rel.equals("kernel.kc") || rel.equals("kernel.kc.hashes")
                || rel.equals(HostedAddon.ADDON) || rel.equals(HostedAddon.LIST)
                || rel.startsWith("overlay/");
    }

    private static void problem(List<String> problems, String text) {
        if (problems.size() < MAX_PROBLEMS) {
            problems.add(text);
        }
    }

    /** Every pinned file is there at its size and hash, the images look like APFS containers, nothing odd is left. */
    static void verify(Env e) throws IOException {
        File image = image(e.root);
        List<String> problems = new ArrayList<>();
        Set<String> listed = new HashSet<>();
        int checked = 0;
        int i = 0;
        for (HostedSetupPlan.FileSpec s : e.plan.files) {
            stopCheck(e);
            e.progress.step(VERIFY, 100 * i++ / e.plan.files.size(), "Checking " + s.path);
            listed.add(s.path);
            File f = new File(image, s.path);
            if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                problem(problems, s.path + " is missing");
                continue;
            }
            if (f.length() != s.size) {
                problem(problems, s.path + " is " + f.length() + " bytes, " + s.size + " pinned");
                continue;
            }
            checked++;
            if (s.hashes == null) {
                String got = digest(f, "SHA-256");
                if (!got.equals(s.sha256)) {
                    problem(problems, s.path + " has SHA-256 " + got.substring(0, 16) + "..., " + s.sha256.substring(0, 16) + "... pinned");
                }
                continue;
            }
            // the image's content hash was checked when its list was made; here, that it is an APFS container
            // (NXSB after the 32-byte object header) and that its list is the pinned one
            listed.add(s.hashes.path);
            byte[] magic = new byte[4];
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                r.seek(32);
                r.readFully(magic);
            } catch (IOException ex) {
                problem(problems, s.path + " cannot be read at its start: " + ex.getMessage());
                continue;
            }
            if (!new String(magic, StandardCharsets.ISO_8859_1).equals("NXSB")) {
                problem(problems, s.path + " is not an APFS container (no NXSB at byte 32)");
            }
            File list = new File(image, s.hashes.path);
            try {
                if (!Files.isRegularFile(list.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException(s.hashes.path + " is missing");
                }
                HostedHashList.checkHeader(list, s.size, e.plan.chunk);
                if (list.length() != s.hashes.size) {
                    throw new IOException(s.hashes.path + " is " + list.length() + " bytes, " + s.hashes.size + " pinned");
                }
                String got = digest(list, "SHA-256");
                if (!got.equals(s.hashes.sha256)) {
                    throw new IOException(s.hashes.path + " has SHA-256 " + got.substring(0, 16) + "..., " + s.hashes.sha256.substring(0, 16)
                            + "... pinned");
                }
                checked++;
            } catch (IOException ex) {
                problem(problems, ex.getMessage());
            }
        }
        // what else is in image/: a step that did not finish, or a file nobody listed
        walk(image, "", listed, problems);
        if (!problems.isEmpty()) {
            throw new IOException("The image set is not whole: " + String.join("; ", problems));
        }
        e.progress.log("verified " + checked + " files");
        e.progress.step(VERIFY, 100, "The image set matches the pins (" + checked + " files)");
        tidy(e);
    }

    private static void walk(File dir, String rel, Set<String> listed, List<String> problems) {
        File[] all = dir.listFiles();
        if (all == null) {
            return;
        }
        Arrays.sort(all);
        for (File f : all) {
            String name = rel + f.getName();
            if (f.isDirectory()) {
                if (!name.equals("overlay")) {
                    walk(f, name + "/", listed, problems);
                }
            } else if (name.endsWith(".progress") || name.endsWith(".part")) {
                problem(problems, name + " is left from a step that did not finish");
            } else if (!listed.contains(name) && !laterFile(name)) {
                problem(problems, name + " is not a file of the set");
            }
        }
    }

    // -- kernel -----------------------------------------------------------------------------------------------

    static final String KERNEL = "hosted27:kernel", MANIFEST = "hosted27:manifest";

    /**
     * Why the kernel.kc and kernel.kc.hashes in @image cannot be used (the first thing wrong), null when they can: the
     * kernel collection of this build, and a hash list that matches every chunk of it. A stop is an IOException.
     */
    static String kernelProblem(Env e, File image) throws IOException {
        File k = new File(image, HostedKernelImport.KERNEL), l = new File(image, HostedKernelImport.HASHES);
        String why = HostedKernelImport.problem(k, e.plan.build, e.cancelled);
        if (why != null) {
            return why;
        }
        if (!l.isFile()) {
            return l.getName() + " is missing";
        }
        try {
            HostedHashList.verify(l, k, done -> e.progress.step(KERNEL, (int) Math.min(99, 100 * done / Math.max(1, k.length())),
                    "Checking the kernel"), e.cancelled);
        } catch (IOException ex) {
            if ("stopped".equals(ex.getMessage())) {
                throw ex;
            }
            return ex.getMessage();
        }
        return null;
    }

    /**
     * The kernel collection (kernel.kc and its hash list) is in image/. In this order: already there and good (an earlier run, or
     * a set copied in by hand); the file the user brought (import/kernel.kc, with import/kernel.kc.hashes when they have it:
     * HostedKernelImport), which is a kernel built on a PC and always wins; else the one the phone makes itself, from Apple's
     * kernelcache and the kernel kit (HostedKernelJob: the kit from import/ or the download, the job in the helper VM, its
     * result checked against the plan's pins and taken in like a brought one); else the step stops with the words that say what
     * would bring a kernel (HostedKernelImport.NEEDED, no record).
     */
    static void kernel(Env e) throws IOException {
        File image = image(e.root);
        File imp = HostedKernelImport.importDir(e.root);
        File ik = new File(imp, HostedKernelImport.KERNEL), il = new File(imp, HostedKernelImport.HASHES);
        File k = new File(image, HostedKernelImport.KERNEL), l = new File(image, HostedKernelImport.HASHES);
        stopCheck(e);
        e.progress.step(KERNEL, -1, "Checking the kernel");
        String unusable = null;
        if (k.exists() || l.exists()) {
            unusable = kernelProblem(e, image);
            if (unusable == null) {
                // the one in the image folder is good (an earlier run, or a set copied in by hand): the import copies are not needed,
                // nor anything of the kernel job that an earlier run left (the user's kit tar in import/ stays: it is theirs)
                ik.delete();
                il.delete();
                imp.delete();
                dropKernelJob(e);
                e.progress.step(KERNEL, 100, "The kernel is in place");
                return;
            }
        }
        if (!ik.isFile()) {
            if (e.plan.kernelKit != null && e.kernelJob != null) {
                kernelFromKit(e, image);
                imp.delete();
                return;
            }
            throw new IOException(HostedKernelImport.neededText(imp, e.plan)
                    + (unusable == null ? "" : " (The kernel.kc that is in the image folder cannot be used: " + unusable + ")"));
        }
        long size = Math.max(1, ik.length());
        HostedKernelImport.Taken t = HostedKernelImport.take(ik, il.isFile() ? il : null, image, e.plan.chunk, e.plan.build,
                done -> e.progress.step(KERNEL, (int) Math.min(99, 100 * done / size), "Taking in the kernel"), e.cancelled);
        // (before the copies go: a kill in between leaves the record with the kernel it is of)
        recordOwnKernel(e.root, t.sha256);
        ik.delete();
        il.delete();
        imp.delete();
        dropKernelJob(e);
        e.progress.log("kernel.kc: " + t.size + " bytes, SHA-256 " + t.sha256 + (t.listChecked ? "; the hash list you brought matches" : ""));
        e.progress.step(KERNEL, 100, "The kernel is in place");
    }

    /** files/hosted27/kernel.own: beside the set, not in it (the set's files are listed) nor in setup/ (a Cancel empties that and keeps the kernel). */
    static File ownKernelFile(File root) {
        return new File(root, "kernel.own");
    }

    private static void recordOwnKernel(File root, String sha256) throws IOException {
        Files.write(ownKernelFile(root).toPath(), (sha256 + "\n").getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * The SHA-256 of the kernel the user brought and the kernel step took in, or null when there is no such record (a kernel
     * the phone made, or a set from before the record was kept). HostedCurrency compares it with the set's kernel: a set whose
     * kernel is this one is the user's own and no update replaces it.
     */
    static String ownKernel(File root) {
        File f = ownKernelFile(root);
        try {
            if (!f.isFile() || f.length() > 200) {
                return null;
            }
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim();
            return s.matches("[0-9a-f]{64}") ? s : null;
        } catch (IOException ex) {
            return null;
        }
    }

    /** What the kernel job leaves between runs: the unpacked kit, its tar and the checked result waiting to be taken in. Not the user's tar in import/. */
    static void dropKernelJob(Env e) {
        deleteTree(HostedKit.kernelDir(e.root));
        deleteTree(HostedKit.kernelTar(e.root));
        deleteTree(HostedKernelJob.made(e.root));
    }

    /**
     * The kernel made on this phone: the kernel kit (0-25 % of the step), the job (to 85 %), the checks, then taking it in (to 100 %;
     * the windows are HostedKernelJob.pct*). The kit folder stays after a failed job (the next run need not fetch it again) and goes with the
     * success. What the job made is checked against the pins and waits in setup/kernelmade until it is taken in: a stop or a kill while it is
     * taken in leaves it there, and the next run checks it again and takes it in without the kit or the job. A result that fails the pins goes at once.
     */
    private static void kernelFromKit(Env e, File image) throws IOException {
        kernelFromKit(e, image, true);
    }

    /**
     * As above into @image: the set's image folder (the setup's kernel step), or the stage of an update of a finished set, whose
     * own kernel must stay where it is until everything is made. @finish: the kernel is where it belongs, so the job's leftovers
     * go, the record of a brought kernel with them, and the step says it is done; an update passes false and drops them itself
     * once its files are in place (HostedUpdate), so that one that was stopped before that finds the checked kernel waiting.
     */
    static void kernelFromKit(Env e, File image, boolean finish) throws IOException {
        File made = HostedKernelJob.made(e.root);
        File mk = new File(made, HostedKernelImport.KERNEL), ml = new File(made, HostedKernelImport.HASHES);
        boolean checked = false;
        if (mk.isFile() && ml.isFile()) {
            e.progress.step(KERNEL, HostedKernelJob.pctCheck(0), "Checking the kernel made before");
            try {
                HostedKernelJob.checkPins(e.plan, mk, ml, p -> e.progress.step(KERNEL, HostedKernelJob.pctCheck(p), "Checking the kernel made before"),
                        e.cancelled);
                checked = true;
                e.progress.log("the kernel made by an earlier run is the pinned one: it is taken in without making it again");
            } catch (IOException ex) {
                if ("stopped".equals(ex.getMessage())) {
                    throw ex;
                }
                e.progress.log("what an earlier run left is not the pinned kernel (" + ex.getMessage() + "): it is made again");
            }
        }
        if (!checked) {
            deleteTree(made);
            made.mkdirs();
            try {
                HostedKit.run(e, HostedKit.kernel(e, 25));
                stopCheck(e);
                e.kernelJob.make(e, HostedKit.kernelDir(e.root), made);
                e.progress.step(KERNEL, HostedKernelJob.pctCheck(0), "Checking the kernel against what this build expects");
                HostedKernelJob.checkPins(e.plan, mk, ml,
                        p -> e.progress.step(KERNEL, HostedKernelJob.pctCheck(p), "Checking the kernel against what this build expects"), e.cancelled);
            } catch (IOException ex) {
                deleteTree(made);
                throw ex;
            }
        }
        long size = Math.max(1, mk.length());
        // (the copy and the list each count up from 0: the line shows the furthest it has been, never a step back)
        int[] shown = {HostedKernelJob.pctTake(0, size) - 1};
        HostedKernelImport.Taken t = HostedKernelImport.take(mk, ml, image, e.plan.chunk, e.plan.build, done -> {
            int pct = HostedKernelJob.pctTake(done, size);
            if (pct > shown[0]) {
                shown[0] = pct;
                e.progress.step(KERNEL, pct, "Taking in the kernel");
            }
        }, e.cancelled);
        e.progress.log("kernel.kc: " + t.size + " bytes, SHA-256 " + t.sha256 + "; made on this phone from Apple's kernelcache"
                + (t.listChecked ? ", its hash list matches" : ""));
        if (!finish) {
            return;
        }
        // the set's kernel is the phone's own make now, whatever was brought before
        ownKernelFile(e.root).delete();
        dropKernelJob(e);
        e.progress.step(KERNEL, 100, "The kernel is in place");
    }

    // -- manifest ---------------------------------------------------------------------------------------------

    /** A JSON object file as an ordered map (MiniJson's numbers), or an IOException saying which file is not one. */
    static Map<String, Object> readObject(File f) throws IOException {
        if (!f.isFile() || f.length() > (4 << 20)) {
            throw new IOException(f.getName() + " is missing or too big to be what the seed job reports");
        }
        Object o = MiniJson.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        if (!(o instanceof Map)) {
            throw new IOException(f.getName() + " is not a JSON object");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> en : ((Map<?, ?>) o).entrySet()) {
            out.put(String.valueOf(en.getKey()), en.getValue());
        }
        return out;
    }

    /** The files under @dir (not .part), as paths relative to @base with "/", in name order. */
    private static void listFiles(File base, File dir, List<File> out) {
        File[] all = dir.listFiles();
        if (all == null) {
            return;
        }
        Arrays.sort(all);
        for (File f : all) {
            if (f.isDirectory()) {
                listFiles(base, f, out);
            } else if (f.isFile() && !f.getName().endsWith(".part")) {
                out.add(f);
            }
        }
    }

    /** Bytes hashed so far across the files of the step, for one progress line. */
    private static final class Hashed {
        final Env e;
        final long total;
        long done, lastNs, lastHoldNs;

        Hashed(Env e, long total) {
            this.e = e;
            this.total = Math.max(1, total);
        }

        String sha256(File f) throws IOException {
            MessageDigest d;
            try {
                d = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException ex) {
                throw new IOException(ex);
            }
            byte[] buf = new byte[1 << 20];
            try (FileInputStream in = new FileInputStream(f)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    stopCheck(e);
                    d.update(buf, 0, n);
                    done += n;
                    long now = System.nanoTime();
                    if (now - lastNs > 500_000_000L) {
                        lastNs = now;
                        e.progress.step(MANIFEST, (int) Math.min(95, 95 * done / total), String.format(Locale.ROOT,
                                "Checking the files for the manifest: %s of %s GB", gb(done), gb(total)));
                    }
                    Runnable hold = e.hold;
                    if (hold != null && now - lastHoldNs > 2_000_000_000L) {
                        hold.run();
                        lastHoldNs = System.nanoTime();
                    }
                }
            }
            return HostedHashList.hex(d.digest());
        }

        HostedManifest.FileFact fact(File base, File f) throws IOException {
            String rel = base.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/');
            return new HostedManifest.FileFact(rel, f.length(), sha256(f));
        }
    }

    /**
     * image/manifest.json: written from the plan's constants and what the earlier steps made (data.seed, the kernel and its
     * list, the overlay, the seed job's seed.json and hook-info.json in setup/seed/), written the way Python's json.dumps
     * writes OneiOS's own (HostedManifest). Through manifest.json.part, then HostedImage.check must find the whole set.
     */
    static void manifest(Env e) throws IOException {
        HostedSetupPlan.ManifestPins pins = e.plan.needManifest();
        File image = image(e.root), seedDir = new File(e.root, "setup/seed");
        stopCheck(e);
        e.progress.step(MANIFEST, 0, "Reading the seed job's report");
        Map<String, Object> seedInfo = readObject(new File(seedDir, "seed.json")), hookInfo = readObject(new File(seedDir, "hook-info.json"));
        File seed = new File(image, pins.dataSeed), kernel = new File(image, pins.kernel), list = new File(image, pins.kernel + ".hashes");
        List<File> overlay = new ArrayList<>();
        listFiles(image, new File(image, "overlay"), overlay);
        long total = 0;
        List<File> all = new ArrayList<>(Arrays.asList(seed, kernel, list));
        all.addAll(overlay);
        for (File f : all) {
            if (!f.isFile()) {
                throw new IOException(image.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/')
                        + " is missing: an earlier step did not make it");
            }
            total += f.length();
        }
        Hashed h = new Hashed(e, total);
        HostedManifest.FileFact seedFact = h.fact(image, seed), kernelFact = h.fact(image, kernel), listFact = h.fact(image, list);
        List<HostedManifest.FileFact> overlayFacts = new ArrayList<>();
        for (File f : overlay) {
            overlayFacts.add(h.fact(image, f));
        }
        byte[] text = HostedManifest.build(e.plan, new HostedManifest.Facts(seedFact, seedInfo, kernelFact, listFact, overlayFacts, hookInfo));
        File out = new File(image, HostedImage.MANIFEST), part = new File(image, HostedImage.MANIFEST + ".part");
        try (FileOutputStream o = new FileOutputStream(part)) {
            o.write(text);
            o.getFD().sync();
        }
        Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        part.delete();
        HostedImage.Check c = HostedImage.check(image);
        if (!c.ok) {
            throw new IOException("The image set is not whole: " + c.problem);
        }
        e.progress.log("manifest.json: " + text.length + " bytes, " + c.files + " files, " + HostedImage.gb(c.bytes));
        e.progress.step(MANIFEST, 100, "The image set is whole (" + c.files + " files)");
    }

    /**
     * The manifest of the set as an update will leave it (HostedUpdate.run), written to @stage/manifest.json: made as manifest()
     * makes it, from this plan and the files as they will be, each taken from @stage (what the update made again, laid out as the
     * set is) when it is there and from the set when it is not. Nothing in the set is written.
     *
     * A seed that stays keeps the words the set's own manifest has for it: its entry's format, root and counts, and the whole
     * tweaks block (they name the hook that made that seed, and this plan's hook may be another). And it must still be the file
     * that manifest lists. The guest's kernel keeps the seed's SHA-256 in the Data store and starts the iPhone over (the store is
     * erased) when the set's seed is another one (OneiOS's oneios_hosted_data_seed), so a manifest with another seed hash is
     * never written over a seed that stays: the update stops instead. A seed the update made again brings its own reports,
     * from @stageKeep (seed.json, hook-info.json).
     */
    static void updateManifest(Env e, File stage, File stageKeep) throws IOException {
        HostedSetupPlan.ManifestPins pins = e.plan.needManifest();
        File image = image(e.root);
        stopCheck(e);
        e.progress.step(MANIFEST, 0, "Reading what the set is made of");
        boolean newSeed = new File(stage, pins.dataSeed).isFile(), newKernel = new File(stage, pins.kernel).isFile();
        File seedBase = newSeed ? stage : image, kernelBase = newKernel ? stage : image;
        File seed = new File(seedBase, pins.dataSeed), kernel = new File(kernelBase, pins.kernel), list = new File(kernelBase, pins.kernel + ".hashes");
        List<File> overlay = new ArrayList<>();
        listFiles(seedBase, new File(seedBase, "overlay"), overlay);
        long total = 0;
        for (File f : new File[] {seed, kernel, list}) {
            if (!f.isFile()) {
                throw new IOException(f.getName() + " is missing from " + (f.getParentFile().equals(image) ? "the image set" : "what the update made"));
            }
            total += f.length();
        }
        for (File f : overlay) {
            total += f.length();
        }
        Hashed h = new Hashed(e, total);
        HostedManifest.FileFact seedFact = h.fact(seedBase, seed), kernelFact = h.fact(kernelBase, kernel), listFact = h.fact(kernelBase, list);
        List<HostedManifest.FileFact> overlayFacts = new ArrayList<>();
        for (File f : overlay) {
            overlayFacts.add(h.fact(seedBase, f));
        }
        Map<String, Object> seedInfo, hookInfo, tweaks = null;
        if (newSeed) {
            seedInfo = readObject(new File(stageKeep, "seed.json"));
            hookInfo = readObject(new File(stageKeep, "hook-info.json"));
        } else {
            HostedCurrency.SetFacts old = HostedCurrency.read(image);
            if (old.problem != null || old.seed == null || old.seedInfo == null || old.tweaks == null) {
                throw new IOException("The set's own manifest does not say what its Data seed is ("
                        + (old.problem != null ? old.problem : "no usable entry for the seed or its hook")
                        + "): the update cannot keep that seed, and nothing was changed");
            }
            if (old.seed.size != seedFact.size || !old.seed.sha256.equals(seedFact.sha256)) {
                throw new IOException("data.seed is not the file the set's manifest lists (" + seedFact.size + " bytes, SHA-256 "
                        + seedFact.sha256.substring(0, 16) + "...; listed " + old.seed.size + " bytes, " + old.seed.sha256.substring(0, 16)
                        + "...): nothing was changed. iOS 27 starts an iPhone over when its seed is another one.");
            }
            seedInfo = old.seedInfo;
            tweaks = old.tweaks;
            hookInfo = null;
            Object info = tweaks.get("info");
            if (info instanceof Map) {
                hookInfo = new LinkedHashMap<>();
                for (Map.Entry<?, ?> en : ((Map<?, ?>) info).entrySet()) {
                    hookInfo.put(String.valueOf(en.getKey()), en.getValue());
                }
            }
        }
        byte[] text = HostedManifest.build(e.plan,
                new HostedManifest.Facts(seedFact, seedInfo, kernelFact, listFact, overlayFacts, hookInfo, tweaks));
        File out = new File(stage, HostedImage.MANIFEST), part = new File(stage, HostedImage.MANIFEST + ".part");
        try (FileOutputStream o = new FileOutputStream(part)) {
            o.write(text);
            o.getFD().sync();
        }
        Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        e.progress.log("the updated manifest.json: " + text.length + " bytes; kernel SHA-256 " + kernelFact.sha256 + (newKernel ? " (made again)" : " (kept)")
                + ", seed SHA-256 " + seedFact.sha256 + (newSeed ? " (made again)" : " (kept)"));
        e.progress.step(MANIFEST, 96, "The new manifest is written");
    }
}

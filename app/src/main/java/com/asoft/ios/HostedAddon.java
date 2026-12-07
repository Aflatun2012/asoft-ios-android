package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * This version's GPU plug-in for iOS 27, laid beside the kernel without touching the Data seed. The engine reads two
 * optional side files beside kernel.kc: kernel.kc.gpuaddon, a plug-in bundle the guest's kernel mounts instead of the one in
 * the Data seed, and kernel.kc.gpuaddon.cdhashes, a text with one line per code file of it (its 40 digit CDHash, a space,
 * the file's name) that the engine trusts for that boot. An add-on without its list is handed over untrusted and the plug-in
 * then fails to load, so the list is always put there first.
 *
 * Why the app lays them and the seed does not carry them: a changed Data seed erases the iPhone data of everyone who has a
 * store (HostedStoreSeed). The plug-in has to be able to change with an app update alone. runtime.json pins it ("gpu_addon":
 * size, SHA-256 and the CDHash list). Where its bytes come from is the kits' rule: a debug build carries it as an asset
 * (app/src/debug/assets/hosted, git-ignored, pull-gpuaddon.sh); a release does not (it is 12 MB and holds GPL and LGPL code), it
 * downloads the file from the release that setup/hosted27.json ("gpuAddon": url, size, SHA-256) names, checks size and SHA-256,
 * and only then lays it. Unlike a kernel kit, a plug-in that cannot be had never stops a start: iOS 27 then starts with the
 * plug-in of its seed, as it did before this one existed (a pending kit makes the set wait for its Update; this does not).
 *
 * The core (Pins, parse, downloadUrl, listText, state, lay, fetch, obtain, stampPart) has no Android classes, so the JVM tests
 * run it (HostedAddonTest); ensure() is the phone's side.
 */
final class HostedAddon {
    private HostedAddon() {}

    /** The names beside the kernel (the engine reads them from there). */
    static final String ADDON = "kernel.kc.gpuaddon";
    static final String LIST = "kernel.kc.gpuaddon.cdhashes";
    /** Where a debug build carries the add-on, as an asset (a release has none). */
    static final String ASSET = "hosted/kernel.kc.gpuaddon";
    /** The words of the download's errors (HostedKit.open: a 404 is "not published yet"). */
    static final String NOUN = "iOS 27 GPU plug-in", NOT_PUBLISHED = "The iOS 27 GPU plug-in is not published yet",
            NOT_PUBLISHED_TAIL = " This build knows where it will be, but nobody has uploaded it yet.";

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern CDHASH = Pattern.compile("[0-9a-f]{40}");

    /** One code file of the plug-in: its CDHash and its name inside the bundle. */
    static final class Entry {
        final String cdhash;
        final String name;

        Entry(String cdhash, String name) {
            this.cdhash = cdhash;
            this.name = name;
        }
    }

    /** What runtime.json pins for the add-on, or why the entry cannot be used (then nothing else is set). */
    static final class Pins {
        /** Words for the log; null when the entry is whole. */
        final String problem;
        final long size;
        final String sha256;
        final List<Entry> entries;

        Pins(String problem, long size, String sha256, List<Entry> entries) {
            this.problem = problem;
            this.size = size;
            this.sha256 = sha256;
            this.entries = entries;
        }

        static Pins problem(String why) {
            return new Pins(why, 0, "", Collections.<Entry>emptyList());
        }
    }

    /**
     * The "gpu_addon" entry of runtime.json: null when there is none (or runtime.json cannot be read: the engine check
     * refuses that on its own); Pins with a problem when it is there and wrong. A wrong entry never lays anything: a list
     * that trusts a hash nobody checked would make the engine trust whatever file has it.
     */
    static Pins parse(String runtimeJson) {
        Object root = MiniJson.parse(runtimeJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("gpu_addon") : null;
        if (e == null) {
            return null;
        }
        if (!(e instanceof Map)) {
            return Pins.problem("gpu_addon is not an object");
        }
        Map<?, ?> m = (Map<?, ?>) e;
        if (!ADDON.equals(MiniJson.str(m, "file"))) {
            return Pins.problem("gpu_addon names the file \"" + MiniJson.str(m, "file") + "\", not " + ADDON);
        }
        Object sz = m.get("size");
        if (!(sz instanceof Double) || (Double) sz < 1 || (Double) sz != Math.rint((Double) sz) || (Double) sz > 1e15) {
            return Pins.problem("gpu_addon's size is not a whole number of bytes, 1 or more");
        }
        String sha = MiniJson.str(m, "sha256");
        if (!SHA256.matcher(sha).matches()) {
            return Pins.problem("gpu_addon's sha256 is not 64 lower-case hex digits");
        }
        Object list = m.get("cdhashes");
        if (!(list instanceof List) || ((List<?>) list).isEmpty()) {
            return Pins.problem("gpu_addon lists no CDHash");
        }
        List<Entry> entries = new ArrayList<>();
        for (Object o : (List<?>) list) {
            if (!(o instanceof Map)) {
                return Pins.problem("a gpu_addon cdhashes entry is not an object");
            }
            Map<?, ?> c = (Map<?, ?>) o;
            String h = MiniJson.str(c, "cdhash");
            String name = MiniJson.str(c, "name");
            if (!CDHASH.matcher(h).matches()) {
                return Pins.problem("a gpu_addon CDHash is not 40 lower-case hex digits");
            }
            String bad = nameProblem(name);
            if (bad != null) {
                return Pins.problem("a gpu_addon file name " + bad);
            }
            entries.add(new Entry(h, name));
        }
        return new Pins(null, (long) (double) (Double) sz, sha, Collections.unmodifiableList(entries));
    }

    /** Why @name cannot go on a line of the list (the engine reads it up to the line's end); null when it can. */
    private static String nameProblem(String name) {
        if (name.isEmpty()) {
            return "is empty";
        }
        if (name.charAt(0) == ' ' || name.charAt(name.length() - 1) == ' ') {
            return "starts or ends with a space";
        }
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 0x20 || ch == 0x7f) {
                return "has a control character or a line break";
            }
        }
        return null;
    }

    /**
     * Where a release gets the add-on: the "gpuAddon" entry of setup/hosted27.json (@hostedJson), which pins the same size and
     * SHA-256 as runtime.json's "gpu_addon" (@p). IOException with the reason when the entry is missing, is not an http(s)
     * address, or pins another file than @p (then nothing is downloaded: the bytes would be refused anyway).
     */
    static String downloadUrl(String hostedJson, Pins p) throws IOException {
        Object root = MiniJson.parse(hostedJson);
        Object e = root instanceof Map ? ((Map<?, ?>) root).get("gpuAddon") : null;
        if (!(e instanceof Map)) {
            throw new IOException("setup/hosted27.json has no \"gpuAddon\" entry");
        }
        Map<?, ?> m = (Map<?, ?>) e;
        String url = MiniJson.str(m, "url");
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw new IOException("hosted27.json's gpuAddon url \"" + url + "\" is not an http(s) address");
        }
        Object sz = m.get("size");
        if (!(sz instanceof Double) || (Double) sz != p.size || !p.sha256.equals(MiniJson.str(m, "sha256"))) {
            throw new IOException("hosted27.json's gpuAddon pins another file than runtime.json's gpu_addon");
        }
        return url;
    }

    /** The list file's text: {@code <CDHash> <name>} and an LF for each entry, in the order runtime.json has them. */
    static String listText(Pins p) {
        StringBuilder b = new StringBuilder();
        for (Entry e : p.entries) {
            b.append(e.cdhash).append(' ').append(e.name).append('\n');
        }
        return b.toString();
    }

    /** CURRENT: both files there and as pinned. ABSENT: neither. OTHER: anything else (one of them, or other bytes). */
    enum State { CURRENT, ABSENT, OTHER }

    static State state(File imageDir, Pins p) {
        File a = new File(imageDir, ADDON), l = new File(imageDir, LIST);
        boolean hasA = a.exists(), hasL = l.exists();
        if (!hasA && !hasL) {
            return State.ABSENT;
        }
        if (!hasA || !hasL || !a.isFile() || !l.isFile() || a.length() != p.size) {
            return State.OTHER;
        }
        try {
            if (!java.util.Arrays.equals(Files.readAllBytes(l.toPath()), listText(p).getBytes(StandardCharsets.UTF_8))) {
                return State.OTHER;
            }
        } catch (IOException e) {
            return State.OTHER;
        }
        String got = HostedRun.sha256(a);
        return got != null && got.equals(p.sha256) ? State.CURRENT : State.OTHER;
    }

    /** Where the add-on's bytes come from (an asset on the phone, a file or a fake in the tests). */
    interface Source {
        InputStream open() throws IOException;
    }

    /**
     * Puts the pinned add-on and its list beside the kernel; true when it laid them, false when there was nothing to do
     * (no kernel.kc in @imageDir, no @source, or the two files are already as pinned). Every file is made in @tmpDir, not in
     * the image folder, and goes into place by one atomic rename (both folders are under the app's files folder, one file
     * system): the setup's verify walk reports a *.part file in the image folder as an unfinished step, and the engine must
     * never see half a file. The order matters: a stale add-on goes first (it must not meet the new list), then the list,
     * then the add-on. The engine takes an add-on without a list as untrusted, but a list without an add-on is ignored, so
     * a stop between the two renames leaves nothing that is wrong. The bytes are checked against the pins before the add-on
     * is named: another file than the pinned one is an IOException and no add-on.
     */
    static boolean lay(File imageDir, File tmpDir, Pins p, Source source) throws IOException {
        if (p == null || p.problem != null || source == null || !new File(imageDir, HostedKernelImport.KERNEL).isFile()) {
            return false;
        }
        if (state(imageDir, p) == State.CURRENT) {
            return false;
        }
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs() && !tmpDir.isDirectory()) {
            throw new IOException("the folder " + tmpDir.getPath() + " cannot be made");
        }
        File addon = new File(imageDir, ADDON), list = new File(imageDir, LIST);
        File tmpList = new File(tmpDir, LIST + ".tmp"), tmpAddon = new File(tmpDir, ADDON + ".tmp");
        try {
            if (addon.exists() && !addon.delete()) {
                throw new IOException(addon.getPath() + " cannot be removed");
            }
            try (FileOutputStream out = new FileOutputStream(tmpList)) {
                out.write(listText(p).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            move(tmpList, list);
            copyChecked(source, tmpAddon, p);
            move(tmpAddon, addon);
            return true;
        } finally {
            tmpList.delete();
            tmpAddon.delete();
        }
    }

    /**
     * @source's bytes into @to, which must be the pinned file: one byte more than pinned is enough to know it is not, and a
     * short stream is not either. IOException otherwise (the caller deletes @to).
     */
    private static void copyChecked(Source source, File to, Pins p) throws IOException {
        long n = 0;
        String got;
        try (InputStream in = source.open(); FileOutputStream out = new FileOutputStream(to)) {
            if (in == null) {
                throw new IOException("the add-on cannot be read");
            }
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int r;
            while (n <= p.size && (r = in.read(buf, 0, (int) Math.min(buf.length, p.size + 1 - n))) > 0) {
                d.update(buf, 0, r);
                out.write(buf, 0, r);
                n += r;
            }
            out.getFD().sync();
            got = hex(d.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("no SHA-256: " + e.getMessage());
        }
        if (n != p.size || !got.equals(p.sha256)) {
            throw new IOException("the add-on is not the pinned one: its SHA-256 is " + got.substring(0, 8) + " (" + n
                    + " bytes), runtime.json records " + p.sha256.substring(0, 8) + " (" + p.size + " bytes)");
        }
    }

    /**
     * The add-on from @net (a download) into a file of @tmpDir, size and SHA-256 checked as pinned before anything is
     * named after it; a short, long or other file is deleted and an IOException. The caller lays the file (lay) and deletes it.
     */
    static File fetch(File tmpDir, Pins p, Source net) throws IOException {
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs() && !tmpDir.isDirectory()) {
            throw new IOException("the folder " + tmpDir.getPath() + " cannot be made");
        }
        File got = new File(tmpDir, ADDON + ".download");
        try {
            copyChecked(net, got, p);
        } catch (IOException | RuntimeException e) {
            got.delete();
            throw e instanceof IOException ? (IOException) e : new IOException(String.valueOf(e));
        }
        return got;
    }

    /** What obtain() did. */
    enum Result {
        /** Nothing to do: no kernel in the set, or the pins are no good. */
        NOTHING,
        /** Both files were already as pinned. */
        IN_PLACE,
        /** Laid now. */
        LAID,
        /** Wanted but not had: no source, or the download failed (the files beside the kernel are as they were). */
        UNAVAILABLE
    }

    /**
     * What a start does about the add-on: nothing when there is no kernel or the files are as pinned; else it takes the build's
     * own copy (@asset, a debug build's) when there is one, otherwise downloads (@net), and lays what it has (lay). A wrong
     * @asset is an IOException, as in lay (a build made wrong). A download that cannot be had, or is not the pinned file, is never
     * an exception: the reason goes to @log, the files beside the kernel stay as they were (an older plug-in of the user's
     * set stays too) and the result is UNAVAILABLE, so that iOS 27 starts with what it has. Only a failure to write into the
     * image folder after a good download is an IOException.
     */
    static Result obtain(File imageDir, File tmpDir, Pins p, Source asset, Source net, java.util.function.Consumer<String> log)
            throws IOException {
        if (p == null || p.problem != null || !new File(imageDir, HostedKernelImport.KERNEL).isFile()) {
            return Result.NOTHING;
        }
        if (state(imageDir, p) == State.CURRENT) {
            return Result.IN_PLACE;
        }
        if (asset != null) {
            return lay(imageDir, tmpDir, p, asset) ? Result.LAID : Result.IN_PLACE;
        }
        if (net == null) {
            return Result.UNAVAILABLE;
        }
        File got;
        try {
            got = fetch(tmpDir, p, net);
        } catch (IOException e) {
            log.accept(e.getMessage());
            return Result.UNAVAILABLE;
        }
        try {
            return lay(imageDir, tmpDir, p, () -> new java.io.FileInputStream(got)) ? Result.LAID : Result.IN_PLACE;
        } finally {
            got.delete();
        }
    }

    private static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format(Locale.ROOT, "%02x", x));
        }
        return s.toString();
    }

    /**
     * What the two files are, for the marker of the image set (RootedRuntime.imageStamp): {@code addon length:addon
     * mtime:list length:list mtime}, a "-" for each number of a missing file. Root lists the image folder once and refuses
     * a start when the folder holds a file its lists do not name, so root must list again when these change.
     */
    static String stampPart(File imageDir) {
        return part(new File(imageDir, ADDON)) + ":" + part(new File(imageDir, LIST));
    }

    private static String part(File f) {
        return f.isFile() ? f.length() + ":" + f.lastModified() : "-:-";
    }

    // ---- Android part

    /** Where the temporary files wait: a folder of its own under the hosted root, emptied at each call. */
    static File tmpDir(File hostedRoot) {
        return new File(hostedRoot, "addon-tmp");
    }

    /**
     * Lays this version's add-on beside the kernel of the image set, as far as it should: true when it laid it now. Not on
     * the UI thread (it reads 12 MB, copies them when it lays, and downloads them in a release). IOException: the add-on could
     * not be laid; the caller refuses the start with the words. A plug-in that cannot be fetched is no IOException (obtain).
     *
     * Only for a set that does not wait for an update (PhoneSetupHosted.updateState needs none): an add-on of this build
     * beside an older kernel was never run together, and a set the user starts without the update (waive) is to keep exactly
     * what it has. The update makes the kernel this build pins; the next start then lays the add-on.
     */
    static boolean ensure(Context c) throws IOException {
        Pins pins = parse(HostedRun.runtimeJson(c));
        if (pins == null) {
            AppLog.note(c, "hosted: gpu add-on: runtime.json records none");
            return false;
        }
        if (pins.problem != null) {
            AppLog.note(c, "hosted: gpu add-on: not laid, the pins are malformed: " + pins.problem);
            return false;
        }
        File root = HostedRun.root(c);
        File image = HostedRun.image(root);
        if (!new File(image, HostedKernelImport.KERNEL).isFile()) {
            AppLog.note(c, "hosted: gpu add-on: no kernel in the image set, nothing laid");
            return false;
        }
        if (PhoneSetupHosted.updateState(c).needed()) {
            AppLog.note(c, "hosted: gpu add-on: the set waits for its update (or starts without it), left as it is");
            return false;
        }
        if (state(image, pins) == State.CURRENT) {
            AppLog.note(c, "hosted: gpu add-on: already in place");
            return false;
        }
        File tmp = tmpDir(root);
        HostedSetupCore.deleteTree(tmp);
        InputStream asset = openAsset(c);
        try {
            Source own = asset == null ? null : () -> asset;
            Source net = null;
            if (own == null) {
                try (InputStream s = c.getAssets().open("setup/hosted27.json")) {
                    String url = downloadUrl(new String(Io.readAll(s), StandardCharsets.UTF_8), pins);
                    AppLog.note(c, "hosted: gpu add-on: this build carries none, fetching it (" + pins.size + " bytes) from " + url);
                    net = () -> HostedKit.open(url, NOUN, NOT_PUBLISHED, NOT_PUBLISHED_TAIL);
                } catch (IOException | RuntimeException e) {
                    AppLog.note(c, "hosted: gpu add-on: not fetched: " + e.getMessage());
                }
            }
            Result r = obtain(image, tmp, pins, own, net, why -> AppLog.note(c,
                    "hosted: gpu add-on: not fetched, iOS 27 starts with the plug-in of its seed: " + why));
            AppLog.note(c, r == Result.LAID ? "hosted: gpu add-on: laid beside the kernel (" + pins.size + " bytes, SHA-256 "
                    + pins.sha256.substring(0, 8) + ", " + pins.entries.size() + " CDHashes)"
                    : r == Result.UNAVAILABLE ? "hosted: gpu add-on: not had, nothing laid" : "hosted: gpu add-on: already in place");
            return r == Result.LAID;
        } finally {
            HostedSetupCore.deleteTree(tmp);
            if (asset != null) {
                try {
                    asset.close();
                } catch (IOException ignored) {
                    // nothing left to do with it
                }
            }
        }
    }

    /** This build's own copy of the add-on (a debug build's), open; null when it carries none. */
    private static InputStream openAsset(Context c) {
        try {
            return c.getAssets().open(ASSET);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Whether this build carries an add-on that ensure() would lay now but has not: pins whole, the asset there, a kernel in
     * the set, no update to wait for, and the files not as pinned. The rooted start asks it instead of laying (see RootedJob).
     * Only the build's own copy counts: a release has to download it, which a start must not wait for (the network may be
     * out, and Set up cannot be asked to do what it cannot), so for a release this is false and the rooted Set up (or a start
     * without root) lays it when it can.
     */
    static boolean waiting(Context c) {
        Pins pins = parse(HostedRun.runtimeJson(c));
        if (pins == null || pins.problem != null) {
            return false;
        }
        File image = HostedRun.image(HostedRun.root(c));
        if (!new File(image, HostedKernelImport.KERNEL).isFile()) {
            return false;
        }
        try (InputStream ignored = c.getAssets().open(ASSET)) {
            return !PhoneSetupHosted.updateState(c).needed() && state(image, pins) != State.CURRENT;
        } catch (IOException e) {
            return false;
        }
    }
}

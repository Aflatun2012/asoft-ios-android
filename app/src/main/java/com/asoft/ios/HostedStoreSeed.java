package com.asoft.ios;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Which Data seed iOS 27's Data store was started from, kept beside the store, so that no start erases the iPhone without a word.
 *
 * The guest's kernel writes the SHA-256 of the image set's Data seed into the store itself (/private/var/.oneios-seed) the
 * first time it unpacks the seed, and at every later start compares it with the hash of data.seed in the set's manifest.json
 * (OneiOS's kernel patch 0004, oneios_hosted_data_seed). Another hash: the first 64 MiB of the store are zeroed and the guest
 * restarts into a first start: the user's whole iOS 27 is gone. The app cannot read that marker (the store is an APFS image), so
 * it keeps its own copy of what the marker holds: the record, run/data/data.img.seed, one line of text.
 *
 * Where it is written: at a start, right before the engine is spawned (HostedService, RootedJob.startIos), and nowhere else. A
 * start is the one moment the store and the set's seed meet: after it, the marker in the store is the set's seed, whether the
 * kernel kept the store or started it over with that seed. It goes with the store: Erase (HostedData.erase) deletes it, and so
 * does making a new store (HostedData.create). An update of the set (HostedUpdate), Remove and Set up leave it alone: they
 * never touch run/.
 *
 * What a store without a record counts as: a store the app did not see start (made by a build from before this record, or
 * brought in by hand). Its marker is unknown, and neither guess is safe: "the set's seed" would let a set made again before this
 * build (the case that erased stores) through, "always another" would ask for every old store whose set never changed. What the
 * app does see is the age of the files. A store that was last written after the set's data.seed was put in place has been started
 * from this seed (a start that finds another seed erases the store and makes a new one, so what survives is the set's, or it
 * was made after the seed): ADOPT, the first start writes the record. A seed that is newer than the store (the set was made
 * again after the iPhone's last run), or a time the app cannot read, is UNKNOWN: the start asks, and offers to go on at the
 * user's risk. The one way this guess is wrong in the unsafe direction is a data.seed copied in by hand with an old file time
 * over a store of another seed.
 *
 * No Android classes: HostedStoreSeedTest runs it on a PC JVM. HostedSeedAsk is the dialog; the starts only ask refusal().
 */
final class HostedStoreSeed {
    private HostedStoreSeed() {}

    /** The record, in the Data folder beside data.img (xnuhost reads no other file there than its own: data.img, the lock, the chip id). */
    static final String RECORD = "data.img.seed";
    /** The record is written under this name and renamed, so that a kill leaves the old record or the new one, never half of one. */
    static final String RECORD_NEW = "data.img.seed.new";
    private static final String HEAD = "asoft hosted27 data seed 1";

    enum Verdict {
        /** No store is there: a start makes one and the kernel unpacks the set's seed into it. */
        NO_STORE,
        /** The store was started from the seed the set has. */
        SAME,
        /** No record, and the store was last written after the set's seed was put in place: the set's seed is the store's. */
        ADOPT,
        /** The set names no seed hash the app can read (the engine cannot load such a set either): nothing to compare. */
        NO_SEED,
        /** No record, and the seed is newer than the store (or a time cannot be read): the app cannot tell. */
        UNKNOWN,
        /** The store was started from another seed than the set has: the next start erases it. */
        ERASES
    }

    /** What the rule found, with the facts it was decided on. */
    static final class Finding {
        final Verdict verdict;
        /** SHA-256 (lower case hex) of the set's data.seed as manifest.json lists it; null when none is readable. */
        final String setSeed;
        /** What the record says; null when there is none, or none that can be read. */
        final String recorded;
        /** Last-modified times (epoch ms) of the set's data.seed and the store; 0 when not there or not readable. */
        final long seedMs, storeMs;

        Finding(Verdict verdict, String setSeed, String recorded, long seedMs, long storeMs) {
            this.verdict = verdict;
            this.setSeed = setSeed;
            this.recorded = recorded;
            this.seedMs = seedMs;
            this.storeMs = storeMs;
        }

        /** A start may go on without a word. */
        boolean passes() {
            return verdict != Verdict.ERASES && verdict != Verdict.UNKNOWN;
        }

        /** A start must ask first. */
        boolean asks() {
            return !passes();
        }

        /** One line for the app's log. */
        String line() {
            return verdict + " (set's seed " + shortHash(setSeed) + ", record " + (recorded == null ? "none" : shortHash(recorded))
                    + ", seed file " + seedMs + ", store " + storeMs + ")";
        }
    }

    static String shortHash(String sha) {
        return sha == null ? "none" : sha.length() < 12 ? sha : sha.substring(0, 12) + "...";
    }

    // -- the rule -----------------------------------------------------------------------------------------------

    /**
     * The rule, pure. @setSeed: the set's data.seed hash (null: unreadable). @recorded: the record (null: none). @storeThere: a
     * Data store (data.img) is there. @seedMs, @storeMs: the last-modified times of the set's data.seed and of the store (0:
     * unknown), which only matter when there is no record.
     */
    static Finding decide(String setSeed, String recorded, boolean storeThere, long seedMs, long storeMs) {
        Verdict v;
        if (!storeThere) {
            v = Verdict.NO_STORE;
        } else if (setSeed == null) {
            v = Verdict.NO_SEED;
        } else if (recorded != null) {
            v = recorded.equalsIgnoreCase(setSeed) ? Verdict.SAME : Verdict.ERASES;
        } else if (seedMs > 0 && storeMs > 0 && seedMs <= storeMs) {
            v = Verdict.ADOPT;
        } else {
            v = Verdict.UNKNOWN;
        }
        return new Finding(v, setSeed, recorded, seedMs, storeMs);
    }

    // -- reading the set ----------------------------------------------------------------------------------------

    private static boolean hex64(String s) {
        if (s == null || s.length() != 64) {
            return false;
        }
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f') && !(c >= 'A' && c <= 'F')) {
                return false;
            }
        }
        return true;
    }

    /** The manifest's entry of the Data seed: its path and its SHA-256 as the engine prints it (lower case); null when none is usable. */
    private static String[] seedEntry(File imageDir) {
        File mf = new File(imageDir, HostedImage.MANIFEST);
        try {
            if (!mf.isFile() || mf.length() > (4 << 20)) {
                return null;
            }
            Object root = MiniJson.parse(new String(Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8));
            Object list = root instanceof Map ? ((Map<?, ?>) root).get("files") : null;
            if (!(list instanceof List)) {
                return null;
            }
            for (Object o : (List<?>) list) {
                if (o instanceof Map && "data-seed".equals(MiniJson.str((Map<?, ?>) o, "role"))) {
                    String path = MiniJson.str((Map<?, ?>) o, "path"), sha = MiniJson.str((Map<?, ?>) o, "sha256");
                    return HostedImage.safePath(path) && hex64(sha) ? new String[] {path, sha.toLowerCase(Locale.ROOT)} : null;
                }
            }
        } catch (IOException | RuntimeException e) {
            // an unreadable manifest: the start's own checks refuse the set
        }
        return null;
    }

    /** The SHA-256 of the Data seed the set in @imageDir lists (what the guest compares its marker with); null when unreadable. */
    static String setSeed(File imageDir) {
        String[] e = seedEntry(imageDir);
        return e == null ? null : e[1];
    }

    // -- the record ---------------------------------------------------------------------------------------------

    static File record(File dataDir) {
        return new File(dataDir, RECORD);
    }

    /** The seed hash the record names (lower case); null when there is no record or it is not one this app wrote. */
    static String recorded(File dataDir) {
        File f = record(dataDir);
        try {
            if (!f.isFile() || f.length() > 200) {
                return null;
            }
            String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).split("\n", -1);
            if (lines.length < 2 || !HEAD.equals(lines[0]) || !hex64(lines[1]) || !(lines.length == 2 || lines.length == 3 && lines[2].isEmpty())) {
                return null;
            }
            return lines[1].toLowerCase(Locale.ROOT);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Writes the record: the Data folder is made if it is not there; a kill leaves the old record or the new one. */
    static void write(File dataDir, String sha256) throws IOException {
        if (!hex64(sha256)) {
            throw new IOException("a seed hash must be 64 hex digits");
        }
        if (!dataDir.isDirectory() && !dataDir.mkdirs() && !dataDir.isDirectory()) {
            throw new IOException("the Data store's folder could not be made");
        }
        File fresh = new File(dataDir, RECORD_NEW);
        try (FileOutputStream o = new FileOutputStream(fresh)) {
            o.write((HEAD + "\n" + sha256.toLowerCase(Locale.ROOT) + "\n").getBytes(StandardCharsets.US_ASCII));
            o.getFD().sync();
        } catch (IOException e) {
            fresh.delete();
            throw e;
        }
        try {
            Files.move(fresh.toPath(), record(dataDir).toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            fresh.delete();
            throw e;
        }
    }

    /** Deletes the record (and a half-written one): the store it described is gone. Best effort; true when none is left. */
    static boolean forget(File dataDir) {
        boolean gone = true;
        for (File f : new File[] {record(dataDir), new File(dataDir, RECORD_NEW)}) {
            if (f.exists() && !f.delete() && f.exists()) {
                gone = false;
            }
        }
        return gone;
    }

    // -- what the starts ask and do -----------------------------------------------------------------------------

    /** The rule applied to the set and the store under @root (files/hosted27): reads one manifest, one record and two file times. */
    static Finding check(File root) {
        File image = HostedRun.image(root), data = HostedRun.data(root), store = HostedData.store(data);
        String[] e = seedEntry(image);
        boolean there = store.isFile();
        return decide(e == null ? null : e[1], recorded(data), there, e == null ? 0 : new File(image, e[0]).lastModified(),
                there ? store.lastModified() : 0);
    }

    /** Why a start must not go on silently (the words for an adb-driven start and a stale screen); null when it may. */
    static String startRefusal(File root) {
        Finding f = check(root);
        return f.passes() ? null : refusal(f);
    }

    /**
     * Written right before the engine is spawned, after the store is there (HostedData.create): the record becomes the set's
     * seed, because after this start the marker in the store is that seed, kept or started over. Returns a line for the app's log.
     * A record that cannot be written does not stop the start (the next start falls back on the file times).
     */
    static String started(File root) {
        File data = HostedRun.data(root);
        String set = setSeed(HostedRun.image(root));
        if (set == null) {
            return "the set names no readable seed hash: no record kept";
        }
        if (set.equals(recorded(data))) {
            return "the record is the set's seed " + shortHash(set);
        }
        try {
            write(data, set);
            return "recorded the set's seed " + shortHash(set) + " for the store";
        } catch (IOException e) {
            return "the record of the set's seed " + shortHash(set) + " could not be written: " + e.getMessage();
        }
    }

    // -- the words ----------------------------------------------------------------------------------------------

    static final String ERASES_TITLE = "iOS 27 would start this iPhone over";
    static final String UNKNOWN_TITLE = "iOS 27 may start this iPhone over";
    /** The dialog's buttons: the erase is the user's act, and the safe choice is always there. */
    static final String ERASE_AND_START = "Erase and start", LEAVE = "Leave it", START_ANYWAY = "Start", NOT_NOW = "Not now";

    private static String data(long storeBytes) {
        return storeBytes > 0 ? " (" + HostedData.size(storeBytes) + " of data)" : "";
    }

    /** The dialog's text for a store that would be erased. @storeBytes: what it takes on the phone, 0 when not known. */
    static String erasesText(long storeBytes) {
        return "This iPhone" + data(storeBytes) + " was started from other files than the ones iOS 27's set has now: the set was made again. "
                + "iOS 27 compares them at every start, and when they differ it erases the iPhone's data and starts as new: its settings, "
                + "accounts and everything downloaded inside iOS.\n\n"
                + "Erase it yourself now and iOS 27 starts as new, or leave things as they are: then nothing starts and the iPhone's data "
                + "stays on this phone, untouched.";
    }

    /** The dialog's text for a store whose files the app cannot tell. */
    static String unknownText(long storeBytes) {
        return "The app cannot tell which files this iPhone" + data(storeBytes) + " was started from: it was made before the app kept a "
                + "note of that, and iOS 27's set was made after it. iOS 27 compares those files at every start, and when they differ it "
                + "erases the iPhone's data and starts as new.\n\n"
                + "Start it and take the chance (if the files are the same, nothing is lost), erase it yourself and start as new, or "
                + "leave things as they are: then nothing starts and the data stays untouched.";
    }

    /** The home panel's line while a start would ask. */
    static String panelLine(Finding f) {
        return f.verdict == Verdict.ERASES
                ? "iOS 27 would start your iPhone over at the next start and erase its data: it was started from other files than the "
                        + "set has now. Start asks first."
                : "The app cannot tell whether iOS 27 would start your iPhone over: it does not know which files it was started from. "
                        + "Start asks first.";
    }

    /** Why a start that nobody asked first does not go on (an adb-driven start, a screen that was not up to date). */
    static String refusal(Finding f) {
        return (f.verdict == Verdict.ERASES
                ? "iOS 27 would start the iPhone over and erase its data: it was started from other files than the set has now. "
                : "iOS 27 may start the iPhone over and erase its data: the app cannot tell which files it was started from. ")
                + "Its panel on the home screen asks what to do.";
    }

    /**
     * The Remove dialog's text. @size: what the set takes ("17.9 GB"); @storeBytes: what the Data store takes, 0 when there is
     * none. Remove deletes the set, and with it the files the iPhone was started from.
     */
    static String removeText(String size, boolean storeThere, long storeBytes) {
        if (!storeThere) {
            return "The image set (" + size + ") is deleted from this phone. There is no iPhone data on it. "
                    + "Set up makes the set again from Apple's servers.";
        }
        return "The image set (" + size + ") is deleted from this phone. The iPhone" + data(storeBytes) + " stays, but the files it was "
                + "started from go with the set. Set up makes the set again from Apple's servers, and if it makes other files than these, "
                + "iOS 27 would start the iPhone over and erase its data: the app asks you first, and you can leave it.";
    }

    /** The Set up page's line while an iPhone's data is on the phone and the set is not. */
    static String setupNote(long storeBytes) {
        return "An iPhone" + data(storeBytes) + " is still on this phone. If the set made now has other files than the ones it was started "
                + "from, iOS 27 would start it over and erase its data: the app asks you before such a start, and you can leave it.";
    }
}

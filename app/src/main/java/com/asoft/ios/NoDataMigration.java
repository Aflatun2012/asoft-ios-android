package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * iOS 26's setup without its DataMigration boot, the PC installer's -NoDataMigration (asoft-ios root26-nodm.py,
 * notes/handover-2026-11-30/nodm.md). The apps step's helper job writes the state DataMigration would leave
 * (LastSystemVersion in com.apple.migration, LastMigratedBuild in the two MCMeta.plist files profiled made), so the
 * second boot (PhoneSetup26.iosWallpaper) only starts iOS and lets PosterBoard make the wallpaper.
 *
 * A switch in Set up's iOS 26 details (DEFAULT when never touched). The apps step reads it once and records what it wrote
 * into the disk (RECORD, files/setup/a26/phone/): a disk that has the seed keeps it, and a redo of the apps step would
 * need the 10 GB OS image again (deleted after apps).
 *
 * A disk whose apps step did not write the seed can still get it (plan LATE): a setup begun on a build without the
 * switch (0.1.7 and earlier: no record) or with the box off, and the box on when the second boot starts. The seed is
 * then written into that boot's own new layer by a helper job of its own (jobs/ios26-nodm.sh, PhoneSetup26.lateSeed),
 * so a setup that stopped in DataMigration on 0.1.7 goes on without it and without a new download. What the second boot
 * did in the end is its own record (WALL_RECORD), for the names and the setup's record afterwards.
 */
final class NoDataMigration {
    private NoDataMigration() {}

    /** The switch's preference, in the "setup" preferences (with Set up's other choices). */
    static final String PREF = "a26-nodm";
    /**
     * The switch when the user never touched it: on since the S25 Ultra run of 2026-11-30 (nodm.md section 7: wallpaper step
     * 1010 s, every check of the PC run passed, a second boot kept the note).
     */
    static final boolean DEFAULT = true;
    /** What the apps step wrote into the disk: "1" seeded (no DataMigration), "0" not; in files/setup/a26/phone/. */
    static final String RECORD = "ios26-apps.nodm";
    /** What the finished second boot did: "1" no DataMigration (seeded by the apps step or late), "0" DataMigration ran. */
    static final String WALL_RECORD = "ios26-wallpaper.nodm";

    /** The PC's measured minutes from QEMU's start to SpringBoard's first frame on the nodm disk (one run, 2026-11-30). */
    static final int PC_FIRST_FRAME_MIN = 13;

    static final String TITLE_DM = "Second boot: DataMigration and the wallpaper (about an hour)";
    static final String TITLE_NODM = "Second boot: iOS starts and makes its wallpaper (no DataMigration)";

    static boolean wanted(Context c) {
        return c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean(PREF, DEFAULT);
    }

    static void setWanted(Context c, boolean on) {
        c.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply();
    }

    static File record(Context c) {
        return new File(PhoneSetup26.work(c), "phone/" + RECORD);
    }

    static File wallRecord(Context c) {
        return new File(PhoneSetup26.work(c), "phone/" + WALL_RECORD);
    }

    /** Writes what a step did (the apps step, the second boot), synced: the apps step's decides the next boot. */
    static void writeRecord(File f, boolean nodm) throws IOException {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write((nodm ? "1" : "0").getBytes(StandardCharsets.US_ASCII));
            o.getFD().sync();
        }
    }

    /** The record's word: TRUE seeded, FALSE not, null when there is none (or it says something else). */
    static Boolean readRecord(File f) {
        if (!f.isFile()) {
            return null;
        }
        try {
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim();
            return "1".equals(s) ? Boolean.TRUE : "0".equals(s) ? Boolean.FALSE : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** What the second boot starts from. */
    enum Plan {
        /** The apps step wrote the seed into the disk. */
        SEEDED,
        /** The disk has no seed and the switch is on: the seed goes into the boot's own layer first (ios26-nodm.sh). */
        LATE,
        /** No seed, switch off: DataMigration. */
        MIGRATE
    }

    /** The second boot's plan from the apps step's record (@apps: null = a build without the switch) and the switch. */
    static Plan plan(Boolean apps, boolean wanted) {
        return Boolean.TRUE.equals(apps) ? Plan.SEEDED : wanted ? Plan.LATE : Plan.MIGRATE;
    }

    /**
     * Whether this setup leaves DataMigration out, for its names and its record. After the second boot (@wallDone): what
     * that boot recorded (@wall); a boot of a build before the record (null) follows the apps step's. Before it: the
     * seed the apps step wrote (@appsDone and @apps), else the switch (@wanted: before the apps step it decides what
     * that step writes, after it whether the seed is written late).
     */
    static boolean decide(boolean appsDone, Boolean apps, boolean wanted, boolean wallDone, Boolean wall) {
        if (wallDone) {
            return wall != null ? wall : Boolean.TRUE.equals(apps);
        }
        return appsDone && Boolean.TRUE.equals(apps) || wanted;
    }

    /** This setup's choice (decide), for the step's title and the record. */
    static boolean effective(Context c) {
        return decide(PhoneSetup26.done(c, PhoneSetup26.IOS26, "apps"), readRecord(record(c)), wanted(c),
                PhoneSetup26.done(c, PhoneSetup26.IOS26, "wallpaper"), readRecord(wallRecord(c)));
    }

    /**
     * The switch can still change this setup: not while the apps step or the second boot runs (each reads it once at its
     * start), not after that boot, and not once the apps step has written the seed (@apps: the disk keeps it).
     */
    static boolean open(boolean appsRunning, boolean appsDone, Boolean apps, boolean wallRunning, boolean wallDone) {
        if (appsRunning || wallRunning || wallDone) {
            return false;
        }
        return !(appsDone && Boolean.TRUE.equals(apps));
    }

    /** The disk's apps step is done without the seed and the second boot is still to come: a seed would be written late. */
    static boolean late(boolean appsDone, Boolean apps, boolean wallDone) {
        return appsDone && !Boolean.TRUE.equals(apps) && !wallDone;
    }

    static String title(boolean nodm) {
        return nodm ? TITLE_NODM : TITLE_DM;
    }

    /**
     * What the second boot does after its first frame, from the answer @mig of `cat com.apple.migration.plist` (null: the
     * shell did not answer): SEEDED, the seed is there and DataMigration does not run; MISSING, the plist answered without
     * LastSystemVersion (DataMigration runs, wait for it as without the switch); UNKNOWN, no answer.
     */
    enum Seed { SEEDED, MISSING, UNKNOWN }

    static Seed seed(String mig, boolean consoleSaw) {
        if (mig != null && mig.contains("LastSystemVersion") || consoleSaw) {
            return Seed.SEEDED;
        }
        return mig == null ? Seed.UNKNOWN : Seed.MISSING;
    }

    /** The setup record's line. */
    static String recordText(boolean appsDone, Boolean apps, boolean wanted, boolean wallDone, Boolean wall) {
        if (wallDone && wall != null) {
            return wall ? "left out (" + (Boolean.TRUE.equals(apps) ? "the apps step wrote the migrated state"
                    : "the migrated state written before the second boot: the apps step had not") + ")"
                    : "DataMigration boot" + (wanted || Boolean.TRUE.equals(apps) ? " (the switch was on: the seed was not there at the boot)" : "");
        }
        if (appsDone) {
            if (Boolean.TRUE.equals(apps)) {
                return "left out (the apps step wrote the migrated state)";
            }
            String why = apps == null ? "apps step done without the switch's record" : "switch off at the apps step";
            if (wallDone) {
                return "DataMigration boot (" + why + ")";
            }
            return wanted ? "to be left out (" + why + ": the migrated state is written before the second boot)"
                    : "DataMigration boot (" + why + ", switch off)";
        }
        return wanted ? "to be left out (switch on, apps step not done)" : "DataMigration boot (switch off, apps step not done)";
    }
}

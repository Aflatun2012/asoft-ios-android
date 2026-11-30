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
 * into the disk (RECORD, files/setup/a26/phone/); from then on the setup follows the record, not the switch: the disk
 * either has the seed or not, and a redo of the apps step would need the 10 GB OS image again (deleted after apps).
 * A setup whose apps step was done by a build without the switch has no record: that disk has no seed (DataMigration).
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

    /** Writes what the apps step did, synced (it decides the next boot). */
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

    /**
     * Whether this setup leaves DataMigration out: once the apps step is done (@appsDone) what it recorded (no record =
     * a disk of a build without the switch = DataMigration), before that the switch (@wanted).
     */
    static boolean decide(boolean appsDone, Boolean recorded, boolean wanted) {
        return appsDone ? Boolean.TRUE.equals(recorded) : wanted;
    }

    /** This setup's choice (decide), for the step's title, the record and the wallpaper boot. */
    static boolean effective(Context c) {
        return decide(PhoneSetup26.done(c, PhoneSetup26.IOS26, "apps"), readRecord(record(c)), wanted(c));
    }

    /** The switch can still change this setup: its apps step has not run (nor is running). */
    static boolean open(boolean appsDone, boolean appsRunning) {
        return !appsDone && !appsRunning;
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
    static String recordText(boolean appsDone, Boolean recorded, boolean wanted) {
        if (appsDone) {
            return recorded == null ? "DataMigration boot (apps step done without the switch's record)"
                    : recorded ? "left out (the apps step wrote the migrated state)" : "DataMigration boot (switch off at the apps step)";
        }
        return wanted ? "to be left out (switch on, apps step not done)" : "DataMigration boot (switch off, apps step not done)";
    }
}

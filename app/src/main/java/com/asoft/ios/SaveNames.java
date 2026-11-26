package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The pure parts of the Saves screen (SaveNamesTest): the display names a user gives saves, and which files belong to a
 * save. A display name is only kept in SharedPreferences ("save_names", key = the system's disk name + "." + the save's
 * tag); the snapshot tag in the disk never changes.
 */
final class SaveNames {
    /** The SharedPreferences file of the display names. */
    static final String PREFS = "save_names";

    /** Longest display name kept. */
    static final int MAX = 40;

    /**
     * What sits next to the user disk for one save, besides the snapshot itself: the LEDs, the CPUs, the clock note, the
     * RAM size and the no-keyboard note (Guest's savedLedsFile and its siblings). The disk's own ".apps.tc" is not a
     * save's: it belongs to the disk.
     */
    static final String[] SIDE_SUFFIXES = {".leds", ".cpus", ".clock", ".ram", ".nokbd"};

    private SaveNames() {
    }

    /** The preference key of a save's display name: "ios26-2x-user.my_save". */
    static String key(String diskName, String tag) {
        return diskName + "." + tag;
    }

    /** The names of the files (in the app's files folder) that belong to the save @tag of the disk @diskName. */
    static List<String> sideFiles(String diskName, String tag) {
        List<String> out = new ArrayList<>();
        for (String s : SIDE_SUFFIXES) {
            out.add(diskName + "." + tag + s);
        }
        return out;
    }

    /** What is shown for a save: its display name when it has one, else @plain (the tag as the app writes it). */
    static String display(String stored, String plain) {
        return stored == null || stored.trim().isEmpty() ? plain : stored.trim();
    }

    /**
     * A typed display name made fit to keep: spaces trimmed and collapsed, at most MAX characters. Null for an empty
     * one, which takes the display name away (the save shows its own name again).
     */
    static String clean(String typed) {
        if (typed == null) {
            return null;
        }
        String t = typed.trim().replaceAll("\\s+", " ");
        if (t.length() > MAX) {
            t = t.substring(0, MAX).trim();
        }
        return t.isEmpty() ? null : t;
    }

    /** The keys of @all that are display names of the disk @diskName's saves (an erased disk takes them along). */
    static List<String> keysOfDisk(Collection<String> all, String diskName) {
        List<String> out = new ArrayList<>();
        String prefix = diskName + ".";
        for (String k : all) {
            if (k.startsWith(prefix)) {
                out.add(k);
            }
        }
        return out;
    }

    /**
     * Whether the save may be renamed: the quick-boot slots swap names with every quick save (the old slot is deleted
     * once the new one is complete), so a name kept for one would be lost at the next.
     */
    static boolean renamable(String tag) {
        return !Guest.QUICK.equals(tag) && !Guest.QUICK_B.equals(tag);
    }
}

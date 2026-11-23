package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * iOS 27's Data store (the hosted XNU mode): the one file, data.img in run/data, that holds everything the guest keeps. It is
 * a raw sparse image with an apparent size of 32 GiB, so what it takes on the phone is what its blocks take (the Sizer), and
 * it only grows: the engine has no discard, and a phone that runs out of room gives the guest I/O errors on its disk. The
 * engine makes a new store by itself at a start when there is none, so erasing is deleting the file; unique-chip-id (the
 * guest's identity) and xnuhost.lock stay. During a run the phone's free room is watched (Watch): a warning when it gets low,
 * and below the stop line the app turns iOS 27 off the way Stop does, while the store can still be synced. Pure, so it is
 * unit-tested (HostedDataTest); the panel and the service only feed it.
 */
final class HostedData {
    private HostedData() {}

    static final String STORE = "data.img";
    /** the engine writes a new store under this name and renames it: a crash can leave it behind */
    static final String STORE_NEW = "data.img.new";

    /** Below this much free room on the phone a run is warned about (once, until there is room again). */
    static final long WARN_FREE_BYTES = 1_000_000_000L;
    /** Below this the app turns iOS 27 off, the way Stop does, while the store can still be synced. */
    static final long STOP_FREE_BYTES = 400_000_000L;
    /** A warning is taken back only this far above WARN_FREE_BYTES, so that it does not flicker at the line. */
    static final long CLEAR_MARGIN_BYTES = 200_000_000L;
    /** How often a run looks at the phone's free room, in ms. */
    static final long WATCH_MS = 2_000;

    /** What a file takes on the phone (a sparse file's blocks, as du counts them); 0 when it is not there. */
    interface Sizer {
        long allocated(File f);
    }

    static File store(File dataDir) {
        return new File(dataDir, STORE);
    }

    /** What the store (and a left-over new one) take on the phone; 0 when there is none. */
    static long bytes(File dataDir, Sizer s) {
        long n = 0;
        File a = store(dataDir), b = new File(dataDir, STORE_NEW);
        if (a.isFile()) {
            n += s.allocated(a);
        }
        if (b.isFile()) {
            n += s.allocated(b);
        }
        return n;
    }

    static boolean exists(File dataDir) {
        return store(dataDir).isFile() || new File(dataDir, STORE_NEW).isFile();
    }

    /**
     * Deletes the store (and a left-over new one) and keeps everything else in the folder. Returns the bytes it took, measured
     * before; 0 for a folder with no store. Throws, naming the file, when one cannot be deleted.
     */
    static long erase(File dataDir, Sizer s) throws IOException {
        long freed = bytes(dataDir, s);
        for (File f : new File[] {store(dataDir), new File(dataDir, STORE_NEW)}) {
            if (f.isFile() && !f.delete() && f.exists()) {
                throw new IOException(f.getName() + " could not be deleted");
            }
        }
        return freed;
    }

    // -- the room watch of a run

    enum Action { NONE, WARN, CLEAR, STOP }

    /** One run's watch: fed the phone's free room every WATCH_MS. */
    static final class Watch {
        private boolean low, out;

        Action sample(long freeBytes) {
            if (out) {
                // the stop is on its way: nothing more to say
                return Action.NONE;
            }
            if (freeBytes < STOP_FREE_BYTES) {
                out = true;
                return Action.STOP;
            }
            if (!low && freeBytes < WARN_FREE_BYTES) {
                low = true;
                return Action.WARN;
            }
            if (low && freeBytes >= WARN_FREE_BYTES + CLEAR_MARGIN_BYTES) {
                low = false;
                return Action.CLEAR;
            }
            return Action.NONE;
        }

        boolean low() {
            return low;
        }
    }

    // -- texts

    /** "5.1 GB", "380 MB": a tenth of a GB is the store's grain, whole MB the watch's. */
    static String size(long bytes) {
        return bytes >= 1_000_000_000L ? String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
                : String.format(Locale.ROOT, "%d MB", bytes / 1_000_000L);
    }

    /** The panel's line about the store and the room left. */
    static String panelLine(long storeBytes, long freeBytes) {
        return (storeBytes == 0 ? "No data yet" : "Data " + size(storeBytes)) + " · " + size(freeBytes) + " free on this phone";
    }

    /** Added under the panel's line while a run is low on room; null when it is not. */
    static String panelLow(long freeBytes) {
        if (freeBytes >= WARN_FREE_BYTES) {
            return null;
        }
        return "Low on room: iOS 27 is turned off below " + size(STOP_FREE_BYTES) + " free, so that its data stays whole.";
    }

    /** The toast when a run gets low: a toast shows two lines, so the short of it. */
    static String lowToast(long freeBytes) {
        return "Low on room: " + size(freeBytes) + " free. iOS 27 is turned off below " + size(STOP_FREE_BYTES) + ".";
    }

    /** The notification's text when a run gets low. */
    static String lowText(long freeBytes) {
        return "The phone is low on room: " + size(freeBytes) + " free. iOS 27 is turned off below " + size(STOP_FREE_BYTES)
                + ", so that its data stays whole.";
    }

    /** Why the watch turned a run off and what helps: the text of the notification that stays after it. */
    static String stopNotice(long freeBytes) {
        return "The phone had only " + size(freeBytes) + " free, and iOS 27's data breaks when its disk cannot grow. "
                + "Free some room on the phone, or erase the iPhone (its menu on the home screen).";
    }

    /** The toast at that moment: two lines again. */
    static String stopToast(long freeBytes) {
        return "iOS 27 was turned off: the phone had only " + size(freeBytes) + " free.";
    }

    /** How a run ended that the watch turned off (the panel's "Last run" line). */
    static String stopText(long freeBytes) {
        String n = stopNotice(freeBytes);
        return "turned off by the app: " + Character.toLowerCase(n.charAt(0)) + n.substring(1);
    }

    static String eraseMessage(long storeBytes) {
        return "Its settings, accounts and everything downloaded inside iOS go; iOS 27 starts as new. iOS 27 itself stays. "
                + "That frees about " + size(storeBytes) + " on this phone.";
    }

    /** "today 13:16", "yesterday 13:16" or "22 Nov, 13:16" for a time (epoch ms), seen from nowMs in the zone. */
    static String when(long atMs, long nowMs, ZoneId zone) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), zone);
        LocalDate today = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).toLocalDate();
        String time = String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
        if (t.toLocalDate().equals(today)) {
            return "today " + time;
        }
        if (t.toLocalDate().equals(today.minusDays(1))) {
            return "yesterday " + time;
        }
        return t.getDayOfMonth() + " " + t.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + ", " + time;
    }

    /**
     * How a run ended that nobody saw end (HostedService.settleUnseenEnd), for the line after "Last run, <when>: " (the time is when
     * the run started). @limitState is the name of the child process limit's state the run started with.
     */
    static String unseenEndText(String limitState) {
        return "started then; the app was ended and started again during that run, so how it ended was not seen"
                + " (Android ended the app with it, or the phone restarted)"
                + (HostedPhantom.State.SKIPPED.name().equals(limitState) ? "; the child process limit was not checked for that run"
                : HostedPhantom.State.CANNOT_LIFT.name().equals(limitState)
                ? "; the child process limit cannot be lifted on this phone, and under it Android ends iOS 27 when the app leaves the screen" : "");
    }

    /** The panel's "Last run" line; without a time (atMs <= 0) just the text. */
    static String lastRunLine(String text, long atMs, long nowMs, ZoneId zone) {
        return atMs <= 0 ? "Last run: " + text : "Last run, " + when(atMs, nowMs, zone) + ": " + text;
    }
}

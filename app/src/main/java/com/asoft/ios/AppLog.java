package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * The app's own log: what it decided and why (starts, saves, loads, qemu-img failures). Kept in
 * the app's private files and, readable over USB and adb even on a release build, in
 * Android/data/com.asoft.ios/files/log/: with QEMU's and the guest's last lines of the run
 * before. Nothing typed into iOS is logged.
 */
final class AppLog {
    private AppLog() {}

    static File dir(Context c) {
        File d = new File(c.getExternalFilesDir(null), "log");
        d.mkdirs();
        return d;
    }

    static synchronized void note(Context c, String s) {
        try {
            note0(c, s);
        } catch (RuntimeException e) {
            // a dead system_server fails the storage lookups too; a log line must not end a thread
        }
    }

    /** The two copies of the app's log note0 writes: files/run/app.txt and the readable one. */
    static List<File> files(Context c) {
        return Arrays.asList(new File(Guest.runDir(c), "app.txt"), new File(dir(c), "app.txt"));
    }

    /** Puts the log's lines so far on the disk (a record the next start reads must survive a phone restart). */
    static void sync(Context c) {
        try {
            for (File f : files(c)) {
                LogSync.now(f);
            }
        } catch (RuntimeException e) {
            // a dead system_server fails the storage lookups too
        }
    }

    /** The last @bytes of the app's log as lines, oldest first; empty when there is none. */
    static List<String> tailLines(Context c, int bytes) {
        File f = files(c).get(0);
        if (!f.isFile()) {
            return java.util.Collections.emptyList();
        }
        return Arrays.asList(RunLogs.tail(f, bytes, StandardCharsets.UTF_8).split("\n"));
    }

    private static void note0(Context c, String s) {
        String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + " " + s;
        for (File f : files(c)) {
            try (PrintWriter w = new PrintWriter(new FileWriter(f, true))) {
                w.println(line);
            } catch (IOException ignored) {
                // nowhere to say it
            }
        }
    }

    /** QEMU's and the guest's last lines, before a new start overwrites them. */
    static void keepRunLogs(Context c) {
        for (String n : new String[] {"qemu-stderr.txt", "serial.txt"}) {
            File from = new File(Guest.runDir(c), n);
            if (!from.isFile()) {
                continue;
            }
            try {
                // the end only: a churning console can be tens of MB, and readAllLines would hold all of it
                List<String> lines = Arrays.asList(RunLogs.tail(from, 512_000, StandardCharsets.ISO_8859_1).split("\n"));
                List<String> tail = lines.subList(Math.max(0, lines.size() - 2000), lines.size());
                File copy = new File(dir(c), "last-" + n);
                Files.write(copy.toPath(), tail, StandardCharsets.ISO_8859_1);
                // the copy is of the run before, and a phone that restarts again in this start would lose it
                LogSync.now(copy);
            } catch (IOException ignored) {
                // keep going without it
            }
        }
    }
}

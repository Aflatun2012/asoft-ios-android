package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Keeps the run's logs on the disk as they grow. QEMU writes its console (serial.txt) and its stderr itself and
 * nobody syncs them, and the app's own log is not synced either: when the whole phone restarts during an iOS 26 or
 * watchOS boot (GitHub issue #92), the files' last lines were still in the kernel's memory and the reporters' files
 * end in NUL bytes. An fsync on any descriptor of a file writes all of its dirty pages whoever wrote them, so a
 * thread of the app can keep another process's log on the disk. A pass costs one stat per file and an fsync only
 * for a file that grew. No Android here, so the JVM unit tests run it (LogSyncTest).
 */
final class LogSync {
    /** How often and for how long a thread of start() makes its passes. */
    static final class Plan {
        final String name;
        final long periodMs, forMs;

        Plan(String name, long periodMs, long forMs) {
            this.name = name;
            this.periodMs = periodMs;
            this.forMs = forMs;
        }
    }

    /** Every start: once a second for the first 5 minutes. */
    static final Plan USUAL = new Plan("every second for 5 minutes", 1000, 5 * 60_000L);
    /** A start after the phone restarted during a run of the same guest (RestartTrace): every 100 ms for 30 minutes. */
    static final Plan CLOSE = new Plan("every 100 ms for 30 minutes", 100, 30 * 60_000L);

    private final List<File> files;
    /** The length each file had when it was last synced; -1: not yet (or not there). */
    private final long[] synced;
    private long syncs, failures, totalNanos, longestNanos;
    private String lastError;

    LogSync(List<File> files) {
        this.files = files;
        this.synced = new long[files.size()];
        Arrays.fill(synced, -1);
    }

    /** One look at every file: the ones that grew (or changed) are synced. How many were synced; never throws. */
    synchronized int pass() {
        int done = 0;
        for (int i = 0; i < files.size(); i++) {
            File file = files.get(i);
            if (!file.isFile()) {
                // a file QEMU has not made yet is not a failure
                synced[i] = -1;
                continue;
            }
            // read before the sync: what grows during it is synced by the next pass
            long len = file.length();
            if (len == synced[i]) {
                continue;
            }
            // a fresh open per sync is deliberate: a file truncated or replaced by a new start is followed without
            // any bookkeeping, and opening costs microseconds next to an fsync
            long t0 = System.nanoTime();
            try (FileChannel ch = FileChannel.open(file.toPath(), StandardOpenOption.WRITE)) {
                ch.force(true);
            } catch (NoSuchFileException e) {
                synced[i] = -1;
                continue;
            } catch (IOException | RuntimeException e) {
                failures++;
                lastError = file.getName() + ": " + e;
                continue;
            }
            long took = System.nanoTime() - t0;
            synced[i] = len;
            syncs++;
            done++;
            totalNanos += took;
            longestNanos = Math.max(longestNanos, took);
        }
        return done;
    }

    synchronized long syncs() {
        return syncs;
    }

    synchronized long failures() {
        return failures;
    }

    synchronized long totalNanos() {
        return totalNanos;
    }

    synchronized long longestNanos() {
        return longestNanos;
    }

    /** The last failure ("name: exception"), null when there was none. */
    synchronized String lastError() {
        return lastError;
    }

    /** One line for the app's log: what the passes did. */
    synchronized String summary(Plan plan, long ranMs) {
        if (syncs == 0 && failures == 0) {
            return "log sync (" + plan.name + "): nothing to sync in " + ranMs / 1000 + " s";
        }
        double meanMs = syncs == 0 ? 0.0 : totalNanos / 1e6 / syncs;
        String s = String.format(Locale.ROOT, "log sync (%s): %d syncs of %d files in %d s, %.1f ms each, the longest %.1f ms",
                plan.name, syncs, files.size(), ranMs / 1000, meanMs, longestNanos / 1e6);
        if (failures > 0) {
            s += ", " + failures + " failed (" + lastError + ")";
        }
        return s;
    }

    /**
     * Starts the thread that passes over @files as @plan says, until @alive says no or the plan's time is over,
     * then once more (what was written just before the end) and tells @done the summary.
     */
    static Thread start(List<File> files, Plan plan, BooleanSupplier alive, Consumer<String> done) {
        LogSync sync = new LogSync(files);
        Thread t = new Thread(() -> {
            try {
                long start = System.nanoTime();
                while (true) {
                    sync.pass();
                    if (!alive.getAsBoolean() || (System.nanoTime() - start) / 1_000_000 >= plan.forMs) {
                        break;
                    }
                    try {
                        Thread.sleep(plan.periodMs);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                sync.pass();
                done.accept(sync.summary(plan, (System.nanoTime() - start) / 1_000_000));
            } catch (RuntimeException e) {
                // a log thread must not end the process
            }
        }, "log-sync");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** One fsync of @f, a file just written whole; false when it could not be. */
    static boolean now(File f) {
        try (FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.WRITE)) {
            ch.force(true);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}

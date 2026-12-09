package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Keeps the last good ports/bundle.json that was read from GitHub (PortBundle) in the app's files, with the time it was
 * read, and hands its files to PortCatalog. The decisions are PortBundle's and PortCatalog's; this holds the file, the
 * preference and the one GET. Read at the app's start ({@link #load}), then again with the daily update check
 * ({@link #fetchDaily}, same schedule and same switch as the tested-phones list) and when the person taps "Check for a port"
 * ({@link #fetch}). A fetched file that is not a bundle changes nothing: the last good one stays. Nothing about the phone or
 * the person is sent. Kept: files/ports-bundle.json and the preferences file "ports" (bundleAt: when it was read; askedAt:
 * when GitHub last answered).
 */
final class PortBundleStore {
    private PortBundleStore() {
    }

    private static final String PREFS = "ports";
    private static final String FILE = "ports-bundle.json";
    /** A debug build's stand-in for the fetched file (files/ports-test-bundle.json), for trying a port without the repository. */
    private static final String TEST_FILE = "ports-test-bundle.json";
    private static boolean loaded;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    /** Puts the kept bundle into PortCatalog; once in a run of the app. */
    static synchronized void load(Context c) {
        if (loaded) {
            return;
        }
        loaded = true;
        long at = prefs(c).getLong("bundleAt", 0);
        try {
            PortBundle.Parsed p = PortBundle.parse(new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8));
            if (p.files != null && at > 0) {
                PortCatalog.useFetched(p.files, at);
            }
        } catch (IOException | RuntimeException e) {
            // no kept bundle: the ports of the build alone
        }
    }

    /** What one {@link #fetch} found. */
    static final class Answer {
        final boolean reached;
        final PortBundle.Parsed parsed;

        Answer(boolean reached, PortBundle.Parsed parsed) {
            this.reached = reached;
            this.parsed = parsed;
        }
    }

    /**
     * Reads the file from GitHub now (blocking: not on the UI thread) and, when it is a bundle, keeps it and makes it the
     * ports' bundle. @version: the update check's User-Agent.
     */
    static Answer fetch(Context c, String version) {
        String json;
        try {
            String test = UpdateCheck.testFile(c, TEST_FILE);
            json = test != null ? test : UpdateCheck.get(PortBundle.URL, "application/json", version, PortBundle.MAX_BYTES);
        } catch (IOException | RuntimeException e) {
            AppLog.note(c, "ports: the bundle was not read: " + e);
            return new Answer(false, null);
        }
        long now = System.currentTimeMillis();
        prefs(c).edit().putLong("askedAt", now).apply();
        PortBundle.Parsed parsed = PortBundle.parse(json);
        if (parsed.files == null) {
            AppLog.note(c, "ports: the answer is no bundle, the last good one stays: " + parsed.problems);
            return new Answer(true, parsed);
        }
        File f = file(c), tmp = new File(f.getPath() + ".tmp");
        try {
            Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException("could not replace " + f.getName());
            }
        } catch (IOException e) {
            tmp.delete();
            AppLog.note(c, "ports: the bundle was read but not kept: " + e);
            return new Answer(false, null);
        }
        prefs(c).edit().putLong("bundleAt", now).apply();
        PortCatalog.useFetched(parsed.files, now);
        PortCatalog used = PortCatalog.current();
        AppLog.note(c, "ports: bundle read from GitHub (" + parsed.files.size() + " files, " + used.ports.size() + " ports in use"
                + (used.problems.isEmpty() ? "" : ", problems: " + used.problems) + ")");
        return new Answer(true, parsed);
    }

    /** On the update check's thread: reads the bundle when GitHub's last answer is a day old. */
    static void fetchDaily(Context c, String version) {
        if (!PortBundle.due(System.currentTimeMillis(), prefs(c).getLong("askedAt", 0)) && UpdateCheck.testFile(c, TEST_FILE) == null) {
            return;
        }
        fetch(c, version);
    }
}

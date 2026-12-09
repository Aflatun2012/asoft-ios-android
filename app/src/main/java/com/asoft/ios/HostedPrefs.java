package com.asoft.ios;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * The hosted XNU mode's few settings (iOS 27 without root: HostedService, HostedRun). Pure numbers apart from the
 * preference file, so they are unit-tested (HostedRunTest).
 */
final class HostedPrefs {
    private HostedPrefs() {}

    private static final String PREFS = "hosted27";
    private static final String KEY_RAM = "ram-mib";

    /** What the guest may be given (MiB); 4096 is what the S25 runs measured used. */
    static final int[] RAM_CHOICES_MIB = {3072, 4096, 6144};
    static final int DEFAULT_RAM_MIB = 4096;

    /** @mib when it is one of the choices, else the default. */
    static int clampRam(int mib) {
        for (int c : RAM_CHOICES_MIB) {
            if (c == mib) {
                return mib;
            }
        }
        return DEFAULT_RAM_MIB;
    }

    /** The chosen guest RAM; while none is chosen, what the phone's memory gets ({@link HostedGate#ramFor}). */
    static int ramMiB(Context c) {
        int chosen = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_RAM, 0);
        if (chosen != 0) {
            return clampRam(chosen);
        }
        long total = 0;
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            total = mi.totalMem;
        }
        return HostedGate.ramFor(total);
    }

    static void setRamMiB(Context c, int mib) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_RAM, clampRam(mib)).apply();
    }

    private static final String KEY_DATA_GIB = "data-gib";

    /** The disk size a new Data store gets (HostedData.SIZES_GIB), in GiB; a store that is there keeps its own. */
    static int dataGib(Context c) {
        return HostedData.sizeGib(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_DATA_GIB, HostedData.DEFAULT_GIB));
    }

    static void setDataGib(Context c, int gib) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_DATA_GIB, HostedData.sizeGib(gib)).apply();
    }

    private static final String KEY_LAST_END = "last-end", KEY_LAST_END_AT = "last-end-at";

    /**
     * How the last run ended and when (epoch ms), kept because Android often ends the app's own process right after iOS 27
     * ended in the background, and the panel's line went with it.
     */
    static void setLastEnd(Context c, String text, long atMs) {
        // commit, not apply: the run thread calls this and Android often ends the process right after, which would lose an apply;
        // the run marker goes in the same edit, so a line and a marker are never both there for one run
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAST_END, text).putLong(KEY_LAST_END_AT, atMs)
                .remove(KEY_RUN_AT).remove(KEY_RUN_LIMIT).commit();
    }

    private static final String KEY_RUN_AT = "run-at", KEY_RUN_LIMIT = "run-limit";

    /**
     * The run marker: written (commit) right after xnuhost was spawned, with when (epoch ms) and the limit state's name, and
     * cleared by {@link #setLastEnd}. A marker that is still there when the app finds no run means the run ended without the app
     * seeing it (HostedService.settleUnseenEnd).
     */
    static void setRunStarted(Context c, long atMs, String limitState) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_RUN_AT, atMs).putString(KEY_RUN_LIMIT, limitState).commit();
    }

    /** When the marked run started (epoch ms); 0 when there is no marker. */
    static long runStartedAt(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_RUN_AT, 0);
    }

    /** The limit state's name the marked run started with; "" when there is none. */
    static String runLimit(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RUN_LIMIT, "");
    }

    private static final String KEY_LAST_READY_S = "last-ready-s";

    /** How long the last start in the app took to iOS's first picture, in seconds (HostedService), for the home card's line. */
    static void setLastReadyS(Context c, int seconds) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_LAST_READY_S, seconds).apply();
    }

    /** 0 when no start of this app reached its first picture yet. */
    static int lastReadyS(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_LAST_READY_S, 0);
    }

    /** "" when there is none. */
    static String lastEnd(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST_END, "");
    }

    /** 0 when there is none. */
    static long lastEndAt(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_END_AT, 0);
    }

    private static final String KEY_RENDER_FAST = "render-fast";

    /**
     * The screen quality: fast (the default) has xnuhost draw iOS at two thirds of the panel (960 x 2080 at @2x on the S25
     * Ultra, where full is 1440 x 3120 at @3x): less for the GPU and the CPU to do, so the phone stays cooler and Android,
     * which keeps running beside the guest here, keeps more room. It is xnuhost's own render=fast; the screen takes the
     * frame's size from the engine's hello, so nothing else changes. Read when a run starts.
     */
    static boolean renderFast(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_RENDER_FAST, true);
    }

    static void setRenderFast(Context c, boolean fast) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_RENDER_FAST, fast).apply();
    }

    private static final String KEY_SMALL_WINDOW = "small-window", KEY_SMALL_WINDOW_TOLD = "small-window-told";

    /** The small window (SmallWindow): leaving iOS 27's screen keeps it on the display in picture-in-picture. On unless switched off. */
    static boolean smallWindow(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SMALL_WINDOW, true);
    }

    static void setSmallWindow(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SMALL_WINDOW, on).apply();
    }

    /** True the first time only: the small window's one explaining toast has not been shown yet (and now counts as shown). */
    static boolean smallWindowFirstTime(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean(KEY_SMALL_WINDOW_TOLD, false)) {
            return false;
        }
        p.edit().putBoolean(KEY_SMALL_WINDOW_TOLD, true).apply();
        return true;
    }

    /** The "key=value" settings a run adds to xnuhost's command line for the screen quality (HostedRun.command's extraSets). */
    static List<String> extraSets(boolean renderFast) {
        List<String> sets = new ArrayList<>();
        if (renderFast) {
            sets.add("render=fast");
        }
        return sets;
    }

    /** A dev build's measuring runs: more arguments for xnuhost, one a line, in this file of the mode's folder. */
    static final String DEV_ARGS = "dev-args.txt";

    /**
     * The lines of @file as arguments (blank lines and lines starting with # left out), empty when it is not there or not
     * readable. For measuring runs of a dev build only (an input script, the frame counter): HostedService adds them
     * after its own arguments in a debug build, never in a release. A file that names --runtime gives nothing at all
     * (HostedRun.command says why that folder is never read).
     */
    static List<String> devArgs(java.io.File file) {
        List<String> args = new ArrayList<>();
        if (file == null || !file.isFile() || file.length() > 65536) {
            return args;
        }
        try {
            for (String line : java.nio.file.Files.readAllLines(file.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                String a = line.trim();
                if (a.isEmpty() || a.startsWith("#")) {
                    continue;
                }
                if (a.indexOf(0) >= 0 || a.equals("--runtime") || a.startsWith("--runtime=") || a.startsWith("runtime=")) {
                    return new ArrayList<>();
                }
                args.add(a);
            }
        } catch (java.io.IOException | RuntimeException e) {
            return new ArrayList<>();
        }
        return args;
    }

    /** What the setting row and the panel call the quality. */
    static String renderLabel(boolean renderFast) {
        return renderFast ? "Fast" : "Full";
    }

    /**
     * What a run takes from the phone's memory, in bytes: three quarters of the guest's RAM (its pages are touched over
     * a session) plus 1.5 GiB for xnuhost's own mappings and the GPU's (the S25 runs: KGSL's mapping 1.4-1.7 GB,
     * MemAvailable 1.0-1.8 GB while it ran at 4096M). An estimate from those runs, not a limit Android states.
     */
    static long needBytes(int ramMiB) {
        long mib = ramMiB * 3L / 4 + 1536;
        return mib << 20;
    }
}

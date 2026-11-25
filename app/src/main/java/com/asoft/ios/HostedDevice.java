package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;

/**
 * The phone gate of the hosted XNU mode (iOS 27 without root): what this phone can be asked to run. OneiOS's engine has no
 * licence for the app yet, so the mode is in the debug build only (the panel and the service); beyond that it is capabilities,
 * not a model name: 64-bit ARM, an Android the screen can draw on, the engine's own --selftest of the CPU and the kernel
 * (once per app version and engine, kept), an Adreno GPU with a kernel driver of 5.10 or newer, and memory. The decisions
 * and their words are HostedGate (pure, tested); this class reads the facts off the phone. A phone that passes everything but is
 * not the S25 Ultra, the one it ran on, still starts, with a visible "not tested on this phone model yet" note.
 * <p>
 * Blocking (the first call runs the engine and reads 12 MB for its SHA-256): never on the main thread. The main thread gets
 * the last answer ({@link #problem}); the panel asks off the main thread ({@link #check}).
 */
final class HostedDevice {
    private HostedDevice() {}

    private static final String PREFS = "hosted27";
    private static final String SELFTEST_KEY = "selftest-key", SELFTEST_OUT = "selftest-out", SELFTEST_STATUS = "selftest-status";
    private static final long SELFTEST_TIMEOUT_MS = 15_000;
    /** A selftest that did not settle (timed out, was killed ...) is not asked again for this long. */
    private static final long UNSETTLED_MS = 60_000;
    /** A build without iOS 27's engine (a release built without OneiOS's files: see app/build.gradle). */
    static final String NO_ENGINE = "This build does not carry iOS 27 (its engine, " + HostedRun.ENGINE + ", is not in it)";

    /** The last answer of {@link #check} in this process; null before the first. */
    private static volatile HostedGate.Verdict last;
    private static HostedSelftest.Result memo;
    private static String memoKey = "";
    private static long memoAt;
    private static String shaPath = "";
    private static long shaSize, shaTime;
    private static String sha = "";

    /** The phone the mode ran on: the Galaxy S25 Ultra (SM-S938B, -S938U ...). */
    static boolean modelOk(String model) {
        return HostedGate.modelOk(model);
    }

    static boolean debuggable(Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** The build carries iOS 27's engine (HostedRun.engineFile): a debug build with pull-xnuhost.sh's files, a release built with them. */
    static boolean carried(Context c) {
        return HostedRun.engineFile(c).isFile();
    }

    /**
     * The home screen's panel and the Set up section: every build that carries the engine, debug or release (a phone that fails
     * the gate says why on the panel).
     */
    static boolean panelShown(Context c) {
        return carried(c);
    }

    /**
     * Why the mode is not offered on this phone (null: it is), in words for the screen, a line for each check that failed. Off
     * the main thread this runs the checks; on it, it gives the last answer (or says the check is still to come), so a screen
     * that asks on every poll cannot block.
     */
    static String problem(Context c) {
        if (!carried(c)) {
            return NO_ENGINE;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            HostedGate.Verdict v = last;
            return v == null ? "Checking this phone…" : v.problem();
        }
        return check(c).problem();
    }

    /** The visible caution of the last check (a phone that passes but was not tried), or null. */
    static String note() {
        HostedGate.Verdict v = last;
        return v == null ? null : v.note;
    }

    /** Runs the checks (blocking) and remembers the answer. */
    static HostedGate.Verdict check(Context c) {
        if (!carried(c)) {
            HostedGate.Verdict v = new HostedGate.Verdict();
            v.reasons.add(NO_ENGINE);
            last = v;
            return v;
        }
        HostedGate.Verdict v = HostedGate.decide(facts(c));
        last = v;
        return v;
    }

    /** What the phone shows, for HostedGate. The engine's self-check runs only when the CPU and Android could pass. */
    static HostedGate.Facts facts(Context c) {
        HostedGate.Facts f = new HostedGate.Facts();
        f.abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
        f.sdk = Build.VERSION.SDK_INT;
        f.release = Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE;
        f.gpu = GpuCheck.adreno() ? HostedGate.GPU_ADRENO : new File("/dev/mali0").exists() ? HostedGate.GPU_MALI : HostedGate.GPU_OTHER;
        f.kernelRelease = kernelRelease();
        f.totalRamBytes = GpuCheck.ram(c);
        f.model = Build.MODEL == null ? "" : Build.MODEL;
        f.skip = debuggable(c) ? HostedGate.skipsOf(new File(HostedRun.root(c), HostedGate.DEV_FILE)) : new HashSet<>();
        if ("arm64-v8a".equals(f.abi) && f.sdk >= HostedGate.MIN_SDK) {
            f.selftest = selftest(c);
        }
        return f;
    }

    /** uname's release ("6.6.30-android15-8-g..."); "" when it cannot be read. */
    static String kernelRelease() {
        try {
            String r = android.system.Os.uname().release;
            if (r != null && !r.isEmpty()) {
                return r;
            }
        } catch (RuntimeException e) {
            // fall through to the property
        }
        String p = System.getProperty("os.version");
        return p == null ? "" : p;
    }

    // -- the engine's self-check

    /** The engine's SHA-256, read once per file (size and time): the self-check's answer is kept for this engine. */
    private static synchronized String engineSha(File engine) {
        if (!engine.getPath().equals(shaPath) || engine.length() != shaSize || engine.lastModified() != shaTime || sha.isEmpty()) {
            String s = HostedRun.sha256(engine);
            sha = s == null ? "" : s;
            shaPath = engine.getPath();
            shaSize = engine.length();
            shaTime = engine.lastModified();
        }
        return sha;
    }

    private static String appVersion(Context c) {
        try {
            return String.valueOf(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode());
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    /**
     * {@code libxnuhost.so --selftest} in a process of the app (what the service's run will be: the app's uid, its seccomp
     * filter), parsed. The answer is kept per app version and engine SHA-256 (like GpuCheck's pass) when the engine ran to its
     * verdict, whichever it was; a run that did not settle (timeout, a signal, no start) is not kept and is not repeated within a
     * minute. Null when the engine is not in this build. Blocking.
     */
    static synchronized HostedSelftest.Result selftest(Context c) {
        File engine = HostedRun.engineFile(c);
        if (!engine.isFile()) {
            return null;
        }
        String sha = engineSha(engine);
        // app version + engine + the OS build + the kernel: after an OS update (a new kernel, a changed seccomp policy) the answer
        // of the phone before it is no answer
        String key = HostedSelftest.cacheKey(appVersion(c), sha, Build.FINGERPRINT, kernelRelease());
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sha.isEmpty() && key.equals(p.getString(SELFTEST_KEY, ""))) {
            return HostedSelftest.parse(p.getString(SELFTEST_OUT, ""), p.getInt(SELFTEST_STATUS, -1), false);
        }
        if (memo != null && key.equals(memoKey) && SystemClock.elapsedRealtime() - memoAt < UNSETTLED_MS) {
            return memo;
        }
        File root = HostedRun.root(c);
        File log = new File(HostedRun.out(root), "selftest.log");
        log.getParentFile().mkdirs();
        long t0 = SystemClock.elapsedRealtime();
        int status = -1;
        boolean timedOut = false;
        int pid = Render.spawn(new String[] {engine.getPath(), "--selftest"}, HostedRun.environment(System.getenv()), log.getPath(),
                c.getFilesDir().getPath(), false);
        if (pid > 0) {
            long killedAt = 0;
            boolean ended = false;
            try {
                while (!ended) {
                    ended = !Render.alive(pid);
                    if (ended) {
                        break;
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (!timedOut && now - t0 > SELFTEST_TIMEOUT_MS) {
                        timedOut = true;
                        killedAt = now;
                        Render.forceKill(pid);
                    } else if (timedOut && now - killedAt > 3000) {
                        break;
                    }
                    Thread.sleep(20);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            status = ended ? Render.endStatus(pid) : -1;
        }
        // only the lines the parser reads are kept (the verdict is the last line: a cut at the first N characters would lose it)
        String out = HostedSelftest.digest(readCapped(log));
        HostedSelftest.Result r = HostedSelftest.parse(out, status, timedOut);
        AppLog.note(c, "hosted: selftest: " + r.summary() + " (" + (SystemClock.elapsedRealtime() - t0) + " ms)");
        if (r.settled() && !sha.isEmpty()) {
            p.edit().putString(SELFTEST_KEY, key).putString(SELFTEST_OUT, out).putInt(SELFTEST_STATUS, status).apply();
        }
        memo = r;
        memoKey = key;
        memoAt = SystemClock.elapsedRealtime();
        return r;
    }

    /** The engine's output, all of it up to 4 MB (past that the first and the last 2 MB: the host line and the verdict). */
    private static String readCapped(File log) {
        final int cap = 4 << 20;
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(log, "r")) {
            long len = f.length();
            byte[] b;
            if (len <= cap) {
                b = new byte[(int) len];
                f.readFully(b);
            } else {
                b = new byte[cap];
                f.readFully(b, 0, cap / 2);
                f.seek(len - cap / 2);
                f.readFully(b, cap / 2, cap / 2);
            }
            return new String(b, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";      // an empty answer reads as "did not start"
        }
    }

    /**
     * Forgets what was kept of the engine's check and runs the checks again (blocking): the way out for a phone that was refused
     * (after an update the key changes by itself; this is for the rest, a toggled setting, a flaky first run).
     */
    static synchronized HostedGate.Verdict recheck(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(SELFTEST_KEY).apply();
        memo = null;
        memoKey = "";
        return check(c);
    }
}

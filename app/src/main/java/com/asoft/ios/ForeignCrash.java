package com.asoft.ios;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Whose crash an uncaught exception is (AppExit's handler). A phone maker's code runs inside our process: A#365,
 * a nubia game assistant (com.zte.gameassist.app.GameActivityStub$WorkHandler, a HandlerThread of its own) threw a
 * NullPointerException, and the app's handler, which hands every uncaught exception on to Android's own, ended the
 * whole process: an iOS 26 setup's running step was lost, and the report read "The app crashed while the iOS 26
 * setup was running", as if the app's code were at fault. Two things come out of looking at the stack:
 *   the record says that code that is not the app's crashed inside the app, and names its packages;
 *   such a crash ends only its own thread (the handler does not pass it on), under the rules of contain().
 * Pure (ForeignCrashTest): the stack's frames and a clock go in, a verdict comes out.
 *
 * The rule, and why:
 *   - the app's own code is "com.asoft." and the libraries built into the APK ("org.conscrypt.": its own
 *     package, not the system's com.android.org.conscrypt). One frame of it anywhere in the exception, its
 *     causes or its suppressed exceptions makes the crash ours, however many platform frames sit around it: an
 *     app worker thread called through Handler, Executor or AsyncTask frames stays ours;
 *   - the platform's own packages (PLATFORM) are not "foreign code": a stack of them alone is an Android thread
 *     failing, and that keeps today's behaviour (the app ends);
 *   - a crash is foreign when no frame is ours and at least one is neither ours nor the platform's;
 *   - it is contained (the thread ends, the process goes on) when it is foreign, not on the main thread, no Error
 *     is in the cause chain (OutOfMemoryError, StackOverflowError, NoClassDefFoundError: the process may be in a
 *     state no thread can leave) and the Guard allows it (a thread that crashes again and again ends the app as
 *     before).
 */
final class ForeignCrash {
    private ForeignCrash() {}

    /** The app's code: its own package and the libraries in its APK. */
    private static final String[] OURS = {"com.asoft.", "org.conscrypt."};

    /**
     * The platform's own packages (what android.jar and libcore hold, and what Zygote starts a thread in). A phone
     * maker's code (com.zte., com.miui., com.samsung., com.oplus., com.vivo.) and Google's apps' (com.google.) are
     * not in it.
     */
    private static final String[] PLATFORM = {"java.", "javax.", "kotlin.", "kotlinx.", "android.", "androidx.", "com.android.",
            "dalvik.", "libcore.", "sun.", "jdk.", "com.sun.", "org.json.", "org.xml.", "org.w3c.", "org.xmlpull.",
            "org.apache.harmony.", "org.apache.http."};

    private static boolean startsWithAny(String s, String[] prefixes) {
        for (String p : prefixes) {
            if (s.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    static boolean isOurs(String className) {
        return startsWithAny(className, OURS);
    }

    static boolean isPlatform(String className) {
        return startsWithAny(className, PLATFORM);
    }

    /** What the stack says. */
    static final class Verdict {
        /** A frame of the app's own code is in it (the exception, a cause or a suppressed one). */
        final boolean ours;
        /** An Error is in the cause chain. */
        final boolean error;
        /** The packages of the frames that are neither ours nor the platform's, top of the stack first ("com.zte.gameassist"). */
        final List<String> packages;
        /** The exception's class and its top foreign frame, for "the same crash again" ("NullPointerException@com.zte.gameassist.app.GameActivityStub.unregisterObserver"). */
        final String signature;

        Verdict(boolean ours, boolean error, List<String> packages, String signature) {
            this.ours = ours;
            this.error = error;
            this.packages = Collections.unmodifiableList(packages);
            this.signature = signature;
        }

        /** Code that is not the app's took part and none of the app's did. */
        boolean foreign() {
            return !ours && !packages.isEmpty();
        }
    }

    /** At most this many causes and suppressed exceptions are read (a chain can loop or be made huge). */
    private static final int MAX_EXCEPTIONS = 32;
    /** The packages a record names. */
    private static final int MAX_PACKAGES = 3;

    /** @e's frames, its causes' and its suppressed exceptions' (the chain first), as a verdict. */
    static Verdict classify(Throwable e) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> chain = new ArrayList<>();
        boolean error = false;
        for (Throwable t = e; t != null && seen.add(t) && chain.size() < MAX_EXCEPTIONS; t = t.getCause()) {
            chain.add(t);
            error |= t instanceof Error;
        }
        List<Throwable> all = new ArrayList<>(chain);
        for (Throwable t : chain) {
            for (Throwable s : t.getSuppressed()) {
                if (all.size() < MAX_EXCEPTIONS && seen.add(s)) {
                    all.add(s);
                }
            }
        }
        boolean ours = false;
        List<String> packages = new ArrayList<>();
        String signature = null;
        for (Throwable t : all) {
            for (StackTraceElement f : t.getStackTrace()) {
                String cls = f.getClassName();
                if (cls == null) {
                    continue;
                }
                if (isOurs(cls)) {
                    ours = true;
                } else if (!isPlatform(cls)) {
                    String pkg = group(cls);
                    if (!packages.contains(pkg) && packages.size() < MAX_PACKAGES) {
                        packages.add(pkg);
                    }
                    if (signature == null) {
                        signature = e.getClass().getName() + "@" + cls + "." + f.getMethodName();
                    }
                }
            }
        }
        return new Verdict(ours, error, packages, signature == null ? e.getClass().getName() : signature);
    }

    /** A class's package cut to three names: "com.zte.gameassist.app.GameActivityStub$WorkHandler" is "com.zte.gameassist". */
    static String group(String className) {
        int dot = className.lastIndexOf('.');
        String pkg = dot < 0 ? className : className.substring(0, dot);
        String[] seg = pkg.split("\\.");
        return seg.length <= 3 ? pkg : seg[0] + "." + seg[1] + "." + seg[2];
    }

    /** The thread-ending decision's rate limit: a foreign thread that crashes again and again ends the app as before. */
    static final class Guard {
        /** More than this many contained crashes within WINDOW_MS ... */
        static final int MAX_IN_WINDOW = 5;
        static final long WINDOW_MS = 60_000;
        /** ... or this many in one process's life, and the app ends with the next one. */
        static final int MAX_TOTAL = 50;

        private final ArrayDeque<Long> times = new ArrayDeque<>();
        private int total;
        private final Set<String> signatures = new HashSet<>();

        /** Whether one more contained crash is allowed at @nowMs; counted when it is. */
        synchronized boolean allow(long nowMs) {
            while (!times.isEmpty() && nowMs - times.peekFirst() >= WINDOW_MS) {
                times.pollFirst();
            }
            if (times.size() >= MAX_IN_WINDOW || total >= MAX_TOTAL) {
                return false;
            }
            times.addLast(nowMs);
            total++;
            return true;
        }

        /** True the first time @signature comes in this process: only that one gets a record (a crash that repeats must not push the other records out). */
        synchronized boolean first(String signature) {
            return signatures.add(signature);
        }

        synchronized int total() {
            return total;
        }
    }

    /** How a crash ends. */
    enum Outcome {
        /** Not ours to judge as foreign: the app ends, with today's text. */
        OURS,
        /** Foreign: its thread ends, the app goes on. */
        CONTAINED,
        /** Foreign, but on the main thread: the app ends. */
        MAIN_THREAD,
        /** Foreign, but an Error: the app ends. */
        ERROR,
        /** Foreign, but the Guard's limit is reached: the app ends. */
        TOO_MANY;

        /** Whether only the thread ends. */
        boolean contained() {
            return this == CONTAINED;
        }
    }

    /** The decision for a crash with @v on a thread that is the main thread or not, at @nowMs; @guard counts the contained ones. */
    static Outcome decide(Verdict v, boolean mainThread, Guard guard, long nowMs) {
        if (!v.foreign()) {
            return Outcome.OURS;
        }
        if (mainThread) {
            return Outcome.MAIN_THREAD;
        }
        if (v.error) {
            return Outcome.ERROR;
        }
        return guard.allow(nowMs) ? Outcome.CONTAINED : Outcome.TOO_MANY;
    }

    // -- the texts

    /**
     * The record's one line for a foreign crash: "Code that is not the app's (com.zte.gameassist) crashed inside the
     * app while the iOS 26 setup was running: NullPointerException: ...". @activity: what was going on (null: nothing).
     */
    static String what(Verdict v, String activity, Throwable e) {
        String msg = e.getMessage();
        return "Code that is not the app's (" + String.join(", ", v.packages) + ") crashed inside the app"
                + (activity == null || activity.trim().isEmpty() ? "" : " while " + activity.trim()) + ": "
                + e.getClass().getSimpleName() + (msg == null ? "" : ": " + msg);
    }

    /** What became of the app and the thread, for the record's table. */
    static String outcome(Outcome o, String thread) {
        switch (o) {
            case CONTAINED:
                return "only the thread \"" + thread + "\" ended; the app and what it was doing went on";
            case MAIN_THREAD:
                return "it was the app's main thread, so the app ended";
            case ERROR:
                return "an Error (not an Exception) was in it, so the app ended: the process may not be in a state to go on";
            case TOO_MANY:
                return "more than " + Guard.MAX_IN_WINDOW + " such crashes within " + Guard.WINDOW_MS / 1000 + " s (or "
                        + Guard.MAX_TOTAL + " in all), so the app ended";
            default:
                return "the app ended";
        }
    }

    /** The record's "reason" line. */
    static String reason(Outcome o) {
        return o.contained() ? "an uncaught exception on a thread of code that is not the app's, seen by the app's uncaught-exception handler,"
                + " which ended that thread only"
                : "an uncaught exception, seen by the app's uncaught-exception handler";
    }
}

package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;

/**
 * The phone's side of Android's child process limit (HostedPhantom decides, HostedLimitText words it, HostedLift holds the lift's
 * and the undo's state handling): what an app can read alone (Settings.Global settings_enable_monitor_phantom_procs), what only
 * adb's shell can (the device config's limit, read and written through the app's own Wireless debugging pairing, WirelessAdb),
 * the user's answer "I lifted it another way", and the values the app replaced when it lifted the limit, kept for the Undo. The adb
 * calls block: never on the main thread. HostedAdbReach decides whether adb is worth asking at all (no port search when Wi-Fi or
 * Wireless debugging is off, one short search per try, a failed try remembered for two minutes), so a phone that is paired but out
 * of reach costs a Start moments, not the 24 s of two searches by each of the panel, the screen and the service.
 */
final class HostedPhantomAccess {
    private HostedPhantomAccess() {}

    private static final String PREFS = "hosted27";
    private static final String ACK = "phantom-ack", APPLIED = "phantom-applied", BEFORE_MONITOR = "phantom-before-monitor",
            BEFORE_MAX = "phantom-before-max";
    /** How long a read through adb stands in for the next ones (the panel polls; adb is asked when a run starts or the user asks). */
    private static final long FRESH_MS = 10 * 60_000L;

    /** The last read through adb (this process); cachedAt is SystemClock.elapsedRealtime, 0 when there is none. */
    private static volatile long cachedAt;
    private static volatile HostedPhantom.AdbRead cached;
    /** The last try through adb that failed (this process). */
    private static final HostedAdbReach.Memo MEMO = new HostedAdbReach.Memo();

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** adb's shell for HostedLift: ruled out at once (HostedAdbReach.cannot) where no search could find the port, else @searchMs of search. */
    private static HostedLift.Shell shell(Context c, int searchMs) {
        return (command, timeoutMs) -> {
            String why = HostedAdbReach.cannot(facts(c));
            if (why != null) {
                throw new HostedAdbReach.Unreachable(why);
            }
            return WirelessAdb.shell(c, command, timeoutMs, searchMs);
        };
    }

    /** What the phone says about the pairing and the network now (cheap, no network call). */
    private static HostedAdbReach.Facts facts(Context c) {
        HostedAdbReach.Facts f = new HostedAdbReach.Facts();
        f.supported = WirelessAdb.supported();
        f.paired = WirelessAdb.paired(c);
        f.refused = WirelessAdb.refused(c);
        f.wirelessDebugging = WirelessAdb.switchedOn(c);
        f.wifi = WirelessAdb.wifiConnected(c);
        f.epoch = WirelessAdb.epoch();
        return f;
    }

    /** The values the app saved before it first changed the settings (prefs). */
    private static HostedLift.Store store(Context c) {
        return new HostedLift.Store() {
            @Override
            public boolean applied() {
                return prefs(c).getBoolean(APPLIED, false);
            }

            @Override
            public HostedPhantom.AdbRead saved() {
                SharedPreferences p = prefs(c);
                if (!p.getBoolean(APPLIED, false)) {
                    return null;
                }
                HostedPhantom.AdbRead r = new HostedPhantom.AdbRead();
                r.monitor = p.getString(BEFORE_MONITOR, null);
                r.max = p.getLong(BEFORE_MAX, -1);
                return r;
            }

            @Override
            public void save(HostedPhantom.AdbRead before) {
                SharedPreferences.Editor e = prefs(c).edit().putBoolean(APPLIED, true).putLong(BEFORE_MAX, before.max);
                if (before.monitor == null) {
                    e.remove(BEFORE_MONITOR);
                } else {
                    e.putString(BEFORE_MONITOR, before.monitor);
                }
                e.commit();
            }

            @Override
            public void clear() {
                prefs(c).edit().remove(APPLIED).remove(BEFORE_MONITOR).remove(BEFORE_MAX).commit();
            }
        };
    }

    /** What the app can read alone, plus the last adb read while it is fresh. */
    static HostedPhantom.Reading local(Context c) {
        HostedPhantom.Reading r = new HostedPhantom.Reading();
        r.sdk = Build.VERSION.SDK_INT;
        try {
            String v = android.provider.Settings.Global.getString(c.getContentResolver(), HostedPhantom.FLAG);
            r.monitor = v == null || v.trim().isEmpty() ? null : v.trim();
        } catch (RuntimeException e) {
            r.monitor = null;
        }
        r.acked = prefs(c).getBoolean(ACK, false);
        r.skipped = (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && HostedGate.skipsOf(new File(HostedRun.root(c), HostedGate.DEV_FILE)).contains("phantom");
        HostedPhantom.AdbRead a = cached;
        if (a != null && cachedAt != 0 && SystemClock.elapsedRealtime() - cachedAt < FRESH_MS) {
            // the number is what only adb can give; the switch is read here every time (free), so a switch the user flips
            // after the adb read is seen at once, and adb's value only fills in a switch this app could not read
            r.maxRead = true;
            r.max = a.max;
            if (r.monitor == null) {
                r.monitor = a.monitor;
            }
        }
        if (HostedPhantom.ackContradicted(r)) {
            // a real read shows the limit in force: "I lifted it another way" was wrong, and is taken back
            setAck(c, false);
            r.acked = false;
            AppLog.note(c, "hosted: child process limit: a read through adb shows it in force; the answer \"lifted another way\" is taken back");
        }
        return r;
    }

    /**
     * Why adb is out of reach as far as is known without asking it (Wi-Fi off, Wireless debugging off, the key refused, or a try
     * that failed a moment ago and nothing changed since); null when it is worth a try.
     */
    static String adbTrouble(Context c) {
        return HostedAdbReach.trouble(facts(c), SystemClock.elapsedRealtime(), MEMO);
    }

    /** Asking adb is worth a try now: paired, the key accepted, Wi-Fi and Wireless debugging not known to be off, no failure a moment ago. */
    static boolean adbUsable(Context c) {
        return adbTrouble(c) == null;
    }

    private static void remember(HostedPhantom.AdbRead r) {
        cached = r;
        cachedAt = r == null ? 0 : SystemClock.elapsedRealtime();
    }

    /**
     * One read through adb's shell (blocking); remembered for a while. The user asked for it (the lift's first step): the memory of a
     * failed try is ignored and the port search takes its usual time. Throws with a sentence for the screen.
     */
    static HostedPhantom.AdbRead readViaAdb(Context c) throws IOException {
        return fetch(c, true);
    }

    private static HostedPhantom.AdbRead fetch(Context c, boolean force) throws IOException {
        HostedPhantom.AdbRead r = HostedAdbReach.fetch(facts(c), SystemClock.elapsedRealtime(), force, MEMO,
                () -> HostedLift.read(shell(c, force ? WirelessAdb.SEARCH_MS : HostedAdbReach.SEARCH_MS)));
        remember(r);
        return r;
    }

    /** As {@link #read(Context, boolean, boolean)} for a read nobody asked for: Start, the service, the screen opening. */
    static HostedPhantom.Reading read(Context c, boolean adb) {
        return read(c, adb, false);
    }

    /**
     * What is known now; @adb: ask adb as well when the pairing is there (blocking); @force: the user asked (the screen's Check
     * again), so a failed try a moment ago does not stand in. Also says how the pairing stands, for the screen's words.
     */
    static HostedPhantom.Reading read(Context c, boolean adb, boolean force) {
        if (adb) {
            try {
                fetch(c, force);
            } catch (HostedAdbReach.Unreachable e) {
                // ruled out, or failed a moment ago: no search was made; say it only when there is a pairing to speak of
                if (WirelessAdb.paired(c)) {
                    AppLog.note(c, "hosted: child process limit: adb not asked: " + e.getMessage());
                }
            } catch (IOException e) {
                AppLog.note(c, "hosted: child process limit: the adb read failed: " + failure(e));
            }
        }
        HostedPhantom.Reading r = local(c);
        HostedAdbReach.Facts f = facts(c);
        r.paired = f.paired && !f.refused;
        r.adbFailure = r.paired ? adbTrouble(c) : null;
        return r;
    }

    /** What went wrong, in the screen's words: WirelessAdb's own sentence for a connection that failed, else the exception's. */
    static String failure(Exception e) {
        if (e instanceof HostedAdbReach.Unreachable) {
            return e.getMessage();
        }
        return WirelessAdb.lastError != null ? WirelessAdb.lastError : String.valueOf(e.getMessage());
    }

    static HostedPhantom.State state(Context c, boolean adb) {
        return HostedPhantom.decide(read(c, adb));
    }

    /**
     * The limit's state at the moment a run was killed, from a fresh read through adb: the cached read can be ten minutes old and
     * Android may have reset the number since. Null when adb cannot be asked or the read failed (the state from the start stands).
     * Blocking.
     */
    static HostedPhantom.State stateAtKill(Context c) {
        if (!adbUsable(c)) {
            return null;
        }
        try {
            fetch(c, false);
        } catch (IOException e) {
            AppLog.note(c, "hosted: child process limit: the adb read at the kill failed: " + failure(e));
            return null;
        }
        return HostedPhantom.decide(local(c));
    }

    // -- the user's answer

    static void setAck(Context c, boolean on) {
        prefs(c).edit().putBoolean(ACK, on).apply();
    }

    // -- the lift and its undo

    /** The app changed the two settings and has not put them back. */
    static boolean appliedByApp(Context c) {
        return store(c).applied();
    }

    /**
     * Lifts the limit through adb (HostedLift.apply keeps the values to go back to while a lift stands), reads the settings again.
     * True when the read afterwards shows the limit lifted. The caller asked the user first.
     */
    static boolean apply(Context c, HostedPhantom.AdbRead before) throws IOException {
        AppLog.note(c, "hosted: child process limit: lifting it through adb (switch " + before.monitor + ", limit "
                + (before.max < 0 ? "not set" : before.max) + " now" + (appliedByApp(c) ? "; the values from before the first lift are kept" : "") + ")");
        HostedPhantom.AdbRead after;
        try {
            after = HostedLift.apply(shell(c, WirelessAdb.SEARCH_MS), store(c), before);
        } catch (IOException e) {
            remember(null);
            throw e;
        }
        remember(after);
        MEMO.forget();
        boolean lifted = HostedPhantom.liftedBy(after, Build.VERSION.SDK_INT);
        AppLog.note(c, "hosted: child process limit: after the lift switch " + after.monitor + ", limit "
                + (after.max < 0 ? "not set" : after.max) + (lifted ? ": lifted" : ": still on"));
        if (lifted) {
            setAck(c, false);
        }
        return lifted;
    }

    /**
     * Puts the two settings back to what {@link #apply} replaced and checks it (HostedLift.undo). Throws, with the saved values kept,
     * when nothing was changed, adb fails, or the settings do not hold the saved values afterwards.
     */
    static void undo(Context c) throws IOException {
        try {
            HostedPhantom.AdbRead after = HostedLift.undo(shell(c, WirelessAdb.SEARCH_MS), store(c));
            remember(after);
            MEMO.forget();
            AppLog.note(c, "hosted: child process limit: put back (switch " + after.monitor + ", limit " + (after.max < 0 ? "not set" : after.max) + ")");
        } catch (IOException e) {
            remember(null);
            AppLog.note(c, "hosted: child process limit: the undo did not work: " + e.getMessage());
            throw e;
        }
    }
}

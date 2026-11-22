package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;

/**
 * The phone's side of Android's child process limit (HostedPhantom decides, HostedLimitText words it): what an app can read
 * alone (Settings.Global settings_enable_monitor_phantom_procs), what only adb's shell can (the device config's limit, read and
 * written through the app's own Wireless debugging pairing, WirelessAdb), the user's answer "I lifted it another way", and the
 * values the app replaced when it lifted the limit, kept for the Undo. The adb calls block (a connection, up to ~10 s with
 * Wireless debugging off): never on the main thread.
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

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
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
        return r;
    }

    /** The app is paired with Wireless debugging and it is on: an adb call has a chance. */
    static boolean adbUsable(Context c) {
        return WirelessAdb.paired(c) && !WirelessAdb.refused(c) && WirelessAdb.switchedOn(c) != 0;
    }

    /** One read through adb's shell (blocking); remembered for a while. Throws with a sentence for the screen. */
    static HostedPhantom.AdbRead readViaAdb(Context c) throws IOException {
        String out = WirelessAdb.shell(c, HostedPhantom.readCommand(), 10_000);
        HostedPhantom.AdbRead r = HostedPhantom.parseRead(out);
        if (r == null) {
            throw new IOException("adb's answer was not what the app asked for (" + abbreviate(out) + ")");
        }
        cached = r;
        cachedAt = SystemClock.elapsedRealtime();
        return r;
    }

    private static String abbreviate(String s) {
        String t = s == null ? "" : s.replace('\n', ' ').trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    /** What is known now; @adb: ask adb as well when the pairing is there (blocking). */
    static HostedPhantom.Reading read(Context c, boolean adb) {
        if (adb && adbUsable(c)) {
            try {
                readViaAdb(c);
            } catch (IOException e) {
                AppLog.note(c, "hosted: child process limit: the adb read failed: " + e.getMessage());
            }
        }
        return local(c);
    }

    static HostedPhantom.State state(Context c, boolean adb) {
        return HostedPhantom.decide(read(c, adb));
    }

    // -- the user's answer

    static void setAck(Context c, boolean on) {
        prefs(c).edit().putBoolean(ACK, on).apply();
    }

    // -- the lift and its undo

    /** The app changed the two settings and has not put them back. */
    static boolean appliedByApp(Context c) {
        return prefs(c).getBoolean(APPLIED, false);
    }

    /**
     * Lifts the limit through adb: keeps @before (what adb read just now, for the Undo), writes the two settings, reads them
     * again. True when the read afterwards shows the limit lifted. The caller asked the user first.
     */
    static boolean apply(Context c, HostedPhantom.AdbRead before) throws IOException {
        // the values to go back to are kept first: a lift that fails half way can still be undone
        SharedPreferences.Editor e = prefs(c).edit().putBoolean(APPLIED, true).putLong(BEFORE_MAX, before.max);
        if (before.monitor == null) {
            e.remove(BEFORE_MONITOR);
        } else {
            e.putString(BEFORE_MONITOR, before.monitor);
        }
        e.commit();
        AppLog.note(c, "hosted: child process limit: lifting it through adb (was switch " + before.monitor + ", limit "
                + (before.max < 0 ? "not set" : before.max) + ")");
        WirelessAdb.shell(c, HostedPhantom.applyCommand(), 15_000);
        HostedPhantom.AdbRead after = readViaAdb(c);
        boolean lifted = HostedPhantom.liftedBy(after, Build.VERSION.SDK_INT);
        AppLog.note(c, "hosted: child process limit: after the lift switch " + after.monitor + ", limit "
                + (after.max < 0 ? "not set" : after.max) + (lifted ? ": lifted" : ": still on"));
        if (lifted) {
            setAck(c, false);
        }
        return lifted;
    }

    /** Puts the two settings back to what {@link #apply} replaced. Throws when there is nothing to put back or adb fails. */
    static void undo(Context c) throws IOException {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(APPLIED, false)) {
            throw new IOException("the app has not changed these settings");
        }
        HostedPhantom.AdbRead before = new HostedPhantom.AdbRead();
        before.monitor = p.getString(BEFORE_MONITOR, null);
        before.max = p.getLong(BEFORE_MAX, -1);
        AppLog.note(c, "hosted: child process limit: putting it back (switch " + before.monitor + ", limit "
                + (before.max < 0 ? "not set" : before.max) + ")");
        WirelessAdb.shell(c, HostedPhantom.undoCommand(before), 15_000);
        p.edit().remove(APPLIED).remove(BEFORE_MONITOR).remove(BEFORE_MAX).commit();
        cached = null;
        cachedAt = 0;
        try {
            readViaAdb(c);
        } catch (IOException ignored) {
            // the settings are back; the next read says how things stand
        }
    }
}

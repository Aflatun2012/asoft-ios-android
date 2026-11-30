package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Installs iOS 16 from Apple in the foreground (PhoneSetup), iOS 26 / watchOS (PhoneSetup26) or iOS 27's image set
 * for the hosted XNU mode (PhoneSetupHosted), one at a time, with a notification that says how far it
 * is and Pause / Cancel on it. Its state is static, as Guest's is: the setup screen reads it twice a
 * second. Pause keeps everything done so far: the download stops at once (finished chunks stay), a
 * helper VM step finishes first (it cannot be resumed half way). Cancel deletes what was made.
 */
public class SetupService extends Service {
    private static final String CHANNEL = "setup";
    private static final int NOTE = 3;

    /** What the screens show; written by the setup thread. */
    static final class State {
        volatile String step = "";              // PhoneSetup.STEPS, "done" at the end, "" before a run
        volatile int pct = -1;
        volatile String text = "";
        volatile String error;                  // why it stopped, in plain words; null while it runs or when done
        volatile String record;                 // the record of that stop (SetupRecord), for the screens' Share log; null without one
        volatile boolean running, paused, waitingForWifi, waitingForNetwork, finished, held;
        /** "Pause after this step" was asked on a step that cannot pause at once; the pause comes between that step and the next (PauseAfter). */
        volatile boolean pauseAfter;
        volatile String holdNote;               // while held for heat or battery: why, in plain words (HoldRule.Hold.note)
        volatile String slowNote;               // after the screen went off, while QEMU may run on slow cores only (FirstStartDiag.slowCoresNote)
        volatile String target = "ios16";       // "ios16" (PhoneSetup), "a26" (PhoneSetup26: iOS 26 and/or watchOS) or "hosted27" (PhoneSetupHosted)
        /** With target "hosted27": the run is an update of a finished set (PhoneSetupHosted.update), not the setup that makes one. */
        volatile boolean update;
        volatile List<IpswFetch.Item> items = new ArrayList<>();
        volatile long received;
        volatile int connections;
        volatile String servers = "";
        volatile double mbps;                   // smoothed over the last seconds
        final List<String> log = new ArrayList<>();
    }

    /** The hosted setup's target, as State.target and the start intent's "what" say it ("ios16" and "a26" are the others'); also its steps' group. */
    static final String HOSTED27 = "hosted27";

    static final State state = new State();
    private static volatile boolean cancel, pause;
    private static volatile Thread worker;
    private static volatile SetupService instance;
    private PowerManager.WakeLock wakeLock, screenLock;
    private ConnectivityManager.NetworkCallback netCallback;
    private volatile boolean unmetered = true, online = true;

    /**
     * Keep the display on while a setup runs (a screen wake lock), even when the setup's screen is not the one
     * showing: Android moves the app to its slow cores when the screen sleeps. On by default; Settings turns it
     * off. It does not change the brightness. The setup screen's own FLAG_KEEP_SCREEN_ON stays as the fallback.
     */
    static boolean keepScreen(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("keep-screen-on", true);
    }

    /** The setup page's small window (SmallWindow): leaving the page while a setup runs keeps it in picture-in-picture. On unless switched off. */
    static boolean smallWindow(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("small-window", true);
    }

    static void setSmallWindow(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("small-window", on).apply();
    }

    static void setKeepScreen(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("keep-screen-on", on).apply();
        SetupService s = instance;
        if (s != null) {
            s.applyScreenLock();
        }
    }

    /** Acquires or releases the screen wake lock to match the switch and whether a setup runs. */
    private synchronized void applyScreenLock() {
        boolean on = state.running && keepScreen(this);
        if (on && screenLock == null) {
            try {
                screenLock = getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "asoft:setup-screen");
                screenLock.setReferenceCounted(false);
                screenLock.acquire();
            } catch (RuntimeException e) {
                AppLog.note(this, "keep screen on during the setup: " + e);
                screenLock = null;
            }
        } else if (!on && screenLock != null) {
            try {
                if (screenLock.isHeld()) {
                    screenLock.release();
                }
            } catch (RuntimeException ignored) {
                // already gone
            }
            screenLock = null;
        }
    }

    /**
     * The setups' wait for heat (HoldRule): a running setup pauses while Android reports the phone's heat as severe
     * or worse. On by default; Settings turns it off, for a phone that reports severe while it is barely warm, and
     * then nothing pauses a setup for heat, critical included (HoldRule.seen). Read at every look of a rule, so a
     * change takes effect in a running setup.
     */
    static boolean heatWait(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("wait-when-hot", true);
    }

    static void setHeatWait(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("wait-when-hot", on).apply();
        AppLog.note(c, "settings: pause setup when hot: " + (on ? "on" : "off"));
    }

    static boolean wifiOnly(Context c) {
        return c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("wifi-only", true);
    }

    static void setWifiOnly(Context c, boolean on) {
        c.getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("wifi-only", on).apply();
    }

    static void start(Context c) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", "ios16"));
    }

    /** iOS 26 and/or watchOS (PhoneSetup26.setWants says which), from Apple. */
    static void startA26(Context c) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", "a26"));
    }

    /** iOS 27's image set (PhoneSetupHosted), from Apple on this phone, for the hosted XNU mode (a build that carries its engine). */
    static void startHosted(Context c) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", HOSTED27));
    }

    /**
     * An update of iOS 27's finished image set to this build's kernel and seed (PhoneSetupHosted.update): the same service, lock
     * and notification as its setup, and nothing of the set is written until the new files are all made.
     */
    static void startHostedUpdate(Context c) {
        c.startForegroundService(new Intent(c, SetupService.class).setAction("start").putExtra("what", HOSTED27).putExtra("update", true));
    }

    /** The hosted setup's service runs (or last ran) an update of a finished set. */
    static boolean hostedUpdate() {
        return state.update && HOSTED27.equals(state.target);
    }

    /** The title for the run the state names: an update of iOS 27 has its own. */
    static String title(State s, boolean done) {
        return s.update && HOSTED27.equals(s.target) ? HostedUpdate.title(done) : title(s.target, done);
    }

    /** The notification's title for a run of @target ("ios16", "a26" or "hosted27"), running or @done. */
    static String title(String target, boolean done) {
        if (HOSTED27.equals(target)) {
            return done ? "iOS 27's image set is made" : "Installing iOS 27";
        }
        if (!"a26".equals(target)) {
            return done ? "iOS 16 is set up" : "Installing iOS 16";
        }
        return done ? "iOS 26 / watchOS are set up" : "Installing iOS 26 / watchOS";
    }

    /**
     * The step can pause: a download, a decrypt (both go on where they were), a helper VM job (held). The hosted setup
     * has two downloads (Apple's files and the helper files: both stop and start again, the kit from its beginning), a
     * decrypt (it stops at its next cluster) and the seed job (the helper VM is held, not stopped) that pause, and four steps
     * that do not: the hash lists, the check, the kernel and the manifest read or copy a file in one go and would have to
     * start over.
     */
    static boolean pausable(String step) {
        if (step.startsWith(PhoneSetupHosted.GROUP + ":")) {
            return step.endsWith(":fetch") || step.endsWith(":decrypt") || isHostedKit(step) || step.endsWith(":seed");
        }
        return "ipsw".equals(step) || step.isEmpty() || step.endsWith(":fetch") || step.endsWith(":decrypt")
                || step.contains(":") && !(step.endsWith(":firstboot") || step.endsWith(":wallpaper") || step.endsWith(":pack")
                        || step.endsWith(":unpack"));
    }

    /** The hosted setup's kit step ("hosted27:kit"): a small download of ours, not Apple's. */
    private static boolean isHostedKit(String step) {
        return (PhoneSetupHosted.GROUP + ":kit").equals(step);
    }

    static void pause(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause"));
    }

    /**
     * "Pause after this step", for a step that cannot pause at once: the step runs on untouched, and the setup pauses
     * when it has ended, before the next one starts (PauseAfter). Resume then goes on with the next step.
     */
    static void pauseAfter(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause-after"));
    }

    /** Takes that request back: the setup goes on through the step's end. */
    static void dropPauseAfter(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("pause-after-drop"));
    }

    /** Cancel of whatever the service ran last (State.target): for the running service, which knows its own target. */
    static void cancel(Context c) {
        c.startService(new Intent(c, SetupService.class).setAction("cancel"));
    }

    /**
     * Cancel of @target's setup ("ios16", "a26" or "hosted27"). The service's state says which target ran last, and a
     * fresh process says "ios16": a Cancel of a stopped run (nothing in the service) names its target, so that it
     * deletes that setup's work and not another's (SetupCancel).
     */
    static void cancel(Context c, String target) {
        c.startService(new Intent(c, SetupService.class).setAction("cancel").putExtra("what", target));
    }

    static boolean busy() {
        return worker != null;
    }

    /**
     * A system that a finished run of @target ("ios16", "a26" or "hosted27") set up was removed (Installer.remove, the
     * hosted screen's Remove): the setup screens stop saying it is set up, and so does the notification the run left.
     */
    static void forget(Context c, String target) {
        if (worker != null || !target.equals(state.target) || !state.finished) {
            return;
        }
        state.finished = false;
        state.step = "";
        state.pct = -1;
        state.text = "";
        state.items = new ArrayList<>();
        c.getSystemService(NotificationManager.class).cancel(NOTE);
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private Notification note(String text, int pct) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Setup", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, SetupActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        // the slow-cores note goes after the text, unless a hold note is the text (heat or battery keeps priority); the big
        // text style shows all of it when the notification is expanded
        String slow = state.slowNote;
        String shown = worker != null && slow != null && !(state.held && state.holdNote != null) ? text + "\n" + slow : text;
        shown = PauseAfter.noteText(shown, worker != null && state.pauseAfter, state.paused || pause);
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title(state, state.finished))
                .setContentText(shown)
                .setStyle(new Notification.BigTextStyle().bigText(shown))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(worker != null);
        if (worker != null) {
            if (pct >= 0) {
                n.setProgress(100, pct, false);
            } else {
                n.setProgress(0, 0, true);
            }
            if (state.paused || pause || pausable(state.step)) {
                n.addAction(new Notification.Action.Builder(null, state.paused || pause ? "Resume" : "Pause",
                        PendingIntent.getService(this, 1, new Intent(this, SetupService.class)
                                .setAction(state.paused || pause ? "start" : "pause"), PendingIntent.FLAG_IMMUTABLE)).build());
            } else {
                // a step that cannot stop halfway: the pause comes when it has ended (or the request is taken back)
                boolean asked = state.pauseAfter;
                n.addAction(new Notification.Action.Builder(null, PauseAfter.label(false, false, asked),
                        PendingIntent.getService(this, 3, new Intent(this, SetupService.class)
                                .setAction(asked ? "pause-after-drop" : "pause-after"), PendingIntent.FLAG_IMMUTABLE)).build());
            }
            n.addAction(new Notification.Action.Builder(null, "Cancel",
                    // the page asks "Cancel the install?" first: a mis-tap here must not delete a whole setup. (Request code 2,
                    // not the content intent's 0, so that the two PendingIntents never merge.)
                    PendingIntent.getActivity(this, 2, new Intent(this, SetupActivity.class)
                            .setAction(SetupActivity.ACTION_ASK_CANCEL)
                            .putExtra(SetupActivity.EXTRA_CANCEL_TARGET, state.target)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        return n.build();
    }

    private static volatile long coresCheckedAt;

    /**
     * Looks at the phone while a setup runs: when the screen is off and the QEMU @pid of the current step may run on slow
     * cores only (Android gives an app the slow cores once the screen sleeps), the notification and the setup screens say
     * so, and the note stays until QEMU has a fast core again (also after the screen is on: it is read then). @pid 0 or less
     * (no QEMU) clears it. Changes state only
     * while a setup runs; never throws. Called from the loops that watch the setup's QEMU (Helper, PhoneSetup, PhoneSetup26).
     */
    static void checkCores(Context c, int pid) {
        try {
            if (!state.running) {
                return;
            }
            long nowMs = android.os.SystemClock.elapsedRealtime();
            if (pid > 0 && nowMs - coresCheckedAt < 15_000) {
                return;         // the loops pass every 0.5 to 30 s: about every 15 s is often enough
            }
            coresCheckedAt = nowMs;
            boolean screenOn = true, slow = false;
            PowerManager pm = c.getSystemService(PowerManager.class);
            if (pm != null && pid > 0) {
                screenOn = pm.isInteractive();
                slow = FirstStartDiag.onlySlowCores(RunStats.cpus(pid), FirstStartDiag::readCapacity,
                        FirstStartDiag.bestCapacity(FirstStartDiag::readCapacity));
            }
            String note = FirstStartDiag.slowCoresNote(state.slowNote, screenOn, slow);
            if (java.util.Objects.equals(note, state.slowNote)) {
                return;
            }
            state.slowNote = note;
            AppLog.note(c, "setup: screen off and QEMU on slow cores only: " + (note != null ? "told the user" : "cleared"));
            SetupService s = instance;
            if (s != null && worker != null) {
                String t = state.held && state.holdNote != null ? state.holdNote : state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : "");
                s.post(t, state.pct);
            }
        } catch (RuntimeException e) {
            // a note about the cores must never stop a setup
        }
    }

    private void post(String text, int pct) {
        // a dead system_server must not stop the setup, which resumes anyway (issue 43)
        Quiet.run(this, "setup notification", () -> getSystemService(NotificationManager.class).notify(NOTE, note(text, pct)));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        String a = intent == null || intent.getAction() == null ? "start" : intent.getAction();
        startForeground(NOTE, note(state.text.isEmpty() ? "Starting" : state.text, state.pct),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        switch (a) {
            case "pause":
                if (pausable(state.step) || worker == null) {
                    pause = true;
                    state.pauseAfter = false;       // the Pause itself is the stronger of the two
                    post("Pausing: " + state.text, state.pct);
                }
                break;
            case "pause-after":
                if (PauseAfter.canRequest(worker != null, state.paused, pause, pausable(state.step))) {
                    state.pauseAfter = true;
                    AppLog.note(this, "setup: pause after " + state.step + " asked");
                    post(state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
                }
                break;
            case "pause-after-drop":
                if (state.pauseAfter) {
                    state.pauseAfter = false;
                    AppLog.note(this, "setup: pause after " + state.step + " taken back");
                    post(state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
                }
                break;
            case "cancel":
                cancel = true;
                pause = false;
                state.pauseAfter = false;
                if (worker == null) {
                    // (a Cancel that names its target, cancel(c, target), is for that setup, whatever the service ran last)
                    String target = SetupCancel.target(intent == null ? null : intent.getStringExtra("what"), state.target);
                    new Thread(() -> {
                        if (HOSTED27.equals(target) && hostedUpdate()) {
                            PhoneSetupHosted.updateCancelled(this);
                        }
                        cancelWork(this, target);
                        state.step = "";
                        state.items = new ArrayList<>();
                        stopForeground(STOP_FOREGROUND_REMOVE);
                        stopSelf();
                    }, "setup-cancel").start();
                }
                break;
            default:
                pause = false;
                if (worker == null) {
                    String what = intent == null ? null : intent.getStringExtra("what");
                    if (what != null) {
                        state.target = what;
                        // (a Resume from the notification names nothing and goes on with what ran: the setup, or the update)
                        state.update = HOSTED27.equals(what) && intent.getBooleanExtra("update", false);
                    }
                    begin();
                }
                break;
        }
        return START_NOT_STICKY;
    }

    private void watchNetwork() {
        if (netCallback != null) {
            return;
        }
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        netCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                online = true;
            }

            @Override
            public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
                online = true;
                unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            }

            @Override
            public void onLost(Network n) {
                online = false;
                unmetered = false;
            }
        };
        cm.registerDefaultNetworkCallback(netCallback);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        online = caps != null;
        unmetered = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    /**
     * Reads the real state, the way watchNetwork() does at its start: a callback that never came (the wait
     * would not end) is made up for. It only ever turns "offline" or "metered" into what the system reports now.
     */
    private void recheckNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : cm.getNetworkCapabilities(active);
        if (caps != null) {
            online = true;
            unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        }
    }

    /** Still downloading: nothing after the download needs the network. */
    private boolean downloadLeft() {
        if (HOSTED27.equals(state.target)) {
            return state.update ? PhoneSetupHosted.updateDownloadLeft(this) : PhoneSetupHosted.downloadLeft(this);
        }
        if ("a26".equals(state.target)) {
            // from the markers: at a resume the step is still empty, and a run past its downloads waited for a
            // network it did not need (2026-11-09: the iOS 26 wallpaper boot sat 30 min on "No internet connection")
            return PhoneSetup26.downloadLeft(this);
        }
        return !PhoneSetup.done(this, "ipsw") && !PhoneSetup.done(this, "disk");
    }

    /** The download waits for Wi-Fi (or any unmetered network) when the user asked for it. */
    private boolean noWifi() {
        return wifiOnly(this) && online && !unmetered && downloadLeft();
    }

    /** No network at all: the download waits for one and goes on by itself (a lost signal, flight mode). */
    private boolean noNetwork() {
        return !online && downloadLeft();
    }

    /** When the step that runs now started: its failed helper runs since then go into its record (SetupRecord). */
    private volatile long stepSince;
    /** The running run's time per step, for the works report's setup line (WorksReport.setupDone at its end). */
    private volatile SetupTimes times = new SetupTimes(System.currentTimeMillis());

    /** "the iOS 16 setup", "the iOS 26 and watchOS setup", "the iOS 27 setup": what runs, for the app's own end (AppExit). */
    private String setupName(String target) {
        if (HOSTED27.equals(target)) {
            return state.update ? "the iOS 27 update" : "the iOS 27 setup";
        }
        if (!"a26".equals(target)) {
            return "the iOS 16 setup";
        }
        boolean i26 = PhoneSetup26.wants(this, PhoneSetup26.IOS26), w = PhoneSetup26.wants(this, PhoneSetup26.WATCH);
        return "the " + (i26 && w ? "iOS 26 and watchOS" : w ? "watchOS" : "iOS 26") + " setup";
    }

    private void begin() {
        if (Guest.running()) {
            state.error = "Close iOS first (side bar > Saves > Save and close): the setup needs its memory.";
            state.record = null;
            post(state.error, -1);
            stopSelf();
            return;
        }
        if (HOSTED27.equals(state.target) && HostedService.running()) {
            state.error = "Turn iOS 27 off first: the setup needs its memory and its files.";
            state.record = null;
            post(state.error, -1);
            stopSelf();
            return;
        }
        cancel = false;
        state.pauseAfter = false;
        state.error = null;
        state.record = null;
        state.slowNote = null;
        Helper.memoryNote = null;
        state.finished = false;
        state.running = true;
        state.paused = false;
        watchNetwork();
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asoft:setup");
            wakeLock.acquire();
        }
        applyScreenLock();
        IpswFetch[] current = new IpswFetch[1];
        final String target = state.target;
        final boolean update = hostedUpdate();
        boolean a26 = "a26".equals(target);
        // a helper VM job is held (SIGSTOP) while paused, too hot or low on battery off the charger, and goes on after
        // (HoldRule: severe heat holds unless Settings switched that wait off, moderate never does; the screens and
        // the notification say why)
        HoldRule rule = new HoldRule(true);
        Helper.hold = () -> {
            HoldRule.Hold d = rule.decide(PhoneSetup26.holdThermal(this), PhoneSetup26.lowBattery(this), android.os.SystemClock.elapsedRealtime());
            boolean h = pause || d.holding;
            if (h != state.held) {
                Helper.holdWhy = pause ? "paused" : d.log();
                state.holdNote = h && !pause ? d.note() : null;
                state.held = h;
                post(h ? (state.holdNote != null ? state.holdNote : "Paused") : state.text + (state.pct >= 0 ? " (" + state.pct + "%)" : ""), state.pct);
            }
            return h;
        };
        worker = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            // where this run's lines start in the app's log, for a record of its end
            long logAt = new File(Guest.runDir(this), "app.txt").length();
            stepSince = t0;
            times = new SetupTimes(t0);
            AppExit.begin(this, AppExit.SETUP, setupName(target) + " was running");
            AppLog.note(this, "setup: start (" + getFilesDir().getUsableSpace() / 1_000_000_000L + " GB free)");
            if (!heatWait(this)) {
                // (a report of this run must show why a hot phone was not held)
                AppLog.note(this, "setup: the wait for heat is switched off (Settings): this run does not pause for heat");
            }
            try {
                // what the wait below last told the log and the notification: "", "net" or "wifi"
                String waitShown = "";
                long netSince = 0, lastRecheck = System.currentTimeMillis();
                while (!cancel) {
                    // paused, or waiting for Wi-Fi: what is done stays done, the run goes on from it
                    while (!cancel && (pause || noWifi() || noNetwork())) {
                        long now = System.currentTimeMillis();
                        if (now - lastRecheck >= 60_000) {
                            // a missed callback must not keep the wait going for good
                            lastRecheck = now;
                            recheckNetwork();
                        }
                        state.paused = true;
                        state.waitingForWifi = !pause && noWifi();
                        state.waitingForNetwork = !pause && noNetwork();
                        String kind = state.waitingForNetwork ? "net" : state.waitingForWifi ? "wifi" : "";
                        if (!kind.equals(waitShown)) {
                            if ("net".equals(kind)) {
                                netSince = now;
                                AppLog.note(this, "setup: waiting for a network");
                            } else if ("net".equals(waitShown)) {
                                AppLog.note(this, "setup: the network is back after " + (now - netSince) / 60_000 + " min");
                            }
                            if (!kind.isEmpty()) {
                                // (the fetcher posts nothing while this loop waits; the same wording as the screens)
                                post("net".equals(kind) ? "Waiting for a network" : "Waiting for Wi-Fi (Download on Wi-Fi only is on)", state.pct);
                            }
                            waitShown = kind;
                        }
                        Thread.sleep(1000);
                    }
                    if ("net".equals(waitShown) && !cancel) {
                        AppLog.note(this, "setup: the network is back after " + (System.currentTimeMillis() - netSince) / 60_000 + " min");
                    }
                    if (!waitShown.isEmpty() && !cancel) {
                        post(state.text.isEmpty() ? "Starting" : state.text, state.pct);
                    }
                    waitShown = "";
                    state.paused = false;
                    state.waitingForWifi = false;
                    state.waitingForNetwork = false;
                    if (cancel) {
                        break;
                    }
                    stopWhy = null;
                    try {
                        long free = getFilesDir().getUsableSpace();
                        long need = update ? PhoneSetupHosted.updateNeedBytes(this) : HOSTED27.equals(target) ? PhoneSetupHosted.needBytes(this)
                                : a26 ? PhoneSetup26.needBytes(this) : PhoneSetup.needBytes(this);
                        if (free < need) {
                            throw new IOException(OwnAnswer.noRoom(free, need));
                        }
                        // the helper VM gets every core, as Build-iOSDisk.ps1 gives it up to 8 (measured with 8)
                        if (update) {
                            PhoneSetupHosted.update(this, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        } else if (HOSTED27.equals(target)) {
                            PhoneSetupHosted.run(this, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        } else if (a26) {
                            PhoneSetup26.run(this, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        } else {
                            PhoneSetup.run(this, Math.min(8, Runtime.getRuntime().availableProcessors()), progress(), this::stopNow, current);
                        }
                        state.finished = true;
                        state.step = "done";
                        state.text = title(state, true);
                        AppLog.note(this, "setup: done in " + (System.currentTimeMillis() - t0) / 1000 + " s");
                        times.finish(System.currentTimeMillis());
                        if (!update) {
                            // (an update is not a setup: its minute is not what the works report's setup line is for)
                            WorksReport.setupDone(this, target, times);
                        }
                        break;
                    } catch (IOException e) {
                        if (cancel) {
                            break;
                        }
                        String waitFor = stopWhy;
                        if (SetupStop.isOwnStop(e, waitFor)) {
                            // a Pause, or no Wi-Fi or network, that is over by now (A#155): not an error
                            AppLog.note(this, "setup: " + state.step + " stopped for " + waitFor + " (no error), going on");
                            continue;
                        }
                        if (pause || noWifi() || noNetwork()) {
                            continue;       // the loop above waits; the next run goes on where this one stopped
                        }
                        state.error = plain(e);
                        AppLog.note(this, "setup stopped: " + e);
                        // too little room is its own answer: the message alone, no log to share or report
                        state.record = OwnAnswer.is(state.error) ? null
                                : SetupRecord.write(this, target, state.step, state.pct, state.text, e, state.error, logAt, stepSince, t0);
                        break;
                    } catch (RuntimeException e) {
                        // a bug of the app's: the setup stops with it, the app stays (a Resume tries again)
                        state.error = "The setup stopped on an error of the app's (" + e + "). Tap Resume to try again; please share the log.";
                        AppLog.note(this, "setup stopped: " + e);
                        state.record = SetupRecord.write(this, target, state.step, state.pct, state.text, e, state.error, logAt, stepSince, t0);
                        break;
                    }
                }
                if (cancel) {
                    if (update) {
                        PhoneSetupHosted.updateCancelled(this);
                    }
                    cancelWork(this, target);
                    state.step = "";
                    state.items = new ArrayList<>();
                    state.text = "Cancelled";
                    AppLog.note(this, "setup: cancelled");
                }
            } catch (InterruptedException e) {
                state.error = "Stopped";
            } finally {
                state.running = false;
                state.pauseAfter = false;
                state.paused = false;
                state.held = false;
                state.holdNote = null;
                state.slowNote = null;
                Helper.hold = null;
                Helper.memoryNote = null;
                AppExit.end(this, AppExit.SETUP);
                worker = null;
                if (state.finished) {
                    post(update ? HostedUpdate.doneText(new RootedPrefs(this).grantedBefore()) : HOSTED27.equals(target) ? hostedDoneNote(this)
                            : a26 ? "Set up: open ASoftware iOS and choose iOS 26 or watchOS" : "iOS 16 is set up: open ASoftware iOS and tap Start iOS 16", 100);
                    Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_DETACH));
                } else if (state.error != null) {
                    post("Stopped: " + state.error, -1);
                    Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_DETACH));
                } else {
                    Quiet.run(this, "stopForeground", () -> stopForeground(STOP_FOREGROUND_REMOVE));
                }
                Quiet.run(this, "stopSelf", this::stopSelf);
            }
        }, "setup");
        worker.start();
    }

    /**
     * The fetcher and the helper ask this between pieces of work. A download stops for Pause or for
     * want of Wi-Fi; a helper VM step only for Cancel (it would have to start over).
     */
    private boolean stopNow() {
        String step = state.step;
        boolean downloading = "ipsw".equals(step) || step.endsWith(":fetch") || isHostedKit(step);
        // a decrypt stops at its next cluster for Pause (it goes on from there); a helper job is held instead
        String why = SetupStop.reason(cancel, downloading, step.endsWith(":decrypt"), pause,
                downloading && noWifi(), downloading && noNetwork());
        if (why != null && !SetupStop.CANCEL.equals(why)) {
            stopWhy = why;      // the worker's catch tells this wait from an error (SetupStop.isOwnStop)
        }
        return why != null;
    }

    /** What the last stopNow() that said stop gave as a wait reason (not a Cancel): reset before each run of the steps. */
    private volatile String stopWhy;

    /**
     * A step that waits for the phone's heat or battery by itself (a decrypt, PhoneSetup.Progress.hold) shows it as the
     * held helper VM does (Helper.hold): @note into the state the screens read, null clears it. Returns what the
     * notification says: the note, or the step's own text again.
     */
    static String holdText(State s, String note) {
        s.holdNote = note;
        s.held = note != null;
        return note != null ? note : s.text + (s.pct >= 0 ? " (" + s.pct + "%)" : "");
    }

    private PhoneSetup.Progress progress() {
        return new PhoneSetup.Progress() {
            long lastPost, lastBytes, lastMs;

            String loggedStep = "";
            int loggedPct = -100;
            /** The step of the last call, null before the first. */
            String stepWas;

            @Override
            public void step(String step, int pct, String text) {
                // the app's log keeps where the run is: each step's start, then every 10 % (adb reads it)
                if (!step.equals(stepWas)) {
                    // (the run's first step counts from the run's start: begin() set that)
                    if (stepWas != null) {
                        stepSince = System.currentTimeMillis();
                    }
                    stepWas = step;
                    String label = SetupRecord.label(SetupService.this, state.target, step);
                    AppExit.detail(SetupService.this, AppExit.SETUP, label);
                    times.step(label, System.currentTimeMillis());
                }
                if (!step.equals(loggedStep) || (pct >= 0 && pct >= loggedPct + 10)) {
                    loggedStep = step;
                    loggedPct = pct;
                    AppLog.note(SetupService.this, "setup: " + step + (pct >= 0 ? " " + pct + "%" : "") + ": " + text
                            + ("ipsw".equals(step) || step.endsWith(":fetch") ? String.format(Locale.ROOT, " (%.1f MB/s, %d connections)", state.mbps, state.connections) : ""));
                }
                state.step = step;
                state.pct = pct;
                state.text = text;
                long now = System.currentTimeMillis();
                if (now - lastPost > 2000) {
                    lastPost = now;
                    post(text + (pct >= 0 ? " (" + pct + "%)" : ""), pct);
                }
            }

            @Override
            public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
                state.items = items;
                state.received = f.received.get();
                state.connections = f.active.get();
                CdnEdges cdn = f.cdn();
                state.servers = cdn == null ? "" : cdn.summary();
                long now = System.currentTimeMillis();
                if (now - lastMs >= 2000) {
                    double s = (now - lastMs) / 1e3;
                    double rate = lastMs == 0 ? 0 : (state.received - lastBytes) / 1e6 / s;
                    state.mbps = state.mbps <= 0 ? rate : 0.7 * state.mbps + 0.3 * rate;
                    lastMs = now;
                    lastBytes = state.received;
                }
                long done = 0, total = 0;
                for (IpswFetch.Item it : items) {
                    done += it.done.get();
                    total += it.total;
                }
                step(keepsStep(state.target) ? state.step : "ipsw", total > 0 ? (int) (done * 100 / total) : -1,
                        String.format(Locale.ROOT, "Downloading from Apple: %.1f of %.1f GB", done / 1e9, total / 1e9));
            }

            @Override
            public void hold(String note) {
                post(holdText(state, note), state.pct);
            }

            @Override
            public void between() throws IOException {
                // the step before has ended and the next has not begun: a pending "Pause after this step" pauses here, the
                // same pause a Pause gives (the worker waits in its pause loop, Resume goes on with the next step)
                if (!PauseAfter.takesEffect(state.pauseAfter, cancel)) {
                    return;
                }
                state.pauseAfter = false;
                pause = true;
                stopWhy = SetupStop.PAUSE;
                AppLog.note(SetupService.this, "setup: paused after " + state.step);
                throw new IOException("stopped");
            }

            int logged;

            @Override
            public void log(String line) {
                // the lines that say how a run went into the app's log too: where a download resumed, which
                // servers answered; retries only a few (a slow evening makes hundreds)
                boolean keep = line.contains("chunks to fetch") || line.startsWith("CDN servers") || line.startsWith("IPSW dropped")
                        || (line.contains("retry") && logged++ < 20);
                if (keep) {
                    AppLog.note(SetupService.this, "setup: " + line);
                }
                synchronized (state.log) {
                    state.log.add(line);
                    if (state.log.size() > 200) {
                        state.log.remove(0);
                    }
                }
            }
        };
    }

    /**
     * What a Cancel deletes for @target's setup: iOS 27's own (PhoneSetupHosted.cancel), else SetupCancel.work: iOS 16's
     * work folder, or iOS 26 / watchOS' through cancelA26. A target that is none of the three deletes nothing.
     */
    private static void cancelWork(Context c, String target) {
        if (HOSTED27.equals(target)) {
            PhoneSetupHosted.cancel(c);
            return;
        }
        File ios16 = PhoneSetup.work(c);
        File a26 = PhoneSetup26.work(c);
        File w = SetupCancel.work(target, ios16, a26);
        if (w == null) {
            return;
        }
        if (w == a26) {
            cancelA26(c);
        } else {
            Installer.deleteTree(w);
        }
    }

    /**
     * The download of @target reports under the step that runs (iOS 26 / watchOS and the hosted setup have a download
     * inside their own steps); iOS 16's is its one "ipsw" step.
     */
    static boolean keepsStep(String target) {
        return "a26".equals(target) || HOSTED27.equals(target);
    }

    /**
     * The notification at the end of the hosted setup: it says the set can be started only when it is complete (its
     * manifest is there); with the four steps alone the Data seed and the kernel are still missing (HostedSetupText).
     */
    private static String hostedDoneNote(Context c) {
        boolean ok;
        try {
            ok = HostedImage.check(HostedRun.image(PhoneSetupHosted.root(c))).ok;
        } catch (RuntimeException e) {
            ok = false;
        }
        return HostedSetupText.notification(ok);
    }

    /**
     * Cancel of iOS 26 / watchOS: what was downloaded and built for them goes; the shared part stays when an OS
     * already rests on it (it is small, and the other OS would need it again), and an installed OS stays.
     */
    static void cancelA26(Context c) {
        File w = PhoneSetup26.work(c);
        boolean keepShared = PhoneSetup26.installed(c, PhoneSetup26.IOS26) || PhoneSetup26.installed(c, PhoneSetup26.WATCH);
        if (!keepShared) {
            Installer.deleteTree(w);
            return;
        }
        for (String n : new String[] {"iphone", "os", "install", "dsc", "dscpatch"}) {
            Installer.deleteTree(new File(w, n));
        }
        File[] l = w.listFiles();
        if (l != null) {
            for (File f : l) {
                if (f.getName().endsWith(".qcow2")) {
                    f.delete();
                }
            }
        }
        for (String g : new String[] {PhoneSetup26.IOS26, PhoneSetup26.WATCH}) {
            if (PhoneSetup26.installed(c, g)) {
                continue;
            }
            if (PhoneSetup26.WATCH.equals(g)) {
                Installer.deleteTree(new File(w, "watchos"));
            }
            for (String[] st : PhoneSetup26.steps(g)) {
                new File(w, "phone/" + g + "-" + st[0] + ".done").delete();
            }
            if (PhoneSetup26.IOS26.equals(g)) {
                NoDataMigration.record(c).delete();     // a new setup reads the switch again
                NoDataMigration.wallRecord(c).delete();
            }
        }
    }

    /** An exception as the user should read it. */
    static String plain(IOException e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof java.net.UnknownHostException) {
            // not always "offline": A#262/A#263 were online while updates.cdn-apple.com did not resolve for 5 min
            // (a Private DNS, VPN or ad blocker that drops Apple's CDN names reads the same)
            java.util.regex.Matcher h = java.util.regex.Pattern.compile("\"([^\"]+)\"").matcher(m);
            String host = h.find() ? h.group(1) : "Apple's server";
            return "The phone could not look up " + host + ": no internet connection, or a Private DNS, VPN or ad"
                    + " blocker that does not answer for it. Tap Resume once it is reachable.";
        }
        if (e instanceof java.net.SocketTimeoutException || m.contains("timed out") || m.contains("connection ended")
                || m.contains("closed the connection")) {
            return "Apple's servers stopped answering. Tap Resume: it goes on where it stopped.";
        }
        if (e instanceof IpswFetch.HttpError) {
            int code = ((IpswFetch.HttpError) e).code;
            return code == 404 || code == 410 ? "Apple no longer serves this iOS file." : "Apple's server refused the download (HTTP " + code + ").";
        }
        if (m.contains("ENOSPC") || m.contains("No space left")) {
            return "The phone is full. Free some space, then tap Resume.";
        }
        if (m.contains("damaged in transfer")) {
            return "A file came damaged; that part is downloaded again when you tap Resume.";
        }
        return m;
    }

    @Override
    public void onDestroy() {
        if (netCallback != null) {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback);
            netCallback = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (screenLock != null && screenLock.isHeld()) {
            screenLock.release();
        }
        screenLock = null;
        instance = null;
        super.onDestroy();
    }
}

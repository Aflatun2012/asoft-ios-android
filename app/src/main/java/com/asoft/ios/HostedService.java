package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Keeps iOS 27 (OneiOS's xnuhost, the hosted XNU mode) alive in the foreground while it runs: the process is this
 * app's own child (Render.spawn, like QEMU), the screen is an Activity that only looks at it (HostedScreenActivity).
 * One guest at a time: not while a QEMU guest runs or is set up (Guest.start refuses the other way round), and a
 * second start while this one runs is refused (xnuhost also holds a flock on run/data/xnuhost.lock). Stopped by the
 * pid in session/xnuhost.pid, after checking that process's command line (HostedRun.stop): TERM, 20 s, KILL.
 */
public class HostedService extends Service {
    private static final String CHANNEL = "hosted";
    private static final int NOTIFICATION = 3;
    static final String ACTION_STOP = "stop";

    /** idle: nothing; starting: asked for or spawned, no first frame yet; running; stopping: the stop was asked for. */
    static final String IDLE = "idle", STARTING = "starting", RUNNING = "running", STOPPING = "stopping";
    private static final Object LOCK = new Object();
    private static volatile String state = IDLE;
    /** True from the start command to the end of the run thread: one run thread at a time. Under LOCK. */
    private static boolean runThread;
    /** Why the last start did not happen or the last run ended on its own wrongly; null after a good start. */
    static volatile String startError;
    /** How the last run ended, one line ("" before any). */
    static volatile String lastEnd = "";
    /** The pid of xnuhost as this service spawned it (its child); 0 when none. */
    private static volatile int childPid;
    /** What the start found out about Android's child process limit (HostedPhantom), for how a SIGKILL of this run is told. */
    private static volatile HostedPhantom.State limitState = HostedPhantom.State.ASSUMED_ON;
    /** MemAvailable is sampled this often while xnuhost runs, in ms: the lowest sample tells a kill for memory from one for the limit. */
    private static final long SAMPLE_MS = 10_000;

    /** Room xnuhost's Data store needs on top of the image set (five runs made it 2.7 GB). */
    static final long MIN_FREE_BYTES = 1_500_000_000L;

    private PowerManager.WakeLock wakeLock;
    /**
     * The phone's side of xnuhost's overlay bridges (battery tree, vibration, nameservers), while a run is on its way or going.
     * Made on the run thread, stopped by the run thread (finishRun) or the main thread (onDestroy): only touched under LOCK, so that
     * an onDestroy between the start and the assignment leaves nothing registered.
     */
    private HostedOverlay overlay;
    /** onDestroy has run (under LOCK): an overlay made after it is stopped at once. */
    private boolean destroyed;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    // -- what the screens ask

    /** The guest is up or on its way (or going down): this app's one iOS 27 is taken. */
    static boolean running() {
        return !IDLE.equals(state);
    }

    static String state() {
        return state;
    }

    /** Asks for a start. The state is set here, before the service runs, so a screen opened at once finds a guest on its way. */
    static void start(Context c) {
        boolean fresh = false;
        synchronized (LOCK) {
            if (IDLE.equals(state)) {
                startError = null;
                state = STARTING;
                fresh = true;
            }
        }
        try {
            c.startForegroundService(new Intent(c, HostedService.class));
        } catch (RuntimeException e) {
            // the system refused the service (the app is not in the foreground, say): nothing is on its way
            if (fresh) {
                startError = "iOS 27 could not be started: " + e.getMessage();
                state = IDLE;
            }
            throw e;
        }
    }

    /** Asks for the stop (the notification's button does the same). */
    static void stop(Context c) {
        c.startForegroundService(new Intent(c, HostedService.class).setAction(ACTION_STOP));
    }

    // -- the service

    private void foreground(String text) {
        // a dead system_server must not end the guest (issue 43 was the setup's twin of this)
        Quiet.run(this, "hosted notification", () -> foreground0(text));
    }

    private void foreground0(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, HostedScreenActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, HostedService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("ASoftware iOS 27")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true);
        // K0: the stop ends xnuhost the way a TERM does (its tasks end, the Data store is synced); iOS's own shutdown
        // first is K1's (plan 1.12)
        n.addAction(new Notification.Action.Builder(null, "Stop iOS 27", stop).build());
        startForeground(NOTIFICATION, n.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            foreground("Stopping iOS 27");
            stopGuest();
            return START_NOT_STICKY;
        }
        synchronized (LOCK) {
            if (runThread) {
                // a second start of the guest that runs or is on its way: refused (the screens say "Open" for it)
                foreground(STOPPING.equals(state) ? "Stopping iOS 27" : "iOS 27 is running");
                note("start refused: iOS 27 " + (STOPPING.equals(state) ? "is being stopped" : "runs already") + " (pid " + childPid + ")");
                return START_NOT_STICKY;
            }
            runThread = true;
            state = STARTING;
        }
        foreground("Starting iOS 27");
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asoft:hosted");
            wakeLock.acquire();
        }
        // the checks read 12 MB and the image's directory, and the fork is from the app's large process: not on the main thread
        new Thread(this::runGuest, "hosted-run").start();
        return START_NOT_STICKY;
    }

    /** Why this start must not happen now (null: it may); the first thing found. */
    private String refusal() {
        String device = HostedDevice.problem(this);
        if (device != null) {
            return device;
        }
        if (Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            return "Only one iOS at a time: " + (SetupService.busy() ? "a setup is running" : Guest.osName(Guest.os(this)) + " is running");
        }
        File root = HostedRun.root(this);
        HostedImage.Check image = HostedImage.check(HostedRun.image(root));
        if (!image.ok) {
            return image.problem;
        }
        String engine = HostedRun.engineProblem(HostedRun.engineFile(this), runtimeJson());
        if (engine != null) {
            return engine;
        }
        long free = getFilesDir().getUsableSpace();
        if (free < MIN_FREE_BYTES) {
            return String.format(Locale.ROOT, "Not enough room for the Data store: %.1f GB free, %.1f GB needed",
                    free / 1e9, MIN_FREE_BYTES / 1e9);
        }
        // last, because it may ask adb (a Wireless debugging pairing, when there is one); the panel's Start asks the same before
        // it gets here and opens the screen with the steps, so this is what an adb-driven start and a stale panel meet
        limitState = HostedPhantomAccess.state(this, true);
        note("child process limit: " + limitState);
        return HostedLimitText.refusal(limitState);
    }

    private String runtimeJson() {
        try (InputStream in = getAssets().open("hosted/runtime.json")) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < (1 << 20)) {
                b.write(buf, 0, n);
            }
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** The run's thread: the checks, spawn xnuhost, follow it until it ends, then let the service go. */
    private void runGuest() {
        String why = refusal();
        if (why != null) {
            startError = why;
            note("start refused: " + why);
            ui.post(() -> Toast.makeText(this, "iOS 27 did not start: " + why, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        File root = HostedRun.root(this);
        int pid;
        try {
            HostedRun.prepare(root);
            // the overlay mode's files for the phone's hardware (battery tree before xnuhost starts, vibration while it runs)
            HostedOverlay made = HostedOverlay.start(this, HostedRun.session(root));
            boolean keep;
            synchronized (LOCK) {
                keep = !destroyed && !IDLE.equals(state);
                if (keep) {
                    overlay = made;
                }
            }
            if (!keep) {
                made.stop();                       // the service went (or the run ended) while it started: nothing stays registered
            }
            if (STOPPING.equals(state)) {          // the stop came while the checks ran
                note("stopped before the spawn");
                finishRun();
                return;
            }
            // the overlay mode's network: the host's nameservers for xnuhost's wifi=user (HostedNet)
            List<String> sets = new java.util.ArrayList<>(HostedPrefs.extraSets(HostedPrefs.renderFast(this)));
            sets.addAll(HostedNet.sets(this));
            note(HostedNet.startNote(sets));
            List<String> cmd = HostedRun.command(HostedRun.engineFile(this).getPath(), HostedRun.image(root),
                    HostedRun.data(root), HostedRun.session(root), HostedPrefs.ramMiB(this), sets);
            note(HostedRun.audioNote(HostedRun.engineFile(this), runtimeJson()));
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                // a measuring run of a dev build: an input script, the frame counter (HostedPrefs.devArgs)
                cmd.addAll(HostedPrefs.devArgs(new File(root, HostedPrefs.DEV_ARGS)));
            }
            String[] env = HostedRun.environment(System.getenv());
            note("start: " + String.join(" ", cmd.subList(1, cmd.size())) + " | MemAvailable " + Helper.available(this) / 1_000_000
                    + " MB, free " + getFilesDir().getUsableSpace() / 1_000_000 + " MB");
            pid = Render.spawn(cmd.toArray(new String[0]), env, new File(HostedRun.out(root), HostedRun.LOG).getPath(),
                    getFilesDir().getPath());
        } catch (IOException | RuntimeException e) {
            note("start failed: " + e);
            startError = "iOS 27 did not start: " + e.getMessage();
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        if (pid <= 0) {
            startError = "iOS 27 did not start: the process could not be made";
            note(startError);
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
            finishRun();
            return;
        }
        childPid = pid;
        long t0 = SystemClock.elapsedRealtime();
        File ready = new File(HostedRun.session(root), "ready");
        boolean sawReady = false;
        long lowestAvailKb = -1, nextSample = t0;
        while (Render.alive(pid)) {
            if (!sawReady && ready.exists()) {
                sawReady = true;
                if (STARTING.equals(state)) {
                    state = RUNNING;
                }
                note("first frame " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s after the start");
            }
            long now = SystemClock.elapsedRealtime();
            if (now >= nextSample) {
                long kb = Helper.available(this) / 1024;
                if (kb > 0 && (lowestAvailKb < 0 || kb < lowestAvailKb)) {
                    lowestAvailKb = kb;
                }
                nextSample = now + SAMPLE_MS;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                break;
            }
        }
        int status = Render.endStatus(pid);
        boolean asked = STOPPING.equals(state);
        // a SIGKILL nobody here asked for: Android cut the child processes, or the phone ran short of memory (HostedPhantom.killText)
        boolean killed = HostedRun.signalOf(status) == 9 && !asked;
        HostedPhantom.State atStart = limitState;
        // the limit as it is now: a read through adb at the kill (the number can have been reset since the start; the start's
        // state is only ACKNOWLEDGED, SKIPPED, LIFTED, MONITOR_OFF or NOT_APPLICABLE here, because an on limit refuses the start)
        HostedPhantom.State atKill = killed ? HostedPhantom.stateForKill(atStart, HostedPhantomAccess.stateAtKill(this)) : atStart;
        String how = HostedRun.exitText(status, killed ? HostedPhantom.killText(Build.VERSION.SDK_INT, atStart, atKill, lowestAvailKb) : null);
        if (killed && HostedPhantom.revokesAck(atStart, lowestAvailKb)) {
            // "I lifted it another way" was taken on the user's word and this run was killed with memory to spare: the next Start
            // asks again (a kill with memory short says nothing against it)
            HostedPhantomAccess.setAck(this, false);
            note("the answer \"lifted another way\" is taken back after the kill");
        }
        lastEnd = how;
        note("xnuhost " + pid + " ended after " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s: " + how
                + (asked ? " (the stop was asked for)" : ""));
        if (!HostedRun.cleanExit(status) && !asked) {
            startError = how + lastLogLines(root);
            ui.post(() -> Toast.makeText(this, startError, Toast.LENGTH_LONG).show());
        }
        finishRun();
    }

    /** The run is over, however it went: the state goes back to idle and the service lets go of its notification and wake lock. */
    private void finishRun() {
        childPid = 0;
        HostedOverlay stopping;
        synchronized (LOCK) {
            runThread = false;
            state = IDLE;
            stopping = overlay;
            overlay = null;
        }
        if (stopping != null) {
            stopping.stop();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private static String lastLogLines(File root) {
        String t = RunLogs.tail(new File(HostedRun.out(root), HostedRun.LOG), 600, StandardCharsets.UTF_8).trim();
        return t.isEmpty() ? "" : "\n" + t;
    }

    /** The stop: signals xnuhost off the main thread; runGuest's loop sees it end and lets the service go. */
    private void stopGuest() {
        boolean followed;
        synchronized (LOCK) {
            followed = runThread;
            if (followed) {
                state = STOPPING;
            }
        }
        if (!followed && HostedRun.livePid(HostedRun.session(HostedRun.root(this)), PROC) == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);        // nothing runs: the notification goes
            stopSelf();
            return;
        }
        new Thread(() -> {
            String r = HostedRun.stop(HostedRun.session(HostedRun.root(this)), PROC, HostedRun.STOP_GRACE_MS);
            note("stop: " + r);
            if (!followed) {
                stopForeground(STOP_FOREGROUND_REMOVE);    // an xnuhost no run thread of this process follows
                stopSelf();
            }
        }, "hosted-stop").start();
    }

    @Override
    public void onDestroy() {
        // the service goes while xnuhost runs (the system ended it): the guest is not left without a stop
        int pid = childPid;
        if (pid > 0 && HostedRun.livePid(HostedRun.session(HostedRun.root(this)), PROC) == pid) {
            Render.terminate(pid);
            note("service destroyed while xnuhost " + pid + " ran: TERM sent");
        }
        HostedOverlay stopping;
        synchronized (LOCK) {
            destroyed = true;
            stopping = overlay;
            overlay = null;
        }
        if (stopping != null) {
            stopping.stop();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        super.onDestroy();
    }

    void note(String s) {
        AppLog.note(this, "hosted: " + s);
    }

    /** The phone's /proc and signals behind HostedRun's pid logic. */
    private static final HostedRun.Proc PROC = new HostedRun.Proc() {
        @Override
        public String cmdline(int pid) {
            try (InputStream in = new FileInputStream("/proc/" + pid + "/cmdline")) {
                byte[] b = new byte[4096];
                int n = 0, r;
                while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) {
                    n += r;
                }
                return new String(b, 0, n, StandardCharsets.ISO_8859_1);
            } catch (IOException e) {
                return "";
            }
        }

        @Override
        public boolean alive(int pid) {
            try (InputStream in = new FileInputStream("/proc/" + pid + "/stat")) {
                byte[] b = new byte[512];
                int n = in.read(b);
                char s = HostedRun.stateOf(new String(b, 0, Math.max(0, n), StandardCharsets.ISO_8859_1));
                if (s == 'Z' || s == 'X') {
                    Render.alive(pid);      // our own child: reaped here, so the zombie goes
                    return false;
                }
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public void term(int pid) {
            Render.terminate(pid);
        }

        @Override
        public void kill(int pid) {
            Render.forceKill(pid);
        }

        @Override
        public long now() {
            return SystemClock.elapsedRealtime();
        }

        @Override
        public void sleep(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
    };
}

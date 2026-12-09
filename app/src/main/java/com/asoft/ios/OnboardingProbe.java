package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;

/**
 * The first-run screen's checks, one row each, on a thread of their own. The screen draws the rows as they come; what it
 * recommends is OnboardingPick's, decided from the facts this class collects. Every check is one the app already has:
 * <ul>
 * <li>Chip and Memory: WorksReport.soc (the SoC the tested-phones list is keyed by) and GpuCheck.ram.</li>
 * <li>Graphics test: GpuCheck. It blocks for up to about 3 minutes, and a pass is remembered for this build of the app,
 * so a pass is read back (GpuCheck.last) and only a phone without one runs it. If the Set up page already runs it
 * (GpuCheck.running) this waits for that run instead of starting a second one.</li>
 * <li>iOS 27 test: HostedDevice.check, the gate with the engine's own self-test, and only where the panel is in this
 * build (HostedDevice.panelShown). The same row looks for root, cheaply and without a prompt: RootDetect.look only
 * checks for an su file and a root manager app, it never runs su, so nothing here asks for root (no RootedGrant, no
 * RootedShell). It also asks whether this phone model has a rooted port (RootedDevice.fits). Both only matter
 * together, since most phones with a port are not rooted. A hidden root is not seen; the first Start asks anyway.</li>
 * <li>Tested phones: the list the app keeps (files/devices.json, WorksReport). A list older than a day, or none, is
 * fetched on its own thread from the start and waited for a few seconds only; offline the screen goes on without it.</li>
 * </ul>
 * Nothing here touches the main thread but the posting of the answers. A row that cannot be read says so in its value
 * and does not stop the others. {@link #cancel} stops the reporting and the checks that follow; a GpuCheck that is
 * already running finishes by itself (it is a process of the app's own and it keeps its pass for the Set up page).
 */
final class OnboardingProbe {
    static final int ROWS = 5;
    static final int CHECKING = 0, OK = 1, CAUTION = 2, NEUTRAL = 3;

    /** Always called on the main thread. */
    interface Listener {
        void row(int index, String label, String value, int state);

        void done(OnboardingPick.Pick pick);
    }

    private static final String[] LABELS = {"Chip", "Memory", "Graphics test", "iOS 27 test", "Tested phones"};
    /** A row that settles at once stays on "checking" at least this long, so that the screen can show it. */
    private static final long MIN_ROW_MS = 450;
    /** How long the list's fetch is waited for; a slow network goes on without it. */
    private static final long LIST_WAIT_MS = 6000;
    private static final long GPU_WAIT_MS = 4 * 60_000L;

    private final Activity activity;
    private final Context app;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile boolean started;

    OnboardingProbe(Activity a, Listener l) {
        activity = a;
        app = a.getApplicationContext();
        listener = l;
    }

    static String label(int index) {
        return LABELS[index];
    }

    void start() {
        if (started) {
            return;
        }
        started = true;
        Thread t = new Thread(this::run, "onboarding-probe");
        t.setDaemon(true);
        t.start();
    }

    void cancel() {
        cancelled = true;
    }

    // -- the run

    private void post(int index, String value, int state) {
        main.post(() -> {
            if (!cancelled) {
                listener.row(index, LABELS[index], value, state);
            }
        });
    }

    private void run() {
        OnboardingPick.Facts f = new OnboardingPick.Facts();
        f.notArm = HostArch.notArm(Build.SUPPORTED_ABIS);
        f.model = Build.MODEL == null ? "" : Build.MODEL;
        String nm = Guest.nativeMissing();
        // a cpuinfo that cannot be read is not a CPU without the engine: nothing is claimed then
        f.nativeMissing = nm.startsWith("a readable") ? "" : nm;
        // the list's fetch goes beside the other checks; it is only waited for at its row
        Thread fetch = new Thread(() -> WorksReport.fetchList(app, UpdateCheck.version(app)), "onboarding-list");
        fetch.setDaemon(true);
        fetch.start();
        String soc = "";
        try {
            soc = chip(f);
            memory(f);
            graphics(f);
            hosted(f);
        } catch (RuntimeException e) {
            AppLog.note(app, "onboarding: a check failed: " + e);
        }
        if (cancelled) {
            return;
        }
        tested(f, soc, fetch);
        if (cancelled) {
            return;
        }
        OnboardingPick.Pick pick;
        try {
            pick = OnboardingPick.decide(f);
        } catch (RuntimeException e) {
            AppLog.note(app, "onboarding: no pick: " + e);
            pick = new OnboardingPick.Pick();
        }
        OnboardingPick.Pick answer = pick;
        AppLog.note(app, "onboarding: picks " + (answer.guest.isEmpty() ? "nothing" : answer.guest));
        main.post(() -> {
            if (!cancelled) {
                listener.done(answer);
            }
        });
    }

    /** Reports @index as checking and returns when it was, for {@link #settle}. */
    private long begin(int index) {
        post(index, "", CHECKING);
        return System.nanoTime();
    }

    private void settle(long since) {
        long left = MIN_ROW_MS - (System.nanoTime() - since) / 1_000_000L;
        if (left > 0) {
            try {
                Thread.sleep(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private String chip(OnboardingPick.Facts f) {
        long t = begin(0);
        String soc = WorksReport.soc();
        int cores = Runtime.getRuntime().availableProcessors();
        settle(t);
        post(0, soc.isEmpty() ? cores + " cores" : soc + ", " + cores + " cores", soc.isEmpty() ? NEUTRAL : OK);
        return soc;
    }

    private void memory(OnboardingPick.Facts f) {
        long t = begin(1);
        f.ramBytes = GpuCheck.ram(app);
        settle(t);
        post(1, String.format(Locale.ROOT, "%.1f GB", f.ramBytes / 1e9), f.ramBytes < GpuCheck.RAM_IOS26 ? CAUTION : OK);
    }

    private void graphics(OnboardingPick.Facts f) {
        long t = begin(2);
        GpuCheck.Result r;
        try {
            if (GpuCheck.running) {
                long until = System.nanoTime() + GPU_WAIT_MS * 1_000_000L;
                while (GpuCheck.running && !cancelled && System.nanoTime() < until) {
                    Thread.sleep(250);
                }
                r = GpuCheck.running ? null : GpuCheck.last(app);
            } else if (GpuCheck.passed(app)) {
                r = GpuCheck.last(app);
            } else {
                r = GpuCheck.run(app);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            r = null;
        }
        settle(t);
        if (r == null || !r.ran) {
            post(2, "did not finish", NEUTRAL);
            return;
        }
        f.gpuRan = true;
        f.gpuPass = r.pass;
        f.gpuNoSparse = r.nosparse;
        f.gpuSystem = r.system;
        f.gpuNever = r.never;
        f.gpuWhy.addAll(r.why);
        f.gpuSlow = r.slow;
        f.gpuName = gpuName(r.gpu);
        f.ramWarning = GpuCheck.ramWarning(app);
        String name = f.gpuName.isEmpty() ? "" : f.gpuName + ", ";
        if (r.system) {
            post(2, name + "experimental driver", CAUTION);
        } else if (r.nosparse) {
            post(2, name + "compatibility mode", CAUTION);
        } else if (r.pass) {
            post(2, name + "passed", OK);
        } else {
            post(2, r.never ? "will not run here" : "not supported yet", CAUTION);
        }
    }

    /** "Turnip Adreno (TM) 830" or "Adreno (TM) 830" as "Adreno 830". */
    static String gpuName(String raw) {
        String s = raw == null ? "" : raw.replace("(TM)", "").replace("(R)", "").replaceAll("\\s+", " ").trim();
        return s.startsWith("Turnip ") ? s.substring("Turnip ".length()) : s;
    }

    private void hosted(OnboardingPick.Facts f) {
        long t = begin(3);
        f.hostedPanel = HostedDevice.panelShown(app);
        if (!f.hostedPanel) {
            settle(t);
            post(3, "not in this build", NEUTRAL);
            return;
        }
        // the rooted mode is started from this panel, so it is in every build that has the panel
        f.rootedInBuild = true;
        f.rootSeen = RootDetect.look(app).any();
        f.rootedPort = RootedDevice.fits(RootedDevice.here());
        HostedGate.Verdict v = HostedDevice.check(app);
        f.hostedRan = true;
        f.hostedOk = v.ok();
        f.hostedReasons.addAll(v.reasons);
        f.hostedNote = v.note == null ? "" : v.note;
        settle(t);
        if (!v.ok()) {
            if (f.rootSeen && f.rootedPort) {
                post(3, "fits with root", OK);
            } else {
                post(3, "does not fit this phone", NEUTRAL);
            }
        } else {
            post(3, f.hostedNote.isEmpty() ? "fits this phone" : "fits, not tried on this model", f.hostedNote.isEmpty() ? OK : CAUTION);
        }
    }

    private void tested(OnboardingPick.Facts f, String soc, Thread fetch) {
        long t = begin(4);
        try {
            fetch.join(LIST_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<TestedPhones.Entry> list = WorksReport.keptList(app);
        f.listKnown = list != null;
        settle(t);
        if (list == null) {
            post(4, "offline, skipped", NEUTRAL);
            return;
        }
        // the SoC alone keys iOS 16 and iOS 27; iOS 26 and the watch also need the GPU's name (TestedPhones.gpuKey)
        f.row27 = TestedPhones.find(list, soc, "", TestedPhones.IOS27);
        f.row26 = TestedPhones.find(list, soc, f.gpuName, TestedPhones.IOS26);
        f.row16 = TestedPhones.find(list, soc, "", TestedPhones.IOS16);
        f.rowWatch = TestedPhones.find(list, soc, f.gpuName, TestedPhones.WATCH);
        boolean any = f.row27 != null || f.row26 != null || f.row16 != null || f.rowWatch != null;
        post(4, any ? "this chip is on the list" : "no report for this chip yet", any ? OK : NEUTRAL);
    }
}

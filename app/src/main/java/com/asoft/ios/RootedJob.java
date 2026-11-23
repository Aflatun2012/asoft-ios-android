package com.asoft.ios;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Everything the rooted mode does as root, one thing at a time and off the main thread: asking for the grant, reading
 * what is staged, putting the bundled runtime in the stage, switching to iOS, going back, reading the logs. Each is a
 * verb of the root script (RootedRoot) or the one `su -c id`. The screen listens to [state] and shows it.
 *
 * What it never does: delete or move the image set, the guest's data or the runtime that is staged (staging the
 * bundled runtime replaces only `runtime/`, and only when the user asks for it).
 */
final class RootedJob {
    private RootedJob() {}

    enum Phase { IDLE, GRANTING, CHECKING, STAGING, STARTING, RETURNING, LOG, TRYING }

    static final class State {
        Phase phase = Phase.IDLE;
        /** The grant, as asked in this run of the app; null = not asked yet. */
        RootedGrant.Result grant;
        /** What root last said is staged; null = not read yet. */
        RootedStatus status;
        /** The logs of the last sessions; null = not read. */
        List<RootedLogs.Entry> logs;
        /** One log read whole (its end): its id and lines; null = none open. */
        String openLog;
        List<String> openLines;
        /** The step in words while busy; afterwards the result, or why it failed. */
        String message;
        boolean failed;
        long done, total;

        State copy() {
            State s = new State();
            s.phase = phase;
            s.grant = grant;
            s.status = status;
            s.logs = logs;
            s.openLog = openLog;
            s.openLines = openLines;
            s.message = message;
            s.failed = failed;
            s.done = done;
            s.total = total;
            return s;
        }

        boolean busy() {
            return phase != Phase.IDLE;
        }
    }

    interface Listener {
        /** Called on the main thread. */
        void changed(State s);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "rooted-job");
        t.setDaemon(true);
        return t;
    });
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static volatile State state = new State();
    private static volatile RootedRoot current;

    static State state() {
        return state;
    }

    static void listen(Listener l) {
        synchronized (LISTENERS) {
            LISTENERS.add(l);
        }
    }

    static void unlisten(Listener l) {
        synchronized (LISTENERS) {
            LISTENERS.remove(l);
        }
    }

    private static void update(State s) {
        state = s;
        final List<Listener> ls;
        synchronized (LISTENERS) {
            ls = new ArrayList<>(LISTENERS);
        }
        MAIN.post(() -> {
            for (Listener l : ls) {
                l.changed(s);
            }
        });
    }

    private static final class Failed extends Exception {
        Failed(String message) {
            super(message);
        }
    }

    private interface Work {
        /** Returns the result line (or null), or throws Failed. */
        String run(Context app, RootedRoot root) throws Failed;
    }

    private static boolean start(Context ctx, Phase phase, String first, boolean needsRoot, final Work work) {
        if (state.busy()) {
            return false;
        }
        final Context app = ctx.getApplicationContext();
        State s = state.copy();
        s.phase = phase;
        s.message = first;
        s.failed = false;
        s.done = 0;
        s.total = 0;
        update(s);
        EXEC.execute(() -> {
            String result = null, why = null;
            try {
                RootedRoot root = needsRoot ? RootedRoot.of(app) : null;
                current = root;
                result = work.run(app, root);
            } catch (Failed e) {
                why = e.getMessage();
            } catch (IOException | RuntimeException e) {
                why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            } finally {
                current = null;
            }
            State n = state.copy();
            n.phase = Phase.IDLE;
            n.message = why != null ? why : result;
            n.failed = why != null;
            n.done = 0;
            n.total = 0;
            update(n);
        });
        return true;
    }

    private static RootedRoot.Result must(RootedRoot root, RootedLauncher.Verb verb, List<String> args,
            RootedShell.Feed feed, long silenceMs) throws Failed {
        RootedRoot.Result r = root.run(verb, args, feed, silenceMs);
        if (!r.ok()) {
            throw new Failed(r.problem());
        }
        return r;
    }

    private static void step(String text) {
        State s = state.copy();
        s.message = text;
        update(s);
    }

    // --- what the screen calls --------------------------------------------------------------------------

    /** The one `su -c id`: the root manager's question comes now, and only now. Reads what is staged when it is allowed. */
    static void grant(Context ctx) {
        final Context app = ctx.getApplicationContext();
        start(ctx, Phase.GRANTING, "Waiting for the root manager's answer…", false, (c, r) -> {
            RootedGrant.Result g = RootedGrant.ask();
            State s = state.copy();
            s.grant = g;
            update(s);
            if (!g.granted()) {
                throw new Failed(g.words());
            }
            new RootedPrefs(app).setGranted(true);
            return g.words();
        });
    }

    /** Read only: what is staged, whether a switch would start, and the logs of the last session. */
    static void check(Context ctx) {
        start(ctx, Phase.CHECKING, "Asking the root script what is on this phone…", true, (app, root) -> {
            readStatus(app, root);
            return null;
        });
    }

    /** `status` (and, when a session has been, `logs`) into the state; Failed when root says no. */
    private static void readStatus(Context app, RootedRoot root) throws Failed {
        RootedRoot.Result r = must(root, RootedLauncher.Verb.STATUS, new ArrayList<String>(), null, 180_000);
        RootedStatus st = RootedStatus.parse(r.reply.results);
        if (!st.answered) {
            throw new Failed("The root script did not say what is staged.");
        }
        List<RootedLogs.Entry> logs = null;
        if (st.lastReturn != null || st.sessionOpen || st.sessionState != null && !st.sessionState.equals("never")) {
            RootedRoot.Result lr = root.run(RootedLauncher.Verb.LOGS, new ArrayList<String>(), null, 120_000);
            if (lr.ok()) {
                logs = RootedLogs.parse(lr.reply.results, lr.reply.rows);
            }
        }
        State s = state.copy();
        s.status = st;
        s.logs = logs;
        // the grant is known to be good: the status ran as root
        if (s.grant == null) {
            s.grant = new RootedGrant.Result(RootedGrant.State.GRANTED, 0, "", "");
        }
        update(s);
        RootedPrefs p = new RootedPrefs(app);
        p.setGranted(true);
        int home = HomeLine.of(RootedDevice.supported(RootedDevice.here()), st);
        p.setHome(home, HomeLine.detail(home, st));
    }

    /** Puts the runtime bundled into this APK in the stage (the image set and the data stay as they are), then reads again. */
    static void stageRuntime(Context ctx) {
        start(ctx, Phase.STAGING, "Starting to stage the runtime…", true, (app, root) -> {
            RootedRuntime.Manifest m = RootedRuntime.bundled(app);
            if (m == null) {
                throw new Failed("This build carries no runtime package.");
            }
            final long[] last = {0};
            try {
                RootedRuntime.stage(m, RootedRuntime.assets(app), root.runner(), new RootedRuntime.Listener() {
                    @Override
                    public void step(String text) {
                        RootedJob.step(text);
                    }

                    @Override
                    public void bytes(long done, long total) {
                        long now = System.currentTimeMillis();
                        if (now - last[0] < 250 && done < total) {
                            return;
                        }
                        last[0] = now;
                        State s = state.copy();
                        s.done = done;
                        s.total = total;
                        update(s);
                    }

                    @Override
                    public boolean stopped() {
                        return false;
                    }
                });
            } catch (IOException e) {
                throw new Failed(e.getMessage());
            }
            readStatus(app, root);
            return "The runtime " + m.version + " is staged.";
        });
    }

    /**
     * This build's session scripts and the boot screen's path into the stage, in the place of the ones there: an app update
     * reaches the stage without a new setup. The scripts are a must; the path is optional, so its problem is returned
     * (null = it is staged), for a dark display meanwhile is all it costs.
     */
    private static String stageSessionFiles(Context app, RootedRoot root) throws Failed {
        RootedRuntime.Source src = RootedRuntime.assets(app);
        for (String name : RootedLauncher.SESSION_SCRIPTS) {
            byte[] b;
            try {
                b = src.script(name);
            } catch (IOException e) {
                throw new Failed(name + " is not in the app: " + e.getMessage());
            }
            String bad = RootedRoot.scriptProblem(b);
            if (bad != null) {
                throw new Failed(name + ": " + bad);
            }
            final byte[] data = b;
            must(root, RootedLauncher.Verb.SCRIPT, Arrays.asList(name, Integer.toString(b.length), RootedRoot.sha256(b)),
                    out -> out.write(data), 120_000);
        }
        // The boot screen's input: where this APK is.
        final byte[] path = (app.getPackageCodePath() + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RootedRoot.Result bp = root.run(RootedLauncher.Verb.SCRIPT,
                Arrays.asList(RootedLauncher.BOOT_PATH, Integer.toString(path.length), RootedRoot.sha256(path)),
                out -> out.write(path), 120_000);
        return bp.ok() ? null : bp.problem();
    }

    /**
     * The switch. The device gate and root's own preflight both have to pass, and a refusal changes nothing. This build's
     * session scripts go to the stage first, so an app update reaches it without a new setup. When it works, One UI's
     * framework stops, and this app with it.
     */
    static void startIos(Context ctx, final int versionCode) {
        startIos(ctx, versionCode, 0);
    }

    /**
     * The same, with a limit for the guest's "ready" (@returnMax seconds; 0 = none, root's own 600): when iOS is not up by
     * then the session comes back by itself. Only a dev build asks for one; any other treats it as 0.
     */
    static void startIos(Context ctx, final int versionCode, final int returnMax) {
        start(ctx, Phase.STARTING, "Checking before the switch…", true, (app, root) -> {
            String why = RootedDevice.problem(RootedDevice.here());
            if (why != null) {
                throw new Failed(why);
            }
            String busy = RootedBusy.now(app);
            if (busy != null) {
                throw new Failed(busy);
            }
            final String render = new RootedPrefs(app).render();
            RootedStatus st = state.status;
            if (st != null && !st.ready) {
                throw new Failed(st.notReady == null ? "A switch would not start now." : st.notReady);
            }
            String noBoot = stageSessionFiles(app, root);
            int limit = RootedDev.on(app) ? returnMax : 0;
            List<String> args = new ArrayList<>(Arrays.asList(Integer.toString(versionCode), "1", render));
            if (limit > 0) {
                args.add(Integer.toString(limit));
            }
            must(root, RootedLauncher.Verb.SWITCH, args, null, 180_000);
            return "Switching to iOS 27. The boot screen comes up, then iOS: a minute or more."
                    + (limit > 0 ? " It comes back by itself after " + limit + " s unless iOS is up by then." : "")
                    + (noBoot == null ? "" : " (No boot screen: " + noBoot + ".)");
        });
    }

    /**
     * Development builds only: this build's session scripts in the stage, then the preflight, which only reads. Nothing is
     * stopped or started. A preflight that says no is a result, not a failure.
     */
    static void checkOnly(Context ctx) {
        start(ctx, Phase.CHECKING, "Staging this build's scripts and asking the preflight…", true, (app, root) -> {
            if (!RootedDev.on(app)) {
                throw new Failed("The development tools are in debuggable builds only.");
            }
            String noBoot = stageSessionFiles(app, root);
            readStatus(app, root);
            RootedStatus st = state.status;
            String extra = noBoot == null ? "" : " (No boot screen path: " + noBoot + ".)";
            if (st != null && st.ready) {
                return "This build's session scripts are staged. The preflight passed: a switch would start. Nothing was started."
                        + extra;
            }
            return "This build's session scripts are staged. The preflight says: "
                    + (st == null || st.notReady == null ? "a switch would not start now." : st.notReady) + extra;
        });
    }

    /** Development builds only: the boot screen by itself over Android for @seconds, no session. */
    static void bootScreenAlone(Context ctx, final int seconds) {
        start(ctx, Phase.TRYING, "Showing the boot screen for " + seconds + " s…", true, (app, root) -> {
            if (!RootedDev.on(app)) {
                throw new Failed("The development tools are in debuggable builds only.");
            }
            byte[] script;
            try (java.io.InputStream in = app.getAssets().open(RootedDev.ASSET)) {
                script = RootedRoot.readAll(in);
            } catch (IOException e) {
                throw new Failed(RootedDev.ASSET + " is not in the app: " + e.getMessage());
            }
            String text;
            try {
                text = RootedDev.command(script, "bootscreen", Arrays.asList(app.getPackageCodePath(), Integer.toString(seconds)));
            } catch (IllegalArgumentException e) {
                throw new Failed(e.getMessage());
            }
            RootedRoot.Result r = root.runText(text, (seconds + 30) * 1000L);
            if (!r.ok()) {
                throw new Failed(r.problem());
            }
            String summary = RootedDev.bootScreenSummary(r.reply.rows, seconds);
            if (summary.startsWith("The boot screen did not draw")) {
                throw new Failed(summary);
            }
            return summary;
        });
    }

    /** Back to One UI, for a session still open while this app runs (one that never stopped One UI, or is stuck). */
    static void back(Context ctx) {
        start(ctx, Phase.RETURNING, "Returning to Android…", true, (app, root) -> {
            RootedRoot.Result r = must(root, RootedLauncher.Verb.RETURN, new ArrayList<String>(), null, 120_000);
            return "return nothing".equals(r.reply.ok) ? "No iOS session is open."
                    : "Returning to Android. If it cannot be done in place, the phone restarts.";
        });
    }

    /** The logs of the last sessions, read only (the screen of a session that has ended). */
    static void readLogs(Context ctx) {
        start(ctx, Phase.LOG, "Reading the session logs…", true, (app, root) -> {
            RootedRoot.Result r = must(root, RootedLauncher.Verb.LOGS, new ArrayList<String>(), null, 120_000);
            State s = state.copy();
            s.logs = RootedLogs.parse(r.reply.results, r.reply.rows);
            update(s);
            return s.logs.isEmpty() ? "The phone has no session logs yet." : null;
        });
    }

    /** One log's end, up to 256 KiB, whole lines. */
    static void openLog(Context ctx, final String id) {
        start(ctx, Phase.LOG, "Reading " + RootedLogs.title(id) + "…", true, (app, root) -> {
            RootedRoot.Result r = must(root, RootedLauncher.Verb.LOGFILE, Arrays.asList(id, "0", "262144"), null, 120_000);
            RootedLogs.Chunk c = RootedLogs.chunk(r.reply.results, r.reply.rows);
            State s = state.copy();
            s.openLog = id;
            s.openLines = c == null ? new ArrayList<String>() : c.lines;
            update(s);
            return null;
        });
    }

    static void closeLog() {
        State s = state.copy();
        s.openLog = null;
        s.openLines = null;
        update(s);
    }

    /** Ends what runs as root now (a screen that is closed). */
    static void cancel() {
        RootedRoot r = current;
        if (r != null) {
            r.cancel();
        }
    }
}

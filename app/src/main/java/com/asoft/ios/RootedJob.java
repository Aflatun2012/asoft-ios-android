package com.asoft.ios;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Everything the rooted mode does as root, one thing at a time and off the main thread: asking for the grant, reading
 * what is staged, setting the stage up, starting iOS, going back, reading the logs. Each is a verb of the root script
 * (RootedRoot) or the one `su -c id`. The screen listens to [state] and shows it.
 *
 * What it never does: write into the set (runtime, image set, guest data) or delete anything of it. Only its own stage,
 * /data/adb/asoft-ios, is written, by setup and put.
 */
final class RootedJob {
    private RootedJob() {}

    enum Phase { IDLE, GRANTING, CHECKING, SETTING_UP, STARTING, RETURNING, LOG, TRYING }

    static final class State {
        Phase phase = Phase.IDLE;
        /** The grant, as asked in this run of the app; null = not asked yet. */
        RootedGrant.Reading grant;
        /** What root last said is staged; null = not read yet. */
        RootedStatus status;
        /** What the screen shows of it: the set, what is left to put, the preflight; null = not read yet. */
        RootedCheck check;
        /** The logs of the last sessions; null = not read. */
        List<RootedLogs.Log> logs;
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
            s.check = check;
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
            RootedShell.Source feed, long silenceMs) throws Failed {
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
            RootedGrant.Reading g = RootedGrant.ask();
            State s = state.copy();
            s.grant = g;
            update(s);
            if (!g.isRoot()) {
                throw new Failed(g.line());
            }
            new RootedPrefs(app).setGranted(true);
            return g.line();
        });
    }

    /**
     * Read only: what the stage holds, what the set holds, what the preflight says about a start now, and the logs of
     * the last session. Makes nothing and puts nothing on the phone ({@link #setUp} does).
     */
    static void check(Context ctx) {
        start(ctx, Phase.CHECKING, "Asking the root script what is on this phone…", true, (app, root) -> {
            Mine mine = mine(app);
            read(app, root, status(root), mine);
            return null;
        });
    }

    /**
     * Makes this app's stage (setup), puts this build's scripts in it where they are missing or differ, then reads as
     * {@link #check} does. Starts and stops nothing. Its message says what was put and what the preflight said.
     */
    static void setUp(Context ctx) {
        start(ctx, Phase.SETTING_UP, "Setting the mode up on this phone…", true, (app, root) -> {
            Mine mine = mine(app);
            must(root, RootedLauncher.Verb.SETUP, new ArrayList<String>(), null, 180_000);
            RootedStatus st = status(root);
            List<String> put = new ArrayList<>();
            String noBoot = putMissing(root, st, mine, put);
            if (!put.isEmpty()) {
                st = status(root);
            }
            RootedCheck c = read(app, root, st, mine);
            StringBuilder m = new StringBuilder();
            m.append(put.isEmpty() ? "The stage was already complete." : "Put in the stage: " + String.join(", ", put) + ".");
            if (noBoot != null) {
                m.append(" (No boot screen path: ").append(noBoot).append(".)");
            }
            m.append(' ');
            if (c.ready()) {
                m.append("The preflight passed: a start would work. Nothing was started.");
            } else {
                String why = c.notReady();
                m.append(c.preflightAsked ? "The preflight says: " : "Not ready: ").append(why == null ? "nothing" : why);
            }
            return m.toString();
        });
    }

    /** This build's scripts and boot path: name to bytes, and why the optional boot path is not among them (null = it is). */
    private static final class Mine {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        String noBoot;

        Map<String, String> hashes() {
            Map<String, String> h = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                h.put(e.getKey(), RootedRoot.sha256(e.getValue()));
            }
            return h;
        }
    }

    private static Mine mine(Context app) throws Failed {
        Mine m = new Mine();
        for (String name : new String[] {RootedLauncher.SESSION_SCRIPT, RootedLauncher.RETURN_SCRIPT}) {
            byte[] b;
            try (java.io.InputStream in = app.getAssets().open("rooted/" + name)) {
                b = RootedRoot.readAll(in);
            } catch (IOException e) {
                throw new Failed(name + " is not in the app: " + e.getMessage());
            }
            String bad = RootedRoot.scriptProblem(b);
            if (bad != null) {
                throw new Failed(name + ": " + bad);
            }
            m.files.put(name, b);
        }
        // The boot screen's input: where this APK is. Optional: a dark display meanwhile is all it costs.
        String path = app.getPackageCodePath();
        if (RootedLauncher.validApkPath(path)) {
            m.files.put(RootedLauncher.BOOT_PATH, (path + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } else {
            m.noBoot = "this app's path is not one the stage takes";
        }
        return m;
    }

    private static RootedStatus status(RootedRoot root) throws Failed {
        RootedRoot.Result r = must(root, RootedLauncher.Verb.STATUS, new ArrayList<String>(), null, 180_000);
        RootedStatus st = RootedStatus.parse(r.reply.results, r.reply.rows);
        if (!st.answered) {
            throw new Failed("The root script did not say what is staged.");
        }
        return st;
    }

    /**
     * Puts each file of this build that @st says the stage lacks (or holds with another hash); the names go to @put. The
     * two scripts must go in; the boot path is optional, so its problem is returned (null = nothing wrong).
     */
    private static String putMissing(RootedRoot root, RootedStatus st, Mine mine, List<String> put) throws Failed {
        String noBoot = mine.noBoot;
        for (String name : st.scriptsToPut(mine.hashes())) {
            final byte[] data = mine.files.get(name);
            List<String> args = Arrays.asList(name, Integer.toString(data.length), RootedRoot.sha256(data));
            if (name.equals(RootedLauncher.BOOT_PATH)) {
                RootedRoot.Result bp = root.run(RootedLauncher.Verb.PUT, args, out -> out.write(data), 120_000);
                if (bp.ok()) {
                    put.add(name);
                } else {
                    noBoot = bp.problem();
                }
            } else {
                must(root, RootedLauncher.Verb.PUT, args, out -> out.write(data), 120_000);
                put.add(name);
            }
        }
        return noBoot;
    }

    /**
     * Builds the check from @st, asks the preflight when it is worth asking (set up, a usable set, no session open),
     * reads the logs when a session has been, and puts all of it into the state. A refusal of the preflight is a result.
     */
    private static RootedCheck read(Context app, RootedRoot root, RootedStatus st, Mine mine) throws Failed {
        RootedCheck c = RootedCheck.of(st, mine.hashes());
        if (c.setUp() && c.setProblem == null && !st.sessionOpen && c.runtime != null) {
            List<String> args = Arrays.asList(c.runtime.xnuhost, Integer.toString(c.runtime.sessionAbi),
                    new RootedPrefs(app).render());
            RootedRoot.Result r = root.run(RootedLauncher.Verb.PREFLIGHT, args, null, 600_000);
            if (r.end.stopped) {
                throw new Failed("stopped");
            }
            if (r.end.fault != null) {
                throw new Failed(r.end.fault);
            }
            c = r.ok() ? c.withPreflight(true, null) : c.withPreflight(false, r.problem());
        }
        List<RootedLogs.Log> logs = null;
        if (st.stagePresent
                && (st.lastReturn != null || st.sessionOpen || st.sessionState != null && !st.sessionState.equals("never"))) {
            RootedRoot.Result lr = root.run(RootedLauncher.Verb.LOGS, new ArrayList<String>(), null, 120_000);
            if (lr.ok()) {
                logs = RootedLogs.list(lr.reply.results, lr.reply.rows);
            }
        }
        State s = state.copy();
        s.status = st;
        s.check = c;
        s.logs = logs;
        // the grant is known to be good: the status ran as root
        if (s.grant == null) {
            s.grant = new RootedGrant.Reading(RootedGrant.Answer.ALLOWED, 0, "", "");
        }
        update(s);
        RootedPrefs p = new RootedPrefs(app);
        p.setGranted(true);
        int home = HomeLine.of(RootedDevice.fits(RootedDevice.here()), c);
        p.setHome(home, HomeLine.detail(home, c));
        return c;
    }

    /**
     * The start. The device gate and the busy check come first; then the stage is made and this build's scripts are put
     * in it where they differ, so an app update reaches it without a new setup. The start's own preflight runs inside
     * the {@code start} verb and its refusal is this job's failure text. When it works, One UI's framework stops, and
     * this app with it.
     */
    static void startIos(Context ctx, final int versionCode) {
        startIos(ctx, versionCode, 0);
    }

    /**
     * The same, with a limit for the guest's "ready" (@returnMax seconds): when iOS is not up by then the session comes
     * back by itself. Only a dev build's value counts, when it is 30 to 600; any other start takes 600.
     */
    static void startIos(Context ctx, final int versionCode, final int returnMax) {
        start(ctx, Phase.STARTING, "Checking before the start…", true, (app, root) -> {
            String why = RootedDevice.whyNot(RootedDevice.here());
            if (why != null) {
                throw new Failed(why);
            }
            String busy = RootedBusy.now(app);
            if (busy != null) {
                throw new Failed(busy);
            }
            final String render = new RootedPrefs(app).render();
            Mine mine = mine(app);
            must(root, RootedLauncher.Verb.SETUP, new ArrayList<String>(), null, 180_000);
            RootedStatus st = status(root);
            List<String> put = new ArrayList<>();
            String noBoot = putMissing(root, st, mine, put);
            if (!put.isEmpty()) {
                st = status(root);
            }
            RootedCheck c = RootedCheck.of(st, mine.hashes());
            if (c.setProblem != null) {
                throw new Failed(c.setProblem);
            }
            if (st.sessionOpen) {
                throw new Failed("A session is open. Go back to Android first.");
            }
            if (c.runtime == null) {
                throw new Failed("There is no runtime in " + RootedCheck.SET + ".");
            }
            int limit = RootedDev.on(app) && returnMax >= RootedLauncher.RETURN_MIN && returnMax <= RootedLauncher.RETURN_MAX
                    ? returnMax : RootedLauncher.RETURN_MAX;
            step("Starting iOS 27…");
            must(root, RootedLauncher.Verb.START, Arrays.asList(Integer.toString(versionCode), "1", c.runtime.xnuhost,
                    Integer.toString(c.runtime.sessionAbi), render, Integer.toString(limit)), null, 600_000);
            return "Starting iOS 27. The boot screen comes up, then iOS: a minute or more."
                    + (limit < RootedLauncher.RETURN_MAX ? " It comes back by itself after " + limit + " s unless iOS is up by then." : "")
                    + (noBoot == null ? "" : " (No boot screen: " + noBoot + ".)");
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
            return "return nothing".equals(r.reply.okText) ? "No iOS session is running."
                    : "Returning to Android. Where Android cannot come back in place, the phone restarts instead.";
        });
    }

    /** The logs of the last sessions, read only (the screen of a session that has ended). */
    static void readLogs(Context ctx) {
        start(ctx, Phase.LOG, "Reading the session logs…", true, (app, root) -> {
            RootedRoot.Result r = must(root, RootedLauncher.Verb.LOGS, new ArrayList<String>(), null, 120_000);
            State s = state.copy();
            s.logs = RootedLogs.list(r.reply.results, r.reply.rows);
            update(s);
            return s.logs.isEmpty() ? "The phone has no session logs yet." : null;
        });
    }

    /** One log's end, up to 256 KiB, whole lines. */
    static void openLog(Context ctx, final String id) {
        start(ctx, Phase.LOG, "Reading " + RootedLogs.heading(id) + "…", true, (app, root) -> {
            RootedRoot.Result r = must(root, RootedLauncher.Verb.LOGFILE, Arrays.asList(id, "0", "262144"), null, 120_000);
            RootedLogs.Piece c = RootedLogs.piece(r.reply.results, r.reply.rows);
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

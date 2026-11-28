package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A QEMU that an app process before left running. A guest's QEMU (and a helper VM's) is a child of the app's main
 * process in a session of its own (Render.spawn). Android normally ends it with the app's process; when it does not,
 * the QEMU stays: it keeps the guest's memory and its disk, nobody sees or reaches it (the pid lived in the process
 * that is gone), and the next start of that system ends at once with QEMU's
 *   Failed to get "write" lock / Is another process using the image [.../ios16-user.qcow2]?
 * (A#480: iOS 16, "QEMU ended with exit code 1" after 0 s, 1.2 of 7.8 GB available).
 *
 * The app looks for one when its main process starts (AppExit.onStart) and before every start of a guest
 * (Guest.beforeStart), and ends what it finds, with a line in the app's log. What is one: a process of this app
 * (/proc shows an app only its own) whose program is one of the engines and which does not descend from this
 * process; every QEMU this process starts is its child, so no running guest, helper VM or engine test is ever taken
 * for one. The main process only: the GPU check's own process (GpuCheckService) has no children of this kind and
 * would see the main process's QEMU as nobody's.
 *
 * Ending it: over its QMP socket first ("stop" pauses the vCPUs and flushes every disk, then "quit"), as the app
 * ends iOS 26 (Guest.end26Now: a bare SIGKILL loses what qcow2 keeps in QEMU's memory, 2026-11-05); SIGTERM when
 * nobody answers there (iOS 16's QEMU and a helper VM end on it); SIGKILL last. The disk stays marked as not cleanly
 * closed from that run's start, so the next start checks it (Guest.checkDisk).
 */
final class LeftoverQemu {
    /** What argv[0] of a QEMU of this app ends with (Emu.qemuPath, Emu.qemu26Path; the folder changes with an update). */
    static final String[] ENGINES = {"libqemu.so", "libqemu26.so"};

    private LeftoverQemu() {
    }

    /** One process as /proc shows it. */
    static final class Proc {
        final int pid, parent;
        final String[] argv;

        Proc(int pid, int parent, String[] argv) {
            this.pid = pid;
            this.parent = parent;
            this.argv = argv;
        }
    }

    // -- which processes (pure: LeftoverQemuTest)

    /** Whether @argv is a QEMU of this app: its program is one of the engines. */
    static boolean engine(String[] argv) {
        if (argv == null || argv.length == 0 || argv[0] == null) {
            return false;
        }
        String name = argv[0].substring(argv[0].lastIndexOf('/') + 1);
        for (String e : ENGINES) {
            if (e.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** Whether @p descends from @self by the parent links of @byPid (a missing link ends the walk: init, or gone). */
    private static boolean descends(Proc p, int self, Map<Integer, Proc> byPid) {
        Proc at = p;
        for (int hops = 0; at != null && hops < 64; hops++) {
            if (at.parent == self) {
                return true;
            }
            at = byPid.get(at.parent);
        }
        return false;
    }

    /**
     * The QEMUs of @all that a process before left: engines that do not descend from @self (this process), without
     * those whose own ancestor is such an engine (the native engine's stub processes are forks of their QEMU and
     * carry its command line: they go with it, family()).
     */
    static List<Proc> roots(List<Proc> all, int self) {
        Map<Integer, Proc> byPid = new HashMap<>();
        for (Proc p : all) {
            byPid.put(p.pid, p);
        }
        List<Proc> left = new ArrayList<>();
        for (Proc p : all) {
            if (p.pid != self && engine(p.argv) && !descends(p, self, byPid)) {
                left.add(p);
            }
        }
        List<Proc> roots = new ArrayList<>();
        for (Proc p : left) {
            boolean under = false;
            Proc at = byPid.get(p.parent);
            for (int hops = 0; at != null && hops < 64 && !under; hops++) {
                under = left.contains(at);
                at = byPid.get(at.parent);
            }
            if (!under) {
                roots.add(p);
            }
        }
        return roots;
    }

    /** Every process of @all below @root, whatever its program (its stubs), nearest first. */
    static List<Proc> family(List<Proc> all, Proc root) {
        List<Proc> out = new ArrayList<>();
        List<Integer> parents = new ArrayList<>();
        parents.add(root.pid);
        for (int depth = 0; depth < 64 && !parents.isEmpty(); depth++) {
            List<Integer> next = new ArrayList<>();
            for (Proc p : all) {
                if (parents.contains(p.parent) && p.pid != root.pid && !out.contains(p)) {
                    out.add(p);
                    next.add(p.pid);
                }
            }
            parents = next;
        }
        return out;
    }

    /** The path of the QMP socket @argv serves ("-qmp unix:PATH,server,nowait"), null when it has none. */
    static String qmpPath(String[] argv) {
        for (int i = 0; i + 1 < argv.length; i++) {
            if ("-qmp".equals(argv[i]) && argv[i + 1].startsWith("unix:")) {
                String v = argv[i + 1].substring("unix:".length());
                int comma = v.indexOf(',');
                return comma < 0 ? v : v.substring(0, comma);
            }
        }
        return null;
    }

    /** The names of the disks @argv has open ("-drive file=PATH,..."), for the log. */
    static List<String> disks(String[] argv) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i + 1 < argv.length; i++) {
            if (!"-drive".equals(argv[i])) {
                continue;
            }
            for (String part : argv[i + 1].split(",")) {
                if (part.startsWith("file=")) {
                    String path = part.substring("file=".length());
                    out.add(path.substring(path.lastIndexOf('/') + 1));
                }
            }
        }
        return out;
    }

    /** The helper VM job @argv runs ("asoft.job=NAME" in its kernel command line), null for a guest's QEMU. */
    static String job(String[] argv) {
        for (String a : argv) {
            int at = a.indexOf("asoft.job=");
            if (at >= 0) {
                String v = a.substring(at + "asoft.job=".length());
                int end = v.indexOf(' ');
                return end < 0 ? v : v.substring(0, end);
            }
        }
        return null;
    }

    /** "QEMU 4321 (libqemu.so, ios16-user.qcow2)" or "the helper VM 4321 (job build-root)", for the log. */
    static String describe(Proc p) {
        String job = job(p.argv);
        if (job != null) {
            return "the helper VM " + p.pid + " (job " + job + ")";
        }
        String name = p.argv[0].substring(p.argv[0].lastIndexOf('/') + 1);
        List<String> d = disks(p.argv);
        return "QEMU " + p.pid + " (" + name + (d.isEmpty() ? "" : ", " + String.join(", ", d)) + ")";
    }

    // -- /proc

    /** The processes under @proc ("/proc"): pid, parent and command line; one that goes away while read is left out. */
    static List<Proc> read(File proc) {
        List<Proc> out = new ArrayList<>();
        File[] dirs = proc.listFiles();
        if (dirs == null) {
            return out;
        }
        for (File d : dirs) {
            String n = d.getName();
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
                continue;
            }
            Proc p = readOne(d);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    private static Proc readOne(File dir) {
        try {
            int pid = Integer.parseInt(dir.getName());
            String st = new String(java.nio.file.Files.readAllBytes(new File(dir, "stat").toPath()), StandardCharsets.ISO_8859_1);
            // "pid (comm) state ppid ...": comm may hold spaces and brackets, so from the last ")"
            String[] f = st.substring(st.lastIndexOf(')') + 2).split(" ");
            int parent = Integer.parseInt(f[1]);
            byte[] cl = java.nio.file.Files.readAllBytes(new File(dir, "cmdline").toPath());
            String all = new String(cl, StandardCharsets.ISO_8859_1);
            while (all.endsWith("\0")) {
                all = all.substring(0, all.length() - 1);
            }
            return new Proc(pid, parent, all.isEmpty() ? new String[0] : all.split("\0", -1));
        } catch (IOException | RuntimeException e) {
            return null;        // gone meanwhile, or not readable
        }
    }

    // -- ending them

    private static final Object LOCK = new Object();

    /**
     * Ends every QEMU a process before left running; @when says where it was noticed, for the log. Returns how many
     * there were. Up to ~35 s when one answers nothing (typically under a second): never on the UI thread, and not
     * under Guest's lock (the screens ask Guest.running() many times a second).
     */
    static int endAll(Context c, String when) {
        if (!c.getPackageName().equals(android.app.Application.getProcessName())) {
            return 0;       // the main process only (see the class comment)
        }
        synchronized (LOCK) {
            int self = android.os.Process.myPid();
            File proc = new File("/proc");
            List<Proc> all = read(proc);
            List<Proc> roots = roots(all, self);
            for (Proc r : roots) {
                long t0 = android.os.SystemClock.elapsedRealtime();
                String how;
                try {
                    how = end(r, family(all, r), self, proc);
                } catch (RuntimeException e) {
                    how = "could not be ended (" + e + ")";
                }
                AppLog.note(c, "leftover: " + describe(r) + " of an app process before was still running (noticed " + when + "): "
                        + how + ", " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
            }
            return roots.size();
        }
    }

    /** Still the process it was when listed: the same program, and not this process's child (a pid can be given out again). */
    private static boolean still(Proc p, int self, File proc) {
        Proc now = readOne(new File(proc, String.valueOf(p.pid)));
        return now != null && now.parent != self && now.argv.length > 0 && p.argv.length > 0 && now.argv[0].equals(p.argv[0]);
    }

    private static boolean gone(Proc p, int self, File proc, long ms) {
        long end = android.os.SystemClock.elapsedRealtime() + ms;
        while (still(p, self, proc)) {
            if (android.os.SystemClock.elapsedRealtime() >= end) {
                return false;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return !still(p, self, proc);
            }
        }
        return true;
    }

    private static String end(Proc r, List<Proc> family, int self, File proc) {
        String how = null;
        String qmp = qmpPath(r.argv);
        if (qmp != null && new File(qmp).exists() && still(r, self, proc)) {
            Qmp q = new Qmp();
            try {
                q.connect(qmp, 3000);
                boolean flushed = q.call("{\"execute\":\"stop\"}", 15000) != null;
                q.call("{\"execute\":\"quit\"}", 3000);
                if (gone(r, self, proc, 5000)) {
                    how = flushed ? "it flushed its disks and quit when asked (QMP)" : "it quit when asked (QMP)";
                }
            } catch (IOException e) {
                // nobody answers on that socket (a later start made a new one at its path, or QEMU hangs)
            } finally {
                q.close();
            }
        }
        if (how == null && still(r, self, proc)) {
            android.os.Process.sendSignal(r.pid, 15);
            if (gone(r, self, proc, 5000)) {
                how = "ended on SIGTERM";
            }
        }
        if (how == null && still(r, self, proc)) {
            android.os.Process.killProcess(r.pid);      // SIGKILL; this app's own uid
            how = gone(r, self, proc, 5000) ? "ended by SIGKILL (it answered nothing else)" : "still there after SIGKILL";
        }
        if (how == null) {
            how = "it was gone by then";
        }
        // what is left below it (the native engine's stubs) has nothing to flush
        int stubs = 0;
        for (Proc k : family) {
            if (still(k, self, proc)) {
                android.os.Process.killProcess(k.pid);
                stubs++;
            }
        }
        return stubs == 0 ? how : how + "; " + stubs + " of its child processes ended too";
    }
}

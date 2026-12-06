package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Which finished steps of an iOS 26 / watchOS setup (PhoneSetup26) have to be done again because a file they handed
 * back, or a disk layer they wrote, is not what it should be. Pure (SetupRepairTest); PhoneSetup26 reads the files
 * and clears the marks this names.
 *
 * Seen in 0.1.7 (issues #555, #571, #576): the GPU step's job stopped at once with "root26-apps.tc: neither a trust
 * cache (raw or IM4P) nor a CDHash list" while the apps step, which writes that file, had its .done mark. Resume
 * skips a step with a mark, so it ran the GPU step on the same file every time. A file that is there but is not what its
 * step makes is now noticed at the start of a run: the step's mark and the marks after it go (the steps after it were
 * made from that file), so the run redoes them in order.
 *
 * Conservative: only files whose kind is known are judged (a trust cache, a qcow2 disk, a text list of CDHashes), and
 * only the first bytes of them. A file of another kind is left alone, and so is a layer that a setup begun before the
 * layers (0.1.7) never made ({@link Out#mayBeAbsent}).
 */
final class SetupRepair {
    private SetupRepair() {}

    /** The group names, as PhoneSetup26's (this class stays free of it and of Android). */
    static final String IOS26 = "ios26", WATCH = "watchos";

    /** The steps of each group, in order, as PhoneSetup26.IOS26_STEPS and WATCH_STEPS (SetupRepairTest checks it). */
    static final String[] IOS26_ORDER = {"fetch", "decrypt", "rootfs", "partition", "firstboot", "persona", "activation", "apps", "gpu",
            "wallpaper", "locale", "pack"};
    static final String[] WATCH_ORDER = {"fetch", "decrypt", "prep", "rootfs", "patches", "firstboot", "activation", "pack"};

    enum Kind {
        /** raw (version 1 or 2: 24 bytes of header, then 22 or 24 bytes an entry) or an IM4P */
        TRUST_CACHE,
        /** a qcow2 disk: "QFI" and 0xfb */
        QCOW2,
        /** a text file that is not empty (CDHash lists; an empty one is read by mktc.py as a list of nothing) */
        TEXT_LIST
    }

    /** How much of the start of a file {@link #problem} wants. */
    static final int HEAD = 32;

    /** A file a step leaves in the work folder. */
    static final class Out {
        final String file;
        final Kind kind;
        /** a setup begun before this file existed (0.1.7: its step wrote into the layer below) has none: not a fault */
        final boolean mayBeAbsent;

        Out(String file, Kind kind, boolean mayBeAbsent) {
            this.file = file;
            this.kind = kind;
            this.mayBeAbsent = mayBeAbsent;
        }
    }

    /** A step's input that goes before the setup ends, and the step that makes it again. @file may hold {OS}, {SYSOS}, {APPOS}. */
    static final class Need {
        final String step, file, producer;

        Need(String step, String file, String producer) {
            this.step = step;
            this.file = file;
            this.producer = producer;
        }
    }

    private static Out tc(String f) {
        return new Out(f, Kind.TRUST_CACHE, false);
    }

    private static Out disk(String f) {
        return new Out(f, Kind.QCOW2, false);
    }

    private static Out layer(String f) {
        return new Out(f, Kind.QCOW2, true);
    }

    private static Out list(String f) {
        return new Out(f, Kind.TEXT_LIST, false);
    }

    /** What each step of iOS 26 leaves behind (those that stay until the pack step), in PhoneSetup26.IOS26_STEPS order's names. */
    private static Out[] ios26(String step) {
        switch (step) {
            case "rootfs": return new Out[] {tc("root26.tc"), list("root26.qcow2.hashes")};
            case "partition": return new Out[] {disk("root26g.qcow2")};
            case "firstboot": return new Out[] {layer("root26-firstboot.qcow2")};
            case "persona": return new Out[] {layer("root26-persona.qcow2")};
            case "activation": return new Out[] {disk("root26-activation.qcow2"), tc("root26-activation.tc")};
            case "apps": return new Out[] {disk("root26-apps.qcow2"), tc("root26-apps.tc")};
            case "gpu": return new Out[] {disk("root26-gpu.qcow2"), tc("root26-gpu.tc")};
            case "wallpaper": return new Out[] {disk("root.qcow2"), tc("root.tc")};
            case "locale": return new Out[] {layer("root-locale.qcow2")};
            default: return new Out[0];
        }
    }

    private static Out[] watch(String step) {
        switch (step) {
            case "rootfs": return new Out[] {disk("watchos/rootw.qcow2"), list("watchos/rootw.qcow2.hashes")};
            case "patches": return new Out[] {disk("watchos/rootw-p.qcow2"), list("watchos/rootw-p.hashes"), tc("watchos/rootw.tc")};
            case "firstboot": return new Out[] {disk("watchos/watch.qcow2")};
            case "activation": return new Out[] {layer("watchos/watch-act.qcow2")};
            default: return new Out[0];
        }
    }

    /** The files @step of @group (PhoneSetup26.IOS26 or WATCH) leaves behind; none for a step this does not judge. */
    static Out[] outs(String group, String step) {
        return WATCH.equals(group) ? watch(step) : IOS26.equals(group) ? ios26(step) : new Out[0];
    }

    /**
     * What a step reads that is gone once a later step has run, and the step that makes it. Redoing the step needs it
     * again: the apps step reads the iOS image (os/), which the step itself deletes at its end.
     */
    static Need[] needs(String group) {
        if (WATCH.equals(group)) {
            return new Need[] {new Need("rootfs", "watchos/os/{OS}", "decrypt")};
        }
        if (IOS26.equals(group)) {
            return new Need[] {
                    new Need("rootfs", "os/{OS}", "decrypt"),
                    new Need("rootfs", "os/{SYSOS}", "decrypt"),
                    new Need("rootfs", "iphone/{APPOS}", "fetch"),
                    new Need("partition", "root26.qcow2", "rootfs"),
                    new Need("apps", "os/{OS}", "decrypt"),
            };
        }
        return new Need[0];
    }

    /** The kind of a file a job hands back, or null for one this does not judge. */
    static Kind kindOf(String group, String file) {
        for (String step : WATCH.equals(group) ? WATCH_ORDER : IOS26_ORDER) {
            for (Out o : outs(group, step)) {
                if (o.file.equals(file)) {
                    return o.kind;
                }
            }
        }
        return null;
    }

    /**
     * Why a file of this kind is not good, or null when it is (or cannot be told: only its start is looked at).
     * @head the first {@link #HEAD} bytes (fewer for a shorter file).
     */
    static String problem(Kind kind, boolean exists, long length, byte[] head) {
        if (!exists) {
            return "is not there";
        }
        if (length <= 0) {
            return "is empty";
        }
        int n = (int) Math.min(head.length, Math.min(length, HEAD));
        boolean zero = true;
        for (int i = 0; i < n; i++) {
            zero &= head[i] == 0;
        }
        if (zero) {
            return "is all zero";
        }
        switch (kind) {
            case TRUST_CACHE:
                return trustCache(length, head, n) ? null : "is not a trust cache";
            case QCOW2:
                return n >= 4 && head[0] == 'Q' && head[1] == 'F' && head[2] == 'I' && (head[3] & 0xff) == 0xfb ? null : "is not a qcow2 disk";
            case TEXT_LIST:
                for (int i = 0; i < n; i++) {
                    int b = head[i] & 0xff;
                    if (b == 0 || b > 0x7e || (b < 0x20 && b != '\n' && b != '\r' && b != '\t')) {
                        return "is not a text list";
                    }
                }
                return null;
            default:
                return null;
        }
    }

    private static boolean trustCache(long length, byte[] h, int n) {
        for (int i = 0; i + 4 <= Math.min(n, 16); i++) {
            if (h[i] == 'I' && h[i + 1] == 'M' && h[i + 2] == '4' && h[i + 3] == 'P') {
                return true;
            }
        }
        // raw, as mktc.py reads it: version 1 or 2, 16 bytes of UUID, the entry count at 20, entries of 22 or 24 bytes
        if (n < 24 || h[1] != 0 || h[2] != 0 || h[3] != 0 || (h[0] != 1 && h[0] != 2)) {
            return false;
        }
        long count = (h[20] & 0xffL) | (h[21] & 0xffL) << 8 | (h[22] & 0xffL) << 16 | (h[23] & 0xffL) << 24;
        return length >= 24 + (h[0] == 1 ? 22 : 24) * count;
    }

    /** The files, as the work folder has them. */
    interface Files {
        boolean exists(String rel);

        long length(String rel);

        /** the first {@link #HEAD} bytes of the file, or fewer for a short one */
        byte[] head(String rel);
    }

    /** What to do: the steps whose marks go, in step order, and one line for the setup log; none when nothing is wrong. */
    static final class Plan {
        final List<String> redo;
        final String line;

        Plan(List<String> redo, String line) {
            this.redo = redo;
            this.line = line;
        }

        boolean isEmpty() {
            return redo.isEmpty();
        }
    }

    static final Plan NOTHING = new Plan(new ArrayList<>(), null);

    /**
     * @order the group's steps, first to last; @done whether a step has its mark; @names fills {OS}, {SYSOS} and
     * {APPOS} of a {@link Need}. The first finished step (in order) with a file that is not good is where the group goes
     * back to: its mark and every mark after it (they were made from its files). Besides, a step that will run again and
     * needs a file that is gone (the iOS image after the apps step) brings the step that makes it back as well.
     * A group whose pack step is done is left alone: its work files are gone by design.
     */
    static Plan plan(String group, List<String> order, Predicate<String> done, Files files, UnaryOperator<String> names) {
        if (order.isEmpty() || done.test("pack")) {
            return NOTHING;
        }
        int at = -1;
        String why = null;
        for (int i = 0; i < order.size() && at < 0; i++) {
            String step = order.get(i);
            if (!done.test(step)) {
                continue;
            }
            for (Out o : outs(group, step)) {
                boolean ex = files.exists(o.file);
                if (!ex && o.mayBeAbsent) {
                    continue;
                }
                String p = problem(o.kind, ex, ex ? files.length(o.file) : 0, ex ? files.head(o.file) : new byte[0]);
                if (p != null) {
                    at = i;
                    why = o.file + " (left by the " + step + " step) " + p;
                    break;
                }
            }
        }
        if (at < 0) {
            return NOTHING;
        }
        Set<String> redo = new LinkedHashSet<>(order.subList(at, order.size()));
        Need[] needs = needs(group);
        boolean grown = true;
        while (grown) {
            grown = false;
            for (Need n : needs) {
                if (redo.contains(n.step) && !redo.contains(n.producer) && done.test(n.producer)
                        && !files.exists(names.apply(n.file))) {
                    redo.add(n.producer);
                    grown = true;
                }
            }
        }
        List<String> ordered = new ArrayList<>();
        for (String s : order) {
            if (redo.contains(s) && done.test(s)) {
                ordered.add(s);
            }
        }
        return new Plan(ordered, group + ": " + why + "; those steps are done again: " + String.join(", ", ordered));
    }

    /** The steps' names in order (a convenience for callers holding PhoneSetup26's {id, title} rows). */
    static List<String> order(String[][] steps) {
        List<String> l = new ArrayList<>();
        for (String[] s : steps) {
            l.add(s[0]);
        }
        return l;
    }

    /**
     * The SYSOS and APPOS members of iOS 26's download are only read by the rootfs step, which deletes them: once that
     * step is done a fetch (or a decrypt) that brings back the OS image for a redo of the apps step does not fetch them again.
     */
    static boolean rootfsOnly(boolean rootfsDone, String leaf, String sysos, String appos) {
        return rootfsDone && (leaf.equals(sysos + ".aea") || leaf.equals(appos));
    }
}

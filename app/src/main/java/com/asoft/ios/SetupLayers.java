package com.asoft.ios;

import java.util.function.Predicate;

/**
 * The disk chain of a setup from Apple (PhoneSetup26) and which layer a step builds on. A#367: a tablet froze and
 * restarted during iOS 26's "First boot of iOS"; Resume then booted the same disk again and failed at once with
 * "libignition: 1: failed to lookup preboot: 25". The first boot (a guest boot with its disk writable) and the
 * persona job wrote into root26g.qcow2, the disk the partition step had finished, so a redo after an unclean end
 * ran on whatever the end left. The rule now: a step writes only into a layer of its own (a qcow2 overlay on the
 * layer below, made new at every start of the step), and a layer whose step is done is never written again. A step
 * that did not end cleanly leaves a layer that is not used: its redo makes it again from the finished layer below.
 * Pure (SetupLayersTest).
 *
 * A setup begun before this (0.1.7 and earlier) has no layer for these steps: what they wrote went into the layer
 * below. A layer whose step is done but whose file is not there is skipped, so such a setup goes on as it was.
 */
final class SetupLayers {
    private SetupLayers() {}

    /** iOS 26's layers, lowest first: the disk file in the work folder, and the step that finishes it. */
    static final String[][] IOS26 = {
            {"root26g.qcow2", "partition"},
            {"root26-firstboot.qcow2", "firstboot"},
            {"root26-persona.qcow2", "persona"},
            {"root26-activation.qcow2", "activation"},
            {"root26-apps.qcow2", "apps"},
            {"root26-gpu.qcow2", "gpu"},
            {"root.qcow2", "wallpaper"},
            {"root-locale.qcow2", "locale"},
    };

    /** The watch's layers. */
    static final String[][] WATCH = {
            {"watchos/rootw.qcow2", "rootfs"},
            {"watchos/rootw-p.qcow2", "patches"},
            {"watchos/watch.qcow2", "firstboot"},
            {"watchos/watch-act.qcow2", "activation"},
    };

    /** The layer a boot or job of @step builds on: the nearest layer below @step's own whose step is done and whose file is there (the lowest one always counts). */
    static String below(String[][] chain, String step, Predicate<String> done, Predicate<String> exists) {
        int at = indexOf(chain, step);
        if (at < 0) {
            throw new IllegalArgumentException("no layer for step " + step);
        }
        for (int i = at - 1; i > 0; i--) {
            if (done.test(chain[i][1]) && exists.test(chain[i][0])) {
                return chain[i][0];
            }
        }
        return chain[0][0];
    }

    /**
     * The finished disk: the highest layer whose step is done and whose file is there, but not below @floor's own layer
     * (a lower layer is a disk that is not finished: packing it would pack iOS before its steps); null when there is
     * none. @floor: the step from which on a layer counts as the finished disk (null: any).
     */
    static String top(String[][] chain, String floor, Predicate<String> done, Predicate<String> exists) {
        int lowest = floor == null ? 0 : indexOf(chain, floor);
        if (lowest < 0) {
            throw new IllegalArgumentException("no layer for step " + floor);
        }
        for (int i = chain.length - 1; i >= lowest; i--) {
            if (done.test(chain[i][1]) && exists.test(chain[i][0])) {
                return chain[i][0];
            }
        }
        return null;
    }

    /** The layer @step builds (its own file). */
    static String layer(String[][] chain, String step) {
        int at = indexOf(chain, step);
        if (at < 0) {
            throw new IllegalArgumentException("no layer for step " + step);
        }
        return chain[at][0];
    }

    private static int indexOf(String[][] chain, String step) {
        for (int i = 0; i < chain.length; i++) {
            if (chain[i][1].equals(step)) {
                return i;
            }
        }
        return -1;
    }
}

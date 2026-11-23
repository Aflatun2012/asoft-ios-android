package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class SetupLayersTest {
    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    private static String below(String[][] chain, String step, Set<String> done, Set<String> files) {
        return SetupLayers.below(chain, step, done::contains, files::contains);
    }

    private static String top(String[][] chain, Set<String> done, Set<String> files) {
        return SetupLayers.top(chain, null, done::contains, files::contains);
    }

    @Test
    public void theFirstBootBuildsOnThePartitionedDiskAndEveryStepOnTheOneBelow() {
        Set<String> done = set("rootfs", "partition");
        Set<String> files = set("root26g.qcow2");
        assertEquals("root26g.qcow2", below(SetupLayers.IOS26, "firstboot", done, files));
        // the first boot done, with its layer: the persona job builds on it
        done.add("firstboot");
        files.add("root26-firstboot.qcow2");
        assertEquals("root26-firstboot.qcow2", below(SetupLayers.IOS26, "persona", done, files));
        done.add("persona");
        files.add("root26-persona.qcow2");
        assertEquals("root26-persona.qcow2", below(SetupLayers.IOS26, "activation", done, files));
        done.addAll(Arrays.asList("activation", "apps", "gpu", "wallpaper"));
        files.addAll(Arrays.asList("root26-activation.qcow2", "root26-apps.qcow2", "root26-gpu.qcow2", "root.qcow2"));
        assertEquals("root.qcow2", below(SetupLayers.IOS26, "locale", done, files));
    }

    @Test
    public void aLayerOfAStepThatDidNotEndCleanlyIsNeverABase() {
        // the first boot ended without a clean end: its layer is there, its step is not done
        Set<String> done = set("rootfs", "partition");
        Set<String> files = set("root26g.qcow2", "root26-firstboot.qcow2");
        assertEquals("root26g.qcow2", below(SetupLayers.IOS26, "firstboot", done, files));
        assertEquals("root26g.qcow2", below(SetupLayers.IOS26, "persona", done, files));
        assertEquals("root26g.qcow2", top(SetupLayers.IOS26, done, files));
        // a persona layer left by a killed job, the first boot done
        done.add("firstboot");
        files.add("root26-persona.qcow2");
        assertEquals("root26-firstboot.qcow2", below(SetupLayers.IOS26, "activation", done, files));
    }

    @Test
    public void aSetupBegunBeforeTheLayersGoesOnOnTheLayerBelow() {
        // 0.1.7: the first boot and the persona job wrote into root26g.qcow2; their steps are done, their layers are not there
        Set<String> done = set("rootfs", "partition", "firstboot", "persona");
        Set<String> files = set("root26g.qcow2");
        assertEquals("root26g.qcow2", below(SetupLayers.IOS26, "activation", done, files));
        // the first boot done in place, the persona job still to run: its layer is made over root26g
        assertEquals("root26g.qcow2", below(SetupLayers.IOS26, "persona", set("partition", "firstboot"), files));
        // the first boot done in a layer, the persona job done in place (cannot happen, but must not break)
        assertEquals("root26-firstboot.qcow2", below(SetupLayers.IOS26, "activation", done, set("root26g.qcow2", "root26-firstboot.qcow2")));
    }

    @Test
    public void theFinishedDiskIsTheHighestLayerWhoseStepIsDone() {
        Set<String> all = set("partition", "firstboot", "persona", "activation", "apps", "gpu", "wallpaper", "locale");
        Set<String> files = set("root26g.qcow2", "root26-firstboot.qcow2", "root26-persona.qcow2", "root26-activation.qcow2",
                "root26-apps.qcow2", "root26-gpu.qcow2", "root.qcow2", "root-locale.qcow2");
        assertEquals("root-locale.qcow2", top(SetupLayers.IOS26, all, files));
        // the locale job did not end cleanly: its layer is left, root.qcow2 is the disk
        Set<String> notLocale = new HashSet<>(all);
        notLocale.remove("locale");
        assertEquals("root.qcow2", top(SetupLayers.IOS26, notLocale, files));
        // a setup begun before the layers: the locale job wrote into root.qcow2
        Set<String> old = new HashSet<>(files);
        old.removeAll(set("root-locale.qcow2", "root26-firstboot.qcow2", "root26-persona.qcow2"));
        assertEquals("root.qcow2", top(SetupLayers.IOS26, all, old));
        assertNull(top(SetupLayers.IOS26, set(), set()));
    }

    @Test
    public void theFloorKeepsAnUnfinishedLowerLayerFromBeingPacked() {
        // everything up to the gpu step is done, the wallpaper boot is not: no disk is finished yet
        Set<String> done = set("partition", "firstboot", "persona", "activation", "apps", "gpu");
        Set<String> files = set("root26g.qcow2", "root26-firstboot.qcow2", "root26-persona.qcow2", "root26-activation.qcow2",
                "root26-apps.qcow2", "root26-gpu.qcow2");
        assertEquals("root26-gpu.qcow2", top(SetupLayers.IOS26, done, files));
        assertNull(SetupLayers.top(SetupLayers.IOS26, "wallpaper", done::contains, files::contains));
        done.add("wallpaper");
        files.add("root.qcow2");
        assertEquals("root.qcow2", SetupLayers.top(SetupLayers.IOS26, "wallpaper", done::contains, files::contains));
        done.add("locale");
        files.add("root-locale.qcow2");
        assertEquals("root-locale.qcow2", SetupLayers.top(SetupLayers.IOS26, "wallpaper", done::contains, files::contains));
        assertNull(SetupLayers.top(SetupLayers.WATCH, "firstboot", s -> false, f -> true));
    }

    @Test(expected = IllegalArgumentException.class)
    public void aFloorWithoutALayerIsRefused() {
        SetupLayers.top(SetupLayers.IOS26, "pack", s -> true, f -> true);
    }

    @Test
    public void theWatchActivationBuildsItsOwnLayerOnTheFirstBoot() {
        Set<String> done = set("rootfs", "patches", "firstboot");
        Set<String> files = set("watchos/rootw.qcow2", "watchos/rootw-p.qcow2", "watchos/watch.qcow2");
        assertEquals("watchos/watch.qcow2", below(SetupLayers.WATCH, "activation", done, files));
        assertEquals("watchos/watch.qcow2", top(SetupLayers.WATCH, done, files));
        files.add("watchos/watch-act.qcow2");
        // its layer is there but its step is not done: the disk is still the first boot's
        assertEquals("watchos/watch.qcow2", top(SetupLayers.WATCH, done, files));
        done.add("activation");
        assertEquals("watchos/watch-act.qcow2", top(SetupLayers.WATCH, done, files));
        // the watch's first boot builds on the patched disk (its own overlay, as before)
        assertEquals("watchos/rootw-p.qcow2", below(SetupLayers.WATCH, "firstboot", done, files));
    }

    @Test
    public void everyStepOfTheChainsIsAStepOfTheSetup() {
        for (String[] l : SetupLayers.IOS26) {
            assertTrue(l[1], isStep(PhoneSetup26.steps(PhoneSetup26.IOS26), l[1]));
        }
        for (String[] l : SetupLayers.WATCH) {
            assertTrue(l[1], isStep(PhoneSetup26.steps(PhoneSetup26.WATCH), l[1]));
        }
        // the layers of a chain are different files, and the chain's order is the setup's
        Set<String> names = new HashSet<>();
        int last = -1;
        for (String[] l : SetupLayers.IOS26) {
            assertTrue(l[0], names.add(l[0]));
            int at = indexOf(PhoneSetup26.steps(PhoneSetup26.IOS26), l[1]);
            assertTrue(l[1], at > last);
            last = at;
        }
        names.clear();
        last = -1;
        for (String[] l : SetupLayers.WATCH) {
            assertTrue(l[0], names.add(l[0]));
            int at = indexOf(PhoneSetup26.steps(PhoneSetup26.WATCH), l[1]);
            assertTrue(l[1], at > last);
            last = at;
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void aStepWithoutALayerIsRefused() {
        SetupLayers.below(SetupLayers.IOS26, "pack", s -> true, f -> true);
    }

    @Test
    public void aStepsOwnLayerIsNamedByTheChain() {
        assertEquals("root26-firstboot.qcow2", SetupLayers.layer(SetupLayers.IOS26, "firstboot"));
        assertEquals("root-locale.qcow2", SetupLayers.layer(SetupLayers.IOS26, "locale"));
        assertEquals("watchos/watch-act.qcow2", SetupLayers.layer(SetupLayers.WATCH, "activation"));
    }

    private static boolean isStep(String[][] steps, String key) {
        return indexOf(steps, key) >= 0;
    }

    private static int indexOf(String[][] steps, String key) {
        for (int i = 0; i < steps.length; i++) {
            if (steps[i][0].equals(key)) {
                return i;
            }
        }
        return -1;
    }
}

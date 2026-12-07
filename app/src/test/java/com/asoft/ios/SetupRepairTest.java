package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SetupRepairTest {
    private static byte[] rawTc(int version, int entries) {
        int size = version == 1 ? 22 : 24;
        byte[] b = new byte[24 + size * entries];
        b[0] = (byte) version;
        Arrays.fill(b, 4, 20, (byte) 'A');
        b[20] = (byte) entries;
        b[21] = (byte) (entries >> 8);
        for (int i = 24; i < b.length; i++) {
            b[i] = (byte) (i * 7 + 1);
        }
        return b;
    }

    private static byte[] qcow() {
        byte[] b = new byte[512];
        b[0] = 'Q';
        b[1] = 'F';
        b[2] = 'I';
        b[3] = (byte) 0xfb;
        return b;
    }

    private static byte[] text(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static String problem(SetupRepair.Kind k, byte[] f) {
        return SetupRepair.problem(k, true, f.length, Arrays.copyOf(f, Math.min(f.length, SetupRepair.HEAD)));
    }

    // -- what a file of each kind looks like ----------------------------------------------------------------

    @Test
    public void aTrustCacheIsRawVersion1Or2WithAllItsEntriesOrAnIm4p() {
        assertNull(problem(SetupRepair.Kind.TRUST_CACHE, rawTc(2, 40)));
        assertNull(problem(SetupRepair.Kind.TRUST_CACHE, rawTc(1, 3)));
        assertNull(problem(SetupRepair.Kind.TRUST_CACHE, rawTc(2, 0)));
        byte[] im4p = new byte[300];
        System.arraycopy(text("0\u0082\u0001 \u0016\u0004IM4Ptrst"), 0, im4p, 0, 13);
        assertNull(problem(SetupRepair.Kind.TRUST_CACHE, im4p));
        // cut: the header says 40 entries, the file has 10
        byte[] cut = Arrays.copyOf(rawTc(2, 40), 24 + 24 * 10);
        assertEquals("is not a trust cache", problem(SetupRepair.Kind.TRUST_CACHE, cut));
        byte[] v3 = rawTc(2, 4);
        v3[0] = 3;
        assertEquals("is not a trust cache", problem(SetupRepair.Kind.TRUST_CACHE, v3));
        assertEquals("is not a trust cache", problem(SetupRepair.Kind.TRUST_CACHE, new byte[] {2, 0, 0, 0, 1, 2}));
    }

    @Test
    public void theFileOfTheIssuesIsAllZeroAndAnEmptyOneIsNoTrustCacheEither() {
        // mktc.py: "neither a trust cache (raw or IM4P) nor a CDHash list" is what a zero-filled file gives
        assertEquals("is all zero", problem(SetupRepair.Kind.TRUST_CACHE, new byte[2000]));
        assertEquals("is all zero", SetupRepair.problem(SetupRepair.Kind.TRUST_CACHE, true, 24, new byte[24]));
        // (mktc.py reads an empty file as a CDHash list of nothing and writes a cache without them: not the message of the issues)
        assertEquals("is empty", SetupRepair.problem(SetupRepair.Kind.TRUST_CACHE, true, 0, new byte[0]));
        assertEquals("is not there", SetupRepair.problem(SetupRepair.Kind.TRUST_CACHE, false, 0, new byte[0]));
        assertEquals("is not a trust cache", problem(SetupRepair.Kind.TRUST_CACHE, text("some text, not hashes of a cache, at all")));
    }

    @Test
    public void aQcow2StartsWithQfiAndAFb() {
        assertNull(problem(SetupRepair.Kind.QCOW2, qcow()));
        assertEquals("is all zero", problem(SetupRepair.Kind.QCOW2, new byte[512]));
        assertEquals("is not a qcow2 disk", problem(SetupRepair.Kind.QCOW2, text("QFI?....")));
        byte[] raw = new byte[512];
        raw[0] = (byte) 0xeb;
        raw[510] = (byte) 0x55;
        raw[511] = (byte) 0xaa;
        assertEquals("is not a qcow2 disk", problem(SetupRepair.Kind.QCOW2, raw));
    }

    @Test
    public void aTextListIsNotEmptyNorZeroNorBinary() {
        assertNull(problem(SetupRepair.Kind.TEXT_LIST, text("0123456789abcdef0123456789abcdef01234567\n")));
        assertEquals("is empty", SetupRepair.problem(SetupRepair.Kind.TEXT_LIST, true, 0, new byte[0]));
        assertEquals("is all zero", problem(SetupRepair.Kind.TEXT_LIST, new byte[100]));
        assertEquals("is not a text list", problem(SetupRepair.Kind.TEXT_LIST, rawTc(2, 4)));
    }

    // -- which marks go back -----------------------------------------------------------------------------------

    /** A group's work folder: the files (name -> bytes) and the marks. */
    private static final class Work implements SetupRepair.Files {
        final Map<String, byte[]> files = new HashMap<>();
        final Set<String> done = new HashSet<>();

        @Override
        public boolean exists(String rel) {
            return files.containsKey(rel);
        }

        @Override
        public long length(String rel) {
            return files.get(rel).length;
        }

        @Override
        public byte[] head(String rel) {
            byte[] b = files.get(rel);
            return Arrays.copyOf(b, Math.min(b.length, SetupRepair.HEAD));
        }

        SetupRepair.Plan plan(String group) {
            List<String> order = Arrays.asList(SetupRepair.IOS26.equals(group) ? SetupRepair.IOS26_ORDER : SetupRepair.WATCH_ORDER);
            return SetupRepair.plan(group, order, done::contains, this,
                    n -> n.replace("{OS}", "OS.dmg").replace("{SYSOS}", "SYS.dmg").replace("{APPOS}", "APP.dmg"));
        }
    }

    /** A healthy iOS 26 setup done up to and including @upTo: every file a done step leaves, and the images the later steps read. */
    private static Work ios26(String upTo) {
        Work w = new Work();
        List<String> order = Arrays.asList(SetupRepair.IOS26_ORDER);
        for (String s : order.subList(0, order.indexOf(upTo) + 1)) {
            w.done.add(s);
            for (SetupRepair.Out o : SetupRepair.outs(SetupRepair.IOS26, s)) {
                w.files.put(o.file, o.kind == SetupRepair.Kind.QCOW2 ? qcow() : o.kind == SetupRepair.Kind.TEXT_LIST
                        ? text("0123456789abcdef0123456789abcdef01234567\n") : rawTc(2, 9));
            }
        }
        if (!w.done.contains("apps")) {
            w.files.put("os/OS.dmg", new byte[100]);    // (the apps step deletes it at its end)
        }
        if (!w.done.contains("partition")) {
            w.files.put("root26.qcow2", qcow());
        }
        return w;
    }

    @Test
    public void aHealthySetupIsLeftAlone() {
        for (String upTo : SetupRepair.IOS26_ORDER) {
            if (!upTo.equals("pack")) {
                assertTrue(upTo, ios26(upTo).plan(SetupRepair.IOS26).isEmpty());
            }
        }
        assertTrue(new Work().plan(SetupRepair.IOS26).isEmpty());
    }

    /** The issues #555, #571, #576: the apps step is done, root26-apps.tc is zero-filled, the GPU step cannot run. */
    @Test
    public void appsDoneWithAZeroFilledTrustCacheGoesBackToAppsAndGpu() {
        Work w = ios26("apps");
        w.files.put("root26-apps.tc", new byte[24 + 24 * 9]);
        SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
        // the apps step reads the iOS image, which it deleted at its end: the decrypt step makes it again (its download
        // goes back by itself when the AEA is gone: PhoneSetup26.decrypt)
        assertEquals(Arrays.asList("decrypt", "apps"), p.redo);
        assertTrue(p.line, p.line.startsWith("ios26: root26-apps.tc (left by the apps step) is all zero;"));
        assertFalse(p.line.contains("\n"));
        // the step before the apps step and the ones before it stay done
        assertFalse(p.redo.contains("activation"));
    }

    /** The run loop does the steps without a mark in order: after the plan's marks are taken away, apps runs, then gpu. */
    @Test
    public void resumeAfterTheRepairRunsAppsAndThenGpu() {
        for (byte[] bad : new byte[][] {new byte[0], new byte[216], new byte[24 + 24 * 9]}) {
            Work w = ios26("apps");
            w.files.put("root26-apps.tc", bad);
            SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
            assertFalse(p.isEmpty());
            w.done.removeAll(p.redo);
            List<String> toRun = new ArrayList<>();
            for (String s : SetupRepair.IOS26_ORDER) {
                if (!w.done.contains(s)) {
                    toRun.add(s);
                }
            }
            assertEquals(Arrays.asList("decrypt", "apps", "gpu", "wallpaper", "locale", "pack"), toRun);
            // a second look finds nothing more to take back (the next run's apps step writes a good file)
            w.files.put("root26-apps.tc", rawTc(2, 9));
            assertTrue(w.plan(SetupRepair.IOS26).isEmpty());
        }
    }

    @Test
    public void theSameWithTheGpuStepDoneAndWithTheImageStillThere() {
        Work w = ios26("gpu");
        w.files.put("root26-apps.tc", new byte[0]);
        w.files.put("os/OS.dmg", new byte[100]);
        SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
        assertEquals(Arrays.asList("apps", "gpu"), p.redo);
        assertTrue(p.line, p.line.contains("is empty"));
        // everything later that is done goes too
        Work late = ios26("locale");
        late.files.put("root26-apps.tc", new byte[50]);
        assertEquals(Arrays.asList("decrypt", "apps", "gpu", "wallpaper", "locale"), late.plan(SetupRepair.IOS26).redo);
    }

    @Test
    public void theEarliestBadStepDecides() {
        Work w = ios26("locale");
        w.files.put("root26-gpu.tc", new byte[48]);
        w.files.put("root26-activation.tc", new byte[48]);
        assertEquals(Arrays.asList("decrypt", "activation", "apps", "gpu", "wallpaper", "locale"), w.plan(SetupRepair.IOS26).redo);
    }

    @Test
    public void everyJudgedStepOfIos26GoesBackWithTheStepsAfterIt() {
        List<String> order = Arrays.asList(SetupRepair.IOS26_ORDER);
        for (String step : order) {
            for (SetupRepair.Out o : SetupRepair.outs(SetupRepair.IOS26, step)) {
                Work w = ios26("locale");
                w.files.put(o.file, new byte[64]);
                SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
                assertFalse(o.file, p.isEmpty());
                // the step itself and every done step after it, none before it (but producers of what a redo reads)
                List<String> want = new ArrayList<>();
                for (String s : order.subList(order.indexOf(step), order.size())) {
                    if (w.done.contains(s)) {
                        want.add(s);
                    }
                }
                List<String> got = new ArrayList<>(p.redo);
                got.removeAll(Arrays.asList("fetch", "decrypt", "rootfs"));
                want.removeAll(Arrays.asList("fetch", "decrypt", "rootfs"));
                assertEquals(o.file, want, got);
                for (String s : p.redo) {
                    assertTrue(o.file + " " + s, w.done.contains(s));
                }
            }
        }
    }

    @Test
    public void aLayerThatIs0_1_7sNeverMadeIsNotAFaultButAMissingAppsLayerIs() {
        Work w = ios26("locale");
        w.files.remove("root26-firstboot.qcow2");
        w.files.remove("root26-persona.qcow2");
        w.files.remove("root-locale.qcow2");
        assertTrue(w.plan(SetupRepair.IOS26).isEmpty());
        w.files.remove("root26-apps.qcow2");
        SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
        assertEquals("apps", p.redo.get(1));
        assertTrue(p.line, p.line.contains("root26-apps.qcow2 (left by the apps step) is not there"));
    }

    @Test
    public void aStepWithoutItsMarkIsNotJudgedAndAFinishedGroupIsLeftAlone() {
        Work w = ios26("gpu");
        w.files.put("root26-apps.tc", new byte[64]);
        w.done.remove("apps");
        w.done.remove("gpu");
        w.files.remove("root26-gpu.tc");
        w.files.remove("root26-gpu.qcow2");
        assertTrue(w.plan(SetupRepair.IOS26).isEmpty());     // the apps step runs anyway and makes it again
        Work packed = ios26("locale");
        packed.done.add("pack");
        packed.files.clear();
        assertTrue(packed.plan(SetupRepair.IOS26).isEmpty());
    }

    @Test
    public void filesOfOtherKindsAreLeftAlone() {
        Work w = ios26("locale");
        w.files.put("fw/bootkc", new byte[0]);
        w.files.put("dtree-phone", new byte[10]);
        w.files.put("rd-shell.hfs", new byte[0]);
        assertTrue(w.plan(SetupRepair.IOS26).isEmpty());
        assertNull(SetupRepair.kindOf(SetupRepair.IOS26, "fw/bootkc"));
        assertEquals(SetupRepair.Kind.TRUST_CACHE, SetupRepair.kindOf(SetupRepair.IOS26, "root26-apps.tc"));
        assertEquals(SetupRepair.Kind.TEXT_LIST, SetupRepair.kindOf(SetupRepair.WATCH, "watchos/rootw-p.hashes"));
    }

    @Test
    public void aRedoOfRootfsNeedsAllThreeDownloads() {
        Work w = ios26("partition");
        w.files.put("root26.tc", new byte[40]);
        SetupRepair.Plan p = w.plan(SetupRepair.IOS26);
        assertEquals(Arrays.asList("fetch", "decrypt", "rootfs", "partition"), p.redo);
    }

    // -- watchOS -------------------------------------------------------------------------------------------------

    private static Work watch(String upTo) {
        Work w = new Work();
        List<String> order = Arrays.asList(SetupRepair.WATCH_ORDER);
        for (String s : order.subList(0, order.indexOf(upTo) + 1)) {
            w.done.add(s);
            for (SetupRepair.Out o : SetupRepair.outs(SetupRepair.WATCH, s)) {
                w.files.put(o.file, o.kind == SetupRepair.Kind.QCOW2 ? qcow() : o.kind == SetupRepair.Kind.TEXT_LIST
                        ? text("0123456789abcdef0123456789abcdef01234567\n") : rawTc(2, 5));
            }
        }
        if (!w.done.contains("rootfs")) {
            w.files.put("watchos/os/OS.dmg", new byte[100]);
        }
        return w;
    }

    @Test
    public void watchOsStepsGoBackWithTheOnesAfterThem() {
        assertTrue(watch("activation").plan(SetupRepair.WATCH).isEmpty());
        Work w = watch("activation");
        w.files.put("watchos/rootw.tc", new byte[24]);
        assertEquals(Arrays.asList("patches", "firstboot", "activation"), w.plan(SetupRepair.WATCH).redo);
        w = watch("firstboot");
        w.files.put("watchos/rootw-p.hashes", new byte[0]);
        assertEquals(Arrays.asList("patches", "firstboot"), w.plan(SetupRepair.WATCH).redo);
        // the watch's first layers of 0.1.7 may be missing
        w = watch("activation");
        w.files.remove("watchos/watch-act.qcow2");
        assertTrue(w.plan(SetupRepair.WATCH).isEmpty());
        w.files.remove("watchos/watch.qcow2");
        assertEquals(Arrays.asList("firstboot", "activation"), w.plan(SetupRepair.WATCH).redo);
    }

    @Test
    public void aBadWatchDiskNeedsItsImageAgainAndSoTheDecrypt() {
        Work w = watch("patches");
        w.files.put("watchos/rootw.qcow2", new byte[512]);
        assertEquals(Arrays.asList("decrypt", "rootfs", "patches"), w.plan(SetupRepair.WATCH).redo);
        w.files.put("watchos/os/OS.dmg", new byte[8]);
        assertEquals(Arrays.asList("rootfs", "patches"), w.plan(SetupRepair.WATCH).redo);
    }

    // -- the rest ------------------------------------------------------------------------------------------------

    @Test
    public void thePlansOrderIsTheSetupsOrder() {
        assertArrayEquals(SetupRepair.IOS26_ORDER, SetupRepair.order(PhoneSetup26.IOS26_STEPS).toArray());
        assertArrayEquals(SetupRepair.WATCH_ORDER, SetupRepair.order(PhoneSetup26.WATCH_STEPS).toArray());
        assertEquals(PhoneSetup26.IOS26, SetupRepair.IOS26);
        assertEquals(PhoneSetup26.WATCH, SetupRepair.WATCH);
    }

    @Test
    public void onlyTheRootfsStepReadsTheSystemImageAndTheAppImage() {
        assertTrue(SetupRepair.rootfsOnly(true, "SYS.dmg.aea", "SYS.dmg", "APP.dmg"));
        assertTrue(SetupRepair.rootfsOnly(true, "APP.dmg", "SYS.dmg", "APP.dmg"));
        assertFalse(SetupRepair.rootfsOnly(true, "OS.dmg.aea", "SYS.dmg", "APP.dmg"));
        assertFalse(SetupRepair.rootfsOnly(false, "SYS.dmg.aea", "SYS.dmg", "APP.dmg"));
        assertNotNull(SetupRepair.NOTHING);
    }
}

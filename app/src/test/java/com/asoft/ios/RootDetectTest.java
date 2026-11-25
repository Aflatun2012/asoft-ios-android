package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class RootDetectTest {

    /** A fake phone that has the given files and apps and records what it was asked. */
    private static final class Fake implements RootDetect.Looker {
        final Set<String> files = new HashSet<>();
        final Set<String> apps = new HashSet<>();
        final List<String> asked = new ArrayList<>();

        Fake file(String... paths) {
            files.addAll(Arrays.asList(paths));
            return this;
        }

        Fake app(String... names) {
            apps.addAll(Arrays.asList(names));
            return this;
        }

        @Override
        public boolean hasFile(String path) {
            asked.add(path);
            return files.contains(path);
        }

        @Override
        public boolean hasApp(String packageName) {
            return apps.contains(packageName);
        }
    }

    @Test
    public void constantsAsGiven() {
        assertEquals(Arrays.asList("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk"),
                Arrays.asList(RootDetect.SU_FOLDERS));
        assertEquals(Arrays.asList("me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra",
                "app.kitsusu.manager", "com.topjohnwu.magisk", "io.github.vvb2060.magisk",
                "io.github.huskydg.magisk", "me.bmax.apatch"), Arrays.asList(RootDetect.MANAGER_APPS));
    }

    @Test
    public void nothingSeen() {
        RootDetect.Found f = RootDetect.look("/a:/b", new Fake());
        assertFalse(f.any());
        assertTrue(f.suFiles.isEmpty());
        assertTrue(f.managerApps.isEmpty());
        assertEquals("no su, no root manager app", f.oneLine());
    }

    @Test
    public void pathFoldersFirstThenTheUsualOnesEachOnce() {
        Fake fake = new Fake();
        RootDetect.look("/odd/bin:/system/bin:/odd/bin:/sbin", fake);
        assertEquals(Arrays.asList("/odd/bin/su", "/system/bin/su", "/sbin/su", "/system/xbin/su", "/su/bin/su",
                "/debug_ramdisk/su"), fake.asked);
    }

    @Test
    public void emptyPartsSpacesAndTrailingSlashes() {
        Fake fake = new Fake();
        RootDetect.look(":: /x/ :/y//:  :/z", fake);
        assertEquals(Arrays.asList("/x/su", "/y/su", "/z/su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/su/bin/su", "/debug_ramdisk/su"), fake.asked);
    }

    @Test
    public void rootFolderStaysRoot() {
        Fake fake = new Fake().file("/su");
        RootDetect.Found f = RootDetect.look("/:///", fake);
        assertEquals(Collections.singletonList("/su"), f.suFiles);
        assertEquals(1, Collections.frequency(fake.asked, "/su"));
        assertFalse(fake.asked.contains("//su"));
    }

    @Test
    public void nullAndEmptyPathUseTheUsualFolders() {
        for (String path : new String[] {null, ""}) {
            Fake fake = new Fake();
            RootDetect.look(path, fake);
            assertEquals(Arrays.asList("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
                    "/debug_ramdisk/su"), fake.asked);
        }
    }

    @Test
    public void onlyAnApp() {
        RootDetect.Found f = RootDetect.look(null, new Fake().app("com.topjohnwu.magisk", "me.weishu.kernelsu"));
        assertTrue(f.any());
        assertTrue(f.suFiles.isEmpty());
        assertEquals(Arrays.asList("me.weishu.kernelsu", "com.topjohnwu.magisk"), f.managerApps);
        assertEquals("manager app me.weishu.kernelsu, com.topjohnwu.magisk", f.oneLine());
    }

    @Test
    public void onlyAFile() {
        RootDetect.Found f = RootDetect.look("/odd", new Fake().file("/sbin/su", "/odd/su"));
        assertTrue(f.any());
        assertEquals(Arrays.asList("/odd/su", "/sbin/su"), f.suFiles);
        assertEquals("su at /odd/su, /sbin/su", f.oneLine());
    }

    @Test
    public void fileAndApp() {
        RootDetect.Found f = RootDetect.look(null, new Fake().file("/system/xbin/su").app("me.bmax.apatch"));
        assertEquals("su at /system/xbin/su; manager app me.bmax.apatch", f.oneLine());
    }

    @Test
    public void unknownAppsAreIgnored() {
        assertFalse(RootDetect.look(null, new Fake().app("com.example.other")).any());
    }

    @Test(expected = UnsupportedOperationException.class)
    public void foundListsCannotBeChanged() {
        RootDetect.look(null, new Fake().file("/sbin/su")).suFiles.add("x");
    }

    @Test
    public void thisPhoneWithoutAContext() {
        // On a PC there is no su in the usual places; with no context no app can be found either.
        RootDetect.Found f = RootDetect.look((android.content.Context) null);
        assertTrue(f.managerApps.isEmpty());
    }

    @Test
    public void noLookerSeesNothing() {
        RootDetect.Found f = RootDetect.look("/system/bin", null);
        assertFalse(f.any());
        assertEquals("no su, no root manager app", f.oneLine());
    }
}

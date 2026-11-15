package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class RootDetectTest {
    /** A phone as a list of files and installed packages; counts what it was asked (nothing here runs su). */
    private static final class Fake implements RootDetect.Probe {
        final Set<String> files = new HashSet<>(), packages = new HashSet<>();
        final List<String> asked = new ArrayList<>();

        Fake file(String f) {
            files.add(f);
            return this;
        }

        Fake pkg(String p) {
            packages.add(p);
            return this;
        }

        @Override
        public boolean fileExists(String path) {
            asked.add(path);
            return files.contains(path);
        }

        @Override
        public boolean packageInstalled(String pkg) {
            return packages.contains(pkg);
        }
    }

    private static final String PATH = "/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin";

    @Test
    public void aPhoneWithoutRootHasNone() {
        RootDetect.Result r = RootDetect.detect(PATH, new Fake());
        assertFalse(r.found());
        assertEquals("no su, no root manager app", r.summary());
    }

    @Test
    public void suOnPathCounts() {
        RootDetect.Result r = RootDetect.detect(PATH, new Fake().file("/system/xbin/su"));
        assertTrue(r.found());
        assertEquals(Arrays.asList("/system/xbin/su"), r.suPaths);
        assertTrue(r.managers.isEmpty());
    }

    @Test
    public void suInTheUsualRootFoldersCountsWithoutPath() {
        for (String f : new String[] {"/system/bin/su", "/sbin/su", "/su/bin/su", "/debug_ramdisk/su"}) {
            assertTrue(f, RootDetect.detect("", new Fake().file(f)).found());
            assertTrue(f, RootDetect.detect(null, new Fake().file(f)).found());
        }
    }

    @Test
    public void aManagerAppCountsWhereKernelSuHidesItsSu() {
        // KernelSU does not show its su to an app it has not allowed: the manager app is the sign
        RootDetect.Result r = RootDetect.detect(PATH, new Fake().pkg("me.weishu.kernelsu"));
        assertTrue(r.found());
        assertTrue(r.suPaths.isEmpty());
        assertEquals(Arrays.asList("me.weishu.kernelsu"), r.managers);
        assertEquals("manager app me.weishu.kernelsu", r.summary());
    }

    @Test
    public void everyManagerOfTheListCounts() {
        for (String m : RootDetect.MANAGERS) {
            assertTrue(m, RootDetect.detect(PATH, new Fake().pkg(m)).found());
        }
        assertTrue(Arrays.asList(RootDetect.MANAGERS).contains("com.topjohnwu.magisk"));
        assertTrue(Arrays.asList(RootDetect.MANAGERS).contains("me.bmax.apatch"));
    }

    @Test
    public void aFolderIsLookedAtOnceAndOnlyBySuItself() {
        Fake f = new Fake();
        RootDetect.detect("/system/bin:/system/bin/:/system/xbin", f);
        // "/system/bin" and "/system/bin/" are two spellings but the SU_DIRS add "/system/bin" a third time
        assertEquals(1, java.util.Collections.frequency(f.asked, "/system/bin/su"));
        for (String a : f.asked) {
            assertTrue(a, a.endsWith("/su"));
        }
    }

    @Test
    public void aTrailingSlashAndBlankEntriesAreHarmless() {
        assertTrue(RootDetect.detect(":/sbin/::  :", new Fake().file("/sbin/su")).found());
    }
}

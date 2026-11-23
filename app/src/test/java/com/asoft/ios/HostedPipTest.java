package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** HostedPip: the small window's shape within Android's limits, when it is made, and what the window shows and holds. */
public class HostedPipTest {
    /** Android's own limits for a picture-in-picture window, width : height. */
    private static final double MIN = 1 / 2.39, MAX = 2.39;

    private static double ratio(int[] a) {
        return (double) a[0] / a[1];
    }

    @Test
    public void theFramesOwnShapeWhenAndroidTakesIt() {
        assertArrayEquals(new int[] {6, 13}, HostedPip.aspect(960, 2080));      // the fast quality on the S25 Ultra
        assertArrayEquals(new int[] {6, 13}, HostedPip.aspect(1440, 3120));     // the full quality
        assertArrayEquals(new int[] {9, 16}, HostedPip.aspect(1080, 1920));
        assertArrayEquals(new int[] {1, 1}, HostedPip.aspect(500, 500));
        assertArrayEquals(new int[] {16, 9}, HostedPip.aspect(1920, 1080));
    }

    @Test
    public void aFrameWithoutASizeGivesTheS25Shape() {
        assertArrayEquals(new int[] {6, 13}, HostedPip.aspect(0, 0));
        assertArrayEquals(new int[] {6, 13}, HostedPip.aspect(-1, 2080));
        assertArrayEquals(new int[] {6, 13}, HostedPip.aspect(960, 0));
    }

    @Test
    public void aShapeAndroidRefusesBecomesTheNearestItTakes() {
        int[] narrow = HostedPip.aspect(1000, 3000);      // 1:3, narrower than 1:2.39
        assertTrue(ratio(narrow) > MIN);
        assertEquals(0.42, ratio(narrow), 1e-9);
        int[] wide = HostedPip.aspect(3000, 1000);
        assertTrue(ratio(wide) < MAX);
        assertEquals(2.38, ratio(wide), 1e-9);
    }

    @Test
    public void everyShapeIsInsideAndroidsLimits() {
        for (int w = 1; w <= 4000; w += 37) {
            for (int h = 1; h <= 4000; h += 41) {
                int[] a = HostedPip.aspect(w, h);
                assertTrue(w + "x" + h, a[0] > 0 && a[1] > 0);
                assertTrue(w + "x" + h, ratio(a) > MIN && ratio(a) < MAX);
            }
        }
    }

    @Test
    public void aShapeJustInsideTheLimitsIsKept() {
        assertArrayEquals(new int[] {21, 50}, HostedPip.aspect(420, 1000));
        assertArrayEquals(new int[] {211, 500}, HostedPip.aspect(422, 1000));
        assertArrayEquals(new int[] {119, 50}, HostedPip.aspect(2380, 1000));
        assertArrayEquals(new int[] {21, 50}, HostedPip.aspect(419, 1000));     // just outside: the limit itself
        assertArrayEquals(new int[] {119, 50}, HostedPip.aspect(2381, 1000));
    }

    @Test
    public void theWindowIsMadeOnlyWithTheSettingThePhonesSupportAndARunningGuest() {
        assertTrue(HostedPip.wanted(true, true, true));
        assertFalse(HostedPip.wanted(false, true, true));
        assertFalse(HostedPip.wanted(true, false, true));
        assertFalse(HostedPip.wanted(true, true, false));
    }

    @Test
    public void theSmallWindowsCoverSaysTheStateAloneAndNeverToTap() {
        assertTrue(HostedPip.coverText(HostedPip.COVER_OFF, false).contains("tap to wake"));
        assertFalse(HostedPip.coverText(HostedPip.COVER_OFF, true).contains("tap"));
        assertTrue(HostedPip.coverText(HostedPip.COVER_OFF, true).contains("off"));
        assertTrue(HostedPip.coverText(HostedPip.COVER_STARTING, false).contains("about a minute"));
        assertTrue(HostedPip.coverText(HostedPip.COVER_STARTING, true).contains("starting"));
        // short lines: the window is about 135 dp wide
        for (int state : new int[] {HostedPip.COVER_OFF, HostedPip.COVER_STARTING}) {
            for (String line : HostedPip.coverText(state, true).split("\n")) {
                assertTrue(line, line.length() <= 14);
            }
        }
        assertTrue(HostedPip.coverTextSize(true) < HostedPip.coverTextSize(false));
    }

    @Test
    public void theFullScreenAlwaysHoldsTheDisplayOnTheSmallWindowWhileIosShowsSomething() {
        assertTrue(HostedPip.keepsDisplayOn(false, false));
        assertTrue(HostedPip.keepsDisplayOn(false, true));
        assertTrue(HostedPip.keepsDisplayOn(true, false));
        assertFalse(HostedPip.keepsDisplayOn(true, true));
    }

    @Test
    public void theSmallWindowNeverSetsThePhonesBrightness() {
        assertEquals(0.4f, HostedPip.brightness(false, 0.4f), 0f);
        assertEquals(-1f, HostedPip.brightness(false, -1f), 0f);
        assertTrue(HostedPip.brightness(true, 0.4f) < 0);
        assertTrue(HostedPip.brightness(true, -1f) < 0);
    }

    @Test
    public void theSettingsWords() {
        assertEquals("On", HostedPip.label(true));
        assertEquals("Off", HostedPip.label(false));
        assertTrue(HostedPip.explain().contains("touches do not reach it"));
        assertTrue(HostedPip.explain().contains("display off"));
        assertTrue(HostedPip.firstTimeToast().contains("settings"));
    }
}

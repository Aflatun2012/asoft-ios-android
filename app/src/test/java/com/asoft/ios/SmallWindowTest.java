package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** SmallWindow: the window's shape within Android's limits, when it is made, and what the window shows and holds. */
public class SmallWindowTest {
    /** Android's own limits for a picture-in-picture window, width : height. */
    private static final double MIN = 1 / 2.39, MAX = 2.39;

    private static double ratio(int[] a) {
        return (double) a[0] / a[1];
    }

    @Test
    public void thePicturesOwnShapeWhenAndroidTakesIt() {
        assertArrayEquals(new int[] {6, 13}, SmallWindow.aspect(960, 2080));      // iOS 27's fast quality on the S25 Ultra
        assertArrayEquals(new int[] {6, 13}, SmallWindow.aspect(1440, 3120));     // the full quality, and the phone's screen
        assertArrayEquals(new int[] {9, 16}, SmallWindow.aspect(1080, 1920));
        assertArrayEquals(new int[] {1, 1}, SmallWindow.aspect(500, 500));
        assertArrayEquals(new int[] {16, 9}, SmallWindow.aspect(1920, 1080));
    }

    @Test
    public void aPictureWithoutASizeGivesTheS25Shape() {
        assertArrayEquals(new int[] {6, 13}, SmallWindow.aspect(0, 0));
        assertArrayEquals(new int[] {6, 13}, SmallWindow.aspect(-1, 2080));
        assertArrayEquals(new int[] {6, 13}, SmallWindow.aspect(960, 0));
    }

    @Test
    public void aShapeAndroidRefusesBecomesTheNearestItTakes() {
        int[] narrow = SmallWindow.aspect(1000, 3000);      // 1:3, narrower than 1:2.39
        assertTrue(ratio(narrow) > MIN);
        assertEquals(0.42, ratio(narrow), 1e-9);
        int[] wide = SmallWindow.aspect(3000, 1000);
        assertTrue(ratio(wide) < MAX);
        assertEquals(2.38, ratio(wide), 1e-9);
    }

    @Test
    public void everyShapeIsInsideAndroidsLimits() {
        for (int w = 1; w <= 4000; w += 37) {
            for (int h = 1; h <= 4000; h += 41) {
                int[] a = SmallWindow.aspect(w, h);
                assertTrue(w + "x" + h, a[0] > 0 && a[1] > 0);
                assertTrue(w + "x" + h, ratio(a) > MIN && ratio(a) < MAX);
            }
        }
    }

    @Test
    public void aShapeJustInsideTheLimitsIsKept() {
        assertArrayEquals(new int[] {21, 50}, SmallWindow.aspect(420, 1000));
        assertArrayEquals(new int[] {211, 500}, SmallWindow.aspect(422, 1000));
        assertArrayEquals(new int[] {119, 50}, SmallWindow.aspect(2380, 1000));
        assertArrayEquals(new int[] {21, 50}, SmallWindow.aspect(419, 1000));     // just outside: the limit itself
        assertArrayEquals(new int[] {119, 50}, SmallWindow.aspect(2381, 1000));
    }

    @Test
    public void theWindowIsMadeOnlyWithTheSettingThePhonesSupportAndSomethingRunning() {
        assertTrue(SmallWindow.wanted(true, true, true));
        assertFalse(SmallWindow.wanted(false, true, true));
        assertFalse(SmallWindow.wanted(true, false, true));
        assertFalse(SmallWindow.wanted(true, true, false));
    }

    @Test
    public void ios27sCoverInTheSmallWindowSaysTheStateAloneAndNeverToTap() {
        assertTrue(SmallWindow.coverText(SmallWindow.COVER_OFF, false).contains("tap to wake"));
        assertFalse(SmallWindow.coverText(SmallWindow.COVER_OFF, true).contains("tap"));
        assertTrue(SmallWindow.coverText(SmallWindow.COVER_OFF, true).contains("off"));
        assertTrue(SmallWindow.coverText(SmallWindow.COVER_STARTING, false).contains("about a minute"));
        assertTrue(SmallWindow.coverText(SmallWindow.COVER_STARTING, true).contains("starting"));
        // short lines: the window is about 135 dp wide
        for (int state : new int[] {SmallWindow.COVER_OFF, SmallWindow.COVER_STARTING}) {
            for (String line : SmallWindow.coverText(state, true).split("\n")) {
                assertTrue(line, line.length() <= 14);
            }
        }
    }

    @Test
    public void textIsSmallInTheSmallWindowAndAsGivenOnTheFullScreen() {
        assertEquals(16f, SmallWindow.textSize(false, 16), 0f);
        assertEquals(18f, SmallWindow.textSize(false, 18), 0f);
        assertEquals(9f, SmallWindow.textSize(true, 16), 0f);
        assertEquals(9f, SmallWindow.textSize(true, 18), 0f);
    }

    @Test
    public void aHintThatAsksForATouchIsLeftOutOfTheSmallWindow() {
        assertEquals("tap to wake", SmallWindow.hint(false, "tap to wake"));
        assertEquals("", SmallWindow.hint(true, "tap to wake"));
        assertEquals("12 s", SmallWindow.hint(true, "12 s"));       // a save's seconds stay
        assertEquals("12 s", SmallWindow.hint(false, "12 s"));
        assertEquals("", SmallWindow.hint(true, null));
        assertEquals("", SmallWindow.hint(false, null));
    }

    @Test
    public void theFullScreenAlwaysHoldsTheDisplayOnTheSmallWindowWhileTheSystemShowsSomething() {
        assertTrue(SmallWindow.keepsDisplayOn(false, false));
        assertTrue(SmallWindow.keepsDisplayOn(false, true));
        assertTrue(SmallWindow.keepsDisplayOn(true, false));
        assertFalse(SmallWindow.keepsDisplayOn(true, true));
    }

    @Test
    public void theSmallWindowNeverSetsThePhonesBrightness() {
        assertEquals(0.4f, SmallWindow.brightness(false, 0.4f), 0f);
        assertEquals(-1f, SmallWindow.brightness(false, -1f), 0f);
        assertTrue(SmallWindow.brightness(true, 0.4f) < 0);
        assertTrue(SmallWindow.brightness(true, -1f) < 0);
    }

    @Test
    public void theSettingsWordsNameTheirSystem() {
        assertEquals("On", SmallWindow.label(true));
        assertEquals("Off", SmallWindow.label(false));
        assertEquals("Small window: On", SmallWindow.menuItem(true));
        assertEquals("Small window: Off", SmallWindow.menuItem(false));
        for (String name : new String[] {"iOS 27", "iOS 26", "iOS 16", "watchOS"}) {
            assertTrue(SmallWindow.explain(name).startsWith("When you leave " + name + "'s screen"));
            assertTrue(SmallWindow.explain(name).contains("touches do not reach it"));
            assertTrue(SmallWindow.explain(name).contains("display off"));
            assertTrue(SmallWindow.firstTimeToast(name).startsWith(name + " stays in a small window"));
            assertTrue(SmallWindow.firstTimeToast(name).contains(name + "'s menu"));
        }
        assertTrue(SmallWindow.setupExplain().contains("how far the setup is"));
        assertTrue(SmallWindow.setupExplain().contains("Keep screen on during setup"));
    }

    @Test
    public void theSetupsCardSaysWhatTheRunDoes() {
        // running: the page's own progress words, else the percent, else that it works
        assertEquals("step 3 of 12, 42%", SmallWindow.setupDetail(true, false, null, false, false, false, false, "step 3 of 12, 42%", 42));
        assertEquals("42%", SmallWindow.setupDetail(true, false, null, false, false, false, false, null, 42));
        assertEquals("42%", SmallWindow.setupDetail(true, false, null, false, false, false, false, "", 42));
        assertEquals("working", SmallWindow.setupDetail(true, false, null, false, false, false, false, null, -1));
        // what holds a run comes before its progress, the network first
        assertEquals("waits for Wi-Fi", SmallWindow.setupDetail(true, false, null, true, true, true, true, "step 1 of 12", 5));
        assertEquals("waits for the network", SmallWindow.setupDetail(true, false, null, true, true, false, true, "step 1 of 12", 5));
        assertEquals("paused", SmallWindow.setupDetail(true, false, null, true, true, false, false, "step 1 of 12", 5));
        assertEquals("waits: heat or battery", SmallWindow.setupDetail(true, false, null, false, true, false, false, "step 1 of 12", 5));
        // ended
        assertEquals("done", SmallWindow.setupDetail(false, true, null, false, false, false, false, null, 100));
        assertEquals("not running", SmallWindow.setupDetail(false, false, null, false, false, false, false, null, -1));
        // a stop's reason is long: the card sends the reader to the page
        assertEquals("stopped: open to see why", SmallWindow.setupDetail(false, true, "the download broke off", false, false, false, false, null, 12));
        assertEquals("stopped: open to see why", SmallWindow.setupDetail(true, false, "x", false, false, false, false, "step 2 of 4", 12));
    }
}

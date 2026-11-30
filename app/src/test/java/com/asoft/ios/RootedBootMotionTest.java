package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The boot screen's motion: the ring follows the stages read from the log and never shows one that was not read. */
public class RootedBootMotionTest {
    private static final float EPS = 0.001f;

    @Test
    public void aPartFillsInItsTimeOnceItsStageIsRead() {
        RootedBootMotion m = new RootedBootMotion();
        assertEquals(0f, m.ring(1000, 1), EPS);
        assertTrue(m.moving());
        assertEquals(0.5f, m.ring(1000 + RootedBootMotion.PART_MS / 2, 1), 0.01f);
        float full = m.ring(1000 + RootedBootMotion.PART_MS, 1);
        assertTrue(full >= 1f);
        assertFalse(m.moving());
    }

    @Test
    public void theNextPartNeverCompletesByItself() {
        RootedBootMotion m = new RootedBootMotion();
        long t = 0;
        for (int i = 0; i < 40; i++) {
            m.ring(t, 3);
            t += 100;
        }
        float soon = m.ring(t, 3);
        assertTrue(soon >= 3f);
        // ten minutes inside one stage, looked at four times a second
        float late = soon;
        for (int i = 0; i < 2400; i++) {
            t += 250;
            late = m.ring(t, 3);
        }
        assertTrue(late > soon);
        assertTrue(late <= 3f + RootedBootMotion.CREEP_MAX + EPS);
        assertTrue(late < 4f);
    }

    @Test
    public void itNeverGoesBackWhileTheStagesDoNot() {
        RootedBootMotion m = new RootedBootMotion();
        long t = 0;
        float last = 0f;
        int[] stages = {1, 1, 1, 2, 2, 2, 2, 5, 5, 5, 5, 5, 5, 5, 5, 5, 6, 6, 9, 10, 10, 10, 10, 10, 10, 10, 10, 10};
        for (int stage : stages) {
            for (int i = 0; i < 12; i++) {
                float now = m.ring(t, stage);
                assertTrue("at " + t + " ms: " + now + " after " + last, now >= last - EPS);
                last = now;
                t += 33;
            }
        }
        assertEquals(10f, last, EPS);
    }

    @Test
    public void theLastStageIsExactlyFullAndStaysThere() {
        RootedBootMotion m = new RootedBootMotion();
        long t = 0;
        float v = 0f;
        for (int i = 0; i < 400; i++) {
            v = m.ring(t, RootedBootStage.TOP);
            t += 33;
        }
        assertEquals(RootedBootStage.TOP, v, EPS);
        assertEquals(RootedBootStage.TOP, m.ring(t + 600000, RootedBootStage.TOP), EPS);
    }

    @Test
    public void aNewBootTakesTheRingBackAtOnce() {
        RootedBootMotion m = new RootedBootMotion();
        long t = 0;
        for (int i = 0; i < 200; i++) {
            m.ring(t, 8);
            t += 33;
        }
        assertEquals(2f, m.ring(t, 2), EPS);
    }

    @Test
    public void aStalledProcessDoesNotJumpTheRing() {
        RootedBootMotion m = new RootedBootMotion();
        m.ring(0, 10);
        // one minute without a look counts as one second: 2.5 parts
        assertEquals(2.5f, m.ring(60000, 10), 0.01f);
    }

    @Test
    public void stagesOutOfRangeAreHeldInIt() {
        RootedBootMotion m = new RootedBootMotion();
        assertEquals(0f, m.ring(0, -3), EPS);
        assertEquals(0f, m.ring(5000, -3), EPS);
        long t = 5000;
        float v = 0f;
        for (int i = 0; i < 400; i++) {
            t += 33;
            v = m.ring(t, 99);
        }
        assertEquals(RootedBootStage.TOP, v, EPS);
    }

    @Test
    public void theLogoArrivesWithASmallOvershootAndRests() {
        assertEquals(0f, RootedBootMotion.popScale(0), EPS);
        float highest = 0f;
        for (long ms = 0; ms <= RootedBootMotion.POP_MS; ms += 10) {
            highest = Math.max(highest, RootedBootMotion.popScale(ms));
        }
        assertTrue(highest > 1.02f);
        assertTrue(highest < 1.3f);
        assertEquals(1f, RootedBootMotion.popScale(RootedBootMotion.POP_MS), EPS);
        assertEquals(1f, RootedBootMotion.popScale(RootedBootMotion.POP_MS + 100000), EPS);
        assertEquals(0f, RootedBootMotion.popAlpha(0), EPS);
        assertEquals(1f, RootedBootMotion.popAlpha(RootedBootMotion.POP_FADE_MS), EPS);
    }

    @Test
    public void theOpeningWaitsForIosThenGrowsToTheWholePanel() {
        assertEquals(0f, RootedBootMotion.reveal(-1), EPS);
        assertEquals(0f, RootedBootMotion.reveal(0), EPS);
        assertFalse(RootedBootMotion.revealing(-1));
        assertFalse(RootedBootMotion.revealing(RootedBootMotion.REVEAL_DELAY_MS - 1));
        assertTrue(RootedBootMotion.revealing(RootedBootMotion.REVEAL_DELAY_MS));
        float last = 0f;
        for (long ms = RootedBootMotion.REVEAL_DELAY_MS; ms <= RootedBootMotion.REVEAL_DELAY_MS
                + RootedBootMotion.REVEAL_MS; ms += 25) {
            float now = RootedBootMotion.reveal(ms);
            assertTrue(now >= last);
            last = now;
        }
        assertEquals(1f, last, EPS);
        assertFalse(RootedBootMotion.revealing(RootedBootMotion.REVEAL_DELAY_MS + RootedBootMotion.REVEAL_MS));
    }
}

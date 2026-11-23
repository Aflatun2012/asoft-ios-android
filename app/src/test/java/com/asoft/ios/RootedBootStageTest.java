package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

/** How far iOS's boot has got, read from xnuhost's log: the boot screen's line. */
public class RootedBootStageTest {
    private static RootedBootStage.Scan scan(int from, String... lines) {
        return RootedBootStage.scan(Arrays.asList(lines), from);
    }

    @Test
    public void nothingYetIsStageZeroAndTheFrameworkIsStopping() {
        assertEquals(0, scan(0).stage);
        assertEquals("Stopping Android's framework", RootedBootStage.text(0));
    }

    @Test
    public void theMarkersRaiseTheStageInTheOrderOfTheBoot() {
        assertEquals(1, scan(0, "[   0.010] xnuhost I xnuhost: session ABI 1").stage);
        assertEquals(2, scan(0, "[   0.200] xnuhost I cpu0: entering the kernel at 0xfffffff007004000").stage);
        assertEquals(3, scan(0, "[   1.000] guest Darwin Kernel Version 25.0.0: Wed Oct  1").stage);
        assertEquals(4, scan(0, "[   2.000] guest BSD root: disk4s1, major 1, minor 4").stage);
        assertEquals(5, scan(0, "[   3.000] guest OneiOS Data: first start (making the Data store)").stage);
        assertEquals(5, scan(0, "[   3.000] guest OneiOS Data: unpacking the seed").stage);
        assertEquals(6, scan(0, "[   4.000] guest load_init_program: attempting to load /sbin/launchd").stage);
        assertEquals(7, scan(0, "[   5.000] guest com.apple.xpc.launchd|started").stage);
        assertEquals(8, scan(0, "[   9.000] guest backboardd[85]: up").stage);
        assertEquals(9, scan(0, "[  12.000] guest SpringBoard[90]: up").stage);
        assertEquals(9, scan(0, "[  12.000] guest launchd: crashed: SpringBoard.123").stage);
        assertEquals(10, scan(0, "[  20.000] xnuhost I guest ready: first frame").stage);
    }

    @Test
    public void theStageOnlyGoesUpAndAnABIlineBeginsABootAgain() {
        assertEquals(7, scan(7, "[ 1.000] guest BSD root: disk4s1").stage);
        RootedBootStage.Scan again = scan(9, "[ 99.000] xnuhost I xnuhost: session ABI 1", "[ 99.100] xnuhost I cpu0: entering the kernel at 0x1");
        assertTrue(again.newBoot);
        assertEquals(2, again.stage);
    }

    @Test
    public void aPanicAndAStopAreSaidAsTheEnd() {
        RootedBootStage.Scan s = scan(3,
                "[  40.000] guest panic(cpu 1 caller 0xfffffff00b322674): Kernel data abort",
                "[  40.500] xnuhost I stopping: the guest panicked (reason 3, code 0)",
                "[  40.600] xnuhost I exit 4");
        assertEquals("Kernel panic: Kernel data abort", s.ending());
        assertEquals("the guest panicked", s.why);
        assertEquals("4", s.code);
        RootedBootStage.Scan stop = scan(10, "[ 100.000] xnuhost I stopping: a return was asked (reason 1, code 0)", "[ 100.500] xnuhost I exit 0");
        assertEquals("iOS stopped: a return was asked (xnuhost exit 0)", stop.ending());
        RootedBootStage.Scan err = scan(0, "[ 1.000] xnuhost E gpu: no drm2kgsl", "[ 1.100] xnuhost I exit 4");
        assertEquals("xnuhost ended with exit 4: gpu: no drm2kgsl", err.ending());
        assertEquals("", scan(0, "[ 1.000] xnuhost I xnuhost: session ABI 1").ending());
    }

    @Test
    public void aNewBootForgetsTheEarlierEnd() {
        RootedBootStage.Scan s = scan(0, "[ 1.000] xnuhost I stopping: out of memory (reason 2, code 0)", "[ 9.000] xnuhost I xnuhost: session ABI 1");
        assertEquals("", s.ending());
    }

    @Test
    public void everyStageHasWordsAndTheDataStageSaysItTakesMinutes() {
        for (int i = 0; i <= RootedBootStage.LAST; i++) {
            assertFalse(RootedBootStage.text(i).isEmpty());
        }
        assertTrue(RootedBootStage.text(5).contains("few minutes"));
        assertEquals("iOS is up: waiting for its first frame", RootedBootStage.text(10));
    }

    /** The lines are the display helper's own (OneiOS runtime/display: OneiOSDisplay.java's log, src/jni.c). */
    @Test
    public void theHelpersFirstFrameByEitherWayOrReadyWithItsLayerUpEndsTheBootScreen() {
        String up = "oneios-display: layer up\noneios-display: display projection set to the active mode 1440x3120\n";
        assertFalse(RootedBootStage.helperDraws("", false));
        assertFalse(RootedBootStage.helperDraws("", true));
        assertFalse(RootedBootStage.helperDraws(up, false));
        assertTrue(RootedBootStage.helperDraws(up, true));
        assertTrue(RootedBootStage.helperDraws(up + "oneios-display: first frame posted (1440x3120 buffer, stride 1440, format 1)\n", false));
        // xnuhost writes into the helper's own buffers (today's runtime): another line, and "posted" never comes
        assertTrue(RootedBootStage.helperDraws(up + "oneios-display: own buffers: 3, xnuhost writes the frames into them\n"
                + "oneios-display: first frame shown from its own buffer 0\n", false));
        assertFalse(RootedBootStage.helperDraws(up + "oneios-display: own buffers: 3, xnuhost writes the frames into them\n", false));
    }

    @Test
    public void theBootScreenByItselfWalksTheStagesThenTheNoticeThenTheReturn() {
        long bound = 13_000;
        int slots = RootedBootStage.LAST + 3;
        int[] seen = new int[RootedBootStage.LAST + 1];
        for (int i = 0; i < slots; i++) {
            RootedBootStage.Alone a = RootedBootStage.alone(i * bound / slots + 1, bound);
            if (i <= RootedBootStage.LAST) {
                assertEquals(i, a.stage);
                assertEquals("", a.ended);
                assertFalse(a.back);
                seen[i]++;
            } else if (i == RootedBootStage.LAST + 1) {
                assertEquals(3, a.stage);
                assertEquals(RootedBootStage.ALONE_NOTICE, a.ended);
                assertFalse(a.back);
            } else {
                assertEquals(0, a.stage);
                assertEquals("", a.ended);
                assertTrue(a.back);
            }
        }
        for (int n : seen) {
            assertEquals(1, n);
        }
        // a slot's first millisecond belongs to it, the one before to the slot before
        assertEquals(1, RootedBootStage.alone(1000, bound).stage);
        assertEquals(0, RootedBootStage.alone(999, bound).stage);
    }

    @Test
    public void theBootScreenByItselfHoldsItsEdges() {
        assertEquals(0, RootedBootStage.alone(-5, 10_000).stage);
        assertFalse(RootedBootStage.alone(-5, 10_000).back);
        assertTrue(RootedBootStage.alone(10_000, 10_000).back);
        assertTrue(RootedBootStage.alone(99_999_999, 10_000).back);
        // a bound below 1 ms counts as 1: the first moment is slot 0, anything later the last
        assertEquals(0, RootedBootStage.alone(0, 0).stage);
        assertFalse(RootedBootStage.alone(0, -3).back);
        assertTrue(RootedBootStage.alone(1, 0).back);
        assertTrue(RootedBootStage.alone(5, -3).back);
    }

    @Test
    public void garbageAndStampsAreHarmless() {
        assertEquals(0, scan(0, "", "no stamp guest Darwin Kernel Version", "[x] guest Darwin").stage);
        assertEquals(3, scan(0, "guest Darwin Kernel Version 25").stage);
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class RootedBootStageTest {
    private static RootedBootStage.Reading read(int from, String... lines) {
        return RootedBootStage.follow(Arrays.asList(lines), from);
    }

    private static int stageOf(String line) {
        return read(0, line).stage;
    }

    @Test
    public void aWholeBootReachesEveryStageInOrder() {
        String[] lines = {
            "[    0.010] xnuhost I xnuhost: session ABI 1",
            "[    0.500] xnuhost I cpu0: entering the kernel at 0xfffffe0007004000",
            "[    1.000] guest Darwin Kernel Version 27.0.0: root:xnu",
            "[    2.000] guest BSD root: md0, major 2, minor 0",
            "[    3.000] guest OneiOS Data: first start",
            "[   50.000] guest load_init_program: attempting to load /sbin/launchd",
            "[   51.000] guest com.apple.xpc.launchd|1.0] hello",
            "[   60.000] guest backboardd[44]: started",
            "[   70.000] guest SpringBoard[55]: started",
            "[   80.000] xnuhost I guest ready: first frame",
        };
        int[] expected = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        int stage = 0;
        for (int i = 0; i < lines.length; i++) {
            RootedBootStage.Reading r = RootedBootStage.follow(Collections.singletonList(lines[i]), stage);
            assertEquals("line " + i, expected[i], r.stage);
            stage = r.stage;
        }
        assertEquals(10, RootedBootStage.follow(Arrays.asList(lines), 0).stage);
        assertTrue(RootedBootStage.follow(Arrays.asList(lines), 0).bootBegan);
    }

    @Test
    public void nothingSeenIsStageZero() {
        assertEquals(0, RootedBootStage.follow(null, 0).stage);
        assertEquals(0, RootedBootStage.follow(Collections.<String>emptyList(), 0).stage);
        assertEquals(0, read(0, "hello", "", "xnuhost D debug").stage);
        assertEquals(4, RootedBootStage.follow(null, 4).stage);
        assertFalse(RootedBootStage.follow(null, 0).bootBegan);
        assertEquals("", RootedBootStage.follow(null, 0).howEnded());
    }

    @Test
    public void nullEntriesAreSkippedAndStageSoFarIsHeld() {
        assertEquals(3, RootedBootStage.follow(Arrays.asList(null, "guest Darwin Kernel Version 1"), 0).stage);
        assertEquals(10, RootedBootStage.follow(Collections.<String>emptyList(), 99).stage);
        assertEquals(0, RootedBootStage.follow(Collections.<String>emptyList(), -4).stage);
    }

    @Test
    public void everyMarkerAlone() {
        assertEquals(3, stageOf("guest Darwin Kernel Version 27"));
        assertEquals(4, stageOf("guest BSD root: md0"));
        assertEquals(5, stageOf("guest OneiOS Data: first start"));
        assertEquals(5, stageOf("guest OneiOS Data: unpacking the seed"));
        assertEquals(6, stageOf("guest load_init_program: attempting to load x"));
        assertEquals(7, stageOf("guest com.apple.xpc.launchd|x"));
        assertEquals(8, stageOf("guest backboardd[1]: x"));
        assertEquals(9, stageOf("guest SpringBoard[1]: x"));
        assertEquals(9, stageOf("guest Process[9] crashed: SpringBoard."));
        assertEquals(2, stageOf("xnuhost I cpu0: entering the kernel at 0x1"));
        assertEquals(1, stageOf("xnuhost I xnuhost: session ABI 1"));
        assertEquals(10, stageOf("xnuhost I guest ready: first frame"));
    }

    @Test
    public void markersMustStartTheConsoleText() {
        assertEquals(0, stageOf("guest the Darwin Kernel Version"));
        assertEquals(0, stageOf("guest OneiOS Data: ready"));
        assertEquals(0, stageOf("xnuhost D cpu0: entering the kernel at 1"));
        assertEquals(0, stageOf("xnuhost I the cpu0: entering the kernel at 1"));
    }

    @Test
    public void spacesBeforeConsoleTextAreSkipped() {
        assertEquals(4, stageOf("guest    BSD root: md0"));
        assertEquals(4, stageOf("[   1.234] guest   BSD root: md0"));
    }

    @Test
    public void theStageNeverGoesDown() {
        assertEquals(9, read(0, "guest SpringBoard[1]", "guest BSD root: x", "xnuhost I cpu0: entering the kernel at 1")
                .stage);
        assertEquals(7, read(7, "guest BSD root: x").stage);
        assertEquals(10, read(10, "guest backboardd[2]").stage);
    }

    @Test
    public void linesOutOfOrder() {
        assertEquals(10, read(0, "xnuhost I guest ready: first frame", "guest Darwin Kernel Version 1").stage);
        assertEquals(6, read(0, "guest load_init_program: attempting to load a", "guest BSD root: x").stage);
    }

    @Test
    public void aNewBootStartsAgain() {
        RootedBootStage.Reading r = read(9,
                "guest panic(cpu 0 caller 0xabc): bad",
                "xnuhost I stopping: out (reason 1, code 2)",
                "xnuhost I exit 3",
                "xnuhost E boom");
        assertEquals(9, r.stage);
        assertFalse(r.bootBegan);
        assertEquals("bad", r.panic);
        r = read(9, "xnuhost I xnuhost: session ABI 1");
        assertEquals(1, r.stage);
        assertTrue(r.bootBegan);
        r = read(9,
                "guest panic(cpu 0 caller 0xabc): bad",
                "xnuhost I stopping: out",
                "xnuhost I exit 3",
                "xnuhost E boom",
                "xnuhost I xnuhost: session ABI 1");
        assertEquals(1, r.stage);
        assertEquals("", r.panic);
        assertEquals("", r.cause);
        assertEquals("", r.exitCode);
        assertEquals("", r.lastFault);
        assertEquals("", r.howEnded());
    }

    @Test
    public void textsFromBeforeANewBootAreForgottenButLaterOnesStay() {
        RootedBootStage.Reading r = read(0,
                "xnuhost E first",
                "xnuhost I xnuhost: session ABI 1",
                "xnuhost E second",
                "guest Darwin Kernel Version 1");
        assertEquals("second", r.lastFault);
        assertEquals(3, r.stage);
    }

    @Test
    public void timeStamps() {
        assertEquals(4, stageOf("[    1.234] guest BSD root: a"));
        assertEquals(4, stageOf("[12.345] guest BSD root: a"));
        assertEquals(4, stageOf("[1.000] guest BSD root: a"));
        assertEquals(2, stageOf("[ 1.000] xnuhost I cpu0: entering the kernel at 1"));
        assertEquals(2, stageOf("[    1.234] xnuhost I cpu0: entering the kernel at 1"));
    }

    @Test
    public void malformedStampsAreNotRemoved() {
        for (String stamp : new String[] {"[1.23] ", "[1.2345] ", "[a.234] ", "[.234] ", "[1.234]", "[1,234] ", "[1.234]  ",
            "[ ] ", "[1234] ", "[1.234] x ", "[", "[ 1.234 ] "}) {
            assertEquals(stamp, 0, stageOf(stamp + "guest BSD root: a"));
            // These lines would be read if the stamp were wrongly removed.
            assertEquals(stamp, "", read(0, stamp + "xnuhost I exit 3").exitCode);
        }
        assertEquals(0, stageOf("[1.234]  guest Darwin Kernel Version"));
        assertEquals("", read(0, "[1.23] xnuhost I exit 3").exitCode);
        assertEquals("3", read(0, "[1.234] xnuhost I exit 3").exitCode);
    }

    @Test
    public void lineEndsAreRemovedFirst() {
        assertEquals("3", read(0, "xnuhost I exit 3\r").exitCode);
        assertEquals("3", read(0, "xnuhost I exit 3\r\n").exitCode);
        assertEquals("x", read(0, "xnuhost I stopping: x (reason 1, code 2)\r").cause);
        assertEquals("x", read(0, "xnuhost I stopping: x (reason 1, code 2)\r\n").cause);
        assertEquals("boom", read(0, "guest panic(cpu 0 caller 0x1): boom\r\n").panic);
        assertEquals(4, stageOf("guest BSD root: x\r\n"));
        assertEquals(4, stageOf("[ 1.000] guest BSD root: x\r"));
        assertEquals("f", read(0, "xnuhost E f\n").lastFault);
        assertEquals(0, stageOf("\r\n"));
    }

    @Test
    public void aSecondStoppingReplacesTheCause() {
        assertEquals("two", read(0, "xnuhost I stopping: one", "xnuhost I stopping: two (reason 1, code 2)").cause);
        assertEquals("", read(0, "xnuhost I stopping: one", "xnuhost I stopping: ").cause);
        assertEquals("", read(0, "xnuhost I stopping: ").cause);
    }

    @Test
    public void engineLinesNeedExactlyOneSpace() {
        assertEquals("", read(0, "xnuhost I  exit 3").exitCode);
        assertEquals(0, stageOf("xnuhost I  guest ready: first frame"));
        assertEquals("", read(0, "xnuhost E").lastFault);
        assertEquals(0, stageOf("xnuhost I"));
    }

    @Test
    public void engineTextInConsoleLinesIsNotEngineText() {
        assertEquals(0, stageOf("guest xnuhost I guest ready: first frame"));
        assertEquals("", read(0, "guest xnuhost I exit 3").exitCode);
        assertEquals("", read(0, "guest xnuhost E bad").lastFault);
    }

    @Test
    public void restartAndFaultLinesAreNotRead() {
        RootedBootStage.Reading r = read(0,
                "xnuhost I the guest asked for a restart: starting again",
                "xnuhost !! fault on a host thread: 11, 0x1",
                "xnuhost D debugging",
                "guest sheng-exit: a[1] status 0x1 reason ns 1 code 0x2",
                "guest [a: killed] exiting with signal 9");
        assertEquals(0, r.stage);
        assertEquals("", r.howEnded());
        assertEquals("", r.lastFault);
    }

    @Test
    public void aStampIsRemovedOnlyOnce() {
        assertEquals(0, stageOf("[1.000] [2.000] guest BSD root: a"));
    }

    @Test
    public void aPanicLineAndASecondOne() {
        RootedBootStage.Reading r = read(0,
                "[    9.000] guest panic(cpu 3 caller 0xfffffe00): first text: x",
                "[    9.100] guest panic(cpu 0 caller 0x1): second");
        assertEquals("first text: x", r.panic);
        assertEquals("The iOS kernel panicked: first text: x", r.howEnded());
        assertEquals(0, r.stage);
    }

    @Test
    public void panicLineShapeIsStrict() {
        for (String text : new String[] {"panic(cpu caller 0x1): x", "panic(cpu 1 caller 0x): x", "panic(cpu 1 caller 0xAB): x",
            "panic(cpu 1 caller 0xzz): x", "panic(cpu 1 caller 1a): x", "panic(cpu 1 caller 0x1) x", "panic(cpu 1 caller 0x1):x",
            "panic (cpu 1 caller 0x1): x", "a panic(cpu 1 caller 0x1): x", "panic(cpu 1 caller 0x1): "}) {
            assertEquals(text, "", read(0, "guest " + text).panic);
        }
        assertEquals("x", read(0, "guest panic(cpu 12 caller 0x0abcdef9): x").panic);
    }

    @Test
    public void aPanicIsNotKeptFromEngineLines() {
        assertEquals("", read(0, "xnuhost I panic(cpu 0 caller 0x1): x").panic);
    }

    @Test
    public void aSecondPanicIsKeptWhenTheFirstWasEmptyShapeOnly() {
        RootedBootStage.Reading r = read(0, "guest panic(cpu 1 caller 0x1): ", "guest panic(cpu 1 caller 0x1): real");
        assertEquals("real", r.panic);
    }

    @Test
    public void aPanicLineCanAlsoRaiseTheStage() {
        RootedBootStage.Reading r = read(0, "guest panic(cpu 1 caller 0x1): SpringBoard[3] died");
        assertEquals("SpringBoard[3] died", r.panic);
        assertEquals(9, r.stage);
    }

    @Test
    public void inLineStageWordsCountEvenWhenTheLineStartsWithAMarker() {
        assertEquals(8, stageOf("guest BSD root: see backboardd[5]"));
        assertEquals(9, stageOf("guest Darwin Kernel Version SpringBoard[5]"));
        assertEquals(9, stageOf("guest load_init_program: attempting to load x crashed: SpringBoard."));
        assertEquals(9, stageOf("guest backboardd[1] then SpringBoard[2]"));
        assertEquals(8, stageOf("guest the backboardd[1] is up"));
    }

    @Test
    public void inLineStageWordsDoNotCountInEngineLines() {
        assertEquals(0, stageOf("xnuhost I backboardd[1]"));
        assertEquals(0, stageOf("xnuhost E SpringBoard[1]"));
    }

    @Test
    public void causeWithAndWithoutTheTail() {
        assertEquals("the guest asked to stop",
                read(0, "xnuhost I stopping: the guest asked to stop (reason 3, code 12)").cause);
        assertEquals("no tail", read(0, "xnuhost I stopping: no tail").cause);
        assertEquals("a (reason x, code 1)", read(0, "xnuhost I stopping: a (reason x, code 1)").cause);
        assertEquals("a (reason 1, code 2) more", read(0, "xnuhost I stopping: a (reason 1, code 2) more").cause);
        assertEquals("a (reason 1, code )", read(0, "xnuhost I stopping: a (reason 1, code )").cause);
        assertEquals("a (reason , code 2)", read(0, "xnuhost I stopping: a (reason , code 2)").cause);
        assertEquals("a (reason 1, code 2", read(0, "xnuhost I stopping: a (reason 1, code 2").cause);
        assertEquals("(reason 1, code 2)", read(0, "xnuhost I stopping: (reason 1, code 2)").cause);
        assertEquals("a (reason 1, code 2)", read(0, "xnuhost I stopping: a (reason 1, code 2) (reason 3, code 4)").cause);
    }

    @Test
    public void exitCodeIsOnlyExactDigits() {
        assertEquals("3", read(0, "xnuhost I exit 3").exitCode);
        assertEquals("", read(0, "xnuhost I exit 3 now").exitCode);
        assertEquals("", read(0, "xnuhost I exit ").exitCode);
        assertEquals("", read(0, "xnuhost I exit").exitCode);
        assertEquals("", read(0, "xnuhost I exit x3").exitCode);
        assertEquals("", read(0, "xnuhost I exit -3").exitCode);
        assertEquals("", read(0, "guest exit 3").exitCode);
        assertEquals("14", read(0, "xnuhost I exit 3", "xnuhost I exit 14").exitCode);
    }

    @Test
    public void errorLinesSetTheLastFault() {
        assertEquals("the guest restarted 3 times without getting ready",
                read(0, "xnuhost E first", "[ 5.000] xnuhost E the guest restarted 3 times without getting ready").lastFault);
        assertEquals("", read(0, "xnuhost !! fault on a host thread: 11, 0x1").lastFault);
        assertEquals("", read(0, "xnuhost D x").lastFault);
    }

    @Test
    public void howEndedBranches() {
        RootedBootStage.Reading r = new RootedBootStage.Reading();
        assertEquals("", r.howEnded());
        r.lastFault = "only a fault";
        assertEquals("", r.howEnded());
        r.exitCode = "7";
        assertEquals("The engine ended with exit code 7: only a fault", r.howEnded());
        r.lastFault = "";
        assertEquals("The engine ended with exit code 7", r.howEnded());
        r.cause = "stopped by the user";
        assertEquals("iOS ended: stopped by the user (engine exit code 7)", r.howEnded());
        r.exitCode = "";
        assertEquals("iOS ended: stopped by the user", r.howEnded());
        r.panic = "oops";
        r.exitCode = "7";
        assertEquals("The iOS kernel panicked: oops", r.howEnded());
    }

    @Test
    public void howEndedFromLines() {
        assertEquals("iOS ended: the guest powered off (engine exit code 0)",
                read(0, "xnuhost I stopping: the guest powered off (reason 1, code 0)", "xnuhost I exit 0").howEnded());
        assertEquals("The engine ended with exit code 1: xnuhost: bad",
                read(0, "xnuhost E xnuhost: bad", "xnuhost I exit 1").howEnded());
    }

    @Test
    public void helperHasPictureAllCases() {
        assertTrue(RootedBootStage.helperHasPicture("a\noneios-display: first frame posted\nb", false));
        assertTrue(RootedBootStage.helperHasPicture("oneios-display: first frame shown from its own buffer", false));
        assertFalse(RootedBootStage.helperHasPicture("oneios-display: layer up", false));
        assertTrue(RootedBootStage.helperHasPicture("oneios-display: layer up", true));
        assertFalse(RootedBootStage.helperHasPicture("oneios-display: display projection set to the active mode", true));
        assertFalse(RootedBootStage.helperHasPicture("", true));
        assertFalse(RootedBootStage.helperHasPicture(null, true));
    }

    @Test
    public void captions() {
        assertEquals("Reading the kernel", RootedBootStage.caption(1));
        assertEquals("Starting the kernel", RootedBootStage.caption(2));
        assertEquals("The kernel is running", RootedBootStage.caption(3));
        assertEquals("iOS's system volume is mounted", RootedBootStage.caption(4));
        assertEquals("Making iOS's data: the first start takes a few minutes", RootedBootStage.caption(5));
        assertEquals("Starting launchd", RootedBootStage.caption(6));
        assertEquals("launchd is up", RootedBootStage.caption(7));
        assertEquals("The display server (backboardd) is up", RootedBootStage.caption(8));
        assertEquals("The home screen (SpringBoard) is starting", RootedBootStage.caption(9));
        assertEquals("iOS is running: waiting for its first picture", RootedBootStage.caption(10));
        assertEquals("Stopping Android's framework", RootedBootStage.caption(0));
        assertEquals("Stopping Android's framework", RootedBootStage.caption(11));
        assertEquals("Stopping Android's framework", RootedBootStage.caption(-1));
    }

    private static void assertSample(long elapsed, long bound, int stage, String notice, boolean back) {
        RootedBootStage.Sample s = RootedBootStage.sample(elapsed, bound);
        String at = elapsed + "/" + bound;
        assertEquals(at, stage, s.stage);
        assertEquals(at, notice, s.notice);
        assertEquals(at, back, s.goingBack);
    }

    @Test
    public void sampleSlotsOfAThirteenThousandBound() {
        long bound = 13000;
        assertEquals("Sample notice: an ending is shown like this", RootedBootStage.SAMPLE_NOTICE);
        assertEquals(10, RootedBootStage.TOP);
        for (int slot = 0; slot <= 10; slot++) {
            assertSample(slot * 1000L, bound, slot, "", false);
            assertSample(slot * 1000L + 999, bound, slot, "", false);
        }
        assertSample(11000, bound, 3, RootedBootStage.SAMPLE_NOTICE, false);
        assertSample(11999, bound, 3, RootedBootStage.SAMPLE_NOTICE, false);
        assertSample(12000, bound, 0, "", true);
        assertSample(12999, bound, 0, "", true);
    }

    @Test
    public void sampleAtAndAfterTheBound() {
        assertSample(0, 13000, 0, "", false);
        assertSample(13000, 13000, 0, "", true);
        assertSample(99999, 13000, 0, "", true);
        assertSample(Long.MAX_VALUE, 13000, 0, "", true);
    }

    @Test
    public void sampleWithOddBoundsAndNegatives() {
        assertSample(-5, 13000, 0, "", false);
        assertSample(Long.MIN_VALUE, 13000, 0, "", false);
        assertSample(0, 0, 0, "", false);
        assertSample(1, 0, 0, "", true);
        assertSample(0, -7, 0, "", false);
        assertSample(5, -7, 0, "", true);
        assertSample(0, 1, 0, "", false);
        assertSample(1, 1, 0, "", true);
        assertSample(Long.MAX_VALUE, Long.MAX_VALUE, 0, "", true);
        assertSample(Long.MAX_VALUE / 2, Long.MAX_VALUE, 6, "", false);
    }
}

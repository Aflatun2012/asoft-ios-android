package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The root script's wire format: @@RESULT rows and the closing @@OK / @@REFUSED / @@FAILED, and what is made of them. */
public class RootedReplyTest {
    private static RootedReply reply(String... lines) {
        RootedReply r = new RootedReply();
        for (String l : lines) {
            r.accept(l);
        }
        return r;
    }

    @Test
    public void resultRowsAndOkAreTaken() {
        RootedReply r = reply("@@RESULT stage present", "@@RESULT runtime 0.1.30-s25 1 bin/xnuhost 1 0", "@@OK status");
        assertEquals(Arrays.asList("stage present", "runtime 0.1.30-s25 1 bin/xnuhost 1 0"), r.results);
        assertEquals("status", r.ok);
        assertTrue(r.succeeded(0));
        assertNull(r.problem(0));
    }

    @Test
    public void anOkWithoutAWordIsStillOk() {
        RootedReply r = reply("@@OK");
        assertEquals("", r.ok);
        assertTrue(r.succeeded(0));
    }

    @Test
    public void carriageReturnsAreDropped() {
        RootedReply r = reply("@@RESULT stage none\r", "@@OK status\r");
        assertEquals(Arrays.asList("stage none"), r.results);
        assertEquals("status", r.ok);
    }

    @Test
    public void anOkWithAnotherExitIsNotSuccess() {
        RootedReply r = reply("@@OK switch");
        assertFalse(r.succeeded(4));
        assertFalse(r.succeeded(null));
        assertEquals("exit 4", r.problem(4));
    }

    @Test
    public void aRefusalIsTheReason() {
        RootedReply r = reply("@@REFUSED an iOS session is running: return to One UI first");
        assertEquals("an iOS session is running: return to One UI first", r.refused);
        assertFalse(r.succeeded(2));
        assertEquals("an iOS session is running: return to One UI first", r.problem(2));
    }

    @Test
    public void aFailureSaysFailed() {
        RootedReply r = reply("@@FAILED could not write os.img");
        assertEquals("failed: could not write os.img", r.problem(4));
    }

    @Test
    public void noAnswerAndKilledAreWordsToo() {
        assertEquals("stopped before it finished", reply().problem(null));
        assertEquals("exit 1: su: not allowed", reply("su: not allowed").problem(1));
        assertEquals("exit 127", reply().problem(127));
    }

    @Test
    public void stepsAreReturnedAndKept() {
        RootedReply r = new RootedReply();
        assertEquals("making the stage", r.accept("@@STEP making the stage"));
        assertNull(r.accept("@@INFO a note"));
        assertEquals(Arrays.asList("making the stage"), r.steps);
        assertEquals(Arrays.asList("a note"), r.infos);
    }

    @Test
    public void logRowsKeepTheirTextWithoutTheBar() {
        RootedReply r = reply("@@RESULT log session 120 1700000000", "| session [   1.000] xnuhost I exit 0", "| session indented   text", "|");
        assertEquals(Arrays.asList("session [   1.000] xnuhost I exit 0", "session indented   text", ""), r.rows);
    }

    @Test
    public void everythingElseIsPlainOutputAndBounded() {
        RootedReply r = new RootedReply();
        for (int i = 0; i < 500; i++) {
            r.accept("line " + i);
        }
        assertEquals(200, r.log.size());
        assertEquals("line 0", r.log.get(0));
    }

    // -- status

    @Test
    public void aStatusOfAPhoneThatIsReady() {
        List<String> rows = Arrays.asList(
                "stage present",
                "runtime 0.1.30-s25 1 bin/xnuhost 1 0",
                "image 1 27.0.1 24A446 17898940269",
                "session none returned",
                "outcome inplace 1763160000 5b1a3c9e-0000-4000-8000-000000000001",
                "ready 1");
        RootedStatus s = RootedStatus.parse(rows);
        assertTrue(s.answered);
        assertTrue(s.staged);
        assertEquals("0.1.30-s25", s.runtime.version);
        assertEquals("1", s.runtime.sessionAbi);
        assertEquals("bin/xnuhost", s.runtime.xnuhost);
        assertEquals("1", s.runtime.imageFormats);
        assertFalse(s.runtime.placeholder);
        assertEquals("27.0.1", s.image.version);
        assertEquals("24A446", s.image.build);
        assertEquals(17898940269L, s.image.bytes);
        assertFalse(s.sessionOpen);
        assertEquals("returned", s.sessionState);
        assertEquals("inplace", s.lastReturn);
        assertEquals(1763160000L, s.lastReturnAt);
        assertTrue(s.ready);
        assertNull(s.notReady);
    }

    @Test
    public void aStatusThatIsNotReadyCarriesTheOneLineWhy() {
        RootedStatus s = RootedStatus.parse(Arrays.asList("stage present", "runtime none", "image none", "session none never", "outcome none",
                "ready 0 no OneiOS runtime is staged: xnuhost, the program that runs iOS, comes with it"));
        assertTrue(s.staged);
        assertNull(s.runtime);
        assertNull(s.image);
        assertNull(s.lastReturn);
        assertFalse(s.ready);
        assertEquals("no OneiOS runtime is staged: xnuhost, the program that runs iOS, comes with it", s.notReady);
    }

    @Test
    public void aPhoneWithoutAStageIsAnAnswerToo() {
        RootedStatus s = RootedStatus.parse(Arrays.asList("stage none"));
        assertTrue(s.answered);
        assertFalse(s.staged);
    }

    @Test
    public void anOpenSessionAndAFailsafeReturn() {
        RootedStatus s = RootedStatus.parse(Arrays.asList("stage present", "session open running",
                "outcome failsafe 1763160100 user 0 not unlocked within 180 s"));
        assertTrue(s.sessionOpen);
        assertEquals("running", s.sessionState);
        assertEquals("failsafe", s.lastReturn);
        assertEquals("user 0 not unlocked within 180 s", s.lastReturnDetail);
    }

    @Test
    public void aPlaceholderRuntimeIsSaid() {
        RootedStatus s = RootedStatus.parse(Arrays.asList("stage present", "runtime 0.1.0 1 bin/xnuhost 1 1"));
        assertTrue(s.runtime.placeholder);
    }

    @Test
    public void garbageRowsAreIgnoredAndNothingIsAnAnswer() {
        RootedStatus s = RootedStatus.parse(Arrays.asList("", "mystery 1 2", "runtime short", "outcome sideways 1"));
        assertFalse(s.answered);
        assertNull(s.runtime);
        assertNull(s.lastReturn);
        assertNotNull(s);
    }

    // -- the logs verb

    @Test
    public void logsComeGroupedByTheirIdsInTheScriptsOrder() {
        List<String> results = Arrays.asList("session none", "log session 300 1763160000", "log xnuhost-3 90 1763000000",
                "log switch 40 1763159000", "log odd/../id 5 1");
        List<String> rows = Arrays.asList("session [   0.001] xnuhost I xnuhost: session ABI 1", "session [   9.000] xnuhost I exit 0",
                "xnuhost-3 old line", "switch === rooted-mode switch ===", "nobody this is no log's", "noid");
        List<RootedLogs.Entry> logs = RootedLogs.parse(results, rows);
        assertEquals(3, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals(2, logs.get(0).lines.size());
        assertEquals(300, logs.get(0).size);
        assertEquals(1763160000L, logs.get(0).mtimeSec);
        assertEquals("Earlier session 3", logs.get(1).title());
        assertEquals("The switch", logs.get(2).title());
        assertFalse(RootedLogs.sessionOpen(results));
        assertTrue(RootedLogs.sessionOpen(Arrays.asList("session open")));
    }

    @Test
    public void aLogfileChunkIsRead() {
        RootedLogs.Chunk c = RootedLogs.chunk(Arrays.asList("chunk session 5000 1000 5000"), Arrays.asList("a", "b"));
        assertEquals("session", c.id);
        assertEquals(5000, c.size);
        assertEquals(1000, c.start);
        assertEquals(5000, c.end);
        assertEquals(Arrays.asList("a", "b"), c.lines);
        assertNull(RootedLogs.chunk(Arrays.asList("log session 1 1"), Arrays.asList("a")));
    }

    @Test
    public void howTheLogEndedIsSaidInOneLine() {
        assertEquals("iOS stopped: kernel panic: Kernel data abort",
                RootedLogs.ending(Arrays.asList("[  12.000] xnuhost I xnuhost: session ABI 1",
                        "[  40.000] guest panic(cpu 1 caller 0xfffffff00b322674): Kernel data abort",
                        "[  41.000] xnuhost I stopping: the guest panicked (reason 3, code 0)",
                        "[  41.100] xnuhost I exit 4")));
        assertEquals("iOS stopped: a return was asked (xnuhost exit 0)",
                RootedLogs.ending(Arrays.asList("[ 100.000] xnuhost I stopping: a return was asked (reason 1, code 0)",
                        "[ 100.500] xnuhost I exit 0")));
        assertEquals("xnuhost ended with exit 4: gpu: no drm2kgsl",
                RootedLogs.ending(Arrays.asList("[ 1.000] xnuhost E gpu: no drm2kgsl", "[ 1.100] xnuhost I exit 4")));
        assertEquals("", RootedLogs.ending(Arrays.asList("[ 1.000] xnuhost I xnuhost: session ABI 1", "[ 2.000] xnuhost I guest ready: first frame")));
        // a restart of the guest in place forgets the earlier end
        assertEquals("", RootedLogs.ending(Arrays.asList("[ 1.000] xnuhost E old error", "[ 9.000] xnuhost I xnuhost: session ABI 1")));
    }

    @Test
    public void returnOutcomesHaveWords() {
        assertEquals("Back in Android, in place.", RootedLogs.returnWords("inplace"));
        assertTrue(RootedLogs.returnWords("reboot").contains("restart"));
        assertTrue(RootedLogs.returnWords("failsafe").contains("fail-safe"));
        assertEquals("", RootedLogs.returnWords(null));
    }
}

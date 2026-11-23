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
        RootedReply r = reply("@@RESULT stage present", "@@RESULT runtime present", "@@OK status");
        assertEquals(Arrays.asList("stage present", "runtime present"), r.results);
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
        RootedReply r = reply("@@OK start");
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

    // -- the logs verb

    @Test
    public void logsComeGroupedByTheirIdsInTheScriptsOrder() {
        List<String> results = Arrays.asList("session none", "log session 300 1763160000", "log xnuhost-3 90 1763000000",
                "log start 40 1763159000", "log odd/../id 5 1");
        List<String> rows = Arrays.asList("session [   0.001] xnuhost I xnuhost: session ABI 1", "session [   9.000] xnuhost I exit 0",
                "xnuhost-3 old line", "start === start 2026-11-23 ===", "nobody this is no log's", "noid");
        List<RootedLogs.Entry> logs = RootedLogs.parse(results, rows);
        assertEquals(3, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals(2, logs.get(0).lines.size());
        assertEquals(300, logs.get(0).size);
        assertEquals(1763160000L, logs.get(0).mtimeSec);
        assertEquals("Earlier session 3", logs.get(1).title());
        assertEquals("The start", logs.get(2).title());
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

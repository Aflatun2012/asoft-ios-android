package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class RootedLogsTest {
    private static List<String> l(String... s) {
        return Arrays.asList(s);
    }

    @Test
    public void listHoldsEveryIdInTheOrderOfTheRows() {
        List<String> results = l(
                "session open running",
                "log session 100 1700000001",
                "log start 20 1700000002",
                "log return 30 1700000003",
                "log display 40 1700000004",
                "log feeder 50 1700000005",
                "log xnuhost-1700000100 60 1700000100",
                "log xnuhost-1699999999 70 1699999999");
        List<String> rows = l(
                "session line one",
                "start only line",
                "session line two",
                "xnuhost-1700000100 older a",
                "xnuhost-1700000100 older b",
                "feeder x");
        List<RootedLogs.Log> logs = RootedLogs.list(results, rows);
        assertEquals(7, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals(100, logs.get(0).length);
        assertEquals(1700000001L, logs.get(0).changedSec);
        assertEquals(l("line one", "line two"), logs.get(0).lastLines);
        assertEquals(l("only line"), logs.get(1).lastLines);
        assertEquals(Collections.emptyList(), logs.get(2).lastLines);
        assertEquals("xnuhost-1700000100", logs.get(5).id);
        assertEquals(l("older a", "older b"), logs.get(5).lastLines);
        assertEquals("xnuhost-1699999999", logs.get(6).id);
        assertEquals("iOS session (xnuhost)", logs.get(0).heading());
        assertEquals("An earlier session (1699999999)", logs.get(6).heading());
    }

    @Test
    public void listDropsWhatDoesNotFit() {
        List<String> results = l(
                "log session 1 2",
                "log nosuch 1 2",
                "log xnuhost- 1 2",
                "log xnuhost-1234567890123456789 1 2",
                "log start 1",
                "log",
                "",
                null,
                "logs start 1 2",
                "chunk start 1 2 3");
        List<String> rows = l("nosuch x", "nospace", "", " leading", null, "start no log row", "session ok");
        List<RootedLogs.Log> logs = RootedLogs.list(results, rows);
        assertEquals(1, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals(l("ok"), logs.get(0).lastLines);
    }

    @Test
    public void listReadsBadNumbersAsZero() {
        List<RootedLogs.Log> logs = RootedLogs.list(l(
                "log session abc 12x",
                "log start -5 +7",
                "log return 99999999999999999999 1.5",
                "log display 9223372036854775807 9223372036854775808",
                "log feeder  12   34  extra"), null);
        assertEquals(5, logs.size());
        assertEquals(0, logs.get(0).length);
        assertEquals(0, logs.get(0).changedSec);
        assertEquals(0, logs.get(1).length);
        assertEquals(0, logs.get(1).changedSec);
        assertEquals(0, logs.get(2).length);
        assertEquals(0, logs.get(2).changedSec);
        assertEquals(Long.MAX_VALUE, logs.get(3).length);
        assertEquals(0, logs.get(3).changedSec);
        assertEquals(12, logs.get(4).length);
        assertEquals(34, logs.get(4).changedSec);
    }

    @Test
    public void listWithARepeatedIdReplacesInPlace() {
        List<RootedLogs.Log> logs = RootedLogs.list(l(
                "log session 1 1", "log start 2 2", "log session 9 9"), l("session x"));
        assertEquals(2, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals(9, logs.get(0).length);
        assertEquals(l("x"), logs.get(0).lastLines);
        assertEquals("start", logs.get(1).id);
    }

    @Test
    public void listWithSeveralSpacesAndEmptyLines() {
        List<RootedLogs.Log> logs = RootedLogs.list(l("log   session   5    6"), l("session  two spaces", "session "));
        assertEquals(1, logs.size());
        assertEquals(5, logs.get(0).length);
        assertEquals(l(" two spaces", ""), logs.get(0).lastLines);
    }

    @Test
    public void listWithNullsGivesNothing() {
        assertTrue(RootedLogs.list(null, null).isEmpty());
        assertTrue(RootedLogs.list(Collections.<String>emptyList(), l("session x")).isEmpty());
    }

    @Test
    public void saysOpen() {
        assertTrue(RootedLogs.saysOpen(l("session open running", "log session 1 1")));
        assertTrue(RootedLogs.saysOpen(l("session open unknown")));
        assertFalse(RootedLogs.saysOpen(l("session none returned")));
        assertFalse(RootedLogs.saysOpen(l("session none never")));
        assertFalse(RootedLogs.saysOpen(l("log session 1 1")));
        assertFalse(RootedLogs.saysOpen(Collections.<String>emptyList()));
        assertFalse(RootedLogs.saysOpen(null));
    }

    @Test
    public void headings() {
        assertEquals("iOS session (xnuhost)", RootedLogs.heading("session"));
        assertEquals("The start", RootedLogs.heading("start"));
        assertEquals("The return", RootedLogs.heading("return"));
        assertEquals("Screen helper", RootedLogs.heading("display"));
        assertEquals("Watchdog keeper", RootedLogs.heading("feeder"));
        assertEquals("An earlier session (17)", RootedLogs.heading("xnuhost-17"));
        assertEquals("xnuhost-", RootedLogs.heading("xnuhost-"));
        assertEquals("xnuhost-1x", RootedLogs.heading("xnuhost-1x"));
        assertEquals("other", RootedLogs.heading("other"));
        assertEquals("", RootedLogs.heading(""));
        assertEquals("", RootedLogs.heading(null));
    }

    @Test
    public void pieceWithAChunkRow() {
        RootedLogs.Piece p = RootedLogs.piece(l("session open running", "chunk session 5000 1200 1800", "chunk start 1 2 3"),
                l("a", "", "b c"));
        assertNotNull(p);
        assertEquals("session", p.id);
        assertEquals(5000, p.total);
        assertEquals(1200, p.offset);
        assertEquals(1800, p.upTo);
        assertEquals(l("a", "", "b c"), p.lines);
    }

    @Test
    public void pieceWithoutAChunkRow() {
        assertNull(RootedLogs.piece(l("session open running"), l("a")));
        assertNull(RootedLogs.piece(Collections.<String>emptyList(), null));
        assertNull(RootedLogs.piece(null, null));
        assertNull(RootedLogs.piece(l("chunk session 1 2"), l("a")));
        assertNull(RootedLogs.piece(l("chunks session 1 2 3"), l("a")));
    }

    @Test
    public void onlyTheFirstChunkRowCounts() {
        assertNull(RootedLogs.piece(l("chunk session 1 2", "chunk start 1 2 3"), l("a")));
        assertNull(RootedLogs.piece(l("chunk ../x 1 2 3", "chunk start 1 2 3"), l("a")));
        assertNull(RootedLogs.piece(l("chunk nosuch 1 2 3"), l("a")));
        assertNull(RootedLogs.piece(l("chunk xnuhost-1234567890123456789 1 2 3"), null));
        RootedLogs.Piece p = RootedLogs.piece(l("chunk start 1 2 3", "chunk session 4 5 6"), null);
        assertEquals("start", p.id);
    }

    @Test
    public void headingOfANineteenDigitId() {
        assertEquals("xnuhost-1234567890123456789", RootedLogs.heading("xnuhost-1234567890123456789"));
        assertEquals("An earlier session (123456789012345678)", RootedLogs.heading("xnuhost-123456789012345678"));
    }

    @Test
    public void saysOpenWithoutAStateWord() {
        List<String> row = l("session open");
        assertEquals(RootedStatus.parse(row, Collections.<String>emptyList()).sessionOpen, RootedLogs.saysOpen(row));
    }

    @Test
    public void dataRowsOfARepeatedIdAreSharedByTheOneLog() {
        List<RootedLogs.Log> logs = RootedLogs.list(l("log start 1 1", "log start 2 2"), l("start a", "start b"));
        assertEquals(1, logs.size());
        assertEquals(2, logs.get(0).length);
        assertEquals(l("a", "b"), logs.get(0).lastLines);
    }

    @Test
    public void pieceWithBadNumbersAndNoLines() {
        RootedLogs.Piece p = RootedLogs.piece(l("chunk start x -1 99999999999999999999"), null);
        assertNotNull(p);
        assertEquals("start", p.id);
        assertEquals(0, p.total);
        assertEquals(0, p.offset);
        assertEquals(0, p.upTo);
        assertTrue(p.lines.isEmpty());
    }

    @Test
    public void pieceLinesAreACopy() {
        java.util.ArrayList<String> rows = new java.util.ArrayList<>(l("one"));
        RootedLogs.Piece p = RootedLogs.piece(l("chunk start 1 0 1"), rows);
        rows.add("two");
        assertEquals(l("one"), p.lines);
    }

    @Test
    public void howEndedForAPanic() {
        assertEquals("The iOS kernel panicked: bad thing",
                RootedLogs.howEnded(l("xnuhost I xnuhost: session ABI 1", "guest panic(cpu 0 caller 0x1): bad thing")));
    }

    @Test
    public void howEndedForACauseWithAnExitCode() {
        assertEquals("iOS ended: powered off (engine exit code 0)",
                RootedLogs.howEnded(l("xnuhost I stopping: powered off (reason 1, code 0)", "xnuhost I exit 0")));
    }

    @Test
    public void howEndedForAnExitCodeWithAnError() {
        assertEquals("The engine ended with exit code 2: no good",
                RootedLogs.howEnded(l("xnuhost E no good", "xnuhost I exit 2")));
    }

    @Test
    public void howEndedForAnErrorAlone() {
        assertEquals("The engine ended: no good", RootedLogs.howEnded(l("[ 1.000] xnuhost E no good")));
    }

    @Test
    public void howEndedForNothing() {
        assertEquals("", RootedLogs.howEnded(l("guest hello", "xnuhost I something")));
        assertEquals("", RootedLogs.howEnded(Collections.<String>emptyList()));
        assertEquals("", RootedLogs.howEnded(null));
    }

    @Test
    public void howEndedOnlyCountsTheSecondBoot() {
        assertEquals("", RootedLogs.howEnded(l(
                "xnuhost I xnuhost: session ABI 1",
                "guest panic(cpu 0 caller 0x1): old",
                "xnuhost E old fault",
                "xnuhost I stopping: old cause",
                "xnuhost I exit 9",
                "xnuhost I xnuhost: session ABI 1")));
        assertEquals("The engine ended: new fault", RootedLogs.howEnded(l(
                "xnuhost I xnuhost: session ABI 1",
                "guest panic(cpu 0 caller 0x1): old",
                "xnuhost I xnuhost: session ABI 1",
                "xnuhost E new fault")));
    }

    @Test
    public void returnLines() {
        assertEquals("Back in Android, in place.", RootedLogs.returnLine("inplace"));
        assertEquals("Back in Android by a restart of the phone.", RootedLogs.returnLine("reboot"));
        assertEquals("Back in Android by the fail-safe restart.", RootedLogs.returnLine("failsafe"));
        assertEquals("", RootedLogs.returnLine(null));
        assertEquals("", RootedLogs.returnLine(""));
        assertEquals("sideways", RootedLogs.returnLine("sideways"));
        assertEquals("INPLACE", RootedLogs.returnLine("INPLACE"));
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

public class RootedShellTest {
    private static final long FAR = 600_000;   // a limit that must never be the reason for an ending
    private final List<RootedShell> started = new ArrayList<>();

    @BeforeClass
    public static void needSh() {
        boolean ok = false;
        try {
            Process p = new ProcessBuilder("sh", "-c", "echo ok").redirectErrorStream(true).start();
            p.getOutputStream().close();
            ok = p.waitFor(30, TimeUnit.SECONDS) && readAll(p.getInputStream()).trim().equals("ok");
        } catch (IOException | InterruptedException e) {
            ok = false;
        }
        Assume.assumeTrue("no POSIX sh", ok);
    }

    /** Whatever a test did, no shell of it is left running. */
    @After
    public void endAll() {
        for (RootedShell s : started) {
            s.stop();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int n;
        while ((n = in.read(buffer)) != -1) {
            all.write(buffer, 0, n);
        }
        return new String(all.toByteArray(), StandardCharsets.UTF_8);
    }

    private RootedShell sh(String text) {
        RootedShell s = new RootedShell(text, Arrays.asList("sh", "-c"));
        started.add(s);
        return s;
    }

    private RootedShell.Outcome runAll(String text, RootedShell.Source source, List<String> lines) {
        return sh(text).run(source, lines::add, () -> FAR, FAR);
    }

    private static long secondsSince(long beginNs) {
        return TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - beginNs);
    }

    private static boolean hasCat() {
        try {
            Process p = new ProcessBuilder("sh", "-c", "cat </dev/null").start();
            return p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** Writes the text in chunks. */
    private static RootedShell.Source text(String s) {
        final byte[] data = s.getBytes(StandardCharsets.UTF_8);
        return sink -> {
            for (int off = 0; off < data.length; off += 60_000) {
                sink.write(data, off, Math.min(60_000, data.length - off));
            }
        };
    }

    private static String repeat(String s, int times) {
        return String.join("", Collections.nCopies(times, s));
    }

    // ---- the ordinary run ----

    @Test
    public void linesInOrderAndExitCode() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("echo one; echo two; echo; echo three; exit 7", null, lines);
        assertEquals(Arrays.asList("one", "two", "", "three"), lines);
        assertEquals(Integer.valueOf(7), o.exit);
        assertFalse(o.stopped);
        assertFalse(o.cutOff);
        assertNull(o.fault);
        assertEquals("", o.errors);
        assertEquals(0, o.sent);
    }

    @Test
    public void utf8LinesAreDecoded() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("printf '\\303\\251\\n'", null, lines);
        assertEquals(Arrays.asList("é"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void lineEnds() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("printf 'a\\015\\nb\\015c\\n\\015\\nlast'", null, lines);
        // "\r\n" ends a line and the "\r" goes; a lone "\r" stays; a last line without a line end is delivered.
        assertEquals(Arrays.asList("a", "b\rc", "", "last"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void nullConsumerDropsTheLines() {
        RootedShell.Outcome o = sh("echo a").run(null, null, () -> FAR, FAR);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void sourceBytesComeBackThroughCat() {
        Assume.assumeTrue(hasCat());
        final byte[] data = "hello\nworld\n".getBytes(StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("cat", sink -> {
            sink.write(data, 0, 5);
            sink.write(data, 5, data.length - 5);
        }, lines);
        assertEquals(Arrays.asList("hello", "world"), lines);
        assertEquals(data.length, o.sent);
        assertEquals(Integer.valueOf(0), o.exit);
        assertNull(o.fault);
    }

    @Test
    public void largeWriteIsCountedByteForByte() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        String big = repeat("0123456789", 1500) + "\n";   // 15001 bytes, written as one call
        RootedShell.Outcome o = runAll("cat", text(big), lines);
        assertEquals(Arrays.asList(repeat("0123456789", 1500)), lines);
        assertEquals(15001, o.sent);
    }

    @Test
    public void singleByteWritesAreCounted() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("cat", sink -> {
            sink.write('a');
            sink.write('\n');
        }, lines);
        assertEquals(Arrays.asList("a"), lines);
        assertEquals(2, o.sent);
    }

    @Test
    public void nullSourceClosesInputAtOnce() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("read x; echo done", null, lines);
        assertEquals(Arrays.asList("done"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void sourceThatIgnoresTheSinkStillClosesInput() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("read x; echo eof", (OutputStream sink) -> { }, lines);
        assertEquals(Arrays.asList("eof"), lines);
        assertEquals(0, o.sent);
    }

    // ---- standard input closed by the command ----

    @Test
    public void commandClosingInputEarlyIsNoFault() {
        List<String> lines = new ArrayList<>();
        final AtomicLong tried = new AtomicLong();
        RootedShell.Outcome o = runAll("read x; echo answer", sink -> {
            byte[] chunk = lineChunk();
            for (int i = 0; i < 2000; i++) {   // 128 MB if it were all taken
                sink.write(chunk, 0, chunk.length);
                tried.incrementAndGet();
            }
        }, lines);
        assertNull(o.fault);
        assertFalse(o.cutOff);
        assertEquals(Arrays.asList("answer"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
        assertTrue(tried.get() < 2000);
    }

    @Test
    public void closedPipeWrappedByTheSourceIsStillNoFault() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("read x; echo answer", sink -> {
            byte[] chunk = lineChunk();
            try {
                for (int i = 0; i < 2000; i++) {
                    sink.write(chunk, 0, chunk.length);
                }
            } catch (IOException e) {
                throw new IllegalStateException("wrapped", e);
            }
        }, lines);
        assertNull(o.fault);
        assertFalse(o.cutOff);
        assertEquals(Arrays.asList("answer"), lines);
    }

    @Test
    public void closedPipeSwallowedAndThenAnotherFailureIsNoFault() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("read x; echo answer", sink -> {
            byte[] chunk = lineChunk();
            try {
                for (int i = 0; i < 2000; i++) {
                    sink.write(chunk, 0, chunk.length);
                }
            } catch (IOException e) {
                // swallowed
            }
            throw new IllegalStateException("own failure after the pipe closed");
        }, lines);
        assertNull(o.fault);
        assertFalse(o.cutOff);
        assertEquals(Arrays.asList("answer"), lines);
    }

    private static byte[] lineChunk() {
        byte[] chunk = new byte[64 * 1024];
        Arrays.fill(chunk, (byte) 'x');
        chunk[chunk.length - 1] = '\n';
        return chunk;
    }

    // ---- a source that fails ----

    @Test
    public void sourceThatThrowsIsAFaultAndTheProcessIsGone() {
        List<String> lines = new ArrayList<>();
        long begin = System.nanoTime();
        RootedShell.Outcome o = runAll("echo started; exec sleep 12", sink -> {
            sink.write('a');
            throw new IllegalStateException("boom");
        }, lines);
        assertEquals("IllegalStateException: boom", o.fault);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertTrue(lines.size() <= 1);   // the process may be gone before its first line is read
        assertTrue(secondsSince(begin) < 10);
    }

    @Test
    public void sourceThatThrowsAnErrorIsAFault() {
        RootedShell.Outcome o = runAll("exec sleep 12", sink -> {
            throw new AssertionError("bad");
        }, new ArrayList<>());
        assertEquals("AssertionError: bad", o.fault);
        assertTrue(o.cutOff);
        assertNull(o.exit);
    }

    @Test
    public void faultIsOneLineAndNamedEvenWhenTheClassIsAnonymous() {
        RootedShell.Outcome o = runAll("exec sleep 12", sink -> {
            throw new RuntimeException("first\nsecond\r\nthird") { };
        }, new ArrayList<>());
        assertNotNull(o.fault);
        assertTrue(o.fault, o.fault.startsWith("com.asoft.ios.RootedShellTest$"));
        assertTrue(o.fault, o.fault.endsWith(": first second third"));
        assertFalse(o.fault.contains("\n"));
        RootedShell.Outcome longOne = runAll("exec sleep 12", sink -> {
            throw new IllegalStateException(repeat("m", 2000));
        }, new ArrayList<>());
        assertEquals(500, longOne.fault.length());
    }

    @Test
    public void sourceBlockedInPourIsCutByTheQuietLimitAndRunReturns() {
        final CountDownLatch never = new CountDownLatch(1);
        final AtomicReference<Boolean> wasInterrupted = new AtomicReference<>(false);
        long begin = System.nanoTime();
        try {
            RootedShell.Outcome o = sh("exec sleep 12").run(sink -> {
                try {
                    never.await();
                } catch (InterruptedException e) {
                    wasInterrupted.set(true);
                    throw new IllegalStateException("interrupted", e);
                }
            }, l -> { }, () -> 1500, FAR);
            assertTrue(o.cutOff);
            assertNull(o.exit);
            assertNull(o.fault);    // what the source does after the run is over is nobody's fault
            assertEquals(Boolean.TRUE, wasInterrupted.get());
            // 1.5 s limit, up to 2 s + 1 s for a shell child that holds the pipes (Windows); without the interrupt, 5 s more.
            long took = System.nanoTime() - begin;
            assertTrue("took " + took, took < TimeUnit.MILLISECONDS.toNanos(7000));
        } finally {
            never.countDown();
        }
    }

    // ---- limits ----

    @Test
    public void silentCommandIsCutAtTheQuietLimit() {
        long begin = System.nanoTime();
        RootedShell.Outcome o = sh("exec sleep 12").run(null, l -> { }, () -> 1500, FAR);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertFalse(o.stopped);
        assertNull(o.fault);
        assertTrue(secondsSince(begin) < 10);
    }

    @Test
    public void talkingCommandIsCutAtTheWholeLimit() {
        long begin = System.nanoTime();
        AtomicLong count = new AtomicLong();
        RootedShell.Outcome o = sh("while true; do echo x; done").run(null, l -> count.incrementAndGet(), () -> FAR, 2000);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertTrue(count.get() > 0);
        assertTrue(secondsSince(begin) < 12);
    }

    @Test
    public void quietLimitRaisedDuringTheRunIsHonoured() {
        final AtomicLong limit = new AtomicLong(5000);
        List<String> lines = new ArrayList<>();
        // After "first" the command is silent for 7 s; at the first limit it would be cut.
        RootedShell.Outcome o = sh("echo first; sleep 7; echo second").run(null, l -> {
            lines.add(l);
            limit.set(120_000);
        }, limit::get, FAR);
        assertFalse(o.cutOff);
        assertEquals(Arrays.asList("first", "second"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void limitsOfZeroOrLessCutAtTheFirstLook() {
        assertTrue(sh("exec sleep 12").run(null, l -> { }, () -> 0, FAR).cutOff);
        assertTrue(sh("exec sleep 12").run(null, l -> { }, () -> -5, FAR).cutOff);
        assertTrue(sh("exec sleep 12").run(null, l -> { }, () -> FAR, 0).cutOff);
        assertTrue(sh("exec sleep 12").run(null, l -> { }, () -> FAR, -1).cutOff);
    }

    @Test
    public void hugeLimitsNeverCutAndNeverOverflow() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = sh("echo ok").run(null, lines::add, () -> Long.MAX_VALUE, Long.MAX_VALUE);
        assertFalse(o.cutOff);
        assertEquals(Integer.valueOf(0), o.exit);
        assertEquals(Arrays.asList("ok"), lines);
    }

    @Test
    public void nullSupplierMeansNoQuietLimit() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = sh("sleep 2; echo ok").run(null, lines::add, null, FAR);
        assertFalse(o.cutOff);
        assertEquals(Arrays.asList("ok"), lines);
    }

    @Test
    public void slowWritesToStandardInputCountAsActivity() {
        Assume.assumeTrue(hasCat());
        RootedShell.Outcome o = sh("cat").run(sink -> {
            try {
                for (int i = 0; i < 5; i++) {
                    sink.write('a');
                    Thread.sleep(600);
                }
                sink.write('\n');
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, l -> { }, () -> 3000, FAR);
        assertFalse(o.cutOff);
        assertEquals(Integer.valueOf(0), o.exit);
        assertEquals(6, o.sent);
    }

    @Test
    public void sentCountsWhatWentThroughBeforeACutOff() {
        long begin = System.nanoTime();
        final AtomicLong offered = new AtomicLong();
        RootedShell.Outcome o = sh("exec sleep 12").run(sink -> {
            byte[] chunk = new byte[4096];
            while (true) {
                sink.write(chunk, 0, chunk.length);
                offered.addAndGet(chunk.length);
            }
        }, l -> { }, () -> 1500, FAR);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertTrue(o.sent > 0);
        assertTrue(o.sent <= offered.get() + 4096);
        assertTrue(secondsSince(begin) < 15);
    }

    // ---- something else holds the pipes ----

    @Test
    public void childHoldingThePipeAfterACutOffDoesNotHoldRun() {
        List<String> lines = new ArrayList<>();
        long begin = System.nanoTime();
        RootedShell.Outcome o = sh("sleep 14 & echo hi; sleep 14").run(null, lines::add, () -> 1500, FAR);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertEquals(Arrays.asList("hi"), lines);
        // 1.5 s limit + 0.25 s look + 2 s + 1 s for standard error: about 5 s; the holder lives 14 s.
        long took = secondsSince(begin);
        assertTrue("took " + took, took < 9);
    }

    @Test
    public void childHoldingThePipeAfterTheProcessEndedIsLeftAfterTwoSeconds() {
        List<String> lines = new ArrayList<>();
        long begin = System.nanoTime();
        RootedShell.Outcome o = runAll("sleep 14 & echo hi", null, lines);
        assertEquals(Arrays.asList("hi"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
        assertFalse(o.cutOff);
        long took = secondsSince(begin);
        assertTrue("took " + took, took < 9);   // 2 s + 1 s expected; or at once when the runtime closes the pipe
    }

    @Test
    public void outputClosedWhileTheProcessLivesOnIsCutAfterTenSeconds() {
        long begin = System.nanoTime();
        RootedShell.Outcome o = runAll("exec >&-; exec sleep 14", null, new ArrayList<>());
        assertTrue(o.cutOff);
        assertNull(o.exit);
        long took = secondsSince(begin);
        assertTrue("took " + took, took >= 9 && took < 13);
    }

    // ---- unbounded output ----

    @Test
    public void veryLongLineIsCutAndTheNextOneIsNormal() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("cat", text(repeat("a", 3_000_000) + "\nnormal\n"), lines);
        assertEquals(2, lines.size());
        assertEquals(16384, lines.get(0).length());
        assertEquals("normal", lines.get(1));
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void lineWithCarriageReturnAtTheLimitKeepsItsContent() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        runAll("cat", text(repeat("b", 16383) + "\r\n" + repeat("c", 16384) + "\r\n"), lines);
        assertEquals(repeat("b", 16383), lines.get(0));
        assertEquals(repeat("c", 16384), lines.get(1));
    }

    @Test
    public void floodOnStandardErrorNeverBlocksTheCommand() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = runAll("cat >&2; echo done", text(repeat("a", 3_000_000)), lines);
        assertEquals(Arrays.asList("done"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
        assertEquals(repeat("a", 500), o.errors);
    }

    // ---- standard error ----

    @Test
    public void standardErrorIsKept() {
        RootedShell.Outcome o = runAll("echo oops >&2; echo fine", null, new ArrayList<>());
        assertEquals("oops", o.errors);
        assertEquals(Integer.valueOf(0), o.exit);
    }

    @Test
    public void longErrorLineIsCutToFiveHundredAndAnUnfinishedLastLineIsKept() {
        Assume.assumeTrue(hasCat());
        String line = repeat("a", 700);
        RootedShell.Outcome o = runAll("cat >&2", text(line + "\n" + line + "\n" + line + "\nabc"), new ArrayList<>());
        assertEquals(500 + 1 + 500 + 1 + 500 + 1 + 3, o.errors.length());
        assertTrue(o.errors.endsWith("\nabc"));
    }

    @Test
    public void oldestFourThousandNinetySixAreDroppedPastEightThousandOneHundredNinetyTwo() {
        Assume.assumeTrue(hasCat());
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            text.append(repeat(String.format("%02d", i), 49)).append("x\n");     // 99 characters and a line end
        }
        RootedShell.Outcome o = runAll("cat >&2", text(text.toString()), new ArrayList<>());
        // The text passed 8192 when line 81 ended (8200); 4096 went; 5904 are left and the last line end is removed.
        assertEquals(5903, o.errors.length());
        assertTrue(o.errors, o.errors.startsWith("40x\n" + "4141"));
        assertTrue(o.errors.endsWith(repeat("99", 49) + "x"));
    }

    // ---- stop, interrupt, start ----

    @Test
    public void stopFromAnotherThread() throws Exception {
        final RootedShell shell = sh("echo ready; exec sleep 12");
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicReference<RootedShell.Outcome> result = new AtomicReference<>();
        Thread runner = new Thread(() -> result.set(shell.run(null, l -> ready.countDown(), () -> FAR, FAR)));
        runner.start();
        assertTrue(ready.await(60, TimeUnit.SECONDS));
        long stopAt = System.nanoTime();
        shell.stop();
        runner.join(30_000);
        assertFalse(runner.isAlive());
        assertTrue(secondsSince(stopAt) < 5);
        RootedShell.Outcome o = result.get();
        assertTrue(o.stopped);
        assertNull(o.exit);
        assertNull(o.fault);
        shell.stop();       // twice, and after the run: nothing more happens
        shell.stop();
    }

    @Test
    public void stopBeforeRunStartsNothing() {
        RootedShell shell = sh("echo never");
        shell.stop();
        shell.stop();
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = shell.run(sink -> sink.write(1), lines::add, () -> FAR, FAR);
        assertTrue(o.stopped);
        assertNull(o.exit);
        assertEquals("", o.errors);
        assertEquals(0, o.sent);
        assertTrue(lines.isEmpty());
        assertFalse(o.cutOff);
        assertNull(o.fault);
    }

    @Test
    public void aSecondRunIsAProgrammingError() {
        RootedShell shell = sh("echo x");
        shell.run(null, l -> { }, () -> FAR, FAR);
        try {
            shell.run(null, l -> { }, () -> FAR, FAR);
            fail("a second run must be refused");
        } catch (IllegalStateException expected) {
            // as it should be
        }
    }

    @Test
    public void interruptEndsTheRunAndKeepsTheFlag() throws Exception {
        final AtomicReference<RootedShell.Outcome> result = new AtomicReference<>();
        final AtomicReference<Boolean> flag = new AtomicReference<>();
        final CountDownLatch ready = new CountDownLatch(1);
        final RootedShell shell = sh("echo ready; exec sleep 12");
        Thread runner = new Thread(() -> {
            result.set(shell.run(null, l -> ready.countDown(), () -> FAR, FAR));
            flag.set(Thread.currentThread().isInterrupted());
        });
        runner.start();
        assertTrue(ready.await(60, TimeUnit.SECONDS));
        long interruptAt = System.nanoTime();
        runner.interrupt();
        runner.join(30_000);
        assertFalse(runner.isAlive());
        assertTrue(secondsSince(interruptAt) < 5);
        assertTrue(result.get().cutOff);
        assertNull(result.get().exit);
        assertEquals(Boolean.TRUE, flag.get());
    }

    @Test
    public void programThatDoesNotExistIsAFault() {
        RootedShell shell = new RootedShell("x", Arrays.asList("/no/such/program-for-rooted-shell-test", "-c"));
        RootedShell.Outcome o = shell.run(null, l -> { }, () -> FAR, FAR);
        String fixed = "could not start su: ";
        assertTrue(o.fault, o.fault != null && o.fault.startsWith(fixed));
        assertTrue(o.fault, o.fault.length() > fixed.length());
        assertFalse(o.fault.contains("\n"));
        assertNull(o.exit);
        assertEquals("", o.errors);
        assertEquals(0, o.sent);
        assertFalse(o.stopped);
        assertFalse(o.cutOff);
    }

    @Test
    public void nullPrefixIsAcceptedAtConstruction() {
        assertNotNull(new RootedShell("x", null));
    }

    // ---- a consumer that throws ----

    @Test
    public void consumerThrowingARuntimeExceptionIsAFault() {
        long begin = System.nanoTime();
        RootedShell.Outcome o = sh("echo a; exec sleep 12").run(null, l -> {
            throw new IllegalStateException("consumer");
        }, () -> FAR, FAR);
        assertEquals("IllegalStateException: consumer", o.fault);
        assertTrue(o.cutOff);
        assertNull(o.exit);
        assertTrue(secondsSince(begin) < 10);
    }

    @Test
    public void consumerThrowingAnErrorIsThrownAgainAfterTheCleanup() {
        long begin = System.nanoTime();
        try {
            sh("echo a; exec sleep 12").run(null, l -> {
                throw new AssertionError("consumer error");
            }, () -> FAR, FAR);
            fail("the error must come out of run");
        } catch (AssertionError e) {
            assertEquals("consumer error", e.getMessage());
        }
        // run came back long before the sleep ended: the process was ended first.
        assertTrue(secondsSince(begin) < 10);
    }

    @Test
    public void supplierThatThrowsIsAFault() {
        RootedShell.Outcome o = sh("exec sleep 12").run(null, l -> { }, () -> {
            throw new IllegalStateException("supplier");
        }, FAR);
        assertEquals("IllegalStateException: supplier", o.fault);
        assertTrue(o.cutOff);
    }

    // ---- from the second review ----

    @Test
    public void slowConsumerLosesNoLineOfACommandThatEndedAtOnce() {
        final List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = sh("i=0; while [ $i -lt 300 ]; do echo $i; i=$((i+1)); done").run(null, l -> {
            lines.add(l);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, () -> FAR, FAR);
        assertEquals(300, lines.size());
        for (int i = 0; i < 300; i++) {
            assertEquals(String.valueOf(i), lines.get(i));
        }
        assertEquals(Integer.valueOf(0), o.exit);
        assertFalse(o.cutOff);
        assertNull(o.fault);
    }

    @Test
    public void unfinishedLastLineIsDeliveredWhileSomethingHoldsThePipe() {
        List<String> lines = new ArrayList<>();
        long begin = System.nanoTime();
        RootedShell.Outcome o = runAll("sleep 14 & printf abc", null, lines);
        assertEquals(Arrays.asList("abc"), lines);
        assertEquals(Integer.valueOf(0), o.exit);
        assertFalse(o.cutOff);
        assertTrue(secondsSince(begin) < 9);
        List<String> two = new ArrayList<>();
        RootedShell.Outcome o2 = runAll("sleep 14 & printf 'x\\ny'", null, two);
        assertEquals(Arrays.asList("x", "y"), two);
        assertEquals(Integer.valueOf(0), o2.exit);
    }

    @Test
    public void sourceThatThrowsWhenInterruptedAfterTheCommandEndedChangesNothing() {
        RootedShell.Outcome o = runAll("echo hi", sink -> {
            try {
                Thread.sleep(8000);
            } catch (InterruptedException e) {
                throw new IOException("interrupted", e);
            }
        }, new ArrayList<>());
        assertEquals(Integer.valueOf(0), o.exit);
        assertFalse(o.cutOff);
        assertNull(o.fault);
    }

    @Test
    public void sourceThatIgnoresInterruptsIsLeftBehindAfterTheEndWaits() {
        final CountDownLatch release = new CountDownLatch(1);
        long begin = System.nanoTime();
        try {
            RootedShell.Outcome o = runAll("echo hi", sink -> {
                while (true) {
                    try {
                        if (release.await(1, TimeUnit.SECONDS)) {
                            return;
                        }
                    } catch (InterruptedException e) {
                        // ignored on purpose
                    }
                }
            }, new ArrayList<>());
            assertEquals(Integer.valueOf(0), o.exit);
            assertFalse(o.cutOff);
            long took = secondsSince(begin);
            assertTrue("took " + took, took >= 4 && took < 9);   // rule 7's 5 s wait
        } finally {
            release.countDown();
        }
    }

    @Test
    public void stopWhileSomethingHoldsThePipeReturnsAfterAboutThreeSeconds() throws Exception {
        final RootedShell shell = sh("sleep 14 & echo ready; exec sleep 14");
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicReference<RootedShell.Outcome> result = new AtomicReference<>();
        Thread runner = new Thread(() -> result.set(shell.run(null, l -> ready.countDown(), () -> FAR, FAR)));
        runner.start();
        assertTrue(ready.await(60, TimeUnit.SECONDS));
        long stopAt = System.nanoTime();
        shell.stop();
        runner.join(30_000);
        assertFalse(runner.isAlive());
        assertTrue(secondsSince(stopAt) < 8);
        assertTrue(result.get().stopped);
        assertNull(result.get().exit);
        assertFalse(result.get().cutOff);
    }

    @Test
    public void slowConsumerGetsNoLineAfterStop() throws Exception {
        final RootedShell shell = sh("echo a; echo b; echo c; exec sleep 14");
        final CountDownLatch inFirst = new CountDownLatch(1);
        final List<String> seen = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<RootedShell.Outcome> result = new AtomicReference<>();
        Thread runner = new Thread(() -> result.set(shell.run(null, l -> {
            seen.add(l);
            inFirst.countDown();
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, () -> FAR, FAR)));
        runner.start();
        assertTrue(inFirst.await(60, TimeUnit.SECONDS));
        shell.stop();
        runner.join(30_000);
        assertFalse(runner.isAlive());
        assertEquals(Arrays.asList("a"), seen);
        assertTrue(result.get().stopped);
    }

    @Test
    public void interruptAfterTheProcessEndedKeepsTheOutcome() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch gotLine = new CountDownLatch(1);
        final AtomicReference<RootedShell.Outcome> result = new AtomicReference<>();
        final AtomicReference<Boolean> flag = new AtomicReference<>();
        final RootedShell shell = sh("echo hi");
        Thread runner = new Thread(() -> {
            result.set(shell.run(sink -> {
                while (true) {
                    try {
                        if (release.await(1, TimeUnit.SECONDS)) {
                            return;
                        }
                    } catch (InterruptedException e) {
                        // ignored on purpose
                    }
                }
            }, l -> gotLine.countDown(), () -> FAR, FAR));
            flag.set(Thread.currentThread().isInterrupted());
        });
        try {
            runner.start();
            assertTrue(gotLine.await(60, TimeUnit.SECONDS));
            Thread.sleep(1500);     // the command has certainly ended; run now waits for the stubborn source
            long at = System.nanoTime();
            runner.interrupt();
            runner.join(30_000);
            assertFalse(runner.isAlive());
            assertTrue(secondsSince(at) < 4);
            assertEquals(Integer.valueOf(0), result.get().exit);
            assertFalse(result.get().cutOff);
            assertEquals(Boolean.TRUE, flag.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    public void steadyOutputWithoutLineEndsIsNotSilence() {
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome o = sh("i=0; while [ $i -lt 8 ]; do printf aaaa; sleep 0.5; i=$((i+1)); done; echo done")
                .run(null, lines::add, () -> 2000, FAR);
        assertFalse(o.cutOff);
        assertEquals(Integer.valueOf(0), o.exit);
        assertEquals(Arrays.asList(repeat("aaaa", 8) + "done"), lines);
    }

    @Test
    public void cutAtSixteenThousandThreeHundredEightyFourLeavesNoHalfSurrogatePair() {
        Assume.assumeTrue(hasCat());
        List<String> lines = new ArrayList<>();
        runAll("cat", text(repeat("a", 16383) + "\uD83D\uDE00" + "b\n"), lines);
        assertEquals(1, lines.size());
        assertEquals(repeat("a", 16383), lines.get(0));
    }
}

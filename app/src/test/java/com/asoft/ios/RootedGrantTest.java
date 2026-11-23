package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.Assume;
import org.junit.Test;

public class RootedGrantTest {
    private static final String MAGISK =
            "uid=0(root) gid=0(root) groups=0(root),1004(input) context=u:r:magisk:s0";
    private static final String KSU = "uid=0(root) gid=0(root) groups=0(root) context=u:r:su:s0\n";
    private static final String SHELL_USER = "uid=2000(shell) gid=2000(shell) groups=2000(shell) context=u:r:shell:s0";

    private static boolean hasSh() {
        try {
            Process p = new ProcessBuilder("sh", "-c", "echo ok").redirectErrorStream(true).start();
            p.getOutputStream().close();
            java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int n;
            while ((n = p.getInputStream().read(buffer)) != -1) {
                all.write(buffer, 0, n);
            }
            return p.waitFor(30, TimeUnit.SECONDS) && new String(all.toByteArray(), StandardCharsets.UTF_8).trim().equals("ok");
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static RootedGrant.Reading askSh(String text, long waitMs) {
        Assume.assumeTrue("no POSIX sh", hasSh());
        return RootedGrant.ask(new String[] {"sh", "-c", text}, waitMs);
    }

    @Test
    public void kernelSu() {
        RootedGrant.Reading r = RootedGrant.read(KSU, 0);
        assertEquals(RootedGrant.Answer.ALLOWED, r.answer);
        assertEquals(0, r.uid);
        assertEquals("u:r:su:s0", r.seContext);
        assertTrue(r.isRoot());
        assertEquals("Root is allowed (u:r:su:s0).", r.line());
        assertEquals(KSU.trim(), r.said);
    }

    @Test
    public void magisk() {
        RootedGrant.Reading r = RootedGrant.read(MAGISK, 0);
        assertTrue(r.isRoot());
        assertEquals("u:r:magisk:s0", r.seContext);
    }

    @Test
    public void plainShellUserIsRefused() {
        RootedGrant.Reading r = RootedGrant.read(SHELL_USER, 0);
        assertEquals(RootedGrant.Answer.REFUSED, r.answer);
        assertEquals(2000, r.uid);
        assertFalse(r.isRoot());
    }

    @Test
    public void noUidIsRefused() {
        RootedGrant.Reading r = RootedGrant.read("su: permission denied", 1);
        assertEquals(RootedGrant.Answer.REFUSED, r.answer);
        assertEquals(-1, r.uid);
        assertEquals("", r.seContext);
        assertEquals("su: permission denied", r.said);
    }

    @Test
    public void uidZeroWithExitOneIsRefused() {
        assertEquals(RootedGrant.Answer.REFUSED, RootedGrant.read(KSU, 1).answer);
    }

    @Test
    public void hugeUidIsNone() {
        RootedGrant.Reading r = RootedGrant.read("uid=99999999999999999999(x)", 0);
        assertEquals(-1, r.uid);
        assertEquals(RootedGrant.Answer.REFUSED, r.answer);
        assertEquals(-1, RootedGrant.read("uid=2147483648(x)", 0).uid);
        assertEquals(2147483647, RootedGrant.read("uid=2147483647(x)", 0).uid);
    }

    @Test
    public void contextAbsent() {
        RootedGrant.Reading r = RootedGrant.read("uid=0(root) gid=0(root)", 0);
        assertTrue(r.isRoot());
        assertEquals("", r.seContext);
        assertEquals("Root is allowed.", r.line());
    }

    @Test
    public void euidDoesNotCountAsUid() {
        RootedGrant.Reading r = RootedGrant.read("euid=0(root) groups=0", 0);
        assertEquals(-1, r.uid);
        assertEquals(RootedGrant.Answer.REFUSED, r.answer);
        RootedGrant.Reading later = RootedGrant.read("euid=0 uid=2000(shell)", 0);
        assertEquals(2000, later.uid);
    }

    @Test
    public void uidWithoutDigitsIsNone() {
        assertEquals(-1, RootedGrant.read("uid=(root)", 0).uid);
    }

    @Test
    public void nullOutputAndNonWordContext() {
        RootedGrant.Reading r = RootedGrant.read(null, 0);
        assertEquals(-1, r.uid);
        assertEquals("", r.said);
        assertEquals("", RootedGrant.read("xcontext=u:r:a:s0", 0).seContext);
        assertEquals("", RootedGrant.read("context= u:r:a:s0", 0).seContext);
    }

    @Test
    public void saidIsTrimmedAndCutAtFiveHundred() {
        StringBuilder big = new StringBuilder("  uid=0(root) ");
        for (int i = 0; i < 100; i++) {
            big.append("0123456789");
        }
        big.append("  \n");
        RootedGrant.Reading r = RootedGrant.read(big.toString(), 0);
        assertEquals(500, r.said.length());
        assertTrue(r.said.startsWith("uid=0(root) 0123"));
        assertEquals("abc", RootedGrant.read("\n abc \n", 0).said);
    }

    @Test
    public void everyLine() {
        assertEquals("Root is allowed.", new RootedGrant.Reading(RootedGrant.Answer.ALLOWED, 0, "", "").line());
        assertEquals("Root is allowed (u:r:su:s0).",
                new RootedGrant.Reading(RootedGrant.Answer.ALLOWED, 0, "u:r:su:s0", "").line());
        assertEquals("Root was not allowed. Tap Allow root and accept the root manager's question.",
                new RootedGrant.Reading(RootedGrant.Answer.REFUSED, 5, "", "x").line());
        assertEquals("This phone has no su that this app can run.",
                new RootedGrant.Reading(RootedGrant.Answer.NO_SU, -1, "", "").line());
        assertEquals("The root manager did not answer in 30 s.",
                new RootedGrant.Reading(RootedGrant.Answer.NO_ANSWER, -1, "", "").line());
        assertEquals("Asking for root failed: it broke",
                new RootedGrant.Reading(RootedGrant.Answer.FAULT, -1, "", "it broke").line());
        assertEquals(30_000, RootedGrant.WAIT_MS);
    }

    @Test
    public void constructorStoresFieldsAndTurnsNullsToEmpty() {
        RootedGrant.Reading r = new RootedGrant.Reading(RootedGrant.Answer.ALLOWED, 0, "", "");
        assertTrue(r.isRoot());
        assertEquals("Root is allowed.", r.line());
        RootedGrant.Reading n = new RootedGrant.Reading(RootedGrant.Answer.FAULT, 3, null, null);
        assertEquals("", n.seContext);
        assertEquals("", n.said);
        assertEquals(3, n.uid);
        assertEquals("Asking for root failed: ", n.line());
    }

    @Test
    public void askAllowed() {
        RootedGrant.Reading r = askSh("echo 'uid=0(root) gid=0(root) context=u:r:su:s0'", 60_000);
        assertEquals(RootedGrant.Answer.ALLOWED, r.answer);
        assertEquals("u:r:su:s0", r.seContext);
    }

    @Test
    public void askRefusedAndStandardErrorIsJoined() {
        RootedGrant.Reading r = askSh("echo 'uid=2000(shell)' >&2; exit 1", 60_000);
        assertEquals(RootedGrant.Answer.REFUSED, r.answer);
        assertEquals(2000, r.uid);
    }

    @Test
    public void askWithClosedInputDoesNotHang() {
        RootedGrant.Reading r = askSh("read x; echo 'uid=0(root)'", 60_000);
        assertEquals(RootedGrant.Answer.ALLOWED, r.answer);
    }

    @Test
    public void askNoSu() {
        RootedGrant.Reading r = RootedGrant.ask(new String[] {"/no/such/program-for-rooted-grant-test"}, 60_000);
        assertEquals(RootedGrant.Answer.NO_SU, r.answer);
        assertFalse(r.said.isEmpty());
    }

    @Test
    public void askNoAnswer() {
        RootedGrant.Reading r = askSh("exec sleep 12", 1_000);
        assertEquals(RootedGrant.Answer.NO_ANSWER, r.answer);
        assertEquals("the root manager gave no answer in 1 s", r.said);
    }

    @Test
    public void askFaultOnAnEmptyCommand() {
        RootedGrant.Reading r = RootedGrant.ask(new String[0], 1_000);
        assertEquals(RootedGrant.Answer.FAULT, r.answer);
        assertFalse(r.said.isEmpty());
        assertTrue(r.line().startsWith("Asking for root failed: "));
    }

    @Test
    public void askInterruptedIsAFaultAndKeepsTheFlag() {
        Assume.assumeTrue("no POSIX sh", hasSh());
        Thread.currentThread().interrupt();
        RootedGrant.Reading r;
        try {
            r = RootedGrant.ask(new String[] {"sh", "-c", "exec sleep 12"}, 60_000);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertEquals(RootedGrant.Answer.FAULT, r.answer);
        assertFalse(r.said.isEmpty());
    }

    @Test
    public void saidIsOneLineAndCutForEveryAnswer() {
        String many = "first line\nsecond line\r\nthird " + String.join("", java.util.Collections.nCopies(600, "z"));
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            RootedGrant.Reading r = new RootedGrant.Reading(a, -1, "", many);
            assertFalse(r.said.contains("\n"));
            assertFalse(r.said.contains("\r"));
            assertEquals(500, r.said.length());
            assertTrue(r.said.startsWith("first line second line third zz"));
        }
        assertEquals("a b", RootedGrant.read("a\nb", 1).said);
    }

    @Test
    public void nullAnswerIsAFault() {
        RootedGrant.Reading r = new RootedGrant.Reading(null, 0, "", "x");
        assertEquals(RootedGrant.Answer.FAULT, r.answer);
        assertEquals("Asking for root failed: x", r.line());
        assertFalse(r.isRoot());
    }

    @Test
    public void childHoldingThePipeDoesNotHoldAsk() {
        long begin = System.nanoTime();
        RootedGrant.Reading r = askSh("sleep 12 & echo 'uid=0(root)'", 5_000);
        assertEquals(RootedGrant.Answer.ALLOWED, r.answer);
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - begin) < 9);
    }
}

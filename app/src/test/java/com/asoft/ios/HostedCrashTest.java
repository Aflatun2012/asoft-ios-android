package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class HostedCrashTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** Wait statuses as Render.endStatus gives them. */
    private static int exit(int code) {
        return code << 8;
    }

    private static int signal(int sig) {
        return sig;
    }

    private static HostedCrash.End end(int raw) {
        HostedCrash.End e = new HostedCrash.End();
        e.rawStatus = raw;
        e.how = HostedRun.exitText(raw);
        e.startedMs = 1_800_000_000_000L;
        e.endedMs = e.startedMs + 754_000;
        e.firstFrameS = 68;
        e.ramMiB = 4096;
        e.screen = "Full";
        e.limitAtStart = "LIFTED";
        e.limitAtEnd = "LIFTED";
        e.lowestAvailKb = 1_400_000;
        return e;
    }

    private static HostedCrash.Phone phone() {
        HostedCrash.Phone p = new HostedCrash.Phone();
        p.app = "0.1.8 (9)";
        p.engine = "libxnuhost.so sha1 0123456789abcdef0123456789abcdef01234567, 12582912 bytes";
        p.phone = "samsung SM-S938B, SoC SM8750, Android 16 (SDK 36), counter: 19200000 Hz";
        p.phantom = "false (the limit is off)";
        p.memory = "3.1 GB of 11.7 GB available";
        p.thermal = "1 (light)";
        return p;
    }

    /** The end of xnuhost's log as the phone writes it: the engine's lines, the guest's console, a panic, the stop and the exit. */
    private static final List<String> PANIC_LOG = Arrays.asList(
            "[221687.565] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads",
            "[221690.184] xnuhost I gpu: drm2kgsl on /dev/kgsl-3d0: chip 0x44050000 (gpu id 6850)",
            "[222100.001] xnuhost E drm2kgsl: virgl_fence_set_fd: failed err=-16",
            "[222658.359] guest     oneios-gpu-kinds: WidgetRenderer_ own task 159 (87 MiB)",
            "[222660.058] xnuhost I baseband: qmux1 < WDS c5 ind txn=0x01ef msg=0x00a5 len=96",
            "[222661.100] guest     panic(cpu 1 caller 0xfffffff0081d2c4c): \"zalloc: zone map exhausted\" @zalloc.c:4512",
            "[222661.300] xnuhost I stopping: the guest halted on cpu1 (reason 2, code 0)",
            "[222661.900] xnuhost I exit 4");

    @Test
    public void onlyAnEndNobodyAskedForIsRecorded() {
        HostedCrash.End e = end(exit(4));
        assertTrue(HostedCrash.recorded(e));
        e.asked = true;      // Stop, the notification's button, the room watch
        assertFalse(HostedCrash.recorded(e));
        e = end(signal(9));
        assertTrue(HostedCrash.recorded(e));
    }

    @Test
    public void aCrashIsAnythingButIosShuttingItselfDown() {
        assertFalse(HostedCrash.crash(end(exit(0))));
        assertTrue(HostedCrash.crash(end(exit(4))));       // kernel panic
        assertTrue(HostedCrash.crash(end(exit(5))));       // xnuhost faulted
        assertTrue(HostedCrash.crash(end(exit(3))));       // a restart it could not give
        assertTrue(HostedCrash.crash(end(signal(9))));     // Android's child process limit, or memory
        assertTrue(HostedCrash.crash(end(signal(11))));
        assertTrue(HostedCrash.crash(end(-1)));            // not seen
    }

    @Test
    public void notableLinesAreTheEngineErrorsAPanicAndAKernelFault() {
        assertTrue(HostedCrash.notable("[222100.001] xnuhost E drm2kgsl: virgl_fence_set_fd: failed err=-16"));
        assertTrue(HostedCrash.notable("[222661.100] guest     panic(cpu 1 caller 0xfffffff0081d2c4c): \"x\""));
        assertTrue(HostedCrash.notable("[1.0] xnuhost I stopping: kernel fault (reason 2, code 0)"));
        assertFalse(HostedCrash.notable("[222660.058] xnuhost I baseband: qmux1 < WDS c5 ind txn=0x01ef"));
        // the boot arguments and the guest's own "gPanicBase" line say panic but are none
        assertFalse(HostedCrash.notable("[1.0] xnuhost I placed: boot-args \"debug=0x14e -no_slto_panic ml-timeout-lock-panic-scale=40\""));
        assertFalse(HostedCrash.notable("[1.0] guest     debug_log_init: Error!! gPanicBase is still not initialized"));
    }

    @Test
    public void thePanicLineAndTheStopLine() {
        assertEquals("panic(cpu 1 caller 0xfffffff0081d2c4c): \"zalloc: zone map exhausted\" @zalloc.c:4512",
                HostedCrash.fatalLine(PANIC_LOG));
        assertEquals("the guest halted on cpu1 (reason 2, code 0)", HostedCrash.stopLine(PANIC_LOG));
        // a line evidence() kept several times carries its count, which is not part of it
        List<String> kept = Arrays.asList("[1.0] guest     panic(cpu 0 caller 0x1): \"a\" (×3)");
        assertEquals("panic(cpu 0 caller 0x1): \"a\"", HostedCrash.fatalLine(kept));
        // killed: no words of its own
        List<String> killed = Arrays.asList("[1.0] xnuhost I baseband: qmux1 < NAS c2 ind", "[2.0] guest     launchd: x");
        assertNull(HostedCrash.fatalLine(killed));
        assertNull(HostedCrash.stopLine(killed));
    }

    @Test
    public void theCauseSaysHowItEndedAndWhy() {
        HostedCrash.End e = end(exit(4));
        assertEquals("the iOS 27 kernel panicked (exit 4): panic(cpu 1 caller 0xfffffff0081d2c4c): \"zalloc: zone map exhausted\""
                + " @zalloc.c:4512", HostedCrash.cause(e, HostedCrash.fatalLine(PANIC_LOG), HostedCrash.stopLine(PANIC_LOG)));
        // no panic line: xnuhost's own stop line says why
        assertEquals("the iOS 27 kernel panicked (exit 4): xnuhost said: kernel fault (reason 2, code 0)",
                HostedCrash.cause(e, null, "kernel fault (reason 2, code 0)"));
        // a stop line that only names a signal says nothing new
        HostedCrash.End term = end(exit(0));
        assertEquals("iOS 27 shut down", HostedCrash.cause(term, null, "signal 15 (reason 1, code 0)"));
        // a SIGKILL: the service's words (the child process limit) stay whole
        HostedCrash.End kill = end(signal(9));
        kill.how = HostedRun.exitText(signal(9), HostedPhantom.killText(36, HostedPhantom.State.IN_FORCE, 2_000_000));
        String c = HostedCrash.cause(kill, null, null);
        assertTrue(c, c.startsWith("xnuhost was ended by signal 9 (KILL); Android cut the child processes"));
        // nothing said: the exit status
        HostedCrash.End bare = end(exit(5));
        bare.how = "";
        assertEquals("xnuhost itself faulted (exit 5)", HostedCrash.cause(bare, null, null));
        // the system ended the service and it ended xnuhost
        HostedCrash.End gone = end(exit(0));
        gone.serviceGone = true;
        assertEquals("Android ended the app's iOS 27 service while it ran, and the app ended xnuhost with it (iOS 27 shut down)",
                HostedCrash.cause(gone, null, "signal 15 (reason 1, code 0)"));
        // never longer than a record's cause line
        String longPanic = "panic(cpu 0 caller 0x1): " + new String(new char[2000]).replace('\0', 'x');
        assertEquals(600, HostedCrash.cause(e, longPanic, null).length());
    }

    @Test
    public void theHeaderHasTheGuestRecordsFactsThenIos27sOwn() {
        HostedCrash.End e = end(exit(4));
        e.limitAtEnd = "IN_FORCE";
        String cause = HostedCrash.cause(e, HostedCrash.fatalLine(PANIC_LOG), null);
        LinkedHashMap<String, String> h = HostedCrash.header(HostedService.OS, e, cause, HostedCrash.fatalLine(PANIC_LOG), phone());
        assertEquals(Arrays.asList("os", "guest", "start", "uptime", "status", "crash", "cause", "fatal", "app", "engine", "phone",
                "settings_enable_monitor_phantom_procs", "memory", "thermal", "hardware", "limit", "first_picture", "lowest_memavailable"),
                new ArrayList<>(h.keySet()));
        assertEquals("127", h.get("os"));
        assertEquals("iOS 27", h.get("guest"));
        assertEquals("a boot in the hosted mode (xnuhost)", h.get("start"));
        assertEquals("12 min 34 s", h.get("uptime"));
        assertEquals("exit code 4", h.get("status"));
        assertEquals("yes", h.get("crash"));
        assertEquals(cause, h.get("cause"));
        assertTrue(h.get("fatal").startsWith("panic(cpu 1 caller"));
        assertEquals("0.1.8 (9)", h.get("app"));
        assertTrue(h.get("engine").startsWith("libxnuhost.so sha1 "));
        assertEquals("false (the limit is off)", h.get("settings_enable_monitor_phantom_procs"));
        assertEquals("4096 MiB guest RAM, screen Full", h.get("hardware"));
        assertEquals("lifted through adb when iOS 27 started; on when it ended", h.get("limit"));
        assertEquals("1 min 8 s after xnuhost started", h.get("first_picture"));
        assertEquals("1367 MB", h.get("lowest_memavailable"));

        HostedCrash.End off = end(exit(0));
        off.firstFrameS = -1;
        off.lowestAvailKb = -1;
        off.ramMiB = 0;
        off.screen = "";
        LinkedHashMap<String, String> o = HostedCrash.header(HostedService.OS, off, "iOS 27 shut down", null, phone());
        assertEquals("no", o.get("crash"));
        assertEquals("", o.get("fatal"));
        assertEquals("exit code 0", o.get("status"));
        assertEquals("lifted through adb when iOS 27 started", o.get("limit"));
        assertEquals("none (iOS drew no picture)", o.get("first_picture"));
        assertEquals("no sample", o.get("lowest_memavailable"));
        assertEquals("guest RAM unknown", o.get("hardware"));
        assertEquals("unknown", HostedCrash.header(HostedService.OS, end(-1), "x", null, phone()).get("status"));
    }

    @Test
    public void theLogKeepsItsTailAndTheErrorsFromBeforeIt() throws IOException {
        StringBuilder log = new StringBuilder();
        log.append("[1.0] xnuhost I host: page 4096, user VA 39 bits\n");
        for (int i = 0; i < 50; i++) {
            log.append("[2.0] xnuhost E drm2kgsl: virgl_fence_set_fd: failed err=-16\n");
        }
        log.append("[3.0] xnuhost E drm2kgsl: kgsl_note_reset:1455: queue 7: the GPU was reset with this context guilty\n");
        for (int i = 0; i < 500; i++) {
            log.append("[4.0] xnuhost I baseband: qmux1 < NAS c").append(i).append(" ind\n");
        }
        for (String l : PANIC_LOG.subList(5, PANIC_LOG.size())) {
            log.append(l).append('\n');
        }
        List<String> ev = CrashText.evidence(new BufferedReader(new StringReader(log.toString())), HostedCrash.TAIL,
                HostedCrash.MAX_KEPT, HostedCrash::notable, HostedCrash.KIND);
        assertEquals("--- xnuhost error/panic lines before the last 200 lines ---", ev.get(0));
        assertEquals("[2.0] xnuhost E drm2kgsl: virgl_fence_set_fd: failed err=-16 (×50)", ev.get(1));
        assertTrue(ev.get(2).contains("the GPU was reset with this context guilty"));
        assertEquals("--- the last 200 lines ---", ev.get(3));
        assertEquals(204, ev.size());
        assertEquals("[222661.900] xnuhost I exit 4", ev.get(ev.size() - 1));
        assertNotNull(HostedCrash.fatalLine(ev));
        assertEquals("the guest halted on cpu1 (reason 2, code 0)", HostedCrash.stopLine(ev));
        // QEMU's records keep their heading
        List<String> q = CrashText.evidence(new BufferedReader(new StringReader("reims[warn] a\nx\nx\nx\n")), 2, 10);
        assertEquals("--- reims/panic lines before the last 2 lines ---", q.get(0));
    }

    @Test
    public void theRecordReadsBackAsIos27sGuestRecord() throws IOException {
        HostedCrash.End e = end(exit(4));
        String fatal = HostedCrash.fatalLine(PANIC_LOG);
        String cause = HostedCrash.cause(e, fatal, HostedCrash.stopLine(PANIC_LOG));
        // what CrashReport.write puts first, then the header and the two sections of captureHosted
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        h.put("id", "20261124-153000-xnuhost");
        h.put("kind", CrashReport.GUEST);
        h.put("time", "2026-11-24 15:30:00 +0300");
        h.putAll(HostedCrash.header(HostedService.OS, e, cause, fatal, phone()));
        LinkedHashMap<String, List<String>> s = new LinkedHashMap<>();
        s.put(CrashText.XNUHOST_LOG, PANIC_LOG);
        s.put(CrashText.RUN_APPLOG, Arrays.asList("12:00:00 hosted: start: --mode overlay", "12:12:34 hosted: xnuhost 123 ended"));
        File f = tmp.newFile("20261124-153000-xnuhost.txt");
        Files.write(f.toPath(), CrashText.recordLines(h, s, CrashReport.MAX_BYTES), StandardCharsets.UTF_8);
        CrashReport.Record r = CrashReport.parse(f, true);
        assertNotNull(r);
        assertEquals(CrashReport.GUEST, r.kind);
        assertEquals(HostedService.OS, r.os);
        assertEquals("iOS 27", r.guest);
        assertTrue(r.crash);
        assertEquals("iOS 27 crashed", r.summary());
        assertEquals(cause, r.cause);
        assertEquals(fatal, r.fatal);
        assertEquals("12 min 34 s", r.uptime);
        // the engine's log stands where a QEMU guest's stderr does, so the screens and the report find it
        assertEquals(PANIC_LOG, r.stderr);
        assertEquals(2, r.app.size());
        assertTrue(r.sections.containsKey(CrashText.XNUHOST_LOG));
        assertEquals("lifted through adb when iOS 27 started", r.fact("limit"));
        assertTrue(CrashReport.reportTitle(r), CrashReport.reportTitle(r).startsWith("iOS 27: "));
    }

    @Test
    public void theReportsLogsAreXnuhostsAndTheAppsLog() {
        List<CrashText.Block> b = CrashText.hostedBlocks(PANIC_LOG, Arrays.asList("app line"));
        assertEquals(2, b.size());
        assertEquals("xnuhost's log, its last lines", b.get(0).summary);
        assertEquals(PANIC_LOG, b.get(0).lines);
        assertEquals("The app's log of this run", b.get(1).summary);
        String body = CrashText.body(new LinkedHashMap<>(), "iOS 27 crashed after 12 min 34 s; xnuhost ended with exit code 4",
                "x", b, false);
        assertTrue(body.contains("xnuhost's log, its last lines"));
        assertFalse(body.contains("QEMU"));
    }
}

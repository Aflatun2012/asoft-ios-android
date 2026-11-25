package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * The read of a stalled DataMigration boot's disk: when it is done (wanted), how the script's sections reach the
 * record (sections, cap, addTo), and the script itself (setup/phone/launchd_evidence.py, run with the PC's Python
 * when there is one) on a launchd.log built in the real format (lines as measured on our PC disk on 2026-11-24,
 * notes/handover-2026-11-24/k18-pc-vs-phone.md, section 4).
 */
public class LaunchdEvidenceTest {
    // ---- when ---------------------------------------------------------------------------------------------

    @Test
    public void stallVerdictsAndTheCeilingAlwaysReadTheDisk() {
        assertTrue(LaunchdEvidence.wanted(LaunchdEvidence.End.STALL, false));
        assertTrue(LaunchdEvidence.wanted(LaunchdEvidence.End.CEILING, false));
    }

    @Test
    public void aCancelOrAnEndedQemuReadItOnlyAfterTheOnset() {
        assertFalse(LaunchdEvidence.wanted(LaunchdEvidence.End.CANCEL, false));
        assertTrue(LaunchdEvidence.wanted(LaunchdEvidence.End.CANCEL, true));
        assertFalse(LaunchdEvidence.wanted(LaunchdEvidence.End.QEMU_ENDED, false));
        assertTrue(LaunchdEvidence.wanted(LaunchdEvidence.End.QEMU_ENDED, true));
        assertFalse(LaunchdEvidence.wanted(LaunchdEvidence.End.OTHER, true));
    }

    // ---- the record -------------------------------------------------------------------------------------------

    @Test
    public void sectionsAreSplitAtTheirHeaderLines() {
        List<LaunchdEvidence.Section> s = LaunchdEvidence.sections("junk\n== digest\nline one\nline two\n\n== tail\nz\n");
        assertEquals(2, s.size());
        assertEquals("digest", s.get(0).name);
        assertEquals(Arrays.asList("line one", "line two"), s.get(0).lines);
        assertEquals(Arrays.asList("z"), s.get(1).lines);
        assertEquals("line one | line two", LaunchdEvidence.digest(s));
    }

    @Test
    public void aLongSectionKeepsItsStartAndSaysWhatWentAndATailKeepsItsEnd() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            lines.add(String.format("line %04d of a long section, padded to about eighty characters wide, wide, wide", i));
        }
        List<String> head = LaunchdEvidence.cap(lines, 6000, false);
        assertEquals("line 0000 of a long section, padded to about eighty characters wide, wide, wide", head.get(0));
        assertTrue(head.get(head.size() - 1).startsWith("... "));
        assertTrue(head.get(head.size() - 1).contains("cut here to fit the record"));
        assertTrue(bytes(head) <= 6000);
        List<String> end = LaunchdEvidence.cap(lines, 6000, true);
        assertTrue(end.get(0).contains("cut here"));
        assertTrue(end.get(end.size() - 1).contains("line 0999"));
        assertTrue(bytes(end) <= 6000);
        assertEquals(lines, LaunchdEvidence.cap(lines, 1 << 20, false));
    }

    @Test
    public void addToPutsTheDigestInTheHeaderAndEverySectionCappedInTheRecord() throws IOException {
        File f = File.createTempFile("launchd-evidence", ".txt");
        f.deleteOnExit();
        StringBuilder b = new StringBuilder("== digest\nlaunchd.log: 25330 lines\nfirst abnormal exit: x\n== first bash exit\n");
        for (int i = 0; i < 400; i++) {
            b.append("2026-11-24 10:00:00.000001 (user/501/com.apple.x [").append(i).append("]) <Notice>: exited due to exit(1), ran for 5ms\n");
        }
        b.append("== crash reporter\n3 entries\n");
        Files.write(f.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> s = new LinkedHashMap<>();
        assertTrue(LaunchdEvidence.addTo(h, s, f, 0));
        assertEquals("launchd.log: 25330 lines | first abnormal exit: x", h.get("launchd.log of the stalled boot"));
        assertEquals(Arrays.asList("launchd.log of the stalled boot: first bash exit", "launchd.log of the stalled boot: crash reporter"),
                new ArrayList<>(s.keySet()));
        List<String> window = s.get("launchd.log of the stalled boot: first bash exit");
        assertTrue(bytes(window) <= LaunchdEvidence.capFor("first bash exit"));
        assertTrue(window.get(window.size() - 1).contains("cut here"));
        assertEquals(Arrays.asList("3 entries"), s.get("launchd.log of the stalled boot: crash reporter"));
    }

    @Test
    public void aFileFromAnEarlierBootOrNoFileAddsNothing() throws IOException {
        File f = File.createTempFile("launchd-evidence", ".txt");
        f.deleteOnExit();
        Files.write(f.toPath(), "== digest\nx\n".getBytes(StandardCharsets.UTF_8));
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> s = new LinkedHashMap<>();
        assertFalse(LaunchdEvidence.addTo(h, s, f, f.lastModified() + 60_000));
        assertFalse(LaunchdEvidence.addTo(h, s, new File(f.getPath() + ".none"), 0));
        assertTrue(h.isEmpty() && s.isEmpty());
    }

    @Test
    public void theJobScriptHasNoPlaceholderLeftOnceTheAppFillsIt() throws IOException {
        File f = new File("../setup/phone/jobs/ios26-evidence.sh");
        assumeTrue(f.isFile());
        String t = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("EVIDENCE_FILE", LaunchdEvidence.FILE);
        String filled = PhoneSetup26.fill(t, v);
        assertFalse(filled.matches("(?s).*\\{[A-Z_]+\\}.*"));
        assertTrue(filled.contains("--out $A/phone/logs/" + LaunchdEvidence.FILE));
        assertTrue(filled.contains("in_root " + LaunchdEvidence.OVERLAY));
    }

    // ---- the script, on a log in launchd's real format -----------------------------------------------------

    private static final String BOOT_ARGS = "boot-args = serial=3 -v debug=0x14e cpus=4 rd=disk0s1 wdt=-1 keepsyms=1 -noprogress"
            + " launchd_unsecure_cache=1 launchd_disable_all_timeouts=1 aks-endpoint=0 cpu_boot_timeout_secs=30";

    private static String at(int sec, int micro) {
        int s = sec % 60, m = sec / 60 % 60, h = sec / 3600;
        return String.format("2026-11-24 %02d:%02d:%02d.%06d", 10 + h, m, s, micro);
    }

    /** A healthy start, the two services that respawn every 10 s on a healthy boot, then the churn the way K18 shows it. */
    private static String bootLog(boolean churn, boolean nul) {
        StringBuilder b = new StringBuilder();
        b.append(at(0, 829606)).append(" <Notice>: hello, launchd UUID: 162D1085-1171-34C7-A7AC-F2805371BFAB\n");
        b.append(at(0, 939171)).append(" <Notice>: ").append(BOOT_ARGS).append('\n');
        b.append(at(13, 160773)).append(" (user/501/com.asoft.bash [46]) <Notice>: xpcproxy spawned with pid 46\n");
        int pid = 100;
        for (int sec = 20; sec < 1150; sec += 10) {
            if (sec == 40) {
                // a harmless exit(1), the kind a healthy boot has
                b.append(at(40, 1)).append(" (system/com.apple.iomfb_fdr_loader [73]) <Notice>: exited due to exit(1), ran for 11179ms\n");
            }
            pid += 2;
            b.append(at(sec, 100)).append(" (user/501/com.apple.watchdogd [").append(pid).append("]) <Notice>: xpcproxy spawned with pid ").append(pid).append('\n');
            b.append(at(sec + 1, 200)).append(" (user/501/com.apple.watchdogd [").append(pid).append("]) <Notice>: exited due to exit(0), ran for 6240ms\n");
            b.append(at(sec + 1, 300)).append(" (user/501/com.apple.watchdogd) <Notice>: Service only ran for 0 seconds. Pushing respawn out by 10 seconds.\n");
        }
        if (nul) {
            b.append("\0\0\0\0\n");
        }
        if (churn) {
            // minute 19: backboardd is killed, the guest's bash dies with it and launchd starts it again
            b.append(at(1150, 1)).append(" (user/501/com.apple.backboardd [210]) <Notice>: exited due to SIGKILL | sent by launchd[1], ran for 1100000ms\n");
            b.append(at(1150, 500)).append(" (user/501/com.apple.SpringBoard [220]) <Notice>: exited with exit reason (namespace: 20 code: 0x3e9)"
                    + " - OS_REASON_WATCHDOG | <RBSTerminateContext| domain:20 code:0x000003E9 explanation:SpringBoardWatchdog>, ran for 1090000ms\n");
            b.append(at(1151, 10)).append(" (user/501/com.asoft.bash [46]) <Notice>: exited due to exit(1), ran for 1138000ms\n");
            b.append(at(1151, 20)).append(" (user/501/com.asoft.bash) <Notice>: service state: spawn scheduled\n");
            for (int i = 0; i < 8; i++) {
                b.append(at(1152 + i, 5)).append(" (user/501/com.apple.cfprefsd.xpc.daemon [").append(400 + i).append("]) <Notice>: service state: running\n");
            }
            for (int i = 0; i < 12; i++) {
                int sec = 1160 + i * 10;
                b.append(at(sec, 1)).append(" (user/501/com.asoft.bash [").append(500 + i).append("]) <Notice>: xpcproxy spawned with pid ").append(500 + i).append('\n');
                b.append(at(sec + 1, 1)).append(" (user/501/com.asoft.bash [").append(500 + i).append("]) <Notice>: exited due to exit(1), ran for 800ms\n");
            }
            // the guest's clock steps forward by an hour (the time was set)
            b.append(at(1300, 1)).append(" (user/501/com.apple.watchdogd [900]) <Notice>: xpcproxy spawned with pid 900\n");
            b.append(at(1300 + 3600, 1)).append(" (user/501/com.apple.watchdogd [900]) <Notice>: exited due to exit(0), ran for 6240ms\n");
        }
        return b.toString();
    }

    private static File guestRoot(boolean churn, boolean withLog) throws IOException {
        File root = Files.createTempDirectory("guest-root").toFile();
        File logs = new File(root, "private/var/log/com.apple.xpc.launchd");
        assertTrue(logs.mkdirs());
        if (withLog) {
            Files.write(new File(logs, "launchd.log").toPath(), bootLog(churn, churn).getBytes(StandardCharsets.ISO_8859_1));
            Files.write(new File(logs, "launchd.log.1").toPath(), bootLog(false, false).getBytes(StandardCharsets.ISO_8859_1));
            Files.write(new File(logs, "launchd_cache_loader.log").toPath(), "Cache sent to launchd successfully\n".getBytes(StandardCharsets.UTF_8));
        }
        File crash = new File(root, "private/var/mobile/Library/Logs/CrashReporter");
        assertTrue(crash.mkdirs());
        Files.write(new File(crash, "stacks+com.apple.datamigrator-2026-11-24-100539.ips").toPath(), new byte[] {1, 2, 3});
        Files.write(new File(crash, "JetsamEvent-2026-11-24-101900.ips").toPath(), new byte[] {1, 2});
        return root;
    }

    private static String python() {
        for (String p : new String[] {"python", "python3", "py"}) {
            try {
                Process pr = new ProcessBuilder(p, "-I", "-c", "import sys; sys.exit(0 if sys.version_info[0] == 3 else 1)").redirectErrorStream(true).start();
                pr.getInputStream().readAllBytes();
                if (pr.waitFor(20, TimeUnit.SECONDS) && pr.exitValue() == 0) {
                    return p;
                }
            } catch (IOException | InterruptedException ignored) {
                // not this one
            }
        }
        return null;
    }

    private static String run(String py, File root, File out) throws IOException, InterruptedException {
        File script = new File("../setup/phone/launchd_evidence.py");
        Process pr = new ProcessBuilder(py, "-I", script.getPath(), root.getPath(), "--out", out.getPath()).redirectErrorStream(true).start();
        String said = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(pr.waitFor(120, TimeUnit.SECONDS));
        assertEquals(said, 0, pr.exitValue());
        return said;
    }

    private static Map<String, List<String>> readSections(File out) throws IOException {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (LaunchdEvidence.Section s : LaunchdEvidence.sections(new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8))) {
            m.put(s.name, s.lines);
        }
        return m;
    }

    private static boolean any(List<String> lines, String needle) {
        for (String l : lines) {
            if (l.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void theScriptNamesTheFirstExitsAndTheWindowAroundTheGuestBashsFirstDeath() throws Exception {
        String py = python();
        assumeTrue(py != null && new File("../setup/phone/launchd_evidence.py").isFile());
        File out = File.createTempFile("evidence", ".txt");
        out.deleteOnExit();
        String said = run(py, guestRoot(true, true), out);
        Map<String, List<String>> s = readSections(out);
        // what the app's log gets
        assertTrue(said, said.contains("ASOFT: launchd.log:"));
        List<String> digest = s.get("digest");
        assertTrue(digest.get(0), digest.get(0).contains("com.asoft.bash exits 13"));
        assertTrue(any(digest, "first abnormal exit: ") && any(digest, "iomfb_fdr_loader"));
        // the window: the exit itself, the exits just before it (not the watchdogd noise), lines before and after
        List<String> w = s.get("first bash exit");
        assertNotNull(w);
        assertTrue(any(w, "EXIT: ") && any(w, "com.asoft.bash [46]) <Notice>: exited due to exit(1), ran for 1138000ms"));
        assertTrue(any(w, "exits in the 180 s before it"));
        assertTrue(any(w, "com.apple.backboardd [210]) <Notice>: exited due to SIGKILL | sent by launchd[1]"));
        assertTrue(any(w, "OS_REASON_WATCHDOG"));
        assertTrue(any(w, "-- the 80 lines before it:"));
        assertTrue(any(w, "lines after it:"));          // as many as the log has after it, up to 40: this log has 35
        assertTrue(any(w, "com.apple.cfprefsd.xpc.daemon [400]"));
        // counts by service and kind, with the quiet respawners where a healthy boot has them
        List<String> by = s.get("exits by service");
        assertTrue(by.get(1), by.get(1).contains("com.apple.watchdogd  exit(0)"));
        List<String> bad = s.get("abnormal exits");
        assertTrue(any(bad, "com.apple.backboardd  SIGKILL by launchd"));
        assertTrue(any(bad, "com.asoft.bash  exit(1)"));
        assertTrue(any(bad, "reason ns20 0x3e9 OS_REASON_WATCHDOG"));
        assertFalse(any(bad, "com.apple.watchdogd"));
        // the guest's clock stepped by an hour and the file had NUL bytes
        assertTrue(any(s.get("clock steps"), "+3600"));
        assertTrue(any(s.get("boot"), "4 NUL bytes"));
        // the boot before it, for comparison, and what ReportCrash left
        assertTrue(any(s.get("previous boot"), "launchd.log.1:"));
        assertTrue(any(s.get("crash reporter"), "JetsamEvent-2026-11-24-101900.ips"));
        assertTrue(any(s.get("files"), "launchd.log.1"));
        // through the record's caps: nothing dropped from the window of this small log
        LinkedHashMap<String, String> h = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> rec = new LinkedHashMap<>();
        assertTrue(LaunchdEvidence.addTo(h, rec, out, 0));
        assertTrue(h.get("launchd.log of the stalled boot").contains("com.asoft.bash exits 13"));
        assertTrue(any(rec.get("launchd.log of the stalled boot: first bash exit"), "backboardd [210]"));
        for (Map.Entry<String, List<String>> e : rec.entrySet()) {
            assertTrue(e.getKey(), bytes(e.getValue()) <= 22_000);
        }
    }

    @Test
    public void aHealthyBootHasNoBashExitAndSaysSo() throws Exception {
        String py = python();
        assumeTrue(py != null && new File("../setup/phone/launchd_evidence.py").isFile());
        File out = File.createTempFile("evidence", ".txt");
        out.deleteOnExit();
        run(py, guestRoot(false, true), out);
        Map<String, List<String>> s = readSections(out);
        assertTrue(s.get("first bash exit").get(0), s.get("first bash exit").get(0).contains("1 spawns, no exit in this file"));
        assertTrue(s.get("clock steps").get(0), s.get("clock steps").get(0).startsWith("none"));
    }

    @Test
    public void aDiskWithoutLaunchdLogSaysSoAndStillListsTheCrashFolder() throws Exception {
        String py = python();
        assumeTrue(py != null && new File("../setup/phone/launchd_evidence.py").isFile());
        File out = File.createTempFile("evidence", ".txt");
        out.deleteOnExit();
        run(py, guestRoot(false, false), out);
        Map<String, List<String>> s = readSections(out);
        assertTrue(s.get("digest").get(0), s.get("digest").get(0).contains("not on this disk"));
        assertTrue(any(s.get("crash reporter"), "stacks+com.apple.datamigrator-2026-11-24-100539.ips"));
        assertTrue(any(s.get("crash reporter"), "2 entries"));
    }

    private static int bytes(List<String> lines) {
        int n = 0;
        for (String l : lines) {
            n += LaunchdEvidence.utf8(l);
        }
        return n;
    }
}

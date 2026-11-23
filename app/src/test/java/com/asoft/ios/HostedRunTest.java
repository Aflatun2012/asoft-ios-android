package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** HostedRun: xnuhost's command line, its environment, which process is xnuhost, and how it is stopped. */
public class HostedRunTest {
    private File dir;

    @Before
    public void dir() throws IOException {
        dir = Files.createTempDirectory("hostedrun").toFile();
    }

    @After
    public void clean() {
        delete(dir);
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                delete(k);
            }
        }
        f.delete();
    }

    private File write(String name, byte[] b) throws IOException {
        File f = new File(dir, name);
        Files.write(f.toPath(), b);
        return f;
    }

    // -- the command line

    @Test
    public void theCommandLineIsTheOverlayModesWithTheNatedWifi() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("/f/image"), new File("/f/run/data"),
                new File("/f/run/session"), 4096, null);
        // File.getPath() is the platform's: the expected paths are made the same way
        assertEquals(Arrays.asList("/lib/libxnuhost.so", "--session-abi", "1", "--mode", "overlay", "--image",
                new File("/f/image").getPath(), "--data", new File("/f/run/data").getPath(), "--session",
                new File("/f/run/session").getPath(), "--ram", "4096M", "--display", "shm", "--no-input",
                "--set", "input-socket=1", "--set", "wifi=user", "--set", "boot-args-add=oneios-actuator=0"), c);
    }

    @Test
    public void theGuestGetsNoActuatorDeviceAndADevBuildCanTurnItBackOn() throws Exception {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 4096,
                Arrays.asList("render=fast", "wifi-dns=1.1.1.1"));
        int at = c.indexOf(HostedRun.ACTUATOR_OFF);
        assertTrue(c.toString(), at > 0 && "--set".equals(c.get(at - 1)));
        assertEquals(1, Collections.frequency(c, HostedRun.ACTUATOR_OFF));
        // the extra settings come after it, and the dev-args file after those: a later --set of boot-args-add replaces it
        assertTrue(c.indexOf("render=fast") > at && c.indexOf("wifi-dns=1.1.1.1") > at);
        File dir = Files.createTempDirectory("devargs").toFile();
        File dev = new File(dir, HostedPrefs.DEV_ARGS);
        Files.write(dev.toPath(), "# the Actuator back on\n--set\nboot-args-add=\n".getBytes(StandardCharsets.UTF_8));
        List<String> all = new java.util.ArrayList<>(c);
        all.addAll(HostedPrefs.devArgs(dev));
        assertEquals(Arrays.asList("--set", "boot-args-add="), all.subList(all.size() - 2, all.size()));
        assertTrue(all.lastIndexOf("boot-args-add=") > all.indexOf(HostedRun.ACTUATOR_OFF));
        dev.delete();
        dir.delete();
    }

    @Test
    public void theCommandLineNeverNamesARuntime() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 3072,
                Arrays.asList("display-fps=1"));
        assertFalse(c.contains("--runtime"));
        assertTrue(c.indexOf("--no-input") > 0);
        assertEquals("display-fps=1", c.get(c.size() - 1));
        assertEquals("--set", c.get(c.size() - 2));
        for (String bad : new String[] {"runtime=/data/local/tmp/oneios/runtime", "x y=1", "--runtime=/x", "ram=", "A=1", "k=a b"}) {
            try {
                HostedRun.command("/e", new File("i"), new File("d"), new File("s"), 4096, Collections.singletonList(bad));
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                // refused
            }
        }
    }

    @Test
    public void theRamIsOneOfTheChoices() {
        assertEquals("3072M", ram(3072));
        assertEquals("6144M", ram(6144));
        assertEquals("4096M", ram(1));              // not a choice: the default
        assertEquals("4096M", ram(Integer.MAX_VALUE));
    }

    private static String ram(int mib) {
        List<String> c = HostedRun.command("/e", new File("i"), new File("d"), new File("s"), mib, null);
        return c.get(c.indexOf("--ram") + 1);
    }

    @Test(expected = IllegalArgumentException.class)
    public void noEngineNoCommand() {
        HostedRun.command("", new File("i"), new File("d"), new File("s"), 4096, null);
    }

    @Test
    public void theEnvironmentKeepsTheAppsButNotTheNamesXnuhostReadsAsOptions() {
        Map<String, String> base = new HashMap<>();
        base.put("PATH", "/system/bin");
        base.put("ANDROID_DATA", "/data");
        base.put("ONEIOS_RUNTIME", "/data/local/tmp/oneios/runtime");
        base.put("ONEIOS_MODE", "takeover");
        base.put("XNUHOST_RUNNER", "x");
        List<String> e = Arrays.asList(HostedRun.environment(base));
        assertTrue(e.contains("PATH=/system/bin"));
        assertTrue(e.contains("ANDROID_DATA=/data"));
        assertEquals(2, e.size());
    }

    // -- the engine

    private static final String RUNTIME = "{\"engine\":{\"file\":\"libxnuhost.so\",\"size\":5,\"sha256\":"
            + "\"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824\"}}";      // "hello"

    @Test
    public void theEngineIsTheOneRuntimeJsonRecords() throws IOException {
        File good = write("a", "hello".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedRun.engineProblem(good, RUNTIME));
        assertTrue(HostedRun.engineProblem(new File(dir, "none"), RUNTIME).contains("not in this build"));
        assertTrue(HostedRun.engineProblem(write("b", "hell".getBytes(StandardCharsets.US_ASCII)), RUNTIME).contains("4 bytes"));
        String other = HostedRun.engineProblem(write("c", "world".getBytes(StandardCharsets.US_ASCII)), RUNTIME);
        assertTrue(other, other.contains("SHA-256"));
        assertNotNull(HostedRun.engineProblem(good, ""));
        assertNotNull(HostedRun.engineProblem(good, "{\"mode\":1}"));
    }

    private static final String RUNTIME_WITH_HELPER = "{\"engine\":{\"file\":\"libxnuhost.so\",\"size\":5,\"sha256\":"
            + "\"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824\"},\"audio_helper\":{\"file\":\"liboneiosaudio.so\","
            + "\"size\":5,\"sha256\":\"486ea46224d1bb4fb680f34f7c9ad96a8f24ec88be73ea8e5a6c65260e9cb8a7\"}}";      // "hello", "world"

    @Test
    public void theAudioHelperBesideTheEngineIsTheOneRuntimeJsonRecordsOrNoneAtAll() throws IOException {
        File engine = write(HostedRun.ENGINE, "hello".getBytes(StandardCharsets.US_ASCII));
        // no helper in this build: iOS 27 runs without sound, the start is not refused
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        assertTrue(HostedRun.audioNote(engine, RUNTIME_WITH_HELPER).contains("no audio helper"));
        // the recorded one: started by xnuhost from beside the engine
        File helper = write(HostedRun.AUDIO_HELPER, "world".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        assertTrue(HostedRun.audioNote(engine, RUNTIME_WITH_HELPER).contains("486ea462"));
        assertEquals(helper.getAbsoluteFile(), HostedRun.audioHelperFile(engine));
        // another file under that name would be run with the app's rights: refused, like another engine
        write(HostedRun.AUDIO_HELPER, "wurld".getBytes(StandardCharsets.US_ASCII));
        String other = HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER);
        assertTrue(other, other != null && other.contains("audio helper") && other.contains("SHA-256"));
        write(HostedRun.AUDIO_HELPER, "worlds".getBytes(StandardCharsets.US_ASCII));
        String longer = HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER);
        assertTrue(longer, longer != null && longer.contains("6 bytes"));
        // a helper that is there and that runtime.json does not record (no entry, an entry with no hash, an empty one) is refused: a
        // check that passes when there is nothing to check against checks nothing
        write(HostedRun.AUDIO_HELPER, "world".getBytes(StandardCharsets.US_ASCII));
        String unrecorded = HostedRun.engineProblem(engine, RUNTIME);
        assertTrue(unrecorded, unrecorded != null && unrecorded.contains("records none"));
        assertTrue(HostedRun.audioNote(engine, RUNTIME).contains("runtime.json records none"));
        String noHash = HostedRun.engineProblem(engine, RUNTIME.substring(0, RUNTIME.length() - 1)
                + ",\"audio_helper\":{\"file\":\"liboneiosaudio.so\",\"size\":5}}");
        assertTrue(noHash, noHash != null && noHash.contains("no SHA-256"));
        String emptyHash = HostedRun.engineProblem(engine, RUNTIME.substring(0, RUNTIME.length() - 1)
                + ",\"audio_helper\":{\"file\":\"liboneiosaudio.so\",\"size\":5,\"sha256\":\"\"}}");
        assertTrue(emptyHash, emptyHash != null && emptyHash.contains("no SHA-256"));
        // no helper in the build: nothing to refuse, whatever runtime.json says
        assertTrue(helperFile().delete());
        assertNull(HostedRun.engineProblem(engine, RUNTIME));
        assertNull(HostedRun.engineProblem(engine, RUNTIME_WITH_HELPER));
        // and the engine's own problem is told first
        assertTrue(HostedRun.engineProblem(new File(dir, "none"), RUNTIME_WITH_HELPER).contains("not in this build"));
    }

    private File helperFile() {
        return new File(dir, HostedRun.AUDIO_HELPER);
    }

    @Test
    public void theHostsNameserversGoOnTheCommandLineAsOneSetting() {
        List<String> c = HostedRun.command("/lib/libxnuhost.so", new File("i"), new File("d"), new File("s"), 4096,
                Arrays.asList("render=fast", "wifi-dns=192.168.1.1,8.8.8.8"));
        int at = c.indexOf("wifi-dns=192.168.1.1,8.8.8.8");
        assertTrue(c.toString(), at > 0 && "--set".equals(c.get(at - 1)));
        assertTrue(c.toString(), c.indexOf("wifi=user") > 0 && c.indexOf("wifi=user") < at);       // user's, then its servers
    }

    // -- which process is xnuhost

    private static final String OWN = "/data/app/x/lib/arm64/libxnuhost.so\0--session-abi\0001\0--mode\0overlay\0--image\0/f\0";

    @Test
    public void onlyAnXnuhostOfThisModeIsOurs() {
        assertTrue(HostedRun.ownCmdline(OWN));
        assertTrue(HostedRun.ownCmdline("libxnuhost.so\0--session-abi\0001\0--mode\0overlay\0"));
        assertTrue(HostedRun.ownCmdline("libxnuhost.so\0--session-abi\0001\0--mode\0bench\0"));      // a K0 or K1 run still there after an update
        assertFalse(HostedRun.ownCmdline("/data/app/x/lib/arm64/libxnuhost.so\0--session-abi\0001\0--mode\0takeover\0"));
        assertFalse(HostedRun.ownCmdline("/data/app/x/lib/arm64/libxnuhost.so\0--selftest\0"));
        assertFalse(HostedRun.ownCmdline("/system/bin/sh\0-c\0libxnuhost.so --session-abi 1 --mode bench\0"));
        assertFalse(HostedRun.ownCmdline("/x/notlibxnuhost.so\0--session-abi\0001\0--mode\0bench\0"));
        assertFalse(HostedRun.ownCmdline(""));
        assertFalse(HostedRun.ownCmdline(null));
    }

    @Test
    public void thePidFileHoldsAPid() throws IOException {
        File s = new File(dir, "session");
        s.mkdirs();
        assertEquals(0, HostedRun.pidFile(s));
        Files.write(new File(s, "xnuhost.pid").toPath(), "4242\n".getBytes(StandardCharsets.US_ASCII));
        assertEquals(4242, HostedRun.pidFile(s));
        for (String bad : new String[] {"", "abc", "0\n", "1\n", "-5\n", "99999999999999999999999\n", "12 34\n"}) {
            Files.write(new File(s, "xnuhost.pid").toPath(), bad.getBytes(StandardCharsets.US_ASCII));
            assertEquals(bad, 0, HostedRun.pidFile(s));
        }
    }

    /** A phone of one process table: pid -> command line; the signals and the clock are recorded. */
    private static final class FakeProc implements HostedRun.Proc {
        final Map<Integer, String> cmd = new HashMap<>();
        final List<String> signals = new ArrayList<>();
        long now;
        /** pid -> the signal that ends it ("TERM", "KILL"); a pid that is not in the map never ends. */
        final Map<Integer, String> endsOn = new HashMap<>();

        @Override
        public String cmdline(int pid) {
            return cmd.getOrDefault(pid, "");
        }

        @Override
        public boolean alive(int pid) {
            return cmd.containsKey(pid);
        }

        @Override
        public void term(int pid) {
            signals.add("TERM " + pid);
            if ("TERM".equals(endsOn.get(pid))) {
                cmd.remove(pid);
            }
        }

        @Override
        public void kill(int pid) {
            signals.add("KILL " + pid);
            if ("KILL".equals(endsOn.get(pid)) || "TERM".equals(endsOn.get(pid))) {
                cmd.remove(pid);
            }
        }

        @Override
        public long now() {
            return now;
        }

        @Override
        public void sleep(long ms) {
            now += ms;
        }
    }

    private File session(String pid) throws IOException {
        File s = new File(dir, "session");
        s.mkdirs();
        Files.write(new File(s, "xnuhost.pid").toPath(), (pid + "\n").getBytes(StandardCharsets.US_ASCII));
        return s;
    }

    @Test
    public void aLivePidWithOurCommandLineIsTheRun() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        assertEquals(777, HostedRun.livePid(session("777"), p));
        // the pid file of a run that ended: that process is gone
        assertEquals(0, HostedRun.livePid(session("778"), p));
        // a pid that another program has now
        p.cmd.put(779, "/system/bin/surfaceflinger\0");
        assertEquals(0, HostedRun.livePid(session("779"), p));
    }

    @Test
    public void theStopTermsAndWaitsForXnuhostToEnd() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        p.endsOn.put(777, "TERM");
        String r = HostedRun.stop(session("777"), p, 20_000);
        assertEquals(Collections.singletonList("TERM 777"), p.signals);
        assertTrue(r, r.contains("ended") && r.contains("TERM"));
    }

    @Test
    public void aStopXnuhostIgnoresGetsAKillAfterTheGrace() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(777, OWN);
        p.endsOn.put(777, "KILL");
        String r = HostedRun.stop(session("777"), p, 20_000);
        assertEquals(Arrays.asList("TERM 777", "KILL 777"), p.signals);
        assertTrue("the grace was waited out: " + p.now, p.now >= 20_000);
        assertTrue(r, r.contains("KILL"));
    }

    @Test
    public void aPidThatIsNotXnuhostIsNeverSignalled() throws IOException {
        FakeProc p = new FakeProc();
        p.cmd.put(500, "/system/bin/surfaceflinger\0");
        p.endsOn.put(500, "TERM");
        String r = HostedRun.stop(session("500"), p, 20_000);
        assertTrue(p.signals.isEmpty());
        assertTrue(r, r.contains("no xnuhost"));
        // nor a pid file with nothing in it
        assertTrue(HostedRun.stop(new File(dir, "nowhere"), p, 20_000).contains("no xnuhost"));
        assertTrue(p.signals.isEmpty());
    }

    @Test
    public void theStateLetterOfProcStat() {
        assertEquals('S', HostedRun.stateOf("123 (libxnuhost.so) S 1 123 123 0 -1 4194560"));
        assertEquals('Z', HostedRun.stateOf("123 (xnu (host)) Z 1 123"));       // a name with parentheses
        assertEquals('?', HostedRun.stateOf(""));
        assertEquals('?', HostedRun.stateOf(null));
    }

    // -- how a run ended

    @Test
    public void exitStatusesAreToldApart() {
        assertTrue(HostedRun.cleanExit(0));
        assertFalse(HostedRun.cleanExit(2 << 8));
        assertFalse(HostedRun.cleanExit(9));                // killed by signal 9
        assertFalse(HostedRun.cleanExit(-1));
        assertEquals("iOS 27 shut down", HostedRun.exitText(0));
        assertTrue(HostedRun.exitText(2 << 8).contains("Data store is in use"));
        assertTrue(HostedRun.exitText(4 << 8).contains("panicked"));
        assertTrue(HostedRun.exitText(9).contains("signal 9"));
        assertTrue(HostedRun.exitText(9).contains("KILL"));
        assertTrue(HostedRun.exitText(77 << 8).contains("code 77"));
        assertTrue(HostedRun.exitText(-1).contains("not known"));
    }

    // -- before a start

    @Test
    public void aStartClearsTheMarkersOfTheRunBeforeAndKeepsItsLog() throws IOException {
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        assertTrue(HostedRun.image(root).isDirectory() && HostedRun.data(root).isDirectory()
                && HostedRun.session(root).isDirectory() && HostedRun.out(root).isDirectory());
        Files.write(new File(HostedRun.session(root), "ready").toPath(), "ready\n".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(HostedRun.session(root), "return.request").toPath(), new byte[0]);
        Files.write(new File(HostedRun.session(root), "xnuhost.pid").toPath(), "5\n".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(HostedRun.out(root), HostedRun.LOG).toPath(), "last run\n".getBytes(StandardCharsets.US_ASCII));
        HostedRun.prepare(root);
        assertFalse(new File(HostedRun.session(root), "ready").exists());
        assertFalse(new File(HostedRun.session(root), "return.request").exists());
        // the pid file is xnuhost's to rewrite; HostedRun.livePid checks the process, not the file's age
        assertTrue(new File(HostedRun.session(root), "xnuhost.pid").exists());
        assertFalse(new File(HostedRun.out(root), HostedRun.LOG).exists());
        assertEquals("last run\n", new String(Files.readAllBytes(new File(HostedRun.out(root), HostedRun.LOG_PREV).toPath()),
                StandardCharsets.US_ASCII));
    }

    @Test
    public void aStartAlsoClearsWhatTheOverlayLeftForThePhoneButNotTheRest() throws IOException {
        // the last brightness would be on the screen until xnuhost publishes a new one, a last vibration would be acted on again
        File root = new File(dir, "hosted27");
        HostedRun.prepare(root);
        File session = HostedRun.session(root);
        for (String name : new String[] {"brightness", "brightness.tmp", "haptic", "haptic.tmp", "display-power", "display-power.tmp",
                "ready", "return.request"}) {
            Files.write(new File(session, name).toPath(), "1\n".getBytes(StandardCharsets.US_ASCII));
        }
        // what stays: the guest's own pid file, the app's copies of the phone's state (rewritten at the start), the nameservers' file
        for (String name : new String[] {"xnuhost.pid", "resolv.conf", "threads"}) {
            Files.write(new File(session, name).toPath(), "x\n".getBytes(StandardCharsets.US_ASCII));
        }
        Files.createDirectories(new File(session, "power_supply/battery").toPath());
        Files.write(new File(session, "power_supply/battery/capacity").toPath(), "50\n".getBytes(StandardCharsets.US_ASCII));
        HostedRun.prepare(root);
        for (String name : HostedRun.STALE_SESSION_FILES) {
            assertFalse(name, new File(session, name).exists());
        }
        assertTrue(new File(session, "xnuhost.pid").exists() && new File(session, "resolv.conf").exists() && new File(session, "threads").exists());
        assertTrue(new File(session, "power_supply/battery/capacity").exists());
        // the list names the three overlay files
        List<String> stale = Arrays.asList(HostedRun.STALE_SESSION_FILES);
        assertTrue(stale.contains("brightness") && stale.contains("haptic") && stale.contains("display-power"));
    }

    // -- the settings

    @Test
    public void whatARunNeedsGrowsWithTheRam() {
        assertEquals((3072L * 3 / 4 + 1536) << 20, HostedPrefs.needBytes(3072));
        assertTrue(HostedPrefs.needBytes(6144) > HostedPrefs.needBytes(4096));
        // 4 GiB: about 4.5 GiB
        assertEquals(4608L << 20, HostedPrefs.needBytes(4096));
    }

    @Test
    public void onlyTheS25UltraIsOffered() {
        assertTrue(HostedDevice.modelOk("SM-S938B"));
        assertTrue(HostedDevice.modelOk("SM-S938U1"));
        assertFalse(HostedDevice.modelOk("SM-G965F"));
        assertFalse(HostedDevice.modelOk("SM-S928B"));
        assertFalse(HostedDevice.modelOk(null));
    }
    @Test
    public void theScreenQualityIsXnuhostsRenderFastWhenOn() {
        // fast is the default: two thirds of the panel (960 x 2080 at @2x), for a phone that keeps Android running beside iOS
        assertEquals(java.util.Collections.singletonList("render=fast"), HostedPrefs.extraSets(true));
        assertTrue(HostedPrefs.extraSets(false).isEmpty());
        assertEquals("Fast", HostedPrefs.renderLabel(true));
        assertEquals("Full", HostedPrefs.renderLabel(false));
        java.util.List<String> fast = HostedRun.command("/lib/libxnuhost.so", new java.io.File("/i"), new java.io.File("/d"),
                new java.io.File("/s"), 4096, HostedPrefs.extraSets(true));
        int at = fast.indexOf("render=fast");
        assertTrue(fast.toString(), at > 0 && "--set".equals(fast.get(at - 1)));
        // the full-quality command has no render setting at all (xnuhost's unset is full)
        java.util.List<String> full = HostedRun.command("/lib/libxnuhost.so", new java.io.File("/i"), new java.io.File("/d"),
                new java.io.File("/s"), 4096, HostedPrefs.extraSets(false));
        assertFalse(full.toString(), full.toString().contains("render"));
    }

    @Test
    public void aDevBuildsMeasuringArgumentsComeFromAFileOneALine() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("devargs").toFile();
        java.io.File f = new java.io.File(dir, HostedPrefs.DEV_ARGS);
        // no file: nothing
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        assertTrue(HostedPrefs.devArgs(null).isEmpty());
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("# a measuring run", "", "--input-script",
                "  /data/x/ab.script  ", "--set", "display-fps=1"), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(java.util.Arrays.asList("--input-script", "/data/x/ab.script", "--set", "display-fps=1"), HostedPrefs.devArgs(f));
        // the runtime folder is never named, whatever the file says: the whole file is dropped
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("--set", "display-fps=1", "--runtime", "/data/local/tmp/oneios/runtime"),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        java.nio.file.Files.write(f.toPath(), java.util.Arrays.asList("--set", "runtime=/x"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(HostedPrefs.devArgs(f).isEmpty());
        f.delete();
        dir.delete();
    }
}

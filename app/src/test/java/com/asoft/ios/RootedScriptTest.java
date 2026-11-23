package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The root script and the session scripts as they are in the APK: LF text that nothing in names the other app, and,
 * where a POSIX shell is on the machine, the real script run against a folder that stands for / (ONEIOS_TEST_ROOT: only
 * the stage checks run, never as root, and no session is started), its answers read back through the parsers the screen
 * uses. Without a shell those tests are skipped, as the script tests of the app they were adapted from were.
 */
public class RootedScriptTest {
    private static File assetsDir() {
        for (String p : new String[] {"src/main/assets/rooted", "app/src/main/assets/rooted"}) {
            File f = new File(p);
            if (f.isDirectory()) {
                return f;
            }
        }
        throw new IllegalStateException("assets/rooted not found from " + new File(".").getAbsolutePath());
    }

    private static final String[] SCRIPTS = {"oneios_root.sh", "oneios_switch.sh", "oneios_return.sh"};
    /** The three above are adapted from another project; the development helper is ours alone and checked the same way. */
    private static final String[] ALL_SCRIPTS = {"oneios_root.sh", "oneios_switch.sh", "oneios_return.sh", "asoft_dev.sh"};

    private static byte[] script(String name) throws IOException {
        return Files.readAllBytes(new File(assetsDir(), name).toPath());
    }

    // -- no shell needed

    @Test
    public void theScriptsAreLfTextForAndroidsShell() throws IOException {
        for (String n : ALL_SCRIPTS) {
            byte[] b = script(n);
            for (byte x : b) {
                assertTrue(n + " has a CR: a CRLF checkout cannot run under Android's sh", x != '\r');
            }
            assertNull(n, RootedRoot.scriptProblem(b));
            assertTrue(n, b.length < 200_000);
        }
    }

    @Test
    public void aCrlfScriptIsRefusedAndNeverPinned() {
        byte[] crlf = "#!/system/bin/sh\r\necho hi\r\n".getBytes(StandardCharsets.UTF_8);
        assertNotNull(RootedRoot.scriptProblem(crlf));
        assertTrue(RootedRoot.scriptProblem(crlf).contains("CRLF"));
        try {
            new RootedRoot(crlf, Arrays.asList("su", "-c"), RootedLauncher.Layout.PHONE);
            org.junit.Assert.fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("CR"));
        }
        assertNotNull(RootedRoot.scriptProblem("echo no shebang, but long enough\n".getBytes(StandardCharsets.UTF_8)));
        assertNotNull(RootedRoot.scriptProblem(new byte[3]));
    }

    @Test
    public void nothingInTheAppNamesTheOtherAppsPackageOrItsParts() throws IOException {
        List<File> files = new ArrayList<>();
        for (File f : assetsDir().listFiles()) {
            files.add(f);
        }
        File java = new File(assetsDir(), "../../java/com/asoft/ios");
        for (File f : java.listFiles()) {
            if (f.getName().startsWith("Rooted") || f.getName().equals("RootDetect.java") || f.getName().equals("HomeLine.java")
                    || f.getName().equals("MainActivity.java")) {
                files.add(f);
            }
        }
        files.add(new File(assetsDir(), "../../AndroidManifest.xml"));
        // the credit comments say "OneOS" in prose (ROOTED-MODE-CREDITS.md); the package, its app's parts and its boot screen are not named
        Pattern bad = Pattern.compile("fahadali|com\\.fahadali|oneos_boot|OneOSBootStatus|boot_status\\.sh|oneos_root\\.sh|oneos_switch\\.sh"
                + "|guest_prepare|OneOS app|OneOS's app|OneOS app's");
        for (File f : files) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertFalse(f.getName() + " names the other app", bad.matcher(text).find());
        }
    }

    @Test
    public void theRootScriptHasNoVerbThatDeletesOrChecksHardware() throws IOException {
        String t = new String(script("oneios_root.sh"), StandardCharsets.UTF_8);
        assertFalse(t.contains("do_remove"));
        assertFalse(t.contains("rm -rf \"$STAGE\""));
        assertFalse(t.contains("do_check"));
        assertFalse(t.contains("OneOSBootStatus"));
        assertTrue(t.contains("logfile) do_logfile"));
        assertTrue(t.contains("Adapted for ASoftware iOS's rooted mode from OneOS"));
    }

    @Test
    public void theGateTheScriptChecksIsTheOneTheAppShows() throws IOException {
        String t = new String(script("oneios_switch.sh"), StandardCharsets.UTF_8);
        assertTrue(t.contains("SM-S928*) [ \"$P_DEVICE\" = e3q ] && [ \"$P_SOC\" = SM8650 ]"));
        assertTrue(t.contains("SM-S938*) [ \"$P_DEVICE\" = pa3q ] && [ \"$P_SOC\" = SM8750 ]"));
        assertNull(RootedDevice.problem(new RootedDevice.Phone("SM-S938B", "pa3q", "SM8750")));
        assertNull(RootedDevice.problem(new RootedDevice.Phone("SM-S928B", "e3q", "SM8650")));
    }

    // -- a shell, and a folder that stands for /

    private static final List<String> SH = Arrays.asList("sh", "-c");
    private Path root;
    private Path runtimeDir;
    /** The shell can tell an ELF file with mode 0755 is executable (Git's on Windows guesses by "#!" and ".exe" only). */
    private boolean elfRuns;

    private static boolean shellThere() {
        try {
            Process p = new ProcessBuilder("sh", "-c", "echo ok").redirectErrorStream(true).start();
            String out = new String(RootedRoot.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
            return p.waitFor() == 0 && out.equals("ok");
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** The path as a POSIX shell takes it ("C:\x" is "/c/x" in Git's). */
    private static String sh(Path p) {
        String s = p.toAbsolutePath().toString().replace('\\', '/');
        if (s.matches("^[A-Za-z]:/.*")) {
            s = "/" + Character.toLowerCase(s.charAt(0)) + s.substring(2);
        }
        return s;
    }

    @Before
    public void fakePhone() throws Exception {
        root = null;
        if (!shellThere()) {
            return;
        }
        root = Files.createTempDirectory("rooted-test");
        runtimeDir = Files.createTempDirectory("rooted-runtime");
        Path probe = root.resolve("probe");
        Files.write(probe, elfHeader(0));
        elfRuns = new ProcessBuilder("sh", "-c", "chmod 0755 " + q(sh(probe)) + " && [ -x " + q(sh(probe)) + " ]").start().waitFor() == 0;
        Files.delete(probe);
    }

    private static byte[] elfHeader(int tag) {
        byte[] elf = new byte[64];
        byte[] magic = {0x7f, 'E', 'L', 'F', 2, 1, 1};
        System.arraycopy(magic, 0, elf, 0, magic.length);
        elf[18] = (byte) 0xb7;
        elf[63] = (byte) tag;
        return elf;
    }

    @After
    public void cleanUp() throws IOException {
        for (Path d : new Path[] {root, runtimeDir}) {
            if (d != null && Files.exists(d)) {
                try (java.util.stream.Stream<Path> s = Files.walk(d)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        }
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private RootedShell.End lastEnd;

    /** The real oneios_root.sh against the folder that stands for /: what the app's launcher would have exec'd. */
    private RootedRoot.Runner direct() {
        final String script = sh(new File(assetsDir(), "oneios_root.sh").toPath());
        return (verb, args, feed, silence) -> {
            StringBuilder c = new StringBuilder("ONEIOS_TEST_ROOT=").append(q(sh(root))).append(" sh ").append(q(script)).append(' ')
                    .append(verb.word);
            for (String a : args) {
                c.append(' ').append(q(a));
            }
            RootedReply reply = new RootedReply();
            RootedShell.End end = new RootedShell(c.toString(), SH).run(feed, reply::accept, () -> 60_000, 120_000);
            lastEnd = end;
            return new RootedRoot.Result(reply, end);
        };
    }

    private void stage() throws IOException {
        Path s = root.resolve("data/local/tmp/oneios");
        Files.createDirectories(s);
        run("chmod 700 " + q(sh(s)));
    }

    private static void run(String cmd) throws IOException {
        try {
            Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            byte[] out = RootedRoot.readAll(p.getInputStream());
            assertEquals(new String(out, StandardCharsets.UTF_8), 0, p.waitFor());
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    private RootedStatus status() {
        RootedRoot.Result r = direct().run(RootedLauncher.Verb.STATUS, new ArrayList<String>(), null, 60_000);
        assertTrue(String.valueOf(r.problem()), r.ok());
        return RootedStatus.parse(r.reply.results);
    }

    private static String sha(byte[] b) {
        return RootedRoot.sha256(b);
    }

    /** A runtime folder in the shape OneiOS's package tool writes: made-up bytes, an ELF-looking xnuhost. */
    private RootedRuntime.Manifest makeRuntime(String version) throws Exception {
        Files.createDirectories(runtimeDir.resolve("bin"));
        // where the shell cannot see that an ELF file is executable the stand-in starts with "#!": staging works, the
        // preflight's arm64 check (which wants the ELF header) is what those machines cannot run
        byte[] elf = elfRuns ? elfHeader(version.length()) : ("#!/bin/sh\n# " + version + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] notice = ("runtime " + version + " (made up for the test)\n").getBytes(StandardCharsets.UTF_8);
        Files.write(runtimeDir.resolve("bin/xnuhost"), elf);
        Files.write(runtimeDir.resolve("NOTICE"), notice);
        String json = RootedRuntimeTest.manifest("", RootedRuntimeTest.file("NOTICE", notice.length, sha(notice), "0644") + ","
                + RootedRuntimeTest.file("bin/xnuhost", elf.length, sha(elf), "0755")).replace("0.1.30-s25", version);
        Files.write(runtimeDir.resolve("runtime.json"), json.getBytes(StandardCharsets.UTF_8));
        return RootedRuntime.parse(json);
    }

    private RootedRuntime.Source source() {
        return new RootedRuntime.Source() {
            @Override
            public InputStream open(RootedRuntime.File f) throws IOException {
                return new ByteArrayInputStream(Files.readAllBytes(runtimeDir.resolve(f.path)));
            }

            @Override
            public byte[] script(String name) throws IOException {
                return RootedScriptTest.script(name);
            }
        };
    }

    private static final RootedRuntime.Listener QUIET = new RootedRuntime.Listener() {
        @Override
        public void step(String text) {}

        @Override
        public void bytes(long done, long total) {}

        @Override
        public boolean stopped() {
            return false;
        }
    };

    @Test
    public void theScriptsAreSyntaxCheckedByTheShell() throws IOException {
        assumeTrue(root != null);
        for (String n : ALL_SCRIPTS) {
            run("sh -n " + q(sh(new File(assetsDir(), n).toPath())));
        }
    }

    @Test
    public void aPhoneWithoutAStageAnswersWithoutMakingOne() throws IOException {
        assumeTrue(root != null);
        RootedStatus s = status();
        assertTrue(s.answered);
        assertFalse(s.staged);
        assertFalse(Files.exists(root.resolve("data/local/tmp/oneios")));
    }

    @Test
    public void aStageWithNothingStagedSaysWhatIsMissing() throws IOException {
        assumeTrue(root != null);
        stage();
        RootedStatus s = status();
        assertTrue(s.staged);
        assertNull(s.runtime);
        assertNull(s.image);
        assertFalse(s.sessionOpen);
        assertFalse(s.ready);
        assertEquals("OneiOS is not set up on this phone yet", s.notReady);
    }

    @Test
    public void theRuntimeIsStagedThroughTheScriptAndThenSaysWhatIsStillMissing() throws Exception {
        assumeTrue(root != null);
        stage();
        RootedRuntime.Manifest m = makeRuntime("0.1.30-s25");
        RootedRuntime.stage(m, source(), direct(), QUIET);
        RootedStatus s = status();
        assertNotNull(s.runtime);
        assertEquals("0.1.30-s25", s.runtime.version);
        assertEquals("1", s.runtime.sessionAbi);
        assertEquals("bin/xnuhost", s.runtime.xnuhost);
        assertFalse(s.runtime.placeholder);
        // the session scripts of the app are in the stage, so the script's own preflight now speaks: no image set
        assertTrue(Files.exists(root.resolve("data/local/tmp/oneios/oneios_switch.sh")));
        assertTrue(Files.exists(root.resolve("data/local/tmp/oneios/oneios_return.sh")));
        assertFalse(s.ready);
        if (elfRuns) {
            assertTrue(s.notReady, s.notReady.startsWith("no iOS image set is staged"));
        } else {
            assertEquals("xnuhost is not an arm64 program", s.notReady);
        }
        assertFalse(s.notReady, s.notReady.toLowerCase().contains("oneos"));
    }

    /** A made-up image set through the script's own verbs: the facts the real one has (manifest.json, a big file, a seed). */
    private void stageImage() throws Exception {
        RootedRoot.Runner r = direct();
        assertTrue(r.run(RootedLauncher.Verb.BEGIN, Arrays.asList("image"), null, 60_000).ok());
        byte[][] files = {"{\"format\":1}".getBytes(StandardCharsets.UTF_8), new byte[100_000], "seed".getBytes(StandardCharsets.UTF_8)};
        String[] names = {"manifest.json", "os.img", "data.seed"};
        for (int i = 0; i < files.length; i++) {
            final byte[] b = files[i];
            RootedRoot.Result x = r.run(RootedLauncher.Verb.RECEIVE,
                    Arrays.asList("image", names[i], Integer.toString(b.length), sha(b), "0644"), out -> out.write(b), 60_000);
            assertTrue(names[i] + ": " + x.problem(), x.ok());
        }
        RootedRoot.Result f = r.run(RootedLauncher.Verb.FINISH, Arrays.asList("image", "3", "1", "27.0.1", "24A446"), null, 60_000);
        assertTrue(String.valueOf(f.problem()), f.ok());
    }

    @Test
    public void anImageSetAndGuestDataAlreadyOnThePhoneAreAdoptedAsTheyAre() throws Exception {
        assumeTrue(root != null);
        stage();
        Path stage = root.resolve("data/local/tmp/oneios");
        RootedRuntime.stage(makeRuntime("0.1.29-s25"), source(), direct(), QUIET);
        stageImage();
        // the guest's data (the 16 GiB Data store of the real one): never touched
        Files.createDirectories(stage.resolve("data"));
        Files.write(stage.resolve("data/data.img"), "the guest's data".getBytes(StandardCharsets.UTF_8));
        run("chmod 700 " + q(sh(stage.resolve("data"))));

        RootedStatus before = status();
        assertNotNull(before.image);
        assertEquals("27.0.1", before.image.version);
        assertEquals("24A446", before.image.build);
        if (elfRuns) {
            assertTrue(before.notReady, before.ready);
        }

        long mtime = Files.getLastModifiedTime(stage.resolve("image/os.img")).toMillis();
        Object fileKey = Files.readAttributes(stage.resolve("image/os.img"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        // a newer runtime replaces the runtime only
        RootedRuntime.stage(makeRuntime("0.1.30-s25"), source(), direct(), QUIET);
        RootedStatus after = status();
        assertEquals("0.1.30-s25", after.runtime.version);
        assertNotNull(after.image);
        assertEquals(before.image.bytes, after.image.bytes);
        assertEquals(mtime, Files.getLastModifiedTime(stage.resolve("image/os.img")).toMillis());
        assertEquals(fileKey, Files.readAttributes(stage.resolve("image/os.img"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals("the guest's data", new String(Files.readAllBytes(stage.resolve("data/data.img")), StandardCharsets.UTF_8));
        if (elfRuns) {
            assertTrue(after.notReady, after.ready);
        }
    }

    @Test
    public void aSwitchWithoutTheTickOrOnAFakeRootStartsNothing() throws Exception {
        assumeTrue(root != null);
        stage();
        RootedRuntime.stage(makeRuntime("0.1.30-s25"), source(), direct(), QUIET);
        stageImage();
        RootedRoot.Result noTick = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "0"), null, 60_000);
        assertFalse(noTick.ok());
        assertEquals("the experimental tick was not given", noTick.reply.refused);
        RootedRoot.Result fake = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1"), null, 60_000);
        assertFalse(fake.ok());
        if (elfRuns) {
            assertTrue(fake.reply.refused, fake.reply.refused.contains("nothing was started"));
        } else {
            assertEquals("xnuhost is not an arm64 program", fake.reply.refused);
        }
        RootedRoot.Result fast = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "fast"), null, 60_000);
        assertFalse(fast.ok());
        if (elfRuns) {
            assertTrue(fast.reply.refused, fast.reply.refused.contains("nothing was started"));
        } else {
            assertEquals("xnuhost is not an arm64 program", fast.reply.refused);
        }
        RootedRoot.Result half = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "half"), null, 60_000);
        assertFalse(half.ok());
        assertNotNull(half.reply.refused);
        assertTrue(half.reply.refused, half.reply.refused.contains("render"));
        assertFalse(Files.exists(root.resolve("data/local/tmp/oneios/switch.log")));
    }

    @Test
    public void aSwitchWithAReturnLimitBehavesLikeOneWithoutAndABadLimitIsAUsageRefusal() throws Exception {
        assumeTrue(root != null);
        stage();
        RootedRuntime.stage(makeRuntime("0.1.30-s25"), source(), direct(), QUIET);
        stageImage();
        RootedRoot.Result plain = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "full"), null, 60_000);
        RootedRoot.Result limited = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "full", "60"), null, 60_000);
        assertFalse(limited.ok());
        assertEquals(plain.reply.refused, limited.reply.refused);
        if (elfRuns) {
            assertTrue(limited.reply.refused, limited.reply.refused.contains("nothing was started"));
        } else {
            assertEquals("xnuhost is not an arm64 program", limited.reply.refused);
        }
        for (String ok : new String[] {"30", "600"}) {
            RootedRoot.Result edge = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "fast", ok), null, 60_000);
            assertFalse(edge.ok());
            assertFalse(edge.reply.refused, edge.reply.refused.startsWith("usage:"));
        }
        for (String bad : new String[] {"29", "601", "0", "abc", "4294967356", "-60", "6e1"}) {
            RootedRoot.Result no = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "full", bad), null, 60_000);
            assertFalse(bad, no.ok());
            assertEquals(Integer.valueOf(RootedReply.EXIT_USAGE), lastEnd.exitCode);
            assertEquals("usage: switch returnMax '" + bad + "'", no.reply.refused);
        }
        RootedRoot.Result five = direct().run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1", "full", "60", "1"), null, 60_000);
        assertFalse(five.ok());
        assertEquals(Integer.valueOf(RootedReply.EXIT_USAGE), lastEnd.exitCode);
        assertTrue(five.reply.refused, five.reply.refused.startsWith("usage: switch <versionCode> <ack> [full|fast] [returnMax]"));
        assertFalse(Files.exists(root.resolve("data/local/tmp/oneios/switch.log")));
    }

    @Test
    public void theRenderSizeGoesFromTheAppToXnuhostOnlyAsFullOrFast() throws IOException {
        String rootSh = new String(script("oneios_root.sh"), StandardCharsets.UTF_8);
        assertTrue(rootSh.contains("case \"$render\" in full|fast) ;;"));
        assertTrue(rootSh.contains("ONEIOS_ACK_EXPERIMENTAL=1 ONEIOS_RENDER=\"$render\" ONEIOS_RETURN_MAX=\"$rmax\" \"$BB\" nsenter -t 1 -m -- \"$BB\" setsid"));
        String switchSh = new String(script("oneios_switch.sh"), StandardCharsets.UTF_8);
        int from = switchSh.indexOf("    --inner)");
        int to = switchSh.indexOf("    --stop-loop)");
        assertTrue(from > 0 && to > from);
        String inner = switchSh.substring(from, to);
        assertTrue(inner.contains("--session /data/session \"$@\""));
        assertTrue(inner.contains("grep -q -e '--render full|fast'"));
        assertTrue(inner.contains("set -- --set render=fast"));
        assertEquals(Arrays.asList("full", "fast"), RootedLauncher.RENDERS);
    }

    @Test
    public void aReturnWithoutASessionDoesNothing() throws Exception {
        assumeTrue(root != null);
        stage();
        RootedRuntime.stage(makeRuntime("0.1.30-s25"), source(), direct(), QUIET);
        RootedRoot.Result r = direct().run(RootedLauncher.Verb.RETURN, new ArrayList<String>(), null, 60_000);
        assertTrue(String.valueOf(r.problem()), r.ok());
        assertEquals("return nothing", r.reply.ok);
    }

    @Test
    public void theLastSessionsOutcomeAndLogsAreReadBack() throws Exception {
        assumeTrue(root != null);
        stage();
        Path stage = root.resolve("data/local/tmp/oneios");
        Files.write(stage.resolve("return.outcome"), "inplace 1763160000 5b1a3c9e\n".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(stage.resolve("session"));
        Files.createDirectories(stage.resolve("logs"));
        run("chmod 700 " + q(sh(stage.resolve("session"))) + " " + q(sh(stage.resolve("logs"))));
        String log = "[   0.010] xnuhost I xnuhost: session ABI 1\n[   9.000] guest panic(cpu 1 caller 0xfffffff00b322674): Kernel data abort\n"
                + "[   9.500] xnuhost I stopping: the guest panicked (reason 3, code 0)\n[   9.600] xnuhost I exit 4\n";
        Files.write(stage.resolve("session/xnuhost.log"), log.getBytes(StandardCharsets.UTF_8));
        Files.write(stage.resolve("logs/xnuhost-41.log"), "[   0.010] xnuhost I xnuhost: session ABI 1\n".getBytes(StandardCharsets.UTF_8));
        Files.write(stage.resolve("switch.log"), "=== rooted-mode switch 2026-11-15 ===\n".getBytes(StandardCharsets.UTF_8));

        RootedStatus s = status();
        assertEquals("inplace", s.lastReturn);
        assertEquals(1763160000L, s.lastReturnAt);

        RootedRoot.Result r = direct().run(RootedLauncher.Verb.LOGS, new ArrayList<String>(), null, 60_000);
        assertTrue(String.valueOf(r.problem()), r.ok());
        List<RootedLogs.Entry> logs = RootedLogs.parse(r.reply.results, r.reply.rows);
        List<String> ids = new ArrayList<>();
        for (RootedLogs.Entry e : logs) {
            ids.add(e.id);
        }
        assertEquals(Arrays.asList("session", "xnuhost-41", "switch"), ids);
        assertEquals("iOS stopped: kernel panic: Kernel data abort", RootedLogs.ending(logs.get(0).lines));
        assertTrue(logs.get(0).size > 100);

        RootedRoot.Result c = direct().run(RootedLauncher.Verb.LOGFILE, Arrays.asList("session", "0", "4096"), null, 60_000);
        assertTrue(String.valueOf(c.problem()), c.ok());
        RootedLogs.Chunk chunk = RootedLogs.chunk(c.reply.results, c.reply.rows);
        assertNotNull(chunk);
        assertEquals(4, chunk.lines.size());
        assertTrue(chunk.lines.get(0).contains("session ABI 1"));
    }

    // -- the boot screen

    @Test
    public void theLogoIsAWebpWithAlphaAndSmall() throws IOException {
        byte[] b = Files.readAllBytes(new File(assetsDir(), "bootlogo.webp").toPath());
        assertEquals("RIFF", new String(b, 0, 4, StandardCharsets.US_ASCII));
        assertEquals("WEBP", new String(b, 8, 4, StandardCharsets.US_ASCII));
        assertEquals("VP8X", new String(b, 12, 4, StandardCharsets.US_ASCII));
        assertTrue("alpha flag", (b[20] & 0x10) != 0);
        assertTrue("size " + b.length, b.length > 1000 && b.length < 200_000);
        assertEquals(600, 1 + ((b[24] & 0xff) | (b[25] & 0xff) << 8 | (b[26] & 0xff) << 16));
    }

    @Test
    public void theRendererTheScriptStartsIsInTheApp() throws IOException {
        String switchSh = new String(script("oneios_switch.sh"), StandardCharsets.UTF_8);
        String cls = RootedBootScreen.class.getName();
        assertEquals("com.asoft.ios.RootedBootScreen", cls);
        assertTrue(switchSh.contains(cls));
        assertTrue(switchSh.contains("app_process /system/bin") || switchSh.contains("\"$ap\" /system/bin"));
        // the renderer reads its logo from this entry of the apk, which the build puts there
        assertEquals("assets/rooted/bootlogo.webp", RootedBootScreen.LOGO);
        assertTrue(new File(assetsDir(), "bootlogo.webp").isFile());
    }

    @Test
    public void theRootScriptTakesTheApkPathOfThisAppAndNothingElse() throws Exception {
        assumeTrue(root != null);
        stage();
        Path bin = root.resolve("data/local/tmp/oneios/bin");
        Files.createDirectories(bin);
        run("chmod 700 " + q(sh(bin)));
        RootedRoot.Runner r = direct();
        String good = "/data/app/~~Zx9-aB_cD==/com.asoft.ios.dev-qW3rT_yU==/base.apk\n";
        RootedRoot.Result ok = stagePath(r, good);
        assertTrue(String.valueOf(ok.problem()), ok.ok());
        assertEquals(good, new String(Files.readAllBytes(bin.resolve("rooted_boot.path")), StandardCharsets.UTF_8));
        for (String bad : new String[] {"/data/app/x/com.evil.app/base.apk\n", "/data/local/tmp/com.asoft.ios/base.apk\n",
            "/data/app/../../tmp/com.asoft.ios/base.apk\n", "/data/app/a b/com.asoft.ios/base.apk\n", "/data/app/x/com.asoft.ios/base.apk;reboot\n",
            "\n"}) {
            RootedRoot.Result no = stagePath(r, bad);
            assertFalse(bad, no.ok());
            assertNotNull(no.reply.refused);
            assertFalse("a refused path is not left in the stage: " + bad, Files.exists(bin.resolve("rooted_boot.path")));
            // put the good one back for the next try
            assertTrue(stagePath(r, good).ok());
        }
    }

    // -- the development helper (asoft_dev.sh), on the fake root

    private static final String DEV_APK = "/data/app/~~t1-aB==/com.asoft.ios.dev-q9==/base.apk";

    private static String devText() throws IOException {
        return new String(script("asoft_dev.sh"), StandardCharsets.UTF_8);
    }

    /** What the helper runs, as `su -c` would get it: the fake root's environment, then the text RootedDev.command gives. */
    private RootedRoot.Result runDev(String exports, String text) throws IOException {
        Path f = root.resolve("dev-" + System.nanoTime() + ".sh");
        Files.write(f, (exports + text).getBytes(StandardCharsets.UTF_8));
        RootedReply reply = new RootedReply();
        RootedShell.End end = new RootedShell("sh " + q(sh(f)), SH).run(null, reply::accept, () -> 60_000, 120_000);
        lastEnd = end;
        return new RootedRoot.Result(reply, end);
    }

    private String devExports(Path fakeBin) {
        return "export ONEIOS_TEST_ROOT=" + q(sh(root)) + "\n" + (fakeBin == null ? "" : "export PATH=" + q(sh(fakeBin)) + ":\"$PATH\"\n");
    }

    /** A stand-in for app_process: it says what it was given, as the real one's class would say what it did. */
    private Path standIn() throws IOException {
        Path bin = root.resolve("fakebin");
        Files.createDirectories(bin);
        Files.write(bin.resolve("app_process"), ("#!/bin/sh\necho \"CLASSPATH=$CLASSPATH\" >&2\necho \"ARGS $*\" >&2\n"
                + "echo \"rooted-bootscreen: first frame after 5 ms\" >&2\n").getBytes(StandardCharsets.UTF_8));
        run("chmod 755 " + q(sh(bin.resolve("app_process"))));
        return bin;
    }

    private void devApk() throws IOException {
        Path apk = root.resolve(DEV_APK.substring(1));
        Files.createDirectories(apk.getParent());
        Files.write(apk, "not really an apk".getBytes(StandardCharsets.UTF_8));
    }

    private static String devWords(String apk, String seconds) {
        return "set -- 'bootscreen' '" + apk + "' '" + seconds + "'\n";
    }

    @Test
    public void theDevScriptShowsTheBootScreenByItselfThroughTheAppProcess() throws Exception {
        assumeTrue(root != null);
        assumeTrue(!shellOut("id -u").equals("0"));
        devApk();
        Path bin = standIn();
        RootedRoot.Result r = runDev(devExports(bin),
                RootedDev.command(script("asoft_dev.sh"), "bootscreen", Arrays.asList(DEV_APK, "10")));
        assertTrue(r.reply.refused + " " + r.reply.log, r.ok());
        assertEquals("bootscreen", r.reply.ok);
        assertEquals(Arrays.asList("Showing the boot screen for 10 s"), r.reply.steps);
        String t = sh(root);
        assertEquals(Arrays.asList("CLASSPATH=" + t + DEV_APK,
                "ARGS /system/bin com.asoft.ios.RootedBootScreen " + t + DEV_APK + " " + t + "/data/local/tmp/oneios 10 alone",
                "rooted-bootscreen: first frame after 5 ms"), r.reply.rows);
        assertEquals("The boot screen was shown for 10 s (first frame after 5 ms).", RootedDev.bootScreenSummary(r.reply.rows, 10));
        assertFalse("it writes no file", Files.exists(root.resolve("data/local/tmp/oneios")));
    }

    @Test
    public void theDevScriptRefusesWhatIsNotThisAppsApkOrAFileOrTheSecondsOrAnOpenSession() throws Exception {
        assumeTrue(root != null);
        assumeTrue(!shellOut("id -u").equals("0"));
        Path bin = standIn();
        String ex = devExports(bin);
        String body = devText();
        // not this app's apk, or not a plain path: a usage refusal, exit 3
        for (String bad : new String[] {"/data/app/x/com.evil.app/base.apk", "/data/local/tmp/com.asoft.ios/base.apk",
            "/data/app/../../tmp/com.asoft.ios/base.apk", "/data/app/a b/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios/base.apk;reboot", ""}) {
            RootedRoot.Result no = runDev(ex, devWords(bad, "30") + body);
            assertFalse(bad, no.ok());
            assertEquals(bad, Integer.valueOf(RootedReply.EXIT_USAGE), lastEnd.exitCode);
            assertTrue(no.reply.refused, no.reply.refused.startsWith("usage:"));
        }
        // the seconds
        devApk();
        for (String bad : new String[] {"9", "61", "0", "abc", "090", ""}) {
            RootedRoot.Result no = runDev(ex, devWords(DEV_APK, bad) + body);
            assertFalse(bad, no.ok());
            assertEquals(bad, Integer.valueOf(RootedReply.EXIT_USAGE), lastEnd.exitCode);
            assertTrue(no.reply.refused, no.reply.refused.startsWith("usage:"));
        }
        // a word that is not the verb, and one argument too many
        assertEquals(Integer.valueOf(RootedReply.EXIT_USAGE),
                runDev(ex, "set -- 'reboot' '" + DEV_APK + "' '30'\n" + body).end.exitCode);
        assertEquals(Integer.valueOf(RootedReply.EXIT_USAGE),
                runDev(ex, devWords(DEV_APK, "30").replace("'30'", "'30' '30'") + body).end.exitCode);
        // the right shape, no such file
        Files.delete(root.resolve(DEV_APK.substring(1)));
        RootedRoot.Result gone = runDev(ex, devWords(DEV_APK, "30") + body);
        assertFalse(gone.ok());
        assertEquals(Integer.valueOf(RootedReply.EXIT_REFUSED), lastEnd.exitCode);
        assertTrue(gone.reply.refused, gone.reply.refused.contains("is not a plain file"));
        // a link is not a plain file
        devApk();
        Path real = root.resolve("real.apk");
        Files.move(root.resolve(DEV_APK.substring(1)), real);
        if (new ProcessBuilder("sh", "-c", "ln -s " + q(sh(real)) + " " + q(sh(root.resolve(DEV_APK.substring(1))))).start().waitFor() == 0
                && Files.isSymbolicLink(root.resolve(DEV_APK.substring(1)))) {
            RootedRoot.Result link = runDev(ex, devWords(DEV_APK, "30") + body);
            assertFalse(link.ok());
            assertTrue(link.reply.refused, link.reply.refused.contains("is not a plain file"));
            Files.delete(root.resolve(DEV_APK.substring(1)));
        }
        Files.deleteIfExists(root.resolve(DEV_APK.substring(1)));
        Files.move(real, root.resolve(DEV_APK.substring(1)));
        // an open session of this boot owns the display
        Path ctl = root.resolve("data/local/tmp/oneios/control");
        Files.createDirectories(ctl);
        Files.createDirectories(root.resolve("proc/sys/kernel/random"));
        Files.write(root.resolve("proc/sys/kernel/random/boot_id"), "11111111-2222-3333-4444-555555555555\n".getBytes(StandardCharsets.UTF_8));
        Files.write(ctl.resolve("boot"), "11111111-2222-3333-4444-555555555555\n".getBytes(StandardCharsets.UTF_8));
        for (String open : new String[] {"starting", "running", "returning"}) {
            Files.write(ctl.resolve("state"), (open + "\n").getBytes(StandardCharsets.UTF_8));
            RootedRoot.Result busy = runDev(ex, devWords(DEV_APK, "30") + body);
            assertFalse(open, busy.ok());
            assertEquals(Integer.valueOf(RootedReply.EXIT_REFUSED), lastEnd.exitCode);
            assertTrue(busy.reply.refused, busy.reply.refused.contains("session is open"));
            assertTrue("nothing was started", busy.reply.rows.isEmpty());
        }
        // a finished session, or one of another boot, does not
        Files.write(ctl.resolve("state"), "returned\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(runDev(ex, devWords(DEV_APK, "30") + body).ok());
        Files.write(ctl.resolve("state"), "running\n".getBytes(StandardCharsets.UTF_8));
        Files.write(ctl.resolve("boot"), "99999999-2222-3333-4444-555555555555\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(runDev(ex, devWords(DEV_APK, "30") + body).ok());
    }

    @Test
    public void theDevScriptRefusesWithoutAnAppProcess() throws Exception {
        assumeTrue(root != null);
        assumeTrue(!shellOut("id -u").equals("0"));
        // a machine that is not a phone has none; where one is found on the path this check cannot be made
        assumeTrue(shellOut("command -v app_process").isEmpty());
        devApk();
        RootedRoot.Result r = runDev(devExports(null), RootedDev.command(script("asoft_dev.sh"), "bootscreen", Arrays.asList(DEV_APK, "10")));
        assertFalse(r.ok());
        assertEquals(Integer.valueOf(RootedReply.EXIT_REFUSED), lastEnd.exitCode);
        assertTrue(r.reply.refused, r.reply.refused.contains("no app_process"));
    }

    @Test
    public void theDevScriptNeedsATestRootThatIsNeverRoot() throws IOException {
        String t = devText();
        assertTrue(t.contains("ONEIOS_TEST_ROOT is for tests, never as root"));
        assertTrue(t.startsWith("#!/system/bin/sh\n"));
    }

    @Test
    public void theRendererTheDevScriptStartsIsInTheApp() throws IOException {
        String t = devText();
        assertTrue(t.contains(RootedBootScreen.class.getName()));
        assertTrue(t.contains("/system/bin " + RootedBootScreen.class.getName() + " \"$T$apk\" \"$STAGE\" \"$secs\" alone"));
        assertEquals("com.asoft.ios.RootedBootScreen", RootedBootScreen.class.getName());
        assertTrue(t.contains("CLASSPATH=\"$T$apk\""));
    }

    /** A script body run from a file: a Windows command line mangles a script's quotes on the way to sh. */
    private String runScript(String body) throws IOException {
        Path f = root.resolve("run-" + System.nanoTime() + ".sh");
        Files.write(f, body.getBytes(StandardCharsets.UTF_8));
        return shellOut("sh " + q(sh(f)));
    }

    private static RootedRoot.Result stagePath(RootedRoot.Runner r, String content) {
        final byte[] b = content.getBytes(StandardCharsets.UTF_8);
        return r.run(RootedLauncher.Verb.SCRIPT, Arrays.asList("rooted_boot.path", Integer.toString(Math.max(1, b.length)), sha(b)),
                out -> out.write(b), 60_000);
    }

    /** bootscreen_begin as the switch script has it, in a shell, with a stage that cannot start anything: every way out is a line and a 0. */
    @Test
    public void theSwitchStartsNoBootScreenFromAnythingButAnApkOfThisApp() throws Exception {
        assumeTrue(root != null);
        String text = new String(script("oneios_switch.sh"), StandardCharsets.UTF_8);
        int from = text.indexOf("bootscreen_begin() {");
        int to = text.indexOf("\n}\n", from) + 3;
        assertTrue(from > 0 && to > from);
        Path fn = root.resolve("bootscreen_begin.sh");
        Files.write(fn, text.substring(from, to).getBytes(StandardCharsets.UTF_8));
        Path stage = root.resolve("stage");
        Files.createDirectories(stage.resolve("bin"));
        Files.createDirectories(stage.resolve("control"));
        String env = "STAGE=" + q(sh(stage)) + "; CTL=" + q(sh(stage.resolve("control"))) + "; BB=/nonexistent/busybox; "
                + "root_only() { return 0; }; . " + q(sh(fn)) + "; bootscreen_begin; echo \"rc=$?\"";
        // no pointer file
        String none = runScript(env);
        assertTrue(none, none.contains("is not staged or not root's"));
        assertTrue(none, none.endsWith("rc=0"));
        for (String[] c : new String[][] {
            {"/data/app/x/com.evil.app/base.apk", "is not an apk of this app"},
            {"/data/app/../etc/com.asoft.ios/base.apk", "is not a plain path"},
            {"/data/app/x/com.asoft.ios/base.apk", "is not there"},   // the right shape, no such file on this machine
        }) {
            Files.write(stage.resolve("bin/rooted_boot.path"), (c[0] + "\n").getBytes(StandardCharsets.UTF_8));
            String out = runScript(env);
            assertTrue(out, out.contains(c[1]));
            assertTrue(out, out.endsWith("rc=0"));
        }
        assertFalse("nothing was started or written for a refusal", Files.exists(stage.resolve("control/bootscreen.pid")));
        // and where it is switched off
        String off = runScript("ONEIOS_BOOTSCREEN=0; " + env);
        assertTrue(off, off.contains("Boot screen: off"));
    }

    // -- the launcher, through the shell

    @Test
    public void theLauncherInstallsThePinnedScriptAndRunsItsVerbs() throws Exception {
        assumeTrue(root != null);
        String id = shellOut("id -u") + ":" + shellOut("id -g");
        assumeTrue("chown to oneself must work here", chownWorks(id));
        Files.createDirectories(root.resolve("data/local/tmp"));
        Files.createDirectories(root.resolve("proc/1"));
        Files.createDirectories(root.resolve("proc/self"));
        byte[] mi = "1 0 0:1 / / rw - rootfs rootfs rw\n".getBytes(StandardCharsets.UTF_8);
        Files.write(root.resolve("proc/1/mountinfo"), mi);
        Files.write(root.resolve("proc/self/mountinfo"), mi);
        String stagePath = sh(root.resolve("data/local/tmp/oneios"));
        RootedLauncher.Layout layout = new RootedLauncher.Layout(stagePath, "/bin/sh", sh(root.resolve("proc")), shellOut("id -u"), id);
        byte[] script = script("oneios_root.sh");
        RootedRoot launcher = new RootedRoot(script, Arrays.asList("sh", "-c"), layout);
        // the fake root's environment for the script the launcher exec's
        RootedRoot.Runner viaLauncher = (verb, args, feed, silence) -> {
            // a file, not an argument: a Windows command line mangles a script's quotes on the way to sh
            String text = "export ONEIOS_TEST_ROOT=" + q(sh(root)) + "\n" + RootedLauncher.launcher(verb, args, launcher.scriptSha256(),
                    script.length, layout);
            Path file = root.resolve("launcher-" + System.nanoTime() + ".sh");
            try {
                Files.write(file, text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            RootedReply reply = new RootedReply();
            RootedShell.End end = new RootedShell("sh " + q(sh(file)), SH).run(verb.stdin == RootedLauncher.Stdin.SCRIPT ? out -> out.write(script) : feed,
                    reply::accept, () -> 60_000, 120_000);
            return new RootedRoot.Result(reply, end);
        };
        // no stage at all: the answer is made up without making one
        RootedRoot.Result none = viaLauncher.run(RootedLauncher.Verb.STATUS, new ArrayList<String>(), null, 0);
        assertTrue(String.valueOf(none.problem()), none.ok());
        assertEquals(Arrays.asList("stage none"), none.reply.results);
        assertFalse(Files.exists(root.resolve("data/local/tmp/oneios")));
        // begin installs the script (the stage and its bin are made root's), the script then runs
        RootedRoot.Result begin = viaLauncher.run(RootedLauncher.Verb.BEGIN, Arrays.asList("runtime"), null, 0);
        assertTrue(String.valueOf(begin.problem()), begin.ok());
        File installed = root.resolve("data/local/tmp/oneios/bin/oneios_root.sh").toFile();
        assertTrue(installed.isFile());
        assertEquals(launcher.scriptSha256(), sha(Files.readAllBytes(installed.toPath())));
        // a verb that may not install refuses when the script on the phone is not the app's
        Files.write(installed.toPath(), "#!/system/bin/sh\necho @@OK pretend\n".getBytes(StandardCharsets.UTF_8));
        RootedRoot.Result swapped = viaLauncher.run(RootedLauncher.Verb.SWITCH, Arrays.asList("8", "1"), null, 0);
        assertFalse(swapped.ok());
        assertTrue(swapped.reply.refused, swapped.reply.refused.contains("root script is not in the stage, or it changed"));
        // status may install it again
        RootedRoot.Result again = viaLauncher.run(RootedLauncher.Verb.STATUS, new ArrayList<String>(), null, 0);
        assertTrue(String.valueOf(again.problem()), again.ok());
        assertEquals(launcher.scriptSha256(), sha(Files.readAllBytes(installed.toPath())));
    }

    private static String shellOut(String cmd) throws IOException {
        try {
            Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            String o = new String(RootedRoot.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
            p.waitFor();
            return o;
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    private boolean chownWorks(String owner) throws IOException {
        Path probe = Files.createTempDirectory(root, "own");
        try {
            Process p = new ProcessBuilder("sh", "-c", "chown " + owner + " " + q(sh(probe)) + " && chmod 0700 " + q(sh(probe))).start();
            p.getInputStream().close();
            return p.waitFor() == 0;
        } catch (InterruptedException e) {
            return false;
        }
    }

    // -- the runner itself

    @Test
    public void theShellFeedsStdinAndReadsLinesAndTheExitCode() {
        assumeTrue(root != null);
        List<String> lines = new ArrayList<>();
        RootedShell.End end = new RootedShell("cat; echo '@@OK done'", SH).run(out -> out.write("@@RESULT fed 1\nplain\n".getBytes(StandardCharsets.UTF_8)),
                lines::add, () -> 20_000, 60_000);
        assertEquals(Integer.valueOf(0), end.exitCode);
        assertEquals(Arrays.asList("@@RESULT fed 1", "plain", "@@OK done"), lines);
        assertEquals(21, end.written);
        assertNull(end.error);
        assertFalse(end.killed);
    }

    @Test
    public void aFeedThatFailsEndsTheShellSoRootNeverTakesAShortFileForAWholeOne() {
        assumeTrue(root != null);
        RootedShell.End end = new RootedShell("exec sleep 30", SH).run(out -> {
            out.write("partial".getBytes(StandardCharsets.UTF_8));
            throw new IOException("the asset ended");
        }, line -> {}, () -> 20_000, 60_000);
        assertNull(end.exitCode);
        assertTrue(end.killed);
        assertNotNull(end.error);
        assertTrue(end.error, end.error.contains("the asset ended"));
    }

    @Test
    public void aShellThatSaysNothingForTooLongIsEnded() {
        assumeTrue(root != null);
        RootedShell.End end = new RootedShell("exec sleep 3", SH).run(null, l -> {}, () -> 600, 60_000);
        assertTrue(end.killed);
        assertNull(end.exitCode);
    }

    @Test
    public void aCancelledShellNeverStarts() {
        RootedShell s = new RootedShell("echo '@@OK never'", SH);
        s.cancel();
        RootedShell.End end = s.run(null, l -> org.junit.Assert.fail("it ran"), () -> 1000, 1000);
        assertTrue(end.cancelled);
        assertNull(end.exitCode);
    }
}

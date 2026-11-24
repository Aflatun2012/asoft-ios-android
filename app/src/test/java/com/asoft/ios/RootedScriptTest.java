package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The scripts and the launcher text as they are in the APK: LF text that nothing in names the other app, the supported
 * phones that the session script lists and the app mirrors, and, where a POSIX shell with real file modes is on the
 * machine, the real launcher and root script run against a folder that stands for / (ASOFT_TEST_ROOT: never as root, no
 * session is started), their answers read back through the parsers the screen uses. The scripts' own behaviour is the
 * business of their own suite (RootedShSuiteTest); this class checks the Java side against them. Without a usable shell
 * those tests are skipped (Git's sh on Windows has no POSIX modes).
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

    private static final String[] SCRIPTS = {"asoft_root.sh", "asoft_session.sh", "asoft_return.sh", "asoft_dev.sh"};

    private static byte[] script(String name) throws IOException {
        return Files.readAllBytes(new File(assetsDir(), name).toPath());
    }

    private static String text(String name) throws IOException {
        return new String(script(name), StandardCharsets.UTF_8);
    }

    // -- no shell needed

    @Test
    public void theScriptsAreLfTextForAndroidsShell() throws IOException {
        for (String n : SCRIPTS) {
            byte[] b = script(n);
            for (byte x : b) {
                assertTrue(n + " has a CR: a CRLF checkout cannot run under Android's sh", x != '\r');
            }
            assertNull(n, RootedRoot.scriptProblem(b));
            assertTrue(n, b.length < 200_000);
            String t = new String(b, StandardCharsets.UTF_8);
            assertTrue(n + " must start with #!/system/bin/sh and an LF", t.startsWith("#!/system/bin/sh\n"));
            assertEquals(n + " has one first line of that text", 0, t.indexOf("#!/system/bin/sh\n"));
            assertTrue(n + " ends with an LF", t.endsWith("\n"));
        }
    }

    @Test
    public void theLauncherTemplateIsLfCommandTextWithItsPlaceholders() throws IOException {
        byte[] b = script("asoft_launcher.sh.in");
        for (byte x : b) {
            assertTrue("the template has a CR", x != '\r');
        }
        String t = new String(b, StandardCharsets.UTF_8);
        assertFalse("a command text, not a file: no #! line", t.startsWith("#!"));
        assertTrue(t.endsWith("\n"));
        for (String p : new String[] {"@STAGE@", "@SH@", "@PROC@", "@UID@", "@OWNER@", "@SHA256@", "@BYTES@", "@ARGS@"}) {
            assertTrue(p, t.contains(p));
        }
        // the app can fill it in for a verb
        String filled = RootedLauncher.launcher(t, RootedLauncher.Verb.STATUS, new ArrayList<String>(),
                RootedRoot.sha256(script("asoft_root.sh")), script("asoft_root.sh").length, RootedLauncher.Layout.PHONE);
        assertTrue(filled.contains("'status'"));
        assertFalse(Pattern.compile("@[A-Z0-9]+@").matcher(filled).find());
    }

    @Test
    public void aCrlfScriptIsRefusedAndNeverPinned() {
        byte[] crlf = "#!/system/bin/sh\r\necho hi\r\n".getBytes(StandardCharsets.UTF_8);
        assertNotNull(RootedRoot.scriptProblem(crlf));
        assertTrue(RootedRoot.scriptProblem(crlf).contains("CRLF"));
        try {
            new RootedRoot(crlf, "template", Arrays.asList("su", "-c"), RootedLauncher.Layout.PHONE);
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
            if (!f.getName().endsWith(".webp")) {
                files.add(f);
            }
        }
        File java = new File(assetsDir(), "../../java/com/asoft/ios");
        for (File f : java.listFiles()) {
            if (f.getName().startsWith("Rooted") || f.getName().equals("RootDetect.java")
                    || f.getName().equals("MainActivity.java")) {
                files.add(f);
            }
        }
        files.add(new File(assetsDir(), "../../AndroidManifest.xml"));
        // the credit comments say "OneOS" in prose (ROOTED-MODE-CREDITS.md); the package, its app's parts, its boot screen and the
        // names of the three old scripts are not named
        Pattern bad = Pattern.compile("fahadali|com\\.fahadali|oneos_boot|OneOSBootStatus|boot_status\\.sh|oneos_root\\.sh|oneos_switch\\.sh"
                + "|oneios_root\\.sh|oneios_switch\\.sh|oneios_return\\.sh|guest_prepare|OneOS app|OneOS's app|OneOS app's");
        for (File f : files) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertFalse(f.getName() + " names the other app", bad.matcher(text).find());
        }
    }

    @Test
    public void theManifestQueriesListTheRootManagersRootDetectLooksFor() throws IOException {
        String manifest = new String(Files.readAllBytes(new File(assetsDir(), "../../AndroidManifest.xml").toPath()),
                StandardCharsets.UTF_8);
        int from = manifest.indexOf("<queries>");
        int to = manifest.indexOf("</queries>");
        assertTrue(from >= 0 && to > from);
        java.util.regex.Matcher m = Pattern.compile("<package android:name=\"([^\"]+)\"").matcher(manifest.substring(from, to));
        List<String> listed = new ArrayList<>();
        while (m.find()) {
            listed.add(m.group(1));
        }
        assertEquals(Arrays.asList(RootDetect.MANAGER_APPS), listed);
    }

    @Test
    public void thePhonesTheSessionScriptListsAreTheOnesTheAppOffers() throws IOException {
        String t = text("asoft_session.sh");
        int from = t.indexOf("# DEVICES-BEGIN");
        int to = t.indexOf("# DEVICES-END");
        assertTrue("asoft_session.sh has no DEVICES-BEGIN / DEVICES-END block", from >= 0 && to > from);
        List<String> block = new ArrayList<>();
        for (String line : t.substring(t.indexOf('\n', from) + 1, to).split("\n")) {
            String l = line.trim();
            if (!l.isEmpty() && !l.startsWith("#")) {
                block.add(l);
            }
        }
        // the list comes from the port files (ports/device/*/*/port.toml, read the way the app reads them); a port that
        // is added or changed there needs this block changed to the same lines
        PortCatalog ports = PortCatalog.builtin();
        assertEquals(ports.problems.toString(), 0, ports.problems.size());
        assertEquals("the block between DEVICES-BEGIN and DEVICES-END must be the port files' phones", ports.devicesBlock(), block);
        // and the app's gate says yes to exactly those
        for (PortFile port : ports.ports) {
            for (String prefix : port.modelPrefixes) {
                assertNull(RootedDevice.whyNot(new RootedDevice.Phone(prefix + "B", port.device, port.soc)));
                assertNotNull(RootedDevice.whyNot(new RootedDevice.Phone(prefix + "B", port.device, "SM0000")));
                assertNotNull(RootedDevice.whyNot(new RootedDevice.Phone(prefix + "B", "other", port.soc)));
            }
        }
        // the block is nowhere else in the scripts
        for (String n : new String[] {"asoft_root.sh", "asoft_return.sh", "asoft_dev.sh"}) {
            assertFalse(n, text(n).contains("DEVICES-BEGIN"));
        }
    }

    // -- a shell, and a folder that stands for /

    private static final List<String> SH = Arrays.asList("sh", "-c");
    private Path root;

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
    }

    @After
    public void cleanUp() throws IOException {
        if (root != null && Files.exists(root)) {
            try (java.util.stream.Stream<Path> s = Files.walk(root)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private RootedShell.Outcome lastEnd;

    private static void run(String cmd) throws IOException {
        try {
            Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            byte[] out = RootedRoot.readAll(p.getInputStream());
            assertEquals(new String(out, StandardCharsets.UTF_8), 0, p.waitFor());
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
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

    /** A shell with real modes, owners and chown-to-oneself: what the launcher's ownership rule (R-2.1) reads. */
    private boolean posixModes() throws IOException {
        if (root == null || shellOut("id -u").equals("0")) {
            return false;
        }
        Path probe = Files.createTempDirectory(root, "probe");
        String p = q(sh(probe));
        String id = shellOut("id -u") + ":" + shellOut("id -g");
        return shellOut("chmod 0700 " + p + " && chown " + id + " " + p + " && stat -c %A " + p).equals("drwx------")
                && shellOut("chmod 0777 " + p + " && stat -c %A " + p).equals("drwxrwxrwx");
    }

    // -- the launcher and the root script, through the app's own RootedRoot

    private static final String APK = "/data/app/~~x==/com.asoft.ios-y==/base.apk";

    private Path stage() {
        return root.resolve("data/adb/asoft-ios");
    }

    private Path set() {
        return root.resolve("data/local/tmp/oneios");
    }

    /** The folders and fakes a status needs; nothing of the stage or the set. */
    private void launcherPhone() throws IOException {
        assumeTrue("needs a shell with POSIX modes, and not as root", posixModes());
        for (String d : new String[] {"bin", "proc/1", "proc/self", "proc/sys/kernel/random", "data/local/tmp", "data/adb", ".asoft"}) {
            Files.createDirectories(root.resolve(d));
        }
        // the stage's parent is root's alone on a phone (R-2.3): the launcher refuses anything else
        run("chmod 0700 " + q(sh(root.resolve("data/adb"))));
        byte[] mi = "22 1 0:19 / / rw - ext4 /dev/root rw\n".getBytes(StandardCharsets.UTF_8);
        Files.write(root.resolve("proc/1/mountinfo"), mi);
        Files.write(root.resolve("proc/self/mountinfo"), mi);
        Files.write(root.resolve(".asoft/trace"), new byte[0]);
        Files.write(root.resolve("bin/getprop"), ("#!/bin/sh\ncase $1 in\n  ro.product.model) echo SM-S938B ;;\n"
                + "  ro.product.device) echo pa3q ;;\n  ro.soc.model) echo SM8750 ;;\n  *) echo ;;\nesac\n").getBytes(StandardCharsets.UTF_8));
        run("chmod 755 " + q(sh(root.resolve("bin/getprop"))));
    }

    /** The app's side: the real script and template, run through `sh -c` on the fake root. */
    private RootedRoot app() throws IOException {
        String uid = shellOut("id -u");
        RootedLauncher.Layout layout = new RootedLauncher.Layout(sh(stage()), "/bin/sh", sh(root.resolve("proc")), uid,
                uid + ":" + shellOut("id -g"));
        return new RootedRoot(script("asoft_root.sh"), text("asoft_launcher.sh.in"),
                Arrays.asList("env", "ASOFT_TEST_ROOT=" + sh(root), "ASOFT_TEST_SH=/bin/sh", "sh", "-c"), layout);
    }

    private static RootedRoot.Result verb(RootedRoot r, RootedLauncher.Verb v, String... args) {
        return r.run(v, Arrays.asList(args), null, 60_000);
    }

    private static RootedRoot.Result put(RootedRoot r, String name, byte[] data) {
        return r.run(RootedLauncher.Verb.PUT, Arrays.asList(name, Integer.toString(data.length), RootedRoot.sha256(data)),
                out -> out.write(data), 60_000);
    }

    private static RootedStatus status(RootedRoot r) {
        RootedRoot.Result s = verb(r, RootedLauncher.Verb.STATUS);
        assertTrue(String.valueOf(s.problem()), s.ok());
        return RootedStatus.parse(s.reply.results, s.reply.rows);
    }

    /** This build's files as the job puts them: name to bytes. */
    private static Map<String, byte[]> mineFiles() throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put(RootedLauncher.SESSION_SCRIPT, script(RootedLauncher.SESSION_SCRIPT));
        m.put(RootedLauncher.RETURN_SCRIPT, script(RootedLauncher.RETURN_SCRIPT));
        m.put(RootedLauncher.BOOT_PATH, (APK + "\n").getBytes(StandardCharsets.UTF_8));
        return m;
    }

    private static Map<String, String> hashes(Map<String, byte[]> files) {
        Map<String, String> h = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            h.put(e.getKey(), RootedRoot.sha256(e.getValue()));
        }
        return h;
    }

    private void writeSet(String runtimeJson, String manifestJson) throws IOException {
        Files.createDirectories(set().resolve("runtime"));
        Files.createDirectories(set().resolve("image"));
        run("chmod 700 " + q(sh(set())) + " " + q(sh(set().resolve("runtime"))) + " " + q(sh(set().resolve("image"))));
        if (runtimeJson != null) {
            Files.write(set().resolve("runtime/runtime.json"), runtimeJson.getBytes(StandardCharsets.UTF_8));
            run("chmod 600 " + q(sh(set().resolve("runtime/runtime.json"))));
        }
        if (manifestJson != null) {
            Files.write(set().resolve("image/manifest.json"), manifestJson.getBytes(StandardCharsets.UTF_8));
            run("chmod 600 " + q(sh(set().resolve("image/manifest.json"))));
        }
    }

    @Test
    public void statusOnNothingSaysStageNoneAndMakesNothing() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        RootedRoot.Result r = verb(app, RootedLauncher.Verb.STATUS);
        assertTrue(String.valueOf(r.problem()), r.ok());
        assertEquals(Arrays.asList("stage none"), r.reply.results);
        assertFalse("nothing was made", Files.exists(stage()));
        RootedStatus st = RootedStatus.parse(r.reply.results, r.reply.rows);
        assertTrue(st.answered);
        assertFalse(st.stagePresent);
        // nothing else but status may install, and without a stage the other verbs are refused
        RootedRoot.Result logs = verb(app, RootedLauncher.Verb.LOGS);
        assertFalse(logs.ok());
        assertNotNull(logs.reply.refusedText);
        assertFalse(Files.exists(stage()));
    }

    @Test
    public void setupInstallsTheRootScriptAndStatusParsesWithTheScriptHashes() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        RootedRoot.Result setup = verb(app, RootedLauncher.Verb.SETUP);
        assertTrue(String.valueOf(setup.problem()), setup.ok());
        assertEquals(Arrays.asList("stage present"), setup.reply.results);
        Path installed = stage().resolve("bin/asoft_root.sh");
        assertEquals(app.scriptSha256(), RootedRoot.sha256(Files.readAllBytes(installed)));
        assertTrue(Files.isDirectory(stage().resolve("logs")));
        assertTrue(Files.isDirectory(stage().resolve("view")));
        RootedStatus st = status(app);
        assertTrue(st.stagePresent);
        assertEquals("SM-S938B", st.model);
        assertEquals("pa3q", st.device);
        assertEquals("SM8750", st.soc);
        assertTrue("no script is in the stage yet", st.scripts.isEmpty());
        assertEquals(Arrays.asList("asoft_session.sh", "asoft_return.sh", "boot.path"), st.scriptsToPut(hashes(mineFiles())));
        assertFalse(st.sessionOpen);
        assertTrue(st.sessionState == null || st.sessionState.equals("never"));
    }

    @Test
    public void putOfTheTwoScriptsAndBootPathLeavesNothingToPut() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        assertTrue(verb(app, RootedLauncher.Verb.SETUP).ok());
        Map<String, byte[]> mine = mineFiles();
        for (Map.Entry<String, byte[]> e : mine.entrySet()) {
            RootedRoot.Result r = put(app, e.getKey(), e.getValue());
            assertTrue(e.getKey() + ": " + r.problem(), r.ok());
            assertEquals(e.getKey(), Arrays.asList("put " + e.getKey() + " " + e.getValue().length + " " + RootedRoot.sha256(e.getValue())),
                    r.reply.results);
            assertArrayEquals(e.getValue(), Files.readAllBytes(stage().resolve("bin/" + e.getKey())));
        }
        RootedStatus st = status(app);
        assertTrue(st.scriptsToPut(hashes(mine)).isEmpty());
        assertEquals(RootedRoot.sha256(mine.get("boot.path")), st.scripts.get("boot.path"));
        // a script of another hash is put again
        Map<String, String> other = hashes(mine);
        other.put("asoft_return.sh", RootedRoot.sha256("#!/system/bin/sh\n# newer\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals(Arrays.asList("asoft_return.sh"), st.scriptsToPut(other));
    }

    @Test
    public void putRefusesWhatDidNotArriveIntactOrIsNotAScriptOrAPath() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        assertTrue(verb(app, RootedLauncher.Verb.SETUP).ok());
        byte[] good = script("asoft_session.sh");
        // the hash says another script than the bytes sent
        byte[] other = "#!/system/bin/sh\n# not the one\n".getBytes(StandardCharsets.UTF_8);
        RootedRoot.Result wrong = app.run(RootedLauncher.Verb.PUT,
                Arrays.asList("asoft_session.sh", Integer.toString(other.length), RootedRoot.sha256(good)), out -> out.write(other), 60_000);
        assertFalse(wrong.ok());
        assertNotNull(wrong.reply.refusedText);
        assertFalse(Files.exists(stage().resolve("bin/asoft_session.sh")));
        // a CR in a script, and a script that does not start the way Android's sh needs
        byte[] cr = "#!/system/bin/sh\r\necho hi\r\n".getBytes(StandardCharsets.UTF_8);
        assertFalse(put(app, "asoft_return.sh", cr).ok());
        assertFalse(put(app, "asoft_return.sh", "echo no shebang\n".getBytes(StandardCharsets.UTF_8)).ok());
        assertFalse(Files.exists(stage().resolve("bin/asoft_return.sh")));
        // a boot path that is not an apk of this app
        for (String bad : new String[] {"/data/app/x/com.evil.app/base.apk\n", "/data/local/tmp/com.asoft.ios/base.apk\n"}) {
            assertFalse(bad, put(app, "boot.path", bad.getBytes(StandardCharsets.UTF_8)).ok());
            assertFalse(Files.exists(stage().resolve("bin/boot.path")));
        }
        assertTrue(put(app, "boot.path", (APK + "\n").getBytes(StandardCharsets.UTF_8)).ok());
    }

    @Test
    public void aTamperedRootScriptIsRefusedAndStatusPutsTheAppsCopyBack() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        assertTrue(verb(app, RootedLauncher.Verb.SETUP).ok());
        Path installed = stage().resolve("bin/asoft_root.sh");
        Files.write(installed, "#!/system/bin/sh\necho '@@OK pretend'\n".getBytes(StandardCharsets.UTF_8));
        // every verb but setup and status refuses, and nothing the tampered script says is believed
        RootedRoot.Result swapped = put(app, "asoft_session.sh", script("asoft_session.sh"));
        assertFalse(swapped.ok());
        assertNotNull(swapped.reply.refusedText);
        assertNull(swapped.reply.okText);
        assertFalse(Files.exists(stage().resolve("bin/asoft_session.sh")));
        RootedRoot.Result logs = verb(app, RootedLauncher.Verb.LOGS);
        assertFalse(logs.ok());
        // status may install again
        RootedStatus st = status(app);
        assertTrue(st.stagePresent);
        assertEquals(app.scriptSha256(), RootedRoot.sha256(Files.readAllBytes(installed)));
    }

    @Test
    public void theJsonOfASetPassesThroughAndReadsBackThroughRootedSet() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        assertTrue(verb(app, RootedLauncher.Verb.SETUP).ok());
        // no set at all
        RootedStatus none = status(app);
        assertEquals("none", none.runtimeJson.state);
        assertEquals("none", none.manifestJson.state);
        // files with line feeds and tabs, as a person's editor writes them
        String runtime = "{\n\t\"version\": \"0.1.0\",\n\t\"session_abi\": 1,\n\t\"image_formats\": [1],\n\t\"xnuhost\": \"bin/xnuhost\"\n}\n";
        String image = RootedCheckTest.IMAGE.replace(", ", ",\n\t");
        writeSet(runtime, image);
        Map<String, byte[]> mine = mineFiles();
        for (Map.Entry<String, byte[]> e : mine.entrySet()) {
            assertTrue(put(app, e.getKey(), e.getValue()).ok());
        }
        RootedStatus st = status(app);
        assertTrue(st.runtimePresent);
        assertTrue(st.imagePresent);
        assertEquals("ok", st.runtimeJson.state);
        assertEquals("ok", st.manifestJson.state);
        assertEquals(runtime.length(), st.runtimeJson.bytes);
        RootedSet.Runtime rt = RootedSet.runtime(st.runtimeJson.text);
        RootedSet.Image im = RootedSet.image(st.manifestJson.text);
        assertEquals("0.1.0", rt.version);
        assertEquals("bin/xnuhost", rt.xnuhost);
        assertEquals(RootedSet.SESSION_ABI, rt.sessionAbi);
        assertEquals("27.0.1", im.version);
        assertEquals("24A5", im.build);
        assertEquals(9876543210L, im.bytes);
        assertNull(RootedSet.mismatch(rt, im));
        RootedCheck c = RootedCheck.of(st, hashes(mine));
        assertTrue(c.setUp());
        assertNull(c.setProblem);
        assertEquals("27.0.1", c.image.version);
        // a file that is not root's is not passed on, and the check says so
        run("chmod 666 " + q(sh(set().resolve("runtime/runtime.json"))));
        RootedStatus open = status(app);
        assertEquals("untrusted", open.runtimeJson.state);
        RootedCheck bad = RootedCheck.of(open, hashes(mine));
        assertNotNull(bad.setProblem);
        assertFalse(bad.mayStart());
    }

    @Test
    public void logsAndLogfileAnswersParseWithRootedLogs() throws Exception {
        launcherPhone();
        RootedRoot app = app();
        assertTrue(verb(app, RootedLauncher.Verb.SETUP).ok());
        Files.createDirectories(stage().resolve("session"));
        String session = "[   1.000] xnuhost I xnuhost: session ABI 1\n[  40.000] xnuhost I stopping: a return was asked (reason 1, code 0)\n"
                + "[  40.500] xnuhost I exit 0\n";
        String start = "=== start 2026-11-23 12:00:00 epoch 1 versionCode 5 render full returnMax 600 ===\nsession: begun\n";
        Files.write(stage().resolve("session/xnuhost.log"), session.getBytes(StandardCharsets.UTF_8));
        Files.write(stage().resolve("start.log"), start.getBytes(StandardCharsets.UTF_8));
        RootedRoot.Result r = verb(app, RootedLauncher.Verb.LOGS);
        assertTrue(String.valueOf(r.problem()), r.ok());
        assertFalse(RootedLogs.saysOpen(r.reply.results));
        List<RootedLogs.Log> logs = RootedLogs.list(r.reply.results, r.reply.rows);
        assertEquals(2, logs.size());
        assertEquals("session", logs.get(0).id);
        assertEquals("start", logs.get(1).id);
        assertEquals(session.length(), logs.get(0).length);
        assertEquals(3, logs.get(0).lastLines.size());
        assertEquals("The start", logs.get(1).heading());
        assertEquals("iOS ended: a return was asked (engine exit code 0)", RootedLogs.howEnded(logs.get(0).lastLines));
        RootedRoot.Result f = verb(app, RootedLauncher.Verb.LOGFILE, "start", "0", "100000");
        assertTrue(String.valueOf(f.problem()), f.ok());
        RootedLogs.Piece c = RootedLogs.piece(f.reply.results, f.reply.rows);
        assertNotNull(c);
        assertEquals("start", c.id);
        assertEquals(start.length(), c.total);
        assertEquals(0, c.offset);
        assertEquals(start.length(), c.upTo);
        assertEquals(Arrays.asList(start.split("\n")), c.lines);
        // a log that is not there is a refusal, not a failure of the app
        RootedRoot.Result gone = verb(app, RootedLauncher.Verb.LOGFILE, "feeder", "0", "1000");
        assertFalse(gone.ok());
        assertNotNull(gone.reply.refusedText);
    }

    // -- the development helper (asoft_dev.sh), on the fake root

    private static final String DEV_APK = "/data/app/~~t1-aB==/com.asoft.ios.dev-q9==/base.apk";

    /** What the helper runs, as `su -c` would get it: the fake root's environment, then the text RootedDev.command gives. */
    private RootedRoot.Result runDev(String exports, String text) throws IOException {
        Path f = root.resolve("dev-" + System.nanoTime() + ".sh");
        Files.write(f, (exports + text).getBytes(StandardCharsets.UTF_8));
        RootedReply reply = new RootedReply();
        RootedShell.Outcome end = new RootedShell("sh " + q(sh(f)), SH).run(null, reply::add, () -> 60_000, 120_000);
        lastEnd = end;
        return new RootedRoot.Result(reply, end);
    }

    private String devExports() {
        return "export ASOFT_TEST_ROOT=" + q(sh(root)) + "\n";
    }

    /** A stand-in for app_process, where the script looks for it ($T/system/bin): it says what it was given, as the class would. */
    private void standIn() throws IOException {
        Path ap = root.resolve("system/bin/app_process");
        Files.createDirectories(ap.getParent());
        Files.write(ap, ("#!/bin/sh\necho \"CLASSPATH=$CLASSPATH\" >&2\necho \"ARGS $*\" >&2\n"
                + "echo \"rooted-bootscreen: first frame after 5 ms\" >&2\n").getBytes(StandardCharsets.UTF_8));
        run("chmod 755 " + q(sh(ap)));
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
        standIn();
        RootedRoot.Result r = runDev(devExports(),
                RootedDev.command(script("asoft_dev.sh"), "bootscreen", Arrays.asList(DEV_APK, "10")));
        assertTrue(r.reply.refusedText + " " + r.reply.otherLines, r.ok());
        assertEquals("bootscreen", r.reply.okText);
        String t = sh(root);
        assertEquals(Arrays.asList("CLASSPATH=" + t + DEV_APK,
                "ARGS /system/bin com.asoft.ios.RootedBootScreen " + t + DEV_APK + " " + t + "/data/adb/asoft-ios 10 alone",
                "rooted-bootscreen: first frame after 5 ms"), r.reply.rows);
        assertEquals("The boot screen was shown for 10 s (first frame after 5 ms).", RootedDev.bootScreenSummary(r.reply.rows, 10));
        assertFalse("it writes no file", Files.exists(stage()));
    }

    @Test
    public void theDevScriptRefusesWhatIsNotThisAppsApkOrAFileOrTheSecondsOrAnOpenSession() throws Exception {
        assumeTrue(root != null);
        assumeTrue(!shellOut("id -u").equals("0"));
        standIn();
        String ex = devExports();
        String body = text("asoft_dev.sh");
        // not this app's apk, or not a plain path: a usage refusal, exit 3
        for (String bad : new String[] {"/data/app/x/com.evil.app/base.apk", "/data/local/tmp/com.asoft.ios/base.apk",
            "/data/app/../../tmp/com.asoft.ios/base.apk", "/data/app/a b/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios/base.apk;reboot", ""}) {
            RootedRoot.Result no = runDev(ex, devWords(bad, "30") + body);
            assertFalse(bad, no.ok());
            assertEquals(bad, Integer.valueOf(RootedReply.CODE_USAGE), lastEnd.exit);
            assertTrue(no.reply.refusedText, no.reply.refusedText.startsWith("usage:"));
        }
        // the seconds
        devApk();
        for (String bad : new String[] {"9", "61", "0", "abc", "090", ""}) {
            RootedRoot.Result no = runDev(ex, devWords(DEV_APK, bad) + body);
            assertFalse(bad, no.ok());
            assertEquals(bad, Integer.valueOf(RootedReply.CODE_USAGE), lastEnd.exit);
            assertTrue(no.reply.refusedText, no.reply.refusedText.startsWith("usage:"));
        }
        // a word that is not the verb, and one argument too many
        assertEquals(Integer.valueOf(RootedReply.CODE_USAGE),
                runDev(ex, "set -- 'reboot' '" + DEV_APK + "' '30'\n" + body).end.exit);
        assertEquals(Integer.valueOf(RootedReply.CODE_USAGE),
                runDev(ex, devWords(DEV_APK, "30").replace("'30'", "'30' '30'") + body).end.exit);
        // the right shape, no such file
        Files.delete(root.resolve(DEV_APK.substring(1)));
        RootedRoot.Result gone = runDev(ex, devWords(DEV_APK, "30") + body);
        assertFalse(gone.ok());
        assertEquals(Integer.valueOf(RootedReply.CODE_REFUSED), lastEnd.exit);
        assertTrue(gone.reply.refusedText, gone.reply.refusedText.contains("regular file"));
        // a link is not a regular file
        devApk();
        Path real = root.resolve("real.apk");
        Files.move(root.resolve(DEV_APK.substring(1)), real);
        if (new ProcessBuilder("sh", "-c", "ln -s " + q(sh(real)) + " " + q(sh(root.resolve(DEV_APK.substring(1))))).start().waitFor() == 0
                && Files.isSymbolicLink(root.resolve(DEV_APK.substring(1)))) {
            RootedRoot.Result link = runDev(ex, devWords(DEV_APK, "30") + body);
            assertFalse(link.ok());
            assertTrue(link.reply.refusedText, link.reply.refusedText.contains("regular file"));
            Files.delete(root.resolve(DEV_APK.substring(1)));
        }
        Files.deleteIfExists(root.resolve(DEV_APK.substring(1)));
        Files.move(real, root.resolve(DEV_APK.substring(1)));
        // an open session of this boot owns the display
        Path ctl = stage().resolve("control");
        Files.createDirectories(ctl);
        Files.createDirectories(root.resolve("proc/sys/kernel/random"));
        Files.write(root.resolve("proc/sys/kernel/random/boot_id"), "11111111-2222-3333-4444-555555555555\n".getBytes(StandardCharsets.UTF_8));
        Files.write(ctl.resolve("boot"), "11111111-2222-3333-4444-555555555555\n".getBytes(StandardCharsets.UTF_8));
        for (String open : new String[] {"starting", "running", "returning"}) {
            Files.write(ctl.resolve("state"), (open + "\n").getBytes(StandardCharsets.UTF_8));
            RootedRoot.Result busy = runDev(ex, devWords(DEV_APK, "30") + body);
            assertFalse(open, busy.ok());
            assertEquals(Integer.valueOf(RootedReply.CODE_REFUSED), lastEnd.exit);
            assertTrue(busy.reply.refusedText, busy.reply.refusedText.contains("session is open"));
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
        devApk();
        RootedRoot.Result r = runDev(devExports(), RootedDev.command(script("asoft_dev.sh"), "bootscreen", Arrays.asList(DEV_APK, "10")));
        assertFalse(r.ok());
        assertEquals(Integer.valueOf(RootedReply.CODE_REFUSED), lastEnd.exit);
        assertTrue(r.reply.refusedText, r.reply.refusedText.contains("app_process"));
    }

    @Test
    public void theDevScriptNeedsATestRootThatIsNeverRoot() throws IOException {
        String t = text("asoft_dev.sh");
        assertTrue(t.contains("ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)"));
        assertTrue(t.startsWith("#!/system/bin/sh\n"));
    }

    @Test
    public void theRendererTheDevScriptStartsIsInTheApp() throws IOException {
        String t = text("asoft_dev.sh");
        assertTrue(t.contains(RootedBootScreen.class.getName()));
        assertEquals("com.asoft.ios.RootedBootScreen", RootedBootScreen.class.getName());
        assertTrue(t.contains("CLASSPATH=$_apk"));
    }

    // -- the runner itself

    @Test
    public void theShellFeedsStdinAndReadsLinesAndTheExitCode() {
        assumeTrue(root != null);
        List<String> lines = new ArrayList<>();
        RootedShell.Outcome end = new RootedShell("cat; echo '@@OK done'", SH).run(out -> out.write("@@RESULT fed 1\nplain\n".getBytes(StandardCharsets.UTF_8)),
                lines::add, () -> 20_000, 60_000);
        assertEquals(Integer.valueOf(0), end.exit);
        assertEquals(Arrays.asList("@@RESULT fed 1", "plain", "@@OK done"), lines);
        assertEquals(21, end.sent);
        assertNull(end.fault);
        assertFalse(end.cutOff);
    }

    @Test
    public void aFeedThatFailsEndsTheShellSoRootNeverTakesAShortFileForAWholeOne() {
        assumeTrue(root != null);
        RootedShell.Outcome end = new RootedShell("exec sleep 30", SH).run(out -> {
            out.write("partial".getBytes(StandardCharsets.UTF_8));
            throw new IOException("the asset ended");
        }, line -> {}, () -> 20_000, 60_000);
        assertNull(end.exit);
        assertTrue(end.cutOff);
        assertNotNull(end.fault);
        assertTrue(end.fault, end.fault.contains("the asset ended"));
    }

    @Test
    public void aShellThatSaysNothingForTooLongIsEnded() {
        assumeTrue(root != null);
        RootedShell.Outcome end = new RootedShell("exec sleep 3", SH).run(null, l -> {}, () -> 600, 60_000);
        assertTrue(end.cutOff);
        assertNull(end.exit);
    }

    @Test
    public void aCancelledShellNeverStarts() {
        RootedShell s = new RootedShell("echo '@@OK never'", SH);
        s.stop();
        RootedShell.Outcome end = s.run(null, l -> org.junit.Assert.fail("it ran"), () -> 1000, 1000);
        assertTrue(end.stopped);
        assertNull(end.exit);
    }
}

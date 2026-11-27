package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RootedLauncherTest {
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String TEMPLATE = "umask 077\n"
            + "S=@STAGE@ H=@SH@ P=@PROC@ U=@UID@ O=@OWNER@ X=@SHA256@ B=@BYTES@\n"
            + "exec @SH@ @STAGE@/bin/asoft_root.sh @ARGS@ # @ARGS@ @PROC@ @UID@ @OWNER@ @SHA256@ @BYTES@\n";

    private static List<String> l(String... a) {
        return new ArrayList<>(Arrays.asList(a));
    }

    private static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(c);
        }
        return b.toString();
    }

    private static void ok(RootedLauncher.Verb v, String... args) {
        assertEquals(v.word + " " + Arrays.toString(args), new ArrayList<String>(),
                RootedLauncher.problems(v, l(args)));
    }

    private static void bad(RootedLauncher.Verb v, String... args) {
        List<String> p = RootedLauncher.problems(v, l(args));
        assertFalse(v.word + " " + Arrays.toString(args), p.isEmpty());
        for (String s : p) {
            assertTrue(s, s.startsWith(v.word + ":"));
        }
    }

    // ---- constants and the verb table

    @Test
    public void constants() {
        assertEquals("/data/adb/asoft-ios", RootedLauncher.STAGE);
        assertEquals(l("asoft_session.sh", "asoft_return.sh", "boot.path", "app.path", "port.conf"), RootedLauncher.PUT_NAMES);
        assertEquals(l("full", "fast", "full,hz60", "fast,hz60", "full,fps", "fast,fps", "full,hz60,fps", "fast,hz60,fps",
                "full,cell", "fast,cell", "full,hz60,cell", "fast,hz60,cell", "full,fps,cell", "fast,fps,cell", "full,hz60,fps,cell",
                "fast,hz60,fps,cell"), RootedLauncher.RENDERS);
        assertEquals(30, RootedLauncher.RETURN_MIN);
        assertEquals(600, RootedLauncher.RETURN_MAX);
        assertEquals("rooted/asoft_root.sh", RootedLauncher.ASSET);
        assertEquals("rooted/asoft_launcher.sh.in", RootedLauncher.TEMPLATE_ASSET);
    }

    @Test
    public void verbTable() {
        String[] words = {"setup", "status", "put", "preflight", "start", "return", "logs", "logfile", "runtime", "image-list",
                "store-fix"};
        RootedLauncher.Verb[] verbs = RootedLauncher.Verb.values();
        assertEquals(words.length, verbs.length);
        for (int i = 0; i < words.length; i++) {
            assertEquals(words[i], verbs[i].word);
        }
        assertEquals(RootedLauncher.Input.OWN_SCRIPT, RootedLauncher.Verb.SETUP.input);
        assertEquals(RootedLauncher.Input.OWN_SCRIPT, RootedLauncher.Verb.STATUS.input);
        assertEquals(RootedLauncher.Input.PAYLOAD, RootedLauncher.Verb.PUT.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.PREFLIGHT.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.START.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.RETURN.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.LOGS.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.LOGFILE.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.RUNTIME.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.IMAGE_LIST.input);
        assertEquals(RootedLauncher.Input.NOTHING, RootedLauncher.Verb.STORE_FIX.input);
    }

    // ---- the verbs of one setup (R-14)

    @Test
    public void putTakesAppPathUpTo64Bytes() {
        ok(RootedLauncher.Verb.PUT, "app.path", "1", HASH);
        ok(RootedLauncher.Verb.PUT, "app.path", "64", HASH);
        bad(RootedLauncher.Verb.PUT, "app.path", "0", HASH);
        bad(RootedLauncher.Verb.PUT, "app.path", "65", HASH);
        bad(RootedLauncher.Verb.PUT, "app.path", "30", "ABC");
        bad(RootedLauncher.Verb.PUT, "other.path", "30", HASH);
        assertTrue(launch(RootedLauncher.Verb.PUT, l("app.path", "24", HASH)).contains("'put' 'app.path' '24' '" + HASH + "'"));
    }

    @Test
    public void appPathBytesForThisAppsTwoPackagesOnly() {
        assertEquals("/data/data/com.asoft.ios\n",
                new String(RootedLauncher.appPathBytes("com.asoft.ios"), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("/data/data/com.asoft.ios.dev\n",
                new String(RootedLauncher.appPathBytes("com.asoft.ios.dev"), java.nio.charset.StandardCharsets.UTF_8));
        for (String bad : new String[] {null, "", "com.asoft.ios.x", "com.evil", "com.asoft.ios\n", "../com.asoft.ios"}) {
            assertNull(String.valueOf(bad), RootedLauncher.appPathBytes(bad));
        }
        assertTrue(RootedLauncher.appPathBytes("com.asoft.ios.dev").length <= 64);
    }

    @Test
    public void runtimeTakesOnlyTheWordNone() {
        ok(RootedLauncher.Verb.RUNTIME, "none");
        bad(RootedLauncher.Verb.RUNTIME);
        bad(RootedLauncher.Verb.RUNTIME, "other");
        bad(RootedLauncher.Verb.RUNTIME, "None");
        bad(RootedLauncher.Verb.RUNTIME, "none", "none");
        assertTrue(launch(RootedLauncher.Verb.RUNTIME, l("none")).contains("'runtime' 'none'"));
        assertTrue(launch(RootedLauncher.Verb.IMAGE_LIST, l()).contains("'image-list'"));
        assertTrue(launch(RootedLauncher.Verb.STORE_FIX, l()).contains("'store-fix'"));
    }

    @Test
    public void render() {
        assertEquals("full", RootedLauncher.render("full"));
        assertEquals("fast", RootedLauncher.render("fast"));
        assertEquals("full", RootedLauncher.render(null));
        assertEquals("full", RootedLauncher.render(""));
        assertEquals("full", RootedLauncher.render("FAST"));
        assertEquals("full", RootedLauncher.render("fast "));
        assertEquals("full", RootedLauncher.render("other"));
        assertEquals("fast,hz60,fps", RootedLauncher.render("fast,hz60,fps"));
        assertEquals("fast,hz60,fps,cell", RootedLauncher.render("fast,hz60,fps,cell"));
        assertEquals("full", RootedLauncher.render("fast,cell,fps"));
        assertEquals("full", RootedLauncher.render("fast,fps,hz60"));
    }

    @Test
    public void everyScreenWordIsOneTheScriptsTake() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (boolean fast : new boolean[] {false, true}) {
            for (boolean hz60 : new boolean[] {false, true}) {
                for (boolean fps : new boolean[] {false, true}) {
                    for (boolean cell : new boolean[] {false, true}) {
                        String w = RootedLauncher.screen(fast, hz60, fps, cell);
                        assertTrue(w, RootedLauncher.RENDERS.contains(w));
                        seen.add(w);
                        ok(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", w);
                        ok(RootedLauncher.Verb.START, "1", "1", "bin/xnuhost", "1", w, "30");
                    }
                }
            }
        }
        // the sixteen words are exactly the ones the settings can make
        assertEquals(new java.util.HashSet<>(RootedLauncher.RENDERS), seen);
        assertEquals(16, RootedLauncher.RENDERS.size());
        assertEquals("full", RootedLauncher.screen(false, false, false, false));
        assertEquals("fast,hz60,fps", RootedLauncher.screen(true, true, true, false));
        assertEquals("full,fps", RootedLauncher.screen(false, false, true, false));
        assertEquals("fast,cell", RootedLauncher.screen(true, false, false, true));
        assertEquals("fast,hz60,fps,cell", RootedLauncher.screen(true, true, true, true));
    }

    // ---- argument-free verbs

    @Test
    public void verbsWithoutArguments() {
        RootedLauncher.Verb[] none = {RootedLauncher.Verb.SETUP, RootedLauncher.Verb.STATUS,
                RootedLauncher.Verb.RETURN, RootedLauncher.Verb.LOGS, RootedLauncher.Verb.IMAGE_LIST,
                RootedLauncher.Verb.STORE_FIX};
        for (RootedLauncher.Verb v : none) {
            ok(v);
            bad(v, "x");
            bad(v, "");
        }
    }

    @Test
    public void nullVerbAndNullArguments() {
        assertFalse(RootedLauncher.problems(null, l()).isEmpty());
        assertFalse(RootedLauncher.problems(RootedLauncher.Verb.STATUS, null).isEmpty());
        assertFalse(RootedLauncher.problems(RootedLauncher.Verb.PUT, l("boot.path", null, HASH)).isEmpty());
    }

    // ---- put

    @Test
    public void putGoodShapes() {
        ok(RootedLauncher.Verb.PUT, "asoft_session.sh", "1", HASH);
        ok(RootedLauncher.Verb.PUT, "asoft_session.sh", "1048576", HASH);
        ok(RootedLauncher.Verb.PUT, "asoft_return.sh", "4096", HASH);
        ok(RootedLauncher.Verb.PUT, "boot.path", "1", HASH);
        ok(RootedLauncher.Verb.PUT, "boot.path", "512", HASH);
        ok(RootedLauncher.Verb.PUT, "port.conf", "1", HASH);
        ok(RootedLauncher.Verb.PUT, "port.conf", "8192", HASH);
        bad(RootedLauncher.Verb.PUT, "port.conf", "0", HASH);
        bad(RootedLauncher.Verb.PUT, "port.conf", "8193", HASH);
    }

    @Test
    public void putBytesBoundaries() {
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "0", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "1048577", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_return.sh", "1048577", HASH);
        bad(RootedLauncher.Verb.PUT, "boot.path", "0", HASH);
        bad(RootedLauncher.Verb.PUT, "boot.path", "513", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "-1", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "01", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "1.5", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "99999999999", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "1 ", HASH);
    }

    @Test
    public void putNameAndHash() {
        bad(RootedLauncher.Verb.PUT, "asoft_root.sh", "10", HASH);
        bad(RootedLauncher.Verb.PUT, "ASOFT_SESSION.SH", "10", HASH);
        bad(RootedLauncher.Verb.PUT, "bin/asoft_session.sh", "10", HASH);
        bad(RootedLauncher.Verb.PUT, "", "10", HASH);
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH.toUpperCase());
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH.substring(0, 63));
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH + "0");
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH.substring(0, 63) + "g");
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH.substring(0, 63) + "A");
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", "");
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10");
        bad(RootedLauncher.Verb.PUT, "asoft_session.sh", "10", HASH, "extra");
    }

    // ---- preflight and start

    @Test
    public void preflightGood() {
        ok(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "full");
        ok(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1234", "fast");
        ok(RootedLauncher.Verb.PREFLIGHT, "xnuhost", "0", "full");
    }

    @Test
    public void preflightBad() {
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "12345", "full");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "", "full");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1a", "full");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "slow");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "Full");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "fast,fps,hz60");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "fast,cell,fps");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "fast,cell,cell");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "cell");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "full,");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "full,hz120");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1", "fps");
        bad(RootedLauncher.Verb.PREFLIGHT, "/bin/xnuhost", "1", "full");
        bad(RootedLauncher.Verb.PREFLIGHT, "bin/xnuhost", "1");
    }

    @Test
    public void startGood() {
        ok(RootedLauncher.Verb.START, "1", "1", "bin/xnuhost", "1", "full", "30");
        ok(RootedLauncher.Verb.START, "1234567890", "1", "bin/xnuhost", "9999", "fast", "600");
        ok(RootedLauncher.Verb.START, "0", "0", "bin/xnuhost", "1", "full", "300");
    }

    @Test
    public void startReturnMaxBoundaries() {
        ok(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "30");
        ok(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "600");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "29");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "601");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "0");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "-30");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "030");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", "3e2");
    }

    @Test
    public void startOtherArguments() {
        bad(RootedLauncher.Verb.START, "12345678901", "1", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "", "1", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "v1", "1", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "2", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "true", "x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "1", "../x", "1", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "12345", "full", "30");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "medium", "30");
        bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full");
        bad(RootedLauncher.Verb.START);
    }

    @Test
    public void everyProblemIsOneSentenceNamingTheArgument() {
        List<String> p = RootedLauncher.problems(RootedLauncher.Verb.START,
                l("1", "7", "x", "1", "full", "601"));
        assertEquals(2, p.size());
        assertTrue(p.get(0), p.get(0).contains("ack"));
        assertTrue(p.get(1), p.get(1).contains("returnMax"));
    }

    // ---- logfile

    @Test
    public void logfileGood() {
        ok(RootedLauncher.Verb.LOGFILE, "session", "0", "1");
        ok(RootedLauncher.Verb.LOGFILE, "start", "123456789012345678", "1048576");
        ok(RootedLauncher.Verb.LOGFILE, "return", "5", "65536");
        ok(RootedLauncher.Verb.LOGFILE, "display", "5", "65536");
        ok(RootedLauncher.Verb.LOGFILE, "feeder", "5", "65536");
        ok(RootedLauncher.Verb.LOGFILE, "xnuhost-1700000000", "0", "4096");
    }

    @Test
    public void logfileBad() {
        bad(RootedLauncher.Verb.LOGFILE, "switch", "0", "1");
        bad(RootedLauncher.Verb.LOGFILE, "session", "1234567890123456789", "1");
        bad(RootedLauncher.Verb.LOGFILE, "session", "", "1");
        bad(RootedLauncher.Verb.LOGFILE, "session", "-1", "1");
        bad(RootedLauncher.Verb.LOGFILE, "session", "0", "0");
        bad(RootedLauncher.Verb.LOGFILE, "session", "0", "1048577");
        bad(RootedLauncher.Verb.LOGFILE, "xnuhost-", "0", "1");
        bad(RootedLauncher.Verb.LOGFILE, "xnuhost-1234567890123456789", "0", "1");
        bad(RootedLauncher.Verb.LOGFILE, "xnuhost-12a", "0", "1");
        bad(RootedLauncher.Verb.LOGFILE, "session", "0");
    }

    // ---- plain words: nothing else may reach the shell

    @Test
    public void everyArgumentMustBeAPlainWord() {
        String[] evil = {"a b", "a'b", "a\"b", "a;b", "a$b", "a\nb", "a\rb", "a`b", "a|b", "a&b", "a(b", "a\\b",
                "a*b", "a\tb", "a>b", "a#b", "é", "", " ", "-x", "_x", ".x", "/x", ",x"};
        for (String e : evil) {
            bad(RootedLauncher.Verb.LOGFILE, e, "0", "1");
            bad(RootedLauncher.Verb.LOGFILE, "session", e, "1");
            bad(RootedLauncher.Verb.LOGFILE, "session", "0", e);
            bad(RootedLauncher.Verb.PREFLIGHT, e, "1", "full");
            bad(RootedLauncher.Verb.PREFLIGHT, "x", e, "full");
            bad(RootedLauncher.Verb.PREFLIGHT, "x", "1", e);
            bad(RootedLauncher.Verb.PUT, e, "1", HASH);
            bad(RootedLauncher.Verb.PUT, "boot.path", e, HASH);
            bad(RootedLauncher.Verb.PUT, "boot.path", "1", e);
            bad(RootedLauncher.Verb.START, e, "1", "x", "1", "full", "30");
            bad(RootedLauncher.Verb.START, "1", e, "x", "1", "full", "30");
            bad(RootedLauncher.Verb.START, "1", "1", e, "1", "full", "30");
            bad(RootedLauncher.Verb.START, "1", "1", "x", e, "full", "30");
            bad(RootedLauncher.Verb.START, "1", "1", "x", "1", e, "30");
            bad(RootedLauncher.Verb.START, "1", "1", "x", "1", "full", e);
        }
        List<String> nulls = RootedLauncher.problems(RootedLauncher.Verb.LOGFILE, l("session", "0", null));
        assertEquals(1, nulls.size());
    }

    @Test
    public void xnuhostWordLengthAndSegments() {
        ok(RootedLauncher.Verb.PREFLIGHT, repeat('a', 200), "1", "full");
        bad(RootedLauncher.Verb.PREFLIGHT, repeat('a', 201), "1", "full");
    }

    // ---- name rules

    @Test
    public void validXnuhost() {
        String[] good = {"xnuhost", "bin/xnuhost", "bin/xnu-host_1.2+3", "a/b/c", "bin/_x", "A9", repeat('a', 200),
                "a.b"};
        for (String g : good) {
            assertTrue(g, RootedLauncher.validXnuhost(g));
        }
        String[] bad = {null, "", "/bin/xnuhost", "bin/", "bin//x", "bin/../x", "..", "../x", "a..b", ".x", "a/.x",
                "-x", "a b", "a;b", "a'b", "a$b", "a\nb", "a,b", "a\\b", repeat('a', 201), "bin/x/", "é"};
        for (String b : bad) {
            assertFalse(String.valueOf(b), RootedLauncher.validXnuhost(b));
        }
    }

    @Test
    public void validLogId() {
        String[] good = {"session", "start", "return", "display", "feeder", "xnuhost-1", "xnuhost-123456789012345678",
                "xnuhost-0007"};
        for (String g : good) {
            assertTrue(g, RootedLauncher.validLogId(g));
        }
        String[] bad = {null, "", "switch", "Session", "session ", "xnuhost", "xnuhost-", "xnuhost--1",
                "xnuhost-1234567890123456789", "xnuhost-1a", "xnuhost_1", "watchdog_feeder", "../session"};
        for (String b : bad) {
            assertFalse(String.valueOf(b), RootedLauncher.validLogId(b));
        }
    }

    @Test
    public void validApkPath() {
        String good = "/data/app/~~abc==/com.asoft.ios-xyz==/base.apk";
        assertTrue(RootedLauncher.validApkPath(good));
        assertTrue(RootedLauncher.validApkPath("/data/app/x/com.asoft.ios/base.apk"));
        assertTrue(RootedLauncher.validApkPath("/data/app/x/com.asoft.ios.dev-1/base.apk"));
        String[] bad = {null, "", "/data/app/x/com.asoft.ios/base.apk\n", "/data/app/x/com.asoft.ios/base.apk ",
                "/data/app/x/com.asoft.ios/split.apk", "/data/app/x/com.other/base.apk",
                "/data/app/../x/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios/../base.apk",
                "data/app/x/com.asoft.ios/base.apk", "/data/local/x/com.asoft.ios/base.apk",
                "/data/app/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios'/base.apk",
                "/data/app/x/com.asoft.ios;x/base.apk", "/data/app/x/com.asoft.ios$/base.apk",
                "/data/app/x y/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios\n/base.apk"};
        for (String b : bad) {
            assertFalse(String.valueOf(b), RootedLauncher.validApkPath(b));
        }
    }

    @Test
    public void validApkPathLengthBoundary() {
        String head = "/data/app/";
        String tail = "/com.asoft.ios/base.apk";
        String at300 = head + repeat('a', 300 - head.length() - tail.length()) + tail;
        assertEquals(300, at300.length());
        assertTrue(RootedLauncher.validApkPath(at300));
        assertFalse(RootedLauncher.validApkPath(head + repeat('a', 301 - head.length() - tail.length()) + tail));
    }

    // ---- launcher text

    private static String launch(RootedLauncher.Verb v, List<String> args) {
        return RootedLauncher.launcher(TEMPLATE, v, args, HASH, 1234, RootedLauncher.Layout.PHONE);
    }

    @Test
    public void launcherFillsEveryPlaceholderEverywhere() {
        String out = launch(RootedLauncher.Verb.PUT, l("boot.path", "61", HASH));
        String args = "'put' 'boot.path' '61' '" + HASH + "'";
        String expect = "umask 077\n"
                + "S=/data/adb/asoft-ios H=/system/bin/sh P=/proc U=0 O=0:0 X=" + HASH + " B=1234\n"
                + "exec /system/bin/sh /data/adb/asoft-ios/bin/asoft_root.sh " + args + " # " + args
                + " /proc 0 0:0 " + HASH + " 1234\n";
        assertEquals(expect, out);
        assertFalse(out.contains("@"));
    }

    @Test
    public void launcherArgsOfAnArgumentFreeVerb() {
        String out = RootedLauncher.launcher("@ARGS@|@STAGE@|@SH@|@PROC@|@UID@|@OWNER@|@SHA256@|@BYTES@",
                RootedLauncher.Verb.STATUS, l(), HASH, 1, RootedLauncher.Layout.PHONE);
        assertEquals("'status'|/data/adb/asoft-ios|/system/bin/sh|/proc|0|0:0|" + HASH + "|1", out);
    }

    @Test
    public void launcherWithAFakeRootLayout() {
        RootedLauncher.Layout fake = new RootedLauncher.Layout("/tmp/x.1/stage", "/bin/dash", "/tmp/x.1/proc",
                "1000", "1000:1000");
        String out = RootedLauncher.launcher("@STAGE@ @SH@ @PROC@ @UID@ @OWNER@ @SHA256@ @BYTES@ @ARGS@",
                RootedLauncher.Verb.LOGS, l(), HASH, 5, fake);
        assertEquals("/tmp/x.1/stage /bin/dash /tmp/x.1/proc 1000 1000:1000 " + HASH + " 5 'logs'", out);
    }

    @Test
    public void launcherKeepsTemplateTextAroundTokens() {
        String t = "@@STAGE@ @UID@@ @OWNER@@SH@ @PROC@ @SHA256@ @BYTES@ @ARGS@ @x@";
        String out = RootedLauncher.launcher(t, RootedLauncher.Verb.RETURN, l(), HASH, 9, RootedLauncher.Layout.PHONE);
        assertEquals("@/data/adb/asoft-ios 0@ 0:0/system/bin/sh /proc " + HASH + " 9 'return' @x@", out);
    }

    @Test
    public void launcherBytesBoundaries() {
        assertTrue(RootedLauncher.launcher(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 1,
                RootedLauncher.Layout.PHONE).contains("B=1\n"));
        assertTrue(RootedLauncher.launcher(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 1048576,
                RootedLauncher.Layout.PHONE).contains("B=1048576\n"));
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 0, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 1048577, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, -5, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, Long.MAX_VALUE, RootedLauncher.Layout.PHONE);
    }

    @Test
    public void launcherRefusesBadHash() {
        String[] bad = {null, "", HASH.toUpperCase(), HASH.substring(1), HASH + "0", HASH.substring(1) + "g",
                HASH.substring(1) + " ", HASH.substring(1) + "'"};
        for (String h : bad) {
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), h, 10, RootedLauncher.Layout.PHONE);
        }
    }

    @Test
    public void launcherRefusesBadArguments() {
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l("x"), HASH, 10, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.PUT, l("boot.path", "513", HASH), HASH, 10, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.LOGFILE, l("session", "0", "1; reboot"), HASH, 10,
                RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, null, l(), HASH, 10, RootedLauncher.Layout.PHONE);
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, null, HASH, 10, RootedLauncher.Layout.PHONE);
    }

    @Test
    public void launcherMessageIsTheProblemsJoined() {
        try {
            launch(RootedLauncher.Verb.START, l("1", "7", "x", "1", "full", "601"));
            fail();
        } catch (IllegalArgumentException e) {
            List<String> p = RootedLauncher.problems(RootedLauncher.Verb.START,
                    l("1", "7", "x", "1", "full", "601"));
            assertEquals(String.join(" ", p), e.getMessage());
        }
    }

    @Test
    public void launcherRefusesBadLayoutValues() {
        String[] badPaths = {null, "", "/", "//", "rel/path", "/a/../b", "/a b", "/a;b", "/a'b", "/a$b", "/a\nb", "/a,b",
                "/a@b"};
        for (String p : badPaths) {
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                    new RootedLauncher.Layout(p, "/bin/sh", "/proc", "0", "0:0"));
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                    new RootedLauncher.Layout("/s", p, "/proc", "0", "0:0"));
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                    new RootedLauncher.Layout("/s", "/bin/sh", p, "0", "0:0"));
        }
        String[] badUid = {null, "", "a", "-1", "12345678901", "1 ", "1;", "1.0"};
        for (String u : badUid) {
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                    new RootedLauncher.Layout("/s", "/bin/sh", "/proc", u, "0:0"));
        }
        String[] badOwner = {null, "", "0", "0:", ":0", "a:b", "0:0:0", "0-0", "12345678901:0", "0:12345678901",
                "0 :0", "0:0;"};
        for (String o : badOwner) {
            refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                    new RootedLauncher.Layout("/s", "/bin/sh", "/proc", "0", o));
        }
        refused(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10, null);
        assertTrue(RootedLauncher.launcher(TEMPLATE, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                new RootedLauncher.Layout("/a-b/c_d.e", "/bin/sh", "/proc", "1234567890", "10:20")) != null);
    }

    @Test
    public void launcherRefusesATemplateThatLacksAPlaceholder() {
        String[] tokens = {"@STAGE@", "@SH@", "@PROC@", "@UID@", "@OWNER@", "@SHA256@", "@BYTES@", "@ARGS@"};
        for (String t : tokens) {
            String without = TEMPLATE.replace(t, "x");
            assertFalse(without.contains(t));
            try {
                RootedLauncher.launcher(without, RootedLauncher.Verb.STATUS, l(), HASH, 10,
                        RootedLauncher.Layout.PHONE);
                fail(t);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage(), e.getMessage().contains(t));
            }
        }
        refused(null, RootedLauncher.Verb.STATUS, l(), HASH, 10, RootedLauncher.Layout.PHONE);
        refused("", RootedLauncher.Verb.STATUS, l(), HASH, 10, RootedLauncher.Layout.PHONE);
    }

    @Test
    public void filledTextNeverHoldsAnAtToken() {
        for (RootedLauncher.Verb v : RootedLauncher.Verb.values()) {
            List<String> args = new ArrayList<>();
            switch (v) {
                case PUT:
                    args = l("boot.path", "1", HASH);
                    break;
                case PREFLIGHT:
                    args = l("bin/xnuhost", "1", "fast");
                    break;
                case START:
                    args = l("1", "1", "bin/xnuhost", "1", "full", "60");
                    break;
                case LOGFILE:
                    args = l("session", "0", "100");
                    break;
                case RUNTIME:
                    args = l("none");
                    break;
                default:
                    break;
            }
            String out = launch(v, args);
            assertFalse(v.word, out.contains("@"));
            assertTrue(out.contains("'" + v.word + "'"));
        }
    }

    private static void refused(String template, RootedLauncher.Verb v, List<String> args, String hash, long bytes,
            RootedLauncher.Layout layout) {
        try {
            RootedLauncher.launcher(template, v, args, hash, bytes, layout);
            fail("should have been refused");
        } catch (IllegalArgumentException e) {
            assertFalse(e.getMessage().isEmpty());
        }
    }
}

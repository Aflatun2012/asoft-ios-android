package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class RootedLauncherTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static List<String> a(String... s) {
        return new ArrayList<>(Arrays.asList(s));
    }

    private static List<String> problems(RootedLauncher.Verb v, String... args) {
        return RootedLauncher.problems(v, a(args));
    }

    @Test
    public void everyVerbOfTheScriptHasAWordAndNothingElseIs() {
        List<String> words = new ArrayList<>();
        for (RootedLauncher.Verb v : RootedLauncher.Verb.values()) {
            words.add(v.word);
        }
        assertEquals(Arrays.asList("status", "begin", "receive", "script", "finish", "switch", "return", "logs", "logfile"), words);
        // nothing deletes the stage, and the hardware checks are not part of this app
        for (String gone : new String[] {"remove", "check", "uncheck", "checkfile"}) {
            assertFalse(gone, words.contains(gone));
        }
    }

    @Test
    public void verbsWithoutArgumentsTakeNone() {
        assertTrue(problems(RootedLauncher.Verb.STATUS).isEmpty());
        assertTrue(problems(RootedLauncher.Verb.RETURN).isEmpty());
        assertTrue(problems(RootedLauncher.Verb.LOGS).isEmpty());
        assertFalse(problems(RootedLauncher.Verb.STATUS, "now").isEmpty());
    }

    @Test
    public void switchTakesAVersionCodeAndTheTick() {
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "8", "1").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "8", "0").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "8", "2").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "x8", "1").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "8").isEmpty());
    }

    @Test
    public void switchTakesAnOptionalRenderSizeOfFullOrFast() {
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1", "fast").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "half").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "fast", "x").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100").isEmpty());
        assertEquals(Arrays.asList("full", "fast"), RootedLauncher.RENDERS);
    }

    @Test
    public void switchTakesAnOptionalReturnLimitOf30To600Seconds() {
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "60").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1", "fast", "30").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "600").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "29").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "601").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "abc").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "60", "1").isEmpty());
        assertEquals("switch takes 2 to 4 arguments, got 5", problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "60", "1").get(0));
        assertEquals("switch: the return limit is 30 to 600 seconds", problems(RootedLauncher.Verb.SWITCH, "100", "1", "full", "29").get(0));
        assertEquals(30, RootedLauncher.RETURN_MIN);
        assertEquals(600, RootedLauncher.RETURN_MAX);
        assertTrue(RootedLauncher.launcher(RootedLauncher.Verb.SWITCH, a("8", "1", "full", "60"), SHA, 26_000).contains("set -- switch 8 1 full 60\n"));
    }

    @Test
    public void aKeptRenderSettingIsTakenOnlyWhenItIsOneOfTheSizes() {
        assertEquals("full", RootedLauncher.render(null));
        assertEquals("full", RootedLauncher.render(""));
        assertEquals("fast", RootedLauncher.render("fast"));
        assertEquals("full", RootedLauncher.render("full"));
        assertEquals("full", RootedLauncher.render("FAST"));
        assertEquals("full", RootedLauncher.render("half"));
    }

    @Test
    public void receiveTakesAPlainRelativePathAndAHash() {
        assertTrue(problems(RootedLauncher.Verb.RECEIVE, "runtime", "bin/xnuhost", "12153448", SHA, "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "../xnuhost", "1", SHA, "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "/bin/xnuhost", "1", SHA, "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "a b", "1", SHA, "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "bin/x", "1", SHA.toUpperCase(), "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "bin/x", "1", SHA, "0777").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "kernel", "bin/x", "1", SHA, "0755").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.RECEIVE, "runtime", "bin/x", "1;rm", SHA, "0755").isEmpty());
    }

    @Test
    public void scriptsAreTheTwoSessionScriptsOnly() {
        assertTrue(problems(RootedLauncher.Verb.SCRIPT, "oneios_switch.sh", "2000", SHA).isEmpty());
        assertTrue(problems(RootedLauncher.Verb.SCRIPT, "oneios_return.sh", "2000", SHA).isEmpty());
        // the boot screen's files belonged to another app: not taken here
        assertFalse(problems(RootedLauncher.Verb.SCRIPT, "boot_status.sh", "2000", SHA).isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SCRIPT, "oneios_root.sh", "2000", SHA).isEmpty());
        // the app's own boot screen has one input: where its apk is
        assertTrue(problems(RootedLauncher.Verb.SCRIPT, "rooted_boot.path", "80", SHA).isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SCRIPT, "rooted_boot.dex", "80", SHA).isEmpty());
        assertFalse(problems(RootedLauncher.Verb.SCRIPT, "../rooted_boot.path", "80", SHA).isEmpty());
    }

    @Test
    public void finishHasTwoShapes() {
        assertTrue(problems(RootedLauncher.Verb.FINISH, "runtime", "17", "0.1.30-s25", "1", "bin/xnuhost", "1", "0").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.FINISH, "runtime", "17", "0.1.30-s25", "1", "bin/xnuhost", "1,2", "1").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.FINISH, "image", "22", "1", "27.0.1", "24A446").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.FINISH, "image", "22", "1", "27.0.1").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.FINISH, "runtime", "17", "0.1.30", "1", "bin/xnuhost", "1,,2", "0").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.FINISH, "kernel").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.FINISH).isEmpty());
    }

    @Test
    public void logfileTakesALogIdAnOffsetAndABoundedSize() {
        assertTrue(problems(RootedLauncher.Verb.LOGFILE, "session", "0", "262144").isEmpty());
        assertTrue(problems(RootedLauncher.Verb.LOGFILE, "xnuhost-12", "0", "1048576").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.LOGFILE, "session", "0", "1048577").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.LOGFILE, "session", "0", "0").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.LOGFILE, "../data", "0", "100").isEmpty());
        assertFalse(problems(RootedLauncher.Verb.LOGFILE, "xnuhost-1x", "0", "100").isEmpty());
        assertTrue(RootedLauncher.validLogId("feeder"));
        assertFalse(RootedLauncher.validLogId("bootui"));
    }

    @Test
    public void aLauncherCarriesTheVerbTheHashAndTheLength() {
        String s = RootedLauncher.launcher(RootedLauncher.Verb.SWITCH, a("8", "1"), SHA, 26_000);
        assertTrue(s.contains("set -- switch 8 1\n"));
        assertTrue(s.contains("W=" + SHA + "\n"));
        assertTrue(s.contains("head -c 26000 "));
        assertTrue(s.contains("S=/data/local/tmp/oneios\n"));
        assertTrue(s.contains("exec /system/bin/sh \"$F\" \"$@\""));
        assertFalse("every placeholder is filled", s.contains("@ARGS@") || s.contains("@SHA@") || s.contains("@LEN@")
                || s.contains("@STAGE@") || s.contains("@UID@") || s.contains("@OWNER@") || s.contains("@SH@") || s.contains("@PROC@"));
    }

    @Test
    public void aLauncherIsPlainLfTextAndNeverMentionsTheOtherApp() {
        String s = RootedLauncher.launcher(RootedLauncher.Verb.STATUS, new ArrayList<String>(), SHA, 100);
        assertFalse(s.contains("\r"));
        assertFalse(s.toLowerCase().contains("oneos"));
        assertFalse(s.contains("remove"));
    }

    @Test
    public void onlyStatusAndBeginMayInstallTheScript() {
        String t = RootedLauncher.TEMPLATE;
        int refuse = t.indexOf("*)\n        echo \"@@REFUSED the root script is not in the stage");
        assertTrue(refuse > 0);
        assertTrue(t.indexOf("    status)") > 0 && t.indexOf("    status)") < refuse);
        assertTrue(t.indexOf("    begin) ;;") > 0 && t.indexOf("    begin) ;;") < refuse);
        for (String other : new String[] {"switch)", "return)", "logs)", "script)", "receive)", "finish)"}) {
            assertFalse(other, t.contains("    " + other));
        }
    }

    @Test
    public void badArgumentsAndBadPinsAreRefusedBeforeAnythingIsBuilt() {
        try {
            RootedLauncher.launcher(RootedLauncher.Verb.SWITCH, a("8; reboot", "1"), SHA, 100);
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("not a plain word"));
        }
        try {
            RootedLauncher.launcher(RootedLauncher.Verb.STATUS, Collections.<String>emptyList(), "abc", 100);
            fail();
        } catch (IllegalArgumentException expected) {
            assertEquals("bad script hash", expected.getMessage());
        }
        try {
            RootedLauncher.launcher(RootedLauncher.Verb.STATUS, Collections.<String>emptyList(), SHA, 0);
            fail();
        } catch (IllegalArgumentException expected) {
            assertEquals("bad script size", expected.getMessage());
        }
    }

    @Test
    public void pathsOfTheLayoutAreChecked() {
        RootedLauncher.Layout bad = new RootedLauncher.Layout("/data/x y", "/system/bin/sh", "/proc", "0", "0:0");
        try {
            RootedLauncher.launcher(RootedLauncher.Verb.STATUS, Collections.<String>emptyList(), SHA, 100, bad);
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().startsWith("bad path"));
        }
    }

    @Test
    public void plainPathsAreAcceptedAndOddOnesNot() {
        assertTrue(RootedLauncher.validPath("bin/xnuhost"));
        assertTrue(RootedLauncher.validPath("NOTICE"));
        assertTrue(RootedLauncher.validPath("lib/libfoo-1.2+b.so"));
        assertFalse(RootedLauncher.validPath(""));
        assertFalse(RootedLauncher.validPath("a//b"));
        assertFalse(RootedLauncher.validPath("a/"));
        assertFalse(RootedLauncher.validPath(".hidden"));
        assertFalse(RootedLauncher.validPath("a/.b"));
        assertFalse(RootedLauncher.validPath("a/../b"));
    }
}

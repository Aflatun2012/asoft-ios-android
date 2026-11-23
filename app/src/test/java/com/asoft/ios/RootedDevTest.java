package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The development tools' pure parts: what they may be asked, the text for `su -c`, and the words for what came back. */
public class RootedDevTest {
    private static final String APK = "/data/app/~~Zx9-aB_cD==/com.asoft.ios.dev-qW3rT_yU==/base.apk";
    private static final byte[] SCRIPT = "#!/system/bin/sh\necho hi\n".getBytes(StandardCharsets.UTF_8);

    private static List<String> a(String... s) {
        return new ArrayList<>(Arrays.asList(s));
    }

    @Test
    public void onlyTheBootScreenOfThisAppsApkForTenToSixtySecondsIsAsked() {
        assertTrue(RootedDev.problems("bootscreen", a(APK, "30")).isEmpty());
        assertTrue(RootedDev.problems("bootscreen", a(APK, "10")).isEmpty());
        assertTrue(RootedDev.problems("bootscreen", a(APK, "60")).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK, "9")).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK, "61")).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK, "090")).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK, "x")).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK)).isEmpty());
        assertFalse(RootedDev.problems("bootscreen", a(APK, "30", "30")).isEmpty());
        assertFalse(RootedDev.problems("reboot", a(APK, "30")).isEmpty());
        assertFalse(RootedDev.problems("", a()).isEmpty());
        for (String bad : new String[] {"/data/app/x/com.evil.app/base.apk", "/data/local/tmp/com.asoft.ios/base.apk",
            "/data/app/../../tmp/com.asoft.ios/base.apk", "/data/app/a b/com.asoft.ios/base.apk", "/data/app/x/com.asoft.ios/base.apk;reboot",
            "/data/app/x/com.asoft.ios/base.apk\n", "/data/app/x/com.asoft.ios/base.apk'", "com.asoft.ios/base.apk", ""}) {
            assertFalse(bad, RootedDev.problems("bootscreen", a(bad, "30")).isEmpty());
        }
        StringBuilder longPath = new StringBuilder("/data/app/");
        while (longPath.length() < 301) {
            longPath.append("a");
        }
        assertFalse(RootedDev.problems("bootscreen", a(longPath + "/com.asoft.ios/base.apk", "30")).isEmpty());
        assertEquals(10, RootedDev.BOOT_MIN);
        assertEquals(60, RootedDev.BOOT_MAX);
        assertEquals(30, RootedDev.BOOT_SECONDS);
        assertEquals(60, RootedDev.RETURN_FIRST);
    }

    @Test
    public void theCommandIsASetLineAndTheScript() {
        String c = RootedDev.command(SCRIPT, "bootscreen", a(APK, "30"));
        assertTrue(c, c.startsWith("set -- 'bootscreen' '" + APK + "' '30'\n#!/system/bin/sh\n"));
        assertEquals("set -- 'bootscreen' '" + APK + "' '30'\n" + new String(SCRIPT, StandardCharsets.UTF_8), c);
    }

    @Test
    public void aCommandWithAQuoteASpaceANewlineOrATextThatCannotRunIsRefused() {
        for (String bad : new String[] {APK + "'", "/data/app/x y/com.asoft.ios/base.apk", APK + "\nreboot"}) {
            refused(SCRIPT, "bootscreen", a(bad, "30"));
        }
        refused(SCRIPT, "bootscreen", a(APK, "30'"));
        refused(SCRIPT, "bootscreen", a(APK, "3 0"));
        refused(SCRIPT, "bootscreen'", a(APK, "30"));
        refused("#!/system/bin/sh\r\necho hi\r\n".getBytes(StandardCharsets.UTF_8), "bootscreen", a(APK, "30"));
        refused("echo no shebang, but long enough\n".getBytes(StandardCharsets.UTF_8), "bootscreen", a(APK, "30"));
        byte[] big = new byte[65537];
        Arrays.fill(big, (byte) 'a');
        System.arraycopy(SCRIPT, 0, big, 0, SCRIPT.length);
        refused(big, "bootscreen", a(APK, "30"));
    }

    private static void refused(byte[] script, String verb, List<String> args) {
        try {
            RootedDev.command(script, verb, args);
            fail("no refusal");
        } catch (IllegalArgumentException expected) {
            assertFalse(String.valueOf(expected.getMessage()).isEmpty());
        }
    }

    @Test
    public void theSummarySaysWhatTheBootScreenDid() {
        List<String> drawn = a("rooted-bootscreen: alone: the stages by the clock for 30 s", "rooted-bootscreen: layer up, 1440x3120",
                "rooted-bootscreen: first frame after 5 ms", "rooted-bootscreen: layer removed");
        assertEquals("The boot screen was shown for 30 s (layer 1440x3120, first frame after 5 ms).", RootedDev.bootScreenSummary(drawn, 30));
        // what is missing is left out
        assertEquals("The boot screen was shown for 12 s (first frame after 70 ms).",
                RootedDev.bootScreenSummary(a("rooted-bootscreen: first frame after 70 ms"), 12));
    }

    @Test
    public void aBootScreenThatDidNotDrawGivesItsLastWordOrNone() {
        List<String> failed = a("rooted-bootscreen: layer up, 1080x2340", "rooted-bootscreen: ended: java.lang.NoSuchMethodException: x",
                "java.lang.NoSuchMethodException: x", "\tat a.b.C.d(C.java:1)");
        assertEquals("The boot screen did not draw: ended: java.lang.NoSuchMethodException: x", RootedDev.bootScreenSummary(failed, 30));
        assertEquals("The boot screen did not draw: it said nothing", RootedDev.bootScreenSummary(a(), 30));
        assertEquals("The boot screen did not draw: it said nothing", RootedDev.bootScreenSummary(a("some other line"), 30));
    }
}

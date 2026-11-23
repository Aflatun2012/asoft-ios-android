package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** Android's phantom process killer against the hosted mode (HostedPhantom decides, HostedLimitText words it). */
public class HostedPhantomTest {
    private static HostedPhantom.Reading reading(int sdk, String monitor) {
        HostedPhantom.Reading r = new HostedPhantom.Reading();
        r.sdk = sdk;
        r.monitor = monitor;
        return r;
    }

    private static HostedPhantom.Reading withLimit(int sdk, String monitor, long max) {
        HostedPhantom.Reading r = reading(sdk, monitor);
        r.maxRead = true;
        r.max = max;
        return r;
    }

    // -- the decision

    @Test
    public void androidElevenAndOlderHaveNoLimit() {
        assertEquals(HostedPhantom.State.NOT_APPLICABLE, HostedPhantom.decide(reading(30, null)));
        assertEquals(HostedPhantom.State.NOT_APPLICABLE, HostedPhantom.decide(reading(29, "true")));
        assertFalse(HostedPhantom.blocksStart(HostedPhantom.State.NOT_APPLICABLE));
    }

    @Test
    public void aStockPhoneWithNothingReadIsAssumedToHaveTheLimitOn() {
        // Android 14, the switch not set, no pairing: the app cannot read the number, so Android's own 32 is assumed
        HostedPhantom.State s = HostedPhantom.decide(reading(34, null));
        assertEquals(HostedPhantom.State.ASSUMED_ON, s);
        assertTrue(HostedPhantom.blocksStart(s));
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(reading(34, "true")));
        // an empty or odd value is not "false"
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(reading(34, "")));
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(reading(34, "0")));
    }

    @Test
    public void theDeveloperOptionsSwitchTurnsItOff() {
        // "Disable child process restrictions" writes settings_enable_monitor_phantom_procs = false (Android 14 and later)
        HostedPhantom.State s = HostedPhantom.decide(reading(34, "false"));
        assertEquals(HostedPhantom.State.MONITOR_OFF, s);
        assertFalse(HostedPhantom.blocksStart(s));
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(reading(37, " FALSE ")));
        // Android 12L and 13 honour the setting too
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(reading(32, "false")));
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(reading(33, "false")));
    }

    @Test
    public void androidTwelveIgnoresTheSwitchSoOnlyTheNumberCounts() {
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(reading(31, "false")));
        assertEquals(HostedPhantom.State.LIFTED, HostedPhantom.decide(withLimit(31, "false", 2147483647L)));
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.decide(withLimit(31, "false", -1)));
    }

    @Test
    public void aLimitReadThroughAdbDecidesBothWays() {
        // the S25 of the dev phone: device_config max_phantom_processes 2147483647, the switch not set
        HostedPhantom.State lifted = HostedPhantom.decide(withLimit(37, null, 2147483647L));
        assertEquals(HostedPhantom.State.LIFTED, lifted);
        assertFalse(HostedPhantom.blocksStart(lifted));
        // not set in the device config: Android's own 32
        HostedPhantom.State dflt = HostedPhantom.decide(withLimit(37, null, -1));
        assertEquals(HostedPhantom.State.IN_FORCE, dflt);
        assertTrue(HostedPhantom.blocksStart(dflt));
        // a limit that is raised but not enough (iOS 27 is 217-279 processes)
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.decide(withLimit(37, null, 256)));
        assertEquals(HostedPhantom.State.LIFTED, HostedPhantom.decide(withLimit(37, null, HostedPhantom.NEEDED)));
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.decide(withLimit(37, null, HostedPhantom.NEEDED - 1)));
        // the switch off wins over a low number: Android is not monitoring
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(withLimit(37, "false", 32)));
        assertTrue(HostedPhantom.NEEDED > 279);
    }

    @Test
    public void theUsersWordIsNotTaken() {
        // nothing read and no pairing: the limit is assumed on, whatever the user says (there is no way to say it)
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(reading(37, null)));
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            assertFalse(s.name(), s.name().contains("ACK"));
        }
    }

    @Test
    public void theMonitorFlagIsTheSettingThenTheSwitchsPropertyThenNothing() {
        HostedPhantom.Reading r = reading(34, "true");
        r.property = "false";
        assertEquals("the setting wins over the property", "true", r.monitorInForce());
        r.monitor = " FALSE ";
        r.property = "true";
        assertEquals("false", r.monitorInForce());
        // the property alone (the Developer switch writes only that)
        r = reading(34, null);
        r.property = "false";
        assertEquals("false", r.monitorInForce());
        r.property = "true";
        assertEquals("true", r.monitorInForce());
        // an odd setting does not hide the property
        r = reading(34, "0");
        r.property = "false";
        assertEquals("false", r.monitorInForce());
        // neither: Android's default (on)
        assertNull(reading(34, null).monitorInForce());
        assertNull(reading(34, "").monitorInForce());
    }

    @Test
    public void theSwitchsPropertyAloneLiftsTheLimitFromAndroid12L() {
        HostedPhantom.Reading r = reading(34, null);
        r.property = "false";
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(r));
        r.sdk = 37;
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(r));
        r.sdk = 32;
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(r));
        // Android 12 ignores the flag: the number is all that counts
        r.sdk = 31;
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(r));
        // the property "true" is the monitor on
        r.sdk = 34;
        r.property = "true";
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(r));
        // the setting "true" with the property "false": the setting wins, the monitor is on
        r.monitor = "true";
        r.property = "false";
        assertEquals(HostedPhantom.State.ASSUMED_ON, HostedPhantom.decide(r));
    }

    @Test
    public void aPhoneWhereDeveloperOptionsAreBlockedCannotLiftIt() {
        HostedPhantom.Reading r = reading(34, null);
        r.devBlocked = true;
        assertEquals(HostedPhantom.State.CANNOT_LIFT, HostedPhantom.decide(r));
        // no outright refusal: such a phone starts from the warning, and only from it
        assertFalse(HostedPhantom.blocksStart(HostedPhantom.State.CANNOT_LIFT));
        assertTrue(HostedPhantom.startsAfterWarning(HostedPhantom.State.CANNOT_LIFT));
        assertFalse(HostedPhantom.mayStart(HostedPhantom.State.CANNOT_LIFT, false));
        assertTrue(HostedPhantom.mayStart(HostedPhantom.State.CANNOT_LIFT, true));
        assertTrue(HostedPhantom.limitOn(HostedPhantom.State.CANNOT_LIFT));
        // a number read as too low on such a phone is the same
        r.maxRead = true;
        r.max = 32;
        assertEquals(HostedPhantom.State.CANNOT_LIFT, HostedPhantom.decide(r));
        // but a limit seen lifted is lifted, blocked or not
        r.max = 2147483647L;
        assertEquals(HostedPhantom.State.LIFTED, HostedPhantom.decide(r));
        HostedPhantom.Reading off = reading(34, null);
        off.property = "false";
        off.devBlocked = true;
        assertEquals(HostedPhantom.State.MONITOR_OFF, HostedPhantom.decide(off));
        // no limit before Android 12, whoever blocks what
        HostedPhantom.Reading old = reading(30, null);
        old.devBlocked = true;
        assertEquals(HostedPhantom.State.NOT_APPLICABLE, HostedPhantom.decide(old));
    }

    @Test
    public void whatEachAndroidOffersIsATable() {
        assertEquals(HostedPhantom.Ways.NO_LIMIT, HostedPhantom.waysFor(30));
        assertEquals(HostedPhantom.Ways.NUMBER_BY_ADB, HostedPhantom.waysFor(31));
        assertEquals(HostedPhantom.Ways.FLAG_OR_NUMBER_BY_ADB, HostedPhantom.waysFor(32));
        assertEquals(HostedPhantom.Ways.FLAG_OR_NUMBER_BY_ADB, HostedPhantom.waysFor(33));
        assertEquals(HostedPhantom.Ways.DEVELOPER_SWITCH, HostedPhantom.waysFor(34));
        assertEquals(HostedPhantom.Ways.DEVELOPER_SWITCH, HostedPhantom.waysFor(37));
        assertEquals("persist.sys.fflag.override.settings_enable_monitor_phantom_procs", HostedPhantom.PROPERTY);
    }

    @Test
    public void aDevFileCanSkipTheCheck() {
        HostedPhantom.Reading r = reading(37, null);
        r.skipped = true;
        assertEquals(HostedPhantom.State.SKIPPED, HostedPhantom.decide(r));
        assertFalse(HostedPhantom.blocksStart(HostedPhantom.State.SKIPPED));
        // ... except on an Android without the limit, which is no concern anyway
        r.sdk = 30;
        assertEquals(HostedPhantom.State.NOT_APPLICABLE, HostedPhantom.decide(r));
    }

    @Test
    public void onlyALimitNotSeenLiftedBlocksAStart() {
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            boolean liftable = s == HostedPhantom.State.IN_FORCE || s == HostedPhantom.State.ASSUMED_ON;
            boolean cannot = s == HostedPhantom.State.CANNOT_LIFT;
            assertEquals(s.toString(), liftable, HostedPhantom.blocksStart(s));
            assertEquals(s.toString(), cannot, HostedPhantom.startsAfterWarning(s));
            assertEquals(s.toString(), liftable || cannot, HostedPhantom.limitOn(s));
            assertEquals(s.toString(), liftable || cannot, HostedPhantom.opensLimitScreen(s));
            // a plain start goes ahead only where the limit is out of the way
            assertEquals(s.toString(), !liftable && !cannot, HostedPhantom.mayStart(s, false));
            // the warning opens the phone where the limit cannot be lifted, and nothing else: where it can be lifted the start
            // waits for that, whatever the start says of itself
            assertEquals(s.toString(), !liftable, HostedPhantom.mayStart(s, true));
            // the words follow the decision: a refusal exactly where a start may not go ahead
            assertEquals(s.toString(), HostedPhantom.mayStart(s, false), HostedLimitText.refusal(s, false) == null);
            assertEquals(s.toString(), HostedPhantom.mayStart(s, true), HostedLimitText.refusal(s, true) == null);
        }
    }

    // -- through adb's shell

    @Test
    public void theReadCommandAsksForTheSettingTheNumberAndTheProperty() {
        assertEquals("settings get global settings_enable_monitor_phantom_procs; echo ---; device_config get activity_manager max_phantom_processes"
                        + "; echo ---; echo p=$(getprop persist.sys.fflag.override.settings_enable_monitor_phantom_procs)",
                HostedPhantom.readCommand());
    }

    @Test
    public void adbsAnswerIsReadAsTheS25GivesIt() {
        // the dev S25: the setting is not set ("null"), the number is lifted, the property is not set
        HostedPhantom.AdbRead r = HostedPhantom.parseRead("null\n---\n2147483647\n---\np=\n");
        assertNotNull(r);
        assertNull(r.monitor);
        assertEquals(2147483647L, r.max);
        assertNull(r.property);
        // a stock phone: nothing set at all
        r = HostedPhantom.parseRead("null\n---\nnull\n---\np=\n");
        assertNull(r.monitor);
        assertEquals(-1, r.max);
        assertNull(r.property);
        // the setting "false"; adb shell prints CRLF on some phones
        r = HostedPhantom.parseRead("false\r\n---\r\nnull\r\n---\r\np=\r\n");
        assertEquals("false", r.monitor);
        assertEquals(-1, r.max);
        r = HostedPhantom.parseRead("true\n---\n32\n---\np=");
        assertEquals("true", r.monitor);
        assertEquals(32, r.max);
        // a value that is not set prints the word null (settings get, device_config get): that is all that reads as "not set"
        r = HostedPhantom.parseRead("null\n---\nnull\n---\np=\n");
        assertNull(r.monitor);
        assertEquals(-1, r.max);
    }

    @Test
    public void theSwitchsPropertyIsReadFromTheThirdSection() {
        HostedPhantom.AdbRead r = HostedPhantom.parseRead("null\n---\nnull\n---\np=\n");
        assertNull(r.property);
        r = HostedPhantom.parseRead("null\n---\nnull\n---\np=true\n");
        assertEquals("true", r.property);
        r = HostedPhantom.parseRead("null\n---\nnull\n---\np=false");
        assertEquals("false", r.property);
        r = HostedPhantom.parseRead("null\n---\nnull\n---\n  p=false  \n");
        assertEquals("false", r.property);
        // a missing third section, or one that is not "p=" with nothing, true or false, is no reading
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n"));
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\n"));
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\nfalse\n"));
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\np=maybe\n"));
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\np=1; rm -rf /data\n"));
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\ngetprop: not found\n"));
        // a fourth section is not what the command prints
        assertNull(HostedPhantom.parseRead("null\n---\nnull\n---\np=\n---\np=\n"));
    }

    @Test
    public void anEmptySectionIsAReadThatFailedNotAValueThatIsNotSet() {
        // a settings get or device_config get that printed nothing (the shell failed, no permission): never "no switch, limit 32",
        // which would become the lift's "before" and have Undo delete both settings
        assertNull(HostedPhantom.parseRead("\n---\n\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("---\n---\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("\n---\nnull\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("   \n---\n   \n---\np=\n"));
        // one empty section is enough to fail the read
        assertNull(HostedPhantom.parseRead("true\n---\n\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("\n---\n2147483647\n---\np=\n"));
    }

    @Test
    public void anAnswerThatIsNotTheReadIsRefusedNotGuessed() {
        assertNull(HostedPhantom.parseRead(null));
        assertNull(HostedPhantom.parseRead(""));
        assertNull(HostedPhantom.parseRead("null\nnull\n"));
        assertNull(HostedPhantom.parseRead("Error: could not access the Content Provider\n---\nnull\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("null\n---\ncmd: Can't find service: device_config\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n-5\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n1234567890123\n---\np=\n"));
        assertNull(HostedPhantom.parseRead("maybe\n---\nnull\n---\np=\n"));
    }

    @Test
    public void theLiftIsTheTwoSettingsAndNothingElse() {
        assertEquals("settings put global settings_enable_monitor_phantom_procs false; device_config put activity_manager"
                + " max_phantom_processes 2147483647", HostedPhantom.applyCommand());
    }

    @Test
    public void theUndoPutsBackWhatWasThereAndDeletesWhatWasNot() {
        HostedPhantom.AdbRead none = new HostedPhantom.AdbRead();
        assertEquals("settings delete global settings_enable_monitor_phantom_procs; device_config delete activity_manager max_phantom_processes",
                HostedPhantom.undoCommand(none));
        HostedPhantom.AdbRead was = new HostedPhantom.AdbRead();
        was.monitor = "true";
        was.max = 64;
        assertEquals("settings put global settings_enable_monitor_phantom_procs true; device_config put activity_manager max_phantom_processes 64",
                HostedPhantom.undoCommand(was));
        was.monitor = "false";
        assertTrue(HostedPhantom.undoCommand(was).startsWith("settings put global settings_enable_monitor_phantom_procs false;"));
    }

    @Test
    public void nothingFromThePhoneReachesTheShellAsText() {
        // whatever string a read held, only true, false, a number or a delete is ever put in a command
        HostedPhantom.AdbRead odd = new HostedPhantom.AdbRead();
        odd.monitor = "1; rm -rf /data";
        odd.max = 5;
        String cmd = HostedPhantom.undoCommand(odd);
        assertFalse(cmd, cmd.contains("rm -rf"));
        assertTrue(cmd, cmd.startsWith("settings put global settings_enable_monitor_phantom_procs true;"));
        // and parseRead never lets such a string through in the first place
        assertNull(HostedPhantom.parseRead("1; rm -rf /data\n---\n5\n---\np=\n"));
    }

    @Test
    public void aLiftIsCountedOnlyWhenTheReadAfterItShowsItLifted() {
        HostedPhantom.AdbRead after = new HostedPhantom.AdbRead();
        after.monitor = "false";
        after.max = 2147483647L;
        assertTrue(HostedPhantom.liftedBy(after, 37));
        after.monitor = null;
        assertTrue(HostedPhantom.liftedBy(after, 37));
        after.max = -1;
        assertFalse(HostedPhantom.liftedBy(after, 37));
        after.monitor = "false";
        assertTrue("the switch off is enough on Android 13 and later", HostedPhantom.liftedBy(after, 33));
        assertFalse("Android 12 ignores the switch", HostedPhantom.liftedBy(after, 31));
        // the Developer switch's property counts the same on Android 12L and later
        HostedPhantom.AdbRead viaProperty = new HostedPhantom.AdbRead();
        viaProperty.property = "false";
        assertTrue(HostedPhantom.liftedBy(viaProperty, 34));
        assertFalse(HostedPhantom.liftedBy(viaProperty, 31));
    }

    @Test
    public void theUndoAndTheComparisonLeaveTheSwitchsPropertyAlone() {
        HostedPhantom.AdbRead a = read("true", 64), b = read("true", 64);
        a.property = "false";
        assertTrue(HostedPhantom.sameValues(a, b));
        assertFalse(HostedPhantom.undoCommand(a).contains("getprop"));
        assertFalse(HostedPhantom.undoCommand(a).contains("persist."));
        assertFalse(HostedPhantom.applyCommand().contains("persist."));
    }

    // -- how a run ended

    private static final long OK_KB = 2L * 1024 * 1024, LOW_KB = 600L * 1024;

    @Test
    public void aKillWithTheLimitOnIsAndroidCuttingTheChildProcesses() {
        String t = HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, OK_KB);
        assertTrue(t, t.startsWith("; Android cut the child processes: its limit on an app's child processes (Android 12 and later) is on here"));
        assertTrue(t, t.contains("Disable child process restrictions"));
        assertFalse(t, t.contains("short of memory"));
        assertEquals("xnuhost was ended by signal 9 (KILL)" + t, HostedRun.exitText(9, t));
    }

    @Test
    public void aKillWithTheLimitUnreadableSaysTheAppCouldNotTell() {
        String t = HostedPhantom.killText(37, HostedPhantom.State.ASSUMED_ON, OK_KB);
        assertTrue(t, t.startsWith("; Android cut the child processes: "));
        assertTrue(t, t.contains("unless it was lifted, and the app could not tell"));
    }

    @Test
    public void aShortOfMemoryRunNamesBothWhenTheLimitIsOn() {
        String t = HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, LOW_KB);
        assertTrue(t, t.contains("Android cut the child processes"));
        assertTrue(t, t.endsWith("The phone was also short of memory, which ends processes the same way."));
        // no sample counts as possibly short
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, -1).contains("also short of memory"));
    }

    @Test
    public void aKillWhereTheLimitIsLiftedIsTheMemoryOne() {
        for (HostedPhantom.State s : new HostedPhantom.State[] {HostedPhantom.State.LIFTED, HostedPhantom.State.MONITOR_OFF}) {
            String t = HostedPhantom.killText(37, s, LOW_KB);
            assertEquals(s.toString(), "; Android ends an app's processes this way when the phone is short of memory"
                    + " (the child process limit is lifted on this phone)", t);
            assertFalse(t, t.contains("cut the child"));
        }
    }

    @Test
    public void aKillWhereTheCheckWasSkippedIsTheChildLimitFirstWhenMemoryWasFine() {
        String fine = HostedPhantom.killText(37, HostedPhantom.State.SKIPPED, OK_KB);
        assertTrue(fine, fine.startsWith("; the phone did not look short of memory, so it may be Android's limit on an app's child processes"));
        assertTrue(fine, fine.contains("which a dev build was told not to check"));
        assertFalse(fine, fine.contains("taken as lifted"));
        assertTrue(fine, fine.endsWith("Otherwise Android ends an app's processes this way when the phone is short of memory"));
        String low = HostedPhantom.killText(37, HostedPhantom.State.SKIPPED, LOW_KB);
        assertTrue(low, low.startsWith("; Android ends an app's processes this way when the phone is short of memory. It may also be"));
    }

    @Test
    public void aKillWhereTheLimitCannotBeLiftedIsTheLimitsToo() {
        String t = HostedPhantom.killText(37, HostedPhantom.State.CANNOT_LIFT, OK_KB);
        assertTrue(t, t.startsWith("; Android cut the child processes: "));
        assertTrue(t, t.contains("is on here"));
        // no way out is named where there is none: what the warning said, in short
        assertTrue(t, t.endsWith(HostedLimitText.CANNOT_LIFT_SHORT));
        assertFalse(t, t.contains("lifts it"));
        assertFalse(t, t.contains("shows the other ways"));
        // the liftable states still name the way out
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, OK_KB).endsWith(HostedLimitText.HOW_TO_LIFT_SHORT));
        // and a phone short of memory says that as well
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.CANNOT_LIFT, LOW_KB)
                .endsWith(HostedLimitText.CANNOT_LIFT_SHORT + " The phone was also short of memory, which ends processes the same way."));
    }

    @Test
    public void theWarningSaysWhatAndroidDoesAndWhatToDo() {
        String w = HostedLimitText.WARNING;
        assertTrue(w, w.startsWith("iOS 27 runs as about 250 small processes of this app"));
        assertTrue(w, w.contains("past a limit of 32. With that limit on, Android can end iOS 27 at once"));
        assertTrue(w, w.contains("leaves the screen or comes back to it"));
        assertTrue(w, w.contains("108 of iOS 27's 140 processes"));
        assertTrue(w, w.contains("about every five minutes"));
        // it is no promise of a start that waits for a lift: that is the other screen's sentence
        assertFalse(w, w.contains("only once it sees the limit lifted"));
        String a = HostedLimitText.warningAdvice();
        assertEquals(3, a.split("\n").length);
        assertTrue(a, a.startsWith("• Keep iOS 27 on the screen for the first ten minutes after Start"));
        assertTrue(a, a.contains("The small window may count as leaving."));
        assertTrue(a, a.contains("smaller, not gone"));
        assertTrue(a, a.endsWith("• What iOS had not saved when it happens is lost."));
        assertEquals("Start iOS 27 anyway", HostedLimitText.START_ANYWAY);
        assertEquals("If you start it anyway", HostedLimitText.WARNING_HEAD);
    }

    @Test
    public void beforeAndroidTwelveAKillIsMemory() {
        String t = HostedPhantom.killText(30, HostedPhantom.State.NOT_APPLICABLE, OK_KB);
        assertEquals("; Android ends an app's processes this way when the phone is short of memory", t);
    }

    @Test
    public void theExitTextKeepsItsOldWordsWithoutADetail() {
        assertEquals("xnuhost was ended by signal 9 (KILL: Android or the app)", HostedRun.exitText(9));
        assertEquals("xnuhost was ended by signal 9 (KILL: Android or the app)", HostedRun.exitText(9, null));
        // the detail is for a KILL only
        assertEquals("xnuhost was ended by signal 11", HostedRun.exitText(11, "; whatever"));
        assertEquals("iOS 27 shut down", HostedRun.exitText(0, "; whatever"));
        assertEquals(9, HostedRun.signalOf(9));
        assertEquals(0, HostedRun.signalOf(4 << 8));
        assertEquals(0, HostedRun.signalOf(-1));
    }

    // -- the words

    @Test
    public void thePanelWarnsOnlyWhereTheLimitIsInTheWay() {
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.LIFTED));
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.MONITOR_OFF));
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.NOT_APPLICABLE));
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.SKIPPED));
        assertEquals("Android's limit on child processes is on, which would cut iOS 27 off. Start shows how to lift it.",
                HostedLimitText.panelWarning(HostedPhantom.State.IN_FORCE));
        assertEquals("Android's limit on child processes has to be lifted before iOS 27 starts, and the app does not see it lifted. Start shows how.",
                HostedLimitText.panelWarning(HostedPhantom.State.ASSUMED_ON));
        String cannot = HostedLimitText.panelWarning(HostedPhantom.State.CANNOT_LIFT);
        assertTrue(cannot, cannot.contains("cannot be lifted on this phone"));
        assertTrue(cannot, cannot.endsWith("so Android may end iOS 27 when the app leaves the screen. Start shows what to expect."));
        assertFalse(cannot, cannot.contains("does not start"));
    }

    @Test
    public void aRefusedStartSaysWhatToDo() {
        assertNull(HostedLimitText.refusal(HostedPhantom.State.LIFTED));
        assertNull(HostedLimitText.refusal(HostedPhantom.State.SKIPPED));
        assertTrue(HostedLimitText.refusal(HostedPhantom.State.IN_FORCE).contains("would be cut off"));
        assertEquals("Android's limit on child processes has to be lifted first, and the app does not see it lifted. Start on the home screen shows how.",
                HostedLimitText.refusal(HostedPhantom.State.ASSUMED_ON));
        // where it cannot be lifted, a start that did not come from the warning is sent to it; one that did goes ahead
        String cannot = HostedLimitText.refusal(HostedPhantom.State.CANNOT_LIFT);
        assertTrue(cannot, cannot.contains("cannot be lifted here"));
        assertTrue(cannot, cannot.endsWith("so iOS 27 starts only from its warning: Start on the home screen shows it."));
        assertEquals(cannot, HostedLimitText.refusal(HostedPhantom.State.CANNOT_LIFT, false));
        assertNull(HostedLimitText.refusal(HostedPhantom.State.CANNOT_LIFT, true));
        // the warning's word opens nothing where the limit can be lifted
        assertEquals(HostedLimitText.refusal(HostedPhantom.State.IN_FORCE), HostedLimitText.refusal(HostedPhantom.State.IN_FORCE, true));
        assertEquals(HostedLimitText.refusal(HostedPhantom.State.ASSUMED_ON), HostedLimitText.refusal(HostedPhantom.State.ASSUMED_ON, true));
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            // exactly the states where a plain start does not go ahead have a refusal text, and the panel warns for the same ones
            assertEquals(s.toString(), !HostedPhantom.mayStart(s, false), HostedLimitText.refusal(s) != null);
            assertEquals(s.toString(), HostedPhantom.opensLimitScreen(s), HostedLimitText.panelWarning(s) != null);
        }
    }

    @Test
    public void theStepsDependOnTheAndroidVersion() {
        List<String> steps = HostedLimitText.settingsSteps(34);
        assertEquals(3, steps.size());
        assertTrue(steps.get(1), steps.get(1).contains("Disable child process restrictions"));
        assertEquals(3, HostedLimitText.settingsSteps(37).size());
        // Android 12 and 13 have no switch: no steps, and the note says what to do instead
        assertTrue(HostedLimitText.settingsSteps(33).isEmpty());
        assertTrue(HostedLimitText.settingsSteps(31).isEmpty());
        assertTrue(HostedLimitText.noSwitchNote(33).contains("adb shell settings put global settings_enable_monitor_phantom_procs false"));
        assertTrue(HostedLimitText.noSwitchNote(31).contains("adb shell device_config put activity_manager max_phantom_processes 2147483647"));
        assertTrue(HostedLimitText.noSwitchNote(33).startsWith("Android 13 has no switch"));
        assertTrue(HostedLimitText.noSwitchNote(32).startsWith("Android 12L has no switch"));
        assertTrue(HostedLimitText.noSwitchNote(32).contains("settings put global settings_enable_monitor_phantom_procs false"));
        assertTrue(HostedLimitText.noSwitchNote(31).startsWith("Android 12 has no switch"));
    }

    @Test
    public void theHeadlineAndTheFindingSayWhatWasRead() {
        assertEquals("Android's child process limit is on", HostedLimitText.headline(HostedPhantom.State.IN_FORCE));
        assertEquals("Android's child process limit has to be lifted", HostedLimitText.headline(HostedPhantom.State.ASSUMED_ON));
        assertEquals("Android's child process limit cannot be lifted here", HostedLimitText.headline(HostedPhantom.State.CANNOT_LIFT));
        assertEquals("Android's child process limit is lifted", HostedLimitText.headline(HostedPhantom.State.LIFTED));
        HostedPhantom.Reading stock = withLimit(37, null, -1);
        assertEquals("Read through Wireless debugging: the limit is 32 child processes (Android's own, nothing sets another),"
                + " and \"Disable child process restrictions\" in Developer options is not on, as far as the app can read.",
                HostedLimitText.finding(HostedPhantom.State.IN_FORCE, stock));
        HostedPhantom.Reading unread = reading(37, null);
        unread.property = "true";
        String f = HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, unread);
        assertTrue(f, f.contains("\"Disable child process restrictions\" in Developer options is off"));
        // a setting that is there decides before the switch: the words name it, not the switch
        HostedPhantom.Reading bySetting = reading(37, "true");
        bySetting.property = "false";
        String s = HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, bySetting);
        assertTrue(s, s.contains("the setting settings_enable_monitor_phantom_procs is true, which Android reads before the switch in Developer options"));
        assertFalse(s, s.contains("restrictions\" in Developer options is on"));
        assertTrue(HostedLimitText.SWITCH_RESET_NOTE, HostedLimitText.SWITCH_RESET_NOTE.contains("until Developer options themselves are switched off"));
        assertTrue(f, f.contains("can only be read through adb"));
        assertTrue(f, f.endsWith("this app is not paired with Wireless debugging, so the limit does not count as lifted."));
        // Android 12 to 13 have no switch: the words speak of the setting
        String old = HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, reading(33, null));
        assertTrue(old, old.contains("the setting settings_enable_monitor_phantom_procs is not set"));
        assertFalse(old, old.contains("Developer options"));
        assertTrue(HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, reading(31, "true")).contains("is true (Android 12 ignores it)"));
        assertTrue(HostedLimitText.finding(HostedPhantom.State.LIFTED, withLimit(37, null, 2147483647L)).contains("2147483647"));
        // the switch ON is the flag false: never "the switch is off" for a lifted limit
        HostedPhantom.Reading viaProperty = reading(37, null);
        viaProperty.property = "false";
        String off = HostedLimitText.finding(HostedPhantom.State.MONITOR_OFF, viaProperty);
        assertTrue(off, off.contains("\"Disable child process restrictions\" in Developer options is on"));
        assertFalse(off, off.contains("is off"));
        assertTrue(HostedLimitText.finding(HostedPhantom.State.MONITOR_OFF, reading(33, "false")).contains("settings_enable_monitor_phantom_procs is false"));
        String blocked = HostedLimitText.finding(HostedPhantom.State.CANNOT_LIFT, reading(37, null));
        assertTrue(blocked, blocked.contains("blocked on this phone by its administrator"));
        assertTrue(blocked, blocked.endsWith("so neither the switch nor Wireless debugging can lift the limit."));
        // the phone starts from the warning: nothing says it does not start
        assertFalse(blocked, blocked.contains("does not start"));
    }

    @Test
    public void noWordLeavesTheStartToTheUsersWord() {
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            for (String t : new String[] {HostedLimitText.panelWarning(s), HostedLimitText.refusal(s), HostedLimitText.headline(s),
                    HostedLimitText.finding(s, reading(37, null))}) {
                assertTrue(s + ": " + t, t == null || !t.contains("another way"));
            }
        }
        assertFalse(HostedLimitText.WHY.contains("another way"));
        assertFalse(HostedLimitText.confirmBody(read(null, -1)).contains("another way"));
    }

    @Test
    public void theWhySaysWhyTheStartWaitsForTheLimitToBeSeenLifted() {
        assertTrue(HostedLimitText.WHY, HostedLimitText.WHY.contains("starts iOS 27 only once it sees the limit lifted"));
        assertTrue(HostedLimitText.WHY, HostedLimitText.WHY.contains("108 of its 140 processes"));
    }

    @Test
    public void theSwitchUnseenNoteTellsWhatToDo() {
        String n = HostedLimitText.switchUnseenNote();
        assertTrue(n, n.contains("does not let apps read that switch"));
        assertTrue(n, n.contains("Pair Wireless debugging"));
    }

    @Test
    public void theLogLineSaysWhatWasRead() {
        HostedPhantom.Reading r = reading(37, null);
        r.property = "false";
        assertEquals("setting not set, switch property false, number not read", HostedLimitText.readSummary(r));
        r = withLimit(34, "true", -1);
        assertEquals("setting true, switch property not set, number not set", HostedLimitText.readSummary(r));
        r.max = 2147483647L;
        r.devBlocked = true;
        assertEquals("setting true, switch property not set, number 2147483647, developer options blocked", HostedLimitText.readSummary(r));
        // a value that only the read through adb gave: this phone does not let the app read it itself
        r = withLimit(37, null, 2147483647L);
        r.property = "false";
        r.propertyViaAdb = true;
        assertEquals("setting not set, switch property false (only through adb), number 2147483647", HostedLimitText.readSummary(r));
        r.monitor = "false";
        r.monitorViaAdb = true;
        assertTrue(HostedLimitText.readSummary(r).startsWith("setting false (only through adb), switch property false (only through adb)"));
    }

    @Test
    public void aRunNobodySawEndIsToldAfterTheLastRunTime() {
        String t = HostedData.unseenEndText("LIFTED");
        assertEquals("started then; the app was ended and started again during that run, so how it ended was not seen"
                + " (Android ended the app with it, or the phone restarted)", t);
        assertTrue(HostedData.unseenEndText("SKIPPED").endsWith("; the child process limit was not checked for that run"));
        // a run started from the warning: the limit is the first thing to think of
        assertEquals(t + "; the child process limit cannot be lifted on this phone, and under it Android ends iOS 27 when the app leaves the screen",
                HostedData.unseenEndText("CANNOT_LIFT"));
        assertEquals(t, HostedData.unseenEndText(""));
        java.time.ZoneId zone = java.time.ZoneId.of("UTC");
        long at = java.time.ZonedDateTime.of(2026, 11, 23, 13, 16, 0, 0, zone).toInstant().toEpochMilli();
        assertEquals("Last run, today 13:16: " + t, HostedData.lastRunLine(t, at, at + 3600_000L, zone));
    }

    @Test
    public void theConfirmationSaysExactlyWhatChangesAndHowToUndoIt() {
        HostedPhantom.AdbRead before = new HostedPhantom.AdbRead();
        String body = HostedLimitText.confirmBody(before);
        // the two settings, by their real names, with what they are now and what they become
        assertTrue(body, body.contains("device_config activity_manager max_phantom_processes: now not set (Android's own 32), becomes 2147483647"));
        assertTrue(body, body.contains("global setting settings_enable_monitor_phantom_procs: now not set, becomes false"));
        // what it does, to whom, and the ways back
        assertTrue(body, body.contains("every app, not only this one's"));
        assertTrue(body, body.contains("tap Undo on this screen"));
        assertTrue(body, body.contains("same effect as Developer options > \"Disable child process restrictions\""));
        assertTrue(body, body.contains("reset the first one by itself"));
        // the values it replaces are shown as they are
        before.monitor = "true";
        before.max = 64;
        body = HostedLimitText.confirmBody(before);
        assertTrue(body, body.contains("now 64, becomes 2147483647"));
        assertTrue(body, body.contains("settings_enable_monitor_phantom_procs: now true, becomes false"));
        assertEquals("Lift Android's child process limit?", HostedLimitText.CONFIRM_TITLE);
    }

    @Test
    public void theLiftAndUndoResultsSayWhatHappened() {
        assertTrue(HostedLimitText.liftResult(true, null).startsWith("Done:"));
        assertTrue(HostedLimitText.liftResult(false, null).contains("still shows the limit on"));
        assertEquals("It did not work: Wireless debugging is off (Settings > Developer options)",
                HostedLimitText.liftResult(true, "Wireless debugging is off (Settings > Developer options)"));
        assertTrue(HostedLimitText.undoResult(null).startsWith("Both settings are back"));
        assertEquals("It did not work: not paired", HostedLimitText.undoResult("not paired"));
        assertNull(HostedLimitText.undoOffer(false));
        assertNotNull(HostedLimitText.undoOffer(true));
    }

    @Test
    public void theAppsOwnWayIsOfferedByWhatIsThere() {
        assertEquals("Pair Wireless debugging to lift it for me", HostedLimitText.liftButton(false));
        assertEquals("Lift it for me…", HostedLimitText.liftButton(true));
        assertTrue(HostedLimitText.liftOffer(false, null).contains("pairing code"));
        assertTrue(HostedLimitText.liftOffer(true, null).contains("asks you before it changes anything"));
        String out = HostedLimitText.liftOffer(true, "the phone is not connected to Wi-Fi, which Wireless debugging needs");
        assertTrue(out, out.contains("cannot reach it now (the phone is not connected to Wi-Fi"));
        assertTrue(out, out.contains("asks you before it changes anything"));
    }

    /** The screen used to say "not paired (or it is off now)" in one place and "The app is paired" in another for the same phone. */
    @Test
    public void aPairedAppThatCannotReachAdbIsDescribedTheSameWayEverywhere() {
        String why = "Wireless debugging's port was not found: is it on, and the phone on Wi-Fi";
        HostedPhantom.Reading r = reading(37, "true");
        r.paired = true;
        r.adbFailure = why;
        String finding = HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, r);
        String offer = HostedLimitText.liftOffer(r.paired, r.adbFailure);
        String phrase = HostedLimitText.pairingNow(true, why);
        assertEquals("this app is paired with Wireless debugging but cannot reach it now (" + why + ")", phrase);
        assertTrue(finding, finding.contains(phrase));
        // the offer says the same words (capitalised), and never that the app is not paired
        assertTrue(offer, offer.startsWith(Character.toUpperCase(phrase.charAt(0)) + phrase.substring(1)));
        assertFalse(finding, finding.contains("not paired"));
        assertFalse(offer, offer.contains("not paired"));
        assertFalse(finding, finding.contains("or it is off now"));
    }

    @Test
    public void thePairingIsDescribedByWhetherItIsThereAndInReach() {
        assertEquals("this app is not paired with Wireless debugging", HostedLimitText.pairingNow(false, null));
        // an unreachable reason means nothing without a pairing
        assertEquals("this app is not paired with Wireless debugging", HostedLimitText.pairingNow(false, "Wi-Fi is off"));
        assertTrue(HostedLimitText.pairingNow(true, null).contains("has not read through it yet"));
        HostedPhantom.Reading r = reading(37, "true");
        r.paired = true;
        assertTrue(HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, r).contains("has not read through it yet"));
    }

    // -- the state handling of the lift and the answers

    private static HostedPhantom.AdbRead read(String monitor, long max) {
        HostedPhantom.AdbRead r = new HostedPhantom.AdbRead();
        r.monitor = monitor;
        r.max = max;
        return r;
    }

    @Test
    public void valuesAreTheSameWhenSwitchAndNumberAre() {
        assertTrue(HostedPhantom.sameValues(read(null, -1), read(null, -1)));
        assertTrue(HostedPhantom.sameValues(read("true", 64), read("true", 64)));
        assertFalse(HostedPhantom.sameValues(read("true", 64), read("false", 64)));
        assertFalse(HostedPhantom.sameValues(read("true", 64), read("true", 2147483647L)));
        assertFalse("not set is not a value", HostedPhantom.sameValues(read(null, -1), read("true", -1)));
        assertFalse(HostedPhantom.sameValues(read(null, -1), read(null, 32)));
        assertFalse(HostedPhantom.sameValues(null, read(null, -1)));
        assertFalse(HostedPhantom.sameValues(read(null, -1), null));
    }

    @Test
    public void theValuesToGoBackToAreTheFirstOnesSaved() {
        HostedPhantom.AdbRead saved = read("true", 64), fresh = read("false", 64);
        assertEquals(saved, HostedPhantom.beforeToKeep(saved, fresh));
        assertEquals(fresh, HostedPhantom.beforeToKeep(null, fresh));
    }

    @Test
    public void theLimitAtTheKillIsTheFreshReadWhenThereIsOne() {
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.stateForKill(HostedPhantom.State.LIFTED, HostedPhantom.State.IN_FORCE));
        assertEquals(HostedPhantom.State.LIFTED, HostedPhantom.stateForKill(HostedPhantom.State.SKIPPED, HostedPhantom.State.LIFTED));
        assertEquals(HostedPhantom.State.SKIPPED, HostedPhantom.stateForKill(HostedPhantom.State.SKIPPED, null));
    }

    @Test
    public void aLimitThatAndroidResetDuringTheRunIsSaidSoInTheKillText() {
        long ok = 2L * 1024 * 1024, low = 600L * 1024;
        // lifted when iOS 27 started (so the start was not refused), on again at the kill: the kill is the limit's, not memory's
        String t = HostedPhantom.killText(37, HostedPhantom.State.LIFTED, HostedPhantom.State.IN_FORCE, ok);
        assertTrue(t, t.startsWith("; Android cut the child processes: its limit on an app's child processes (Android 12 and later) was lifted when"
                + " iOS 27 started and is on again now"));
        assertTrue(t, t.contains("Disable child process restrictions"));
        assertFalse(t, t.contains("short of memory"));
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.MONITOR_OFF, HostedPhantom.State.IN_FORCE, low).endsWith(
                "The phone was also short of memory, which ends processes the same way."));
        // the same state at start and kill reads as before
        assertEquals(HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, ok),
                HostedPhantom.killText(37, HostedPhantom.State.IN_FORCE, HostedPhantom.State.IN_FORCE, ok));
        // a limit still lifted at the kill is the memory cause
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.SKIPPED, HostedPhantom.State.LIFTED, low).contains("lifted on this phone"));
        // reset after the start where the check had been skipped
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.SKIPPED, HostedPhantom.State.IN_FORCE, ok).contains("was lifted when iOS 27 started"));
    }

    @Test
    public void theConfirmationSaysWhenAnEarlierLiftStandsAndWhatUndoGoesBackTo() {
        HostedPhantom.AdbRead now = read("false", 64);
        String first = HostedLimitText.confirmBody(now, false);
        assertFalse(first, first.contains("earlier"));
        assertEquals(first, HostedLimitText.confirmBody(now));
        String again = HostedLimitText.confirmBody(now, true);
        assertTrue(again, again.startsWith("The app changed these settings earlier and has not undone it (or that change stopped half way)."));
        assertTrue(again, again.contains("Undo still goes back to the values from before the first change."));
        assertTrue(again, again.endsWith(first.substring(first.indexOf("The app will change"))));
    }

    @Test
    public void anUndoThatDidNotHoldSaysWhatItFound() {
        String t = HostedLimitText.undoMismatch(read("true", 64), read("false", 2147483647L));
        assertEquals("the settings did not go back: they read switch false, limit 2147483647 now, and should be switch true, limit 64."
                + " The app keeps the values to go back to: tap Undo again, or put them back from a computer with adb", t);
        assertTrue(HostedLimitText.undoMismatch(read(null, -1), read("false", -1)).contains("should be switch not set, limit not set"));
        assertEquals("It did not work: " + t, HostedLimitText.undoResult(t));
    }
}

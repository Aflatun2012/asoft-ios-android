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
    public void theUsersWordCountsOnlyWhereNothingIsRead() {
        HostedPhantom.Reading r = reading(37, null);
        r.acked = true;
        assertEquals(HostedPhantom.State.ACKNOWLEDGED, HostedPhantom.decide(r));
        assertFalse(HostedPhantom.blocksStart(HostedPhantom.State.ACKNOWLEDGED));
        // but a read through adb that shows the limit on beats it
        r.maxRead = true;
        r.max = 32;
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.decide(r));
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
    public void onlyAnOnLimitBlocksAStart() {
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            boolean on = s == HostedPhantom.State.IN_FORCE || s == HostedPhantom.State.ASSUMED_ON;
            assertEquals(s.toString(), on, HostedPhantom.blocksStart(s));
            assertEquals(s.toString(), on, HostedPhantom.limitOn(s));
        }
    }

    // -- through adb's shell

    @Test
    public void theReadCommandAsksForTheSwitchAndTheNumber() {
        assertEquals("settings get global settings_enable_monitor_phantom_procs; echo ---; device_config get activity_manager max_phantom_processes",
                HostedPhantom.readCommand());
    }

    @Test
    public void adbsAnswerIsReadAsTheS25GivesIt() {
        // the dev S25: the switch is not set ("null"), the number is lifted
        HostedPhantom.AdbRead r = HostedPhantom.parseRead("null\n---\n2147483647\n");
        assertNotNull(r);
        assertNull(r.monitor);
        assertEquals(2147483647L, r.max);
        // a stock phone: nothing set at all
        r = HostedPhantom.parseRead("null\n---\nnull\n");
        assertNull(r.monitor);
        assertEquals(-1, r.max);
        // the Developer options switch on: "false"; adb shell prints CRLF on some phones
        r = HostedPhantom.parseRead("false\r\n---\r\nnull\r\n");
        assertEquals("false", r.monitor);
        assertEquals(-1, r.max);
        r = HostedPhantom.parseRead("true\n---\n32");
        assertEquals("true", r.monitor);
        assertEquals(32, r.max);
        // a value that is not set prints the word null (settings get, device_config get): that is all that reads as "not set"
        r = HostedPhantom.parseRead("null\n---\nnull");
        assertNull(r.monitor);
        assertEquals(-1, r.max);
    }

    @Test
    public void anEmptySectionIsAReadThatFailedNotAValueThatIsNotSet() {
        // a settings get or device_config get that printed nothing (the shell failed, no permission): never "no switch, limit 32",
        // which would become the lift's "before" and have Undo delete both settings
        assertNull(HostedPhantom.parseRead("\n---\n\n"));
        assertNull(HostedPhantom.parseRead("---\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n\n"));
        assertNull(HostedPhantom.parseRead("\n---\nnull\n"));
        assertNull(HostedPhantom.parseRead("   \n---\n   \n"));
        // one empty section is enough to fail the read
        assertNull(HostedPhantom.parseRead("true\n---\n"));
        assertNull(HostedPhantom.parseRead("\n---\n2147483647\n"));
    }

    @Test
    public void anAnswerThatIsNotTheReadIsRefusedNotGuessed() {
        assertNull(HostedPhantom.parseRead(null));
        assertNull(HostedPhantom.parseRead(""));
        assertNull(HostedPhantom.parseRead("null\nnull\n"));
        assertNull(HostedPhantom.parseRead("Error: could not access the Content Provider\n---\nnull\n"));
        assertNull(HostedPhantom.parseRead("null\n---\ncmd: Can't find service: device_config\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n-5\n"));
        assertNull(HostedPhantom.parseRead("null\n---\n1234567890123\n"));
        assertNull(HostedPhantom.parseRead("maybe\n---\nnull\n"));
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
        assertNull(HostedPhantom.parseRead("1; rm -rf /data\n---\n5\n"));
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
    public void aKillOnTheUsersWordIsTheChildLimitFirstWhenMemoryWasFine() {
        String fine = HostedPhantom.killText(37, HostedPhantom.State.ACKNOWLEDGED, OK_KB);
        assertTrue(fine, fine.startsWith("; the phone did not look short of memory, so it may be Android's limit on an app's child processes"));
        assertTrue(fine, fine.contains("taken as lifted but could not be read"));
        assertTrue(fine, fine.endsWith("Otherwise Android ends an app's processes this way when the phone is short of memory"));
        String low = HostedPhantom.killText(37, HostedPhantom.State.ACKNOWLEDGED, LOW_KB);
        assertTrue(low, low.startsWith("; Android ends an app's processes this way when the phone is short of memory. It may also be"));
        // a dev file that skipped the check is the same kind of word: taken as lifted, not read
        assertEquals(low, HostedPhantom.killText(37, HostedPhantom.State.SKIPPED, LOW_KB));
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
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.ACKNOWLEDGED));
        assertNull(HostedLimitText.panelWarning(HostedPhantom.State.SKIPPED));
        assertEquals("Android's limit on child processes is on, which would cut iOS 27 off. Start shows how to lift it.",
                HostedLimitText.panelWarning(HostedPhantom.State.IN_FORCE));
        assertEquals("The app cannot tell whether Android's limit on child processes is lifted. Start shows how to check or lift it.",
                HostedLimitText.panelWarning(HostedPhantom.State.ASSUMED_ON));
    }

    @Test
    public void aRefusedStartSaysWhatToDo() {
        assertNull(HostedLimitText.refusal(HostedPhantom.State.LIFTED));
        assertNull(HostedLimitText.refusal(HostedPhantom.State.ACKNOWLEDGED));
        assertTrue(HostedLimitText.refusal(HostedPhantom.State.IN_FORCE).contains("would be cut off"));
        assertTrue(HostedLimitText.refusal(HostedPhantom.State.ASSUMED_ON).contains("cannot read it"));
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            // exactly the states that block a start have a refusal text
            assertEquals(s.toString(), HostedPhantom.blocksStart(s), HostedLimitText.refusal(s) != null);
            assertEquals(s.toString(), HostedPhantom.blocksStart(s), HostedLimitText.panelWarning(s) != null);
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
        assertEquals("Android's child process limit may be on", HostedLimitText.headline(HostedPhantom.State.ASSUMED_ON));
        assertEquals("Android's child process limit is lifted", HostedLimitText.headline(HostedPhantom.State.LIFTED));
        HostedPhantom.Reading stock = withLimit(37, null, -1);
        assertEquals("Read through Wireless debugging: the limit is 32 child processes (Android's own, nothing sets another),"
                + " and the switch in Developer options is not set.", HostedLimitText.finding(HostedPhantom.State.IN_FORCE, stock));
        HostedPhantom.Reading unread = reading(37, "true");
        String f = HostedLimitText.finding(HostedPhantom.State.ASSUMED_ON, unread);
        assertTrue(f, f.contains("switch in Developer options is on"));
        assertTrue(f, f.contains("can only be read through adb"));
        assertTrue(f, f.contains("this app is not paired with Wireless debugging, so it counts as Android's own"));
        assertTrue(HostedLimitText.finding(HostedPhantom.State.LIFTED, withLimit(37, null, 2147483647L)).contains("2147483647"));
        assertTrue(HostedLimitText.finding(HostedPhantom.State.MONITOR_OFF, reading(37, "false")).contains("is off"));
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
        assertTrue(body, body.contains("switch \"Disable child process restrictions\" off in Developer options"));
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
    public void aReadThatShowsTheLimitOnTakesTheUsersWordBack() {
        HostedPhantom.Reading r = withLimit(37, null, 32);
        r.acked = true;
        assertTrue(HostedPhantom.ackContradicted(r));
        // a read that shows it lifted does not contradict it; nor does a reading with no adb read at all
        r.max = 2147483647L;
        assertFalse(HostedPhantom.ackContradicted(r));
        HostedPhantom.Reading unread = reading(37, null);
        unread.acked = true;
        assertFalse(HostedPhantom.ackContradicted(unread));
        // the switch off beats a low number: not contradicted
        HostedPhantom.Reading off = withLimit(37, "false", 32);
        off.acked = true;
        assertFalse(HostedPhantom.ackContradicted(off));
        // no answer given: nothing to take back
        assertFalse(HostedPhantom.ackContradicted(withLimit(37, null, 32)));
    }

    @Test
    public void aKillTakesTheAnswerBackOnlyWithMemoryToSpare() {
        long ok = 2L * 1024 * 1024, low = 600L * 1024;
        assertTrue(HostedPhantom.revokesAck(HostedPhantom.State.ACKNOWLEDGED, ok));
        assertTrue(HostedPhantom.revokesAck(HostedPhantom.State.ACKNOWLEDGED, CrashText.NOT_SHORT_KB));
        assertFalse("memory was short: the kill says nothing against the answer", HostedPhantom.revokesAck(HostedPhantom.State.ACKNOWLEDGED, low));
        assertFalse("no sample counts as possibly short", HostedPhantom.revokesAck(HostedPhantom.State.ACKNOWLEDGED, -1));
        // only an answer that was relied on is revoked
        for (HostedPhantom.State s : HostedPhantom.State.values()) {
            if (s != HostedPhantom.State.ACKNOWLEDGED) {
                assertFalse(s.toString(), HostedPhantom.revokesAck(s, ok));
            }
        }
    }

    @Test
    public void theLimitAtTheKillIsTheFreshReadWhenThereIsOne() {
        assertEquals(HostedPhantom.State.IN_FORCE, HostedPhantom.stateForKill(HostedPhantom.State.LIFTED, HostedPhantom.State.IN_FORCE));
        assertEquals(HostedPhantom.State.LIFTED, HostedPhantom.stateForKill(HostedPhantom.State.ACKNOWLEDGED, HostedPhantom.State.LIFTED));
        assertEquals(HostedPhantom.State.ACKNOWLEDGED, HostedPhantom.stateForKill(HostedPhantom.State.ACKNOWLEDGED, null));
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
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.ACKNOWLEDGED, HostedPhantom.State.LIFTED, low).contains("lifted on this phone"));
        // reset after the start where the start's state was an answer taken on the user's word
        assertTrue(HostedPhantom.killText(37, HostedPhantom.State.ACKNOWLEDGED, HostedPhantom.State.IN_FORCE, ok).contains("was lifted when iOS 27 started"));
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
                + " The app keeps the values to go back to: tap Undo again, or put them back in Developer options", t);
        assertTrue(HostedLimitText.undoMismatch(read(null, -1), read("false", -1)).contains("should be switch not set, limit not set"));
        assertEquals("It did not work: " + t, HostedLimitText.undoResult(t));
    }
}

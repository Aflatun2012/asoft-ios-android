package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** How a rooted session came back, read from the lines of return.outcome and return.cause, and the words for it. */
public class RootedReturnTest {
    @Test
    public void aCauseLineIsReadWhole() {
        RootedReturn.Cause c = RootedReturn.cause("keys 1795783494 booted");
        assertNotNull(c);
        assertEquals("keys", c.word);
        assertEquals(1795783494L, c.at);
        assertTrue(c.booted);
        assertNull(c.detail);
        RootedReturn.Cause d = RootedReturn.cause("noready 7 notbooted 600");
        assertEquals("noready", d.word);
        assertFalse(d.booted);
        assertEquals("600", d.detail);
        // the detail is free text: spaces stay as they are
        assertEquals("a test  asked", RootedReturn.cause("asked 7 booted a test  asked").detail);
        assertNull(RootedReturn.cause("asked 7 booted ").detail);
        for (String w : RootedReturn.CAUSES) {
            assertEquals(w, RootedReturn.cause(w + " 1 booted").word);
        }
    }

    @Test
    public void aLineOfAnotherFormIsNoCause() {
        for (String bad : new String[] {null, "", "keys", "keys 1", "keys 1 maybe", "keys x booted", "keys -1 booted",
                "keys 1234567890123456789 booted", "KEYS 1 booted", "keysx 1 booted", " keys 1 booted", "keys  1 booted",
                "keys 1  booted", "inplace 1 booted", "none"}) {
            assertNull(String.valueOf(bad), RootedReturn.cause(bad));
        }
    }

    @Test
    public void anOutcomeLineIsReadWhole() {
        RootedReturn.Outcome o = RootedReturn.outcome("inplace 1795783494 b97c5b7a-02d6");
        assertEquals("inplace", o.kind);
        assertEquals(1795783494L, o.at);
        assertEquals("b97c5b7a-02d6", o.detail);
        assertEquals(RootedReturn.NEVER_STOPPED, RootedReturn.outcome("inplace 5 Android was never stopped").detail);
        assertEquals("failsafe", RootedReturn.outcome("failsafe 2 F-1: the session is lost").kind);
        assertNull(RootedReturn.outcome("reboot 3").detail);
        for (String bad : new String[] {null, "", "inplace", "inplace x", "garbage 1 x", "inplace  1 x", "keys 1 booted"}) {
            assertNull(String.valueOf(bad), RootedReturn.outcome(bad));
        }
    }

    @Test
    public void everyCauseHasItsSentence() {
        assertEquals("You held both volume keys.", RootedReturn.why(RootedReturn.cause("keys 1 booted")));
        assertEquals("iOS asked to go back to Android.", RootedReturn.why(RootedReturn.cause("guest 1 booted")));
        assertEquals("A return was asked for.", RootedReturn.why(RootedReturn.cause("asked 1 booted by hand")));
        assertEquals("The return was asked from the app.", RootedReturn.why(RootedReturn.cause("app 1 notbooted")));
        assertEquals("The engine ended by itself.", RootedReturn.why(RootedReturn.cause("engine 1 booted")));
        assertEquals("The engine ended before iOS drew anything.", RootedReturn.why(RootedReturn.cause("engine 1 notbooted")));
        assertEquals("iOS drew nothing within 600 s, so the session came back by itself.",
                RootedReturn.why(RootedReturn.cause("noready 1 notbooted 600")));
        assertEquals("iOS drew nothing within the time it gets, so the session came back by itself.",
                RootedReturn.why(RootedReturn.cause("noready 1 notbooted soon")));
        assertEquals("iOS could not be started within 120 s, so the session came back by itself.",
                RootedReturn.why(RootedReturn.cause("nostart 1 notbooted")));
        assertEquals("The switch to iOS failed, so the session came back by itself.",
                RootedReturn.why(RootedReturn.cause("failed 1 notbooted switch-failed")));
        assertEquals("The return was run by hand.", RootedReturn.why(RootedReturn.cause("manual 1 booted")));
        assertEquals("", RootedReturn.why(null));
        for (String w : RootedReturn.CAUSES) {
            assertFalse(w, RootedReturn.why(RootedReturn.cause(w + " 1 booted")).isEmpty());
        }
        assertEquals("iOS 27 had started.", RootedReturn.booted(RootedReturn.cause("keys 1 booted")));
        assertEquals("iOS 27 had not started yet.", RootedReturn.booted(RootedReturn.cause("keys 1 notbooted")));
        assertEquals("", RootedReturn.booted(null));
    }

    private static String note(String outcome, String cause) {
        RootedReturn.Outcome o = RootedReturn.outcome(outcome);
        RootedReturn.Cause c = RootedReturn.cause(cause);
        return RootedReturn.title(o, c) + " | " + RootedReturn.text(o, c);
    }

    @Test
    public void theNoticeSaysWhetherIosStartedAndWhyItCameBack() {
        assertEquals("Back in Android from iOS 27 | You held both volume keys. iOS 27 had started.",
                note("inplace 9 boot-id", "keys 8 booted"));
        assertEquals("iOS 27 did not start | You held both volume keys. iOS 27 had not started yet.",
                note("inplace 9 boot-id", "keys 8 notbooted"));
        assertEquals("Back in Android from iOS 27 | iOS asked to go back to Android. iOS 27 had started.",
                note("inplace 9 boot-id", "guest 8 booted"));
        assertEquals("Back in Android from iOS 27 | The engine ended by itself. iOS 27 had started.",
                note("inplace 9 boot-id", "engine 8 booted"));
        // a sentence that already says iOS did not start is not followed by another that says so
        assertEquals("iOS 27 did not start | The engine ended before iOS drew anything.", note("inplace 9 boot-id", "engine 8 notbooted"));
        assertEquals("iOS 27 did not start | iOS drew nothing within 600 s, so the session came back by itself.",
                note("inplace 9 boot-id", "noready 8 notbooted 600"));
        assertEquals("iOS 27 did not start | iOS could not be started within 120 s, so the session came back by itself.",
                note("inplace 9 boot-id", "nostart 8 notbooted"));
        // the switch stopped before Android was stopped
        assertEquals("iOS 27 did not start | Android was not stopped: nothing was changed. The switch to iOS failed, so the session "
                + "came back by itself.", note("inplace 9 Android was never stopped", "failed 8 notbooted switch-not-armed"));
        // lines that say nothing: still a notice, in general words
        assertEquals("Back in Android | The iOS 27 session ended.", note("inplace 9 boot-id", null));
        assertEquals("Back in Android | The iOS 27 session ended.", note(null, "garbage"));
        assertEquals("iOS 27 did not start | Android was not stopped: nothing was changed.", note("inplace 9 Android was never stopped", ""));
        assertFalse(RootedReturn.RESTART_TITLE.isEmpty());
        assertTrue(RootedReturn.RESTART_TEXT.contains("restart of the phone"));
    }
}

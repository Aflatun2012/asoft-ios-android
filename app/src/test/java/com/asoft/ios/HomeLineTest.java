package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class HomeLineTest {
    private static RootedStatus status(String... rows) {
        return RootedStatus.parse(Arrays.asList(rows));
    }

    @Test
    public void aPhoneTheModeIsNotOfferedOnSaysSoWhateverWasRead() {
        assertEquals(HomeLine.UNSUPPORTED, HomeLine.of(false, null));
        assertEquals(HomeLine.UNSUPPORTED, HomeLine.of(false, status("stage present", "ready 1")));
        assertEquals("Not supported on this phone yet", HomeLine.state(HomeLine.UNSUPPORTED));
    }

    @Test
    public void nothingReadYetIsUnknown() {
        assertEquals(HomeLine.UNKNOWN, HomeLine.of(true, null));
        assertEquals(HomeLine.UNKNOWN, HomeLine.of(true, status()));
        assertTrue(HomeLine.state(HomeLine.UNKNOWN).contains("needs root"));
    }

    @Test
    public void readyNotReadyAndOpen() {
        RootedStatus ready = status("stage present", "runtime 0.1.30-s25 1 bin/xnuhost 1 0", "image 1 27.0.1 24A446 100", "session none returned", "ready 1");
        assertEquals(HomeLine.READY, HomeLine.of(true, ready));
        assertTrue(HomeLine.detail(HomeLine.READY, ready).contains("27.0.1"));
        RootedStatus not = status("stage present", "runtime none", "image none", "ready 0 no iOS image set is staged");
        assertEquals(HomeLine.NOT_SET_UP, HomeLine.of(true, not));
        assertEquals("no iOS image set is staged", HomeLine.detail(HomeLine.NOT_SET_UP, not));
        RootedStatus open = status("stage present", "session open running", "ready 0 an iOS session is already running");
        assertEquals(HomeLine.OPEN, HomeLine.of(true, open));
        assertTrue(HomeLine.detail(HomeLine.OPEN, open).contains("Volume Up and Volume Down"));
    }

    @Test
    public void aFailsafeReturnIsNotHiddenOnHome() {
        RootedStatus s = status("stage present", "image 1 27.0.1 24A446 100", "outcome failsafe 1763160100 x", "ready 1");
        assertEquals(HomeLine.TROUBLE, HomeLine.of(true, s));
        assertTrue(HomeLine.state(HomeLine.TROUBLE).contains("restart"));
    }

    @Test
    public void everyStateHasWordsWithoutAStatus() {
        for (int s : new int[] {HomeLine.UNKNOWN, HomeLine.UNSUPPORTED, HomeLine.NOT_SET_UP, HomeLine.READY, HomeLine.OPEN, HomeLine.TROUBLE}) {
            assertFalse(HomeLine.state(s).isEmpty());
            assertFalse(HomeLine.detail(s, null).isEmpty());
        }
    }
}

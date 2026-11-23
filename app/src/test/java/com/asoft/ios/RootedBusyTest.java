package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RootedBusyTest {
    @Test
    public void nothingRunningIsNoReason() {
        assertNull(RootedBusy.reason(false, "iOS 16", false, false, false, false));
        assertNull(RootedBusy.reason(false, null, false, false, false, false));
    }

    @Test
    public void everyThingThatRunsHasItsOwnSentence() {
        String hosted = RootedBusy.reason(false, "iOS 16", false, false, true, false);
        assertTrue(hosted, hosted.startsWith("iOS 27 is running in the app"));
        String guest = RootedBusy.reason(true, "iOS 26", false, false, false, false);
        assertTrue(guest, guest.startsWith("iOS 26 is running in the app: turn it off (or save and close it) first."));
        assertEquals("A save is being written: wait for it to finish before the switch.",
                RootedBusy.reason(false, "iOS 16", true, false, false, false));
        assertEquals("A setup is running: let it finish, or pause it, before the switch.",
                RootedBusy.reason(false, "iOS 16", false, true, false, false));
        assertEquals("An app is being installed into iOS 26: wait for it to finish before the switch.",
                RootedBusy.reason(false, "iOS 16", false, false, false, true));
    }

    @Test
    public void aNamelessGuestReadsAsAnEmulatedSystem() {
        for (String name : new String[] {null, ""}) {
            String s = RootedBusy.reason(true, name, false, false, false, false);
            assertNotNull(s);
            assertTrue(s, s.startsWith("An emulated system is running in the app"));
        }
    }

    @Test
    public void theFirstMatchWinsInTheOrderHostedGuestSavingSetupIpa() {
        assertTrue(RootedBusy.reason(true, "iOS 16", true, true, true, true).startsWith("iOS 27 is running"));
        assertTrue(RootedBusy.reason(true, "iOS 16", true, true, false, true).startsWith("iOS 16 is running"));
        assertTrue(RootedBusy.reason(false, "iOS 16", true, true, false, true).startsWith("A save is being written"));
        assertTrue(RootedBusy.reason(false, "iOS 16", false, true, false, true).startsWith("A setup is running"));
        assertTrue(RootedBusy.reason(false, "iOS 16", false, false, false, true).startsWith("An app is being installed"));
    }
}

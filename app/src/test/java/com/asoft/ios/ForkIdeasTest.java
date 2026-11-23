package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The two small speed-ups taken from forks after 0.1.7: .done synced in batches, no mDNS wait with Wireless debugging off. */
public class ForkIdeasTest {
    @Test
    public void doneIsSyncedEveryFourChunks() {
        assertEquals(4, IpswFetch.DONE_SYNC_EVERY);
        assertFalse(IpswFetch.syncDoneNow(1));
        assertFalse(IpswFetch.syncDoneNow(3));
        assertTrue(IpswFetch.syncDoneNow(4));
    }

    @Test
    public void onlyASettingThatSaysZeroIsOff() {
        assertTrue(WirelessAdb.knownOff("0"));
        assertTrue(WirelessAdb.knownOff(" 0 "));
        assertFalse(WirelessAdb.knownOff("1"));
        assertFalse(WirelessAdb.knownOff(null));       // unreadable or missing: the mDNS wait still runs
        assertFalse(WirelessAdb.knownOff(""));
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The home screen's "Nothing is set up yet" line: only while nothing is, iOS 27 included, and no setup runs. */
public class HomeHintTest {
    @Test
    public void shownOnlyWhenNothingIsSetUp() {
        assertTrue(HomeHint.show(false, false, false, false, false));
        assertFalse(HomeHint.show(true, false, false, false, false));
        assertFalse(HomeHint.show(false, true, false, false, false));
        assertFalse(HomeHint.show(false, false, true, false, false));
    }

    @Test
    public void iOS27AloneCountsAsSetUp() {
        // the case of 2026-11-29: the line stood above an iOS 27 card that said Ready
        assertFalse(HomeHint.show(false, false, false, true, false));
    }

    @Test
    public void hiddenWhileASetupRuns() {
        assertFalse(HomeHint.show(false, false, false, false, true));
    }
}

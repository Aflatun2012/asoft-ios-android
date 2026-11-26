package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PauseAfterTest {
    @Test
    public void aStepThatPausesAtOnceKeepsItsPauseButton() {
        assertEquals("Pause", PauseAfter.label(false, true, false));
        assertEquals(PauseAfter.Tap.PAUSE, PauseAfter.tap(false, true, false));
        // a request made earlier does not change that: the Pause is the stronger
        assertEquals(PauseAfter.Tap.PAUSE, PauseAfter.tap(false, true, true));
    }

    @Test
    public void aStepThatCannotPauseOffersPauseAfterThisStep() {
        assertEquals("Pause after this step", PauseAfter.label(false, false, false));
        assertEquals(PauseAfter.Tap.PAUSE_AFTER, PauseAfter.tap(false, false, false));
    }

    @Test
    public void aPendingRequestOffersToDropIt() {
        assertEquals("Don't pause", PauseAfter.label(false, false, true));
        assertEquals(PauseAfter.Tap.DROP_REQUEST, PauseAfter.tap(false, false, true));
        assertEquals(PauseAfter.PENDING_TEXT, PauseAfter.status(false, true));
        assertEquals("Pausing after this step…", PauseAfter.PENDING_TEXT);
    }

    @Test
    public void pausedAlwaysOffersResume() {
        assertEquals("Resume", PauseAfter.label(true, false, false));
        assertEquals("Resume", PauseAfter.label(true, false, true));
        assertEquals(PauseAfter.Tap.RESUME, PauseAfter.tap(true, true, false));
        assertEquals("", PauseAfter.status(true, true));
        assertEquals("", PauseAfter.status(false, false));
    }

    @Test
    public void theNotificationAddsTheRequestAfterTheStepsText() {
        assertEquals("Booting\nPausing after this step…", PauseAfter.noteText("Booting", true, false));
        assertEquals("Booting", PauseAfter.noteText("Booting", false, false));
        assertEquals("Booting", PauseAfter.noteText("Booting", true, true));
    }

    @Test
    public void aRequestIsOnlyAcceptedOnARunningStepThatCannotPause() {
        assertTrue(PauseAfter.canRequest(true, false, false, false));
        assertFalse(PauseAfter.canRequest(false, false, false, false));   // nothing runs
        assertFalse(PauseAfter.canRequest(true, true, false, false));     // paused already
        assertFalse(PauseAfter.canRequest(true, false, true, false));     // a Pause is on its way
        assertFalse(PauseAfter.canRequest(true, false, false, true));     // the step can pause at once
    }

    @Test
    public void theRequestTakesEffectBetweenStepsUnlessTheSetupIsCancelled() {
        assertTrue(PauseAfter.takesEffect(true, false));
        assertFalse(PauseAfter.takesEffect(false, false));
        assertFalse(PauseAfter.takesEffect(true, true));
    }

    @Test
    public void theStepsThatCannotStopAreTheOnesTheRequestIsFor() {
        assertFalse(SetupService.pausable("a26:ios26:firstboot"));
        assertFalse(SetupService.pausable("a26:ios26:wallpaper"));
        assertFalse(SetupService.pausable("pack"));
        assertTrue(SetupService.pausable("ipsw"));
        assertTrue(SetupService.pausable("a26:shared:fetch"));
    }
}

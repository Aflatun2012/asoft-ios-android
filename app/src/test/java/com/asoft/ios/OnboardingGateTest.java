package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the first-run screen opens (Onboarding.wanted). */
public class OnboardingGateTest {
    @Test
    public void showsOnAFreshPhone() {
        assertTrue(Onboarding.wanted(false, false, false, false, false));
    }

    @Test
    public void anInstalledSystemKeepsItAway() {
        assertFalse(Onboarding.wanted(false, true, false, false, false));
    }

    @Test
    public void doneKeepsItAway() {
        assertFalse(Onboarding.wanted(true, false, false, false, false));
    }

    @Test
    public void aRunningSetupAndANonArmPhoneKeepItAway() {
        assertFalse(Onboarding.wanted(false, false, true, false, false));
        assertFalse(Onboarding.wanted(false, false, false, true, false));
    }

    @Test
    public void theDebugFileOverridesDoneAndInstalledOnly() {
        assertTrue(Onboarding.wanted(true, true, false, false, true));
        assertFalse(Onboarding.wanted(true, true, true, false, true));
        assertFalse(Onboarding.wanted(true, true, false, true, true));
    }
}

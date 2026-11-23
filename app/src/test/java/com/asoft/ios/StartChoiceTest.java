package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartChoiceTest {
    private static RootedGrant.Reading reading(RootedGrant.Answer a, String said) {
        return new RootedGrant.Reading(a, a == RootedGrant.Answer.ALLOWED ? 0 : -1, "", said);
    }

    @Test
    public void asksOnlyWhereTheRootedModeFits() {
        assertTrue(StartChoice.asks(true));
        assertFalse(StartChoice.asks(false));
    }

    @Test
    public void onlyAllowedLeadsToTheRootedScreen() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            StartChoice.Next want = a == RootedGrant.Answer.ALLOWED
                    ? StartChoice.Next.ROOTED_SCREEN : StartChoice.Next.ASK_ACCESS_OR_ROOTLESS;
            assertEquals(a.name(), want, StartChoice.afterGrant(reading(a, "")));
        }
        assertEquals(StartChoice.Next.ASK_ACCESS_OR_ROOTLESS, StartChoice.afterGrant(null));
    }

    @Test
    public void theQuestionSaysWhatEachWayCosts() {
        String q = StartChoice.QUESTION;
        for (String part : new String[] {"faster", "One UI", "emergency calls", "both volume keys together for 3 seconds",
                "restarts", "Without root"}) {
            assertTrue(part, q.contains(part));
        }
    }

    @Test
    public void everyNoRootTextOffersTheRootlessStart() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            if (a == RootedGrant.Answer.ALLOWED) {
                continue;
            }
            assertTrue(a.name(), StartChoice.noRootText(reading(a, "x")).endsWith("without root now."));
        }
        assertTrue(StartChoice.noRootText(null).endsWith("without root now."));
    }

    @Test
    public void noRootTexts() {
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_ANSWER, "")).contains("30 seconds"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, "boom")).contains("(boom)"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, "")).contains("(no reason given)"));
        assertTrue(StartChoice.noRootText(null).contains("(the rooted mode is busy)"));
    }

    @Test
    public void noRootTitles() {
        assertEquals("No root access found", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_SU, "")));
        assertEquals("Root access was not allowed", StartChoice.noRootTitle(reading(RootedGrant.Answer.REFUSED, "")));
        assertEquals("No answer from the root manager", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_ANSWER, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(reading(RootedGrant.Answer.FAULT, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(null));
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartChoiceTest {
    private static RootedGrant.Reading reading(RootedGrant.Answer a, String said) {
        return new RootedGrant.Reading(a, a == RootedGrant.Answer.ALLOWED ? 0 : -1, "", said);
    }

    @Test
    public void keptWordsReadBack() {
        for (StartChoice.Mode m : StartChoice.Mode.values()) {
            assertEquals(m.name(), m, StartChoice.Mode.of(m.word));
        }
        assertEquals("rooted", StartChoice.Mode.ROOTED.word);
        assertEquals("rootless", StartChoice.Mode.ROOTLESS.word);
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of(null));
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of(""));
        assertEquals(StartChoice.Mode.UNSET, StartChoice.Mode.of("Rooted"));
    }

    @Test
    public void theFirstStartAsksThenTheKeptWayGoes() {
        assertEquals(StartChoice.Step.ASK, StartChoice.atStart(StartChoice.Mode.UNSET));
        assertEquals(StartChoice.Step.ASK, StartChoice.atStart(null));
        assertEquals(StartChoice.Step.WITH_ROOT, StartChoice.atStart(StartChoice.Mode.ROOTED));
        assertEquals(StartChoice.Step.WITHOUT_ROOT, StartChoice.atStart(StartChoice.Mode.ROOTLESS));
    }

    @Test
    public void startingWithoutRootKeepsTheModeOnlyFromTheQuestion() {
        assertEquals(StartChoice.Mode.ROOTLESS, StartChoice.afterFallback(StartChoice.Origin.QUESTION));
        // a kept rooted start that falls back once: the next Start tries root again (a temporary root comes back)
        assertEquals(StartChoice.Mode.ROOTED, StartChoice.afterFallback(StartChoice.Origin.KEPT));
    }

    @Test
    public void theMenuOffersTheOtherMode() {
        assertEquals(StartChoice.SWITCH_TO_ROOTLESS, StartChoice.switchLabel(StartChoice.Mode.ROOTED));
        assertEquals(StartChoice.SWITCH_TO_ROOTED, StartChoice.switchLabel(StartChoice.Mode.ROOTLESS));
        assertEquals(StartChoice.SWITCH_TO_ROOTED, StartChoice.switchLabel(StartChoice.Mode.UNSET));
    }

    @Test
    public void subtitleFollowsTheKeptMode() {
        assertEquals(StartChoice.SUBTITLE_ROOTED, StartChoice.subtitle(StartChoice.Mode.ROOTED));
        assertEquals(HostedSetupText.PANEL_SUBTITLE, StartChoice.subtitle(StartChoice.Mode.ROOTLESS));
        assertEquals(StartChoice.SUBTITLE_EITHER, StartChoice.subtitle(StartChoice.Mode.UNSET));
        assertEquals(StartChoice.SUBTITLE_EITHER, StartChoice.subtitle(null));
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
                "restarts", "A temporary root is enough", "Without root", "kept", "⋯ menu"}) {
            assertTrue(part, q.contains(part));
        }
    }

    @Test
    public void everyNoRootTextEndsWithWhatIsLeft() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            if (a == RootedGrant.Answer.ALLOWED) {
                continue;
            }
            RootedGrant.Reading r = reading(a, "x");
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.QUESTION).endsWith("without root now."));
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.KEPT).endsWith("without root this time."));
            assertTrue(a.name(), StartChoice.noRootText(r, StartChoice.Origin.SWITCH).endsWith("stays in the mode without root."));
        }
        assertTrue(StartChoice.noRootText(null, StartChoice.Origin.QUESTION).endsWith("without root now."));
    }

    @Test
    public void noRootTexts() {
        StartChoice.Origin q = StartChoice.Origin.QUESTION;
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_SU, ""), q).contains("hidden from apps"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_SU, ""), q).contains("temporary root"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.NO_ANSWER, ""), q).contains("30 seconds"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, "boom"), q).contains("(boom)"));
        assertTrue(StartChoice.noRootText(reading(RootedGrant.Answer.FAULT, ""), q).contains("(no reason given)"));
        assertTrue(StartChoice.noRootText(null, q).contains("(the rooted mode is busy)"));
    }

    @Test
    public void noPortTextSaysWhyAndWhatIsLeft() {
        String why = RootedDevice.whyNot(new RootedDevice.Phone("SM-A556B", "a55x", "s5e8845"));
        String t = StartChoice.noPortText(why, StartChoice.Origin.QUESTION);
        assertTrue(t, t.startsWith(why + " "));
        assertTrue(t, t.contains("SM-A556B"));
        assertTrue(t, t.endsWith("without root now."));
        assertTrue(StartChoice.noPortText(why, StartChoice.Origin.SWITCH).endsWith("stays in the mode without root."));
    }

    @Test
    public void noRootTitles() {
        assertEquals("No root access found", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_SU, "")));
        assertEquals("Root access was not allowed", StartChoice.noRootTitle(reading(RootedGrant.Answer.REFUSED, "")));
        assertEquals("No answer from the root manager", StartChoice.noRootTitle(reading(RootedGrant.Answer.NO_ANSWER, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(reading(RootedGrant.Answer.FAULT, "")));
        assertEquals("Root could not be checked", StartChoice.noRootTitle(null));
    }

    @Test
    public void thePortFlagsHaveTheirOwnWords() {
        assertEquals("gpu3d is 3D graphics", "3D graphics", StartChoice.rowWord("gpu3d"));
        assertEquals("sound", StartChoice.rowWord("audio"));
        assertEquals("the way back", StartChoice.rowWord("return"));
        assertEquals("a row the table does not know stays as it is", "bluetooth", StartChoice.rowWord("bluetooth"));
        assertEquals("Request a port for this phone", StartChoice.REQUEST_PORT);
        assertEquals("Try anyway", StartChoice.TRY_ANYWAY);
    }
}

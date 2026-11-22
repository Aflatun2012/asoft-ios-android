package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.Map;

import org.junit.Test;

/**
 * The words and numbers that the kernel job changes in the hosted setup: the step table's label and room, what a stop for want of a
 * kernel says (HostedKernelImport.neededText with a plan), what is an own answer (OwnAnswer), and the Set up line (HostedSetupText).
 */
public class HostedKernelWordsTest {
    private static final File DIR = new File("/data/user/0/com.asoft.ios.dev/files/hosted27/import");

    private static HostedSetupPlan real() throws IOException {
        return HostedSetupPlan.load(HostedK2Fixture.PINS);
    }

    @Test
    public void theKernelStepIsCalledWhatItDoesNow() {
        String label = null;
        for (String[] s : PhoneSetupHosted.STEPS) {
            if (s[0].equals("kernel")) {
                label = s[1];
            }
        }
        assertEquals("Make iOS's kernel collection (helper VM)", label);
        assertFalse(label.contains("PC"));
        // the order is the same
        assertEquals("kernel", PhoneSetupHosted.STEPS[PhoneSetupHosted.STEPS.length - 2][0]);
    }

    @Test
    public void theKernelStepNeedsRoomForTheKitTheJobsDisksAndTheCollectionTwice() {
        double gb = PhoneSetupHosted.addGB("kernel");
        // the kit tar and its folder (80 MB), the in.tar (65 MB), the out tar and its unpack and the taking in (94 MB each): more than 0.4 GB
        assertTrue(String.valueOf(gb), gb >= 0.5);
        assertTrue(String.valueOf(gb), gb < 1);
    }

    @Test
    public void theNeededTextNamesTheKitAndTheTwoWaysAndStillStartsAsItAlwaysDid() throws IOException {
        String t = HostedKernelImport.neededText(DIR, real());
        assertTrue(t, t.startsWith(HostedKernelImport.NEEDED));
        assertTrue(t, t.contains("hosted27-kernel-kit-24A446.tar"));
        assertTrue(t, t.contains("40 MB"));
        assertTrue(t, t.contains(DIR.getPath()));
        assertTrue(t, t.contains("built on a PC"));
        assertTrue(t, t.contains("tap Resume"));
        assertTrue(OwnAnswer.is(t));
        // without a kernel kit in the plan, or without a plan, it is the text it was
        Map<String, Object> d = HostedK2Fixture.tree();
        d.remove("kernelKit");
        assertEquals(HostedKernelImport.neededText(DIR), HostedKernelImport.neededText(DIR, HostedK2Fixture.plan(d)));
        assertEquals(HostedKernelImport.neededText(DIR), HostedKernelImport.neededText(DIR, null));
    }

    @Test
    public void theKernelKitNotBeingPublishedIsAnOwnAnswerAndTheScreensShowItAsInformation() {
        String m = HostedKit.KERNEL_NOT_PUBLISHED + " (the server answers 404 for x.tar). More words.";
        assertTrue(OwnAnswer.is(m));
        assertTrue(HostedSetupText.kernelAsk(m));
        assertTrue(HostedSetupText.kernelAsk(HostedKernelImport.neededText(DIR)));
        assertTrue(OwnAnswer.is(HostedKit.NOT_PUBLISHED + " (404)"));
        assertFalse(HostedSetupText.kernelAsk(HostedKit.NOT_PUBLISHED + " (404)"));
        assertFalse(HostedSetupText.kernelAsk("The image set is not whole: x"));
        assertFalse(HostedSetupText.kernelAsk(null));
        assertFalse(OwnAnswer.is("the kernel made on this phone is not the one this build expects: kernel.kc has SHA-256 00..."));
        assertFalse(OwnAnswer.is("the helper VM's kernel job failed (match: prelink match failed (exit 4))"));
    }

    @Test
    public void theSetUpLineSaysThePhoneMakesTheKernelWhenThePlanCanAndAskForOneWhenItCannot() throws IOException {
        String with = HostedSetupText.kernelNext(DIR, real());
        assertTrue(with, with.startsWith("Next the setup makes iOS 27's kernel on this phone"));
        assertTrue(with, with.contains("hosted27-kernel-kit-24A446.tar"));
        assertTrue(with, with.contains("about 40 MB"));
        assertTrue(with, with.contains(DIR.getPath()));
        assertTrue(with, with.contains("choose it below"));
        // it is not a stop: it must not read as the old "not here yet"
        assertFalse(with, with.contains(HostedKernelImport.NEEDED));
        assertEquals(HostedKernelImport.neededText(DIR), HostedSetupText.kernelNext(DIR, null));
        Map<String, Object> d = HostedK2Fixture.tree();
        d.remove("kernelKit");
        assertEquals(HostedKernelImport.neededText(DIR), HostedSetupText.kernelNext(DIR, HostedK2Fixture.plan(d)));
    }
}

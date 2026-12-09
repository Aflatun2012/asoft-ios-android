package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/** What the first-run screen recommends (OnboardingPick) and the words it says it in. */
public class OnboardingPickTest {
    /** The real row of devices.json for the UMS9230E (a Xiaomi 25028RN03A). */
    private static final String UMS_NOTE = "one report: iOS 16 ran 10 min with 2 GB on a 4 GB phone, but only up to 1 fps, barely usable;"
            + " the phone's own cleaner closed the app twice before";

    private static TestedPhones.Entry row(String soc, String guest, boolean works, String note) {
        return new TestedPhones.Entry(soc, "", Collections.singletonList(guest), works, "", note);
    }

    private static OnboardingPick.Facts strong() {
        OnboardingPick.Facts f = new OnboardingPick.Facts();
        f.model = "SM-S938B";
        f.ramBytes = 11_500_000_000L;
        f.hostedPanel = true;
        f.hostedRan = true;
        f.hostedOk = true;
        f.gpuRan = true;
        f.gpuPass = true;
        f.gpuName = "Adreno 830";
        f.listKnown = true;
        return f;
    }

    private static OnboardingPick.Facts weak() {
        OnboardingPick.Facts f = new OnboardingPick.Facts();
        f.model = "25028RN03A";
        f.ramBytes = 3_700_000_000L;
        f.hostedPanel = true;
        f.hostedRan = true;
        f.hostedReasons.add("iOS 27 only runs on phones with a Qualcomm Adreno GPU for now; this phone has a Mali GPU.");
        f.gpuRan = true;
        f.gpuNever = true;
        f.gpuWhy.add("VK_EXT_external_memory_host");
        f.listKnown = true;
        f.row16 = row("UMS9230E", "ios16", true, UMS_NOTE);
        return f;
    }

    @Test
    public void strongPhoneGetsIos27() {
        OnboardingPick.Pick p = OnboardingPick.decide(strong());
        assertEquals(TestedPhones.IOS27, p.guest);
        assertEquals(OnboardingPick.ISLAND, p.device);
        assertEquals("iOS 27 fits this phone", p.title);
        assertEquals("Not emulated: it runs on the phone's own chip.", p.line);
        assertEquals("Set up iOS 27", p.button);
        assertFalse(p.quiet);
        assertEquals("Also runs here: iOS 26, iOS 16, watchOS", p.also);
        assertEquals("See the others", p.otherLink);
        assertEquals(3, p.others.size());
    }

    @Test
    public void theGatesNoteIsTheCaution() {
        OnboardingPick.Facts f = strong();
        f.hostedNote = "Not tested on this phone model yet: iOS 27 has only been run on the Galaxy S25 Ultra (this is a SM-X).";
        assertEquals(f.hostedNote, OnboardingPick.decide(f).caution);
    }

    @Test
    public void iosTwentySixWhenTheGateFailsButTheGpuPasses() {
        OnboardingPick.Facts f = strong();
        f.hostedOk = false;
        f.hostedReasons.add("iOS 27 needs Android 10 or newer; this phone has Android 9.");
        f.gpuNoSparse = true;
        f.ramBytes = 6_000_000_000L;
        f.ramWarning = "This phone has 6.0 GB of RAM: Android may close iOS 26 while it runs.";
        f.gpuSlow = "The CPU lacks what the fast engine needs (asimddp): it would run very slowly.";
        f.nativeMissing = "asimddp";
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertEquals(TestedPhones.IOS26, p.guest);
        assertEquals(OnboardingPick.ISLAND, p.device);
        assertEquals("iOS 26 runs here", p.title);
        assertTrue(p.caution.contains("Compatibility mode"));
        assertTrue(p.caution.contains("6.0 GB of RAM"));
        assertTrue(p.caution.contains("fast engine"));
        assertTrue(p.quiet);
        assertEquals("Also runs here: iOS 16, watchOS", p.also);
        assertTrue(p.others.get(0).startsWith("iOS 27: iOS 27 needs Android 10"));
    }

    @Test
    public void aCleanIos26PassIsFilled() {
        OnboardingPick.Facts f = strong();
        f.hostedOk = false;
        f.hostedReasons.add("x");
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertEquals("Set up iOS 26", p.button);
        assertFalse(p.quiet);
        assertEquals("", p.caution);
    }

    @Test
    public void weakPhoneQuotesItsReport() {
        OnboardingPick.Pick p = OnboardingPick.decide(weak());
        assertEquals(TestedPhones.IOS16, p.guest);
        assertEquals(OnboardingPick.HOME, p.device);
        assertEquals("iOS 16 runs here, slowly", p.title);
        assertEquals("A report for this chip: up to 1 fps, barely usable.", p.line);
        assertEquals("Set up iOS 16 anyway", p.button);
        assertTrue(p.quiet);
        assertEquals("Why not the others", p.otherLink);
        assertEquals("", p.also);
        assertEquals(3, p.others.size());
        assertTrue(p.others.get(1).startsWith("iOS 26: will not run here"));
    }

    @Test
    public void aChipNobodyReportedIsNotKnown() {
        OnboardingPick.Facts f = weak();
        f.row16 = null;
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertEquals("iOS 16 runs here", p.title);
        assertTrue(p.line.contains("not known"));
        assertFalse(p.quiet);
        assertEquals("Set up iOS 16", p.button);
    }

    @Test
    public void noListIsNotKnownEither() {
        OnboardingPick.Facts f = weak();
        f.row16 = null;
        f.listKnown = false;
        assertTrue(OnboardingPick.decide(f).line.contains("not known"));
    }

    @Test
    public void aCpuWithoutTheFastEngineRunsVerySlowly() {
        OnboardingPick.Facts f = weak();
        f.row16 = null;
        f.nativeMissing = "atomics asimddp";
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertTrue(p.line.contains("very slowly"));
        assertTrue(p.line.contains("atomics asimddp"));
        assertEquals("iOS 16 runs here, slowly", p.title);
        assertTrue(p.quiet);
    }

    @Test
    public void aFastEnoughReportIsFilledAndLongSetupsAreSaid() {
        OnboardingPick.Facts f = weak();
        f.row16 = row("SM8450", "ios16", true, "one report: iOS 16 ran 15 min, up to 9 fps; the setup took 11 h 38 min (disk build 10 h 14 min)");
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertEquals("A report for this chip: up to 9 fps.", p.line);
        assertEquals("Setup took 11 h 38 min in that report.", p.caution);
        assertFalse(p.quiet);
    }

    @Test
    public void aMixedNoteIsReadPerSystem() {
        String note = "one report each: iOS 26 ran 10 min, up to 46 fps. iOS 16 on a OnePlus ran 15 min, up to 27 fps; the setup took 1 h 11 min";
        OnboardingPick.Report r = OnboardingPick.Report.read(note, "iOS 16");
        assertEquals(27, r.fps);
        assertEquals("1 h 11 min", r.setup);
        assertEquals(46, OnboardingPick.Report.read(note, "iOS 26").fps);
    }

    @Test
    public void aSlowIos26ReportOnAPassingGpuIsAQuietButton() {
        OnboardingPick.Facts f = strong();
        f.hostedOk = false;
        f.hostedReasons.add("x");
        f.row26 = row("SM6475", "ios26", true, "one report: ran 15 min at the 2x screen with 3 GB for iOS 26, up to 2 fps, so barely usable");
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertTrue(p.quiet);
        assertTrue(p.caution.contains("up to 2 fps"));
    }

    @Test
    public void notArmRecommendsNothing() {
        OnboardingPick.Facts f = strong();
        f.notArm = true;
        assertEquals("", OnboardingPick.decide(f).guest);
    }

    @Test
    public void ifNothingRanTheAnswerIsIos16() {
        OnboardingPick.Pick p = OnboardingPick.decide(new OnboardingPick.Facts());
        assertEquals(TestedPhones.IOS16, p.guest);
        assertEquals(Arrays.asList(true), Arrays.asList(p.others.size() == 3));
    }

    private static OnboardingPick.Facts rootedPhone(boolean root, boolean port, boolean inBuild) {
        OnboardingPick.Facts f = weak();
        f.rootSeen = root;
        f.rootedPort = port;
        f.rootedInBuild = inBuild;
        return f;
    }

    @Test
    public void gateFailsButRootAndPortPickIos27WithRoot() {
        OnboardingPick.Pick p = OnboardingPick.decide(rootedPhone(true, true, true));
        assertEquals(TestedPhones.IOS27, p.guest);
        assertEquals("iOS 27 fits this phone, with root", p.title);
        assertEquals("Not emulated: it runs on the phone's own chip. Android pauses while iOS runs.", p.line);
        assertEquals("Root was seen on this phone. The first Start asks for it; without root iOS 27 does not start here.", p.caution);
        assertEquals("Set up iOS 27", p.button);
        assertTrue(p.others.get(0).startsWith("iOS 27 without root: iOS 27 only runs on phones with a Qualcomm"));
    }

    @Test
    public void portWithoutRootIsNotIos27() {
        assertFalse(TestedPhones.IOS27.equals(OnboardingPick.decide(rootedPhone(false, true, true)).guest));
    }

    @Test
    public void rootWithoutPortIsNotIos27() {
        OnboardingPick.Pick p = OnboardingPick.decide(rootedPhone(true, false, true));
        assertFalse(TestedPhones.IOS27.equals(p.guest));
        assertTrue(p.others.contains("iOS 27 with root: root was seen, but this phone model has no rooted port yet."));
    }

    @Test
    public void rootedModeNotInBuildIsNotIos27() {
        assertFalse(TestedPhones.IOS27.equals(OnboardingPick.decide(rootedPhone(true, true, false)).guest));
    }

    @Test
    public void gatePassesAndRootWithPortKeepsThePickAndSaysSo() {
        OnboardingPick.Facts f = strong();
        f.rootSeen = true;
        f.rootedPort = true;
        f.rootedInBuild = true;
        OnboardingPick.Pick p = OnboardingPick.decide(f);
        assertEquals(TestedPhones.IOS27, p.guest);
        assertEquals("iOS 27 fits this phone", p.title);
        assertTrue(p.also.endsWith("This phone has root: iOS 27 can also run in rooted mode. The first Start asks which."));
    }
}

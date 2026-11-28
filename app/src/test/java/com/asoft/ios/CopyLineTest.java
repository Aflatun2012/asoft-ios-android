package com.asoft.ios;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The disk build's copy line with its total and what is left (A#374), and the bar that goes with it. */
public class CopyLineTest {
    @Test
    public void theCopyLineSaysTheTotalAndWhatIsLeft() {
        // A#374's screenshot: "copying iOS (1199 MB)" at 17 %, with no way to tell how far that is
        assertEquals("copying iOS (1199 of about 11400 MB, about 10200 MB left)", PhoneSetup.copyText("copying iOS (1199 MB)"));
        assertEquals("copying iOS (0 of about 11400 MB, about 11400 MB left)", PhoneSetup.copyText("copying iOS (0 MB)"));
        assertEquals("copying iOS (8446 of about 11400 MB, about 3000 MB left)", PhoneSetup.copyText("copying iOS (8446 MB)"));
        assertEquals("copying iOS (11273 of about 11400 MB, about 100 MB left)", PhoneSetup.copyText("copying iOS (11273 MB)"));
    }

    @Test
    public void theLastStretchSaysNearlyDoneAndNeverANegativeRest() {
        // the two finished copies in saved logs ended on this line
        assertEquals("copying iOS (11348 MB, nearly done)", PhoneSetup.copyText("copying iOS (11348 MB)"));
        // another iOS build's images may be bigger than the estimate
        assertEquals("copying iOS (11400 MB, nearly done)", PhoneSetup.copyText("copying iOS (11400 MB)"));
        assertEquals("copying iOS (12600 MB, nearly done)", PhoneSetup.copyText("copying iOS (12600 MB)"));
    }

    @Test
    public void everyOtherLineStaysAsItIs() {
        for (String s : new String[] {"copying iOS", "unpacking the iOS images (555 of 7137 MB)", "setting iOS up", "iOS disk ready",
                "copying iOS onto its disk", "copying iOS (x MB)", "copying iOS (12 MB) and more", ""}) {
            assertEquals(s, PhoneSetup.copyText(s));
            assertEquals(-1, PhoneSetup.copiedMb(s));
            assertEquals(42, PhoneSetup.copyPct(s, 42));
        }
        assertEquals(null, PhoneSetup.copyText(null));
        assertEquals(-1, PhoneSetup.copiedMb(null));
        assertEquals(1199, PhoneSetup.copiedMb(" copying iOS (1199 MB) "));
    }

    @Test
    public void theBarRunsFromTenToNinetyOverTheRealTotal() {
        // the helper's own bar divides by 12500 MB and stood at 82 % when the copy ended
        assertEquals(10, PhoneSetup.copyPct("copying iOS (0 MB)", 10));
        assertEquals(18, PhoneSetup.copyPct("copying iOS (1199 MB)", 17));
        assertEquals(50, PhoneSetup.copyPct("copying iOS (5700 MB)", 46));
        assertEquals(89, PhoneSetup.copyPct("copying iOS (11348 MB)", 82));
        assertEquals(90, PhoneSetup.copyPct("copying iOS (11400 MB)", 82));
        assertEquals(90, PhoneSetup.copyPct("copying iOS (12600 MB)", 90));
    }
}

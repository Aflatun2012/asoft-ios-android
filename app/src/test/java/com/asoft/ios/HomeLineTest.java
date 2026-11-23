package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class HomeLineTest {
    private static RootedCheck ready() {
        return RootedCheckTest.good().withPreflight(true, null);
    }

    @Test
    public void aPhoneTheModeIsNotOfferedOnSaysSoWhateverWasRead() {
        assertEquals(HomeLine.UNSUPPORTED, HomeLine.of(false, null));
        assertEquals(HomeLine.UNSUPPORTED, HomeLine.of(false, ready()));
        assertEquals("Not supported on this phone yet", HomeLine.state(HomeLine.UNSUPPORTED));
    }

    @Test
    public void nothingReadYetIsUnknown() {
        assertEquals(HomeLine.UNKNOWN, HomeLine.of(true, null));
        RootedCheck nothing = RootedCheck.of(RootedStatus.parse(new ArrayList<String>(), new ArrayList<String>()), RootedCheckTest.mine());
        assertEquals(HomeLine.UNKNOWN, HomeLine.of(true, nothing));
        assertTrue(HomeLine.state(HomeLine.UNKNOWN).contains("needs root"));
    }

    @Test
    public void readyNotReadyAndOpen() {
        RootedCheck ready = ready();
        assertEquals(HomeLine.READY, HomeLine.of(true, ready));
        assertTrue(HomeLine.detail(HomeLine.READY, ready).contains("27.0.1"));
        // a set that is up but not asked yet, a refused preflight, no stage and a missing image are not ready
        assertEquals(HomeLine.NOT_SET_UP, HomeLine.of(true, RootedCheckTest.good()));
        RootedCheck refused = RootedCheckTest.good().withPreflight(false, "no iOS image set is installed");
        assertEquals(HomeLine.NOT_SET_UP, HomeLine.of(true, refused));
        assertEquals("no iOS image set is installed", HomeLine.detail(HomeLine.NOT_SET_UP, refused));
        RootedCheck noStage = RootedCheck.of(RootedCheckTest.status("none", null, null, null), RootedCheckTest.mine());
        assertEquals(HomeLine.NOT_SET_UP, HomeLine.of(true, noStage));
        assertEquals("Nothing is prepared for this mode on this phone yet.", HomeLine.detail(HomeLine.NOT_SET_UP, noStage));
        RootedCheck open = RootedCheck.of(RootedCheckTest.status("present", "open running", RootedCheckTest.RUNTIME,
                RootedCheckTest.IMAGE), RootedCheckTest.mine());
        assertEquals(HomeLine.OPEN, HomeLine.of(true, open));
        assertTrue(HomeLine.detail(HomeLine.OPEN, open).contains("both volume keys"));
    }

    @Test
    public void aFailsafeReturnIsNotHiddenOnHome() {
        List<String> results = new ArrayList<>();
        results.add("stage present");
        results.add("script asoft_session.sh " + RootedCheckTest.H1);
        results.add("script asoft_return.sh " + RootedCheckTest.H2);
        results.add("script boot.path " + RootedCheckTest.H3);
        results.add("json runtime.json " + RootedCheckTest.RUNTIME.length());
        results.add("json manifest.json " + RootedCheckTest.IMAGE.length());
        results.add("session none returned");
        results.add("outcome failsafe 1763160100 x");
        List<String> rows = new ArrayList<>();
        rows.add("runtime.json " + RootedCheckTest.RUNTIME);
        rows.add("manifest.json " + RootedCheckTest.IMAGE);
        RootedCheck c = RootedCheck.of(RootedStatus.parse(results, rows), RootedCheckTest.mine()).withPreflight(true, null);
        assertEquals(HomeLine.TROUBLE, HomeLine.of(true, c));
        assertTrue(HomeLine.state(HomeLine.TROUBLE).contains("restart"));
    }

    @Test
    public void everyStateHasWordsWithoutACheck() {
        for (int s : new int[] {HomeLine.UNKNOWN, HomeLine.UNSUPPORTED, HomeLine.NOT_SET_UP, HomeLine.READY, HomeLine.OPEN, HomeLine.TROUBLE}) {
            assertFalse(HomeLine.state(s).isEmpty());
            assertFalse(HomeLine.detail(s, null).isEmpty());
        }
    }
}

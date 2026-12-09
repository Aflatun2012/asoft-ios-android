package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class WorksOfferTest {
    private static final long NOW = 1_800_000_000_000L, DAY = 24 * 3600_000L;
    private static final String APP = "0.1.6";
    private static final List<TestedPhones.Entry> LIST = TestedPhones.parse(TestedPhonesTest.SEED);

    private static WorksRun good() {
        WorksRun r = new WorksRun();
        r.guest = "ios26";
        r.app = APP;
        r.firstFrameS = 130;
        r.aliveS = 700;
        return r;
    }

    /** A phone that is not on the list, a fresh list, a good run, nothing dismissed or opened: the offer. */
    private static boolean offer(long listAt, List<TestedPhones.Entry> list, String soc, String gpu, String guest, WorksRun run,
            String dismissed, String opened) {
        return WorksOffer.offer(NOW, listAt, list, soc, gpu, guest, run, APP, dismissed, opened);
    }

    private static boolean base(WorksRun run) {
        return offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", run, "", "");
    }

    @Test
    public void theMenuEntryNeedsAGoodRunOfThisAppVersionAndNothingElse() {
        assertTrue(WorksOffer.menuEntry(good(), APP));
        assertFalse("no run", WorksOffer.menuEntry(null, APP));
        assertFalse("another app version", WorksOffer.menuEntry(good(), "0.1.9"));
        WorksRun crashed = good();
        crashed.crashed = true;
        assertFalse(WorksOffer.menuEntry(crashed, APP));
        WorksRun short_ = good();
        short_.aliveS = WorksRun.GOOD_ALIVE_S - 1;
        assertFalse(WorksOffer.menuEntry(short_, APP));
        // what keeps the quiet line away does not touch the menu: a phone on the list, a stale list, "Not now", an opened report
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "adreno 830", "ios26", good(), "", ""));
        assertFalse(offer(0, null, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
        assertFalse(offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), APP, ""));
        assertFalse(offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", APP));
        assertTrue(WorksOffer.menuEntry(good(), APP));
        assertEquals("Send a works report", WorksOffer.MENU_ITEM);
    }

    @Test
    public void offersWhenEverythingHolds() {
        assertTrue(base(good()));
    }

    @Test
    public void noListNoOffer() {
        assertFalse(offer(NOW - DAY, null, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
        assertFalse(offer(0, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
    }

    @Test
    public void aStaleListGivesNoOffer() {
        assertTrue(offer(NOW - 7 * DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
        assertFalse(offer(NOW - 7 * DAY - 1, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
        // fetched "in the future": the clock was set back
        assertFalse(offer(NOW + 1000, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", ""));
    }

    @Test
    public void aKeyListedAsWorksIsNotOffered() {
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "adreno 830", "ios26", good(), "", ""));
    }

    /** A list with one "works" row of SM8635 and iOS 26, its GPU written as @gpu. */
    private static List<TestedPhones.Entry> listOf(String gpu) {
        return TestedPhones.parse("{\"devices\":[{\"soc\":\"SM8635\",\"gpu\":\"" + gpu
                + "\",\"os\":[\"ios26\"],\"state\":\"works\"}]}");
    }

    @Test
    public void aListedPhoneOnTheAppsDriverIsNotOfferedWhateverThePrefixSpelling() {
        String turnip = "Turnip Adreno (TM) 735", plain = "Adreno (TM) 735";
        // the row and the phone both say "Turnip", as the Turnip log's "gpu:" line does
        assertFalse(offer(NOW - DAY, listOf(turnip), "SM8635", turnip, "ios26", good(), "", ""));
        // a row without it, a phone with it
        assertFalse(offer(NOW - DAY, listOf(plain), "SM8635", turnip, "ios26", good(), "", ""));
        // a row with it, a phone without it (the Turnip route switched off)
        assertFalse(offer(NOW - DAY, listOf(turnip), "SM8635", plain, "ios26", good(), "", ""));
        assertFalse(offer(NOW - DAY, listOf(plain), "SM8635", plain, "ios26", good(), "", ""));
    }

    @Test
    public void anotherGpuNumberOnTheSameSocIsStillOffered() {
        for (String row : new String[] {"Turnip Adreno (TM) 735", "Adreno (TM) 735"}) {
            assertTrue(row, offer(NOW - DAY, listOf(row), "SM8635", "Turnip Adreno (TM) 740", "ios26", good(), "", ""));
            assertTrue(row, offer(NOW - DAY, listOf(row), "SM8635", "Adreno (TM) 740", "ios26", good(), "", ""));
        }
        // the listed GPU on another SoC, and the listed phone on a guest its row is not about, are not on the list
        assertTrue(offer(NOW - DAY, listOf("Turnip Adreno (TM) 735"), "SM8650", "Turnip Adreno (TM) 735", "ios26", good(), "", ""));
        WorksRun w = good();
        w.guest = "watch";
        assertTrue(offer(NOW - DAY, listOf("Turnip Adreno (TM) 735"), "SM8635", "Turnip Adreno (TM) 735", "watch", w, "", ""));
        // and a phone on the app's driver that the list does not know is offered
        assertTrue(offer(NOW - DAY, LIST, "SM8635", "Turnip Adreno (TM) 735", "ios26", good(), "", ""));
    }

    @Test
    public void aKeyListedAsFailsIsOfferedWhenTheRunWasGood() {
        assertTrue(offer(NOW - DAY, LIST, "MT6985", "Mali-G720", "ios26", good(), "", ""));
        WorksRun r = good();
        r.aliveS = 100;
        assertFalse(offer(NOW - DAY, LIST, "MT6985", "Mali-G720", "ios26", r, "", ""));
    }

    @Test
    public void ios16IsOfferedOnSocAloneEvenWithoutAGpuName() {
        WorksRun r = good();
        r.guest = "ios16";
        assertTrue(offer(NOW - DAY, LIST, "SM8650", "", "ios16", r, "", ""));
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "", "ios16", r, "", ""));
        // iOS 26 needs the GPU's name for its key
        assertFalse(offer(NOW - DAY, LIST, "SM8650", "", "ios26", good(), "", ""));
        assertFalse(offer(NOW - DAY, LIST, "", "", "ios16", r, "", ""));
    }

    @Test
    public void noRunNoOffer() {
        assertFalse(base(null));
    }

    @Test
    public void aRunThatWasTooShortDoesNotCount() {
        WorksRun r = good();
        r.aliveS = 599;
        assertFalse(base(r));
        r.aliveS = 600;
        assertTrue(base(r));
    }

    @Test
    public void noFirstFrameNoOffer() {
        WorksRun r = good();
        r.firstFrameS = -1;
        assertFalse(base(r));
    }

    @Test
    public void aCrashRecordEndsIt() {
        WorksRun r = good();
        r.crashed = true;
        assertFalse(base(r));
    }

    @Test
    public void dismissedOrOpenedForThisVersionIsNotOfferedAgain() {
        assertFalse(offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), APP, ""));
        assertFalse(offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "", APP));
        // a "Not now" of an older version does not carry over
        assertTrue(offer(NOW - DAY, LIST, "SM8650", "Adreno (TM) 750", "ios26", good(), "0.1.5", "0.1.5"));
    }

    /** iOS 27's run as HostedService keeps it: a first picture after 70 s, alive 11 minutes. */
    private static WorksRun hosted() {
        return WorksRun.hosted(APP, 70, 660, 4096, "Full", 2, 1500, "LIFTED");
    }

    @Test
    public void ios27IsOfferedOnSocAloneOnAPhoneNotListedForIt() {
        // the S25 is on the list for iOS 26, iOS 16 and the watch, not for iOS 27: the report is wanted
        assertTrue(offer(NOW - DAY, LIST, "SM8750", "", "ios27", hosted(), "", ""));
        // no GPU name needed (the iOS 26 GPU check may never have run), but the SoC is
        assertTrue(offer(NOW - DAY, LIST, "SM8650", "", "ios27", hosted(), "", ""));
        assertFalse(offer(NOW - DAY, LIST, "", "Adreno (TM) 750", "ios27", hosted(), "", ""));
    }

    @Test
    public void ios27ListedAsWorksIsNotOffered() {
        List<TestedPhones.Entry> list = TestedPhones.parse("{\"devices\":["
                + "{\"soc\":\"SM8750\",\"gpu\":\"Adreno (TM) 830\",\"os\":[\"ios26\",\"ios16\",\"watch\",\"ios27\"],\"state\":\"works\"}]}");
        assertFalse(offer(NOW - DAY, list, "SM8750", "", "ios27", hosted(), "", ""));
        // a "works" row of the other guests says nothing of iOS 27
        assertTrue(offer(NOW - DAY, LIST, "SM8750", "Adreno (TM) 830", "ios27", hosted(), "", ""));
    }

    @Test
    public void ios27FollowsTheSameRunRules() {
        // not before a first picture and ten minutes (WorksRun.hosted keeps nothing then)
        assertNull(WorksRun.hosted(APP, -1, 900, 4096, "Full", 0, 1500, "LIFTED"));
        assertNull(WorksRun.hosted(APP, 70, WorksRun.GOOD_ALIVE_S - 1, 4096, "Full", 0, 1500, "LIFTED"));
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "", "ios27", null, "", ""));
        // a crash record of the run ends it
        WorksRun r = hosted();
        r.crashed = true;
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "", "ios27", r, "", ""));
        // another app version's run does not count
        assertFalse(WorksOffer.offer(NOW, NOW - DAY, LIST, "SM8750", "", "ios27", hosted(), "0.1.9", "", ""));
        // "Not now" or opened on this version: not again; an older version's answer does not carry over
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "", "ios27", hosted(), APP, ""));
        assertFalse(offer(NOW - DAY, LIST, "SM8750", "", "ios27", hosted(), "", APP));
        assertTrue(offer(NOW - DAY, LIST, "SM8750", "", "ios27", hosted(), "0.1.5", "0.1.5"));
        // no list (offline, or never fetched) or a stale one: silent
        assertFalse(offer(NOW - DAY, null, "SM8750", "", "ios27", hosted(), "", ""));
        assertFalse(offer(NOW - 8 * DAY, LIST, "SM8750", "", "ios27", hosted(), "", ""));
    }

    @Test
    public void aRunOfAnotherAppVersionDoesNotCount() {
        WorksRun r = good();
        r.app = "0.1.5";
        assertFalse(base(r));
    }
}

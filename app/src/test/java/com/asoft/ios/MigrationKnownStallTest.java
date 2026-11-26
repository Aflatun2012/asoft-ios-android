package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The known stall (K18) ends the DataMigration wait 120 min after the churn's onset, whether or not the shell answers
 * now and then. Sequences modelled on the reports: A#65 (the shell answered at 26, 31, 35, 60, 75 and 81 min of the churn
 * and the boot ran to the 5 h ceiling), A#111 (silent, pid past 99,000 at 246 min), the slow finisher A#312.
 */
public class MigrationKnownStallTest {
    private static final long MIN = SetupLimits.MIN;

    private static String pid(int n) {
        return "AMFI: Launch Constraint Violation (not enforcing) launching proc[vc: 1 pid: " + n + "]: /bin/bash, launch type 1\n";
    }

    /** A boot that answered until minute 15, was silent from 19, and passed the onset at minute 22. */
    private static MigrationWatch churnBegun() {
        MigrationWatch w = new MigrationWatch(0);
        w.observe(15 * MIN, true, pid(188), 1000);
        w.observe(19 * MIN, false, pid(680), 1000);
        w.observe(22 * MIN, false, pid(1700), 1000);
        assertTrue(w.onsetSeen());
        return w;
    }

    @Test
    public void aShellThatAnswersNowAndThenIsEndedAt120MinAfterTheOnset() {
        MigrationWatch w = churnBegun();
        int p = 1700;
        for (long m = 23; m <= 400; m++) {
            boolean answers = (m - 22) % 30 == 0;          // A#65: answers between silences of up to 30 min
            p += 130;
            w.observe(m * MIN, answers, pid(p), 1000);
            MigrationWatch.Verdict v = w.verdict(m * MIN);
            if (m < 22 + 120) {
                assertEquals("minute " + m, MigrationWatch.Verdict.WAIT, v);
            } else {
                assertEquals("minute " + m, MigrationWatch.Verdict.STALL_KNOWN, v);
                return;
            }
        }
        throw new AssertionError("never ended");
    }

    @Test
    public void aShellThatNeverAnswersIsStillEndedByTheSilenceLimitsFirst() {
        MigrationWatch w = churnBegun();
        int p = 1700;
        MigrationWatch.Verdict first = null;
        long at = -1;
        for (long m = 23; m <= 400 && first == null; m++) {
            p += 130;
            w.observe(m * MIN, false, pid(p), 1000);
            MigrationWatch.Verdict v = w.verdict(m * MIN);
            if (v != MigrationWatch.Verdict.WAIT) {
                first = v;
                at = m;
            }
        }
        // 120 min of silence from the last answer (minute 15) while the pid races: the churn verdict, before 22 + 120
        assertEquals(MigrationWatch.Verdict.STALL_CHURN, first);
        assertEquals(15 + 120, at);
    }

    @Test
    public void aSlowBootThatAnswersEveryPassNeverGetsTheKnownStall() {
        MigrationWatch w = new MigrationWatch(0);
        for (long m = 1; m < 300; m++) {
            w.observe(m * MIN, true, pid(86 + (int) (m * 1566 / 300)), 100 + (int) m);
            assertEquals("minute " + m, MigrationWatch.Verdict.WAIT, w.verdict(m * MIN));
        }
        w.observe(300 * MIN, true, pid(1700), 500);
        assertEquals(MigrationWatch.Verdict.CEILING, w.verdict(300 * MIN));
        assertFalse(w.onsetSeen());
    }

    @Test
    public void theKnownStallComesBeforeTheCeilingWhenBothHold() {
        MigrationWatch w = churnBegun();
        w.observe(300 * MIN, true, pid(9000), 1000);
        assertEquals(MigrationWatch.Verdict.STALL_KNOWN, w.verdict(300 * MIN));
    }

    @Test
    public void sinceOnsetCountsFromTheOnset() {
        MigrationWatch w = new MigrationWatch(0);
        assertEquals(0, w.sinceOnsetMin(50 * MIN));
        w = churnBegun();
        assertEquals(0, w.sinceOnsetMin(22 * MIN));
        assertEquals(98, w.sinceOnsetMin(120 * MIN));
    }

    @Test
    public void theTextNamesTheKnownStallAndSaysAResumeSometimesGetsThrough() {
        String what = MigrationWatch.stallText(MigrationWatch.Verdict.STALL_KNOWN, 120);
        assertTrue(what, what.contains("known stall") && what.contains("issue #16") && !what.contains("A#16") && what.contains("120"));
        String first = StallHistory.userTextKnown(what, 1);
        assertTrue(first, first.contains("from the beginning and sometimes gets through") && first.contains("no promise") && !first.contains("unlikely") && first.contains("share the log as a file"));
        assertFalse(first, first.contains("Tap Resume"));
        assertFalse(first, first.contains("time in a row"));
        assertTrue(StallHistory.userTextKnown(what, 3).contains("third time in a row"));
    }
}

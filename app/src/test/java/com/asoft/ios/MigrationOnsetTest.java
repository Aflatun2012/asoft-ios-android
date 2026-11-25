package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The onset of the K18 churn as MigrationWatch sees it: the shell has not answered and the console's pid counter
 * passed SetupLimits.ONSET_PID and rose ONSET_RISE since the last answer. The numbers are the first no-answer ticks of
 * the logs of 2026-11-14 to 2026-11-23 (notes/KNOWN-ISSUES.md: our S25 721 then 972 at 21 min; A#111 680 then 1,152
 * at 21 min; A#16 on 0.1.7 1,009 at 21 min, 2,449 at 25 min) and the slow finisher A#312 (pid 86 to 1,652 over 251 min
 * with the shell answering).
 */
public class MigrationOnsetTest {
    private static final long MIN = SetupLimits.MIN;

    private static String pid(int n) {
        return "AMFI: Launch Constraint Violation (not enforcing) launching proc[vc: 1 pid: " + n + "]: /bin/bash, launch type 1\n";
    }

    @Test
    public void aShellThatAnswersIsNeverTheOnsetHoweverHighThePidGets() {
        MigrationWatch w = new MigrationWatch(0);
        for (long t = 1; t <= 251; t++) {
            w.observe(t * MIN, true, pid(86 + (int) (t * 1566 / 251)), 100 + (int) t);       // A#312: pid 86 to 1,652 in 251 min, answering all the way
        }
        assertFalse(w.onsetSeen());
        assertEquals(-1, w.onsetAt());
    }

    @Test
    public void aSilentShellBelowTheLimitIsNotYetTheOnset() {
        MigrationWatch w = new MigrationWatch(0);
        w.observe(15 * MIN, true, pid(188), 1000);
        w.observe(19 * MIN, false, pid(680), 1000);           // our S25's and A#111's first no-answer
        assertFalse(w.onsetSeen());
        w.observe(20 * MIN, false, pid(1009), 1000);          // A#16's
        assertFalse(w.onsetSeen());
    }

    @Test
    public void theOnsetIsTheSilentPassWherePidAndRiseBothPass() {
        MigrationWatch w = new MigrationWatch(0);
        w.observe(15 * MIN, true, pid(188), 1000);
        w.observe(19 * MIN, false, pid(680), 1000);
        w.observe(21 * MIN, false, pid(1152), 1000);          // risen 964 but still under 1,500
        assertFalse(w.onsetSeen());
        w.observe(22 * MIN + 30_000, false, pid(1600), 1000);
        assertTrue(w.onsetSeen());
        assertEquals(22 * MIN + 30_000, w.onsetAt());
        // it stays: a later answer and a quiet pass do not take it back
        w.observe(30 * MIN, true, "", 1000);
        w.observe(31 * MIN, false, "", 1000);
        assertTrue(w.onsetSeen());
        assertEquals(22 * MIN + 30_000, w.onsetAt());
    }

    @Test
    public void aShellThatNeverAnsweredIsMeasuredFromPidZero() {
        MigrationWatch w = new MigrationWatch(0);
        w.observe(2 * MIN, false, pid(1499), 10);
        assertFalse(w.onsetSeen());
        w.observe(3 * MIN, false, pid(1501), 10);
        assertTrue(w.onsetSeen());
    }

    @Test
    public void anAnswerResetsTheRiseButAnAnswerPassIsNeverTheOnset() {
        MigrationWatch w = new MigrationWatch(0);
        w.observe(10 * MIN, true, pid(2000), 10);              // answered at pid 2,000 (a slow but healthy boot)
        w.observe(11 * MIN, false, pid(2300), 10);             // silent, 300 higher: not 500
        assertFalse(w.onsetSeen());
        w.observe(12 * MIN, false, pid(2600), 10);             // 600 higher
        assertTrue(w.onsetSeen());
    }
}

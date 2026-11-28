package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HelperSlowTest {
    @Test
    public void aKilledRunStepsDownOneSizePerKill() {
        // an 8 GB phone, an iOS 16 job: 3072, 2048, 1536 and no further
        assertEquals(3072, Helper.stepDown(3072, 0, Helper.FLOOR_IOS16));
        assertEquals(2048, Helper.stepDown(3072, 1, Helper.FLOOR_IOS16));
        assertEquals(1536, Helper.stepDown(3072, 2, Helper.FLOOR_IOS16));
        assertEquals(1536, Helper.stepDown(3072, 3, Helper.FLOOR_IOS16));
        assertEquals(1536, Helper.stepDown(3072, 4, Helper.FLOOR_IOS16));
        // a 12 GB phone
        assertEquals(3072, Helper.stepDown(4096, 1, Helper.FLOOR_IOS16));
        assertEquals(1536, Helper.stepDown(4096, 4, Helper.FLOOR_IOS16));
    }

    @Test
    public void iOS16sJobsNeverGoBelowOneAndAHalfGiB() {
        // A#144, A#374, A#433, A#481: at 1 GiB the disk build's copy stops at 11.1 to 11.3 GB (rsync code 23), and
        // the count of kills kept the phone at 1 GiB for good. A 4 GB phone starts at 1536 and stays at it, whatever
        // the count says (the count goes up to 4)
        for (int kills = 0; kills <= 4; kills++) {
            assertEquals(1536, Helper.stepDown(1536, kills, Helper.FLOOR_IOS16));
        }
        // no smaller size exists any more, even for a floor that would allow one (0.1.7's after-kill floor was 1024)
        assertEquals(1536, Helper.stepDown(1536, 3, 1024));
        assertEquals(1536, Helper.stepDown(3072, 4, 1024));
        assertEquals(1536, Helper.smaller(1536, 1024));
        assertEquals(1536, Helper.smaller(1536, 0));
    }

    @Test
    public void theScreensSayASmallerVmOnlyWhenItIsOne() {
        // an 8 GB phone (its size: 3072) stepped down to 2048: "this run uses less memory" is true
        assertTrue(Helper.reduced(2048, 7_400_000_000L));
        assertFalse(Helper.reduced(3072, 7_400_000_000L));
        // a 4 GB phone still at its 1536 after a kill: nothing got smaller
        assertFalse(Helper.reduced(1536, 3_700_000_000L));
        // a job whose floor lifts it above the phone's size (iOS 26's 2048 on a 4 GB phone) was never made smaller
        assertFalse(Helper.reduced(2048, 3_700_000_000L));
        // a 12 GB phone at 3072
        assertTrue(Helper.reduced(3072, 11_500_000_000L));
    }

    @Test
    public void theJobFloorsHold() {
        // the iOS 26 jobs keep their files in RAM: never below their floor
        assertEquals(2048, Helper.stepDown(3072, 4, Helper.FLOOR_WORK_IN_RAM));
        assertEquals(2048, Helper.stepDown(2048, 1, Helper.FLOOR_WORK_IN_RAM));
        assertEquals(3072, Helper.stepDown(4096, 1, Helper.FLOOR_WORK_IN_RAM));
    }

    @Test
    public void theRetryStepsAreAsBefore() {
        assertEquals(1536, Helper.smaller(1536, Helper.FLOOR_IOS16));
        assertEquals(1536, Helper.smaller(2048, Helper.FLOOR_IOS16));
        assertEquals(2048, Helper.smaller(3072, Helper.FLOOR_IOS16));
        assertEquals(3072, Helper.smaller(4096, Helper.FLOOR_IOS16));
    }

    @Test
    public void theProbeLineSaysWhereTheTimeGoes() {
        // 8 cores busy for 120 s = 960 s of CPU = 96,000 ticks of 10 ms
        String l = Helper.probeLine(40, 1500 * 1024L, 96_000, 120_000, 1400 * 1024L, "2 (moderate)", "0-7", "3.50 %");
        assertTrue(l, l.startsWith("40 min: QEMU RSS 1500 MB, busy 800 % of one core, MemAvailable 1400 MB"));
        assertTrue(l, l.contains("thermal 2 (moderate), cpuset 0-7, memory pressure 3.50 %"));
        assertTrue(Helper.probeLine(1, -1, -1, 120_000, -1, "x", "-", "n/a").contains("busy ?"));
    }
}

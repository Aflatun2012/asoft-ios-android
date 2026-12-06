package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateCheckStatusTest {
    @Test
    public void okIsOk() {
        assertEquals(UpdateCheck.OUTCOME_OK, UpdateCheck.outcome(200));
    }

    @Test
    public void rateLimitIsExpectedNotAFailure() {
        // issue #563: GitHub's 403 on a shared address; 429 is the same thing
        assertEquals(UpdateCheck.OUTCOME_LIMITED, UpdateCheck.outcome(403));
        assertEquals(UpdateCheck.OUTCOME_LIMITED, UpdateCheck.outcome(429));
    }

    @Test
    public void otherStatusesAreFailures() {
        for (int s : new int[] {301, 400, 401, 404, 500, 502, 503}) {
            assertEquals("" + s, UpdateCheck.OUTCOME_FAILED, UpdateCheck.outcome(s));
        }
    }

    @Test
    public void limitedLineSaysItAndIsNotAnError() {
        String l = UpdateCheck.LIMITED_LINE;
        assertTrue(l, l.contains("GitHub limited the requests from this network"));
        assertTrue(l, l.contains("run again later"));
        assertFalse(l, l.toLowerCase().contains("fail") || l.contains("Exception") || l.contains("HTTP 403"));
        assertEquals("HTTP 403", new UpdateCheck.LimitedException(403).getMessage());
    }
}

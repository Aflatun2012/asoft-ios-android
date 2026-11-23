package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;

import org.junit.Test;

/**
 * When asking adb through the Wireless debugging pairing is worth it, and what a failed try teaches the next ones (HostedAdbReach).
 * The case behind it, from the S25 test of the child process limit screen: the app was paired, the phone's Wi-Fi was off, and Start
 * spent about 24 s looking for adbd's port twice (the panel and the service, with the limit screen's own look in between).
 */
public class HostedAdbReachTest {
    /** A paired app on a phone with Wi-Fi and Wireless debugging on: adb is worth a try. */
    private static HostedAdbReach.Facts healthy() {
        HostedAdbReach.Facts f = new HostedAdbReach.Facts();
        f.paired = true;
        f.wirelessDebugging = 1;
        f.wifi = 1;
        f.epoch = 1;
        return f;
    }

    /** The reader the tests count: what asking adb costs (a port search) happens inside it. */
    private static final class CountingReader implements HostedAdbReach.Reader {
        int calls;
        /** Throw this instead of answering. */
        IOException failure;
        RuntimeException crash;
        final HostedPhantom.AdbRead answer = new HostedPhantom.AdbRead();

        @Override
        public HostedPhantom.AdbRead read() throws IOException {
            calls++;
            if (crash != null) {
                throw crash;
            }
            if (failure != null) {
                throw failure;
            }
            return answer;
        }
    }

    private static final String NO_PORT = "Wireless debugging's port was not found: is it on, and the phone on Wi-Fi?";

    private static IOException noPort() {
        return new IOException(NO_PORT);
    }

    private static String reasonOf(IOException e) {
        assertTrue(e.getClass().getName(), e instanceof HostedAdbReach.Unreachable);
        return e.getMessage();
    }

    // -- what cannot succeed is not tried

    @Test
    public void aHealthyPairingIsWorthATry() {
        assertNull(HostedAdbReach.cannot(healthy()));
    }

    @Test
    public void whatCannotSucceedIsRuledOutWithItsOwnReason() {
        HostedAdbReach.Facts f = healthy();
        f.supported = false;
        assertEquals("Wireless debugging needs Android 11 or later", HostedAdbReach.cannot(f));
        f = healthy();
        f.paired = false;
        assertEquals("the app is not paired with Wireless debugging", HostedAdbReach.cannot(f));
        f = healthy();
        f.refused = true;
        assertEquals("the phone no longer accepts the app's key, so it has to be paired again", HostedAdbReach.cannot(f));
        f = healthy();
        f.wifi = 0;
        assertEquals("the phone is not connected to Wi-Fi, which Wireless debugging needs", HostedAdbReach.cannot(f));
        f = healthy();
        f.wirelessDebugging = 0;
        assertEquals("Wireless debugging is switched off in Developer options", HostedAdbReach.cannot(f));
    }

    @Test
    public void whatCannotBeToldIsTried() {
        // an Android that does not let the app read the network or the switch: a try, not a refusal
        HostedAdbReach.Facts f = healthy();
        f.wifi = -1;
        f.wirelessDebugging = -1;
        assertNull(HostedAdbReach.cannot(f));
    }

    @Test
    public void theFirstReasonInTheOrderWins() {
        HostedAdbReach.Facts f = healthy();
        f.paired = false;
        f.wifi = 0;
        f.wirelessDebugging = 0;
        assertEquals("the app is not paired with Wireless debugging", HostedAdbReach.cannot(f));
        f.paired = true;
        assertTrue(HostedAdbReach.cannot(f).contains("Wi-Fi"));
    }

    /** The S25's evening: Wi-Fi off while Samsung still reports Wireless debugging as on. No search at all. */
    @Test
    public void withWifiOffNoSearchIsMadeEvenThoughTheSwitchStillReadsOn() {
        HostedAdbReach.Facts f = healthy();
        f.wifi = 0;
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        for (boolean force : new boolean[] {false, true}) {
            try {
                HostedAdbReach.fetch(f, 0, force, memo, reader);
                fail("no read without Wi-Fi");
            } catch (IOException e) {
                assertTrue(reasonOf(e).contains("not connected to Wi-Fi"));
            }
        }
        assertEquals("the reader (the port search) never ran", 0, reader.calls);
    }

    @Test
    public void anUnpairedAppIsNotAskedToSearchEither() {
        HostedAdbReach.Facts f = healthy();
        f.paired = false;
        CountingReader reader = new CountingReader();
        try {
            HostedAdbReach.fetch(f, 0, true, new HostedAdbReach.Memo(), reader);
            fail();
        } catch (IOException e) {
            assertTrue(reasonOf(e).contains("not paired"));
        }
        assertEquals(0, reader.calls);
    }

    // -- one try, remembered

    @Test
    public void aReadThatWorksReturnsTheAnswerAndRunsOnce() throws IOException {
        CountingReader reader = new CountingReader();
        reader.answer.monitor = "false";
        reader.answer.max = 2147483647L;
        HostedPhantom.AdbRead r = HostedAdbReach.fetch(healthy(), 0, false, new HostedAdbReach.Memo(), reader);
        assertSame(reader.answer, r);
        assertEquals(1, reader.calls);
    }

    /**
     * The peer's timeline: the panel's Start fails (04:17:06), the limit screen opens (+12 s), "I lifted it another way", Start again
     * (+73 s) and the service's own check (+85 s): five calls, one search.
     */
    @Test
    public void startTheScreenAndTheServiceShareOneFailedTry() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        long[] at = {0, 3_000, 73_000, 85_000, 90_000};
        String first = null;
        for (int i = 0; i < at.length; i++) {
            try {
                HostedAdbReach.fetch(f, at[i], false, memo, reader);
                fail("adb is out of reach");
            } catch (IOException e) {
                if (i == 0) {
                    // the try that searched: its own error goes through, and is the sentence the others repeat
                    assertEquals(NO_PORT, e.getMessage());
                    assertFalse(e instanceof HostedAdbReach.Unreachable);
                    first = HostedAdbReach.plain(e.getMessage());
                } else {
                    assertEquals(first, reasonOf(e));
                }
            }
        }
        assertEquals("one search for all of them", 1, reader.calls);
    }

    @Test
    public void theRememberedReasonIsAPhraseForTheMiddleOfASentence() throws IOException {
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(healthy(), 0, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        String reason = HostedAdbReach.trouble(healthy(), 1_000, memo);
        assertEquals("Wireless debugging's port was not found: is it on, and the phone on Wi-Fi", reason);
        assertFalse(reason.endsWith("?"));
    }

    @Test
    public void theMemoryEndsAfterItsTime() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(f, 10_000, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        assertNotNull(HostedAdbReach.trouble(f, 10_000 + HostedAdbReach.MEMO_MS - 1, memo));
        assertNull("at the limit it is old", HostedAdbReach.trouble(f, 10_000 + HostedAdbReach.MEMO_MS, memo));
        reader.failure = null;
        reader.answer.monitor = "false";
        HostedAdbReach.fetch(f, 10_000 + HostedAdbReach.MEMO_MS, false, memo, reader);
        assertEquals("a new try after the time", 2, reader.calls);
        assertNull("and it worked: nothing is remembered", HostedAdbReach.trouble(f, 10_000 + HostedAdbReach.MEMO_MS + 1, memo));
    }

    @Test
    public void aClockThatWentBackDoesNotKeepAFailureForever() throws IOException {
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        memo.failed(500_000, HostedAdbReach.key(healthy()), "x");
        assertNull(memo.recent(1_000, HostedAdbReach.key(healthy())));
    }

    // -- when the memory stops counting

    @Test
    public void wifiGoingOffAndComingBackMakesTheNextTryReal() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(f, 0, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        // Wi-Fi went off (a Start in that time is answered at once and ends the memory), then on again with the same facts as before
        HostedAdbReach.Facts off = healthy();
        off.wifi = 0;
        try {
            HostedAdbReach.fetch(off, 5_000, false, memo, reader);
            fail();
        } catch (IOException e) {
            assertTrue(reasonOf(e).contains("Wi-Fi"));
        }
        assertEquals(1, reader.calls);
        reader.failure = null;
        HostedAdbReach.fetch(f, 10_000, false, memo, reader);
        assertEquals("the failure from before Wi-Fi went off no longer counts", 2, reader.calls);
    }

    @Test
    public void aChangeOfWhatTheAppCanTellMakesTheNextTryReal() throws IOException {
        HostedAdbReach.Facts unknown = healthy();
        unknown.wifi = -1;
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(unknown, 0, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        reader.failure = null;
        HostedAdbReach.fetch(healthy(), 5_000, false, memo, reader);
        assertEquals(2, reader.calls);
    }

    @Test
    public void aNewPairingMakesTheNextTryReal() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(f, 0, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        assertNotNull(HostedAdbReach.trouble(f, 1_000, memo));
        HostedAdbReach.Facts again = healthy();
        again.epoch = f.epoch + 1;
        assertNull("the user paired again", HostedAdbReach.trouble(again, 1_000, memo));
        reader.failure = null;
        HostedAdbReach.fetch(again, 1_000, false, memo, reader);
        assertEquals(2, reader.calls);
    }

    @Test
    public void theUsersOwnTapIgnoresTheMemoryButNotTheRuleOuts() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = noPort();
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(f, 0, false, memo, reader);
        } catch (IOException expected) {
            // the first one
        }
        // "Check again": a real try, although one failed a moment ago
        try {
            HostedAdbReach.fetch(f, 1_000, true, memo, reader);
            fail();
        } catch (IOException e) {
            assertEquals("its own failure, not the memory's", NO_PORT, e.getMessage());
        }
        assertEquals(2, reader.calls);
        // and it works now
        reader.failure = null;
        HostedAdbReach.fetch(f, 2_000, true, memo, reader);
        assertEquals(3, reader.calls);
        assertNull(HostedAdbReach.trouble(f, 2_001, memo));
        // the automatic ones after it read again (nothing is remembered against adb now)
        HostedAdbReach.fetch(f, 3_000, false, memo, reader);
        assertEquals(4, reader.calls);
    }

    @Test
    public void aFailureOfTheUsersOwnTapIsRememberedForTheAutomaticOnes() throws IOException {
        HostedAdbReach.Facts f = healthy();
        CountingReader reader = new CountingReader();
        reader.failure = new IOException("adbd closed the connection");
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(f, 0, true, memo, reader);
            fail();
        } catch (IOException expected) {
            // the user's own
        }
        try {
            HostedAdbReach.fetch(f, 500, false, memo, reader);
            fail();
        } catch (IOException e) {
            assertEquals("adbd closed the connection", reasonOf(e));
        }
        assertEquals(1, reader.calls);
    }

    @Test
    public void aCrashInTheReaderIsNotMistakenForAnUnreachableAdb() {
        CountingReader reader = new CountingReader();
        reader.crash = new IllegalStateException("bug");
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        try {
            HostedAdbReach.fetch(healthy(), 0, false, memo, reader);
            fail();
        } catch (IllegalStateException expected) {
            // goes through
        } catch (IOException e) {
            fail("not an IOException");
        }
        assertNull(HostedAdbReach.trouble(healthy(), 1, memo));
    }

    // -- the words

    @Test
    public void troubleIsARuleOutBeforeAMemory() throws IOException {
        HostedAdbReach.Memo memo = new HostedAdbReach.Memo();
        memo.failed(0, HostedAdbReach.key(healthy()), "port not found");
        assertEquals("port not found", HostedAdbReach.trouble(healthy(), 1, memo));
        HostedAdbReach.Facts off = healthy();
        off.wifi = 0;
        assertTrue(HostedAdbReach.trouble(off, 1, memo).contains("Wi-Fi"));
    }

    @Test
    public void aMessageBecomesAPhrase() {
        assertEquals("Wireless debugging's port was not found: is it on", HostedAdbReach.plain("Wireless debugging's port was not found: is it on?"));
        assertEquals("closed by the other end", HostedAdbReach.plain("  closed by\nthe   other end.\n"));
        assertEquals("adb did not answer", HostedAdbReach.plain(null));
        assertEquals("adb did not answer", HostedAdbReach.plain(" ?. "));
        StringBuilder longMsg = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            longMsg.append('x');
        }
        String p = HostedAdbReach.plain(longMsg.toString());
        assertTrue(p, p.length() <= 141 && p.endsWith("…"));
    }

    @Test
    public void theLimitsAreShort() {
        // the user waits behind the first search of a Start; the memory covers a Start, the screen and the service
        assertTrue(HostedAdbReach.SEARCH_MS <= 3_000);
        assertTrue(HostedAdbReach.MEMO_MS >= 90_000 && HostedAdbReach.MEMO_MS <= 300_000);
    }
}

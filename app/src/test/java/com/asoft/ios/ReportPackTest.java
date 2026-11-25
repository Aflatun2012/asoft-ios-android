package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/**
 * ReportPack on its own: the block (any prefix), the link's length as GitHub's sign-in page carries it, and the fit loop. Nothing
 * of the rooted mode or of Android is used here, so the class and this test can be copied to another branch together.
 */
public class ReportPackTest {
    private static final String PORT = "asoft-port-1:";
    private static final String LOG = "asoft-log-1:";

    /** Lines shaped like a report's: a few sections of "key=value" and names that repeat a lot. */
    private static List<String> sample(long seed, int n) {
        Random r = new Random(seed);
        List<String> l = new ArrayList<>();
        l.add("# a report, format 1");
        l.add("[section]");
        for (int i = 0; i < n; i++) {
            l.add("android.hardware.thing" + (i % 7) + ".IFoo/slot" + r.nextInt(50));
        }
        return l;
    }

    @Test
    public void theFileHoldsNothingOfThisApp() throws Exception {
        java.io.File f = new java.io.File("src/main/java/com/asoft/ios/ReportPack.java");
        if (!f.isFile()) {
            f = new java.io.File("app/src/main/java/com/asoft/ios/ReportPack.java");
        }
        String code = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        for (String line : code.split("\n")) {
            if (line.startsWith("import ")) {
                assertTrue("only the JDK is imported: " + line, line.startsWith("import java."));
            }
        }
        for (String name : new String[] {"Rooted", "StartChoice", "android.", "CrashText", "CrashReport", "PortFacts", "PortRequest",
                "PortProbe", "HostedDevice", "RootDetect"}) {
            assertFalse("ReportPack.java names " + name, code.contains(name));
        }
    }

    // ---- the block ----

    @Test
    public void theLinesComeBackTheSameUnderAnyPrefix() {
        List<String> lines = sample(1, 120);
        for (String prefix : new String[] {PORT, LOG, "x:"}) {
            String block = ReportPack.encode(prefix, lines);
            assertTrue(block.startsWith(prefix));
            assertEquals(lines, ReportPack.decode(prefix, block));
        }
    }

    @Test
    public void aWrappedBlockInsideAnIssueTextIsFound() {
        List<String> lines = sample(2, 200);
        String block = ReportPack.encode(PORT, lines);
        StringBuilder issue = new StringBuilder("Some words before\n\n<details>\n\n```\n");
        for (String l : ReportPack.wrap(block, ReportPack.WIDTH)) {
            assertTrue(l.length() <= ReportPack.WIDTH);
            issue.append(l).append('\n');
        }
        issue.append("```\n\nAnd words after the fence that must not be read as the block.\n</details>\n");
        assertEquals(lines, ReportPack.decode(PORT, issue.toString()));
    }

    @Test
    public void thePrefixNamedInTheFoldsTitleIsNotTheBlock() {
        List<String> lines = Arrays.asList("[phone]", "a=b");
        String issue = "<details><summary>All facts (asoft-port-1:)</summary>\n\n```\n" + ReportPack.encode(PORT, lines)
                + "\n```\n</details>";
        assertEquals(lines, ReportPack.decode(PORT, issue));
    }

    @Test
    public void unusualTextSurvives() {
        List<String> lines = Arrays.asList("", "[phone]", "name=Ünïcode — “quotes” 日本語", "tab\tin it", "x=", "");
        assertEquals(lines, ReportPack.decode(PORT, ReportPack.encode(PORT, lines)));
        assertEquals(Arrays.asList(""), ReportPack.decode(PORT, ReportPack.encode(PORT, Arrays.asList(""))));
    }

    @Test
    public void theLettersAreBase64urlAndSurviveBeingEncodedAgain() throws Exception {
        String block = ReportPack.encode(PORT, sample(3, 150));
        String letters = block.substring(PORT.length());
        assertTrue(letters.matches("[A-Za-z0-9_-]+"));
        assertFalse(letters.contains("="));
        assertEquals("encoded once more they are no longer", letters, URLEncoder.encode(letters, "UTF-8"));
        // only the colon of the prefix is changed
        assertEquals("asoft-port-1%3A" + letters, URLEncoder.encode(block, "UTF-8"));
    }

    @Test
    public void repeatedNamesPackSmall() {
        List<String> lines = sample(4, 300);
        int raw = String.join("\n", lines).length();
        int packed = ReportPack.encode(PORT, lines).length();
        assertTrue("packed " + packed + " of " + raw, packed * 3 < raw);
    }

    @Test
    public void refusedBlocks() {
        for (String bad : new String[] {null, "", "no block here", "asoft-port-1:", "asoft-port-1:!!!", "asoft-port-1:AAAA"}) {
            try {
                ReportPack.decode(PORT, bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), !expected.getMessage().isEmpty());
            }
        }
        // cut short, at a whole number of base64 groups and in the middle of one
        String block = ReportPack.encode(PORT, sample(5, 200));
        String letters = block.substring(PORT.length());
        for (int keep : new int[] {letters.length() / 8 * 4, letters.length() / 2 | 1}) {
            try {
                ReportPack.decode(PORT, PORT + letters.substring(0, keep));
                fail("a cut block was read");
            } catch (IllegalArgumentException expected) {
                String m = expected.getMessage();
                assertTrue(m, m.contains("cut short") || m.contains("unpack") || m.contains("base64url"));
            }
        }
    }

    @Test
    public void aBlockOfAnotherKindIsNotRead() {
        String block = ReportPack.encode(LOG, Arrays.asList("one", "two"));
        assertEquals(Arrays.asList("one", "two"), ReportPack.decode(LOG, "text\n" + block + "\n"));
        try {
            ReportPack.decode(PORT, block);
            fail("a log's block was read as a port request's");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("asoft-port-1:"));
        }
    }

    @Test
    public void wrapCutsAtTheWidth() {
        assertEquals(Arrays.asList("abc", "def", "g"), ReportPack.wrap("abcdefg", 3));
        assertEquals(new ArrayList<String>(), ReportPack.wrap("", 3));
        assertEquals(Arrays.asList("abc"), ReportPack.wrap("abc", 3));
    }

    // ---- the link's length ----

    @Test
    public void theLimitIsTheMeasuredOne() {
        assertEquals(6000, ReportPack.MAX_SIGN_IN);
    }

    @Test
    public void theLengthIsTheLinkEncodedOnceMore() throws Exception {
        for (String url : new String[] {"https://github.com/o/r/issues/new?title=a%20b&body=x%0Ay", "plain", "https://x/?q=é ü+1", ""}) {
            assertEquals(url, URLEncoder.encode(url, "UTF-8").replace("+", "%20").length(), ReportPack.signInLength(url));
        }
        // a percent sign becomes three characters, so a newline's %0A grows by two, a space's %20 by two
        assertEquals("a%0Ab".length() + 2, ReportPack.signInLength("a%0Ab"));
        assertEquals("a%20b".length() + 2, ReportPack.signInLength("a%20b"));
        // a plus is encoded and a space too, both as the link would carry them
        assertEquals("%2B".length(), ReportPack.signInLength("+"));
        assertEquals("%20".length(), ReportPack.signInLength(" "));
    }

    @Test
    public void aBlockDoesNotGrowWhenTheLinkIsEncodedOnceMore() {
        String block = ReportPack.encode(PORT, sample(6, 400));
        String letters = block.substring(PORT.length());
        String head = "https://github.com/o/r/issues/new?title=t&body=";
        // the letters count once each, in the link and in the sign-in page's copy of it
        assertEquals(ReportPack.signInLength(head) + letters.length(), ReportPack.signInLength(head + letters));
    }

    // ---- the fit loop ----

    private static final class Counter {
        int calls;
    }

    /** An attempt whose link is @len(level) characters and whose value is its level; each level adds one note. */
    private static ReportPack.Attempt<Integer> attempt(Counter c, int base, int step) {
        return (level, notes) -> {
            c.calls++;
            notes.add("cut at " + level);
            StringBuilder u = new StringBuilder();
            for (int i = 0; i < base - level * step; i++) {
                u.append('a');
            }
            return new ReportPack.Built<>(u.toString(), level);
        };
    }

    @Test
    public void theFirstLevelThatFitsIsKept() {
        Counter c = new Counter();
        ReportPack.Fitted<Integer> f = ReportPack.fit(5, 7500, attempt(c, 10000, 1500));
        assertEquals(Integer.valueOf(2), f.value);
        assertEquals(2, f.level);
        assertTrue(f.fits);
        assertEquals(7000, f.signInLength);
        assertEquals(7000, f.url.length());
        assertEquals(3, c.calls);
        assertEquals("only the kept level's notes", Arrays.asList("cut at 2"), f.notes);
    }

    @Test
    public void whatFitsWholeIsNotCut() {
        Counter c = new Counter();
        ReportPack.Fitted<Integer> f = ReportPack.fit(5, 7500, attempt(c, 3000, 100));
        assertEquals(0, f.level);
        assertTrue(f.fits);
        assertEquals(1, c.calls);
    }

    @Test
    public void exactlyTheLimitFitsOneMoreDoesNot() {
        assertTrue(ReportPack.fit(3, 7500, attempt(new Counter(), 7500, 1)).fits);
        ReportPack.Fitted<Integer> over = ReportPack.fit(3, 7500, attempt(new Counter(), 7501, 1));
        assertTrue("one more is cut by one", over.level == 1 && over.fits);
    }

    @Test
    public void whenNothingFitsTheLastLevelIsKeptAndSaidNotToFit() {
        Counter c = new Counter();
        ReportPack.Fitted<Integer> f = ReportPack.fit(3, 100, attempt(c, 10000, 10));
        assertEquals(3, f.level);
        assertFalse(f.fits);
        assertEquals(4, c.calls);
        assertEquals(10000 - 30, f.signInLength);
        assertEquals(Arrays.asList("cut at 3"), f.notes);
    }

    @Test
    public void aSingleLevelIsTriedOnce() {
        Counter c = new Counter();
        ReportPack.Fitted<Integer> f = ReportPack.fit(0, 10, attempt(c, 50, 0));
        assertEquals(0, f.level);
        assertFalse(f.fits);
        assertEquals(1, c.calls);
    }

    @Test
    public void theLinkIsMeasuredAsTheSignInPageCarriesIt() {
        // an attempt whose link is short but full of characters that grow when encoded again is cut further
        ReportPack.Fitted<Integer> f = ReportPack.fit(2, 300, (level, notes) -> {
            StringBuilder u = new StringBuilder();
            for (int i = 0; i < 200 - level * 80; i++) {
                u.append('\n');
            }
            return new ReportPack.Built<>(u.toString(), level);
        });
        // 200 newlines = 600 characters once more; 120 = 360; 40 = 120
        assertEquals(2, f.level);
        assertEquals(120, f.signInLength);
        assertTrue(f.fits);
    }
}

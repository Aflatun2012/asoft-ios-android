package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class RootedReplyTest {
    private static String repeat(char c, int n) {
        char[] a = new char[n];
        Arrays.fill(a, c);
        return new String(a);
    }

    @Test
    public void exitCodesAreFixed() {
        assertEquals(0, RootedReply.CODE_DONE);
        assertEquals(2, RootedReply.CODE_REFUSED);
        assertEquals(3, RootedReply.CODE_USAGE);
        assertEquals(4, RootedReply.CODE_FAILED);
    }

    @Test
    public void everyKindIsHeldApart() {
        RootedReply r = new RootedReply();
        assertEquals("Making folders", r.add("@@STEP Making folders"));
        assertNull(r.add("@@RESULT stage present"));
        assertNull(r.add("| first row"));
        assertNull(r.add("|"));
        assertNull(r.add("noise"));
        assertNull(r.add("@@OK status"));
        assertEquals(Arrays.asList("Making folders"), r.steps);
        assertEquals(Arrays.asList("stage present"), r.results);
        assertEquals(Arrays.asList("first row", ""), r.rows);
        assertEquals(Arrays.asList("noise"), r.otherLines);
        assertEquals("status", r.okText);
        assertNull(r.refusedText);
        assertNull(r.failedText);
    }

    @Test
    public void closingLinesAloneOrWithText() {
        RootedReply r = new RootedReply();
        r.add("@@OK");
        r.add("@@REFUSED   not allowed  ");
        r.add("@@FAILED boom");
        assertEquals("", r.okText);
        assertEquals("not allowed", r.refusedText);
        assertEquals("boom", r.failedText);
        r.add("@@FAILED again");
        assertEquals("again", r.failedText);
        r.add("@@OK done");
        assertEquals("done", r.okText);
    }

    @Test
    public void stepAloneIsEmptyText() {
        RootedReply r = new RootedReply();
        assertEquals("", r.add("@@STEP"));
        assertEquals(Arrays.asList(""), r.steps);
    }

    @Test
    public void lineEndsAreRemoved() {
        RootedReply r = new RootedReply();
        assertEquals("a b", r.add("@@STEP a b\r\n"));
        r.add("| row\r\r\n\n");
        r.add("@@OK\r\n");
        r.add("plain\r");
        r.add("\r\n");
        assertEquals(Arrays.asList("row"), r.rows);
        assertEquals("", r.okText);
        assertEquals(Arrays.asList("plain", ""), r.otherLines);
    }

    @Test
    public void lookAlikesAreOtherLines() {
        RootedReply r = new RootedReply();
        for (String s : new String[] {"@@OKAY", "@@STEPS x", "|x", "@@RESULTS a", "@@ok", " @@STEP x", "@@", "@@FAILEDX y"}) {
            assertNull(r.add(s));
        }
        assertEquals(8, r.otherLines.size());
        assertTrue(r.steps.isEmpty() && r.results.isEmpty() && r.rows.isEmpty());
        assertNull(r.okText);
        assertNull(r.failedText);
    }

    @Test
    public void dataRowKeepsItsSpaces() {
        RootedReply r = new RootedReply();
        r.add("|  two spaces ");
        assertEquals(Arrays.asList(" two spaces "), r.rows);
    }

    @Test
    public void nullLineIsIgnored() {
        RootedReply r = new RootedReply();
        assertNull(r.add(null));
        assertTrue(r.otherLines.isEmpty());
    }

    @Test
    public void textAfterTagIsCutAtFiveHundred() {
        RootedReply r = new RootedReply();
        assertEquals(repeat('x', 500), r.add("@@STEP " + repeat('x', 600)));
        r.add("@@RESULT " + repeat('y', 501));
        r.add("@@OK " + repeat('z', 500));
        assertEquals(500, r.results.get(0).length());
        assertEquals(500, r.okText.length());
    }

    @Test
    public void otherLinesAreCutAtFiveHundredAndAtTwoHundred() {
        RootedReply r = new RootedReply();
        r.add(repeat('q', 600));
        assertEquals(500, r.otherLines.get(0).length());
        for (int i = 0; i < 250; i++) {
            r.add("line " + i);
        }
        assertEquals(200, r.otherLines.size());
        assertEquals("line 198", r.otherLines.get(199));
    }

    @Test
    public void exactlyTwoHundredOtherLinesAreKept() {
        RootedReply r = new RootedReply();
        for (int i = 0; i < 201; i++) {
            r.add("o" + i);
        }
        assertEquals(200, r.otherLines.size());
        assertEquals("o199", r.otherLines.get(199));
    }

    @Test
    public void dataRowsStopAtFourThousand() {
        RootedReply r = new RootedReply();
        for (int i = 0; i < 4001; i++) {
            r.add("| r" + i);
        }
        assertEquals(4000, r.rows.size());
        assertEquals("r3999", r.rows.get(3999));
        r.add("|");
        assertEquals(4000, r.rows.size());
    }

    @Test
    public void workedNeedsZeroAndOk() {
        RootedReply r = new RootedReply();
        assertFalse(r.worked(0));
        r.add("@@OK x");
        assertTrue(r.worked(0));
        assertFalse(r.worked(null));
        assertFalse(r.worked(2));
        assertFalse(r.worked(4));
    }

    @Test
    public void troubleIsNullWhenItWorked() {
        RootedReply r = new RootedReply();
        r.add("@@OK");
        r.add("@@REFUSED late");
        assertNull(r.trouble(0));
    }

    @Test
    public void troubleBranches() {
        RootedReply r = new RootedReply();
        assertEquals("it was stopped before it had answered", r.trouble(null));
        assertEquals("exit 4", r.trouble(4));
        assertEquals("exit 0", r.trouble(0));
        r.add("first");
        r.add("last one");
        assertEquals("exit 3: last one", r.trouble(3));
        r.add("@@FAILED it broke");
        assertEquals("failed: it broke", r.trouble(4));
        assertEquals("failed: it broke", r.trouble(null));
        r.add("@@REFUSED no way");
        assertEquals("no way", r.trouble(0));
        assertEquals("no way", r.trouble(2));
        assertEquals("no way", r.trouble(null));
    }

    @Test
    public void aLongDataRowIsKeptWholeWithItsInnerSpaces() {
        RootedReply r = new RootedReply();
        String text = repeat('a', 300) + "  b  " + repeat('c', 300);
        r.add("| " + text);
        assertEquals(Arrays.asList(text), r.rows);
    }

    @Test
    public void aLaterRefusedReplacesAnEarlierOne() {
        RootedReply r = new RootedReply();
        r.add("@@REFUSED one");
        r.add("@@REFUSED two");
        assertEquals("two", r.refusedText);
        assertEquals("two", r.trouble(2));
    }

    @Test
    public void whiteSpaceAloneAfterATagIsEmpty() {
        RootedReply r = new RootedReply();
        assertEquals("", r.add("@@STEP \t "));
        r.add("@@RESULT    ");
        r.add("@@OK \t");
        assertEquals(Arrays.asList(""), r.steps);
        assertEquals(Arrays.asList(""), r.results);
        assertEquals("", r.okText);
    }

    @Test
    public void troubleWithBigAndNegativeExitCodes() {
        RootedReply r = new RootedReply();
        assertEquals("exit 137", r.trouble(137));
        assertEquals("exit -1", r.trouble(-1));
    }

    @Test
    public void troubleNamesTheLastOtherLineThatCame() {
        RootedReply r = new RootedReply();
        for (int i = 1; i <= 300; i++) {
            r.add("o" + i);
        }
        assertEquals(200, r.otherLines.size());
        assertEquals("exit 5: o300", r.trouble(5));
        r.add(repeat('z', 600));
        assertEquals("exit 5: " + repeat('z', 500), r.trouble(5));
    }

    @Test
    public void emptyRefusedAndFailedTextsHaveWords() {
        RootedReply r = new RootedReply();
        r.add("@@FAILED");
        assertEquals("it failed", r.trouble(4));
        r.add("@@FAILED  x ");
        assertEquals("failed: x", r.trouble(4));
        r.add("@@REFUSED");
        assertEquals("it was refused", r.trouble(2));
        r.add("@@REFUSED why");
        assertEquals("why", r.trouble(2));
    }

    @Test
    public void stepsAndResultsStopAtOneThousand() {
        RootedReply r = new RootedReply();
        for (int i = 0; i < 1001; i++) {
            assertEquals("s" + i, r.add("@@STEP s" + i));
            r.add("@@RESULT r" + i);
        }
        assertEquals(1000, r.steps.size());
        assertEquals(1000, r.results.size());
        assertEquals("s999", r.steps.get(999));
        assertEquals("r999", r.results.get(999));
    }

    @Test
    public void aCutNeverSplitsASurrogatePair() {
        String pair = new String(Character.toChars(0x1F600));
        // 499 letters, then a pair: the pair would be cut in half at 500.
        String text = repeat('a', 499) + pair + "tail";
        RootedReply r = new RootedReply();
        assertEquals(repeat('a', 499), r.add("@@STEP " + text));
        r.add(repeat('b', 499) + pair);
        assertEquals(repeat('b', 499), r.otherLines.get(0));
        // A pair that ends exactly at 500 is kept.
        assertEquals(repeat('a', 498) + pair, r.add("@@STEP " + repeat('a', 498) + pair + "x"));
    }

    @Test
    public void troubleWhenOkCameButExitIsNotZero() {
        RootedReply r = new RootedReply();
        r.add("@@OK done");
        assertEquals("exit 4", r.trouble(4));
        assertEquals("it was stopped before it had answered", r.trouble(null));
    }
}

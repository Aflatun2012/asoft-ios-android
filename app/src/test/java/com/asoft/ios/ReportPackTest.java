package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The block the facts travel in. */
public class ReportPackTest {
    @Test
    public void theLinesComeBackTheSame() {
        List<String> lines = PortFixtures.s25Facts().lines();
        String block = ReportPack.encode(PortRequest.BLOCK, lines);
        assertTrue(block.startsWith("asoft-port-1:"));
        assertEquals(lines, ReportPack.decode(PortRequest.BLOCK, block));
    }

    @Test
    public void aWrappedBlockInsideAnIssueTextIsFound() {
        List<String> lines = PortFixtures.s25Facts().lines();
        String block = ReportPack.encode(PortRequest.BLOCK, lines);
        StringBuilder issue = new StringBuilder("Some words before\n\n<details>\n\n```\n");
        for (String l : ReportPack.wrap(block, ReportPack.WIDTH)) {
            assertTrue(l.length() <= ReportPack.WIDTH);
            issue.append(l).append('\n');
        }
        issue.append("```\n\nAnd words after the fence that must not be read as the block.\n</details>\n");
        assertEquals(lines, ReportPack.decode(PortRequest.BLOCK, issue.toString()));
    }

    @Test
    public void thePrefixNamedInTheFoldsTitleIsNotTheBlock() {
        List<String> lines = Arrays.asList("[phone]", "a=b");
        String issue = "<details><summary>All facts (asoft-port-1:)</summary>\n\n```\n" + ReportPack.encode(PortRequest.BLOCK, lines) + "\n```\n</details>";
        assertEquals(lines, ReportPack.decode(PortRequest.BLOCK, issue));
    }

    @Test
    public void unusualTextSurvives() {
        List<String> lines = Arrays.asList("", "[phone]", "name=Ünïcode — “quotes” 日本語", "tab\tin it", "x=", "");
        assertEquals(lines, ReportPack.decode(PortRequest.BLOCK, ReportPack.encode(PortRequest.BLOCK, lines)));
        assertEquals(Arrays.asList(""), ReportPack.decode(PortRequest.BLOCK, ReportPack.encode(PortRequest.BLOCK, Arrays.asList(""))));
    }

    @Test
    public void theLettersAreBase64urlAndSurviveBeingEncodedAgain() throws Exception {
        String block = ReportPack.encode(PortRequest.BLOCK, PortFixtures.s25Facts().lines());
        String letters = block.substring(PortRequest.BLOCK.length());
        assertTrue(letters.matches("[A-Za-z0-9_-]+"));
        assertFalse(letters.contains("="));
        assertEquals("encoded once more it is no longer", letters, java.net.URLEncoder.encode(letters, "UTF-8"));
        assertEquals(PortRequest.BLOCK.length() + letters.length(), block.length());
        // only the colon of the prefix is changed
        assertEquals("asoft-port-1%3A" + letters, java.net.URLEncoder.encode(block, "UTF-8"));
    }

    @Test
    public void aBlockOfAnS25IsSmall() {
        String block = ReportPack.encode(PortRequest.BLOCK, PortFixtures.s25Facts().lines());
        assertTrue("the S25-shaped facts pack to " + block.length(), block.length() < 4000);
    }

    @Test
    public void refusedBlocks() {
        for (String bad : new String[] {null, "", "no block here", "asoft-port-1:", "asoft-port-1:!!!", "asoft-port-1:AAAA"}) {
            try {
                ReportPack.decode(PortRequest.BLOCK, bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), !expected.getMessage().isEmpty());
            }
        }
        // cut short
        String block = ReportPack.encode(PortRequest.BLOCK, PortFixtures.s25Facts().lines());
        try {
            ReportPack.decode(PortRequest.BLOCK, block.substring(0, block.length() / 2));
            fail("a cut block was read");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("cut short") || expected.getMessage().contains("unpack"));
        }
    }

    @Test
    public void anyKindOfReportCanNameItsBlock() {
        List<String> lines = Arrays.asList("one", "two");
        String block = ReportPack.encode("asoft-log-1:", lines);
        assertTrue(block.startsWith("asoft-log-1:"));
        assertEquals(lines, ReportPack.decode("asoft-log-1:", "text\n" + block + "\n"));
        try {
            ReportPack.decode(PortRequest.BLOCK, block);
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
}

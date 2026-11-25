package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class PortTomlTest {
    private static String error(String text) {
        try {
            PortToml.parse(text);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        fail("no error for: " + text);
        return null;
    }

    @Test
    public void tablesKeysAndComments() {
        PortToml.Doc d = PortToml.parse("# a file\n\n[port]\nname = \"Galaxy S25 Ultra\"   # the phone\nn = 37\nok = true\n"
                + "[match.x]\nlist = [\"a\", \"b\"]\nnums = [37,37]\nnone = []\n");
        assertEquals("Galaxy S25 Ultra", d.table("port").get("name"));
        assertEquals(37L, d.table("port").get("n"));
        assertEquals(Boolean.TRUE, d.table("port").get("ok"));
        assertEquals(Arrays.asList("a", "b"), d.table("match.x").get("list"));
        assertEquals(Arrays.asList(37L, 37L), d.table("match.x").get("nums"));
        assertEquals(Collections.emptyList(), d.table("match.x").get("none"));
        assertTrue(d.table("").isEmpty());
        assertNull(d.table("nothing"));
    }

    @Test
    public void aHashInsideAStringIsNotAComment() {
        PortToml.Doc d = PortToml.parse("[t]\na = \"x # y\"  # real comment\nb = \"q\\\"#\"\n");
        assertEquals("x # y", d.table("t").get("a"));
        assertEquals("q\"#", d.table("t").get("b"));
    }

    @Test
    public void escapesAndCrlf() {
        PortToml.Doc d = PortToml.parse("[t]\r\na = \"one\\ntwo\\t\\\\\"\r\n");
        assertEquals("one\ntwo\t\\", d.table("t").get("a"));
    }

    @Test
    public void keysBeforeTheFirstTableAreInTheRootTable() {
        assertEquals(1L, PortToml.parse("a = 1\n[t]\nb = 2\n").table("").get("a"));
    }

    @Test
    public void whatIsNotInTheSubsetIsRefusedWithItsLine() {
        assertTrue(error("[t]\nx = 1.5\n").startsWith("line 2:"));
        assertTrue(error("[t]\nx = 'single'\n").contains("not a string"));
        assertTrue(error("[t]\n[t]\n").contains("twice"));
        assertTrue(error("[t]\nx = 1\nx = 2\n").contains("twice"));
        assertTrue(error("[[t]]\n").contains("[name]"));
        assertTrue(error("[t\n").contains("[name]"));
        assertTrue(error("[t]\nx\n").contains("key = value"));
        assertTrue(error("[t]\nx =\n").contains("no value"));
        assertTrue(error("[t]\nx = \"open\n").contains("not closed"));
        assertTrue(error("[t]\nx = [1, \"a\"]\n").contains("not both"));
        assertTrue(error("[t]\nx = [1,]\n").contains("comma"));
        assertTrue(error("[t]\nx = [[1]]\n").contains("not a string"));
        assertTrue(error("[t]\nx = [true]\n").contains("strings or integers"));
        assertTrue(error("[t]\nx = \"a\\u0041\"\n").contains("escape"));
        assertTrue(error("[t]\nx = 1 2\n").contains("after the value"));
        assertTrue(error("[t]\nbad key = 1\n").contains("not letters"));
        assertTrue(error("[t u]\n").contains("table name"));
        assertTrue(error("[t]\nx = 12345678901\n").contains("not a string"));
    }

    @Test
    public void emptyAndNullTextHaveNoKeys() {
        assertTrue(PortToml.parse("").table("").isEmpty());
        assertTrue(PortToml.parse(null).table("").isEmpty());
    }
}

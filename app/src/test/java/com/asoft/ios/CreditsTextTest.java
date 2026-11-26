package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class CreditsTextTest {
    private static String file() throws IOException {
        // the tests run in app/: the repository's root is one up
        Path p = Paths.get("..", "CREDITS.md");
        if (!Files.isRegularFile(p)) {
            p = Paths.get("CREDITS.md");
        }
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static List<CreditsText.Block> of(List<CreditsText.Block> all, CreditsText.Kind kind) {
        List<CreditsText.Block> out = new ArrayList<>();
        for (CreditsText.Block b : all) {
            if (b.kind == kind) {
                out.add(b);
            }
        }
        return out;
    }

    @Test
    public void headingsParagraphsItemsAndRows() {
        String md = "# Credits\n\nFirst line\nsecond line.\n\n## Built on\n\n| Project | By |\n| --- | --- |\n"
                + "| [QEMU](https://github.com/qemu/qemu) | the QEMU project |\n| B \\| C | d |\n\n### Patches\n\n"
                + "- one item\n  that goes on\n- two\n\nEnd.\n";
        List<CreditsText.Block> b = CreditsText.parse(md);
        assertEquals(CreditsText.Kind.TITLE, b.get(0).kind);
        assertEquals("Credits", b.get(0).line.text);
        assertEquals(CreditsText.Kind.TEXT, b.get(1).kind);
        assertEquals("First line second line.", b.get(1).line.text);
        assertEquals(CreditsText.Kind.SECTION, b.get(2).kind);
        CreditsText.Block row = b.get(3);
        assertEquals(CreditsText.Kind.ROW, row.kind);
        assertEquals(Arrays.asList("Project", "By"), row.head);
        assertEquals("QEMU", row.cells.get(0).text);
        assertEquals("https://github.com/qemu/qemu", row.cells.get(0).links.get(0).url);
        assertEquals("B | C", b.get(4).cells.get(0).text);
        assertEquals(CreditsText.Kind.SUBSECTION, b.get(5).kind);
        assertEquals(CreditsText.Kind.ITEM, b.get(6).kind);
        assertEquals("one item that goes on", b.get(6).line.text);
        assertEquals("two", b.get(7).line.text);
        assertEquals("End.", b.get(8).line.text);
        assertEquals(9, b.size());
    }

    @Test
    public void linksKeepTheirPlaceAndRepositoryFilesPointAtGitHub() {
        CreditsText.Line l = CreditsText.inline("See **the** [list](DEVICES.md) and `x` [licences](README.md#licenses).");
        assertEquals("See the list and x licences.", l.text);
        assertEquals(2, l.links.size());
        assertEquals("list", l.text.substring(l.links.get(0).start, l.links.get(0).end));
        assertEquals(CreditsText.REPO + "DEVICES.md", l.links.get(0).url);
        assertEquals(CreditsText.REPO + "README.md#licenses", l.links.get(1).url);
        assertEquals("mailto:a@b", CreditsText.url("mailto:a@b"));
    }

    @Test
    public void theRepositoryFileReadsWhole() throws IOException {
        List<CreditsText.Block> b = CreditsText.parse(file());
        assertEquals("Credits", b.get(0).line.text);
        List<CreditsText.Block> sections = of(b, CreditsText.Kind.SECTION);
        List<String> names = new ArrayList<>();
        for (CreditsText.Block s : sections) {
            names.add(s.line.text);
        }
        assertTrue(names.toString(), names.containsAll(Arrays.asList("Built on", "Learned from", "People")));
        List<CreditsText.Block> rows = of(b, CreditsText.Kind.ROW);
        assertTrue(rows.size() > 30);
        for (CreditsText.Block r : rows) {
            assertEquals(r.cells.get(0).text, r.head.size(), r.cells.size());
            for (CreditsText.Line c : r.cells) {
                assertFalse(c.text, c.text.contains("](") || c.text.contains("**"));
                for (CreditsText.Link l : c.links) {
                    assertTrue(l.url, l.url.startsWith("https://"));
                }
            }
        }
        // no mark of the file is left in what the page shows
        for (CreditsText.Block x : b) {
            if (x.line != null) {
                assertFalse(x.line.text, x.line.text.contains("](") || x.line.text.startsWith("#") || x.line.text.contains("**"));
            }
        }
    }

    @Test
    public void theRelease018NamesItsEngineAndItsReporters() throws IOException {
        String all = file();
        List<CreditsText.Block> b = CreditsText.parse(all);
        CreditsText.Block oneios = null;
        int rows018 = 0;
        for (CreditsText.Block r : of(b, CreditsText.Kind.ROW)) {
            if (r.cells.get(0).text.equals("OneiOS")) {
                oneios = r;
            }
            if (r.cells.size() == 3 && r.cells.get(1).text.equals("0.1.8")) {
                rows018++;
            }
        }
        assertNotNull("OneiOS is in the table of what the app is built on", oneios);
        assertEquals("https://github.com/akshaynexus/OneiOS", oneios.cells.get(0).links.get(0).url);
        assertTrue(rows018 >= 10);
        assertTrue(all.contains("[OneOS](https://github.com/akshaynexus/OneOS)"));
    }
}

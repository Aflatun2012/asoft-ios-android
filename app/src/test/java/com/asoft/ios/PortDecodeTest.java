package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;

/**
 * tools/port-request/decode.py against what the app writes: the request's text goes in, the facts and a draft port file come
 * out, and the draft is a port file the schema accepts; --check passes the app's own file at its own path and fails a file
 * that was renamed or changed; --summary keeps what the phone said inside code. Needs a Python 3 on the machine (skipped
 * without).
 */
public class PortDecodeTest {
    private static File script() {
        return PortPython.script("decode.py");
    }

    private static String[] run(String python, String... args) throws Exception {
        return PortPython.run(python, script(), args);
    }

    private static File issue(String body) throws IOException {
        File f = File.createTempFile("port-issue", ".txt");
        f.deleteOnExit();
        Files.write(f.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    @Test
    public void theDecoderReadsTheIssueAndDraftsAPortTheSchemaAccepts() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        assertTrue(script().getPath(), script().isFile());
        // the decoder reads the pull request's file: the title, one line, and the block
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        assertTrue(!d.fileNeeded);
        String[] r = run(py, issue(PortRequest.fileText(d.title, d.body)).getPath());
        assertEquals(r[2], "0", r[0]);
        String out = r[1];
        assertTrue(out.startsWith("----- facts -----\n"));
        for (String line : PortFixtures.s25Facts().lines()) {
            assertTrue("the facts line is printed: " + line, out.contains(line + "\n"));
        }
        String head = "----- draft ports/";
        int from = out.indexOf(head);
        assertTrue(out, from > 0);
        String path = out.substring(from + head.length(), out.indexOf(" -----\n", from));
        assertEquals("device/samsung/pa3q/port.toml", path);
        String toml = out.substring(out.indexOf('\n', from) + 1, out.indexOf("----- end -----"));
        PortFile.Result parsed = PortFiles.parse(path, toml);
        assertEquals(parsed.problems.toString(), 0, parsed.problems.size());
        assertEquals("SM-S938", parsed.port.modelPrefixes.get(0));
        assertEquals("pa3q", parsed.port.device);
        assertEquals("SM8750", parsed.port.soc);
        assertEquals(1440, parsed.port.width);
        assertEquals(3120, parsed.port.height);
        assertEquals(120, parsed.port.hz);
        assertEquals("experimental", parsed.port.tier);
        for (String row : PortFile.STATUS_ROWS) {
            assertEquals(row, "untested", parsed.port.status.get(row));
        }
        assertTrue("what it cannot know is marked", toml.contains("your-github-name") && toml.contains("000000000000"));
        // what the new sections suggest is there, and only as comments
        for (String hint : new String[] {"# [thermal]", "# zone_cpu = [\"cpu-\", \"cpuss-\"]", "# als_name = \"als_rear\"",
                "# ic_name     = \"sec_touchscreen\"", "# device_name = \"sec_vibrator_inputff\"", "# [back]", "# [wifi]"}) {
            assertTrue(hint + "\n" + toml, toml.contains(hint));
        }
        assertFalse("no data table comes from a hint", toml.contains("\n[thermal]") || toml.contains("\n[back]"));
    }

    @Test
    public void aCutRequestDecodesToo() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortRequest.Draft d = PortRequest.build(PortFixtures.large(21), PortRequest.Kind.UPDATE, "SDK 36");
        assertTrue(!d.shortened.isEmpty());
        // the issue's cut block, when it kept one, decodes to what was kept
        if (!d.shortened.contains(PortRequest.BLOCK_ONLY_IN_FILE)) {
            String[] r = run(py, "--facts", issue(d.body).getPath());
            assertEquals(r[2], "0", r[0]);
            for (String line : d.facts.lines()) {
                assertTrue(line, r[1].contains(line + "\n"));
            }
            assertTrue("--facts prints no draft", !r[1].contains("----- draft"));
        }
        // and the file decodes to every fact
        String[] f = run(py, "--facts", issue(d.fileText).getPath());
        assertEquals(f[2], "0", f[0]);
        for (String line : PortFixtures.large(21).lines()) {
            assertTrue(line, f[1].contains(line + "\n"));
        }
    }

    @Test
    public void aTextWithoutABlockIsRefused() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        String[] r = run(py, issue("just words, no block").getPath());
        assertEquals("1", r[0]);
        assertTrue(r[2], r[2].contains("no asoft-port-1: block"));
        String[] bad = run(py, issue("asoft-port-1:AAAA\n").getPath());
        assertEquals(bad[1] + bad[2], "2", bad[0]);
    }

    // ---- --check ----

    @Test
    public void theCheckPassesTheAppsOwnFileAtItsOwnPath() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortRequest.Draft fresh = PortRequest.build(PortPython.s25New(), PortRequest.Kind.NEW_PORT, null);
        PortRequest.Draft update = PortRequest.build(PortPython.asked(PortFixtures.s25Facts(), "kind=update",
                "port=device/samsung/pa3q/port.toml", "reason=the return fails on SDK 38"), PortRequest.Kind.UPDATE,
                "the return fails on SDK 38");
        for (PortRequest.Draft d : new PortRequest.Draft[] {fresh, update}) {
            assertFalse(d.fileNeeded);
            String text = PortPython.prFile(d);
            assertEquals("the link's file is the title over the body", PortRequest.fileText(d.title, d.body), text);
            String[] r = run(py, "--check", issue(text).getPath(), "--path", d.prPath);
            assertEquals(r[1] + r[2], "0", r[0]);
            assertFalse(r[1], r[1].contains("FAIL") || r[1].contains("note:"));
            assertTrue(r[1], r[1].contains("ok: the id in the name is the block's hash"));
            assertTrue(r[1], r[1].contains("ok: the text around the block is what the app writes"));
        }
        assertTrue(update.prPath, update.prPath.matches("ports/requests/samsung/pa3q/sm-s938b-update-[0-9a-f]{8}\\.md"));
    }

    @Test
    public void theCheckFailsAFileThatWasRenamedOrChanged() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortRequest.Draft d = PortRequest.build(PortPython.s25New(), PortRequest.Kind.NEW_PORT, null);
        String text = PortRequest.fileText(d.title, d.body);
        String file = issue(text).getPath();
        String id = d.prPath.substring(d.prPath.length() - 11, d.prPath.length() - 3);
        // another id, another maker, another device, another model, an update's name on a new request, a path that is no request
        String[][] paths = {
                {d.prPath.replace(id, id.equals("00000000") ? "11111111" : "00000000"), "FAIL: the id in the name"},
                {d.prPath.replace("/samsung/", "/google/"), "FAIL: the path is not this phone's"},
                {d.prPath.replace("/pa3q/", "/e3q/"), "FAIL: the path is not this phone's"},
                {d.prPath.replace("sm-s938b-", "sm-s928b-"), "FAIL: the path is not this phone's"},
                {d.prPath.replace("sm-s938b-", "sm-s938b-update-"), "FAIL: the name says update"},
                {"ports/device/samsung/pa3q/port.toml", "FAIL: the path is not"},
                {"ports/requests/samsung/pa3q/../../../x-" + id + ".md", "FAIL: the path is not"},
        };
        for (String[] p : paths) {
            String[] r = run(py, "--check", file, "--path", p[0]);
            assertEquals(p[0] + "\n" + r[1] + r[2], "3", r[0]);
            assertTrue(p[0] + "\n" + r[1], r[1].contains(p[1]));
        }
        // the block changed: one letter of it, the whole of it for another phone's, or cut short
        String block = text.substring(text.indexOf(PortRequest.BLOCK), text.indexOf("\n```", text.indexOf(PortRequest.BLOCK)));
        PortFacts other = PortPython.s25New().with(PortFacts.WIFI, PortFixtures.lines("interface=wlan1"));
        String otherBlock = ReportPack.encode(PortRequest.BLOCK, other.lines());
        String[] changed = {
                text.replace(block, otherBlock),
                text.replace(block, block.substring(0, block.length() - 40)),
                text.replace(block, "").replace("```\n\n```", "nothing here"),
                text + "\n" + otherBlock + "\n",
        };
        for (String c : changed) {
            String[] r = run(py, "--check", issue(c).getPath(), "--path", d.prPath);
            assertEquals(r[1] + r[2], "3", r[0]);
            assertTrue(r[1], r[1].contains("FAIL: "));
        }
        // too large, and not text
        StringBuilder big = new StringBuilder(text);
        while (big.length() <= 64 * 1024) {
            big.append("more words that make the file larger than a request is\n");
        }
        String[] r = run(py, "--check", issue(big.toString()).getPath(), "--path", d.prPath);
        assertEquals(r[1] + r[2], "3", r[0]);
        assertTrue(r[1], r[1].contains("FAIL: the file is"));
        File binary = File.createTempFile("port-issue", ".bin");
        binary.deleteOnExit();
        Files.write(binary.toPath(), new byte[] {(byte) 0xff, (byte) 0xfe, 0, 1, 2});
        r = run(py, "--check", binary.getPath(), "--path", d.prPath);
        assertEquals(r[1] + r[2], "3", r[0]);
    }

    @Test
    public void aShortenedRequestsIdIsANoteAndNotAFailure() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortRequest.Draft d = PortRequest.build(PortPython.asked(PortFixtures.large(21), "kind=new"), PortRequest.Kind.NEW_PORT, null);
        assertTrue(d.fileNeeded);
        // the pull request's file is the shortened one under the note; the id in its name is the whole block's
        String[] r = run(py, "--check", issue(PortPython.prFile(d)).getPath(), "--path", d.prPath);
        assertEquals(r[1] + r[2], "0", r[0]);
        assertTrue(r[1], r[1].contains("note: a shortened request"));
        assertFalse(r[1], r[1].contains("FAIL"));
        // the file saved to Downloads is the whole request: it passes as any other
        String[] whole = run(py, "--check", issue(d.fileText).getPath(), "--path", d.prPath);
        assertEquals(whole[1] + whole[2], "0", whole[0]);
        assertTrue(whole[1], whole[1].contains("ok: the id in the name is the block's hash"));
    }

    // ---- --summary ----

    @Test
    public void theSummaryHasTheRowsTheFloorsAndWhatAPortIsWrittenFrom() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortFacts facts = PortPython.asked(PortFixtures.s25Facts(), "kind=update", "reason=the return fails on SDK 38");
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.UPDATE, "the return fails on SDK 38");
        String[] r = run(py, "--summary", issue(PortRequest.fileText(d.title, d.body)).getPath());
        assertEquals(r[2], "0", r[0]);
        String out = r[1];
        assertTrue(out, out.startsWith("## Rooted mode port update: `SM-S938B`\n"));
        // the rows the app showed, with the same values
        for (String[] row : PortRequest.summaryRows(facts, PortRequest.Kind.UPDATE, "the return fails on SDK 38")) {
            String value = row[0].equals("Why") ? "update of a port: `the return fails on SDK 38`" : "`" + row[1] + "`";
            assertTrue(row[0] + "\n" + out, out.contains("| " + row[0] + " | " + value + " |"));
        }
        // the floors, with the app's verdict and results
        assertTrue(out, out.contains("**Floors no port can change: " + PortRequest.floorsVerdict(PortRequest.floors(facts)) + ".**"));
        for (PortRequest.Floor f : PortRequest.floors(facts)) {
            if (f.hard) {
                assertTrue(f.what + "\n" + out, out.contains("| " + f.what + " | " + f.result + " | "));
            }
        }
        for (String part : new String[] {"### What a port file is written from", "**Thermal zones:**", "`thermal.zone_cpu` by `cpu-`",
                "| `sec_touchscreen` | `ABS_MT_POSITION_X` | touch panel |", "| `sec_vibrator_inputff` | `FF_PERIODIC` | vibrator |",
                "**Backlights:**", "**HAL interfaces**", "**Init services**", "**Files**", "**QRTR:**", "**Wi-Fi interface:** `wlan0`",
                "<details><summary>All facts (" + facts.lines().size() + " lines)</summary>"}) {
            assertTrue(part + "\n" + out, out.contains(part));
        }
        for (String line : facts.lines()) {
            assertTrue(line, out.contains("\n" + line + "\n"));
        }
    }

    @Test
    public void theSummaryKeepsWhatThePhoneSaidInsideCode() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortFacts f = PortFixtures.s25Facts();
        java.util.List<String> phone = new java.util.ArrayList<>();
        for (String l : f.section(PortFacts.PHONE)) {
            phone.add(l.startsWith("ro.product.model=") ? "ro.product.model=<script>alert(1)</script> | [x](http://evil.example) @someone" : l);
        }
        f = f.with(PortFacts.PHONE, phone);
        java.util.List<String> thermal = new java.util.ArrayList<>(f.section(PortFacts.THERMAL));
        thermal.add("ev`il``zone</details><img src=x> n=2 trips=95");
        thermal.add("```");
        f = f.with(PortFacts.THERMAL, thermal);
        java.util.List<String> input = new java.util.ArrayList<>(f.section(PortFacts.INPUT));
        input.add("device=\"a|b`c <b>bold</b>\" KEY_POWER");
        f = f.with(PortFacts.INPUT, input);
        String text = "# x\n\nwords\n\n```\n" + ReportPack.encode(PortRequest.BLOCK, f.lines()) + "\n```\n";
        String[] r = run(py, "--summary", issue(text).getPath());
        assertEquals(r[2], "0", r[0]);
        String out = r[1];
        int details = out.indexOf("<details>");
        assertTrue(out, details > 0);
        // above the facts: every < of the phone's is inside a code span (an odd count of backticks before it on its line),
        // no backtick of the phone's is left, and a pipe of the phone's in a table is escaped
        for (String line : out.substring(0, details).split("\n")) {
            for (int at = line.indexOf('<'); at >= 0; at = line.indexOf('<', at + 1)) {
                int ticks = 0;
                for (int i = 0; i < at; i++) {
                    ticks += line.charAt(i) == '`' ? 1 : 0;
                }
                assertTrue("a < outside code: " + line, ticks % 2 == 1);
            }
            assertFalse(line, line.contains("ev`il") || line.contains("b`c"));
            if (line.startsWith("|") && line.contains("alert(1)")) {
                assertTrue(line, line.contains("</script> \\| [x]"));
            }
        }
        assertTrue(out, out.contains("ev'il''zone"));
        assertTrue(out, out.contains("`a\\|b'c <b>bold</b>`"));
        // the facts' block is fenced with more backticks than any line of the phone's has
        String facts = out.substring(details);
        assertTrue(facts, facts.contains("\n````text\n") && facts.contains("\n````\n"));
        assertTrue(facts, facts.contains("\n```\n"));
        assertTrue("the fold is closed once, after the fence", facts.trim().endsWith("</details>"));
        // and the draft takes none of it as data
        String[] draft = run(py, issue(text).getPath());
        assertEquals(draft[2], "0", draft[0]);
        String toml = draft[1].substring(draft[1].indexOf("----- draft"));
        assertTrue(toml, toml.contains("model_prefix = [\"unknown\"]"));
        PortFile.Result parsed = PortFiles.parse("device/samsung/pa3q/port.toml",
                toml.substring(toml.indexOf('\n') + 1, toml.indexOf("----- end -----")));
        assertEquals(parsed.problems.toString(), 0, parsed.problems.size());
    }
}

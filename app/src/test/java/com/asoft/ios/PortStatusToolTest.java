package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import org.junit.Test;

/**
 * tools/port-request/status.py against what the app writes: the report's text goes in, a [status] block comes out that the
 * schema accepts and that says what the person answered. Needs a Python 3 on the machine (skipped without).
 */
public class PortStatusToolTest {
    private static String[] run(String py, String text) throws Exception {
        File f = File.createTempFile("port-report", ".txt");
        f.deleteOnExit();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return PortPython.run(py, PortPython.script("status.py"), f.getPath());
    }

    private static PortStatusReport.In in() {
        PortStatusReport.In in = new PortStatusReport.In();
        in.model = "SM-S938B";
        in.device = "pa3q";
        in.soc = "SM8750";
        in.android = "17 (SDK 37)";
        in.app = "0.1.8 (118)";
        return in;
    }

    @Test
    public void theBlockSaysWhatThePersonAnsweredAndTheSchemaAcceptsIt() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        PortStatusReport.In in = in();
        in.answers.put("boot", "ok");
        in.answers.put("touch", "ok");
        in.answers.put("gpu3d", "partial");
        in.answers.put("camera", "no");
        in.answers.put("return", "ok");
        in.note = "sound crackles";
        String report = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        String[] r = run(py, report);
        assertEquals(r[2], "0", r[0]);
        assertTrue(r[1], r[1].startsWith("[status]\nboot   = \"ok\"\n"));
        // the block replaces [status] of the S25's file, and the file still reads
        String s25 = PortFiles.text("device/samsung/pa3q/port.toml");
        int from = s25.indexOf("[status]"), to = s25.indexOf("[notes]");
        PortFile.Result parsed = PortFiles.parse("device/samsung/pa3q/port.toml", s25.substring(0, from) + r[1] + "\n" + s25.substring(to));
        assertEquals(parsed.problems.toString(), 0, parsed.problems.size());
        for (Map.Entry<String, String> e : in.answers.entrySet()) {
            assertEquals(e.getKey(), e.getValue(), parsed.port.status.get(e.getKey()));
        }
    }

    @Test
    public void aTextWithNoLineOrABadLineOrTwoDifferentOnesIsRefused() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        assertEquals("1", run(py, "nothing here\n")[0]);
        String good = PortStatusReport.machineLine(PortStatusReport.allUntested());
        assertEquals("2", run(py, good.replace("boot=untested", "boot=fine"))[0]);
        assertEquals("2", run(py, good.replace(" return=untested", ""))[0]);
        assertEquals("2", run(py, good + " camera=ok")[0]);
        Map<String, String> other = PortStatusReport.allUntested();
        other.put("boot", "ok");
        assertEquals("2", run(py, good + "\n\n> " + PortStatusReport.machineLine(other) + "\n")[0]);
        // the same line twice (a reply that quotes it) is one report
        String[] twice = run(py, "report\n" + good + "\n\nreply\n> " + good + "\n");
        assertEquals(twice[2], "0", twice[0]);
        // the line may be wrapped in a code mark or a bullet by whoever copied it
        assertEquals("0", run(py, "`" + good + "`\n")[0]);
        assertEquals("0", run(py, "- " + good + "\r\n")[0]);
    }

    @Test
    public void theToolFileIsThere() throws IOException {
        assertTrue(PortPython.script("status.py").getPath(), PortPython.script("status.py").isFile());
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

/**
 * tools/port-request/decode.py against what the app writes: the issue's text goes in, the facts and a draft port file come out,
 * and the draft is a port file the schema accepts. Needs a Python 3 on the machine (skipped without).
 */
public class PortDecodeTest {
    private static String python() {
        for (String name : new String[] {"python3", "python"}) {
            try {
                Process p = new ProcessBuilder(name, "-c", "import sys; sys.exit(0 if sys.version_info[0] == 3 else 1)")
                        .redirectErrorStream(true).start();
                p.getOutputStream().close();
                if (p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return name;
                }
            } catch (IOException | InterruptedException e) {
                // try the next name
            }
        }
        return null;
    }

    private static File script() {
        return new File(PortFiles.dir().getParentFile(), "tools/port-request/decode.py");
    }

    /** {exit code, standard output, standard error}. */
    private static String[] run(String python, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(python, "-I", script().getPath()));
        cmd.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("PYTHONUTF8", "1");
        Process p = pb.start();
        p.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1 = pump(p.getInputStream(), out);
        Thread t2 = pump(p.getErrorStream(), err);
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError("decode.py did not finish");
        }
        t1.join(5000);
        t2.join(5000);
        return new String[] {String.valueOf(p.exitValue()), new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n"),
                new String(err.toByteArray(), StandardCharsets.UTF_8)};
    }

    private static Thread pump(InputStream in, ByteArrayOutputStream into) {
        Thread t = new Thread(() -> {
            try {
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) != -1) {
                    into.write(b, 0, n);
                }
            } catch (IOException e) {
                // what was read stays
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static File issue(String body) throws IOException {
        File f = File.createTempFile("port-issue", ".txt");
        f.deleteOnExit();
        Files.write(f.toPath(), body.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    @Test
    public void theDecoderReadsTheIssueAndDraftsAPortTheSchemaAccepts() throws Exception {
        String py = python();
        assumeTrue("no Python 3 on this machine", py != null);
        assertTrue(script().getPath(), script().isFile());
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        String[] r = run(py, issue(d.body).getPath());
        assertEquals(r[2], "0", r[0]);
        String out = r[1];
        assertTrue(out.startsWith("----- facts -----\n"));
        for (String line : d.facts.lines()) {
            assertTrue("the facts line is printed: " + line, out.contains(line + "\n"));
        }
        String head = "----- draft ports/";
        int from = out.indexOf(head);
        assertTrue(out, from > 0);
        String path = out.substring(from + head.length(), out.indexOf(" -----\n", from));
        assertEquals("device/samsung/pa3q/port.toml", path);
        String toml = out.substring(out.indexOf('\n', from) + 1, out.indexOf("----- end -----"));
        PortFile.Result parsed = PortFile.parse(path, toml, PortSchema.parse(PortFiles.schema()));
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
    }

    @Test
    public void aCutRequestDecodesToo() throws Exception {
        String py = python();
        assumeTrue("no Python 3 on this machine", py != null);
        PortRequest.Draft d = PortRequest.build(PortFixtures.large(21), PortRequest.Kind.UPDATE, "SDK 36");
        assertTrue(!d.shortened.isEmpty());
        String[] r = run(py, "--facts", issue(d.body).getPath());
        assertEquals(r[2], "0", r[0]);
        for (String line : d.facts.lines()) {
            assertTrue(line, r[1].contains(line + "\n"));
        }
        assertTrue("--facts prints no draft", !r[1].contains("----- draft"));
    }

    @Test
    public void aTextWithoutABlockIsRefused() throws Exception {
        String py = python();
        assumeTrue("no Python 3 on this machine", py != null);
        String[] r = run(py, issue("just words, no block").getPath());
        assertEquals("1", r[0]);
        assertTrue(r[2], r[2].contains("no asoft-port-1: block"));
        String[] bad = run(py, issue("asoft-port-1:AAAA\n").getPath());
        assertEquals(bad[1] + bad[2], "2", bad[0]);
    }
}

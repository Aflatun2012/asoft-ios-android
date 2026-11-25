package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * Runs the scripts' own suite (src/test/sh/rooted/tests/run.sh, POSIX sh) once against the scripts that are in the app's
 * assets and the layer text beside the suite. The suite runs every test on a fake phone, needs no root and no real time.
 * Under Git's sh on Windows it runs only the tests that need no symbolic links and no mode bits (and says how many it
 * left out); in WSL or on Linux it runs all of them. Fails when the suite's exit code is not 0 or its summary reports a
 * failure; prints the summary either way.
 */
public class RootedShSuiteTest {
    private static File dir(String... candidates) {
        for (String p : candidates) {
            File f = new File(p);
            if (f.exists()) {
                return f.getAbsoluteFile();
            }
        }
        throw new IllegalStateException(candidates[0] + " not found from " + new File(".").getAbsolutePath());
    }

    /** The path as a POSIX shell takes it ("C:\x" is "/c/x" in Git's). */
    private static String sh(File f) {
        String s = f.getAbsolutePath().replace('\\', '/');
        if (s.matches("^[A-Za-z]:/.*")) {
            s = "/" + Character.toLowerCase(s.charAt(0)) + s.substring(2);
        }
        return s;
    }

    private static boolean shellThere() {
        try {
            Process p = new ProcessBuilder("sh", "-c", "echo ok").redirectErrorStream(true).start();
            String out = new String(RootedRoot.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
            return p.waitFor() == 0 && out.equals("ok");
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    @Test(timeout = 11 * 60 * 1000L)
    public void theScriptsOwnSuitePasses() throws Exception {
        assumeTrue("no sh on this machine", shellThere());
        File assets = dir("src/main/assets/rooted", "app/src/main/assets/rooted");
        File suite = dir("src/test/sh/rooted", "app/src/test/sh/rooted");
        File run = new File(suite, "tests/run.sh");
        File layer = new File(suite, "layer.inc");
        assertTrue(run.getPath(), run.isFile());
        assertTrue(layer.getPath(), layer.isFile());
        ProcessBuilder pb = new ProcessBuilder("sh", sh(run), "sh");
        pb.environment().put("ASOFT_SCRIPTS", sh(assets));
        pb.environment().put("ASOFT_LAYER", sh(layer));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        // read on, so that a full pipe never stops the suite
        final byte[][] out = new byte[1][];
        Thread reader = new Thread(() -> {
            try {
                out[0] = RootedRoot.readAll(p.getInputStream());
            } catch (IOException e) {
                out[0] = e.toString().getBytes(StandardCharsets.UTF_8);
            }
        });
        reader.start();
        boolean finished = p.waitFor(10, TimeUnit.MINUTES);
        if (!finished) {
            p.destroyForcibly();
            reader.join(5000);
            throw new AssertionError("the suite did not finish in 10 minutes");
        }
        reader.join(10_000);
        String text = new String(out[0] == null ? new byte[0] : out[0], StandardCharsets.UTF_8);
        String summary = null;
        for (String line : text.split("\r?\n")) {
            if (line.startsWith("passed ") || line.contains("left out")) {
                System.out.println("rooted sh suite: " + line);
            }
            if (line.startsWith("passed ")) {
                summary = line;
            }
        }
        assertNotNull("the suite printed no summary line:\n" + text, summary);
        Matcher m = Pattern.compile("^passed (\\d+) failed (\\d+) skipped (\\d+)").matcher(summary);
        assertTrue("unreadable summary: " + summary, m.find());
        int failed = Integer.parseInt(m.group(2));
        if (failed != 0 || p.exitValue() != 0) {
            throw new AssertionError("the scripts' own suite failed (exit " + p.exitValue() + "): " + summary + "\n" + text);
        }
        assertEquals(0, failed);
        assertTrue("the suite ran nothing: " + summary, Integer.parseInt(m.group(1)) > 0);
    }
}

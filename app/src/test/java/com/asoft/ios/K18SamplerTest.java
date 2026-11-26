package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.junit.Test;

/** K18Sampler's typed lines: short enough for the guest tty's 1 KB input queue, and they rebuild the script exactly. */
public class K18SamplerTest {
    /** GuestConsole.run's wrapper around a command, with the longest tag it makes. */
    private static String typed(String cmd) {
        String tag = "G999999999" + Integer.MAX_VALUE + "G";
        return "echo @@" + tag + "\"S\"@@; " + cmd + "; echo @@" + tag + "\"E\"@@\r";
    }

    @Test
    public void linesFitTheTtyAndRebuildTheScript() {
        List<String> l = K18Sampler.startCommands();
        assertTrue(l.size() >= 2);
        StringBuilder b64 = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            String cmd = l.get(i);
            assertTrue(cmd + ": " + typed(cmd).length(), typed(cmd).getBytes(StandardCharsets.UTF_8).length < 512);
            assertFalse(cmd.contains("\n") || cmd.contains("\r") || cmd.contains("'"));
            if (i < l.size() - 1) {
                assertTrue(cmd.startsWith("echo ") && cmd.endsWith(" > /private/var/tmp/k18s." + i));
                b64.append(cmd, 5, cmd.indexOf(' ', 5));
            }
        }
        assertEquals(K18Sampler.SCRIPT, new String(Base64.getDecoder().decode(b64.toString()), StandardCharsets.UTF_8));
        String start = l.get(l.size() - 1);
        assertTrue(start.contains("cat k18s.[0-9] | base64 -d > k18s.sh"));
        assertTrue(start.contains("nohup bash k18s.sh > /dev/null 2>&1 < /dev/null &"));
    }

    @Test
    public void scriptIsPlainAsciiAndLoops() {
        for (char ch : K18Sampler.SCRIPT.toCharArray()) {
            assertTrue("char " + (int) ch, ch == '\n' || ch >= 0x20 && ch < 0x7f);
        }
        assertTrue(K18Sampler.SCRIPT.startsWith("F=" + K18Sampler.OUT + ";"));
        assertTrue(K18Sampler.SCRIPT.contains("sleep 10\ndone\n"));
        // the tools the guest has (no grep, sed or awk there)
        assertFalse(K18Sampler.SCRIPT.contains("grep") || K18Sampler.SCRIPT.contains("awk") || K18Sampler.SCRIPT.contains("sed "));
    }
}

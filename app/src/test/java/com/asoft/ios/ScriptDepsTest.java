package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * A job that stages single asoft-ios scripts stages what they source too. The case behind it: 0.1.8's root26-do.sh
 * sources hfs-settle.sh, the screen job and the .ipa job staged root26-do.sh alone, and iOS 26 did not start after a
 * fresh setup ("/work/scripts/hfs-settle.sh: No such file or directory", S25, 2026-11-29).
 */
public class ScriptDepsTest {
    @Test
    public void readsTheFormsTheScriptsUse() {
        // root26-do.sh, mk-root26.sh, m2-finish.sh, mk-rootw.sh; steps/watchos/patches.sh has no quotes
        assertEquals(Collections.singletonList("hfs-settle.sh"),
                ScriptDeps.sourced("set -eu\nIMG=$1\nS=$(cd \"$(dirname \"$0\")\" && pwd)\n. \"$S/hfs-settle.sh\"\nNBD=x\n"));
        assertEquals(Collections.singletonList("rootw-patch.sh"), ScriptDeps.sourced("#!/bin/bash\n. $S/rootw-patch.sh\n"));
        assertEquals(Arrays.asList("a.sh", "b-c.sh"),
                ScriptDeps.sourced("\t. \"${S}/a.sh\"   # the helpers\r\nsource $S/b-c.sh\n. \"$S/a.sh\"\n"));
    }

    @Test
    public void leavesOtherLinesAlone() {
        // the prelude's step loader, a path in a comment or a string, a script that is run and not sourced
        assertTrue(ScriptDeps.sourced("\t. \"$A/steps/$1.sh\"\n").isEmpty());
        assertTrue(ScriptDeps.sourced("# . \"$S/hfs-settle.sh\"\n").isEmpty());
        assertTrue(ScriptDeps.sourced("echo '. $S/x.sh'\nbash \"$S/root26-do.sh\" \"$D\" 'true'\n").isEmpty());
        assertTrue(ScriptDeps.sourced(". \"$S/../other/x.sh\"\n. \"$S/$NAME\"\n").isEmpty());
    }

    @Test
    public void putsAScriptWithAllItSources() throws IOException {
        Map<String, String> folder = new HashMap<>();
        folder.put("root26-do.sh", ". \"$S/hfs-settle.sh\"\nmount\n");
        folder.put("hfs-settle.sh", ". \"$S/deep.sh\"\nsettle() { :; }\n");
        folder.put("deep.sh", ". \"$S/hfs-settle.sh\"\n");      // sources back: it ends
        folder.put("unused.sh", "x\n");
        Map<String, Object> files = new LinkedHashMap<>();
        files.put("run.sh", "r");
        ScriptDeps.put(files, "scripts", "root26-do.sh", folder::get);
        assertEquals(Arrays.asList("run.sh", "scripts/root26-do.sh", "scripts/hfs-settle.sh", "scripts/deep.sh"),
                new java.util.ArrayList<>(files.keySet()));
        assertEquals(folder.get("hfs-settle.sh"), files.get("scripts/hfs-settle.sh"));
    }

    @Test
    public void aSourcedScriptTheBuildLacksIsAnError() {
        Map<String, Object> files = new LinkedHashMap<>();
        try {
            ScriptDeps.put(files, "scripts", "root26-do.sh", n -> {
                if (n.equals("root26-do.sh")) {
                    return ". \"$S/hfs-settle.sh\"\n";
                }
                throw new IOException("this build has no setup/scripts/ios26/" + n + " (pull-setup.sh)");
            });
            fail("staged without hfs-settle.sh");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("hfs-settle.sh"));
        }
    }

    /** The folder of asoft-ios's iOS 26 scripts in this checkout (pull-setup.sh makes it; it is not in git). */
    private static File scripts() {
        for (String p : new String[] {"src/main/assets/setup/scripts/ios26", "app/src/main/assets/setup/scripts/ios26"}) {
            File d = new File(p);
            if (new File(d, "root26-do.sh").isFile()) {
                return d;
            }
        }
        return null;
    }

    /** With the build's own scripts: what the two jobs stage for root26-do.sh has no loose end. */
    @Test
    public void theBuildsRoot26DoComesWithWhatItSources() throws IOException {
        File d = scripts();
        assumeTrue("no assets/setup/scripts/ios26 in this checkout (pull-setup.sh)", d != null);
        Map<String, Object> files = new LinkedHashMap<>();
        ScriptDeps.put(files, "scripts", "root26-do.sh",
                n -> new String(Files.readAllBytes(new File(d, n).toPath()), StandardCharsets.UTF_8));
        for (Map.Entry<String, Object> e : files.entrySet()) {
            List<String> s = ScriptDeps.sourced((String) e.getValue());
            for (String n : s) {
                assertTrue(e.getKey() + " sources " + n, files.containsKey("scripts/" + n));
            }
        }
        // 0.1.8's scripts: root26-do.sh sources hfs-settle.sh (a build on older scripts has none, and that is fine)
        String main = (String) files.get("scripts/root26-do.sh");
        if (main.contains("hfs-settle.sh")) {
            assertTrue(files.containsKey("scripts/hfs-settle.sh"));
        }
    }
}

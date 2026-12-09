package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

/** ports/bundle.json is made from the ports folder by tools/ports-bundle.py; these fail when a port changed and the file did not. */
public class PortBundleFileTest {
    private static final String COMMAND = "python tools/ports-bundle.py";

    @Test
    public void theBundleHoldsExactlyTheFilesOfThePortsFolder() throws IOException {
        PortBundle.Parsed p = PortBundle.parse(PortFiles.text("bundle.json"));
        assertNotNull("ports/bundle.json is not a bundle (" + p.problems + "): run " + COMMAND, p.files);
        Map<String, String> folder = PortFiles.all();
        Map<String, String> inBundle = new TreeMap<>(p.files);
        StringBuilder diff = new StringBuilder();
        for (String path : folder.keySet()) {
            if (!inBundle.containsKey(path)) {
                diff.append("\n  missing from the bundle: ").append(path);
            } else if (!inBundle.get(path).equals(folder.get(path))) {
                diff.append("\n  changed since the bundle was made: ").append(path);
            }
        }
        for (String path : inBundle.keySet()) {
            if (!folder.containsKey(path)) {
                diff.append("\n  in the bundle, not in ports/: ").append(path);
            }
        }
        assertEquals("ports/bundle.json differs from the files of ports/; run " + COMMAND + " and commit the result:" + diff, "", diff.toString());
    }

    @Test
    public void theBundleIsExactlyWhatTheToolWrites() throws Exception {
        String py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        File tool = new File(PortFiles.dir().getParentFile(), "tools/ports-bundle.py");
        String[] r = PortPython.run(py, tool, "--stdout");
        assertEquals(r[2], "0", r[0]);
        String file = new String(Files.readAllBytes(new File(PortFiles.dir(), "bundle.json").toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals("ports/bundle.json is not what " + COMMAND + " writes: run it and commit the result", r[1], file);
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Map;
import org.junit.After;
import org.junit.Test;

/** The ports on GitHub in one file: how ports/bundle.json is read, what a bad one gives, when it is asked for, what the button says. */
public class PortBundleTest {
    @After
    public void forget() {
        PortCatalog.useFetched(null, 0);
    }

    private static String bundle(String files) {
        return "{\"format\": 1, \"files\": " + files + "}";
    }

    private static String entry(String path, String text) {
        return MiniJson.quote(path) + ": " + MiniJson.quote(text);
    }

    @Test
    public void aBundleGivesItsFilesSortedAndWithLfLineEnds() {
        PortBundle.Parsed p = PortBundle.parse(bundle("{" + entry("soc/qcom/_family.toml", "a\r\nb\n") + ", "
                + entry("device/samsung/pa3q/port.toml", "x") + "}"));
        assertNotNull(p.files);
        assertEquals(0, p.problems.size());
        assertFalse(p.updateTheApp);
        assertEquals("[device/samsung/pa3q/port.toml, soc/qcom/_family.toml]", p.files.keySet().toString());
        assertEquals("a\nb\n", p.files.get("soc/qcom/_family.toml"));
    }

    @Test
    public void theShippedFileReadsAndHoldsEveryFileOfThePortsFolder() throws IOException {
        PortBundle.Parsed p = PortBundle.parse(PortFiles.text("bundle.json"));
        assertNotNull(p.files);
        assertEquals(p.problems.toString(), 0, p.problems.size());
        assertEquals(PortFiles.all(), p.files);
    }

    @Test
    public void whatIsNotABundleOfThisFormatGivesNone() {
        for (String bad : new String[] {null, "", "not json", "[]", "{}", "{\"format\": 2}", "{\"files\": {}}", "{\"format\": 0, \"files\": {}}",
                "{\"format\": \"1\", \"files\": {}}", "{\"format\": 1}", "{\"format\": 1, \"files\": []}", "{\"format\": 1, \"files\": {}} x",
                "{\"format\": 1.5, \"files\": {}}"}) {
            PortBundle.Parsed p = PortBundle.parse(bad);
            assertNull(String.valueOf(bad), p.files);
            assertFalse(String.valueOf(bad), p.problems.isEmpty());
        }
        assertEquals(0, PortBundle.parse(bundle("{}")).files.size());
    }

    @Test
    public void aNewerFormatSaysToUpdateTheApp() {
        PortBundle.Parsed p = PortBundle.parse("{\"format\": 2, \"files\": {\"device/samsung/pa3q/port.toml\": \"x\"}}");
        assertNull(p.files);
        assertTrue(p.updateTheApp);
        assertEquals(PortBundle.UPDATE_THE_APP, p.problems.get(0));
        assertTrue(PortBundle.UPDATE_THE_APP, PortBundle.UPDATE_THE_APP.contains("update the app"));
    }

    @Test
    public void anAnswerOverTheSizeCapGivesNone() {
        StringBuilder big = new StringBuilder("{\"format\": 1, \"files\": {\"device/a/b/port.toml\": \"");
        while (big.length() <= PortBundle.MAX_BYTES) {
            big.append("0123456789");
        }
        PortBundle.Parsed p = PortBundle.parse(big.append("\"}}").toString());
        assertNull(p.files);
        assertTrue(p.problems.get(0), p.problems.get(0).contains("more than"));
    }

    @Test
    public void onlyDeviceAndLayerFilesAreTakenAndTheOthersAreNamed() {
        String longText = new String(new char[PortBundle.MAX_FILE_CHARS + 1]).replace('\0', 'x');
        PortBundle.Parsed p = PortBundle.parse(bundle("{" + entry("schema/port-1.toml", "x") + ", " + entry("requests/samsung/pa3q/x.md", "x") + ", "
                + entry("flags.json", "x") + ", " + entry("README.md", "x") + ", " + entry("device/../etc/port.toml", "x") + ", "
                + entry("device/samsung/pa3q/other.toml", "x") + ", " + entry("vendor/x/y/z.toml", "x") + ", " + entry("/device/a/b/port.toml", "x")
                + ", " + entry("device/a/b/port.toml", longText) + ", \"soc/qcom/_family.toml\": 5, " + entry("device/ok/ok/port.toml", "fine") + "}"));
        assertEquals("[device/ok/ok/port.toml]", p.files.keySet().toString());
        assertEquals(p.problems.toString(), 10, p.problems.size());
    }

    @Test
    public void aBundleWithTooManyFilesKeepsTheFirstOnes() {
        StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < PortBundle.MAX_FILES + 5; i++) {
            b.append(i == 0 ? "" : ", ").append(entry(String.format("device/m%03d/d%03d/port.toml", i, i), "x"));
        }
        PortBundle.Parsed p = PortBundle.parse(bundle(b.append("}").toString()));
        assertEquals(PortBundle.MAX_FILES, p.files.size());
        assertEquals(1, p.problems.size());
    }

    @Test
    public void theBundleIsAskedForOnceADay() {
        long day = PortBundle.EVERY_MS;
        assertTrue(PortBundle.due(1000, 0));
        assertFalse(PortBundle.due(day - 1, 1));
        assertFalse(PortBundle.due(day, 1));
        assertTrue(PortBundle.due(day + 1, 1));
        assertTrue("a clock set back", PortBundle.due(5, 1000));
    }

    @Test
    public void theUrlIsOnePlainFileOfTheMainBranch() {
        assertEquals("https://raw.githubusercontent.com/" + CrashReport.REPO + "/main/ports/bundle.json", PortBundle.URL);
        assertFalse(PortBundle.URL.contains("?"));
    }

    // ---- what the "Check for a port" button says

    private static final RootedDevice.Phone S25 = new RootedDevice.Phone("SM-S938B", "pa3q", "SM8750");
    private static final RootedDevice.Phone OTHER = new RootedDevice.Phone("25010PN30G", "xuanyuan", "SM8750");

    @Test
    public void theButtonSaysWhatItFound() throws IOException {
        PortBundle.Parsed good = PortBundle.parse(PortFiles.text("bundle.json"));
        PortCatalog c = PortCatalog.current();
        assertEquals("Could not read the ports on GitHub. Check the connection and try again.", PortBundle.checkWords(false, null, c, S25));
        assertEquals(PortBundle.UPDATE_THE_APP, PortBundle.checkWords(true, PortBundle.parse("{\"format\": 3, \"files\": {}}"), c, S25));
        assertTrue(PortBundle.checkWords(true, PortBundle.parse("nope"), c, S25).contains("Nothing was changed"));
        assertEquals("Found a port for this phone: Galaxy S25 Ultra, works.", PortBundle.checkWords(true, good, c, S25));
        assertEquals("There is no port for this phone on GitHub yet.", PortBundle.checkWords(true, good, c, OTHER));
        assertEquals("Check for a port", PortBundle.CHECK_BUTTON);
    }

    @Test
    public void aPortRefusedForANewFormatIsSaidToThePersonWhoseItIs() throws IOException {
        String future = PortFiles.text("device/samsung/pa3q/port.toml").replace("format     = 1", "format     = 2")
                .replace("pa3q", "xuanyuan").replace("SM-S938", "25010PN30");
        PortCatalog c = PortCatalog.merged(PortFiles.schema(), PortFiles.all(), java.util.Collections.singletonMap(
                "device/xiaomi/xuanyuan/port.toml", future), 5);
        assertNull(c.find(OTHER));
        assertEquals(PortCatalog.UPDATE_THE_APP, c.refusalFor(OTHER));
        assertEquals(PortCatalog.UPDATE_THE_APP, c.refusalFor(new RootedDevice.Phone("25010PN30G", "xuanyuan", "SM8750")));
        assertNull("another phone is not told", c.refusalFor(S25));
        PortCatalog.useFetched(java.util.Collections.singletonMap("device/xiaomi/xuanyuan/port.toml", future), 5);
        assertEquals(PortCatalog.UPDATE_THE_APP, RootedDevice.whyNot(OTHER));
        Map<String, String> none = null;
        PortCatalog.useFetched(none, 0);
        assertTrue(RootedDevice.whyNot(OTHER).startsWith("Not supported on this phone yet"));
    }
}

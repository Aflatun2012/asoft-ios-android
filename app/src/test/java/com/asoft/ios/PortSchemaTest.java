package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The format of a port file (ports/schema/port-1.toml) and the validator that holds every port file to it. */
public class PortSchemaTest {
    private static final String S25_PATH = "device/samsung/pa3q/port.toml";

    private static PortFile.Result read(String path, String text) throws IOException {
        return PortFiles.parse(path, text);
    }

    private static List<String> problems(String text) throws IOException {
        PortFile.Result r = read(S25_PATH, text);
        assertNull("a file with problems has no port", r.port);
        assertTrue("expected a problem", !r.problems.isEmpty());
        return r.problems;
    }

    private static void assertProblem(String text, String part) throws IOException {
        List<String> p = problems(text);
        for (String line : p) {
            if (line.contains(part)) {
                return;
            }
        }
        fail("no problem with \"" + part + "\" in " + p);
    }

    @Test
    public void everyPortFileInTheRepositoryIsValid() throws IOException {
        Map<String, String> all = PortFiles.devices();
        assertTrue("the S25 and the S24 are there", all.keySet().containsAll(java.util.Arrays.asList(S25_PATH,
                "device/samsung/e3q/port.toml")));
        for (Map.Entry<String, String> f : all.entrySet()) {
            PortFile.Result r = read(f.getKey(), f.getValue());
            assertEquals(f.getKey() + " " + r.problems, 0, r.problems.size());
            assertNotNull(f.getKey(), r.port);
        }
    }

    @Test
    public void theSchemaNamesEveryRowTheCodeKnows() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        assertEquals(java.util.Arrays.asList("layer", "port", "match", "panel", "status", "notes", "thermal", "battery", "brightness",
                "sensors", "touch", "haptics", "gpu", "clocks", "watchdog", "back", "bluetooth", "wifi", "modem"),
                new java.util.ArrayList<>(schema.tables.keySet()));
        for (String row : PortFile.STATUS_ROWS) {
            assertTrue(row, schema.fields.get("status").get(row).required);
            assertTrue(row, !schema.fields.get("notes").get(row).required);
        }
        assertEquals(PortFile.STATUS_ROWS.length, schema.fields.get("status").size());
        assertEquals(PortFile.STATUS_ROWS.length, schema.fields.get("notes").size());
        assertTrue(schema.tables.get("port"));
        assertTrue(!schema.tables.get("notes"));
    }

    @Test
    public void whatTheS25PortSays() throws IOException {
        PortFile p = read(S25_PATH, PortFiles.text(S25_PATH)).port;
        assertEquals("Galaxy S25 Ultra", p.name);
        assertEquals("works", p.tier);
        assertEquals("SM8750", p.soc);
        assertEquals("pa3q", p.device);
        assertEquals(java.util.Arrays.asList("SM-S938"), p.modelPrefixes);
        assertEquals(37, p.sdkLow);
        assertEquals(37, p.sdkHigh);
        assertNull(p.needsUpdate);
        assertEquals("no", p.status.get("camera"));
        assertEquals("partial", p.status.get("audio"));
        assertEquals("ok", p.status.get("return"));
        assertEquals(PortFile.STATUS_ROWS.length, p.status.size());
        assertEquals(1440, p.width);
        assertEquals(120, p.hz);
        assertEquals(3, p.scale);
        assertEquals("crackles", p.notes.get("audio"));
    }

    @Test
    public void whatTheS24PortSays() throws IOException {
        PortFile p = read("device/samsung/e3q/port.toml", PortFiles.text("device/samsung/e3q/port.toml")).port;
        assertEquals("Galaxy S24 Ultra", p.name);
        assertEquals("partial", p.tier);
        assertEquals("SM8650", p.soc);
        assertEquals(0, p.sdkHigh);
        assertTrue("nothing recorded: any Android version is as tested as another", p.sdkTested(35) && p.sdkTested(99));
        for (String row : PortFile.STATUS_ROWS) {
            assertEquals(row, "untested", p.status.get(row));
        }
    }

    // ---- the checks one by one ----

    @Test
    public void aMissingKeyOrTable() throws IOException {
        assertProblem(PortFiles.s25With("name       = \"Galaxy S25 Ultra\"\n", ""), "[port] name is missing");
        assertProblem(PortFiles.s25With("[panel]\nwidth  = 1440\nheight = 3120\nhz     = 120\nscale  = 3\n", ""), "[panel] is missing");
        assertProblem(PortFiles.s25With("camera = \"no\"\n", ""), "[status] camera is missing");
        assertProblem(PortFiles.s25With("tested_sdk = [37, 37]\n", ""), "[port] tested_sdk is missing");
    }

    @Test
    public void aKeyOrTableTheFormatDoesNotKnow() throws IOException {
        assertProblem(PortFiles.s25With("[match]", "[engine]\nthreads = 4\n\n[match]"), "[engine] is not a table");
        assertProblem(PortFiles.s25With("scale  = 3\n", "scale  = 3\nrefresh = 60\n"), "[panel] refresh is not a key");
        assertProblem(PortFiles.s25With("[port]\n", "foo = 1\n\n[port]\n"), "keys before the first table");
        assertProblem(PortFiles.s25With("camera = \"no\"\n", "camera = \"no\"\nbluetooth = \"ok\"\n"), "[status] bluetooth is not a key");
    }

    @Test
    public void wrongWordsAndTypes() throws IOException {
        assertProblem(PortFiles.s25With("tier       = \"works\"", "tier       = \"great\""), "\"great\" is not one of works");
        assertProblem(PortFiles.s25With("camera = \"no\"", "camera = \"maybe\""), "[status] camera: \"maybe\" is not one of ok");
        assertProblem(PortFiles.s25With("width  = 1440", "width  = \"1440\""), "[panel] width is a whole number");
        assertProblem(PortFiles.s25With("device       = \"pa3q\"", "device       = 5"), "[match] device is a string");
        assertProblem(PortFiles.s25With("model_prefix = [\"SM-S938\"]", "model_prefix = \"SM-S938\""), "[match] model_prefix is a list");
        assertProblem(PortFiles.s25With("format     = 1", "format     = 2"), "[port] format: 2 is not one of 1");
        assertProblem(PortFiles.s25With("scale  = 3", "scale  = 0"), "at least 1 is needed");
        assertProblem(PortFiles.s25With("hz     = 120", "hz     = 1200"), "at most 240 is allowed");
    }

    @Test
    public void shapesOfNamesAndIds() throws IOException {
        assertProblem(PortFiles.s25With("runtime    = \"bfdc036caa18\"", "runtime    = \"v0.1.82\""), "does not have the shape");
        assertProblem(PortFiles.s25With("maintainer = \"alpersamur3\"", "maintainer = \"-bad\""), "[port] maintainer");
        assertProblem(PortFiles.s25With("soc          = \"SM8750\"", "soc          = \"SM 8750\""), "[match] soc");
        assertProblem(PortFiles.s25With("model_prefix = [\"SM-S938\"]", "model_prefix = [\"SM-S938\", \"x y\"]"), "[match] model_prefix");
        assertProblem(PortFiles.s25With("model_prefix = [\"SM-S938\"]", "model_prefix = []"), "at least 1 are needed");
        assertProblem(PortFiles.s25With("name       = \"Galaxy S25 Ultra\"", "name       = \"S\""), "shorter than 3");
    }

    @Test
    public void theTestedSdkIsNothingOrLowestAndHighest() throws IOException {
        assertProblem(PortFiles.s25With("[37, 37]", "[37]"), "tested_sdk is [] or [lowest, highest]");
        assertProblem(PortFiles.s25With("[37, 37]", "[38, 37]"), "the lowest after the highest");
        assertProblem(PortFiles.s25With("[37, 37]", "[10, 37]"), "[port] tested_sdk has 10, at least 29");
        assertProblem(PortFiles.s25With("[37, 37]", "[36, 37, 38]"), "at most 2 are allowed");
        PortFile.Result none = read(S25_PATH, PortFiles.s25With("[37, 37]", "[]"));
        assertEquals(none.problems.toString(), 0, none.problems.size());
        PortFile.Result range = read(S25_PATH, PortFiles.s25With("[37, 37]", "[36, 37]"));
        assertEquals("SDK 36 to 37", range.port.testedRange());
        assertTrue(range.port.sdkTested(36) && range.port.sdkTested(37) && !range.port.sdkTested(35) && !range.port.sdkTested(38));
    }

    @Test
    public void needsUpdateIsAReasonOfSomeWords() throws IOException {
        PortFile.Result held = read(S25_PATH, PortFiles.s25With("tested_sdk = [37, 37]\n",
                "tested_sdk = [37, 37]\nneeds_update = \"the display helper stopped drawing after the update\"\n"));
        assertEquals(held.problems.toString(), 0, held.problems.size());
        assertEquals("the display helper stopped drawing after the update", held.port.needsUpdate);
        assertProblem(PortFiles.s25With("tested_sdk = [37, 37]\n", "tested_sdk = [37, 37]\nneeds_update = \"x\"\n"),
                "[port] needs_update is shorter than 5");
    }

    @Test
    public void theFolderIsTheDeviceAndThePathIsTheOneLayout() throws IOException {
        String text = PortFiles.text(S25_PATH);
        assertTrue(read("device/samsung/e3q/port.toml", text).problems.toString().contains("the folder is e3q but [match] device is pa3q"));
        assertTrue(read("pa3q/port.toml", text).problems.toString().contains("not device/<maker>/<device>/port.toml"));
        assertTrue(read("device/samsung/pa3q/other.toml", text).problems.toString().contains("not device/<maker>/<device>/port.toml"));
    }

    @Test
    public void aNoteIsForARowThatIsNotOk() throws IOException {
        assertProblem(PortFiles.s25With("[notes]\n", "[notes]\ntouch = \"smooth\"\n"), "[notes] touch is for a row that is not ok");
    }

    @Test
    public void aFileThatDoesNotParseSaysWhere() throws IOException {
        PortFile.Result r = read(S25_PATH, PortFiles.text(S25_PATH).replace("tier       = \"works\"", "tier       = works"));
        assertNull(r.port);
        assertTrue(r.problems.get(0).startsWith("line "));
    }

    @Test
    public void aBrokenSchemaIsNamedNotSwallowed() {
        for (String bad : new String[] {"", "[tables]\nport = 1\n", "[tables]\nport = true\n[nope.x]\ntype = \"string\"\n",
                "[tables]\nport = true\n[port.x]\ntype = \"float\"\n", "[tables]\nport = true\n[port.x]\ntype = \"string\"\nzap = 1\n",
                "stray = 1\n[tables]\nport = true\n", "[tables]\nport = true\n[port]\n"}) {
            try {
                PortSchema.parse(bad);
                fail("accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), !expected.getMessage().isEmpty());
            }
        }
    }
}

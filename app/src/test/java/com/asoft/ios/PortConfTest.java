package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * The resolved port of a phone (port.conf): the S25 must come out as today's values, key for key (section 3.5 of the
 * rooted-device plan), the layers must win in their order, and the format must refuse what its rules refuse. The keys of
 * the format are in ports/schema/port-1.toml; the S25's expected file is the test resource s25-port.conf.
 */
public class PortConfTest {
    private static final String S25 = "device/samsung/pa3q/port.toml";
    private static final String S24 = "device/samsung/e3q/port.toml";

    private static PortFile port(String path) throws IOException {
        PortFile.Result r = PortFiles.parse(path, PortFiles.text(path));
        assertEquals(path + " " + r.problems, 0, r.problems.size());
        assertNotNull(path, r.port);
        return r.port;
    }

    private static List<String> problems(String text) throws IOException {
        PortFile.Result r = PortFiles.parse(S25, text);
        assertNull("a file with problems has no port", r.port);
        assertFalse("expected a problem", r.problems.isEmpty());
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

    // ---- the criterion: the S25 resolves to what the code had built in ----

    @Test
    public void theS25ResolvesToTodaysValuesKeyForKey() throws IOException {
        Map<String, String> want = PortConf.parse(PortFiles.goldenS25());
        assertNotNull("the expected file follows the rules of a port.conf", want);
        Map<String, String> got = port(S25).conf.values;
        for (Map.Entry<String, String> e : want.entrySet()) {
            assertEquals("key " + e.getKey(), e.getValue(), got.get(e.getKey()));
        }
        assertEquals(new ArrayList<>(want.keySet()), new ArrayList<>(got.keySet()));
        assertEquals(PortFiles.goldenS25(), port(S25).conf.text());
    }

    @Test
    public void theS24ResolvesToTheSharedNamesAndTheDefaultsWhereItsFileIsSilent() throws IOException {
        Map<String, String> want = PortConf.parse(PortFiles.goldenS25());
        want.put("port.id", "samsung/e3q");
        want.put("port.device", "e3q");
        want.put("port.soc", "SM8650");
        // the keys the S25's own file gives: the S24 has the format's defaults (the engine's own numbers)
        want.put("thermal.skin", "390,420,440,460,500");
        want.put("thermal.skin_on_power", "0");
        want.put("thermal.soc", "950,1050");
        want.put("thermal.soc_hyst", "50");
        want.put("thermal.step_util", "100,100,100,100");
        want.put("thermal.heat", "");
        Map<String, String> got = port(S24).conf.values;
        for (Map.Entry<String, String> e : want.entrySet()) {
            assertEquals("key " + e.getKey(), e.getValue(), got.get(e.getKey()));
        }
        assertEquals(want.keySet(), got.keySet());
    }

    @Test
    public void everyKeyOfTheFormatIsThereOnceInTheOrderOfTheSchema() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        List<String> expect = new ArrayList<>(Arrays.asList("port.format", "port.id", "port.device", "port.soc", "panel.width",
                "panel.height", "panel.hz", "panel.scale"));
        for (String table : schema.dataTables()) {
            for (String key : schema.fields.get(table).keySet()) {
                expect.add(table + "." + key);
            }
        }
        assertEquals(expect, new ArrayList<>(port(S25).conf.values.keySet()));
        assertEquals(expect, new ArrayList<>(port(S24).conf.values.keySet()));
    }

    @Test
    public void theTextIsWhatTheScriptsAndTheEngineAccept() throws IOException {
        String text = port(S25).conf.text();
        assertTrue(text.endsWith("\n"));
        assertEquals(0, PortConf.checkText(text).size());
        assertTrue(text.getBytes("UTF-8").length < PortConf.MAX_BYTES / 2);
        assertEquals(port(S25).conf.values, PortConf.parse(text));
        assertEquals("a port with no data of its own gets the defaults", "thermal.heat=\n",
                lineOf(PortConf.parse(port(S24).conf.text()), "thermal.heat"));
    }

    private static String lineOf(Map<String, String> m, String key) {
        return key + "=" + m.get(key) + "\n";
    }

    // ---- the rules of the text ----

    private static void refused(String text, String part) {
        List<String> bad = PortConf.checkText(text);
        for (String b : bad) {
            if (b.contains(part)) {
                return;
            }
        }
        fail("expected a problem with \"" + part + "\" for " + text.replace("\n", "|") + " but got " + bad);
    }

    @Test
    public void theTextRulesRefuseWhatARawReaderCouldNotTake() {
        refused("", "empty");
        refused("a.b=1", "line feed");
        refused("a.b=1\n\nc.d=2\n", "line 2");
        refused("a.b = 1\n", "line 1");
        refused("a.b=one two\n", "line 1");
        refused("a.b=$(x)\n", "line 1");
        refused("a.b=\"x\"\n", "line 1");
        refused("a.b=x;y\n", "line 1");
        refused("a.b=x`y\n", "line 1");
        refused("a.b=x=y\n", "line 1");
        refused("A.b=1\n", "line 1");
        refused("ab=1\n", "line 1");
        refused("a.b.c=1\n", "line 1");
        refused("#a.b=1\n", "line 1");
        refused("a.b=1\r\n", "line 1");
        refused("a.b=/x/../y\n", "line 1 has .. or //");
        refused("a.b=/x//y\n", ".. or //");
        refused("a.b=1\nc.d=2\na.b=3\n", "line 3: a.b is there twice (line 1)");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= PortConf.MAX_LINES; i++) {
            many.append("a.k").append(i % 10).append("=").append(i).append('\n');
        }
        refused(many.toString(), "lines, at most");
        StringBuilder long1 = new StringBuilder("a.b=");
        for (int i = 0; i < PortConf.MAX_VALUE + 1; i++) {
            long1.append('x');
        }
        refused(long1.append('\n').toString(), "too long");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            big.append("a.k").append(i % 10).append(i / 10).append("=");
            for (int j = 0; j < 250; j++) {
                big.append('x');
            }
            big.append('\n');
        }
        refused(big.toString(), "bytes");
        assertNull(PortConf.parse("a.b = 1\n"));
        assertEquals(0, PortConf.checkText("a.b=\nc.d_e=/x/y:z@1+2,3-4\n").size());
    }

    // ---- the layers ----

    private static PortLayer layer(String path, String kind, String body) {
        PortSchema schema = PortSchema.parse(readSchema());
        PortLayer.Result r = PortLayer.parse(path, "[layer]\nformat = 1\nkind = \"" + kind + "\"\nabout = \"a layer made for a test\"\n\n" + body,
                schema);
        assertEquals(path + " " + r.problems, 0, r.problems.size());
        return r.layer;
    }

    private static String readSchema() {
        try {
            return PortFiles.schema();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PortFile resolved(String deviceExtra, PortLayer... layers) throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        Map<String, PortLayer> map = new LinkedHashMap<>();
        StringBuilder uses = new StringBuilder();
        for (PortLayer l : layers) {
            map.put(l.id, l);
            uses.append(uses.length() == 0 ? "" : ", ").append('"').append(l.id).append('"');
        }
        String text = PortFiles.s25With("uses       = [\"vendor/samsung-oneui/rom\", \"soc/qcom/_family\"]\n", "uses       = [" + uses + "]\n");
        PortFile.Result r = PortFile.parse(S25, text.replace("[match]", deviceExtra + "\n[match]"), schema, map);
        assertEquals(r.problems.toString(), 0, r.problems.size());
        return r.port;
    }

    @Test
    public void thePhonesOwnValueWinsThenTheVendorThenTheSocThenTheDefault() throws IOException {
        PortLayer vendor = layer("vendor/acme/rom.toml", "vendor", "[back]\nlauncher = \"com.acme.home\"\nzygote_extra = \"zygote_acme\"\n\n[touch]\nic_name = \"acme_touch\"\n");
        PortLayer soc = layer("soc/zed/_family.toml", "soc", "[back]\nlauncher = \"com.zed.home\"\ncomposer = [\"zed.composer\"]\n\n[gpu]\ndev = \"/dev/zed-0\"\n");
        PortFile none = resolved("", vendor, soc);
        assertEquals("com.acme.home", none.conf.get("back.launcher"));
        assertEquals("zygote_acme", none.conf.get("back.zygote_extra"));
        assertEquals("zed.composer", none.conf.get("back.composer"));
        assertEquals("/dev/zed-0", none.conf.get("gpu.dev"));
        assertEquals("acme_touch", none.conf.get("touch.ic_name"));
        assertEquals("a key nobody gives is the format's default (empty for a node of one maker)", "", none.conf.get("touch.wake_dir"));
        assertEquals("wlan0", none.conf.get("wifi.interface"));
        PortFile own = resolved("[back]\nlauncher = \"com.mine.home\"\n", vendor, soc);
        assertEquals("com.mine.home", own.conf.get("back.launcher"));
        assertEquals("zygote_acme", own.conf.get("back.zygote_extra"));
        PortFile socOnly = resolved("", soc);
        assertEquals("com.zed.home", socOnly.conf.get("back.launcher"));
        PortFile bare = resolved("");
        assertEquals("", bare.conf.get("back.launcher"));
        assertEquals("", bare.conf.get("gpu.dev"));
    }

    @Test
    public void aLayerIsOnePerKindAndMustExist() throws IOException {
        PortLayer a = layer("vendor/acme/rom.toml", "vendor", "[touch]\nic_name = \"acme_touch\"\n");
        PortLayer b = layer("vendor/other/rom.toml", "vendor", "[touch]\nic_name = \"other_touch\"\n");
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        Map<String, PortLayer> map = new LinkedHashMap<>();
        map.put(a.id, a);
        map.put(b.id, b);
        String two = PortFiles.s25With("uses       = [\"vendor/samsung-oneui/rom\", \"soc/qcom/_family\"]\n",
                "uses       = [\"vendor/acme/rom\", \"vendor/other/rom\"]\n");
        PortFile.Result r = PortFile.parse(S25, two, schema, map);
        assertNull(r.port);
        assertTrue(r.problems.toString(), r.problems.get(0).contains("two layers of the kind vendor"));
        PortFile.Result missing = PortFile.parse(S25, PortFiles.text(S25), schema, new LinkedHashMap<String, PortLayer>());
        assertNull(missing.port);
        assertTrue(missing.problems.toString(), missing.problems.get(0).contains("uses vendor/samsung-oneui/rom, which is not there"));
    }

    @Test
    public void aLayerFileHoldsNothingOfAPhoneAndAPortFileNothingOfALayer() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        String head = "[layer]\nformat = 1\nkind = \"vendor\"\nabout = \"a layer made for a test\"\n";
        PortLayer.Result status = PortLayer.parse("vendor/acme/rom.toml", head + "\n[status]\nboot = \"ok\"\n", schema);
        assertNull(status.layer);
        assertTrue(status.problems.toString(), status.problems.get(0).contains("[status] is only for a device file"));
        PortLayer.Result folder = PortLayer.parse("soc/acme/rom.toml", head, schema);
        assertNull(folder.layer);
        assertTrue(folder.problems.toString(), folder.problems.get(0).contains("the folder says soc but [layer] kind is vendor"));
        PortLayer.Result where = PortLayer.parse("vendor/rom.toml", head, schema);
        assertNull(where.layer);
        PortLayer.Result noLayer = PortLayer.parse("vendor/acme/rom.toml", "[touch]\nic_name = \"x1\"\n", schema);
        assertNull(noLayer.layer);
        assertTrue(noLayer.problems.toString(), noLayer.problems.get(0).contains("[layer] is missing"));
        assertProblem(PortFiles.s25With("[match]", "[layer]\nformat = 1\nkind = \"vendor\"\nabout = \"not for a port file\"\n\n[match]"),
                "[layer] is only for a layer file");
    }

    // ---- the checks of the data keys: role, range, shape, order ----

    @Test
    public void aKeyTheFormatDoesNotNameIsRefused() throws IOException {
        assertProblem(PortFiles.s25With("[modem]\n", "[modem]\nbind_sms = 3\n"), "[modem] bind_sms is not a key");
        assertProblem(PortFiles.s25With("[thermal]\n", "[thermal]\nfan_speed = 3\n"), "[thermal] fan_speed is not a key");
        assertProblem(PortFiles.s25With("[modem]\n", "[radio]\nbind = 3\n\n[modem]\n"), "[radio] is not a table");
    }

    @Test
    public void aValueOutsideItsRangeIsRefused() throws IOException {
        assertProblem(PortFiles.s25With("bind_nas   = 69", "bind_nas   = 256"), "at most 255 is allowed");
        assertProblem(PortFiles.s25With("bind_nas   = 69", "bind_nas   = -1"), "at least 0 is needed");
        assertProblem(PortFiles.s25With("soc_hyst      = 30", "soc_hyst      = 101"), "[thermal] soc_hyst is 101, at most 100");
        assertProblem(PortFiles.s25With("skin          = [430, 450, 470, 500, 540]", "skin          = [430, 450, 470, 500, 700]"),
                "[thermal] skin has 700, at most 650");
        assertProblem(PortFiles.s25With("skin          = [430, 450, 470, 500, 540]", "skin          = [100, 450, 470, 500, 540]"),
                "at least 300 is needed");
        assertProblem(PortFiles.s25With("skin          = [430, 450, 470, 500, 540]", "skin          = [430, 450, 470, 500]"),
                "has 4 items, at least 5");
        assertProblem(PortFiles.s25With("step_util     = [100, 100, 70, 50]", "step_util     = [100, 100, 70, 5]"), "at least 10");
        assertProblem(PortFiles.s25With("\"49:51:12:0\"", "\"49:51:32:0\""), "does not have the shape");
        assertProblem(PortFiles.s25With("\"49:51:12:0\"", "\"49:5:12:0\""), "does not have the shape");
        assertProblem(PortFiles.s25With("\"49:51:12:0\"", "\"90:51:12:0\""), "does not have the shape");
    }

    @Test
    public void aListThatIsNotInOrderIsRefused() throws IOException {
        assertProblem(PortFiles.s25With("skin          = [430, 450, 470, 500, 540]", "skin          = [430, 470, 450, 500, 540]"), "is not in order");
        assertProblem(PortFiles.s25With("soc           = [1100, 1150]", "soc           = [1150, 1100]"), "is not in order");
        assertProblem(PortFiles.s25With("step_util     = [100, 100, 70, 50]", "step_util     = [100, 70, 100, 50]"), "is not in order");
        assertProblem(PortFiles.s25With("\"48:57:10:0\", \"49:51:12:0\"", "\"49:51:12:0\", \"48:57:10:0\""), "is not in order");
        PortFile.Result flat = PortFiles.parse(S25, PortFiles.s25With("soc           = [1100, 1150]", "soc           = [1100, 1100]"));
        assertNull("a step that repeats is not above the one before", flat.port);
    }

    @Test
    public void aPathOrAServiceNameOutsideItsRoleIsRefused() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        String head = "[layer]\nformat = 1\nkind = \"vendor\"\nabout = \"a layer made for a test\"\n\n";
        String[][] bad = {
            {"[touch]\nwake_dir = \"/data/local/tmp\"\n", "[touch] wake_dir"},
            {"[touch]\nwake_dir = \"/sys/class/../bin\"\n", "[touch] wake_dir"},
            {"[battery]\ncharge_limit = \"/sys/kernel/x/y\"\n", "[battery] charge_limit"},
            {"[battery]\ncharge_limit = \"/sys/class/power_supply/battery/siop level\"\n", "[battery] charge_limit"},
            {"[clocks]\ncpu_limit_dir = \"/sys/devices/system/cpu\"\n", "[clocks] cpu_limit_dir"},
            {"[clocks]\ngpu_cap = \"/proc/sys/x\"\n", "[clocks] gpu_cap"},
            {"[watchdog]\ndevices = [\"/dev/../sdcard/x\"]\n", "[watchdog] devices"},
            {"[watchdog]\ndevices = [\"/dev/a\", \"/dev/b1x\", \"/dev/c1x\", \"/dev/d1x\", \"/dev/e1x\"]\n", "at most 4"},
            {"[gpu]\ndev = \"/dev/dri/card0\"\n", "[gpu] dev"},
            {"[gpu]\nsysfs = \"/sys/class/kgsl\"\n", "[gpu] sysfs"},
            {"[back]\ncomposer = [\"My Composer\"]\n", "[back] composer"},
            {"[back]\nlauncher = \"launcher\"\n", "[back] launcher"},
            {"[bluetooth]\naddress_file = \"/etc/bt\"\n", "[bluetooth] address_file"},
            {"[bluetooth]\nhal = \"aidl\"\n", "[bluetooth] hal: \"aidl\" is not one of hidl"},
            {"[wifi]\ninterface = \"wlan 0\"\n", "[wifi] interface"},
            {"[wifi]\nsupplicant = \"hidl\"\n", "[wifi] supplicant"},
            {"[thermal]\nzone_cpu = [\"CPU-\"]\n", "[thermal] zone_cpu"},
            {"[thermal]\ncase_board = \"/sys/class/x/../y\"\n", "[thermal] case_board"},
            {"[sensors]\nals_scale = 0\n", "at least 1 is needed"},
            {"[haptics]\ndevice_name = \"a b\"\n", "[haptics] device_name"},
        };
        for (String[] b : bad) {
            PortLayer.Result r = PortLayer.parse("vendor/acme/rom.toml", head + b[0], schema);
            assertNull(b[0], r.layer);
            boolean found = false;
            for (String p : r.problems) {
                found |= p.contains(b[1]);
            }
            assertTrue(b[0] + " " + r.problems, found);
        }
    }

    // ---- a limit looser than the default needs a maintainer's word ----

    @Test
    public void aLimitLooserThanTheDefaultNeedsTheReviewedWord() throws IOException {
        assertProblem(PortFiles.s25With("reviewed   = [\"thermal\"]\n", ""), "[thermal] skin is looser than the default, and [port] reviewed does not name thermal");
        PortFile ok = port(S25);
        assertEquals(Arrays.asList("thermal"), ok.reviewed);
        assertEquals("the S24 has the defaults and needs no word", 0, port(S24).reviewed.size());
        PortFile.Result tighter = PortFiles.parse(S25, PortFiles.s25With("reviewed   = [\"thermal\"]\n", "").replace(
                "skin          = [430, 450, 470, 500, 540]", "skin          = [380, 410, 430, 450, 490]").replace(
                "skin_on_power = 20", "skin_on_power = 0").replace("soc           = [1100, 1150]", "soc           = [900, 1000]"));
        assertEquals(tighter.problems.toString(), 0, tighter.problems.size());
        assertNotNull("a tighter limit than the default needs no word", tighter.port);
    }

    // ---- the schema's own rules ----

    private static String schemaWith(String from, String to) throws IOException {
        String s = PortFiles.schema();
        assertTrue("the schema has " + from, s.contains(from));
        return s.replace(from, to);
    }

    private static void schemaRefused(String text, String part) {
        try {
            PortSchema.parse(text);
            fail("the schema should be refused for " + part);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(part));
        }
    }

    @Test
    public void aSchemaThatCannotSayWhereAWriteGoesIsRefused() throws IOException {
        schemaRefused(schemaWith("[touch.wake_dir]\ntype     = \"string\"\nrole     = \"write-switch\"\ndefault  = \"\"\npattern  = \"(/sys/class/[a-z0-9_]{2,31})?\"\n",
                "[touch.wake_dir]\ntype     = \"string\"\nrole     = \"write-switch\"\ndefault  = \"\"\n"), "write role write-switch but no pattern");
        schemaRefused(schemaWith("role     = \"write-limit\"\ndefault  = \"\"\npattern  = \"(/sys/class/power_supply/[a-z0-9_]{2,31}/[a-z0-9_]{2,31})?\"\n",
                "role     = \"write-limit\"\ndefault  = \"\"\n"), "no pattern that says where");
    }

    @Test
    public void aSchemaKeyNeedsARoleADefaultAndADefaultItsOwnRulesTake() throws IOException {
        schemaRefused(schemaWith("[modem.bind_nas]\ntype     = \"int\"\nrole     = \"id\"\n", "[modem.bind_nas]\ntype     = \"int\"\n"), "has no role");
        schemaRefused(schemaWith("role     = \"id\"\ndefault  = 69\n", "role     = \"id\"\n"), "has no default");
        schemaRefused(schemaWith("default  = 69\n", "default  = 300\n"), "a default that its own rules refuse");
        schemaRefused(schemaWith("[modem.bind_nas]\ntype     = \"int\"\nrole     = \"id\"\n", "[modem.bind_nas]\ntype     = \"int\"\nrole     = \"launch\"\n"),
                "has the role launch");
        schemaRefused(schemaWith("[scope]\n", "[scope]\nghost = \"both\"\n"), "[scope] ghost is not a table");
        schemaRefused(schemaWith("thermal    = \"both\"", "thermal    = \"everywhere\""), "device, layer or both");
    }

    @Test
    public void everyKeyOfTheDataTablesHasTheRoleItsWriteNeeds() throws IOException {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        List<String> writes = new ArrayList<>();
        for (String table : schema.dataTables()) {
            for (PortSchema.Field f : schema.fields.get(table).values()) {
                assertNotNull(table + "." + f.key, f.role);
                assertNotNull(table + "." + f.key, f.defaultValue);
                if (f.writes()) {
                    assertNotNull(table + "." + f.key + " writes, so it says where", f.pattern);
                    writes.add(table + "." + f.key);
                }
            }
        }
        assertEquals(Arrays.asList("battery.charge_limit", "touch.wake_dir", "touch.wake_node", "gpu.sysfs", "clocks.cpu_limit_dir",
                "clocks.gpu_cap", "watchdog.devices"), writes);
    }

    @Test
    public void theDefaultOfEveryKeyIsTheOneTheEngineHasBuiltIn() throws IOException {
        // what the engine does with no port file at all (br_thermal_limits_default and the like): the format's defaults must say the same
        Map<String, String> d = new LinkedHashMap<>();
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        for (String table : schema.dataTables()) {
            for (PortSchema.Field f : schema.fields.get(table).values()) {
                d.put(table + "." + f.key, f.defaultValue instanceof List ? join((List<?>) f.defaultValue) : String.valueOf(f.defaultValue));
            }
        }
        assertEquals("390,420,440,460,500", d.get("thermal.skin"));
        assertEquals("20", d.get("thermal.skin_hyst"));
        assertEquals("0", d.get("thermal.skin_on_power"));
        assertEquals("950,1050", d.get("thermal.soc"));
        assertEquals("50", d.get("thermal.soc_hyst"));
        assertEquals("450,500", d.get("thermal.battery"));
        assertEquals("20", d.get("thermal.battery_hyst"));
        assertEquals("heavy,trapping,sleeping", d.get("thermal.skin_step_from"));
        assertEquals("100,100,100,100", d.get("thermal.step_util"));
        assertEquals("", d.get("thermal.heat"));
        assertEquals("5", d.get("thermal.heat_hyst"));
        assertEquals("1000", d.get("sensors.als_scale"));
        assertEquals("hidl", d.get("bluetooth.hal"));
        assertEquals("1.1", d.get("bluetooth.hidl_max"));
        assertEquals("default", d.get("bluetooth.hal_instance"));
        assertEquals("wlan0", d.get("wifi.interface"));
        assertEquals("aidl", d.get("wifi.supplicant"));
        assertEquals("default", d.get("wifi.supplicant_instance"));
        assertEquals("69,68,76,26,175", d.get("modem.bind_nas") + "," + d.get("modem.bind_voice") + "," + d.get("modem.bind_wms") + ","
                + d.get("modem.bind_pbm") + "," + d.get("modem.bind_wds"));
    }

    private static String join(List<?> l) {
        List<String> s = new ArrayList<>();
        for (Object o : l) {
            s.add(String.valueOf(o));
        }
        return String.join(",", s);
    }
}

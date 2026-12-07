package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** What the request reads and how: the command texts, their parsers, and the filter on the way into the facts. */
public class PortProbeTest {
    // ---- the commands only read, and read only what the request may ----

    @Test
    public void everyCommandOnlyReads() {
        for (Map.Entry<String, String> c : PortProbe.COMMANDS.entrySet()) {
            String text = c.getValue();
            String noQuiet = text.replace("2>/dev/null", "").replace("2>&1", "");
            assertFalse(c.getKey() + " writes or redirects: " + text, noQuiet.contains(">") || noQuiet.contains("<"));
            for (String act : new String[] {"setprop", "resetprop", "settings put", "settings delete", " rm ", "mv ", "cp ", "chmod", "chown",
                    "echo 1 >", "tee ", "kill", "reboot", "start ", "stop ", "mount", "umount", "pm ", "am ", "svc ", "cmd ", "dd ", "sed -i",
                    "setenforce", "insmod", "ln ", "touch ", "mkdir"}) {
                assertFalse(c.getKey() + " has " + act, (" " + text + " ").contains(act));
            }
        }
    }

    @Test
    public void noCommandTouchesWhatTheRequestMustNotRead() {
        for (Map.Entry<String, String> c : PortProbe.COMMANDS.entrySet()) {
            String text = c.getValue().toLowerCase(java.util.Locale.ROOT);
            for (String w : PortFilter.WORDS) {
                assertFalse(c.getKey() + " names " + w + ": " + text, text.contains(w));
            }
            for (String w : new String[] {"/data", "/sdcard", "/storage", "wpa_supplicant.conf", "contacts", "telephony", "accounts",
                    "packages", "pm list", "dumpsys wifi", "dumpsys telephony", "dumpsys account", "dumpsys location",
                    "bluetooth_manager", "ifconfig", "ip addr", "/proc/net/arp", "iwconfig", "wlan0/address", "/address", "persist."}) {
                assertFalse(c.getKey() + " reaches for " + w + ": " + text, text.contains(w));
            }
        }
    }

    @Test
    public void propertiesAreAskedForByNameOrThroughThePatternForInitsServices() {
        String props = PortProbe.COMMANDS.get("props");
        assertTrue(props.startsWith("for p in "));
        for (String p : PortProbe.PROPS) {
            assertTrue(p, props.contains(" " + p + " ") || props.contains(" " + p + ";"));
            assertTrue(p, p.startsWith("ro."));
        }
        assertEquals(16, PortProbe.PROPS.length);
        // getprop is called with a name, or its listing goes straight into a pattern that lets only init's services with one
        // of the three words through: nothing else of the listing can come out of the command
        String initFilter = "getprop | grep -E '^\\[init\\.svc\\.[A-Za-z0-9._@-]*(composer|zygote|perf)[A-Za-z0-9._@-]*\\]'";
        for (Map.Entry<String, String> c : PortProbe.COMMANDS.entrySet()) {
            String t = c.getValue();
            if (!t.contains("getprop")) {
                continue;
            }
            String rest = t.replace("getprop $p", "").replace("getprop ro.boot.product.vendor.sku", "")
                    .replace("getprop ro.boot.product.hardware.sku", "").replace(initFilter, "");
            assertFalse(c.getKey() + " calls getprop another way: " + t, rest.contains("getprop"));
        }
        assertEquals(initFilter, PortProbe.COMMANDS.get("init"));
        // the variant's name picks the manifest and is never printed
        String hal = PortProbe.COMMANDS.get("hal");
        assertFalse(hal.contains("echo $v") || hal.contains("echo \"$v") || hal.contains("echo $o") || hal.contains("echo \"$o"));
    }

    @Test
    public void theCommandsAreTheOnesTheRequestNames() {
        assertEquals(Arrays.asList("props", "kernel", "selinux", "su", "cpufreq", "thermal", "input", "backlight", "gpu", "display",
                "hal", "init", "nodes", "qrtr", "wifi"), new ArrayList<>(PortProbe.COMMANDS.keySet()));
        assertTrue(PortProbe.COMMANDS.get("input").contains("getevent -pl"));
        assertTrue(PortProbe.COMMANDS.get("display").contains("dumpsys display"));
        assertTrue(PortProbe.COMMANDS.get("gpu").contains("/dev/kgsl-3d0"));
        assertTrue(PortProbe.COMMANDS.get("gpu").contains("/dev/udmabuf"));
        assertTrue(PortProbe.COMMANDS.get("qrtr").contains("qipcrtr"));
        assertTrue(PortProbe.COMMANDS.get("cpufreq").contains("related_cpus"));
        assertTrue(PortProbe.COMMANDS.get("thermal").contains("trip_point_*_temp"));
        assertEquals("ls /sys/class/net 2>/dev/null", PortProbe.COMMANDS.get("wifi"));
    }

    @Test
    public void theServiceListsAreCutDownOnThePhone() {
        // the whole list of services never leaves the root shell: only the lines of the four interfaces do
        String hal = PortProbe.COMMANDS.get("hal");
        assertTrue(hal.startsWith("service list 2>/dev/null | grep -E '" + PortProbe.HAL_INTERFACES + "';"));
        assertTrue(hal.contains("lshal list 2>/dev/null | grep -E '" + PortProbe.HAL_INTERFACES + "';"));
        assertEquals("ISupplicant|IBluetoothHci|IComposer|ICameraProvider", PortProbe.HAL_INTERFACES);
        for (String old : new String[] {"services", "lshal", "power"}) {
            assertNull(old + " is not read any more", PortProbe.COMMANDS.get(old));
        }
    }

    @Test
    public void theFilesAreOnlyAskedWhetherTheyAreThere() {
        String nodes = PortProbe.COMMANDS.get("nodes");
        assertTrue(nodes, nodes.startsWith("for n in /"));
        assertTrue(nodes.endsWith("; do [ -e \"$n\" ] && echo \"$n=yes\" || echo \"$n=no\"; done"));
        for (String n : PortProbe.NODES) {
            assertTrue(n, nodes.contains(" " + n + " ") || nodes.contains(" " + n + ";"));
            assertTrue(n, n.matches("/(sys|dev|mnt/vendor)/[A-Za-z0-9_./*-]+"));
            assertTrue("the filter would drop " + n, PortFilter.passes(n + "=yes"));
        }
        // what the engine and the scripts read on the S25 (GOLDEN-s25.port.conf) is in the list
        for (String golden : new String[] {"/sys/class/sec/sec-ap-thermistor/temperature", "/sys/class/power_supply/battery/lrp",
                "/sys/class/power_supply/battery/battery_cycle", "/sys/class/power_supply/battery/siop_level",
                "/sys/devices/system/cpu/cpufreq_limit", "/sys/kernel/gpu/gpu_max_clock", "/sys/kernel/gpu/gpu_freq_table",
                "/dev/watchdog", "/dev/softdog", "/mnt/vendor/efs/bluetooth/bt_addr", "/sys/class/sec/tsp*/enabled"}) {
            assertTrue(golden, Arrays.asList(PortProbe.NODES).contains(golden));
        }
    }

    // ---- what each answer becomes ----

    private static PortFacts facts() {
        return PortFixtures.s25Facts();
    }

    @Test
    public void thePhoneAndTheHost() {
        PortFacts f = facts();
        assertEquals("SM-S938B", f.get(PortFacts.PHONE, "ro.product.model"));
        assertEquals("SM8750", f.get(PortFacts.PHONE, "ro.soc.model"));
        assertEquals("37", f.get(PortFacts.PHONE, "ro.build.version.sdk"));
        assertEquals("6.6.30-android15-8-31026706-abS938BXXSDDZJ1", f.get(PortFacts.PHONE, "kernel"));
        assertEquals("0.1.7-dev (9)", f.get(PortFacts.PHONE, "app"));
        assertEquals("4096", f.get(PortFacts.HOST, "page"));
        assertEquals("39", f.get(PortFacts.HOST, "va_bits"));
        assertTrue(f.get(PortFacts.HOST, "pac").startsWith("yes"));
        assertEquals("yes", f.get(PortFacts.HOST, "seccomp"));
        assertEquals("passed", f.get(PortFacts.HOST, "engine_check"));
        assertEquals("Enforcing", f.get(PortFacts.HOST, "selinux"));
        assertEquals("me.weishu.kernelsu 12345", f.get(PortFacts.ROOT, "manager_app"));
        assertEquals("12345:KernelSU", f.get(PortFacts.ROOT, "su_version"));
        assertEquals(Arrays.asList("policy0 related_cpus=0 1 2 3 4 5 min=384000 max=3532800",
                "policy6 related_cpus=6 7 min=1017600 max=4608000"), f.section(PortFacts.CPU));
        assertEquals(Arrays.asList("phone", "host", "root", "cpu", "thermal", "input", "display", "gpu", "hal", "init", "nodes", "radio",
                "wifi"), f.names());
    }

    @Test
    public void withoutTheEnginesCheckTheHostSaysSo() {
        PortProbe.App app = PortFixtures.app();
        app.selftest = null;
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), app);
        assertEquals("not run", f.get(PortFacts.HOST, "engine_check"));
        assertNull(f.get(PortFacts.HOST, "page"));
    }

    @Test
    public void thermalZonesAreKindsWithCountsAndTrips() {
        List<String> t = facts().section(PortFacts.THERMAL);
        assertEquals("zones=68", t.get(0));
        // the S25's 68 zones are 25 lines: what a port's zone prefixes (cpu-, cpuss-, gpuss-, ddr) are written from
        assertEquals(t.toString(), 26, t.size());
        for (String line : new String[] {"aoss-# n=4 trips=125,135", "cpu-#-#-# n=16 trips=105,118,120,125,135", "cpuss-#-# n=4 trips=125,135",
                "gpuss-# n=8 trips=105,125,135", "mdmss-# n=4 trips=102,105,125,135", "ddr trips=125,135", "sys-therm-# n=2",
                "pm#-bcl-lvl# n=3", "mmw# n=4", "camera-# n=2",
                // a zone that is alone keeps its own name, numbers and all; a trip below zero is no temperature
                "pm8550_tz", "pmr735d_tz", "sdr0", "sdr0_pa", "mmw_ific0", "video", "battery"}) {
            assertTrue(line + " in " + t, t.contains(line));
        }
        PortFacts none = new PortFacts();
        PortProbe.thermal(none, PortFixtures.lines("nothing of a zone"));
        assertFalse(none.has(PortFacts.THERMAL));
        // far more kinds than a phone has: the lines stop, and the rest is counted
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            many.add("thermal_zone" + i + "/type:kind-" + (char) ('a' + i % 26) + (char) ('a' + i / 26));
        }
        PortFacts big = new PortFacts();
        PortProbe.thermal(big, many);
        assertEquals("zones=300", big.section(PortFacts.THERMAL).get(0));
        assertEquals(PortProbe.MAX_THERMAL + 2, big.section(PortFacts.THERMAL).size());
        assertEquals("more_kinds=" + (300 - PortProbe.MAX_THERMAL), big.section(PortFacts.THERMAL).get(PortProbe.MAX_THERMAL + 1));
    }

    @Test
    public void inputDevicesWithTheirEventsAndNoOneElsesNames() {
        PortFacts f = facts();
        // every device by name (a port names the light sensor, the touch panel and the vibrator), and only the events it has
        assertEquals(Arrays.asList("device=\"sec_touchscreen\" ABS_MT_POSITION_X", "device=\"gpio-keys\" KEY_VOLUMEUP",
                "device=\"pmic_pwrkey\" KEY_POWER", "device=\"pmic_resin\" KEY_VOLUMEDOWN", "device=\"sec_e-pen\"", "device=\"als_rear\"",
                "device=\"sec_vibrator_inputff\" FF_PERIODIC", "devices_listed=7", "devices_not_listed=1 (bluetooth or usb)"),
                f.section(PortFacts.INPUT));
        for (String l : f.section(PortFacts.INPUT)) {
            assertFalse("a Bluetooth device's name is somebody's: " + l, l.contains("earbuds") || l.contains("AVRCP"));
        }
    }

    @Test
    public void thePanelIsNumbersOnly() {
        PortFacts f = facts();
        assertEquals("1440x3120", f.get(PortFacts.DISPLAY, "panel_size"));
        assertEquals("640", f.get(PortFacts.DISPLAY, "panel_density"));
        // 120.00001 is 120
        assertEquals("1440x3120@60,1440x3120@120,1080x2340@120,1080x2340@60", f.get(PortFacts.DISPLAY, "panel_modes"));
        assertEquals("panel0-backlight max_brightness=51000", f.get(PortFacts.DISPLAY, "backlight"));
        for (String l : f.section(PortFacts.DISPLAY)) {
            assertFalse(l, l.contains("uniqueId") || l.contains("local:") || l.contains("1234567890123") || l.contains("Overlay"));
        }
        PortFacts none = new PortFacts();
        PortProbe.display(none, PortFixtures.lines("nothing useful"));
        assertEquals("not read", none.get(PortFacts.DISPLAY, "panel"));
        assertEquals("120", PortProbe.rate(120.00001));
        assertEquals("60", PortProbe.rate(60.000004));
        assertEquals("59.94", PortProbe.rate(59.94));
        assertEquals("26.67", PortProbe.rate(26.666666));
        assertEquals("10", PortProbe.rate(10.0));
    }

    @Test
    public void theGpuAndItsDevice() {
        PortFacts f = facts();
        assertEquals(Arrays.asList("kgsl_node=yes", "gpu_model=Adreno830", "gpu_chip=0x44050a31", "udmabuf=yes"), f.section(PortFacts.GPU));
    }

    @Test
    public void onlyTheFourInterfacesOfTheHals() {
        List<String> h = facts().section(PortFacts.HAL);
        assertEquals(Arrays.asList(
                "registered=android.hardware.bluetooth.IBluetoothHci/default",
                "registered=android.hardware.camera.provider.ICameraProvider/external/0",
                "registered=android.hardware.camera.provider.ICameraProvider/internal/0",
                "registered=android.hardware.graphics.composer3.IComposer/default",
                // the supplicant starts on demand: it was not up, and the manifests say the phone has it
                "declared=aidl android.hardware.bluetooth.IBluetoothHci/default",
                "declared=aidl android.hardware.camera.provider.ICameraProvider/external/0",
                "declared=aidl android.hardware.camera.provider.ICameraProvider/internal/0",
                "declared=aidl android.hardware.graphics.composer3.IComposer/default",
                "declared=aidl android.hardware.wifi.supplicant.ISupplicant/default"), h);
        assertTrue(PortProbe.wantedHal("android.hardware.wifi.supplicant.ISupplicant/default"));
        assertTrue(PortProbe.wantedHal("android.hardware.bluetooth@1.1::IBluetoothHci/default"));
        assertFalse(PortProbe.wantedHal("vendor.qti.hardware.wifi.supplicant.ISupplicantVendor/default"));
        assertFalse(PortProbe.wantedHal("vendor.qti.hardware.display.composer.IQtiComposer/default"));
        assertFalse(PortProbe.wantedHal("android.hardware.radio.sim.IRadioSim/slot1"));
    }

    @Test
    public void hidlInterfacesFromLshalAndFromAManifest() {
        PortFacts f = new PortFacts();
        PortProbe.hal(f, PortFixtures.lines(
                "3\tactivity: [android.app.IActivityManager]",
                "@@hidl",
                "N android.hardware.bluetooth@1.1::IBluetoothHci/default             hwbinder  64   0/1        802",
                "N android.hardware.audio@7.1::IDevicesFactory/default               hwbinder  64   0/1        781    1042 1888",
                "@@vintf",
                "    <hal format=\"hidl\">",
                "        <name>android.hardware.bluetooth</name>",
                "        <transport>hwbinder</transport>",
                "        <version>1.1</version>",
                "        <interface>",
                "            <name>IBluetoothHci</name>",
                "            <instance>default</instance>",
                "        </interface>",
                "        <fqname>@1.1::IBluetoothHci/default</fqname>",
                "    </hal>",
                "    <hal format=\"aidl\"><name>android.hardware.wifi.supplicant</name><interface><name>ISupplicant</name>"
                        + "<instance>wlan</instance></interface></hal>",
                "    <hal format=\"aidl\">",
                "        <name>vendor.acme.wifi.supplicant</name>",
                "        <fqname>ISupplicant/other</fqname>",
                "    </hal>",
                "        <fqname>ISupplicant/outside-any-hal</fqname>"));
        assertEquals(Arrays.asList("registered=android.hardware.bluetooth@1.1::IBluetoothHci/default",
                "declared=aidl android.hardware.wifi.supplicant.ISupplicant/wlan",
                "declared=hidl android.hardware.bluetooth@1.1::IBluetoothHci/default"), f.section(PortFacts.HAL));
    }

    @Test
    public void initsServicesForTheWayBack() {
        assertEquals(Arrays.asList("perf2-hal-1-0=running", "perfmond=running", "perfsdkserver=running", "vendor.perfservice=running",
                "vendor.qti.hardware.display.composer=running", "zygote=stopped", "zygote_next=running"), facts().section(PortFacts.INIT));
        // whatever else a phone may answer never becomes a fact: another property, a name without one of the words
        PortFacts f = new PortFacts();
        PortProbe.init(f, PortFixtures.lines("[ro.boot.something]: [value]", "[init.svc.adbd]: [running]", "[init.svc.zygote]: [running]",
                "[init.svc.zygote]: [has spaces]", "init.svc.perfd=running", "[init.svc.perfd]: [running] trailing"));
        assertEquals(Arrays.asList("zygote=running"), f.section(PortFacts.INIT));
    }

    @Test
    public void theFilesThatAreThere() {
        List<String> n = facts().section(PortFacts.NODES);
        assertEquals(PortProbe.NODES.length, n.size());
        assertTrue(n.contains("/sys/class/sec/sec-ap-thermistor/temperature=yes"));
        assertTrue(n.contains("/sys/class/sec/tsp/enabled=yes"));
        assertTrue(n.contains("/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel=yes"));
        assertTrue(n.contains("/dev/softdog=no"));
        assertTrue(n.contains("/mnt/vendor/efs/bluetooth/bt_addr=yes"));
        // only "path=yes" and "path=no" lines are facts
        PortFacts f = new PortFacts();
        PortProbe.nodes(f, PortFixtures.lines("/dev/watchdog=yes", "/dev/watchdog=maybe", "relative=yes", "/dev/x y=yes", "sh: error"));
        assertEquals(Arrays.asList("/dev/watchdog=yes"), f.section(PortFacts.NODES));
    }

    @Test
    public void qrtrAndTheWifiInterface() {
        PortFacts f = facts();
        assertEquals("yes", f.get(PortFacts.RADIO, "qrtr_protocol"));
        assertTrue(f.section(PortFacts.RADIO).contains("qrtr_node=qrtr-tun"));
        // the Wi-Fi interface by name; mobile data, tunnels and the rest are a count
        assertEquals(Arrays.asList("interface=wlan0", "other_interfaces=12"), f.section(PortFacts.WIFI));
        PortFacts none = new PortFacts();
        PortProbe.wifi(none, new ArrayList<String>());
        assertFalse(none.has(PortFacts.WIFI));
    }

    // ---- nothing private gets in, whatever the phone answers ----

    @Test
    public void privateLinesInTheAnswersNeverReachTheFacts() {
        Map<String, List<String>> a = PortFixtures.s25Answers(10);
        a.get("props").add("ro.serialno=R5GYB4V4PKL");
        a.get("props").add("ro.boot.serialno=R5GYB4V4PKL");
        a.get("props").add("ro.ril.oem.imei=350000000000000");
        a.get("thermal").add("thermal_zone99/type:wlan-mac-02:00:00:00:00:01");
        a.get("nodes").add("/sys/class/sec/tsp-905550001234/enabled=yes");
        a.get("qrtr").add("iccid=8990000000000000000");
        a.get("init").add("[init.svc.perf-serial-abc]: [running]");
        a.get("wifi").add("wlan0 02:00:00:00:00:02");
        a.get("kernel").set(0, "6.6.30 serial-abc");
        PortFacts f = PortProbe.collect(PortFixtures.root(a, null), PortFixtures.app());
        StringBuilder all = new StringBuilder();
        for (String l : f.lines()) {
            all.append(l).append('\n');
            assertTrue("a line with a private word got in: " + l, PortFilter.passes(l) || l.startsWith("# asoft"));
        }
        for (String leak : new String[] {"R5GYB4V4PKL", "35000000000000", "02:00:00:00:00:01", "905550001234", "8990000000000", "serial-abc",
                "02:00:00:00:00:02"}) {
            assertFalse(leak, all.toString().contains(leak));
        }
        assertTrue("the drops are counted: " + f.dropped(), f.dropped() >= 8);
        // and the count is a fact of the request, so the reader knows the filter worked
        assertEquals(String.valueOf(f.dropped()), f.get(PortFacts.REQUEST, "filtered"));
    }

    @Test
    public void aCommandThatCouldNotBeReadIsSaidAndTheRestGoesOn() {
        Map<String, String> problems = new LinkedHashMap<>();
        problems.put("thermal", "it did not finish in time");
        problems.put("hal", "could not start su: nope");
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(10), problems), PortFixtures.app());
        assertTrue(f.section(PortFacts.REQUEST).contains("unread=thermal: it did not finish in time"));
        assertTrue(f.section(PortFacts.REQUEST).contains("unread=hal: could not start su: nope"));
        assertEquals("SM8750", f.get(PortFacts.PHONE, "ro.soc.model"));
    }

    @Test
    public void theRequestsOwnLinesComeFirst() {
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(3), null), PortFixtures.app(),
                Arrays.asList("kind=update", "reason=SDK 36"));
        assertEquals("update", f.get(PortFacts.REQUEST, "kind"));
        assertEquals(PortFacts.REQUEST, f.names().get(0));
        assertNull("nothing was filtered, so nothing says so", f.get(PortFacts.REQUEST, "filtered"));
    }

    @Test
    public void aRootThatSaysNothingGivesFactsThatSayUnknown() {
        PortProbe.Root silent = command -> null;
        PortFacts f = PortProbe.collect(silent, PortFixtures.app());
        assertEquals("unknown", f.get(PortFacts.HOST, "selinux"));
        assertEquals("unknown", f.get(PortFacts.ROOT, "su_version"));
        assertEquals("not read", f.get(PortFacts.DISPLAY, "panel"));
        assertTrue(f.section(PortFacts.REQUEST).get(0).startsWith("unread=props: no answer"));
    }
}

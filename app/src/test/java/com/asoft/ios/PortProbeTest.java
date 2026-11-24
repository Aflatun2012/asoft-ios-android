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
                    "setenforce", "insmod", "ln "}) {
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
                    "bluetooth_manager", "ifconfig", "ip addr", "/proc/net/arp", "iwconfig", "wlan0/address", "persist."}) {
                assertFalse(c.getKey() + " reaches for " + w + ": " + text, text.contains(w));
            }
        }
    }

    @Test
    public void propertiesAreAskedForOneByOne() {
        String props = PortProbe.COMMANDS.get("props");
        assertTrue(props.startsWith("for p in "));
        for (String p : PortProbe.PROPS) {
            assertTrue(p, props.contains(" " + p + " ") || props.contains(" " + p + ";"));
            assertTrue(p, p.startsWith("ro."));
        }
        for (Map.Entry<String, String> c : PortProbe.COMMANDS.entrySet()) {
            // getprop is only called with a name (in the loop), never bare and never as a listing
            String t = c.getValue();
            if (t.contains("getprop")) {
                assertEquals("props", c.getKey());
                assertTrue(t.contains("getprop $p"));
            }
        }
        assertEquals(16, PortProbe.PROPS.length);
    }

    @Test
    public void theCommandsAreTheOnesTheRequestNames() {
        assertEquals(Arrays.asList("props", "kernel", "selinux", "su", "cpufreq", "thermal", "input", "backlight", "gpu", "display",
                "services", "lshal", "qrtr", "power"), new ArrayList<>(PortProbe.COMMANDS.keySet()));
        assertTrue(PortProbe.COMMANDS.get("input").contains("getevent -pl"));
        assertTrue(PortProbe.COMMANDS.get("display").contains("dumpsys display"));
        assertTrue(PortProbe.COMMANDS.get("gpu").contains("/dev/kgsl-3d0"));
        assertTrue(PortProbe.COMMANDS.get("gpu").contains("/dev/udmabuf"));
        assertTrue(PortProbe.COMMANDS.get("qrtr").contains("qipcrtr"));
        assertTrue(PortProbe.COMMANDS.get("cpufreq").contains("related_cpus"));
        assertTrue(PortProbe.COMMANDS.get("power").contains("/sys/class/power_supply"));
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
    }

    @Test
    public void withoutTheEnginesCheckTheHostSaysSo() {
        PortProbe.App app = PortFixtures.app();
        app.selftest = null;
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5, 0), null), app);
        assertEquals("not run", f.get(PortFacts.HOST, "engine_check"));
        assertNull(f.get(PortFacts.HOST, "page"));
    }

    @Test
    public void inputDevicesWithTheFourEventsAndNoOneElsesNames() {
        PortFacts f = facts();
        List<String> in = f.section(PortFacts.INPUT);
        assertTrue(in.toString(), in.contains("device=\"sec_touchscreen\" KEY_VOLUMEUP=no KEY_VOLUMEDOWN=no KEY_POWER=no ABS_MT_POSITION_X=yes"));
        assertTrue(in.contains("device=\"gpio-keys\" KEY_VOLUMEUP=yes KEY_VOLUMEDOWN=yes KEY_POWER=no ABS_MT_POSITION_X=no"));
        assertTrue(in.contains("device=\"pmic_pwrkey\" KEY_VOLUMEUP=no KEY_VOLUMEDOWN=no KEY_POWER=yes ABS_MT_POSITION_X=no"));
        assertTrue(in.contains("devices_listed=5"));
        assertTrue(in.contains("devices_not_listed=1 (bluetooth or usb)"));
        for (String l : in) {
            assertFalse("a Bluetooth device's name is somebody's: " + l, l.contains("earbuds") || l.contains("AVRCP"));
        }
    }

    @Test
    public void thePanelIsNumbersOnly() {
        PortFacts f = facts();
        assertEquals("1440x3120", f.get(PortFacts.DISPLAY, "panel_size"));
        assertEquals("640", f.get(PortFacts.DISPLAY, "panel_density"));
        assertEquals("1440x3120@60,1440x3120@120", f.get(PortFacts.DISPLAY, "panel_modes"));
        assertEquals("panel0-backlight max_brightness=51000", f.get(PortFacts.DISPLAY, "backlight"));
        for (String l : f.section(PortFacts.DISPLAY)) {
            assertFalse(l, l.contains("uniqueId") || l.contains("local:") || l.contains("1234567890123") || l.contains("Overlay"));
        }
        PortFacts none = new PortFacts();
        PortProbe.display(none, PortFixtures.lines("nothing useful"));
        assertEquals("not read", none.get(PortFacts.DISPLAY, "panel"));
    }

    @Test
    public void theGpuAndItsDevice() {
        PortFacts f = facts();
        assertEquals("yes", f.get(PortFacts.GPU, "kgsl_node"));
        assertEquals("Adreno830", f.get(PortFacts.GPU, "gpu_model"));
        assertEquals("0x44050a31", f.get(PortFacts.GPU, "gpu_chip"));
        assertEquals("yes", f.get(PortFacts.GPU, "udmabuf"));
        assertTrue(f.section(PortFacts.GPU).contains("kgsl_file=gpuclk"));
        // the node whose name has the filter's word is dropped, with a count; its value was kept under its own name
        assertFalse(f.section(PortFacts.GPU).contains("kgsl_file=gpu_chipid"));
        assertTrue(f.dropped() >= 1);
    }

    @Test
    public void servicesAreNamesOfHalsOnce() {
        PortFacts f = facts();
        List<String> s = f.section(PortFacts.SERVICES);
        assertTrue(s.toString(), s.contains("android.hardware.graphics.composer3.IComposer/default"));
        assertTrue(s.contains("vendor.qti.hardware.display.composer.IQtiComposer/default"));
        assertTrue(s.contains("android.hardware.bluetooth.IBluetoothHci/default"));
        assertTrue(s.contains("android.hardware.wifi.supplicant.ISupplicant/default"));
        assertTrue(s.contains("android.hardware.radio.data.IRadioData/slot1"));
        assertTrue(s.contains("android.hardware.audio@7.1::IDevicesFactory/default"));
        assertTrue("a framework service with a role is kept", s.contains("wifi"));
        assertFalse("a framework service without one is not", s.contains("activity") || s.contains("sensorservice"));
        // each once, in letter order, names only: no interface text, no process or client numbers
        assertEquals(new java.util.TreeSet<>(s).size(), s.size());
        List<String> sorted = new ArrayList<>(s);
        java.util.Collections.sort(sorted);
        assertEquals(sorted, s);
        for (String name : s) {
            assertFalse(name, name.contains(" ") || name.contains(":["));
        }
    }

    @Test
    public void theRolesOfServices() {
        assertEquals("composer", PortProbe.role("android.hardware.graphics.composer3.IComposer/default"));
        assertEquals("composer", PortProbe.role("vendor.qti.hardware.display.composer.IQtiComposer/default"));
        assertEquals("audio", PortProbe.role("android.hardware.audio.core.IModule/default"));
        assertEquals("audio", PortProbe.role("android.hardware.audio@7.1::IDevicesFactory/default"));
        assertEquals("bluetooth", PortProbe.role("vendor.bluetooth-1-1-qti"));
        assertEquals("wifi", PortProbe.role("android.hardware.wifi.supplicant.ISupplicant/default"));
        assertEquals("wifi", PortProbe.role("android.hardware.wifi.hostapd.IHostapd/default"));
        assertEquals("radio", PortProbe.role("android.hardware.radio.sim.IRadioSim/slot1"));
        assertNull(PortProbe.role("android.hardware.power.IPower/default"));
        assertNull(PortProbe.role("android.hardware.sensors.ISensors/default"));
    }

    @Test
    public void qrtrAndPower() {
        PortFacts f = facts();
        assertEquals("yes", f.get(PortFacts.RADIO, "qrtr_protocol"));
        assertTrue(f.section(PortFacts.RADIO).contains("qrtr_node=qrtr-tun"));
        // a node that carries a MAC address is dropped
        assertEquals(Arrays.asList("battery", "usb", "wireless", "bms", "dc", "main"), f.section(PortFacts.POWER));
    }

    // ---- nothing private gets in, whatever the phone answers ----

    @Test
    public void privateLinesInTheAnswersNeverReachTheFacts() {
        Map<String, List<String>> a = PortFixtures.s25Answers(10, 0);
        a.get("props").add("ro.serialno=R5GYB4V4PKL");
        a.get("props").add("ro.boot.serialno=R5GYB4V4PKL");
        a.get("props").add("ro.ril.oem.imei=350000000000000");
        a.get("thermal").add("wlan-mac-02:00:00:00:00:01");
        a.get("power").add("sms-number-905550001234");
        a.get("qrtr").add("iccid=8990000000000000000");
        a.get("kernel").set(0, "6.6.30 serial-abc");
        PortFacts f = PortProbe.collect(PortFixtures.root(a, null), PortFixtures.app());
        StringBuilder all = new StringBuilder();
        for (String l : f.lines()) {
            all.append(l).append('\n');
            assertTrue("a line with a private word got in: " + l, PortFilter.passes(l) || l.startsWith("# asoft"));
        }
        for (String leak : new String[] {"R5GYB4V4PKL", "35000000000000", "02:00:00:00:00:01", "905550001234", "8990000000000", "serial-abc"}) {
            assertFalse(leak, all.toString().contains(leak));
        }
        assertTrue("the drops are counted: " + f.dropped(), f.dropped() >= 7);
    }

    @Test
    public void aCommandThatCouldNotBeReadIsSaidAndTheRestGoesOn() {
        Map<String, String> problems = new LinkedHashMap<>();
        problems.put("thermal", "it did not finish in time");
        problems.put("lshal", "could not start su: nope");
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(10, 0), problems), PortFixtures.app());
        assertTrue(f.section(PortFacts.REQUEST).contains("unread=thermal: it did not finish in time"));
        assertTrue(f.section(PortFacts.REQUEST).contains("unread=lshal: could not start su: nope"));
        assertEquals("SM8750", f.get(PortFacts.PHONE, "ro.soc.model"));
    }

    @Test
    public void theRequestsOwnLinesComeFirst() {
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(3, 0), null), PortFixtures.app(),
                Arrays.asList("kind=update", "reason=SDK 36"));
        assertEquals("update", f.get(PortFacts.REQUEST, "kind"));
        assertEquals(PortFacts.REQUEST, f.names().get(0));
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

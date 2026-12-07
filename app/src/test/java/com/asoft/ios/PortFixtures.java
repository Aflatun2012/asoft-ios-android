package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Answers shaped like a Galaxy S25 Ultra's, for the port request's tests. The thermal zones, the HAL lines, the manifests'
 * pieces, the init services, the files and the network interfaces are what the commands printed on one (2026-12-03); the
 * build's names and numbers are made up, and one Bluetooth headset is added to the input devices. A fake root gives each
 * command its answer by the command's id.
 */
final class PortFixtures {
    private PortFixtures() {
    }

    /** A root that answers each command of PortProbe.COMMANDS with the lines in @answers (by command id); others: nothing. */
    static PortProbe.Root root(Map<String, List<String>> answers, Map<String, String> problems) {
        Map<String, String> idOf = new LinkedHashMap<>();
        for (Map.Entry<String, String> c : PortProbe.COMMANDS.entrySet()) {
            idOf.put(c.getValue(), c.getKey());
        }
        return command -> {
            String id = idOf.get(command);
            if (id == null) {
                throw new AssertionError("a command that is not in PortProbe.COMMANDS: " + command);
            }
            List<String> lines = answers.get(id);
            return new PortProbe.Out(lines == null ? new ArrayList<String>() : lines, problems == null ? null : problems.get(id));
        };
    }

    static PortProbe.App app() {
        PortProbe.App a = new PortProbe.App();
        a.appVersion = "0.1.7-dev (9)";
        a.managers.add("me.weishu.kernelsu 12345");
        a.suFiles.add("/system/bin/su");
        HostedSelftest.Result r = new HostedSelftest.Result();
        r.started = true;
        r.pageSize = 4096;
        r.userVaBits = 39;
        r.pac = "yes, keys shared across fork and threads, per-thread key control";
        r.memfdExec = "yes";
        r.seccomp = "yes";
        r.taskFactoryStarted = true;
        r.verdict = HostedSelftest.VERDICT_OK;
        r.rawStatus = 0;
        a.selftest = r;
        return a;
    }

    static List<String> lines(String... l) {
        return new ArrayList<>(Arrays.asList(l));
    }

    // ---- the pieces of an S25-shaped answer ----

    static List<String> props() {
        return lines("ro.product.model=SM-S938B", "ro.product.device=pa3q", "ro.product.name=pa3qxxx",
                "ro.product.manufacturer=samsung", "ro.product.brand=samsung", "ro.product.board=sun", "ro.board.platform=sun",
                "ro.hardware=qcom", "ro.soc.manufacturer=QTI", "ro.soc.model=SM8750", "ro.build.version.release=17",
                "ro.build.version.sdk=37", "ro.build.fingerprint=samsung/pa3qxxx/pa3q:17/CP2A.250805.001/S938BXXSDDZJ1:user/release-keys",
                "ro.product.cpu.abilist=arm64-v8a", "ro.hardware.egl=adreno", "ro.hardware.vulkan=adreno");
    }

    /** The S25's 68 zone names, in the order grep prints them (by the zone's number as text). */
    static final String[] ZONES = {
        "aoss-0", "cpu-0-0-0", "cpu-0-4-1", "cpu-0-5-0", "cpu-0-5-1", "cpuss-0-0", "cpuss-0-1", "aoss-1", "cpu-1-0-0", "cpu-1-0-1",
        "cpu-1-1-0", "cpu-1-1-1", "cpu-0-0-1", "cpuss-1-0", "cpuss-1-1", "aoss-2", "gpuss-0", "gpuss-1", "gpuss-2", "gpuss-3",
        "gpuss-4", "gpuss-5", "gpuss-6", "cpu-0-1-0", "gpuss-7", "mdmss-0", "mdmss-1", "mdmss-2", "mdmss-3", "camera-0", "camera-1",
        "video", "aoss-3", "nsphvx-0", "cpu-0-1-1", "nsphvx-1", "nsphvx-2", "nsphmx-0", "nsphmx-1", "nsphmx-2", "nsphmx-3", "ddr",
        "pm8550-bcl-lvl0", "pm8550-bcl-lvl1", "pm8550-bcl-lvl2", "cpu-0-2-0", "pm8550ve_f_tz", "pmr735d_tz", "sys-therm-5",
        "sys-therm-0", "pm8550ve_g_tz", "pm8550ve_i_tz", "pm8550vs_j_tz", "pm8550_tz", "pm8550ve_d_tz", "ac", "cpu-0-2-1", "battery",
        "sdr0_pa", "sdr0", "mmw_ific0", "mmw0", "mmw1", "mmw2", "mmw3", "cpu-0-3-0", "cpu-0-3-1", "cpu-0-4-0",
    };

    /** The first @n zones as the "thermal" command prints them: every zone's type, then the trip temperatures. */
    static List<String> thermal(int n) {
        List<String> types = new ArrayList<>();
        List<String> trips = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String name = i < ZONES.length ? ZONES[i] : "sensor-" + i + "-usr";
            types.add("thermal_zone" + i + "/type:" + name);
            int[] t = name.startsWith("cpu-") ? new int[] {135000, 105000, 118000, 120000, 125000}
                    : name.startsWith("gpuss-") ? new int[] {135000, 105000, 105000, 125000}
                    : name.startsWith("mdmss-") ? new int[] {135000, 135000, 102000, 105000, 125000}
                    : name.startsWith("aoss-") || name.startsWith("cpuss-") || name.equals("ddr") ? new int[] {135000, 125000}
                    : name.equals("battery") ? new int[] {-273000} : new int[0];
            for (int k = 0; k < t.length; k++) {
                trips.add("thermal_zone" + i + "/trip_point_" + k + "_temp:" + t[k]);
            }
        }
        types.addAll(trips);
        return types;
    }

    static List<String> getevent() {
        return lines(
                "add device 1: /dev/input/event7",
                "  name:     \"sec_touchscreen\"",
                "  events:",
                "    KEY (0001): BTN_TOUCH             BTN_TOOL_FINGER       ",
                "    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0",
                "                ABS_MT_POSITION_X     : value 0, min 0, max 1439, fuzz 0, flat 0, resolution 0",
                "                ABS_MT_POSITION_Y     : value 0, min 0, max 3119, fuzz 0, flat 0, resolution 0",
                "  input props:",
                "    INPUT_PROP_DIRECT",
                "add device 2: /dev/input/event2",
                "  name:     \"gpio-keys\"",
                "  events:",
                "    KEY (0001): KEY_VOLUMEUP          ",
                "  input props:",
                "    <none>",
                "add device 3: /dev/input/event1",
                "  name:     \"pmic_pwrkey\"",
                "  events:",
                "    KEY (0001): KEY_POWER             ",
                "add device 4: /dev/input/event0",
                "  name:     \"pmic_resin\"",
                "  events:",
                "    KEY (0001): KEY_VOLUMEDOWN       ",
                "add device 5: /dev/input/event8",
                "  name:     \"sec_e-pen\"",
                "  events:",
                "    KEY (0001): BTN_TOOL_PEN          BTN_TOUCH",
                "    ABS (0003): ABS_X                 ABS_Y                 ABS_PRESSURE",
                "add device 6: /dev/input/event5",
                "  name:     \"als_rear\"",
                "  events:",
                "    REL (0002): REL_X                 REL_RX                REL_RY                REL_RZ               ",
                "                REL_MISC             ",
                "add device 7: /dev/input/event6",
                "  name:     \"sec_vibrator_inputff\"",
                "  events:",
                "    FF  (0015): FF_PERIODIC           FF_SINE               FF_CUSTOM             FF_GAIN              ",
                "  input props:",
                "    <none>",
                "add device 8: /dev/input/event12",
                "  name:     \"Sam's earbuds (AVRCP)\"",
                "  events:",
                "    KEY (0001): KEY_PLAYCD            KEY_VOLUMEUP          KEY_VOLUMEDOWN",
                "@@bus",
                "I: Bus=0018 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"sec_touchscreen\"",
                "I: Bus=0019 Vendor=0001 Product=0001 Version=0100",
                "N: Name=\"gpio-keys\"",
                "I: Bus=0000 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"pmic_pwrkey\"",
                "I: Bus=0000 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"pmic_resin\"",
                "I: Bus=0018 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"sec_e-pen\"",
                "I: Bus=0000 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"als_rear\"",
                "I: Bus=0018 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"sec_vibrator_inputff\"",
                "I: Bus=0005 Vendor=0075 Product=a001 Version=0100",
                "N: Name=\"Sam's earbuds (AVRCP)\"");
    }

    static List<String> display() {
        return lines(
                "    DisplayDeviceInfo{\"Built-in Screen\": uniqueId=\"local:4630946726384934658\", 1440 x 3120, modeId 3, "
                        + "renderFrameRate 120.00001, defaultModeId 3, supportedModes [{id=1, width=1440, height=3120, fps=60.000004, "
                        + "vsync=60.000004, alternativeRefreshRates=[]}, {id=3, width=1440, height=3120, fps=120.00001, vsync=120.00001, "
                        + "alternativeRefreshRates=[60.000004]}, {id=4, width=1080, height=2340, fps=120.00001, vsync=120.00001}, "
                        + "{id=5, width=1080, height=2340, fps=60.000004}], colorMode 0, supportedColorModes [0, 9], "
                        + "HdrCapabilities null, "
                        + "allmSupported false, gameContentTypeSupported false, density 640, 505.0 x 505.0 dpi, appVsyncOff "
                        + "2000000, presDeadline 11111111, touch INTERNAL, rotation 0, type INTERNAL, address {port=0, "
                        + "model=1234567890123}, deviceProductInfo ProductInfo{name=, manufacturerPnpId=SDC}, state ON, "
                        + "FLAG_DEFAULT_DISPLAY, FLAG_ROTATES_WITH_CONTENT, FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS}",
                "    DisplayDeviceInfo{\"Overlay #1\": uniqueId=\"overlay:1\", 1280 x 720, modeId 5, supportedModes [{id=5, "
                        + "width=1280, height=720, fps=60.0}], density 213, 213.0 x 213.0 dpi, touch VIRTUAL, type OVERLAY}");
    }

    static List<String> gpu() {
        return lines("/dev/kgsl-3d0", "/dev/udmabuf", "@@values", "gpu_model:Adreno830", "gpu_chipid:0x44050a31");
    }

    /** The "hal" command's three parts: the service manager's lines, lshal's, and the pieces of the manifests. */
    static List<String> hal() {
        return lines(
                "48\tandroid.hardware.bluetooth.IBluetoothHci/default: [android.hardware.bluetooth.IBluetoothHci]",
                "50\tandroid.hardware.camera.provider.ICameraProvider/external/0: [android.hardware.camera.provider.ICameraProvider]",
                "51\tandroid.hardware.camera.provider.ICameraProvider/internal/0: [android.hardware.camera.provider.ICameraProvider]",
                "57\tandroid.hardware.graphics.composer3.IComposer/default: [android.hardware.graphics.composer3.IComposer]",
                "98\tvendor.qti.hardware.wifi.supplicant.ISupplicantVendor/default: [vendor.qti.hardware.wifi.supplicant.ISupplicantVendor]",
                "@@hidl",
                "@@vintf",
                "<manifest version=\"8.0\" type=\"device\">",
                "    <hal format=\"aidl\">",
                "        <name>android.hardware.camera.provider</name>",
                "        <fqname>ICameraProvider/external/0</fqname>",
                "    </hal>",
                "</manifest>",
                "<manifest version=\"8.0\" type=\"device\">",
                "    <hal format=\"aidl\">",
                "        <name>android.hardware.wifi.supplicant</name>",
                "        <version>3</version>",
                "        <fqname>ISupplicant/default</fqname>",
                "    </hal>",
                "</manifest>",
                "<manifest version=\"8.0\" type=\"device\">",
                "    <hal format=\"aidl\">",
                "        <name>android.hardware.bluetooth</name>",
                "        <fqname>IBluetoothHci/default</fqname>",
                "    </hal>",
                "</manifest>",
                "<manifest version=\"8.0\" type=\"device\">",
                "    <hal format=\"aidl\">",
                "        <name>android.hardware.graphics.composer3</name>",
                "        <version>3</version>",
                "        <fqname>IComposer/default</fqname>",
                "    </hal>",
                "    <hal format=\"aidl\">",
                "        <name>vendor.qti.hardware.display.aiqe</name>",
                "        <version>3</version>",
                "        <fqname>IDisplayAiqe/default</fqname>",
                "    </hal>",
                "<manifest version=\"8.0\" type=\"device\">",
                "    <hal format=\"aidl\">",
                "        <name>android.hardware.camera.provider</name>",
                "        <version>3</version>",
                "        <fqname>ICameraProvider/internal/0</fqname>",
                "    </hal>",
                "</manifest>");
    }

    static List<String> init() {
        return lines("[init.svc.perf2-hal-1-0]: [running]",
                "[init.svc.perfetto_persistent_sysui_tracing_for_bugreport]: [stopped]",
                "[init.svc.perfmond]: [running]",
                "[init.svc.perfsdkserver]: [running]",
                "[init.svc.traced_perf]: [stopped]",
                "[init.svc.vendor.perfservice]: [running]",
                "[init.svc.vendor.qti.hardware.display.composer]: [running]",
                "[init.svc.zygote]: [stopped]",
                "[init.svc.zygote_next]: [running]");
    }

    /** Every file of PortProbe.NODES as the S25 answered: the name with the * came back as the one that is there. */
    static List<String> nodes() {
        List<String> missing = Arrays.asList("/sys/class/power_supply/battery/cycle_count",
                "/sys/class/power_supply/battery/charge_control_limit", "/sys/class/power_supply/bms/charge_cap", "/dev/softdog");
        List<String> l = new ArrayList<>();
        for (String n : PortProbe.NODES) {
            l.add(n.replace("tsp*", "tsp") + "=" + (missing.contains(n) ? "no" : "yes"));
        }
        return l;
    }

    static List<String> net() {
        return lines("dummy0", "epdg0", "epdg1", "ifb0", "ip6tnl0", "lo", "p2p0", "rmnet_data0", "rmnet_data1", "rmnet_ipa0", "sit0",
                "wifi-aware0", "wlan0");
    }

    /** What the fake phone answers for the S25-shaped fixture, with the first @thermal thermal zones. */
    static Map<String, List<String>> s25Answers(int thermal) {
        Map<String, List<String>> a = new LinkedHashMap<>();
        a.put("props", props());
        a.put("kernel", lines("6.6.30-android15-8-31026706-abS938BXXSDDZJ1"));
        a.put("selinux", lines("Enforcing"));
        a.put("su", lines("12345:KernelSU"));
        a.put("cpufreq", lines(
                "/sys/devices/system/cpu/cpufreq/policy0/related_cpus:0 1 2 3 4 5",
                "/sys/devices/system/cpu/cpufreq/policy6/related_cpus:6 7",
                "/sys/devices/system/cpu/cpufreq/policy0/cpuinfo_min_freq:384000",
                "/sys/devices/system/cpu/cpufreq/policy6/cpuinfo_min_freq:1017600",
                "/sys/devices/system/cpu/cpufreq/policy0/cpuinfo_max_freq:3532800",
                "/sys/devices/system/cpu/cpufreq/policy6/cpuinfo_max_freq:4608000"));
        a.put("thermal", thermal(thermal));
        a.put("input", getevent());
        a.put("backlight", lines("/sys/class/backlight/panel0-backlight/max_brightness:51000"));
        a.put("gpu", gpu());
        a.put("display", display());
        a.put("hal", hal());
        a.put("init", init());
        a.put("nodes", nodes());
        a.put("qrtr", lines("1", "@@nodes", "qrtr-tun"));
        a.put("wifi", net());
        return a;
    }

    static PortFacts s25Facts() {
        return PortProbe.collect(root(s25Answers(ZONES.length), null), app());
    }

    /**
     * Facts far larger than a phone gives (the reading itself stops at a number of lines in every section), each line
     * different so that they do not pack: for the cut levels.
     */
    static PortFacts large(long seed) {
        Random r = new Random(seed);
        PortFacts f = s25Facts();
        List<String> z = lines("zones=700");
        for (int i = 0; i < 700; i++) {
            z.add("zone" + (i % 17) + "-" + word(r, 8) + "-usr trips=" + (90 + r.nextInt(40)) + "," + (131 + r.nextInt(9)));
        }
        f = f.with(PortFacts.THERMAL, z);
        List<String> s = new ArrayList<>(f.section(PortFacts.INIT));
        for (int i = 0; i < 400; i++) {
            s.add("vendor.perf-" + word(r, 8) + "=" + (i % 7 == 0 ? "running" : "stopped"));
        }
        f = f.with(PortFacts.INIT, s);
        List<String> h = new ArrayList<>(f.section(PortFacts.HAL));
        for (int i = 0; i < 300; i++) {
            h.add("declared=aidl android.hardware.camera.provider.ICameraProvider/" + word(r, 7) + "/" + i);
        }
        f = f.with(PortFacts.HAL, h);
        List<String> n = new ArrayList<>(f.section(PortFacts.NODES));
        for (int i = 0; i < 300; i++) {
            n.add("/sys/class/sec/tsp" + word(r, 7) + "/enabled=" + (i % 9 == 0 ? "yes" : "no"));
        }
        f = f.with(PortFacts.NODES, n);
        List<String> d = new ArrayList<>();
        for (String l : f.section(PortFacts.DISPLAY)) {
            if (l.startsWith("panel_modes=")) {
                StringBuilder b = new StringBuilder(l);
                for (int i = 0; i < 200; i++) {
                    b.append(',').append(600 + r.nextInt(900)).append('x').append(1500 + r.nextInt(900)).append('@').append(24 + r.nextInt(97));
                }
                d.add(b.toString());
            } else {
                d.add(l);
            }
        }
        return f.with(PortFacts.DISPLAY, d);
    }

    /** @n letters and digits that never make a word of the filter or a long run of digits. */
    private static String word(Random r, int n) {
        String letters = "bfghjklnopqrtvwxyz2345";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(letters.charAt(r.nextInt(letters.length())));
        }
        return b.toString();
    }
}

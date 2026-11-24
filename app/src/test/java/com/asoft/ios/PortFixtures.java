package com.asoft.ios;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Answers shaped like a Galaxy S25 Ultra's, for the port request's tests. They are made up from what the commands print, not
 * read from a phone (the request has not run on one): the numbers of lines and the kinds of names are what a Snapdragon
 * 8 Elite phone has, so a fixture is about the size of a real one. A fake root gives each command its answer by the command's id.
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

    static List<String> thermal(int n) {
        List<String> z = new ArrayList<>();
        for (int c = 0; c < 8; c++) {
            for (int k = 0; k < 3; k++) {
                z.add("cpu-" + c + "-" + k + "-usr");
            }
        }
        for (int i = 0; i < 4; i++) {
            z.add("cpuss-" + i + "-usr");
        }
        for (int i = 0; i < 8; i++) {
            z.add("gpuss-" + i + "-usr");
        }
        for (int i = 0; i < 6; i++) {
            z.add("nspss-" + i + "-usr");
            z.add("camera-" + i + "-usr");
        }
        for (int i = 0; i < 3; i++) {
            z.add("aoss" + i + "-usr");
            z.add("pm8750-bcl-lvl" + i);
            z.add("pmih010x-bcl-lvl" + i);
        }
        z.addAll(Arrays.asList("ddr-usr", "video-usr", "mdmss-0-usr", "mdmss-1-usr", "quiet-therm", "xo-therm", "sec-ap-thermistor",
                "sdr0-pa0", "sdr1-pa0", "mmw-pa1", "battery", "usb-therm", "wlan-therm", "pa-therm0", "pa-therm1"));
        for (int i = 0; z.size() < n; i++) {
            z.add("sensor-" + i + "-usr");
        }
        return z.subList(0, Math.min(n, z.size()));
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
                "    KEY (0001): KEY_VOLUMEDOWN        KEY_VOLUMEUP          ",
                "  input props:",
                "    <none>",
                "add device 3: /dev/input/event1",
                "  name:     \"pmic_pwrkey\"",
                "  events:",
                "    KEY (0001): KEY_POWER             ",
                "add device 4: /dev/input/event8",
                "  name:     \"sec_e-pen\"",
                "  events:",
                "    KEY (0001): BTN_TOOL_PEN          BTN_TOUCH",
                "    ABS (0003): ABS_X                 ABS_Y                 ABS_PRESSURE",
                "add device 5: /dev/input/event5",
                "  name:     \"als_rear\"",
                "  events:",
                "    REL (0002): REL_X",
                "add device 6: /dev/input/event12",
                "  name:     \"Sam's earbuds (AVRCP)\"",
                "  events:",
                "    KEY (0001): KEY_PLAYCD            KEY_VOLUMEUP          KEY_VOLUMEDOWN",
                "@@bus",
                "I: Bus=0019 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"sec_touchscreen\"",
                "I: Bus=0019 Vendor=0001 Product=0001 Version=0100",
                "N: Name=\"gpio-keys\"",
                "I: Bus=0019 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"pmic_pwrkey\"",
                "I: Bus=0000 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"sec_e-pen\"",
                "I: Bus=0019 Vendor=0000 Product=0000 Version=0000",
                "N: Name=\"als_rear\"",
                "I: Bus=0005 Vendor=0075 Product=a001 Version=0100",
                "N: Name=\"Sam's earbuds (AVRCP)\"");
    }

    static List<String> display() {
        return lines(
                "    DisplayDeviceInfo{\"Built-in Screen\": uniqueId=\"local:4630946726384934658\", 1440 x 3120, modeId 3, "
                        + "renderFrameRate 120.0, defaultModeId 3, supportedModes [{id=1, width=1440, height=3120, fps=60.0, "
                        + "vsync=60.0, alternativeRefreshRates=[]}, {id=3, width=1440, height=3120, fps=120.0, vsync=120.0, "
                        + "alternativeRefreshRates=[60.0]}], colorMode 0, supportedColorModes [0, 9], HdrCapabilities null, "
                        + "allmSupported false, gameContentTypeSupported false, density 640, 505.0 x 505.0 dpi, appVsyncOff "
                        + "2000000, presDeadline 11111111, touch INTERNAL, rotation 0, type INTERNAL, address {port=0, "
                        + "model=1234567890123}, deviceProductInfo ProductInfo{name=, manufacturerPnpId=SDC}, state ON, "
                        + "FLAG_DEFAULT_DISPLAY, FLAG_ROTATES_WITH_CONTENT, FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS}",
                "    DisplayDeviceInfo{\"Overlay #1\": uniqueId=\"overlay:1\", 1280 x 720, modeId 5, supportedModes [{id=5, "
                        + "width=1280, height=720, fps=60.0}], density 213, 213.0 x 213.0 dpi, touch VIRTUAL, type OVERLAY}");
    }

    static List<String> gpu() {
        return lines("/dev/kgsl-3d0", "/dev/udmabuf", "@@values", "/sys/class/kgsl/kgsl-3d0/gpu_model:Adreno830",
                "/sys/class/kgsl/kgsl-3d0/gpu_chipid:0x44050a31", "@@files", "gpu_model", "gpuclk", "gpu_chipid", "max_gpuclk",
                "thermal_pwrlevel", "devfreq");
    }

    static List<String> serviceList(int extra) {
        List<String> l = lines("Found 201 services:",
                "0\tsensorservice: [android.gui.SensorServer]",
                "1\tactivity: [android.app.IActivityManager]",
                "2\twifi: [android.net.wifi.IWifiManager]",
                "3\tandroid.hardware.bluetooth.IBluetoothHci/default: [android.hardware.bluetooth.IBluetoothHci]",
                "4\tandroid.hardware.graphics.composer3.IComposer/default: [android.hardware.graphics.composer3.IComposer]",
                "5\tandroid.hardware.audio.core.IModule/default: [android.hardware.audio.core.IModule]",
                "6\tandroid.hardware.wifi.supplicant.ISupplicant/default: [android.hardware.wifi.supplicant.ISupplicant]",
                "7\tandroid.hardware.radio.data.IRadioData/slot1: [android.hardware.radio.data.IRadioData]",
                "8\tvendor.qti.hardware.display.composer.IQtiComposer/default: [vendor.qti.hardware.display.composer.IQtiComposer]",
                "9\tandroid.hardware.power.IPower/default: [android.hardware.power.IPower]",
                "10\tandroid.hardware.vibrator.IVibrator/default: [android.hardware.vibrator.IVibrator]",
                "11\tvendor.samsung.hardware.vibrator.ISehVibrator/default: [vendor.samsung.hardware.vibrator.ISehVibrator]");
        for (int i = 0; i < extra; i++) {
            l.add((20 + i) + "\tandroid.hardware.sensors" + i + ".ISensors/default: [android.hardware.sensors" + i + ".ISensors]");
        }
        return l;
    }

    static List<String> lshal() {
        return lines("All HIDL services:",
                "R Interface                                                         Transport Arch Thread Use Server Clients",
                "N android.hardware.audio@7.1::IDevicesFactory/default               hwbinder  64   0/1        781    1042 1888",
                "N android.hardware.bluetooth@1.1::IBluetoothHci/default             hwbinder  64   0/1        802",
                "N vendor.qti.hardware.display.allocator@4.0::IQtiAllocator/default  hwbinder  64   0/1        640",
                "All AIDL services:",
                "R android.hardware.graphics.composer3.IComposer/default             0/1        1012");
    }

    /** What the fake phone answers for the S25-shaped fixture: @thermal zones, @extra more services. */
    static Map<String, List<String>> s25Answers(int thermal, int extra) {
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
        a.put("services", serviceList(extra));
        a.put("lshal", lshal());
        a.put("qrtr", lines("1", "@@nodes", "qrtr-tun"));
        a.put("power", lines("battery", "usb", "wireless", "bms", "dc", "main", "hid-aa:bb:cc:dd:ee:ff-battery"));
        return a;
    }

    static PortFacts s25Facts() {
        return PortProbe.collect(root(s25Answers(110, 0), null), app());
    }

    /** A phone with far more names than any real one, each different (they do not pack): for the cut levels. */
    static PortFacts large(long seed) {
        Random r = new Random(seed);
        Map<String, List<String>> a = s25Answers(110, 0);
        List<String> z = new ArrayList<>();
        for (int i = 0; i < 700; i++) {
            z.add("zone" + (i % 17) + "-" + Long.toString(r.nextLong() & 0xffffffffffL, 36) + "-usr");
        }
        a.put("thermal", z);
        List<String> s = new ArrayList<>(serviceList(0));
        for (int i = 0; i < 900; i++) {
            String name = "vendor.fake" + Long.toString(r.nextLong() & 0xffffffffL, 36) + ".hardware." + (i % 5 == 0 ? "wifi" : "thing")
                    + Long.toString(r.nextLong() & 0xfffffffL, 36) + ".IFoo/default";
            s.add((100 + i) + "\t" + name + ": [" + name + "]");
        }
        a.put("services", s);
        List<String> p = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            p.add("supply-" + Long.toString(r.nextLong() & 0xffffffffL, 36));
        }
        a.put("power", p);
        return PortProbe.collect(root(a, null), app());
    }
}

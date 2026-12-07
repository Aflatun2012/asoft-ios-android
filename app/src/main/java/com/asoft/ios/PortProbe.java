package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a port request reads from the phone, and how it is read. Each fact has one read-only command text (below) that the
 * app runs as root through {@link Root}; the lines it prints are turned into facts here, and every line goes through
 * {@link PortFilter} on its way into {@link PortFacts}. Only what a port file is written from is read: the thermal zones (their
 * kinds and trip temperatures), the input devices and the keys a port names, the panel, the GPU, the four HAL interfaces the
 * engine talks to, the init services the way back restarts, whether a fixed list of system files is there (never what is in
 * them), QRTR and the Wi-Fi interface's name. The commands name what they read: properties one by one, or the init services'
 * states through a pattern that lets nothing else out ({@link #INIT_WORDS}); never a bare listing. They write nothing, and none
 * of them touches a serial, an IMEI, a phone number, a SIM or an account, an address, a Wi-Fi name, the location, the apps or
 * any file under /data (PortProbeTest checks the texts). The parsers are pure; the app runs the commands in PortRequestFlow.
 * Covered by PortProbeTest.
 */
final class PortProbe {
    private PortProbe() {
    }

    /** What one command gave: its lines, or why it could not be read (the reason is one line). */
    static final class Out {
        final List<String> lines;
        final String problem;

        Out(List<String> lines, String problem) {
            this.lines = lines;
            this.problem = problem;
        }
    }

    /** Runs a command text as root; the app's is PortRequestFlow's, a test's is a table of answers. */
    interface Root {
        Out run(String command);
    }

    /** What the app knows by itself, without root. */
    static final class App {
        String appVersion = "";
        /** "package versionName" of the root manager apps installed (RootDetect.MANAGER_APPS). */
        final List<String> managers = new ArrayList<>();
        /** Paths of an su file that RootDetect found. */
        final List<String> suFiles = new ArrayList<>();
        /** The engine's own check of the phone (the one the start without root runs); null when it could not be run. */
        HostedSelftest.Result selftest;
    }

    // ---- the commands ----

    /** The properties that are read, by name. */
    static final String[] PROPS = {
        "ro.product.model", "ro.product.device", "ro.product.name", "ro.product.manufacturer", "ro.product.brand",
        "ro.product.board", "ro.board.platform", "ro.hardware", "ro.soc.manufacturer", "ro.soc.model",
        "ro.build.version.release", "ro.build.version.sdk", "ro.build.fingerprint", "ro.product.cpu.abilist",
        "ro.hardware.egl", "ro.hardware.vulkan",
    };

    /** The HAL interfaces the engine talks to: Wi-Fi's supplicant, Bluetooth's controller, the composer, the camera provider. */
    static final String HAL_INTERFACES = "ISupplicant|IBluetoothHci|IComposer|ICameraProvider";

    /** The packages of those interfaces, as a manifest names them (a pattern for grep and for the parser). */
    static final String HAL_PACKAGES = "android[.]hardware[.](wifi[.]supplicant|bluetooth|graphics[.]composer3?|camera[.]provider)";

    /** An init service is read when its name has one of these: the ones a port names for the way back. */
    static final String INIT_WORDS = "composer|zygote|perf";

    /**
     * The files and folders a port may name. Only whether each is there is read, never what is in it; a name with a * stands
     * for whatever is there under it.
     */
    static final String[] NODES = {
        "/sys/class/sec/sec-ap-thermistor/temperature",
        "/sys/class/power_supply/battery/lrp",
        "/sys/class/power_supply/battery/temp",
        "/sys/class/power_supply/battery/status",
        "/sys/class/power_supply/battery/capacity",
        "/sys/class/power_supply/battery/cycle_count",
        "/sys/class/power_supply/battery/battery_cycle",
        "/sys/class/power_supply/battery/siop_level",
        "/sys/class/power_supply/battery/charge_control_limit",
        "/sys/class/power_supply/bms/charge_cap",
        "/sys/class/power_supply/usb/online",
        "/sys/class/sec/tsp*/enabled",
        "/sys/devices/system/cpu/cpufreq_limit",
        "/sys/kernel/gpu/gpu_max_clock",
        "/sys/kernel/gpu/gpu_freq_table",
        "/sys/class/kgsl/kgsl-3d0/thermal_pwrlevel",
        "/sys/class/kgsl/kgsl-3d0/num_pwrlevels",
        "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
        "/sys/class/kgsl/kgsl-3d0/gpu_available_frequencies",
        "/dev/watchdog",
        "/dev/watchdog0",
        "/dev/softdog",
        "/dev/dma_heap/system",
        "/mnt/vendor/efs/bluetooth/bt_addr",
    };

    /** Command id to command text, in the order they run. */
    static final Map<String, String> COMMANDS = new LinkedHashMap<>();

    static {
        COMMANDS.put("props", "for p in " + String.join(" ", PROPS) + "; do echo \"$p=$(getprop $p)\"; done");
        COMMANDS.put("kernel", "uname -r");
        COMMANDS.put("selinux", "getenforce");
        COMMANDS.put("su", "su -v 2>&1 | head -n 1");
        COMMANDS.put("cpufreq", "(cd /sys/devices/system/cpu/cpufreq && grep -H . policy*/related_cpus policy*/cpuinfo_m[ai][nx]_freq) "
                + "2>/dev/null");
        COMMANDS.put("thermal", "(cd /sys/class/thermal && grep -H . thermal_zone*/type thermal_zone*/trip_point_*_temp) 2>/dev/null");
        COMMANDS.put("input", "getevent -pl 2>/dev/null | grep -v -E '^[[:space:]]*(id|location|uniq)'; echo @@bus; "
                + "grep -E '^(I|N): ' /proc/bus/input/devices 2>/dev/null");
        COMMANDS.put("backlight", "grep -H . /sys/class/backlight/*/max_brightness 2>/dev/null");
        COMMANDS.put("gpu", "ls -d /dev/kgsl-3d0 /dev/udmabuf 2>/dev/null; echo @@values; "
                + "(cd /sys/class/kgsl/kgsl-3d0 && grep -H . gpu_model *chip*) 2>/dev/null");
        COMMANDS.put("display", "dumpsys display | grep -E 'DisplayDeviceInfo|mSupportedModes|supportedModes'");
        // The services that are up now, then the ones the phone's manifests declare (a HAL that starts on demand is not up
        // until it is used). The manifests are the ones of this phone's variant; the variant's name is not printed.
        COMMANDS.put("hal", "service list 2>/dev/null | grep -E '" + HAL_INTERFACES + "'; echo @@hidl; "
                + "lshal list 2>/dev/null | grep -E '" + HAL_INTERFACES + "'; echo @@vintf; "
                + "v=$(getprop ro.boot.product.vendor.sku); o=$(getprop ro.boot.product.hardware.sku); "
                + "grep -h -B2 -A8 -E '.name." + HAL_PACKAGES + "./name.' "
                + "/vendor/etc/vintf/manifest.xml \"/vendor/etc/vintf/manifest_$v.xml\" /vendor/etc/vintf/manifest/*.xml "
                + "/odm/etc/vintf/manifest.xml \"/odm/etc/vintf/manifest_$o.xml\" /odm/etc/vintf/manifest/*.xml "
                + "/apex/*/etc/vintf/*.xml 2>/dev/null");
        COMMANDS.put("init", "getprop | grep -E '^\\[init\\.svc\\.[A-Za-z0-9._@-]*(" + INIT_WORDS + ")[A-Za-z0-9._@-]*\\]'");
        COMMANDS.put("nodes", "for n in " + String.join(" ", NODES) + "; do [ -e \"$n\" ] && echo \"$n=yes\" || echo \"$n=no\"; done");
        COMMANDS.put("qrtr", "grep -c -i qipcrtr /proc/net/protocols 2>/dev/null; echo @@nodes; ls /dev 2>/dev/null | grep -i qrtr");
        COMMANDS.put("wifi", "ls /sys/class/net 2>/dev/null");
    }

    // ---- reading the phone ----

    /** Runs every command through @root and @app's own facts, and gives the facts that passed the filter. */
    static PortFacts collect(Root root, App app) {
        return collect(root, app, new ArrayList<String>());
    }

    /** The same; @requestLines (what the request is for) are the first lines of the "request" section. */
    static PortFacts collect(Root root, App app, List<String> requestLines) {
        PortFacts f = new PortFacts();
        for (String l : requestLines) {
            f.add(PortFacts.REQUEST, l);
        }
        Map<String, Out> got = new LinkedHashMap<>();
        for (Map.Entry<String, String> c : COMMANDS.entrySet()) {
            Out o = root.run(c.getValue());
            got.put(c.getKey(), o == null ? new Out(new ArrayList<String>(), "no answer") : o);
        }
        for (Map.Entry<String, Out> e : got.entrySet()) {
            if (e.getValue().problem != null) {
                f.add(PortFacts.REQUEST, "unread=" + e.getKey() + ": " + e.getValue().problem);
            }
        }
        props(f, got.get("props").lines);
        one(f, PortFacts.PHONE, "kernel", got.get("kernel").lines);
        f.add(PortFacts.PHONE, "app=" + app.appVersion);
        host(f, app, got.get("selinux").lines);
        root(f, app, got.get("su").lines);
        cpufreq(f, got.get("cpufreq").lines);
        thermal(f, got.get("thermal").lines);
        input(f, got.get("input").lines);
        backlight(f, got.get("backlight").lines);
        display(f, got.get("display").lines);
        gpu(f, got.get("gpu").lines);
        hal(f, got.get("hal").lines);
        init(f, got.get("init").lines);
        nodes(f, got.get("nodes").lines);
        qrtr(f, got.get("qrtr").lines);
        wifi(f, got.get("wifi").lines);
        if (f.dropped() > 0) {
            // what the filter refused is not kept, only how many lines
            f.add(PortFacts.REQUEST, "filtered=" + f.dropped());
        }
        return f;
    }

    static void props(PortFacts f, List<String> lines) {
        for (String l : lines) {
            int eq = l.indexOf('=');
            if (eq > 0 && l.startsWith("ro.")) {
                f.add(PortFacts.PHONE, l.trim());
            }
        }
    }

    private static void one(PortFacts f, String section, String key, List<String> lines) {
        f.add(section, key + "=" + (lines.isEmpty() ? "" : lines.get(0).trim()));
    }

    /** The engine's check (page size, address bits, PAC ...), as the start without root reads it, and SELinux's mode. */
    static void host(PortFacts f, App app, List<String> selinux) {
        HostedSelftest.Result r = app.selftest;
        if (r == null) {
            f.add(PortFacts.HOST, "engine_check=not run");
        } else {
            f.add(PortFacts.HOST, "page=" + r.pageSize);
            f.add(PortFacts.HOST, "va_bits=" + r.userVaBits);
            f.add(PortFacts.HOST, "pac=" + (r.pac == null ? "unknown" : r.pac));
            f.add(PortFacts.HOST, "exec_memfd=" + (r.memfdExec == null ? "unknown" : r.memfdExec));
            f.add(PortFacts.HOST, "seccomp=" + (r.seccomp == null ? "unknown" : r.seccomp));
            f.add(PortFacts.HOST, "engine_check=" + (r.ok() ? "passed" : r.problem() == null ? "unknown" : "failed"));
        }
        f.add(PortFacts.HOST, "selinux=" + (selinux.isEmpty() ? "unknown" : selinux.get(0).trim()));
    }

    static void root(PortFacts f, App app, List<String> suVersion) {
        for (String m : app.managers) {
            f.add(PortFacts.ROOT, "manager_app=" + m);
        }
        if (app.managers.isEmpty()) {
            f.add(PortFacts.ROOT, "manager_app=none seen");
        }
        for (String s : app.suFiles) {
            f.add(PortFacts.ROOT, "su_file=" + s);
        }
        f.add(PortFacts.ROOT, "su_version=" + (suVersion.isEmpty() ? "unknown" : suVersion.get(0).trim()));
    }

    private static final Pattern POLICY = Pattern.compile("(?:^|/)policy(\\d+)/(related_cpus|cpuinfo_m[ai][nx]_freq):(.*)");
    private static final Pattern BACKLIGHT = Pattern.compile("/backlight/([^/]+)/max_brightness:(.*)");

    /** One line a cluster: "policy0 related_cpus=0 1 2 3 min=... max=..." from the "path:value" lines grep printed. */
    static void cpufreq(PortFacts f, List<String> lines) {
        Map<String, String[]> byPolicy = new LinkedHashMap<>();
        for (String l : lines) {
            Matcher m = POLICY.matcher(l);
            if (!m.find()) {
                continue;
            }
            String[] v = byPolicy.get(m.group(1));
            if (v == null) {
                v = new String[] {"", "", ""};
                byPolicy.put(m.group(1), v);
            }
            int at = m.group(2).equals("related_cpus") ? 0 : m.group(2).contains("min") ? 1 : 2;
            v[at] = m.group(3).trim();
        }
        for (Map.Entry<String, String[]> e : byPolicy.entrySet()) {
            f.add(PortFacts.CPU, "policy" + e.getKey() + " related_cpus=" + e.getValue()[0] + " min=" + e.getValue()[1] + " max="
                    + e.getValue()[2]);
        }
    }

    static void backlight(PortFacts f, List<String> lines) {
        for (String l : lines) {
            Matcher m = BACKLIGHT.matcher(l);
            if (m.find()) {
                f.add(PortFacts.DISPLAY, "backlight=" + m.group(1) + " max_brightness=" + m.group(2).trim());
            }
        }
    }

    /** The answer of the "qrtr" command: the count of the protocol's line, then the names of /dev's nodes. */
    static void qrtr(PortFacts f, List<String> lines) {
        boolean nodes = false;
        String count = "";
        for (String l : lines) {
            if (l.trim().equals("@@nodes")) {
                nodes = true;
            } else if (nodes) {
                f.add(PortFacts.RADIO, "qrtr_node=" + l.trim());
            } else if (count.isEmpty()) {
                count = l.trim();
            }
        }
        f.add(PortFacts.RADIO, "qrtr_protocol=" + (count.matches("[1-9][0-9]*") ? "yes" : count.equals("0") ? "no" : "unknown"));
    }

    // ---- thermal ----

    private static final Pattern ZONE = Pattern.compile("(?:^|/)thermal_zone(\\d+)/(type|trip_point_\\d+_temp):(.*)");
    /** No more lines of zones than this; the count of the rest is said. */
    static final int MAX_THERMAL = 120;

    /**
     * The thermal zones by kind. Zones whose names differ only in their numbers are one line, the numbers written as #, with
     * how many they are; a zone that is alone keeps its name. After it the trip temperatures the kernel has for them, in whole
     * degrees, each once: "cpu-#-#-# n=20 trips=105,118,120,125,135", "ddr trips=125,135". The first line is the count of all.
     */
    static void thermal(PortFacts f, List<String> lines) {
        Map<String, String> typeOf = new LinkedHashMap<>();
        Map<String, Set<Integer>> tripsOf = new LinkedHashMap<>();
        for (String l : lines) {
            Matcher m = ZONE.matcher(l.trim());
            if (!m.find()) {
                continue;
            }
            String value = m.group(3).trim();
            if (m.group(2).equals("type")) {
                if (!value.isEmpty()) {
                    typeOf.put(m.group(1), value);
                }
                continue;
            }
            try {
                long degrees = Math.round(Long.parseLong(value) / 1000.0);
                if (degrees > 0 && degrees < 200) {
                    Set<Integer> t = tripsOf.get(m.group(1));
                    if (t == null) {
                        t = new TreeSet<>();
                        tripsOf.put(m.group(1), t);
                    }
                    t.add((int) degrees);
                }
            } catch (NumberFormatException e) {
                // not a temperature
            }
        }
        if (typeOf.isEmpty()) {
            return;
        }
        Map<String, Integer> count = new LinkedHashMap<>();
        Map<String, String> first = new LinkedHashMap<>();
        Map<String, Set<Integer>> trips = new LinkedHashMap<>();
        for (Map.Entry<String, String> z : typeOf.entrySet()) {
            String kind = z.getValue().replaceAll("[0-9]+", "#");
            count.merge(kind, 1, Integer::sum);
            if (!first.containsKey(kind)) {
                first.put(kind, z.getValue());
                trips.put(kind, new TreeSet<Integer>());
            }
            Set<Integer> t = tripsOf.get(z.getKey());
            if (t != null) {
                trips.get(kind).addAll(t);
            }
        }
        f.add(PortFacts.THERMAL, "zones=" + typeOf.size());
        int n = 0;
        for (Map.Entry<String, Integer> k : count.entrySet()) {
            if (n++ >= MAX_THERMAL) {
                f.add(PortFacts.THERMAL, "more_kinds=" + (count.size() - MAX_THERMAL));
                break;
            }
            StringBuilder b = new StringBuilder(k.getValue() == 1 ? first.get(k.getKey()) : k.getKey() + " n=" + k.getValue());
            if (!trips.get(k.getKey()).isEmpty()) {
                b.append(" trips=");
                String sep = "";
                for (Integer t : trips.get(k.getKey())) {
                    b.append(sep).append(t);
                    sep = ",";
                }
            }
            f.add(PortFacts.THERMAL, b.toString());
        }
    }

    // ---- input ----

    /** What the mode looks for in an input device: the three keys, a touch panel's position, and a vibrator's effect. */
    static final String[] WANTED = {"KEY_VOLUMEUP", "KEY_VOLUMEDOWN", "KEY_POWER", "ABS_MT_POSITION_X", "FF_PERIODIC"};
    /** No more devices than this are listed. */
    static final int MAX_INPUT = 40;
    private static final Pattern EVENT_NAME = Pattern.compile("[A-Z][A-Z0-9_]{3,}");
    private static final Pattern DEVICE_NAME = Pattern.compile("^\\s*name:\\s*\"(.*)\"\\s*$");
    private static final Pattern BUS_LINE = Pattern.compile("^I: Bus=([0-9a-fA-F]+)\\b.*");
    private static final Pattern BUS_NAME = Pattern.compile("^N: Name=\"(.*)\"\\s*$");

    /**
     * The input devices of getevent's list: one line each, the device's name and then which of the wanted events it has (a
     * device with none is its name alone: a port names the light sensor and the touch panel by name). A device on the
     * Bluetooth or USB bus (a headset, a keyboard, a pad someone plugged in) is not listed, only counted: its name is
     * somebody's. The bus comes from the second part of the answer, after "@@bus".
     */
    static void input(PortFacts f, List<String> lines) {
        List<String> events = new ArrayList<>();
        List<String> bus = new ArrayList<>();
        boolean second = false;
        for (String l : lines) {
            if (l.trim().equals("@@bus")) {
                second = true;
            } else {
                (second ? bus : events).add(l);
            }
        }
        // names of devices on the Bluetooth (0005) or USB (0003) bus
        Set<String> outside = new LinkedHashSet<>();
        String busOf = null;
        for (String l : bus) {
            Matcher b = BUS_LINE.matcher(l);
            if (b.matches()) {
                busOf = b.group(1).replaceFirst("^0+", "");
                continue;
            }
            Matcher n = BUS_NAME.matcher(l);
            if (n.matches() && busOf != null && (busOf.equals("5") || busOf.equals("3"))) {
                outside.add(n.group(1));
            }
        }
        int listed = 0;
        int hidden = 0;
        int past = 0;
        String name = null;
        Set<String> seen = new LinkedHashSet<>();
        List<String[]> devices = new ArrayList<>();
        for (String l : events) {
            if (l.startsWith("add device")) {
                if (name != null) {
                    devices.add(new String[] {name, String.join(",", seen)});
                }
                name = "";
                seen = new LinkedHashSet<>();
                continue;
            }
            Matcher n = DEVICE_NAME.matcher(l);
            if (n.matches()) {
                name = n.group(1);
                continue;
            }
            if (name != null) {
                Matcher e = EVENT_NAME.matcher(l);
                while (e.find()) {
                    seen.add(e.group());
                }
            }
        }
        if (name != null) {
            devices.add(new String[] {name, String.join(",", seen)});
        }
        for (String[] d : devices) {
            if (outside.contains(d[0])) {
                hidden++;
                continue;
            }
            if (listed >= MAX_INPUT) {
                past++;
                continue;
            }
            Set<String> have = new LinkedHashSet<>(java.util.Arrays.asList(d[1].split(",")));
            StringBuilder b = new StringBuilder("device=\"").append(d[0].replace("\"", "'")).append('"');
            for (String w : WANTED) {
                if (have.contains(w)) {
                    b.append(' ').append(w);
                }
            }
            if (f.add(PortFacts.INPUT, b.toString())) {
                listed++;
            }
        }
        f.add(PortFacts.INPUT, "devices_listed=" + listed);
        f.add(PortFacts.INPUT, "devices_not_listed=" + hidden + " (bluetooth or usb)" + (past > 0 ? ", " + past + " more" : ""));
    }

    // ---- display ----

    private static final Pattern SIZE = Pattern.compile(",\\s*(\\d{3,5}) x (\\d{3,5}),");
    private static final Pattern DENSITY = Pattern.compile("\\bdensity (\\d{2,4})\\b");
    private static final Pattern MODE = Pattern.compile("width=(\\d{3,5}),\\s*height=(\\d{3,5}),\\s*(?:fps|refreshRate)=([0-9.]+)");

    /** A refresh rate as it is said: 120.00001 is 120, 59.94 stays. */
    static String rate(double fps) {
        long whole = Math.round(fps);
        if (Math.abs(fps - whole) < 0.01) {
            return String.valueOf(whole);
        }
        return String.format(Locale.ROOT, "%.2f", fps).replaceAll("0+$", "").replaceAll("[.]$", "");
    }

    /**
     * The panel from "dumpsys display": the built-in display's size, density and the modes it lists (size at refresh rate),
     * as numbers only. The display's unique id and the rest of the line are not kept.
     */
    static void display(PortFacts f, List<String> lines) {
        String size = null;
        String density = null;
        Set<String> modes = new LinkedHashSet<>();
        for (String l : lines) {
            if (!l.contains("DisplayDeviceInfo") || !l.contains("INTERNAL")) {
                continue;
            }
            Matcher s = SIZE.matcher(l);
            if (size == null && s.find()) {
                size = s.group(1) + "x" + s.group(2);
            }
            Matcher d = DENSITY.matcher(l);
            if (density == null && d.find()) {
                density = d.group(1);
            }
            Matcher m = MODE.matcher(l);
            while (m.find()) {
                try {
                    modes.add(m.group(1) + "x" + m.group(2) + "@" + rate(Double.parseDouble(m.group(3))));
                } catch (NumberFormatException e) {
                    // not a rate
                }
            }
        }
        if (size == null && modes.isEmpty()) {
            f.add(PortFacts.DISPLAY, "panel=not read");
            return;
        }
        f.add(PortFacts.DISPLAY, "panel_size=" + (size == null ? "unknown" : size));
        f.add(PortFacts.DISPLAY, "panel_density=" + (density == null ? "unknown" : density));
        f.add(PortFacts.DISPLAY, "panel_modes=" + String.join(",", modes));
    }

    // ---- GPU ----

    /** The GPU's device nodes, its model and chip number (two parts, split by the @@values line). */
    static void gpu(PortFacts f, List<String> lines) {
        int part = 0;
        boolean kgsl = false;
        boolean udmabuf = false;
        String model = "";
        List<String> more = new ArrayList<>();
        for (String l : lines) {
            String t = l.trim();
            if (t.equals("@@values")) {
                part = 1;
            } else if (t.startsWith("@@")) {
                part = 2;
            } else if (part == 0) {
                kgsl |= t.equals("/dev/kgsl-3d0");
                udmabuf |= t.equals("/dev/udmabuf");
            } else if (part == 1) {
                int colon = t.lastIndexOf(':');
                String path = colon < 0 ? t : t.substring(0, colon);
                String value = colon < 0 ? "" : t.substring(colon + 1).trim();
                if (path.endsWith("gpu_model")) {
                    model = value;
                } else if (path.contains("chip")) {
                    more.add("gpu_chip=" + value);
                }
            }
        }
        f.add(PortFacts.GPU, "kgsl_node=" + (kgsl ? "yes" : "no"));
        f.add(PortFacts.GPU, "gpu_model=" + model);
        for (String l : more) {
            f.add(PortFacts.GPU, l);
        }
        f.add(PortFacts.GPU, "udmabuf=" + (udmabuf ? "yes" : "no"));
    }

    // ---- the HAL interfaces ----

    private static final Pattern SERVICE_LINE = Pattern.compile("^\\s*\\d+\\s+([^:\\s]+):.*");
    private static final Pattern HAL_TOKEN = Pattern.compile(
            "[A-Za-z0-9_.]+@[0-9.]+::[A-Za-z0-9_]+/[A-Za-z0-9_./]+|[A-Za-z0-9_.]+\\.I[A-Za-z0-9_]+/[A-Za-z0-9_./]+");
    private static final Pattern WANTED_INTERFACE = Pattern.compile("(?:^|[.:])(?:" + HAL_INTERFACES + ")/");
    private static final Pattern WANTED_PACKAGE = Pattern.compile(HAL_PACKAGES);
    private static final Pattern MANIFEST_TAG = Pattern.compile(
            "<hal(?:\\s[^>]*)?>|</hal>|<interface>|</interface>|<(name|version|fqname|instance)>\\s*([^<]*?)\\s*</\\1>");
    private static final Pattern HAL_FORMAT = Pattern.compile("format=\"([a-z]+)\"");
    /** No more HAL lines than this. */
    static final int MAX_HAL = 40;

    /** True for the name of one of the interfaces the engine talks to (HAL_INTERFACES), AIDL's or HIDL's. */
    static boolean wantedHal(String name) {
        return WANTED_INTERFACE.matcher(name).find();
    }

    /**
     * Which of the engine's HAL interfaces this phone has, by name only: "registered=" for one that is up now (the service
     * manager's list, and lshal's for HIDL), "declared=aidl ..." or "declared=hidl ..." for one the phone's manifests name. The
     * answer has three parts, split by the @@hidl and @@vintf lines; whatever is not one of the interfaces is not kept.
     */
    static void hal(PortFacts f, List<String> lines) {
        Set<String> registered = new TreeSet<>();
        Set<String> declared = new TreeSet<>();
        int part = 0;
        // the manifest's <hal> that is being read
        String format = null;
        String pkg = null;
        String version = null;
        String iface = null;
        boolean inInterface = false;
        for (String l : lines) {
            String t = l.trim();
            if (t.equals("@@hidl")) {
                part = 1;
            } else if (t.equals("@@vintf")) {
                part = 2;
            } else if (part == 0) {
                Matcher m = SERVICE_LINE.matcher(l);
                if (m.matches() && wantedHal(m.group(1))) {
                    registered.add(m.group(1));
                }
            } else if (part == 1) {
                Matcher m = HAL_TOKEN.matcher(l);
                while (m.find()) {
                    if (wantedHal(m.group())) {
                        registered.add(m.group());
                    }
                }
            } else {
                Matcher m = MANIFEST_TAG.matcher(t);
                while (m.find()) {
                    String tag = m.group();
                    if (tag.startsWith("<hal")) {
                        Matcher fm = HAL_FORMAT.matcher(tag);
                        format = fm.find() ? fm.group(1) : "hidl";
                        pkg = null;
                        version = null;
                        iface = null;
                        inInterface = false;
                    } else if (tag.equals("</hal>")) {
                        format = null;
                    } else if (tag.equals("<interface>")) {
                        inInterface = true;
                        iface = null;
                    } else if (tag.equals("</interface>")) {
                        inInterface = false;
                    } else if (format != null) {
                        String value = m.group(2);
                        String name = null;
                        if (m.group(1).equals("name")) {
                            if (inInterface) {
                                iface = value;
                            } else {
                                pkg = value;
                            }
                        } else if (m.group(1).equals("version")) {
                            version = value;
                        } else if (pkg == null) {
                            continue;
                        } else if (m.group(1).equals("fqname")) {
                            // AIDL: "IComposer/default"; HIDL: "@1.1::IBluetoothHci/default"
                            name = pkg + (value.startsWith("@") ? "" : ".") + value;
                        } else if (inInterface && iface != null) {
                            name = format.equals("aidl") ? pkg + "." + iface + "/" + value
                                    : pkg + "@" + (version == null ? "?" : version) + "::" + iface + "/" + value;
                        }
                        if (name != null && WANTED_PACKAGE.matcher(pkg).matches() && wantedHal(name)) {
                            declared.add(format + " " + name);
                        }
                    }
                }
            }
        }
        int n = 0;
        for (String r : registered) {
            if (n++ < MAX_HAL) {
                f.add(PortFacts.HAL, "registered=" + r);
            }
        }
        for (String d : declared) {
            if (n++ < MAX_HAL) {
                f.add(PortFacts.HAL, "declared=" + d);
            }
        }
    }

    // ---- init's services ----

    private static final Pattern INIT_SERVICE = Pattern.compile("^\\[init\\.svc\\.([A-Za-z0-9._@-]+)\\]:\\s*\\[([A-Za-z_]*)\\]\\s*$");
    private static final Pattern INIT_WANTED = Pattern.compile(INIT_WORDS);
    /** No more init services than this. */
    static final int MAX_INIT = 40;

    /**
     * The init services whose names have one of INIT_WORDS, with the state init has for each: "zygote_next=running". The
     * tracing services that only share a word with them are left out.
     */
    static void init(PortFacts f, List<String> lines) {
        int n = 0;
        for (String l : lines) {
            Matcher m = INIT_SERVICE.matcher(l.trim());
            if (!m.matches() || !INIT_WANTED.matcher(m.group(1)).find()) {
                continue;
            }
            String name = m.group(1);
            if (name.startsWith("perfetto") || name.contains("traced")) {
                continue;
            }
            if (n++ >= MAX_INIT) {
                break;
            }
            f.add(PortFacts.INIT, name + "=" + m.group(2));
        }
    }

    // ---- the files a port may name ----

    private static final Pattern NODE_LINE = Pattern.compile("^(/[A-Za-z0-9_./*@:+-]+)=(yes|no)$");
    /** No more lines of files than this (a name with a * may stand for many). */
    static final int MAX_NODES = 80;

    /** "path=yes" or "path=no" for each of NODES, as the phone answered. */
    static void nodes(PortFacts f, List<String> lines) {
        int n = 0;
        for (String l : lines) {
            if (NODE_LINE.matcher(l.trim()).matches() && n++ < MAX_NODES) {
                f.add(PortFacts.NODES, l.trim());
            }
        }
    }

    // ---- Wi-Fi's interface ----

    private static final Pattern WIFI_INTERFACE = Pattern.compile("^(wlan|wifi|mlan|wl)[0-9]{1,2}$");

    /**
     * The names of the Wi-Fi interfaces of /sys/class/net ("interface=wlan0"); every other interface (mobile data, tunnels)
     * is only counted. Names, never addresses.
     */
    static void wifi(PortFacts f, List<String> lines) {
        int others = 0;
        int listed = 0;
        for (String l : lines) {
            String t = l.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (WIFI_INTERFACE.matcher(t).matches() && listed < 8) {
                f.add(PortFacts.WIFI, "interface=" + t);
                listed++;
            } else {
                others++;
            }
        }
        if (listed > 0 || others > 0) {
            f.add(PortFacts.WIFI, "other_interfaces=" + others);
        }
    }
}

package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a port request reads from the phone, and how it is read. Each fact has one read-only command text (below) that the
 * app runs as root through {@link Root}; the lines it prints are turned into facts here, and every line goes through
 * {@link PortFilter} on its way into {@link PortFacts}. The commands name what they read: property names one by one (never a
 * bare getprop), folders of sysfs, the list of input devices, the display's mode list, the service names. They write
 * nothing, and none of them touches a serial, an IMEI, a phone number, a SIM or an account, an address, a Wi-Fi name, the
 * location, the apps or any file under /data (PortProbeTest checks the texts). The parsers are pure; the app runs the commands
 * in PortRequestFlow. Covered by PortProbeTest.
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

    /** Command id to command text, in the order they run. */
    static final Map<String, String> COMMANDS = new LinkedHashMap<>();

    static {
        COMMANDS.put("props", "for p in " + String.join(" ", PROPS) + "; do echo \"$p=$(getprop $p)\"; done");
        COMMANDS.put("kernel", "uname -r");
        COMMANDS.put("selinux", "getenforce");
        COMMANDS.put("su", "su -v 2>&1 | head -n 1");
        COMMANDS.put("cpufreq", "(cd /sys/devices/system/cpu/cpufreq && grep -H . policy*/related_cpus policy*/cpuinfo_m[ai][nx]_freq) "
                + "2>/dev/null");
        COMMANDS.put("thermal", "cat /sys/class/thermal/thermal_zone*/type 2>/dev/null");
        COMMANDS.put("input", "getevent -pl 2>/dev/null | grep -v -E '^[[:space:]]*(id|location|uniq)'; echo @@bus; "
                + "grep -E '^(I|N): ' /proc/bus/input/devices 2>/dev/null");
        COMMANDS.put("backlight", "grep -H . /sys/class/backlight/*/max_brightness 2>/dev/null");
        COMMANDS.put("gpu", "ls -d /dev/kgsl-3d0 /dev/udmabuf 2>/dev/null; echo @@values; "
                + "(cd /sys/class/kgsl/kgsl-3d0 && grep -H . gpu_model *chip*; echo @@files; ls) 2>/dev/null");
        COMMANDS.put("display", "dumpsys display | grep -E 'DisplayDeviceInfo|mSupportedModes|supportedModes'");
        COMMANDS.put("services", "service list 2>/dev/null");
        COMMANDS.put("lshal", "lshal list 2>/dev/null");
        COMMANDS.put("qrtr", "grep -c -i qipcrtr /proc/net/protocols 2>/dev/null; echo @@nodes; ls /dev 2>/dev/null | grep -i qrtr");
        COMMANDS.put("power", "ls /sys/class/power_supply 2>/dev/null");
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
        for (String z : got.get("thermal").lines) {
            f.add(PortFacts.THERMAL, z.trim());
        }
        input(f, got.get("input").lines);
        backlight(f, got.get("backlight").lines);
        display(f, got.get("display").lines);
        gpu(f, got.get("gpu").lines);
        services(f, got.get("services").lines, got.get("lshal").lines);
        qrtr(f, got.get("qrtr").lines);
        for (String p : got.get("power").lines) {
            f.add(PortFacts.POWER, p.trim());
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

    // ---- input ----

    /** The four events the mode looks for in an input device. */
    static final String[] WANTED = {"KEY_VOLUMEUP", "KEY_VOLUMEDOWN", "KEY_POWER", "ABS_MT_POSITION_X"};
    private static final Pattern EVENT_NAME = Pattern.compile("[A-Z][A-Z0-9_]{3,}");
    private static final Pattern DEVICE_NAME = Pattern.compile("^\\s*name:\\s*\"(.*)\"\\s*$");
    private static final Pattern BUS_LINE = Pattern.compile("^I: Bus=([0-9a-fA-F]+)\\b.*");
    private static final Pattern BUS_NAME = Pattern.compile("^N: Name=\"(.*)\"\\s*$");

    /**
     * The input devices of getevent's list with the four events: one line each, the device's name and yes or no for each
     * event. A device on the Bluetooth or USB bus (a headset, a keyboard, a pad someone plugged in) is not listed, only counted:
     * its name is somebody's. The bus comes from the second part of the answer, after "@@bus".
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
            Set<String> have = new LinkedHashSet<>(java.util.Arrays.asList(d[1].split(",")));
            StringBuilder b = new StringBuilder("device=\"").append(d[0].replace("\"", "'")).append('"');
            for (String w : WANTED) {
                b.append(' ').append(w).append('=').append(have.contains(w) ? "yes" : "no");
            }
            f.add(PortFacts.INPUT, b.toString());
            listed++;
        }
        f.add(PortFacts.INPUT, "devices_listed=" + listed);
        f.add(PortFacts.INPUT, "devices_not_listed=" + hidden + " (bluetooth or usb)");
    }

    // ---- display ----

    private static final Pattern SIZE = Pattern.compile(",\\s*(\\d{3,5}) x (\\d{3,5}),");
    private static final Pattern DENSITY = Pattern.compile("\\bdensity (\\d{2,4})\\b");
    private static final Pattern MODE = Pattern.compile("width=(\\d{3,5}),\\s*height=(\\d{3,5}),\\s*(?:fps|refreshRate)=([0-9.]+)");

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
                double fps = Double.parseDouble(m.group(3));
                modes.add(m.group(1) + "x" + m.group(2) + "@" + (fps == Math.rint(fps) ? String.valueOf((long) fps) : m.group(3)));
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

    /** The GPU's device nodes, its model and chip number, and the names of its sysfs files (three parts, split by @@ lines). */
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
            } else if (t.equals("@@files")) {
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
            } else if (!t.isEmpty()) {
                more.add("kgsl_file=" + t);
            }
        }
        f.add(PortFacts.GPU, "kgsl_node=" + (kgsl ? "yes" : "no"));
        f.add(PortFacts.GPU, "gpu_model=" + model);
        for (String l : more) {
            f.add(PortFacts.GPU, l);
        }
        f.add(PortFacts.GPU, "udmabuf=" + (udmabuf ? "yes" : "no"));
    }

    // ---- services ----

    /** The roles the mode needs a service for. */
    static final String[] ROLES = {"composer", "audio", "bluetooth", "wifi", "radio"};
    private static final Pattern SERVICE_LINE = Pattern.compile("^\\s*\\d+\\s+([^:\\s]+):.*");
    private static final Pattern HAL_TOKEN = Pattern.compile(
            "[A-Za-z0-9_.]+@[0-9.]+::[A-Za-z0-9_]+/[A-Za-z0-9_.]+|[A-Za-z0-9_.]+\\.I[A-Za-z0-9_]+/[A-Za-z0-9_.]+");
    private static final int MAX_SERVICES = 400;

    /** The role a service name serves, or null: composer, audio, bluetooth, wifi (also the supplicant) or radio. */
    static String role(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("composer")) {
            return "composer";
        }
        if (n.contains("bluetooth")) {
            return "bluetooth";
        }
        if (n.contains("wifi") || n.contains("supplicant") || n.contains("hostapd")) {
            return "wifi";
        }
        if (n.contains("radio") || n.contains("qcril") || n.matches(".*[.@]ril[.@:/].*") || n.endsWith(".ril")) {
            return "radio";
        }
        if (n.contains(".audio") || n.contains("audio.") || n.contains("audioserver") || n.contains("audio_flinger")
                || n.contains("audio_policy") || n.equals("audio")) {
            return "audio";
        }
        return null;
    }

    /** A name that looks like a HAL's (or has a role): the ones that are kept of "service list" and "lshal". */
    static boolean halLike(String name) {
        return role(name) != null || name.contains(".hardware.") || name.startsWith("vendor.") || name.startsWith("android.hardware")
                || name.contains("::");
    }

    /** The names (only) of the HAL services of "service list" and "lshal list", each once, in letter order. */
    static void services(PortFacts f, List<String> serviceList, List<String> lshal) {
        Set<String> names = new TreeSet<>();
        for (String l : serviceList) {
            Matcher m = SERVICE_LINE.matcher(l);
            if (m.matches() && halLike(m.group(1))) {
                names.add(m.group(1));
            }
        }
        for (String l : lshal) {
            Matcher m = HAL_TOKEN.matcher(l);
            while (m.find()) {
                names.add(m.group());
            }
        }
        int n = 0;
        for (String name : names) {
            if (n++ >= MAX_SERVICES) {
                break;
            }
            f.add(PortFacts.SERVICES, name);
        }
    }
}

package com.asoft.ios;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The issue a port request opens, and the words around it. From the facts that were read it makes the title, a short readable
 * summary (phone, SoC, Android, kernel, root, GPU, panel, and whether the floors no port can change are passed), and all the
 * facts as one {@link ReportPack} block in a code fence, wrapped. The link must stay short enough for GitHub's sign-in page,
 * which carries it once more, encoded (measured 2026-11-10, see CrashReport.MAX_URL): {@link #MAX_SIGN_IN} characters of the
 * link encoded again. When the whole does not fit, the facts are cut down step by step (thermal zone names become counts
 * per prefix, the service list keeps the services with a role, then the small sections go) and the summary says what was
 * cut. Nothing is put on the clipboard. Pure. Covered by PortRequestTest.
 */
final class PortRequest {
    private PortRequest() {
    }

    /** The name of the block the facts are in (ReportPack's prefix). */
    static final String BLOCK = "asoft-port-1:";

    /** The link as GitHub's sign-in page carries it (the link encoded once more) is at most this long. */
    static final int MAX_SIGN_IN = 7500;

    /** What the request is for. */
    enum Kind { NEW_PORT, UPDATE }

    /** The finished request. */
    static final class Draft {
        final String title;
        final String body;
        final String url;
        /** What the user reads before GitHub opens: the summary and every fact that goes in the block. */
        final List<String> readable;
        /** What was cut to make it fit, in words; empty when everything is in. */
        final List<String> shortened;
        final boolean fits;
        final int signInLength;
        /** The facts as they are in the block. */
        final PortFacts facts;

        Draft(String title, String body, String url, List<String> readable, List<String> shortened, boolean fits, int signInLength,
                PortFacts facts) {
            this.title = title;
            this.body = body;
            this.url = url;
            this.readable = readable;
            this.shortened = shortened;
            this.fits = fits;
            this.signInLength = signInLength;
            this.facts = facts;
        }
    }

    static final int LAST_LEVEL = 5;

    // ---- the link ----

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How long @url is when GitHub's sign-in page carries it in return_to: the link, encoded once more. */
    static int signInLength(String url) {
        return enc(url).length();
    }

    // ---- the titles ----

    static String title(Kind kind, PortFacts facts) {
        String model = facts.get(PortFacts.PHONE, "ro.product.model");
        String phone = model == null || model.trim().isEmpty() ? "unknown phone" : model.trim();
        return kind == Kind.UPDATE ? "Rooted mode port update: " + phone : "Rooted mode port request: " + phone;
    }

    // ---- the floors no port can change ----

    /** One floor of the mode: what, whether the phone passes ("pass", "fail" or "not read"), and the number or word it had. */
    static final class Floor {
        final String what;
        final String result;
        final String detail;

        Floor(String what, String result, String detail) {
            this.what = what;
            this.result = result;
            this.detail = detail;
        }
    }

    static List<Floor> floors(PortFacts f) {
        List<Floor> out = new ArrayList<>();
        String pac = f.get(PortFacts.HOST, "pac");
        out.add(new Floor("Pointer authentication (PAC)", pac == null || pac.equals("unknown") ? "not read" : pac.startsWith("yes")
                ? "pass" : "fail", pac == null ? "" : firstWord(pac)));
        Long page = number(f.get(PortFacts.HOST, "page"));
        out.add(new Floor("Memory pages of 16 KB or smaller", page == null || page < 0 ? "not read" : page <= 16384 ? "pass" : "fail",
                page == null || page < 0 ? "" : String.valueOf(page)));
        Long va = number(f.get(PortFacts.HOST, "va_bits"));
        out.add(new Floor("An address space of 39 bits or more", va == null || va < 0 ? "not read" : va >= 39 ? "pass" : "fail",
                va == null || va < 0 ? "" : va + " bits"));
        String sec = f.get(PortFacts.HOST, "seccomp");
        out.add(new Floor("System-call trapping (seccomp)", sec == null || sec.equals("unknown") ? "not read" : sec.equals("yes")
                ? "pass" : "fail", sec == null ? "" : sec));
        String mem = f.get(PortFacts.HOST, "exec_memfd");
        out.add(new Floor("Code can run from shared memory", mem == null || mem.equals("unknown") ? "not read" : mem.equals("yes")
                ? "pass" : "fail", mem == null ? "" : mem));
        String kgsl = f.get(PortFacts.GPU, "kgsl_node");
        String model = f.get(PortFacts.GPU, "gpu_model");
        boolean adreno = model != null && model.toLowerCase(Locale.ROOT).contains("adreno");
        out.add(new Floor("An Adreno GPU through KGSL", kgsl == null ? "not read" : kgsl.equals("yes") && adreno ? "pass" : "fail",
                (kgsl == null ? "" : "kgsl " + kgsl) + (model == null || model.isEmpty() ? "" : ", " + model)));
        String dma = f.get(PortFacts.GPU, "udmabuf");
        out.add(new Floor("/dev/udmabuf", dma == null ? "not read" : dma.equals("yes") ? "pass" : "fail", dma == null ? "" : dma));
        out.add(new Floor("Root", "pass", "this request ran as root"));
        return out;
    }

    private static String firstWord(String s) {
        int c = s.indexOf(',');
        return c < 0 ? s : s.substring(0, c);
    }

    private static Long number(String s) {
        try {
            return s == null ? null : Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "pass" for every floor read and passed, "fail" for any failed, else "not read". */
    static String floorsVerdict(List<Floor> floors) {
        boolean unread = false;
        for (Floor fl : floors) {
            if (fl.result.equals("fail")) {
                return "fail";
            }
            unread |= fl.result.equals("not read");
        }
        return unread ? "not read" : "pass";
    }

    // ---- cutting the facts down ----

    /**
     * @facts as they are at cut level @level (0: whole). Each level keeps the cuts of the one before. @notes gets one sentence
     * for every cut that was made.
     */
    static PortFacts shorten(PortFacts facts, int level, List<String> notes) {
        PortFacts f = facts;
        if (level >= 1 && f.has(PortFacts.THERMAL)) {
            f = f.with(PortFacts.THERMAL, thermalCounts(f.section(PortFacts.THERMAL)));
            notes.add("the thermal zone names became counts per prefix");
        }
        if (level >= 2 && f.has(PortFacts.SERVICES)) {
            List<String> roles = new ArrayList<>();
            for (String s : f.section(PortFacts.SERVICES)) {
                if (PortProbe.role(s) != null) {
                    roles.add(s);
                }
            }
            f = f.with(PortFacts.SERVICES, roles);
            notes.add("the service list keeps only the services with a role (composer, audio, bluetooth, wifi, radio)");
        }
        if (level >= 3) {
            f = f.with(PortFacts.POWER, countLine("power_supply_nodes", f.section(PortFacts.POWER).size()));
            List<String> gpu = new ArrayList<>();
            for (String l : f.section(PortFacts.GPU)) {
                if (!l.startsWith("kgsl_file=")) {
                    gpu.add(l);
                }
            }
            f = f.with(PortFacts.GPU, gpu);
            List<String> inputs = new ArrayList<>();
            for (String l : f.section(PortFacts.INPUT)) {
                if (!l.startsWith("device=") || l.contains("=yes")) {
                    inputs.add(l);
                }
            }
            f = f.with(PortFacts.INPUT, inputs);
            notes.add("the power supply names became a count, the GPU's file names and the input devices without any of the four "
                    + "events were left out");
        }
        if (level >= 4) {
            f = f.with(PortFacts.THERMAL, countLine("thermal_zones", facts.section(PortFacts.THERMAL).size()));
            f = f.with(PortFacts.SERVICES, countLine("hal_services", facts.section(PortFacts.SERVICES).size()));
            notes.add("the thermal zones and the services became counts");
        }
        if (level >= 5) {
            f = f.only(PortFacts.REQUEST, PortFacts.PHONE, PortFacts.HOST, PortFacts.ROOT, PortFacts.CPU, PortFacts.DISPLAY,
                    PortFacts.GPU);
            notes.add("only the phone, the engine's check, root, the CPU clusters, the display and the GPU were kept");
        }
        return f;
    }

    private static List<String> countLine(String key, int n) {
        List<String> l = new ArrayList<>();
        l.add(key + "=" + n);
        return l;
    }

    /** "cpu=24" lines: the zone names by what comes before the first - _ or . (digits at its end taken off), in first-seen order. */
    static List<String> thermalCounts(List<String> names) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String n : names) {
            String head = n.split("[-_.]", 2)[0];
            String prefix = head.replaceAll("[0-9]+$", "");
            if (prefix.isEmpty()) {
                prefix = head.isEmpty() ? "(none)" : head;
            }
            counts.merge(prefix, 1, Integer::sum);
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            out.add(e.getKey() + "=" + e.getValue());
        }
        return out;
    }

    // ---- the issue ----

    private static String cell(String s) {
        return s == null ? "" : s.replace("\r", " ").replace("\n", " ").replace("|", "\\|");
    }

    private static String or(String s, String other) {
        return s == null || s.trim().isEmpty() ? other : s.trim();
    }

    /** "60/120" from "1440x3120@60,1440x3120@120"; empty when there is none. */
    static String rates(String modes) {
        if (modes == null) {
            return "";
        }
        List<String> r = new ArrayList<>();
        for (String m : modes.split(",")) {
            int at = m.indexOf('@');
            if (at > 0 && !r.contains(m.substring(at + 1))) {
                r.add(m.substring(at + 1));
            }
        }
        return String.join("/", r);
    }

    /** The summary rows: what the issue's reader looks at first. */
    static List<String[]> summaryRows(PortFacts f, Kind kind, String reason) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Phone", or(f.get(PortFacts.PHONE, "ro.product.model"), "?") + " ("
                + or(f.get(PortFacts.PHONE, "ro.product.device"), "?") + "), " + or(f.get(PortFacts.PHONE, "ro.product.manufacturer"), "?")});
        rows.add(new String[] {"SoC", or(f.get(PortFacts.PHONE, "ro.soc.manufacturer"), "?") + " " + or(f.get(PortFacts.PHONE, "ro.soc.model"), "?")
                + ", platform " + or(f.get(PortFacts.PHONE, "ro.board.platform"), "?")});
        rows.add(new String[] {"Android", or(f.get(PortFacts.PHONE, "ro.build.version.release"), "?") + " (SDK "
                + or(f.get(PortFacts.PHONE, "ro.build.version.sdk"), "?") + ")"});
        rows.add(new String[] {"Kernel", or(f.get(PortFacts.PHONE, "kernel"), "?")});
        String mgr = f.section(PortFacts.ROOT).isEmpty() ? null : f.get(PortFacts.ROOT, "manager_app");
        rows.add(new String[] {"Root", or(mgr, "?") + ", su " + or(f.get(PortFacts.ROOT, "su_version"), "?") + ", SELinux "
                + or(f.get(PortFacts.HOST, "selinux"), "?")});
        rows.add(new String[] {"GPU", or(f.get(PortFacts.GPU, "gpu_model"), "no kgsl model") + ", kgsl " + or(f.get(PortFacts.GPU, "kgsl_node"), "?")
                + ", udmabuf " + or(f.get(PortFacts.GPU, "udmabuf"), "?")});
        String rates = rates(f.get(PortFacts.DISPLAY, "panel_modes"));
        rows.add(new String[] {"Panel", or(f.get(PortFacts.DISPLAY, "panel_size"), "?") + (rates.isEmpty() ? "" : ", " + rates + " Hz")
                + ", density " + or(f.get(PortFacts.DISPLAY, "panel_density"), "?")});
        rows.add(new String[] {"Why", kind == Kind.UPDATE ? "update of a port: " + or(reason, "no reason was given")
                : "this phone has no port"});
        return rows;
    }

    private static List<String> summaryLines(PortFacts f, Kind kind, String reason, List<String> notes, int dropped) {
        List<String> out = new ArrayList<>();
        out.add(kind == Kind.UPDATE ? "**Rooted mode port update**" : "**Rooted mode port request**");
        out.add("");
        out.add("Read-only facts about this phone, made by the app; the person who sent this read them before GitHub opened.");
        out.add("");
        out.add("| | |");
        out.add("|---|---|");
        for (String[] r : summaryRows(f, kind, reason)) {
            out.add("| " + r[0] + " | " + cell(r[1]) + " |");
        }
        out.add("");
        List<Floor> floors = floors(f);
        StringBuilder fl = new StringBuilder("**Floors no port can change:** " + floorsVerdict(floors) + ". ");
        for (Floor x : floors) {
            fl.append(x.what).append(": ").append(x.result).append(x.detail.isEmpty() ? "" : " (" + x.detail + ")").append("; ");
        }
        out.add(fl.toString().replaceAll("; $", "."));
        if (!notes.isEmpty()) {
            out.add("");
            out.add("_Shortened to fit GitHub's link: " + String.join("; ", notes) + "._");
        }
        if (dropped > 0) {
            out.add("");
            out.add("_The privacy filter dropped " + dropped + " line" + (dropped == 1 ? "" : "s") + " (serial, IMEI, MAC and the like)._");
        }
        return out;
    }

    private static String body(PortFacts f, Kind kind, String reason, List<String> notes) {
        List<String> lines = summaryLines(f, kind, reason, notes, f.dropped());
        StringBuilder b = new StringBuilder();
        for (String l : lines) {
            b.append(l).append('\n');
        }
        b.append("\n<details><summary>All facts (").append(BLOCK).append(")</summary>\n\n```\n");
        for (String l : ReportPack.wrap(ReportPack.encode(BLOCK, f.lines()), ReportPack.WIDTH)) {
            b.append(l).append('\n');
        }
        b.append("```\n\nThe block is the facts' text, deflated and in base64url; tools/port-request/decode.py in the repository "
                + "reads it back and drafts the port file.\n\n</details>\n");
        return b.toString();
    }

    /**
     * The request for @kind made from @full (every fact that was read): the whole of it when its link fits, else the first cut
     * level at which it does. @reason: for an update, the maintainer's reason or the Android version line.
     */
    static Draft build(PortFacts full, Kind kind, String reason) {
        String title = title(kind, full);
        for (int level = 0; level <= LAST_LEVEL; level++) {
            List<String> notes = new ArrayList<>();
            PortFacts f = shorten(full, level, notes);
            // (the filter's count belongs to the whole read, whatever is cut)
            PortFacts counted = f;
            String body = body(counted, kind, reason, notes);
            String url = CrashText.issueUrl(CrashReport.REPO, title, body);
            int len = signInLength(url);
            if (len <= MAX_SIGN_IN || level == LAST_LEVEL) {
                List<String> readable = new ArrayList<>();
                readable.add(title);
                readable.add("");
                readable.addAll(summaryLines(counted, kind, reason, notes, counted.dropped()));
                readable.add("");
                readable.add("The facts, all of which go into one packed block of the issue:");
                readable.add("");
                readable.addAll(counted.lines());
                return new Draft(title, body, url, readable, notes, len <= MAX_SIGN_IN, len, counted);
            }
        }
        throw new IllegalStateException("unreachable");
    }

    // ---- the words the screens use ----

    static final String ASK_TITLE_NEW = "Request a port for this phone";
    static final String ASK_TITLE_UPDATE = "Request a port update";
    static final String ASK_ROOT = "Ask for root and read";
    static final String OPEN_GITHUB = "Open GitHub";

    /** What the first question says is read, and what is not. */
    static String askText(Kind kind, String reason) {
        return (kind == Kind.UPDATE ? "Why: " + reason + "\n\n" : "")
                + "To write a port the app reads facts about this phone that only root can read: the CPU clusters and thermal "
                + "zones, the input devices and which keys they have, the backlight, the GPU's device files, the display's modes, "
                + "the names of the system services for graphics, sound, Bluetooth, Wi-Fi and the radio, and whether the kernel "
                + "has QRTR. It reads and does nothing else: it changes nothing and stops nothing.\n\n"
                + "It never reads serial numbers, IMEI, phone numbers, SIM or account data, MAC addresses, Wi-Fi names, "
                + "location, your apps or your files; any line that mentions them is dropped before you see it.\n\n"
                + "You read everything first. Then GitHub opens with a short summary and the facts in one block; you press "
                + "Submit there. Nothing is sent by the app, and nothing is copied to the clipboard.";
    }

    /** What is shown when root was not given: no issue is made. */
    static String noRootTitle() {
        return "Root is needed for a port request";
    }

    static String noRootText(RootedGrant.Reading g) {
        String why;
        if (g == null) {
            why = "";
        } else {
            switch (g.answer) {
                case NO_SU:
                    why = "This app found no su it can run on this phone. ";
                    break;
                case REFUSED:
                    why = "The root manager did not allow ASoftware. ";
                    break;
                case NO_ANSWER:
                    why = "The root manager did not answer in time. ";
                    break;
                default:
                    why = "Asking for root failed. ";
            }
        }
        return why + "The rooted mode needs root, and the facts a port is written from (the CPU clusters, thermal zones, input "
                + "devices, GPU and service names of this phone) can only be read with root. Without it there is nothing to put "
                + "in a request, so no issue was made: nothing was read and nothing was sent.";
    }

    static String sentenceForTooLong(Draft d) {
        return "Even the shortest request is " + d.signInLength + " characters long as GitHub's sign-in page carries it, and the "
                + "limit is " + MAX_SIGN_IN + ". If you are signed in to GitHub in your browser it may still open.";
    }
}

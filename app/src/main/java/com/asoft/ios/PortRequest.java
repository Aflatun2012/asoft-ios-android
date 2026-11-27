package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The issue a port request opens, and the words around it. From the facts that were read it makes the title, a short readable
 * summary (phone, SoC, Android, kernel, root, GPU, panel, and whether the floors no port can change are passed), and all the
 * facts as one {@link ReportPack} block in a code fence, wrapped. The link must stay short enough for GitHub's sign-in page,
 * which carries it once more, encoded (measured 2026-11-24, see ReportPack.MAX_SIGN_IN): {@link #MAX_SIGN_IN} characters of the
 * link encoded again. When the whole does not fit, the facts are cut down step by step (thermal zone names become counts
 * per prefix, the service list keeps the services with a role, then the small sections go) and the summary says what was
 * cut. Nothing is put on the clipboard. Pure. Covered by PortRequestTest.
 */
final class PortRequest {
    private PortRequest() {
    }

    /** The name of the block the facts are in (ReportPack's prefix). */
    static final String BLOCK = "asoft-port-1:";

    /** The link as GitHub's sign-in page carries it (the link encoded once more) is at most this long (ReportPack's limit). */
    static final int MAX_SIGN_IN = ReportPack.MAX_SIGN_IN;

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

    /** How long @url is when GitHub's sign-in page carries it in return_to: the link, encoded once more (ReportPack's). */
    static int signInLength(String url) {
        return ReportPack.signInLength(url);
    }

    // ---- the titles ----

    static String title(Kind kind, PortFacts facts) {
        String model = facts.get(PortFacts.PHONE, "ro.product.model");
        String phone = model == null || model.trim().isEmpty() ? "unknown phone" : model.trim();
        return kind == Kind.UPDATE ? "Rooted mode port update: " + phone : "Rooted mode port request: " + phone;
    }

    // ---- the floors no port can change ----

    /**
     * One thing the mode needs of a phone: what, whether the phone passes ("pass", "fail" or "not read"), the number or word it
     * had, and whether it is hard: the processor's, the kernel build's or the GPU's, which no port and no setting can change.
     */
    static final class Floor {
        final String what;
        final String result;
        final String detail;
        final boolean hard;

        Floor(String what, String result, String detail, boolean hard) {
            this.what = what;
            this.result = result;
            this.detail = detail;
            this.hard = hard;
        }
    }

    /**
     * The floors, hard ones first: PAC, the page size, the address space, seccomp and an Adreno through KGSL are hard, and a
     * phone that fails one of them gets no request ({@link #blocking}). The two after them are read for whoever writes the
     * port and stop nothing: "code from shared memory" is what the app may do, which need not be what root may do, and where
     * there is no /dev/udmabuf the engine gives the GPU the guest's pages by address (its gpu-pages=auto).
     */
    static List<Floor> floors(PortFacts f) {
        List<Floor> out = new ArrayList<>();
        String pac = f.get(PortFacts.HOST, "pac");
        out.add(new Floor("Pointer authentication (PAC)", pac == null || pac.equals("unknown") ? "not read" : pac.startsWith("yes")
                ? "pass" : "fail", pac == null ? "" : firstWord(pac), true));
        Long page = number(f.get(PortFacts.HOST, "page"));
        out.add(new Floor("Memory pages of 16 KB or smaller", page == null || page < 0 ? "not read" : page <= 16384 ? "pass" : "fail",
                page == null || page < 0 ? "" : String.valueOf(page), true));
        Long va = number(f.get(PortFacts.HOST, "va_bits"));
        out.add(new Floor("An address space of 39 bits or more", va == null || va < 0 ? "not read" : va >= 39 ? "pass" : "fail",
                va == null || va < 0 ? "" : va + " bits", true));
        String sec = f.get(PortFacts.HOST, "seccomp");
        out.add(new Floor("System-call trapping (seccomp)", sec == null || sec.equals("unknown") ? "not read" : sec.equals("yes")
                ? "pass" : "fail", sec == null ? "" : sec, true));
        String kgsl = f.get(PortFacts.GPU, "kgsl_node");
        String model = f.get(PortFacts.GPU, "gpu_model");
        boolean adreno = model != null && model.toLowerCase(Locale.ROOT).contains("adreno");
        out.add(new Floor("An Adreno GPU through KGSL", kgsl == null ? "not read" : kgsl.equals("yes") && adreno ? "pass" : "fail",
                (kgsl == null ? "" : "kgsl " + kgsl) + (model == null || model.isEmpty() ? "" : ", " + model), true));
        out.add(new Floor("Root", "pass", "this request ran as root", true));
        String mem = f.get(PortFacts.HOST, "exec_memfd");
        out.add(new Floor("Code from shared memory, as the app", mem == null || mem.equals("unknown") ? "not read"
                : mem.equals("yes") ? "pass" : "fail", mem == null ? "" : mem, false));
        String dma = f.get(PortFacts.GPU, "udmabuf");
        out.add(new Floor("/dev/udmabuf", dma == null ? "not read" : dma.equals("yes") ? "pass" : "fail", dma == null ? "" : dma,
                false));
        return out;
    }

    /** The hard floors this phone fails, in order; a floor that was not read is never one of them. */
    static List<Floor> blocking(List<Floor> floors) {
        List<Floor> out = new ArrayList<>();
        for (Floor fl : floors) {
            if (fl.hard && fl.result.equals("fail")) {
                out.add(fl);
            }
        }
        return out;
    }

    static final String BLOCKED_TITLE = "A port cannot help on this phone";

    /** What a phone that fails a hard floor is told in place of a request; null when it fails none (the request goes on). */
    static String blockedText(List<Floor> floors) {
        List<Floor> bad = blocking(floors);
        if (bad.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder("iOS 27 needs things of a phone that no port can add, and this phone lacks "
                + (bad.size() == 1 ? "one" : String.valueOf(bad.size())) + " of them:\n");
        for (Floor x : bad) {
            b.append("\n\u2022 ").append(x.what).append(x.detail.isEmpty() ? "" : " (this phone: " + x.detail + ")");
        }
        b.append("\n\nThey come from the phone's processor, its kernel and its GPU, so no request was made and nothing was "
                + "sent. This is about iOS 27 only: what iOS 16 and iOS 26 need is checked on their own.");
        return b.toString();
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

    /** Of the hard floors: "pass" when every one was read and passed, "fail" for any that failed, else "not read". */
    static String floorsVerdict(List<Floor> floors) {
        boolean unread = false;
        for (Floor fl : floors) {
            if (!fl.hard) {
                continue;
            }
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
        StringBuilder also = new StringBuilder("**Also read (these stop nothing):** ");
        for (Floor x : floors) {
            if (x.hard) {
                fl.append(x.what).append(": ").append(x.result).append(x.detail.isEmpty() ? "" : " (" + x.detail + ")").append("; ");
            } else {
                also.append(x.what).append(": ").append(x.detail.isEmpty() ? "not read" : x.detail).append("; ");
            }
        }
        out.add(fl.toString().replaceAll("; $", "."));
        out.add("");
        out.add(also.toString().replaceAll("; $", "."));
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
        final String title = title(kind, full);
        ReportPack.Fitted<Object[]> kept = ReportPack.fit(LAST_LEVEL, MAX_SIGN_IN, (level, notes) -> {
            PortFacts f = shorten(full, level, notes);
            String body = body(f, kind, reason, notes);
            return new ReportPack.Built<>(CrashText.issueUrl(CrashReport.REPO, title, body), new Object[] {f, body});
        });
        PortFacts counted = (PortFacts) kept.value[0];
        List<String> readable = new ArrayList<>();
        readable.add(title);
        readable.add("");
        readable.addAll(summaryLines(counted, kind, reason, kept.notes, counted.dropped()));
        readable.add("");
        readable.add("The facts, all of which go into one packed block of the issue:");
        readable.add("");
        readable.addAll(counted.lines());
        return new Draft(title, (String) kept.value[1], kept.url, readable, kept.notes, kept.fits, kept.signInLength, counted);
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

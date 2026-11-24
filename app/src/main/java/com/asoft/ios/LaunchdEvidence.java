package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * What launchd wrote about a DataMigration boot that stalled (K18), read from that boot's disk by the helper VM
 * (setup/phone/jobs/ios26-evidence.sh, setup/phone/launchd_evidence.py) and put into the setup's record. The console
 * prints no process names; launchd's own text log, /private/var/log/com.apple.xpc.launchd/launchd.log, names every
 * service that exits, with the reason (notes/handover-2026-11-24/k18-pc-vs-phone.md, section 4). No Android here.
 *
 * The file the script writes is a list of sections, each begun by a line "== name". The record gets every section,
 * each held to its byte cap, with a line that says what was cut; and the first lines of the digest in its header.
 */
final class LaunchdEvidence {
    private LaunchdEvidence() {
    }

    /** Where the script's output lands, in the setup's log folder (phone/logs); the newest boot's only. */
    static final String FILE = "wallpaper-launchd.txt";
    /** The name of the overlay on root.qcow2 the job reads (its journal is replayed there; root.qcow2 is not written). */
    static final String OVERLAY = "root-evidence.qcow2";
    /** How long the job may take from its start: reading a few hundred MB of log under a helper VM. */
    static final long JOB_LIMIT_MS = 8 * 60_000L;

    /** How the DataMigration boot ended. */
    enum End { STALL, CEILING, CANCEL, QEMU_ENDED, OTHER }

    /**
     * Whether the disk of a boot that ended this way is read. The stall verdicts and the 5 h ceiling always (a ceiling
     * with a shell that keeps answering has been the same churn: A#97, A#201, A#207); a Cancel or QEMU ending
     * only after the onset was seen (the churn has begun, MigrationWatch.onsetSeen), since a Cancel in the first
     * minutes of a healthy boot has nothing to show and the read costs a minute or two.
     */
    static boolean wanted(End end, boolean onsetSeen) {
        switch (end) {
            case STALL:
            case CEILING:
                return true;
            case CANCEL:
            case QEMU_ENDED:
                return onsetSeen;
            default:
                return false;
        }
    }

    /** One section of the script's output. */
    static final class Section {
        final String name;
        final List<String> lines = new ArrayList<>();

        Section(String name) {
            this.name = name;
        }
    }

    /** The sections of the script's output in file order; text before the first "== " line is dropped. */
    static List<Section> sections(String text) {
        List<Section> out = new ArrayList<>();
        Section cur = null;
        for (String l : text.split("\n", -1)) {
            if (l.endsWith("\r")) {
                l = l.substring(0, l.length() - 1);
            }
            if (l.startsWith("== ")) {
                cur = new Section(l.substring(3).trim());
                out.add(cur);
            } else if (cur != null && !(l.isEmpty() && cur.lines.isEmpty())) {
                cur.lines.add(l);
            }
        }
        for (Section s : out) {
            while (!s.lines.isEmpty() && s.lines.get(s.lines.size() - 1).isEmpty()) {
                s.lines.remove(s.lines.size() - 1);
            }
        }
        return out;
    }

    /**
     * The bytes (UTF-8) one section may take in the record: the window around the first exit of the guest's bash is
     * what the evidence is for and gets the most; the whole of them stays near 70 KB of the record's 200 KB.
     */
    static int capFor(String name) {
        switch (name) {
            case "first bash exit": return 22_000;
            case "exits by service": return 7_000;
            case "abnormal exits": return 6_000;
            case "first abnormal exits": return 6_000;
            case "tail": return 6_000;
            case "crash reporter": return 5_000;
            case "previous boot": return 4_500;
            case "minutes": return 4_000;
            case "clock steps": return 3_000;
            case "boot": return 2_500;
            case "files": return 2_000;
            case "digest": return 2_000;
            case "cache loader": return 1_500;
            default: return 3_000;
        }
    }

    static int utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length + 1;
    }

    /**
     * @lines within @maxBytes: the first lines when @keepEnd is false (the rest of a section is the less important),
     * the last ones when true (a tail's newest lines); one line says how many went.
     */
    static List<String> cap(List<String> lines, int maxBytes, boolean keepEnd) {
        int total = 0;
        for (String l : lines) {
            total += utf8(l);
        }
        if (total <= maxBytes) {
            return lines;
        }
        final int note = 60;
        List<String> kept = new ArrayList<>();
        int used = note, bytes = 0;
        if (keepEnd) {
            for (int i = lines.size() - 1; i >= 0; i--) {
                int n = utf8(lines.get(i));
                if (used + n > maxBytes) {
                    break;
                }
                used += n;
                kept.add(0, lines.get(i));
            }
        } else {
            for (String l : lines) {
                int n = utf8(l);
                if (used + n > maxBytes) {
                    break;
                }
                used += n;
                kept.add(l);
            }
        }
        for (String l : lines) {
            bytes += utf8(l);
        }
        String why = String.format(Locale.ROOT, "... %d of %d lines (%d of %d bytes) cut here to fit the record", lines.size() - kept.size(),
                lines.size(), bytes - (used - note), bytes);
        if (keepEnd) {
            kept.add(0, why);
        } else {
            kept.add(why);
        }
        return kept;
    }

    /** The digest's lines of @text, "" when it has none. */
    static String digest(List<Section> sections) {
        for (Section s : sections) {
            if (s.name.equals("digest")) {
                return String.join(" | ", s.lines);
            }
        }
        return "";
    }

    /** The digest of the evidence file @f, "" when it cannot be read. */
    static String digestOf(File f) {
        try {
            return digest(sections(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * Puts the evidence @f holds (written at or after @notBefore, a boot of this step) into the record being made:
     * the digest in @header, each section in @sections. False when there is none.
     */
    static boolean addTo(LinkedHashMap<String, String> header, LinkedHashMap<String, List<String>> sections, File f, long notBefore) {
        if (f == null || !f.isFile() || f.lastModified() < notBefore) {
            return false;
        }
        String text;
        try {
            text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return false;
        }
        List<Section> all = sections(text);
        if (all.isEmpty()) {
            return false;
        }
        String d = digest(all);
        if (!d.isEmpty()) {
            header.put("launchd.log of the stalled boot", d);
        }
        for (Section s : all) {
            if (s.name.equals("digest") || s.lines.isEmpty()) {
                continue;
            }
            sections.put("launchd.log of the stalled boot: " + s.name, cap(s.lines, capFor(s.name), s.name.equals("tail")));
        }
        return true;
    }
}

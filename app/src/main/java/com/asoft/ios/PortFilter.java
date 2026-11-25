package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a port request never carries: a line that has to do with who owns the phone or which unit it is. Every line the request
 * reads goes through {@link #passes}; a line that fails is dropped, and only the count of dropped lines is kept. The words are
 * the ones the user named (serial, imei, meid, iccid, imsi, msisdn, mac, udid, ecid, chipid), in any case, anywhere in the
 * line; on top of them go a MAC-address shape and a run of eleven digits or more (a phone number, an IMEI, an ICCID).
 * Pure. Covered by PortFilterTest.
 */
final class PortFilter {
    private PortFilter() {
    }

    static final String[] WORDS = {"serial", "imei", "meid", "iccid", "imsi", "msisdn", "mac", "udid", "ecid", "chipid"};

    private static final Pattern MAC = Pattern.compile("(?i)(?<![0-9a-f])([0-9a-f]{2}[:-]){5}[0-9a-f]{2}(?![0-9a-f])");
    private static final Pattern LONG_DIGITS = Pattern.compile("[0-9]{11,}");

    /** True when @line may be kept. */
    static boolean passes(String line) {
        if (line == null) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            if (lower.contains(w)) {
                return false;
            }
        }
        return !MAC.matcher(line).find() && !LONG_DIGITS.matcher(line).find();
    }

    /** What is left of @lines after the filter. */
    static List<String> keep(List<String> lines) {
        List<String> kept = new ArrayList<>();
        for (String l : lines) {
            if (passes(l)) {
                kept.add(l);
            }
        }
        return kept;
    }
}

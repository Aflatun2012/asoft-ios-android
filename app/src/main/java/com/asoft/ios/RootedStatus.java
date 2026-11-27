package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the root script's {@code status} verb answered (R-4.4), read from its {@code @@RESULT} rows and its
 * {@code | } data rows. It is pure and never throws: an unknown row or word is ignored, and a malformed known row
 * leaves its fields at their "not said" values. The one exception is the {@code session} row, which fails safe: its
 * second word (open or none) decides alone, and an unusable state word reads as "unknown" for an open session. Covered by {@code RootedStatusTest}.
 */
final class RootedStatus {
    private static final String[] JSON_FILES = {"runtime.json", "manifest.json"};
    private static final String[] SESSION_WORDS = {"starting", "running", "failed", "returning", "returned", "unknown", "never"};
    private static final String[] RETURN_KINDS = {"inplace", "failsafe", "reboot"};

    /** True when at least one well-formed "stage" row came. */
    final boolean answered;
    /** False for "stage none": the mode was never set up on this phone. */
    final boolean stagePresent;
    /** Script name to SHA-256, only for names whose hash is 64 lowercase hex. */
    final Map<String, String> scripts;
    /** Path, or null for "none" or not said. */
    final String busybox;
    final String resetprop;
    /** Null for "unknown" or not said. */
    final String model;
    final String device;
    final String soc;
    final boolean runtimePresent;
    final boolean imagePresent;
    /** SHA-256 of the stage's runtime.sha256 (R-14.5); null for "none" or when the row did not come (an old stage). */
    final String runtimeList;
    /** "image-lists present|none" said (R-14.6): false for an old stage that does not say. */
    final boolean imageListsSaid;
    final boolean imageListsPresent;
    /** "owed", "given" or "none" (R-14.8); null when the row did not come. */
    final String store;
    /** Never null. */
    final Json runtimeJson;
    final Json manifestJson;
    final boolean sessionOpen;
    /** "starting" ... "returned", "never", "unknown"; null when not said. */
    final String sessionState;
    /** "inplace", "failsafe" or "reboot"; null = none. */
    final String lastReturn;
    /** Epoch seconds; 0 = not said. */
    final long lastReturnAt;
    /** The rest of the outcome line; null when none. */
    final String lastReturnDetail;
    /** Why that session came back and whether iOS had drawn (the cause row, R-4.4 item 9); null = not said. */
    final RootedReturn.Cause lastCause;

    /** One JSON file of the set as {@code status} passed it through. */
    static final class Json {
        /** "ok", "none", "untrusted", "toolarge", "missing" (no row came), "broken" (bytes said differ from bytes received). */
        final String state;
        /** As the row said; -1 when not said. */
        final long bytes;
        /** The chunks joined with nothing between them; null unless the state is "ok". */
        final String text;

        private Json(String state, long bytes, String text) {
            this.state = state;
            this.bytes = bytes;
            this.text = text;
        }
    }

    private RootedStatus(boolean answered, boolean stagePresent, Map<String, String> scripts, String busybox,
            String resetprop, String model, String device, String soc, boolean runtimePresent, boolean imagePresent,
            Json runtimeJson, Json manifestJson, boolean sessionOpen, String sessionState, String lastReturn,
            long lastReturnAt, String lastReturnDetail, String runtimeList, boolean imageListsSaid,
            boolean imageListsPresent, String store, RootedReturn.Cause lastCause) {
        this.lastCause = lastCause;
        this.runtimeList = runtimeList;
        this.imageListsSaid = imageListsSaid;
        this.imageListsPresent = imageListsPresent;
        this.store = store;
        this.answered = answered;
        this.stagePresent = stagePresent;
        this.scripts = scripts;
        this.busybox = busybox;
        this.resetprop = resetprop;
        this.model = model;
        this.device = device;
        this.soc = soc;
        this.runtimePresent = runtimePresent;
        this.imagePresent = imagePresent;
        this.runtimeJson = runtimeJson;
        this.manifestJson = manifestJson;
        this.sessionOpen = sessionOpen;
        this.sessionState = sessionState;
        this.lastReturn = lastReturn;
        this.lastReturnAt = lastReturnAt;
        this.lastReturnDetail = lastReturnDetail;
    }

    /**
     * Parses the result rows (without the tag, in order) and the data rows (without the leading "| ", in order, not
     * trimmed). A later well-formed row of one kind replaces an earlier one.
     */
    static RootedStatus parse(List<String> results, List<String> rows) {
        boolean answered = false;
        boolean stagePresent = false;
        Map<String, String> scripts = new LinkedHashMap<>();
        String busybox = null;
        String resetprop = null;
        String model = null;
        String device = null;
        String soc = null;
        boolean runtimePresent = false;
        boolean imagePresent = false;
        String runtimeList = null;
        boolean imageListsSaid = false;
        boolean imageListsPresent = false;
        String store = null;
        String[] jsonState = new String[JSON_FILES.length];
        long[] jsonBytes = {-1, -1};
        boolean sessionOpen = false;
        String sessionState = null;
        String lastReturn = null;
        long lastReturnAt = 0;
        String lastReturnDetail = null;
        RootedReturn.Cause lastCause = null;

        List<String> res = results == null ? Collections.<String>emptyList() : results;
        for (String row : res) {
            // The outcome line's free text may hold any spaces, so it is read before the rows are split into words.
            if (row != null && row.startsWith("outcome ")) {
                if (row.equals("outcome none")) {
                    lastReturn = null;
                    lastReturnAt = 0;
                    lastReturnDetail = null;
                } else {
                    String[] o = outcome(row);
                    if (o != null) {
                        lastReturn = o[0];
                        lastReturnAt = Long.parseLong(o[1]);
                        lastReturnDetail = o[2];
                    }
                }
                continue;
            }
            // The cause line's detail is free text too. A line that is not of the form says nothing.
            if (row != null && row.startsWith("cause ")) {
                if (row.equals("cause none")) {
                    lastCause = null;
                } else {
                    RootedReturn.Cause said = RootedReturn.cause(row.substring("cause ".length()));
                    if (said != null) {
                        lastCause = said;
                    }
                }
                continue;
            }
            String[] w = words(row);
            if (w == null) {
                continue;
            }
            switch (w[0]) {
                case "stage":
                    if (w.length == 2 && (w[1].equals("present") || w[1].equals("none"))) {
                        answered = true;
                        stagePresent = w[1].equals("present");
                    }
                    break;
                case "script":
                    if (w.length == 3) {
                        if (RootedLauncher.isHex64(w[2])) {
                            scripts.put(w[1], w[2]);
                        } else if (w[2].equals("none")) {
                            scripts.remove(w[1]);
                        }
                    }
                    break;
                case "tools":
                    if (w.length == 5 && w[1].equals("busybox") && w[3].equals("resetprop")) {
                        busybox = w[2].equals("none") ? null : w[2];
                        resetprop = w[4].equals("none") ? null : w[4];
                    }
                    break;
                case "device":
                    if (w.length == 4) {
                        model = w[1].equals("unknown") ? null : w[1];
                        device = w[2].equals("unknown") ? null : w[2];
                        soc = w[3].equals("unknown") ? null : w[3];
                    }
                    break;
                case "runtime":
                    if (w.length == 2 && (w[1].equals("present") || w[1].equals("none"))) {
                        runtimePresent = w[1].equals("present");
                    }
                    break;
                case "runtime-list":
                    if (w.length == 2 && RootedLauncher.isHex64(w[1])) {
                        runtimeList = w[1];
                    } else if (w.length == 2 && w[1].equals("none")) {
                        runtimeList = null;
                    }
                    break;
                case "image-lists":
                    if (w.length == 2 && (w[1].equals("present") || w[1].equals("none"))) {
                        imageListsSaid = true;
                        imageListsPresent = w[1].equals("present");
                    }
                    break;
                case "store":
                    if (w.length == 2 && (w[1].equals("owed") || w[1].equals("given") || w[1].equals("none"))) {
                        store = w[1];
                    }
                    break;
                case "image":
                    if (w.length == 2 && (w[1].equals("present") || w[1].equals("none"))) {
                        imagePresent = w[1].equals("present");
                    }
                    break;
                case "json":
                    readJsonHeader(w, jsonState, jsonBytes);
                    break;
                case "session":
                    // Fail safe: the second word alone decides open or not; an unknown state never hides an open session.
                    if (w.length >= 2 && (w[1].equals("open") || w[1].equals("none"))) {
                        sessionOpen = w[1].equals("open");
                        if (w.length >= 3 && isSessionWord(w[2])) {
                            sessionState = w[2];
                        } else {
                            sessionState = sessionOpen ? "unknown" : null;
                        }
                    }
                    break;
                default:
                    break;
            }
        }

        StringBuilder[] texts = {new StringBuilder(), new StringBuilder()};
        List<String> data = rows == null ? Collections.<String>emptyList() : rows;
        for (String row : data) {
            for (int f = 0; row != null && f < JSON_FILES.length; f++) {
                String prefix = JSON_FILES[f] + " ";
                if (row.startsWith(prefix)) {
                    texts[f].append(row, prefix.length(), row.length());
                }
            }
        }
        Json runtimeJson = finishJson(jsonState[0], jsonBytes[0], texts[0]);
        Json manifestJson = finishJson(jsonState[1], jsonBytes[1], texts[1]);
        return new RootedStatus(answered, stagePresent, Collections.unmodifiableMap(scripts), busybox, resetprop,
                model, device, soc, runtimePresent, imagePresent, runtimeJson, manifestJson, sessionOpen,
                sessionState, lastReturn, lastReturnAt, lastReturnDetail, runtimeList, imageListsSaid, imageListsPresent,
                store, lastCause);
    }

    /** The Data store is owed to the app (R-14.8): a rooted session left its files with root's owner. */
    boolean storeOwed() {
        return "owed".equals(store);
    }

    /** The scripts of {@code mine} (name to sha256) that the stage lacks or holds with another hash, in the order of {@code mine}. */
    List<String> scriptsToPut(Map<String, String> mine) {
        List<String> out = new ArrayList<>();
        if (mine == null) {
            return out;
        }
        for (Map.Entry<String, String> e : mine.entrySet()) {
            String have = scripts.get(e.getKey());
            if (have == null || !have.equals(e.getValue())) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    // json <file> none | untrusted | toolarge <bytes> | <bytes>
    private static void readJsonHeader(String[] w, String[] state, long[] bytes) {
        if (w.length < 3) {
            return;
        }
        int f = fileIndex(w[1]);
        if (f < 0) {
            return;
        }
        if (w.length == 3 && (w[2].equals("none") || w[2].equals("untrusted"))) {
            state[f] = w[2];
            bytes[f] = -1;
        } else if (w.length == 3 && isDigits(w[2], 18)) {
            state[f] = "pending";
            bytes[f] = Long.parseLong(w[2]);
        } else if (w.length == 4 && w[2].equals("toolarge") && isDigits(w[3], 18)) {
            state[f] = "toolarge";
            bytes[f] = Long.parseLong(w[3]);
        }
    }

    private static Json finishJson(String state, long bytes, StringBuilder text) {
        if (state == null) {
            return new Json("missing", -1, null);
        }
        if (!state.equals("pending")) {
            return new Json(state, bytes, null);
        }
        if (text.length() != bytes) {
            return new Json("broken", bytes, null);
        }
        return new Json("ok", bytes, text.toString());
    }

    // "outcome <kind> <epoch>[ <detail>]" as {kind, epoch, detail}; null when malformed. The detail is null when empty.
    private static String[] outcome(String row) {
        String rest = row.substring("outcome ".length());
        int sp1 = rest.indexOf(' ');
        if (sp1 < 0 || !isReturnKind(rest.substring(0, sp1))) {
            return null;
        }
        int sp2 = rest.indexOf(' ', sp1 + 1);
        String epoch = sp2 < 0 ? rest.substring(sp1 + 1) : rest.substring(sp1 + 1, sp2);
        if (!isDigits(epoch, 18)) {
            return null;
        }
        String detail = sp2 < 0 || sp2 + 1 >= rest.length() ? null : rest.substring(sp2 + 1);
        return new String[] {rest.substring(0, sp1), epoch, detail};
    }

    private static int fileIndex(String name) {
        for (int i = 0; i < JSON_FILES.length; i++) {
            if (JSON_FILES[i].equals(name)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isSessionWord(String s) {
        for (String w : SESSION_WORDS) {
            if (w.equals(s)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isReturnKind(String s) {
        for (String k : RETURN_KINDS) {
            if (k.equals(s)) {
                return true;
            }
        }
        return false;
    }

    /** Words separated by single spaces; null when the row is null, empty, or has an empty word. */
    private static String[] words(String row) {
        if (row == null || row.isEmpty()) {
            return null;
        }
        String[] w = row.split(" ", -1);
        for (String s : w) {
            if (s.isEmpty()) {
                return null;
            }
        }
        return w;
    }

    private static boolean isDigits(String s, int max) {
        if (s.isEmpty() || s.length() > max) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}

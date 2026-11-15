package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;

/**
 * What one verb of the root script printed, line by line (the script's own wire format, docs in its header):
 * `@@STEP`, `@@INFO`, `@@RESULT <row>`, the closing `@@OK <what>`, or `@@REFUSED <why>` / `@@FAILED <why>`, and
 * `| <text>` for the lines a log verb passes on. Anything else is kept as plain output. Pure (RootedReplyTest).
 */
final class RootedReply {
    /** The script's exit codes. */
    static final int EXIT_OK = 0, EXIT_REFUSED = 2, EXIT_USAGE = 3, EXIT_FAILED = 4;

    private static final int MAX_LOG = 200, MAX_ROWS = 4000;

    final List<String> steps = new ArrayList<>(), infos = new ArrayList<>(), results = new ArrayList<>(),
            log = new ArrayList<>(), rows = new ArrayList<>();
    String ok, refused, failed;

    /** Takes one line; returns the step text when it was `@@STEP`, else null. */
    String accept(String line) {
        String l = line;
        while (l.endsWith("\r") || l.endsWith("\n")) {
            l = l.substring(0, l.length() - 1);
        }
        if (l.startsWith("@@STEP ")) {
            String s = rest(l, "@@STEP");
            steps.add(s);
            return s;
        } else if (l.startsWith("@@INFO ")) {
            infos.add(rest(l, "@@INFO"));
        } else if (l.startsWith("@@RESULT ")) {
            results.add(rest(l, "@@RESULT"));
        } else if (l.equals("@@OK") || l.startsWith("@@OK ")) {
            ok = rest(l, "@@OK");
        } else if (l.equals("@@REFUSED") || l.startsWith("@@REFUSED ")) {
            refused = rest(l, "@@REFUSED");
        } else if (l.equals("@@FAILED") || l.startsWith("@@FAILED ")) {
            failed = rest(l, "@@FAILED");
        } else if (l.startsWith("| ") || l.equals("|")) {
            if (rows.size() < MAX_ROWS) {
                rows.add(l.length() > 2 ? l.substring(2) : "");
            }
        } else if (log.size() < MAX_LOG) {
            log.add(l.length() > 500 ? l.substring(0, 500) : l);
        }
        return null;
    }

    private static String rest(String l, String tag) {
        String r = l.substring(tag.length()).trim();
        return r.length() > 500 ? r.substring(0, 500) : r;
    }

    /** Did the verb say OK and end with exit 0. */
    boolean succeeded(Integer exitCode) {
        return exitCode != null && exitCode == EXIT_OK && ok != null;
    }

    /** One line for the screen: why it did not work, or null when it did. */
    String problem(Integer exitCode) {
        if (succeeded(exitCode)) {
            return null;
        }
        if (refused != null) {
            return refused;
        }
        if (failed != null) {
            return "failed: " + failed;
        }
        if (exitCode == null) {
            return "stopped before it finished";
        }
        return "exit " + exitCode + (log.isEmpty() ? "" : ": " + log.get(log.size() - 1));
    }
}

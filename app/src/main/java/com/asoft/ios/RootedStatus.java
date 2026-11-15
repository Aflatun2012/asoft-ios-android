package com.asoft.ios;

import java.util.List;

/**
 * What the root script's `status` verb printed: what is staged in /data/local/tmp/oneios (the runtime, the image set), whether a
 * session is open, how the last one came back, and whether a switch would start now ({@link #ready}) or the one
 * line why not ({@link #notReady}). The rows are the script's `@@RESULT` lines without the tag. Pure (RootedStatusTest).
 */
final class RootedStatus {
    static final class Runtime {
        final String version, sessionAbi, xnuhost, imageFormats;
        final boolean placeholder;

        Runtime(String version, String sessionAbi, String xnuhost, String imageFormats, boolean placeholder) {
            this.version = version;
            this.sessionAbi = sessionAbi;
            this.xnuhost = xnuhost;
            this.imageFormats = imageFormats;
            this.placeholder = placeholder;
        }
    }

    static final class Image {
        final String format, version, build;
        /** -1 = not said. */
        final long bytes;

        Image(String format, String version, String build, long bytes) {
            this.format = format;
            this.version = version;
            this.build = build;
            this.bytes = bytes;
        }
    }

    boolean staged;
    Runtime runtime;
    Image image;
    boolean sessionOpen;
    /** The control state of the session ("running", "returned", "never"...); null when not said. */
    String sessionState;
    /** "inplace", "failsafe" or "reboot": how the last session came back; null = none yet. */
    String lastReturn;
    /** When it came back (seconds since 1970), 0 = not said. */
    long lastReturnAt;
    String lastReturnDetail;
    boolean ready;
    /** Why a switch would not start now; null when it would. */
    String notReady;
    /** At least one `@@RESULT stage` row came: the answer is a status, not an empty one. */
    boolean answered;

    static RootedStatus parse(List<String> results) {
        RootedStatus s = new RootedStatus();
        for (String line : results) {
            String[] w = line.trim().split(" +");
            if (w.length == 0 || w[0].isEmpty()) {
                continue;
            }
            switch (w[0]) {
                case "stage":
                    s.answered = true;
                    s.staged = w.length > 1 && w[1].equals("present");
                    break;
                case "runtime":
                    if (w.length >= 5) {
                        s.runtime = new Runtime(w[1], w[2], w[3], w[4], w.length > 5 && w[5].equals("1"));
                    }
                    break;
                case "image":
                    if (w.length >= 4 && !w[1].equals("none")) {
                        s.image = new Image(w[1], w[2], w[3], w.length > 4 ? num(w[4]) : -1);
                    }
                    break;
                case "session":
                    s.sessionOpen = w.length > 1 && w[1].equals("open");
                    s.sessionState = w.length > 2 ? w[2] : null;
                    break;
                case "outcome":
                    if (w.length > 1 && (w[1].equals("inplace") || w[1].equals("failsafe") || w[1].equals("reboot"))) {
                        s.lastReturn = w[1];
                        s.lastReturnAt = w.length > 2 ? Math.max(0, num(w[2])) : 0;
                        s.lastReturnDetail = w.length > 3 ? join(w, 3) : null;
                    }
                    break;
                case "ready":
                    s.ready = w.length > 1 && w[1].equals("1");
                    s.notReady = s.ready ? null : (w.length > 2 ? join(w, 2) : "the preflight did not say why");
                    break;
                default:
                    break;
            }
        }
        return s;
    }

    private static long num(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String join(String[] w, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < w.length; i++) {
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(w[i]);
        }
        return b.toString();
    }
}

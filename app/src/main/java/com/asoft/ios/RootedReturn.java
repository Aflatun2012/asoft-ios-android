package com.asoft.ios;

/**
 * How the last rooted session came back, in words: from the line of return.outcome (rooted-session-spec R-7.40) and the line
 * of return.cause (R-7.40a), as the root script's status passes them and as the return's broadcast carries them (R-7.42).
 * The cause says who or what asked for the return (the volume keys, iOS itself, the engine's end, a limit) and whether iOS
 * had drawn its first picture by then, which is what "iOS had started" means here. Pure; covered by RootedReturnTest.
 */
final class RootedReturn {
    private RootedReturn() {
    }

    /** The cause words of R-7.40a. */
    static final String[] CAUSES = {"keys", "guest", "asked", "app", "engine", "noready", "nostart", "failed", "manual"};

    static final String NEVER_STOPPED = "Android was never stopped";

    static final String RESTART_TITLE = "Back in Android after a restart";
    static final String RESTART_TEXT = "The iOS 27 session ended with a restart of the phone. The rooted mode's page says how.";

    /** One line of return.cause. Immutable. */
    static final class Cause {
        final String word;
        /** Epoch seconds. */
        final long at;
        /** iOS's first own picture was on the screen when the return began. */
        final boolean booted;
        /** What the line says after that; null when nothing. */
        final String detail;

        Cause(String word, long at, boolean booted, String detail) {
            this.word = word;
            this.at = at;
            this.booted = booted;
            this.detail = detail;
        }
    }

    /** One line of return.outcome. Immutable. */
    static final class Outcome {
        /** "inplace", "failsafe" or "reboot". */
        final String kind;
        final long at;
        /** The rest of the line; null when nothing. */
        final String detail;

        Outcome(String kind, long at, String detail) {
            this.kind = kind;
            this.at = at;
            this.detail = detail;
        }
    }

    /** "<cause> <epoch> <booted|notbooted>[ <detail>]" as a Cause; null when the line is not of that form. */
    static Cause cause(String line) {
        String[] w = head(line, 3);
        if (w == null || !oneOf(w[0], CAUSES) || !digits(w[1]) || !(w[2].equals("booted") || w[2].equals("notbooted"))) {
            return null;
        }
        return new Cause(w[0], Long.parseLong(w[1]), w[2].equals("booted"), w[3]);
    }

    /** "<inplace|failsafe|reboot> <epoch>[ <detail>]" as an Outcome; null when the line is not of that form. */
    static Outcome outcome(String line) {
        String[] w = head(line, 2);
        if (w == null || !oneOf(w[0], new String[] {"inplace", "failsafe", "reboot"}) || !digits(w[1])) {
            return null;
        }
        return new Outcome(w[0], Long.parseLong(w[1]), w[2]);
    }

    /** The first @n words of @line (single spaces between them) and, last, the rest (null when none); null when it has fewer. */
    private static String[] head(String line, int n) {
        if (line == null) {
            return null;
        }
        String[] out = new String[n + 1];
        int at = 0;
        for (int i = 0; i < n; i++) {
            if (at > line.length()) {
                return null;
            }
            int sp = line.indexOf(' ', at);
            String word = sp < 0 ? line.substring(at) : line.substring(at, sp);
            if (word.isEmpty()) {
                return null;
            }
            out[i] = word;
            at = sp < 0 ? line.length() + 1 : sp + 1;
        }
        out[n] = at >= line.length() ? null : line.substring(at);
        return out;
    }

    private static boolean oneOf(String s, String[] words) {
        for (String w : words) {
            if (w.equals(s)) {
                return true;
            }
        }
        return false;
    }

    private static boolean digits(String s) {
        if (s.isEmpty() || s.length() > 18) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** Why the session came back, as a sentence; "" when nothing says. */
    static String why(Cause c) {
        if (c == null) {
            return "";
        }
        switch (c.word) {
            case "keys":
                return "You held both volume keys.";
            case "guest":
                return "iOS asked to go back to Android.";
            case "asked":
                return "A return was asked for.";
            case "app":
                return "The return was asked from the app.";
            case "engine":
                return c.booted ? "The engine ended by itself." : "The engine ended before iOS drew anything.";
            case "noready":
                return "iOS drew nothing within " + (c.detail != null && digits(c.detail) ? c.detail + " s" : "the time it gets")
                        + ", so the session came back by itself.";
            case "nostart":
                return "iOS could not be started within 120 s, so the session came back by itself.";
            case "failed":
                return "The switch to iOS failed, so the session came back by itself.";
            default:
                return "The return was run by hand.";
        }
    }

    /** Whether iOS had started, as a sentence; "" when nothing says. */
    static String booted(Cause c) {
        return c == null ? "" : c.booted ? "iOS 27 had started." : "iOS 27 had not started yet.";
    }

    /** The sentence of why already says that iOS had not started. */
    private static boolean whySaysNotBooted(Cause c) {
        return c.word.equals("noready") || c.word.equals("nostart") || c.word.equals("failed") || c.word.equals("engine") && !c.booted;
    }

    /** The notice's first line, for a return that ended in place. */
    static String title(Outcome o, Cause c) {
        if (o != null && NEVER_STOPPED.equals(o.detail) || c != null && !c.booted) {
            return "iOS 27 did not start";
        }
        return c == null ? "Back in Android" : "Back in Android from iOS 27";
    }

    /** The notice's text, for a return that ended in place. */
    static String text(Outcome o, Cause c) {
        StringBuilder b = new StringBuilder();
        if (o != null && NEVER_STOPPED.equals(o.detail)) {
            b.append("Android was not stopped: nothing was changed.");
        }
        String why = why(c);
        if (!why.isEmpty()) {
            b.append(b.length() == 0 ? "" : " ").append(why);
        }
        if (c != null && !whySaysNotBooted(c) && !(o != null && NEVER_STOPPED.equals(o.detail))) {
            b.append(' ').append(booted(c));
        }
        return b.length() == 0 ? "The iOS 27 session ended." : b.toString();
    }
}

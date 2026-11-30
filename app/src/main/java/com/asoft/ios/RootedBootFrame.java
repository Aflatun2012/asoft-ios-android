package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the boot screen decides that needs no phone: reading the session's files, following the run, what one
 * picture says, folding text into lines. It has no Android classes, no clock and no threads, so a test covers it.
 */
final class RootedBootFrame {
    private RootedBootFrame() {}

    static final String HINT = "To go back to Android, press both volume keys together for 3 seconds.";
    static final String TITLE = "iOS 27";
    static final String TITLE_BACK = "Returning to Android";
    static final String LOGO_ENTRY = "assets/rooted/bootlogo.webp";

    private static final Charset UTF8 = StandardCharsets.UTF_8;
    private static final int TAKE_LIMIT = 1048576;
    private static final int END_LIMIT = 131072;
    private static final int WORD_LIMIT = 4096;
    private static final long DEFAULT_BOUND = 1800;
    private static final long MIN_BOUND = 10;
    private static final long MAX_BOUND = 7200;
    private static final long DRAWS_GRACE_MS = 1500;
    private static final long BACK_GRACE_MS = 20000;
    private static final String NATIVE_MARK = "oneios-display: display projection set to the active mode";
    private static final String STEP_MARK = "=== [";
    private static final String STEP_TAIL = "/5] ";

    /** The command line. Immutable. */
    static final class Order {
        final String apk;
        final String stage;
        final long boundSeconds;
        final boolean alone;
        /** The return's own screen: it follows the return's log, not a boot. */
        final boolean back;

        private Order(String apk, String stage, long boundSeconds, boolean alone, boolean back) {
            this.apk = apk;
            this.stage = stage;
            this.boundSeconds = boundSeconds;
            this.alone = alone;
            this.back = back;
        }
    }

    /** The command line as an order, or null when it cannot be used. */
    static Order order(String[] args) {
        if (args == null || args.length < 2) {
            return null;
        }
        String apk = args[0];
        String stage = args[1];
        if (apk == null || apk.isEmpty() || stage == null || stage.isEmpty()) {
            return null;
        }
        long bound = DEFAULT_BOUND;
        if (args.length >= 3 && args[2] != null) {
            bound = parseBound(args[2]);
        }
        boolean alone = args.length >= 4 && "alone".equals(args[3]);
        boolean back = args.length >= 4 && "back".equals(args[3]);
        return new Order(apk, stage, bound, alone, back);
    }

    /**
     * A number of 1 to 18 ASCII digits (nothing else: no sign, no space) held between the bounds; anything else gives
     * the default. 18 digits always fit a long.
     */
    private static long parseBound(String word) {
        if (word.isEmpty() || word.length() > 18) {
            return DEFAULT_BOUND;
        }
        long number = 0;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c < '0' || c > '9') {
                return DEFAULT_BOUND;
            }
            number = number * 10 + (c - '0');
        }
        return Math.max(MIN_BOUND, Math.min(MAX_BOUND, number));
    }

    /**
     * Adds the whole lines that a growing log gained since position {@code from} and returns the position to go on
     * from. An unfinished last line stays unread until its end arrives.
     */
    static long take(File file, long from, List<String> into) {
        long start = Math.max(0, from);
        if (file == null) {
            return start;
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            if (length == start) {
                return start;
            }
            if (length < start) {
                // The log was started again: read it from its beginning.
                start = 0;
                if (length == 0) {
                    return 0;
                }
            }
            int count = (int) Math.min(length - start, TAKE_LIMIT);
            byte[] piece = new byte[count];
            in.seek(start);
            in.readFully(piece);
            int last = count - 1;
            while (last >= 0 && piece[last] != '\n') {
                last--;
            }
            if (last < 0) {
                // No line end: a full piece is one endless line, which is dropped; a short one may still grow.
                return count == TAKE_LIMIT ? start + count : start;
            }
            if (into != null) {
                splitLines(piece, last, into);
            }
            return start + last + 1;
        } catch (IOException e) {
            return start;
        }
    }

    /** Splits {@code piece[0..lastEnd)} at each LF; the byte at lastEnd is the LF that ends the final line. */
    private static void splitLines(byte[] piece, int lastEnd, List<String> into) {
        int from = 0;
        for (int i = 0; i <= lastEnd; i++) {
            if (piece[i] == '\n') {
                into.add(new String(piece, from, i - from, UTF8).replace("\u0000", ""));
                from = i + 1;
            }
        }
    }

    /** The last 131,072 bytes of a file (all when shorter) as text; "" when it cannot be read. */
    static String end(File file) {
        if (file == null) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long length = in.length();
            int count = (int) Math.min(length, END_LIMIT);
            byte[] bytes = new byte[count];
            in.seek(length - count);
            in.readFully(bytes);
            return new String(bytes, UTF8);
        } catch (IOException e) {
            return "";
        }
    }

    /** The first 4096 bytes of a file as trimmed text; "" when it cannot be read. */
    static String word(File file) {
        if (file == null) {
            return "";
        }
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            int count = (int) Math.min(in.length(), WORD_LIMIT);
            byte[] bytes = new byte[count];
            in.readFully(bytes);
            return new String(bytes, UTF8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** What one picture shows. Immutable. */
    static final class Picture {
        final String title;
        final String line;
        final boolean warn;
        final int bar;
        final long seconds;
        /** The way-back hint (both volume keys) is shown. */
        final boolean hint;
        /** The ring empties as the bar grows (the return's screen) instead of filling. */
        final boolean emptying;

        private Picture(String title, String line, boolean warn, int bar, long seconds, boolean hint,
                boolean emptying) {
            this.title = title;
            this.line = line;
            this.warn = warn;
            this.bar = bar;
            this.seconds = seconds;
            this.hint = hint;
            this.emptying = emptying;
        }

        /** Two pictures with equal keys look the same (the seconds count in steps of 5). */
        String key() {
            // Each text is written with its length in front, so no two different pictures can share a key.
            return title.length() + ":" + title + line.length() + ":" + line + (warn ? "W" : "N") + (hint ? "H" : "-")
                    + bar + "," + (seconds / 5);
        }
    }

    /**
     * The step number of a step line of the return's log ({@code === [<digit>/5] <title> ===}, with or without the
     * time in front of it), else 0.
     */
    static int returnStep(String line) {
        if (line == null) {
            return 0;
        }
        int at = line.indexOf(STEP_MARK);
        if (at < 0 || line.length() < at + STEP_MARK.length() + 3) {
            return 0;
        }
        char digit = line.charAt(at + STEP_MARK.length());
        if (digit < '1' || digit > '9' || !line.startsWith(STEP_TAIL, at + STEP_MARK.length() + 1)) {
            return 0;
        }
        return digit - '0';
    }

    /** The return's screen's line for a step of the return; 0 is before its first step line was read. */
    static String returnCaption(int step) {
        switch (step) {
            case 0:
            case 1:
                return "Ending iOS";
            case 2:
                return "Making sure nothing of iOS is left running";
            case 3:
                return "Starting Android's display again";
            default:
                return "Starting Android";
        }
    }

    /** Follows one run. One per run, used from one thread. */
    static final class Watch {
        private final long startMs;
        private final boolean alone;
        private final long boundMs;
        private final boolean returning;

        private int stage;
        private int returnStep;
        private final RootedBootStage.Reading kept = new RootedBootStage.Reading();
        private boolean back;
        private long backSinceMs;
        private boolean drawing;
        private long drawingSinceMs;
        private boolean nativePanel;

        private Watch(long startMs, boolean alone, long boundMs, boolean returning) {
            this.startMs = startMs;
            this.alone = alone;
            this.boundMs = boundMs;
            this.returning = returning;
        }

        /** A session is watched. */
        Watch(long startMs) {
            this(startMs, false, 0, false);
        }

        /** "alone": the stages by the clock. */
        Watch(long startMs, long boundMs) {
            this(startMs, true, boundMs, false);
        }

        /** The return's own screen: it follows the step lines of the return's log and never leaves by itself. */
        static Watch forReturn(long startMs) {
            return new Watch(startMs, false, 0, true);
        }

        /** Takes new lines of the engine's log (of the return's log for the return's screen). */
        void lines(List<String> newLogLines) {
            if (alone || newLogLines == null || newLogLines.isEmpty()) {
                return;
            }
            if (returning) {
                for (String line : newLogLines) {
                    returnStep = Math.max(returnStep, returnStep(line));
                }
                return;
            }
            RootedBootStage.Reading r = RootedBootStage.follow(newLogLines, stage);
            stage = r.stage;
            if (r.bootBegan) {
                kept.panic = "";
                kept.cause = "";
                kept.exitCode = "";
                kept.lastFault = "";
            }
            if (kept.panic.isEmpty()) {
                kept.panic = r.panic;
            }
            if (!r.cause.isEmpty()) {
                kept.cause = r.cause;
            }
            if (!r.exitCode.isEmpty()) {
                kept.exitCode = r.exitCode;
            }
            if (!r.lastFault.isEmpty()) {
                kept.lastFault = r.lastFault;
            }
        }

        /** Takes what the session's other files say at {@code nowMs}. */
        void look(long nowMs, String stateWord, String displayLogEnd, boolean ready) {
            if (alone || returning) {
                return;
            }
            String state = stateWord == null ? "" : stateWord;
            String display = displayLogEnd == null ? "" : displayLogEnd;
            if (!back && ("returning".equals(state) || "returned".equals(state) || "failed".equals(state))) {
                back = true;
                backSinceMs = nowMs;
            }
            // The engine's ready sign: iOS's compositor has shown a frame of its own. Before it the display helper
            // shows the console's frame (black), which this screen covers.
            if (!drawing && ready) {
                drawing = true;
                drawingSinceMs = nowMs;
            }
            if (display.contains(NATIVE_MARK)) {
                nativePanel = true;
            }
        }

        /** True once the display helper has put the panel on its native mode. */
        boolean panelIsNative() {
            return nativePanel;
        }

        /** Null to stay; else why the boot screen leaves. */
        String leave(long nowMs) {
            if (alone || returning) {
                return null;
            }
            if (drawing && nowMs - drawingSinceMs > DRAWS_GRACE_MS) {
                return "iOS draws";
            }
            if (back && nowMs - backSinceMs > BACK_GRACE_MS) {
                return "back in Android";
            }
            return null;
        }

        /** How long ago iOS drew its first picture, as seen by {@link #look}; -1 while it has not. */
        long drawsForMs(long nowMs) {
            return drawing ? Math.max(0, nowMs - drawingSinceMs) : -1;
        }

        /** What the screen shows at {@code nowMs}. */
        Picture picture(long nowMs) {
            long seconds = Math.max(0, (nowMs - startMs) / 1000);
            if (returning) {
                int bar = Math.min(RootedBootStage.TOP, Math.max(1, returnStep) * 2);
                return new Picture(TITLE_BACK, returnCaption(returnStep), false, bar, seconds, false, true);
            }
            int shownStage = stage;
            String ending = kept.howEnded();
            boolean goingBack = back;
            if (alone) {
                RootedBootStage.Sample sample = RootedBootStage.sample(nowMs - startMs, boundMs);
                shownStage = sample.stage;
                ending = sample.notice;
                goingBack = sample.goingBack;
            }
            String line;
            if (goingBack) {
                line = ending;
            } else if (!ending.isEmpty()) {
                line = ending;
            } else {
                line = RootedBootStage.caption(shownStage);
            }
            boolean warn = goingBack || !ending.isEmpty();
            int bar = goingBack ? 0 : shownStage;
            return new Picture(goingBack ? TITLE_BACK : TITLE, line, warn, bar, seconds, !goingBack, false);
        }
    }

    /** Measures a text; the screen gives a real one, a test a simple one. */
    interface Ruler {
        float width(String text);
    }

    /** The text as lines of whole words, at most {@code maxLines} of them (the last ends in an ellipsis if cut). */
    static List<String> fold(String text, float maxWidth, int maxLines, Ruler ruler) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty() || maxLines < 1) {
            return lines;
        }
        StringBuilder current = new StringBuilder();
        int at = 0;
        while (at < text.length()) {
            int next = text.indexOf(' ', at);
            int stop = next < 0 ? text.length() : next;
            if (stop > at) {
                String word = text.substring(at, stop);
                if (current.length() == 0) {
                    current.append(word);
                } else {
                    String joined = current + " " + word;
                    if (measure(ruler, joined) <= maxWidth) {
                        current.append(' ').append(word);
                    } else {
                        lines.add(current.toString());
                        current.setLength(0);
                        current.append(word);
                    }
                }
            }
            at = stop + 1;
        }
        if (current.length() > 0) {
            lines.add(current.toString());
        }
        if (lines.size() > maxLines) {
            lines = new ArrayList<>(lines.subList(0, maxLines));
            lines.set(maxLines - 1, lines.get(maxLines - 1) + "\u2026");
        }
        return lines;
    }

    private static float measure(Ruler ruler, String text) {
        if (ruler == null) {
            return text.length();
        }
        try {
            float width = ruler.width(text);
            // A value that is not a number is taken as "fits".
            return Float.isNaN(width) ? 0f : width;
        } catch (RuntimeException e) {
            return 0f;
        }
    }

    /** One layout unit in pixels: the smaller side of the panel over 360, so every panel looks alike. */
    static float unit(int width, int height) {
        return Math.min(width, height) / 360f;
    }
}

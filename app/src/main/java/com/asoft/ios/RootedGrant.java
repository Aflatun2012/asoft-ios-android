package com.asoft.ios;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Asking for root once: runs "su -c id" (the only moment a root manager's question may appear) and reads what
 * "id" printed. {@link #read} is pure; {@link #ask} starts a real process. Covered by RootedGrantTest.
 */
final class RootedGrant {
    static final long WAIT_MS = 30_000;

    enum Answer { ALLOWED, REFUSED, NO_SU, NO_ANSWER, FAULT }

    /** What came back. Immutable. */
    static final class Reading {
        final Answer answer;
        final int uid;            // the uid that id printed; -1 when none
        final String seContext;   // the SELinux context that id printed; "" when none
        final String said;        // what the command printed, trimmed, at most 500 characters; or why it could not run

        Reading(Answer answer, int uid, String seContext, String said) {
            this.answer = answer == null ? Answer.FAULT : answer;
            this.uid = uid;
            this.seContext = seContext == null ? "" : seContext;
            this.said = said == null ? "" : RootedShell.oneLine(said);
        }

        boolean isRoot() {
            return answer == Answer.ALLOWED;
        }

        /** One line for the screen. */
        String line() {
            switch (answer) {
                case ALLOWED:
                    return seContext.isEmpty() ? "Root is allowed." : "Root is allowed (" + seContext + ").";
                case REFUSED:
                    return "Root was not allowed. Tap Allow root and accept the root manager's question.";
                case NO_SU:
                    return "This phone has no su that this app can run.";
                case NO_ANSWER:
                    return "The root manager did not answer in " + (WAIT_MS / 1000) + " s.";
                default:
                    return "Asking for root failed: " + said;
            }
        }
    }

    private static final int SAID_MAX = 500;
    private static final int OUTPUT_KEEP = 64 * 1024;

    private RootedGrant() {
    }

    /** Reads the output and exit code of "id". Pure. */
    static Reading read(String idOutput, int exit) {
        String text = idOutput == null ? "" : idOutput;
        int uid = parseUid(text);
        String context = contextAfter(text);
        Answer answer = exit == 0 && uid == 0 ? Answer.ALLOWED : Answer.REFUSED;
        return new Reading(answer, uid, context, cut(text.trim()));
    }

    static Reading ask() {
        return ask(new String[] {"su", "-c", "id"}, WAIT_MS);
    }

    static Reading ask(String[] command, long waitMs) {
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            process = builder.start();
        } catch (IOException e) {
            return new Reading(Answer.NO_SU, -1, "", e.getMessage() == null ? "" : e.getMessage());
        } catch (RuntimeException e) {
            return fault(e);
        }
        try {
            try {
                process.getOutputStream().close();
            } catch (IOException e) {
                // The command may already be gone; it gets no input either way.
            }
            ByteArrayOutputStream collected = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> collect(process.getInputStream(), collected), "RootedGrant-output");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(waitMs, TimeUnit.MILLISECONDS)) {
                RootedShell.destroyTree(process);
                return new Reading(Answer.NO_ANSWER, -1, "", "the root manager gave no answer in " + (waitMs / 1000) + " s");
            }
            // Something else may keep the pipe open: the reader gets 2 s, then what it has is what there is.
            reader.join(2_000);
            String output;
            synchronized (collected) {
                output = new String(collected.toByteArray(), StandardCharsets.UTF_8);
            }
            return read(output, process.exitValue());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fault(e);
        } catch (RuntimeException e) {
            return fault(e);
        } finally {
            if (process.isAlive()) {
                RootedShell.destroyTree(process);
            }
            RootedShell.closeLater(process.getInputStream());
        }
    }

    // ---- reading the text of id ----

    private static void collect(InputStream in, ByteArrayOutputStream into) {
        byte[] buffer = new byte[4096];
        try (InputStream stream = in) {
            int n;
            while ((n = stream.read(buffer)) != -1) {
                synchronized (into) {
                    // Keep the start only; the rest is read and thrown away so that the command never blocks.
                    int room = OUTPUT_KEEP - into.size();
                    if (room > 0) {
                        into.write(buffer, 0, Math.min(n, room));
                    }
                }
            }
        } catch (IOException e) {
            // The process was destroyed: what was read so far stays.
        }
    }

    private static Reading fault(Exception e) {
        String message = e.getMessage();
        return new Reading(Answer.FAULT, -1, "", message == null ? e.getClass().getSimpleName() : message);
    }

    private static int parseUid(String text) {
        int at = wordStart(text, "uid=");
        if (at < 0) {
            return -1;
        }
        int from = at + 4;
        int to = from;
        while (to < text.length() && text.charAt(to) >= '0' && text.charAt(to) <= '9') {
            to++;
        }
        if (to == from) {
            return -1;
        }
        try {
            return Integer.parseInt(text.substring(from, to));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String contextAfter(String text) {
        int at = wordStart(text, "context=");
        if (at < 0) {
            return "";
        }
        int from = at + 8;
        int to = from;
        while (to < text.length() && !Character.isWhitespace(text.charAt(to))) {
            to++;
        }
        return text.substring(from, to);
    }

    /** Index of the first occurrence of key that begins a word (not "euid=" for "uid="), or -1. */
    private static int wordStart(String text, String key) {
        int at = text.indexOf(key);
        while (at >= 0) {
            if (at == 0 || !isWordChar(text.charAt(at - 1))) {
                return at;
            }
            at = text.indexOf(key, at + 1);
        }
        return -1;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static String cut(String s) {
        if (s.length() <= SAID_MAX) {
            return s;
        }
        int end = SAID_MAX;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }
}

package com.asoft.ios;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The root grant: the one `su -c id` the app runs when the user enters the rooted mode (the only moment a root
 * manager's prompt may come). `id` prints the uid and SELinux context and changes nothing. Blocks for up to
 * [TIMEOUT_MS] (the manager shows its prompt meanwhile), so call it off the main thread. Parsing is pure (RootedGrantTest).
 */
final class RootedGrant {
    private RootedGrant() {}

    static final long TIMEOUT_MS = 30_000;

    enum State { GRANTED, DENIED, NOT_FOUND, TIMEOUT, ERROR }

    static final class Result {
        final State state;
        /** The uid `id` printed; -1 = none. */
        final int uid;
        /** SELinux context, e.g. "u:r:ksu:s0"; "" = none. */
        final String context;
        /** What su printed (trimmed, 500 characters at most), or why it could not run. */
        final String output;

        Result(State state, int uid, String context, String output) {
            this.state = state;
            this.uid = uid;
            this.context = context;
            this.output = output;
        }

        boolean granted() {
            return state == State.GRANTED;
        }

        /** One line for the screen. */
        String words() {
            switch (state) {
                case GRANTED:
                    return "Root is allowed" + (context.isEmpty() ? "." : " (" + context + ").");
                case DENIED:
                    return "Root was not allowed. Tap Allow root and accept the root manager's question.";
                case NOT_FOUND:
                    return "This phone has no su that this app can run.";
                case TIMEOUT:
                    return "The root manager did not answer in " + TIMEOUT_MS / 1000 + " s.";
                default:
                    return "Asking for root failed: " + output;
            }
        }
    }

    private static final Pattern UID = Pattern.compile("\\buid=(\\d+)");
    private static final Pattern CONTEXT = Pattern.compile("\\bcontext=(\\S+)");

    /** Root = exit 0 and uid 0. */
    static Result parse(String output, int exitCode) {
        Matcher u = UID.matcher(output);
        int uid = u.find() ? Integer.parseInt(u.group(1)) : -1;
        Matcher c = CONTEXT.matcher(output);
        String context = c.find() ? c.group(1) : "";
        State st = exitCode == 0 && uid == 0 ? State.GRANTED : State.DENIED;
        String o = output.trim();
        return new Result(st, uid, context, o.length() > 500 ? o.substring(0, 500) : o);
    }

    static Result ask() {
        return ask(new String[] {"su", "-c", "id"}, TIMEOUT_MS);
    }

    static Result ask(String[] command, long timeoutMs) {
        final Process proc;
        try {
            proc = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            return new Result(State.NOT_FOUND, -1, "", e.getMessage() == null ? "" : e.getMessage());
        }
        try {
            proc.getOutputStream().close();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = proc.getInputStream()) {
                    byte[] b = new byte[2048];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        synchronized (out) {
                            out.write(b, 0, n);
                        }
                    }
                } catch (IOException ignored) {
                    // killed
                }
            }, "rooted-su-id");
            reader.setDaemon(true);
            reader.start();
            if (!proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                return new Result(State.TIMEOUT, -1, "", "no answer after " + timeoutMs / 1000 + " s");
            }
            reader.join(2000);
            String text;
            synchronized (out) {
                text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return parse(text, proc.exitValue());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            String m = e.getMessage();
            return new Result(State.ERROR, -1, "", m == null ? e.getClass().getSimpleName() : m);
        } finally {
            proc.destroy();
        }
    }
}

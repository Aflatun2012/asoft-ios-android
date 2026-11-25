package com.asoft.ios;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;

/**
 * Runs the root script's verbs: each as `su -c <launcher>` (RootedLauncher) with the script's hash, and the answer
 * read back as a [RootedReply]. The script is the copy inside the app (assets/rooted/asoft_root.sh), taken
 * whole, and the launcher text is built from the template next to it (assets/rooted/asoft_launcher.sh.in). The script is
 * refused when it is not plain LF text: a script that was checked out with CRLF line endings cannot run
 * under Android's sh, and no hash made of those bytes should make it look pinned.
 */
final class RootedRoot {
    static final class Result {
        final RootedReply reply;
        final RootedShell.Outcome end;

        Result(RootedReply reply, RootedShell.Outcome end) {
            this.reply = reply;
            this.end = end;
        }

        boolean ok() {
            return end.fault == null && reply.worked(end.exit);
        }

        /** One line why the verb did not work; null when it did. */
        String problem() {
            if (ok()) {
                return null;
            }
            if (end.fault != null) {
                return end.fault;
            }
            if (end.stopped) {
                return "stopped";
            }
            if (end.cutOff && reply.refusedText == null) {
                return "the root side gave no reply in time";
            }
            String p = reply.trouble(end.exit);
            if (p == null) {
                return "the root side gave no reply";
            }
            // su itself (not our script) said something: show it
            if (reply.okText == null && reply.refusedText == null && reply.failedText == null
                    && !end.errors.trim().isEmpty()) {
                return p + " (" + end.errors.trim().split("\n")[0] + ")";
            }
            return p;
        }
    }

    static final long DEFAULT_SILENCE_MS = 120_000, TOTAL_MS = 30 * 60_000L;

    private final byte[] script;
    private final String sha256;
    private final String template;
    private final List<String> launch;
    private final RootedLauncher.Layout layout;
    private final Set<RootedShell> running = ConcurrentHashMap.newKeySet();
    private volatile boolean cancelled;

    RootedRoot(byte[] script, String template, List<String> launch, RootedLauncher.Layout layout) {
        String why = scriptProblem(script);
        if (why != null) {
            throw new IllegalArgumentException(why);
        }
        this.script = script;
        this.sha256 = sha256(script);
        this.template = template;
        this.launch = launch;
        this.layout = layout;
    }

    /** The app's own copy of the script and of the launcher template, run through `su -c`. */
    static RootedRoot of(Context c) throws IOException {
        try (InputStream in = c.getAssets().open(RootedLauncher.ASSET);
                InputStream tin = c.getAssets().open(RootedLauncher.TEMPLATE_ASSET)) {
            byte[] script = readAll(in);
            String template = new String(readAll(tin), java.nio.charset.StandardCharsets.UTF_8);
            return new RootedRoot(script, template, Arrays.asList("su", "-c"), RootedLauncher.Layout.PHONE);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[1 << 14];
        int n;
        while ((n = in.read(b)) > 0) {
            out.write(b, 0, n);
        }
        return out.toByteArray();
    }

    /** null when @bytes is a shell script that can be pinned: LF text for Android's sh, one MiB at most. */
    static String scriptProblem(byte[] bytes) {
        if (bytes.length < 16 || bytes.length > 1_048_576) {
            return "the script in the app has " + bytes.length + " bytes";
        }
        for (byte b : bytes) {
            if (b == '\r') {
                return "the script in the app has CR line endings (a CRLF checkout): Android's sh cannot run it";
            }
        }
        String head = new String(bytes, 0, Math.min(bytes.length, 20), java.nio.charset.StandardCharsets.ISO_8859_1);
        if (!head.startsWith("#!/system/bin/sh\n")) {
            return "the script in the app does not start with #!/system/bin/sh";
        }
        return null;
    }

    static String sha256(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
            StringBuilder s = new StringBuilder();
            for (byte x : d) {
                s.append(String.format("%02x", x & 0xff));
            }
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    String scriptSha256() {
        return sha256;
    }

    Result run(RootedLauncher.Verb verb, List<String> args, RootedShell.Source data, long silenceMs) {
        return run(verb, args, data, silenceMs, null);
    }

    /** The same; @onStep (when not null) gets the text of each {@code @@STEP} line as it comes, on the reading thread. */
    Result run(RootedLauncher.Verb verb, List<String> args, RootedShell.Source data, long silenceMs,
            java.util.function.Consumer<String> onStep) {
        String command = RootedLauncher.launcher(template, verb, args, sha256, script.length, layout);
        RootedShell.Source input;
        switch (verb.input) {
            case OWN_SCRIPT:
                input = out -> out.write(script);
                break;
            case PAYLOAD:
                if (data == null) {
                    throw new IllegalArgumentException(verb.word + " was called without its data");
                }
                input = data;
                break;
            default:
                input = null;
                break;
        }
        return exec(command, input, silenceMs, onStep);
    }

    /** A text of its own through the same `su -c` (RootedDev's tools): no stdin, the same cancel tracking. */
    Result runText(String command, long silenceMs) {
        return exec(command, null, silenceMs, null);
    }

    private Result exec(String command, RootedShell.Source input, long silenceMs,
            java.util.function.Consumer<String> onStep) {
        RootedShell sh = new RootedShell(command, launch);
        running.add(sh);
        RootedReply reply = new RootedReply();
        try {
            if (cancelled) {
                sh.stop();
            }
            RootedShell.Outcome end = sh.run(input, line -> {
                String step = reply.add(line);
                if (step != null && onStep != null) {
                    onStep.accept(step);
                }
            }, () -> silenceMs, TOTAL_MS);
            return new Result(reply, end);
        } finally {
            running.remove(sh);
        }
    }

    /** Ends the verbs that run now, and refuses the next ones until [reset]. */
    void cancel() {
        cancelled = true;
        for (RootedShell s : new ArrayList<>(running)) {
            s.stop();
        }
    }

    void reset() {
        cancelled = false;
    }
}

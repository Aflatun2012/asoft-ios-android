package com.asoft.ios;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * One `su -c <command>` whose stdin the app writes while it reads stdout line by line: the root script's verbs
 * that take the script or a file on stdin go through here. Blocks until su ends; call it off the main thread.
 * A run with no output and no stdin progress for longer than the silence limit, or longer than the total limit,
 * is killed; when the feed fails for any reason but root closing the pipe, su is killed, so root never takes a
 * short stream for a whole one (its size and hash checks would refuse it anyway).
 *
 * Adapted from OneOS's RootShell (Apache-2.0, see ROOTED-MODE-CREDITS.md), in Java. What runs the command is
 * a parameter ("su", "-c" on the phone; a plain shell in the tests).
 */
final class RootedShell {
    /** Writes stdin; returns normally when everything is written (RootedShell closes the stream). */
    interface Feed {
        void write(OutputStream out) throws IOException;
    }

    static final class End {
        /** Exit code of su; null when it never started or was killed. */
        final Integer exitCode;
        /** The last few kB su printed on stderr. */
        final String stderr;
        final boolean cancelled, killed;
        /** Could not start su, or the feed failed (its message); null otherwise. */
        final String error;
        /** Bytes written to stdin. */
        final long written;

        End(Integer exitCode, String stderr, boolean cancelled, boolean killed, String error, long written) {
            this.exitCode = exitCode;
            this.stderr = stderr;
            this.cancelled = cancelled;
            this.killed = killed;
            this.error = error;
            this.written = written;
        }
    }

    private final List<String> launch;
    private final String command;
    private volatile Process process;
    private volatile boolean cancelled, killed;

    RootedShell(String command) {
        this(command, Arrays.asList("su", "-c"));
    }

    RootedShell(String command, List<String> launch) {
        this.command = command;
        this.launch = launch;
    }

    void cancel() {
        cancelled = true;
        Process p = process;
        if (p != null) {
            p.destroyForcibly();
        }
    }

    /** Writing to su's stdin failed: root closed it or ended. */
    private static final class PipeClosed extends IOException {
        PipeClosed(IOException cause) {
            super(cause.getMessage(), cause);
        }
    }

    End run(Feed feed, Consumer<String> onLine, LongSupplier silenceLimitMs, long totalLimitMs) {
        if (cancelled) {
            return new End(null, "", true, false, null, 0);
        }
        List<String> cmd = new ArrayList<>(launch);
        cmd.add(command);
        final Process proc;
        try {
            proc = new ProcessBuilder(cmd).start();
        } catch (IOException e) {
            return new End(null, "", false, false, "su could not be started: " + e.getMessage(), 0);
        }
        process = proc;
        final AtomicLong activity = new AtomicLong(System.currentTimeMillis());
        final long started = activity.get();
        final AtomicLong written = new AtomicLong(0);
        final StringBuilder stderr = new StringBuilder();
        final AtomicReference<String> feedError = new AtomicReference<>(null);

        Thread errReader = new Thread(() -> {
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) {
                    synchronized (stderr) {
                        if (stderr.length() > 8192) {
                            stderr.delete(0, 4096);
                        }
                        stderr.append(l.length() > 500 ? l.substring(0, 500) : l).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // the stream ends with the process
            }
        }, "rooted-stderr");
        errReader.setDaemon(true);
        errReader.start();

        Thread writer = new Thread(() -> {
            OutputStream counting = new FilterOutputStream(proc.getOutputStream()) {
                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    try {
                        out.write(b, off, len);
                    } catch (IOException e) {
                        throw new PipeClosed(e);
                    }
                    written.addAndGet(len);
                    activity.set(System.currentTimeMillis());
                }

                @Override
                public void write(int b) throws IOException {
                    write(new byte[] {(byte) b}, 0, 1);
                }

                @Override
                public void flush() throws IOException {
                    try {
                        out.flush();
                    } catch (IOException e) {
                        throw new PipeClosed(e);
                    }
                }
            };
            try {
                if (feed != null) {
                    feed.write(counting);
                }
                counting.flush();
            } catch (PipeClosed e) {
                // Root closed stdin (it has what it needs, or it refused): its reply says what happened.
            } catch (Throwable t) {
                // The source failed (a file, an asset): never let root take what arrived so far for the whole file.
                feedError.set(t.getClass().getSimpleName() + ": " + t.getMessage());
                killed = true;
                proc.destroyForcibly();
            } finally {
                try {
                    proc.getOutputStream().close();
                } catch (IOException ignored) {
                    // already closed
                }
            }
        }, "rooted-stdin");
        writer.setDaemon(true);
        writer.start();

        Thread watchdog = new Thread(() -> {
            while (proc.isAlive()) {
                long now = System.currentTimeMillis();
                if (now - activity.get() > silenceLimitMs.getAsLong() || now - started > totalLimitMs) {
                    killed = true;
                    proc.destroyForcibly();
                    break;
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }, "rooted-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();

        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) {
                activity.set(System.currentTimeMillis());
                onLine.accept(l);
            }
        } catch (IOException e) {
            // Killed or cancelled: the stream simply ends.
        } finally {
            try {
                if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                    killed = true;
                    proc.destroyForcibly();
                }
            } catch (InterruptedException e) {
                killed = true;
                proc.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            try {
                writer.join(5000);
                errReader.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            watchdog.interrupt();
            process = null;
        }
        Integer exit = null;
        if (!proc.isAlive()) {
            try {
                exit = proc.exitValue();
            } catch (IllegalThreadStateException ignored) {
                // still running: no exit code
            }
        }
        String err;
        synchronized (stderr) {
            err = stderr.toString();
        }
        return new End(killed || cancelled ? null : exit, err, cancelled, killed, feedError.get(), written.get());
    }
}

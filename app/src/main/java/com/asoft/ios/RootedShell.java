package com.asoft.ios;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * One command run as root: a process ("su", "-c", text) that is fed on standard input, read line by line on
 * standard output, and watched for silence and for running too long. It blocks until the process has ended, so
 * the app calls it off the main thread. One instance serves one {@link #run}.
 *
 * <p>What "destroyed" means here. This class ends the process it started with {@code Process.destroyForcibly()} and
 * nothing else: it does not look for descendants (Android has no way to). On a phone that process is the {@code su}
 * client; the root command behind it may be one the app is not allowed to signal, and it (or, in a test, a child of
 * the shell) may keep the pipes open after the destroy. So {@code stopped} and {@code cutOff} say what this class
 * did, not that the root command is gone. {@code run} never waits for a pipe to end after a destroy: it returns
 * within about 2 s plus its end waits, closes its own ends of the three streams, and leaves a reader that is still
 * blocked behind as a daemon thread that holds nothing but its stream (what it reads later reaches nobody). A
 * source that is still inside {@code pour} at the end is treated the same way after one interrupt and a wait.
 *
 * <p>Not pure: it starts a real process. Covered by RootedShellTest, which runs real "sh -c" commands.
 */
final class RootedShell {

    /** Supplies what goes to the command's standard input. */
    interface Source {
        void pour(OutputStream sink) throws IOException;
    }

    /** How one run ended. Immutable. */
    static final class Outcome {
        final Integer exit;     // the command's exit code; null when it never started, was stopped, or was cut off
        final String errors;    // the end of what the command wrote to standard error ("" when nothing)
        final boolean stopped;  // stop() was called
        final boolean cutOff;   // this class ended the process: a limit passed, or the source failed
        final String fault;     // it could not be started, or the source failed (one line); null otherwise
        final long sent;        // bytes written to standard input

        private Outcome(Integer exit, String errors, boolean stopped, boolean cutOff, String fault, long sent) {
            this.exit = exit;
            this.errors = errors;
            this.stopped = stopped;
            this.cutOff = cutOff;
            this.fault = fault;
            this.sent = sent;
        }
    }

    private static final int ERRORS_MAX = 8192;
    private static final int ERRORS_DROP = 4096;
    private static final int ERROR_LINE_MAX = 500;
    private static final int OUTPUT_LINE_MAX = 16384;
    private static final int PIECE = 4096;
    private static final int FAULT_MAX = 500;
    private static final long TICK_MS = 250;
    private static final long SETTLE_NS = TimeUnit.SECONDS.toNanos(2);
    private static final long END_PROCESS_NS = TimeUnit.SECONDS.toNanos(10);
    private static final long END_INPUT_MS = 5_000;
    private static final long END_ERRORS_MS = 1_000;
    /** Marks the end of standard output in the queue; compared by identity. */
    private static final String END = new String("end of output");

    private final List<String> argv;
    private final Object lock = new Object();
    private final AtomicBoolean used = new AtomicBoolean();
    private Process process;                  // guarded by lock
    private boolean stopped;                  // guarded by lock

    private final Object outLock = new Object();
    private final StringBuilder outCurrent = new StringBuilder();      // the unfinished output line, guarded by outLock

    private final Object errorLock = new Object();
    private final StringBuilder errorsKept = new StringBuilder();      // finished lines, guarded by errorLock
    private final StringBuilder errorsCurrent = new StringBuilder();   // the unfinished line, guarded by errorLock
    private boolean errorsClosed;                                      // guarded by errorLock

    private final AtomicLong sent = new AtomicLong();
    private volatile boolean cutOff;
    private volatile boolean finished;        // the run is over: late failures of helper threads are ignored
    private String fault;                     // guarded by this
    private volatile long lastActivityNs;
    private volatile long lastReadNs;         // the last time the output reader read data or queued a line
    private volatile boolean pending;         // the reader holds a line that is not in the queue yet
    private boolean sealed;                   // the outcome is decided: the source can change nothing; guarded by this

    private Thread outputThread;              // calling thread only, as the fields below
    private Thread errorThread;
    private Thread inputThread;
    private boolean deadKnown;
    private long deadAtNs;
    private boolean reinterrupt;
    private boolean waitsCut;                 // an interrupt after the process ended by itself: no more waits
    private boolean released;
    private boolean consumerFailed;
    private Error pendingError;

    RootedShell(String commandText) {
        this(commandText, null);
    }

    RootedShell(String commandText, List<String> prefix) {
        List<String> all = new ArrayList<>();
        if (prefix == null) {
            all.addAll(Arrays.asList("su", "-c"));
        } else {
            all.addAll(prefix);
        }
        all.add(commandText == null ? "" : commandText);
        this.argv = all;
    }

    /** Ends the process now (or prevents it from starting). Safe from any thread, at any time, any number of times. */
    void stop() {
        Process p;
        synchronized (lock) {
            stopped = true;
            p = process;
        }
        seal();
        if (p != null) {
            destroyTree(p);
        }
    }

    Outcome run(Source source, Consumer<String> eachLine, LongSupplier quietLimitMs, long wholeLimitMs) {
        if (!used.compareAndSet(false, true)) {
            throw new IllegalStateException("a RootedShell serves one run only");
        }
        if (isStopped()) {
            return new Outcome(null, "", true, false, null, 0);
        }
        final Process p;
        try {
            p = new ProcessBuilder(argv).start();     // no lock is held here: stop() never waits for a start
        } catch (IOException | RuntimeException e) {
            return new Outcome(null, "", false, false, oneLine("could not start su: " + messageOf(e)), 0);
        }
        synchronized (lock) {
            process = p;
            if (stopped) {
                destroyTree(p);     // a stop() came while the process was starting
            }
        }
        Outcome outcome;
        try {
            outcome = drive(p, source, eachLine, quietLimitMs, wholeLimitMs);
        } finally {
            // Also the way out when something unexpected was thrown: nothing is left running or open.
            if (p.isAlive()) {
                destroyTree(p);
            }
            release(p);
        }
        if (reinterrupt) {
            Thread.currentThread().interrupt();
        }
        if (pendingError != null) {
            throw pendingError;
        }
        return outcome;
    }

    private Outcome drive(Process p, Source source, Consumer<String> eachLine, LongSupplier quiet, long whole) {
        final long startNs = System.nanoTime();
        lastActivityNs = startNs;
        lastReadNs = startNs;
        final BlockingQueue<String> lines = new ArrayBlockingQueue<>(64);
        outputThread = daemon(() -> readOutput(p.getInputStream(), lines), "RootedShell-stdout");
        errorThread = daemon(() -> drainErrors(p.getErrorStream()), "RootedShell-stderr");
        inputThread = daemon(() -> feed(p, source), "RootedShell-stdin");
        outputThread.start();
        errorThread.start();
        inputThread.start();

        readPhase(p, lines, eachLine, quiet, whole, startNs);
        if (!waitsCut) {
            endPhase(p, quiet, whole, startNs);
        }
        seal();     // from here on nothing the source does can change the outcome

        // The end waits of the input and error threads.
        awaitThread(inputThread, END_INPUT_MS);
        awaitThread(errorThread, END_ERRORS_MS);
        release(p);

        boolean wasStopped = isStopped();
        Integer exit = null;
        if (!wasStopped && !cutOff && !p.isAlive()) {
            exit = p.exitValue();
        }
        String faultText;
        synchronized (this) {
            faultText = fault;
        }
        return new Outcome(exit, errorsText(), wasStopped, cutOff, faultText, sent.get());
    }

    // ---- the calling thread ----

    /** Takes lines off the queue and hands them on, looking at the limits all the time. */
    private void readPhase(Process p, BlockingQueue<String> lines, Consumer<String> eachLine, LongSupplier quiet,
                           long whole, long startNs) {
        while (true) {
            tick(p, quiet, whole, startNs);
            if (waitsCut) {
                finishReading(p, lines, eachLine);
                return;
            }
            if (deadKnown) {
                long now = System.nanoTime();
                if (cutOff || isStopped()) {
                    // This class ended the process: whatever holds the pipe, reading ends 2 s later.
                    if (now - deadAtNs > SETTLE_NS) {
                        finishReading(p, lines, eachLine);
                        return;
                    }
                } else if (lines.isEmpty() && !pending && now - Math.max(deadAtNs, lastReadNs) > SETTLE_NS) {
                    // The process ended by itself, nothing waits for the consumer and nothing was read for 2 s.
                    finishReading(p, lines, eachLine);
                    return;
                }
            }
            String line;
            try {
                line = lines.poll(TICK_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                noteInterrupt(p);
                continue;
            }
            if (line == END) {
                return;
            }
            if (line != null) {
                deliver(p, line, eachLine);
            }
        }
    }

    /** Reading stops with the pipe still open: the lines that wait and what was read of the unfinished one go on. */
    private void finishReading(Process p, BlockingQueue<String> lines, Consumer<String> eachLine) {
        List<String> waiting = new ArrayList<>();
        lines.drainTo(waiting);
        for (String line : waiting) {
            if (line != END) {
                deliver(p, line, eachLine);
            }
        }
        String tail;
        synchronized (outLock) {
            tail = takeTail();
        }
        if (tail != null) {
            deliver(p, tail, eachLine);
        }
    }

    private void deliver(Process p, String line, Consumer<String> eachLine) {
        if (eachLine != null && !consumerFailed && !isStopped()) {
            try {
                eachLine.accept(line);
            } catch (RuntimeException e) {
                consumerFailed = true;
                fail(p, e, true);
            } catch (Error e) {
                consumerFailed = true;
                pendingError = e;
                fail(p, e, true);
            }
        }
        lastActivityNs = System.nanoTime();
    }

    /** The output has ended: the process gets 10 s to end too. */
    private void endPhase(Process p, LongSupplier quiet, long whole, long startNs) {
        long beganNs = System.nanoTime();
        while (p.isAlive() && !cutOff && !isStopped() && !waitsCut) {
            if (System.nanoTime() - beganNs > END_PROCESS_NS) {
                cutOff = true;
                seal();
                destroyTree(p);
                return;
            }
            tick(p, quiet, whole, startNs);
            try {
                p.waitFor(TICK_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                noteInterrupt(p);
            }
        }
    }

    /** One look at the interrupt flag, at stop(), at the process and at both limits. */
    private void tick(Process p, LongSupplier quiet, long whole, long startNs) {
        if (Thread.currentThread().isInterrupted()) {
            noteInterrupt(p);
        }
        long now = System.nanoTime();
        boolean stoppedNow = isStopped();
        if (!deadKnown && (stoppedNow || cutOff || !p.isAlive())) {
            deadKnown = true;
            deadAtNs = now;
            if (!cutOff && !stoppedNow) {
                seal();     // it ended by itself
            }
        }
        if (cutOff || stoppedNow) {
            return;
        }
        boolean tooLong = whole <= 0 || (now - startNs) / 1_000_000L > whole;
        boolean tooQuiet = false;
        if (quiet != null) {
            try {
                long limit = quiet.getAsLong();
                tooQuiet = limit <= 0 || (now - lastActivityNs) / 1_000_000L > limit;
            } catch (Throwable t) {
                fail(p, t, true);
                return;
            }
        }
        if (tooLong || tooQuiet) {
            cutOff = true;
            seal();
            destroyTree(p);
            deadKnown = true;
            deadAtNs = now;
        }
    }

    private void noteInterrupt(Process p) {
        Thread.interrupted();       // cleared so that the waits can go on; set again when run returns
        reinterrupt = true;
        if (!p.isAlive() || isStopped()) {
            waitsCut = true;        // the outcome is decided: the interrupt only cuts the waits short
            return;
        }
        cutOff = true;
        seal();
        destroyTree(p);
    }

    private boolean isStopped() {
        synchronized (lock) {
            return stopped;
        }
    }

    private synchronized void seal() {
        sealed = true;
    }

    private void awaitThread(Thread t, long ms) {
        if (t == null) {
            return;
        }
        if (t == inputThread && t.isAlive()) {
            // The source is still pouring (or blocked): it will not be told to stop by anything else.
            finished = true;
            t.interrupt();
        }
        if (waitsCut) {
            return;
        }
        try {
            t.join(ms);
        } catch (InterruptedException e) {
            reinterrupt = true;
            waitsCut = true;
        }
    }

    /** The run is over: late failures count for nothing, the streams are closed (once), the error text is final. */
    private void release(Process p) {
        finished = true;
        synchronized (errorLock) {
            errorsClosed = true;
        }
        if (released) {
            return;
        }
        released = true;
        Thread in = inputThread;
        if (in != null && in.isAlive()) {
            in.interrupt();
        }
        closeLater(p.getInputStream(), p.getErrorStream(), p.getOutputStream());
    }

    private String errorsText() {
        synchronized (errorLock) {
            StringBuilder all = new StringBuilder(errorsKept);
            all.append(errorsCurrent);
            if (all.length() > 0 && all.charAt(all.length() - 1) == '\n') {
                all.setLength(all.length() - 1);
            }
            return all.toString();
        }
    }

    // ---- helper threads ----

    /** Reads standard output into lines of bounded length; the calling thread takes them from the queue. */
    private void readOutput(InputStream in, BlockingQueue<String> lines) {
        List<String> complete = new ArrayList<>();
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buffer = new char[4096];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                long now = System.nanoTime();
                lastActivityNs = now;
                lastReadNs = now;
                synchronized (outLock) {
                    for (int i = 0; i < n; i++) {
                        char c = buffer[i];
                        if (c == '\n') {
                            int end = outCurrent.length();
                            if (end > 0 && outCurrent.charAt(end - 1) == '\r') {
                                end--;
                            }
                            complete.add(cutLine(outCurrent, end));
                            outCurrent.setLength(0);
                        } else if (outCurrent.length() <= OUTPUT_LINE_MAX) {
                            outCurrent.append(c);   // one more than the limit: room for a "\r" that goes at the line end
                        }
                    }
                }
                for (String line : complete) {
                    if (!enqueue(lines, line)) {
                        return;
                    }
                }
                complete.clear();
            }
        } catch (IOException e) {
            // The stream was closed or broke: the end of the output, with what was read so far.
        }
        String tail;
        synchronized (outLock) {
            tail = takeTail();
        }
        if (tail != null && !enqueue(lines, tail)) {
            return;
        }
        enqueue(lines, END);
    }

    /** The unfinished line as one piece (and forgotten), or null when there is none. Called with outLock held. */
    private String takeTail() {
        if (outCurrent.length() == 0) {
            return null;
        }
        String tail = cutLine(outCurrent, outCurrent.length());
        outCurrent.setLength(0);
        return tail;
    }

    /** The first {@code end} characters of text, at most OUTPUT_LINE_MAX, and never half of a surrogate pair. */
    private static String cutLine(StringBuilder text, int end) {
        int n = Math.min(end, OUTPUT_LINE_MAX);
        if (end > n && n > 0 && Character.isHighSurrogate(text.charAt(n - 1))) {
            n--;
        }
        return text.substring(0, n);
    }

    /** Puts an item in the queue; false when the run is over and nobody will take it. */
    private boolean enqueue(BlockingQueue<String> lines, String item) {
        pending = true;
        try {
            while (!finished) {
                if (lines.offer(item, TICK_MS, TimeUnit.MILLISECONDS)) {
                    lastReadNs = System.nanoTime();
                    return true;
                }
            }
        } catch (InterruptedException e) {
            // Left behind at the end of the run.
        } finally {
            pending = false;
        }
        return false;
    }

    private void feed(Process p, Source source) {
        OutputStream out = p.getOutputStream();
        try {
            if (source != null) {
                Sink sink = new Sink(out);
                try {
                    source.pour(sink);
                } catch (Throwable t) {
                    // A closed pipe is the command's business; anything else is the source's own failure.
                    if (!sink.failed) {
                        fail(p, t, false);
                    }
                }
            }
        } finally {
            try {
                out.flush();
                out.close();
            } catch (IOException e) {
                // The command has already gone: nothing is left to close.
            }
        }
    }

    private void drainErrors(InputStream in) {
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buffer = new char[4096];
            int n;
            while ((n = reader.read(buffer)) != -1) {
                synchronized (errorLock) {
                    if (errorsClosed) {
                        return;
                    }
                    for (int i = 0; i < n; i++) {
                        takeErrorChar(buffer[i]);
                    }
                }
            }
        } catch (IOException e) {
            // The stream was closed or broke: what was read so far (the unfinished line too) stays.
        }
    }

    /** Called with errorLock held. */
    private void takeErrorChar(char c) {
        if (c == '\n') {
            int end = errorsCurrent.length();
            if (end > 0 && errorsCurrent.charAt(end - 1) == '\r') {
                end--;
            }
            errorsKept.append(errorsCurrent, 0, Math.min(end, ERROR_LINE_MAX)).append('\n');
            errorsCurrent.setLength(0);
            if (errorsKept.length() > ERRORS_MAX) {
                errorsKept.delete(0, ERRORS_DROP);
            }
        } else if (errorsCurrent.length() < ERROR_LINE_MAX) {
            errorsCurrent.append(c);
        }
    }

    /**
     * The source, the line consumer or the limit supplier failed: record the first fault and end the process. A source
     * that fails once the outcome is decided changes nothing.
     */
    private void fail(Process p, Throwable t, boolean ofTheCaller) {
        synchronized (this) {
            if (sealed && !ofTheCaller) {
                return;
            }
            sealed = true;
            if (fault == null) {
                String name = t.getClass().getSimpleName();
                if (name.isEmpty()) {
                    name = t.getClass().getName();
                }
                String message = t.getMessage();
                fault = oneLine(message == null ? name : name + ": " + message);
            }
            cutOff = true;
        }
        destroyTree(p);
    }

    /** What the source writes into. It passes writes on in pieces, counts them, and tells a closed pipe from the source's failure. */
    private final class Sink extends OutputStream {
        private final OutputStream out;
        volatile boolean failed;

        Sink(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            int done = 0;
            while (done < len) {
                int piece = Math.min(PIECE, len - done);
                if (failed) {
                    throw new IOException("standard input is closed");
                }
                try {
                    out.write(b, off + done, piece);
                    out.flush();
                } catch (IOException e) {
                    failed = true;
                    throw e;
                }
                sent.addAndGet(piece);
                lastActivityNs = System.nanoTime();
                done += piece;
            }
        }

        @Override
        public void flush() {
            // Every piece is flushed at once.
        }

        @Override
        public void close() {
            try {
                out.close();
            } catch (IOException e) {
                // Nothing to report: the next write will find the stream closed.
            }
        }
    }

    // ---- shared helpers ----

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private static String messageOf(Exception e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    /** One line, at most 500 characters: line breaks become single spaces. Also used by RootedGrant. */
    static String oneLine(String text) {
        String s = text.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
        if (s.length() <= FAULT_MAX) {
            return s;
        }
        int end = FAULT_MAX;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }

    /**
     * Ends the process, forcibly, and nothing else (see the class comment). Also used by RootedGrant and RootedDevice.
     */
    static void destroyTree(Process p) {
        p.destroyForcibly();
    }

    /**
     * Closes streams on a thread of their own: a close can wait for a read or write that is stuck on a pipe that
     * something else holds, and the caller must not wait with it.
     */
    static void closeLater(Closeable... streams) {
        Thread t = daemon(() -> {
            for (Closeable c : streams) {
                try {
                    c.close();
                } catch (IOException | RuntimeException e) {
                    // Nothing to do about a stream that will not close.
                }
            }
        }, "RootedShell-close");
        t.start();
    }
}

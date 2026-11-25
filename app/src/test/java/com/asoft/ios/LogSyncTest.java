package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Keeping the run's logs on the disk (LogSync): which passes sync which files, the thread, and a real writer that is killed. */
public class LogSyncTest {
    private File dir;

    @Before
    public void makeDir() throws IOException {
        dir = Files.createTempDirectory("logsync").toFile();
    }

    @After
    public void removeDir() {
        File[] all = dir.listFiles();
        if (all != null) {
            for (File f : all) {
                f.delete();
            }
        }
        dir.delete();
    }

    private File write(String name, String text) throws IOException {
        File f = new File(dir, name);
        Files.write(f.toPath(), text.getBytes(StandardCharsets.ISO_8859_1));
        return f;
    }

    private static void append(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.ISO_8859_1), StandardOpenOption.APPEND);
    }

    // -- passes

    @Test
    public void aFileIsSyncedAtTheFirstPassAndAgainOnlyAfterItGrew() throws IOException {
        File f = write("a.txt", "one\n");
        LogSync s = new LogSync(Collections.singletonList(f));
        assertEquals(1, s.pass());
        assertEquals(1, s.syncs());
        assertEquals(0, s.pass());
        assertEquals(1, s.syncs());
        append(f, "two\n");
        assertEquals(1, s.pass());
        assertEquals(2, s.syncs());
        assertEquals(0, s.failures());
        assertNull(s.lastError());
    }

    @Test
    public void anEmptyFileIsSyncedOnceToo() throws IOException {
        LogSync s = new LogSync(Collections.singletonList(write("empty.txt", "")));
        assertEquals(1, s.pass());
        assertEquals(0, s.pass());
    }

    @Test
    public void aMissingFileIsNoFailureAndIsPickedUpWhenItAppears() throws IOException {
        File f = new File(dir, "later.txt");
        LogSync s = new LogSync(Collections.singletonList(f));
        assertEquals(0, s.pass());
        assertEquals(0, s.failures());
        write("later.txt", "here\n");
        assertEquals(1, s.pass());
        assertEquals(0, s.failures());
    }

    @Test
    public void aFileTruncatedAndRewrittenShorterIsSyncedAgain() throws IOException {
        File f = write("a.txt", "a long first line of a run\n");
        LogSync s = new LogSync(Collections.singletonList(f));
        assertEquals(1, s.pass());
        write("a.txt", "new\n");
        assertEquals(1, s.pass());
        assertEquals(2, s.syncs());
    }

    @Test
    public void aFileMadeAnewUnderTheSameNameIsFollowed() throws IOException {
        File f = write("a.txt", "first run\n");
        LogSync s = new LogSync(Collections.singletonList(f));
        assertEquals(1, s.pass());
        // renamed away, not deleted: on Windows a deleted open file blocks its name
        assertTrue(f.renameTo(new File(dir, "old.txt")));
        assertEquals(0, s.pass());
        write("a.txt", "second run, a different length\n");
        assertEquals(1, s.pass());
        assertEquals(0, s.failures());
    }

    @Test
    public void onlyTheFileThatGrewIsSynced() throws IOException {
        File a = write("a.txt", "a\n"), b = write("b.txt", "b\n");
        LogSync s = new LogSync(Arrays.asList(a, b));
        assertEquals(2, s.pass());
        append(b, "more\n");
        assertEquals(1, s.pass());
        assertEquals(3, s.syncs());
    }

    @Test
    public void nowSyncsAFileAndSaysNoForAMissingOne() throws IOException {
        assertTrue(LogSync.now(write("a.txt", "x\n")));
        assertFalse(LogSync.now(new File(dir, "none.txt")));
        assertFalse(new File(dir, "none.txt").exists());
    }

    @Test
    public void theSummarySaysWhatWasDone() throws IOException {
        LogSync.Plan plan = new LogSync.Plan("test", 10, 1000);
        LogSync none = new LogSync(Collections.singletonList(new File(dir, "none.txt")));
        none.pass();
        assertTrue(none.summary(plan, 4000).contains("nothing to sync in 4 s"));
        LogSync s = new LogSync(Arrays.asList(write("a.txt", "a\n"), write("b.txt", "b\n")));
        s.pass();
        String text = s.summary(plan, 2500);
        assertTrue(text, text.startsWith("log sync (test): "));
        assertTrue(text, text.contains("2 syncs of 2 files in 2 s"));
        assertFalse(text, text.contains("failed"));
    }

    // -- the thread

    @Test
    public void theThreadEndsWhenTheGuestDoesAndCountsTheLastLines() throws Exception {
        File f = write("a.txt", "first\n");
        AtomicBoolean alive = new AtomicBoolean(true);
        AtomicReference<String> said = new AtomicReference<>();
        List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        Thread t = LogSync.start(Collections.singletonList(f), new LogSync.Plan("test", 20, 60_000), alive::get, s -> {
            calls.add(s);
            said.set(s);
        });
        Thread.sleep(150);
        append(f, "second\n");
        Thread.sleep(150);
        alive.set(false);
        t.join(10_000);
        assertFalse(t.isAlive());
        assertEquals(1, calls.size());
        assertTrue(said.get(), said.get().startsWith("log sync ("));
        // the first line and the one appended after it, two separate syncs
        assertTrue(said.get(), said.get().contains("2 syncs of 1 files"));
    }

    @Test
    public void thePlansTimeLimitEndsTheThreadWhileTheGuestLives() throws Exception {
        File f = write("a.txt", "x\n");
        AtomicReference<String> said = new AtomicReference<>();
        Thread t = LogSync.start(Collections.singletonList(f), new LogSync.Plan("test", 10, 150), () -> true, said::set);
        t.join(10_000);
        assertFalse(t.isAlive());
        assertTrue(said.get(), said.get().startsWith("log sync (test)"));
    }

    // -- a real writer process

    @Test
    public void aKilledWritersLastLinesAreInTheFile() throws Exception {
        File f = new File(dir, "writer.txt");
        File where = Paths.get(LogSyncWriter.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toFile();
        Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp", where.getPath(),
                "com.asoft.ios.LogSyncWriter", f.getPath()).start();
        try {
            LogSync s = new LogSync(Collections.singletonList(f));
            BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.US_ASCII));
            long deadline = System.nanoTime() + 20_000_000_000L;
            long last = 0, reported = 0;
            while (reported < 200) {
                if (System.nanoTime() > deadline) {
                    p.destroyForcibly();
                    String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                    throw new AssertionError("the writer reported only " + reported + " lines in 20 s; its stderr: " + err);
                }
                s.pass();
                // read what is there without blocking on a quiet writer
                while (out.ready()) {
                    String line = out.readLine();
                    if (line == null) {
                        break;
                    }
                    last = Long.parseLong(line.trim());
                    reported++;
                }
                Thread.sleep(20);
            }
            p.destroyForcibly();
            p.waitFor();
            // what it reported before it died was written (the report follows the write)
            while (out.ready()) {
                String line = out.readLine();
                if (line == null) {
                    break;
                }
                last = Long.parseLong(line.trim());
            }
            s.pass();
            String content = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
            assertTrue("line " + last + " is missing from a file of " + content.length() + " bytes",
                    content.contains("line " + last + "\n"));
            assertTrue(s.syncs() > 1);
            assertEquals(0, s.failures());
        } finally {
            p.destroyForcibly();
            p.waitFor();
        }
    }
}

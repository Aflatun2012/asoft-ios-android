package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * The lift of Android's child process limit and its undo (HostedLift) against a fake phone that runs the same shell lines adb's shell
 * would, and can fail, ignore writes or print nothing where the real one does.
 */
public class HostedLiftTest {
    /** The phone's two settings; null / -1 = not set. The shell interprets the lines HostedPhantom builds, one part at a time. */
    static final class FakePhone implements HostedLift.Shell {
        String monitor;
        long max = -1;
        /** The Developer switch's property; null = not set. The app never writes it. */
        String property;
        /** Throw (adbd closed) when a write is asked for after this many have run; -1: never. */
        int failAfterWrites = -1;
        int writes;
        /** Writes are accepted and do nothing. */
        boolean ignoreWrites;
        /** Reads print nothing; reads throw. */
        boolean silentReads, failReads;
        final List<String> commands = new ArrayList<>();

        @Override
        public String run(String command, int timeoutMs) throws IOException {
            commands.add(command);
            StringBuilder out = new StringBuilder();
            for (String part : command.split("; ")) {
                if (part.equals("settings get global " + HostedPhantom.FLAG)) {
                    read(out, monitor == null ? "null" : monitor);
                } else if (part.equals("echo ---")) {
                    out.append("---\n");
                } else if (part.equals("device_config get activity_manager max_phantom_processes")) {
                    read(out, max < 0 ? "null" : String.valueOf(max));
                } else if (part.equals("echo p=$(getprop " + HostedPhantom.PROPERTY + ")")) {
                    read(out, "p=" + (property == null ? "" : property));
                } else if (part.startsWith("settings put global " + HostedPhantom.FLAG + " ")) {
                    String v = part.substring(part.lastIndexOf(' ') + 1);
                    write(() -> monitor = v);
                } else if (part.equals("settings delete global " + HostedPhantom.FLAG)) {
                    write(() -> monitor = null);
                } else if (part.startsWith("device_config put activity_manager max_phantom_processes ")) {
                    long v = Long.parseLong(part.substring(part.lastIndexOf(' ') + 1));
                    write(() -> max = v);
                } else if (part.equals("device_config delete activity_manager max_phantom_processes")) {
                    write(() -> max = -1);
                } else {
                    throw new IOException("the fake shell does not know: " + part);
                }
            }
            return out.toString();
        }

        private void read(StringBuilder out, String value) throws IOException {
            if (failReads) {
                throw new IOException("adbd closed");
            }
            out.append(silentReads ? "" : value + "\n");
        }

        private void write(Runnable apply) throws IOException {
            if (failAfterWrites >= 0 && writes >= failAfterWrites) {
                throw new IOException("adbd closed");
            }
            writes++;
            if (!ignoreWrites) {
                apply.run();
            }
        }
    }

    static final class FakeStore implements HostedLift.Store {
        boolean applied;
        HostedPhantom.AdbRead saved;

        @Override
        public boolean applied() {
            return applied;
        }

        @Override
        public HostedPhantom.AdbRead saved() {
            return applied ? saved : null;
        }

        @Override
        public void save(HostedPhantom.AdbRead before) {
            applied = true;
            saved = before;
        }

        @Override
        public void clear() {
            applied = false;
            saved = null;
        }
    }

    private static FakePhone phone(String monitor, long max) {
        FakePhone p = new FakePhone();
        p.monitor = monitor;
        p.max = max;
        return p;
    }

    // -- the lift

    @Test
    public void aLiftWritesTheTwoSettingsAndReadsThemBack() throws IOException {
        FakePhone p = phone(null, -1);
        FakeStore st = new FakeStore();
        HostedPhantom.AdbRead before = HostedLift.read(p);
        HostedPhantom.AdbRead after = HostedLift.apply(p, st, before);
        assertEquals("false", p.monitor);
        assertEquals(2147483647L, p.max);
        assertEquals("false", after.monitor);
        assertEquals(2147483647L, after.max);
        assertTrue(HostedPhantom.liftedBy(after, 37));
        // the values it replaced are saved first
        assertTrue(st.applied);
        assertNull(st.saved.monitor);
        assertEquals(-1, st.saved.max);
    }

    @Test
    public void aSecondLiftAfterAFirstThatFailedHalfWayKeepsTheOriginalValues() throws IOException {
        // the switch was "true" and the limit 64; the first lift changed the switch and then adb dropped
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedPhantom.AdbRead first = HostedLift.read(p);
        p.failAfterWrites = 1;
        try {
            HostedLift.apply(p, st, first);
            fail("the first lift should have failed");
        } catch (IOException expected) {
            // adbd closed
        }
        assertEquals("the switch is already changed", "false", p.monitor);
        assertEquals(64, p.max);
        assertTrue(st.applied);
        // the second "Lift it": its fresh read sees the changed switch, which must not become the "before"
        p.failAfterWrites = -1;
        p.writes = 0;
        HostedPhantom.AdbRead second = HostedLift.read(p);
        assertEquals("false", second.monitor);
        HostedPhantom.AdbRead after = HostedLift.apply(p, st, second);
        assertTrue(HostedPhantom.liftedBy(after, 37));
        assertEquals("the saved switch is the original one", "true", st.saved.monitor);
        assertEquals(64, st.saved.max);
        // and Undo puts the original values back
        HostedLift.undo(p, st);
        assertEquals("true", p.monitor);
        assertEquals(64, p.max);
        assertFalse(st.applied);
    }

    @Test
    public void aLiftThatStandsKeepsItsSavedValuesWhenLiftedAgain() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        // lifted again (the number was reset by the system, say): the first values still stand
        p.max = 32;
        HostedLift.apply(p, st, HostedLift.read(p));
        assertEquals("true", st.saved.monitor);
        assertEquals(64, st.saved.max);
        HostedLift.undo(p, st);
        assertEquals("true", p.monitor);
        assertEquals(64, p.max);
    }

    @Test
    public void aLiftWhoseReadBackIsEmptyFailsButKeepsTheSavedValues() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedPhantom.AdbRead before = HostedLift.read(p);
        p.silentReads = true;
        try {
            HostedLift.apply(p, st, before);
            fail("an empty read is no reading");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("adb's answer was not what the app asked for"));
        }
        assertTrue(st.applied);
        assertEquals("true", st.saved.monitor);
        assertEquals(64, st.saved.max);
    }

    // -- the read

    @Test
    public void aShellThatPrintsNothingIsNoReadingAndNeverBecomesTheBefore() {
        FakePhone p = phone("true", 64);
        p.silentReads = true;
        try {
            HostedLift.read(p);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("not what the app asked for"));
        }
    }

    @Test
    public void aShellThatThrowsFailsTheRead() {
        FakePhone p = phone("true", 64);
        p.failReads = true;
        try {
            HostedLift.read(p);
            fail();
        } catch (IOException e) {
            assertEquals("adbd closed", e.getMessage());
        }
    }

    // -- the undo

    @Test
    public void anUndoRestoresTheSavedValuesAndOnlyThenForgetsThem() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        HostedPhantom.AdbRead after = HostedLift.undo(p, st);
        assertEquals("true", after.monitor);
        assertEquals(64, after.max);
        assertEquals("true", p.monitor);
        assertEquals(64, p.max);
        assertFalse(st.applied);
        assertNull(st.saved);
    }

    @Test
    public void valuesThatWereNotSetAreDeletedAgain() throws IOException {
        FakePhone p = phone(null, -1);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        HostedLift.undo(p, st);
        assertNull(p.monitor);
        assertEquals(-1, p.max);
        assertTrue(p.commands.get(p.commands.size() - 2).startsWith("settings delete global"));
        assertFalse(st.applied);
    }

    @Test
    public void anUndoThatTheSettingsDoNotHoldKeepsTheSavedValuesAndSaysSo() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        p.ignoreWrites = true;          // the phone accepts the shell lines and keeps its values
        try {
            HostedLift.undo(p, st);
            fail("the settings still read as lifted");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("the settings did not go back: they read switch false, limit 2147483647 now,"
                    + " and should be switch true, limit 64."));
        }
        assertTrue("the saved values are kept", st.applied);
        assertEquals("true", st.saved.monitor);
        assertEquals(64, st.saved.max);
        // a later undo, once the phone takes writes again, still has them
        p.ignoreWrites = false;
        HostedLift.undo(p, st);
        assertEquals("true", p.monitor);
        assertEquals(64, p.max);
        assertFalse(st.applied);
    }

    @Test
    public void anUndoWhoseCheckCannotBeReadKeepsTheSavedValues() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        p.failReads = true;
        try {
            HostedLift.undo(p, st);
            fail("an undo that could not be checked is not a success");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("the settings were written but could not be read back to check them"));
        }
        assertTrue(st.applied);
        assertEquals("true", st.saved.monitor);
        // the check read that printed nothing
        p.failReads = false;
        p.silentReads = true;
        try {
            HostedLift.undo(p, st);
            fail();
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("could not be read back"));
        }
        assertTrue(st.applied);
    }

    @Test
    public void anUndoThatTheShellDropsKeepsTheSavedValues() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        HostedLift.apply(p, st, HostedLift.read(p));
        p.writes = 0;
        p.failAfterWrites = 1;          // the switch goes back, then adb drops before the number
        try {
            HostedLift.undo(p, st);
            fail();
        } catch (IOException e) {
            assertEquals("adbd closed", e.getMessage());
        }
        assertTrue(st.applied);
        assertEquals("true", p.monitor);
        assertEquals(2147483647L, p.max);
        // the next undo finishes it
        p.failAfterWrites = -1;
        HostedLift.undo(p, st);
        assertEquals(64, p.max);
        assertFalse(st.applied);
    }

    @Test
    public void anUndoWithNothingToUndoSendsNothing() throws IOException {
        FakePhone p = phone("true", 64);
        FakeStore st = new FakeStore();
        try {
            HostedLift.undo(p, st);
            fail();
        } catch (IOException e) {
            assertEquals("the app has not changed these settings", e.getMessage());
        }
        assertTrue(p.commands.isEmpty());
        // and a second undo after a good one is the same
        HostedLift.apply(p, st, HostedLift.read(p));
        HostedLift.undo(p, st);
        p.commands.clear();
        try {
            HostedLift.undo(p, st);
            fail();
        } catch (IOException e) {
            assertTrue(p.commands.isEmpty());
        }
    }

    @Test
    public void theSwitchsPropertyIsReadAndNeverWritten() throws IOException {
        FakePhone p = phone(null, -1);
        p.property = "false";
        HostedPhantom.AdbRead before = HostedLift.read(p);
        assertEquals("false", before.property);
        FakeStore st = new FakeStore();
        HostedPhantom.AdbRead after = HostedLift.apply(p, st, before);
        assertEquals("false", after.property);
        assertEquals("false", p.property);
        for (String c : p.commands) {
            assertFalse(c, c.contains("setprop"));
        }
    }
}

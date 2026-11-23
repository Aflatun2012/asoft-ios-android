package com.asoft.ios;

import java.io.IOException;

/**
 * The app's own lift of Android's child process limit and its undo (HostedPhantom has the commands), as state handling over two
 * small interfaces so a JVM test runs it against a fake phone: {@link Shell} is adb's shell (WirelessAdb), {@link Store} what the
 * app keeps between calls (prefs). The rules:
 * - the values to go back to are saved before the first write and kept while a lift stands: a second lift after a first one that
 *   changed the switch and then failed does not save the changed switch as the "before";
 * - a read that is not a reading ({@link HostedPhantom#parseRead}) fails the call;
 * - an undo is checked: the settings are read again and must hold the saved values before the app forgets them; else the saved
 *   values stay and the call throws with what it found.
 */
final class HostedLift {
    private HostedLift() {}

    /** adb's shell on this phone: what @command printed; throws when the shell cannot be reached. */
    interface Shell {
        String run(String command, int timeoutMs) throws IOException;
    }

    /** What the app keeps between calls (survives the app's process). */
    interface Store {
        /** The app changed the settings and has not put them back. */
        boolean applied();

        /** The values saved when it first changed them; null when it has not. */
        HostedPhantom.AdbRead saved();

        /** Saves @before and marks the settings as changed by the app. */
        void save(HostedPhantom.AdbRead before);

        /** Forgets the saved values: the settings are back. */
        void clear();
    }

    /** One read of the two settings; throws when the answer is not what the read asks for (a shell that printed nothing, an error). */
    static HostedPhantom.AdbRead read(Shell sh) throws IOException {
        String out = sh.run(HostedPhantom.readCommand(), 10_000);
        HostedPhantom.AdbRead r = HostedPhantom.parseRead(out);
        if (r == null) {
            String t = out == null ? "" : out.replace('\n', ' ').trim();
            throw new IOException("adb's answer was not what the app asked for (" + (t.length() > 80 ? t.substring(0, 80) + "…" : t) + ")");
        }
        return r;
    }

    /**
     * Lifts the limit: saves the values to go back to (@before, what a read gave just now) unless a lift already saved some, writes
     * the two settings and reads them again; returns that read. The caller asked the user first.
     */
    static HostedPhantom.AdbRead apply(Shell sh, Store st, HostedPhantom.AdbRead before) throws IOException {
        if (!st.applied() || st.saved() == null) {
            st.save(before);
        }
        sh.run(HostedPhantom.applyCommand(), 15_000);
        return read(sh);
    }

    /**
     * Puts the two settings back to the saved values, reads them again and compares. Forgets the saved values only when they match;
     * returns that read. Throws, keeping the saved values, when nothing was changed by the app, when the shell fails, when the
     * check read fails, and when the settings do not hold the saved values.
     */
    static HostedPhantom.AdbRead undo(Shell sh, Store st) throws IOException {
        HostedPhantom.AdbRead saved = st.saved();
        if (!st.applied() || saved == null) {
            throw new IOException("the app has not changed these settings");
        }
        sh.run(HostedPhantom.undoCommand(saved), 15_000);
        HostedPhantom.AdbRead after;
        try {
            after = read(sh);
        } catch (IOException e) {
            throw new IOException("the settings were written but could not be read back to check them (" + e.getMessage() + ")", e);
        }
        if (!HostedPhantom.sameValues(saved, after)) {
            throw new IOException(HostedLimitText.undoMismatch(saved, after));
        }
        st.clear();
        return after;
    }
}

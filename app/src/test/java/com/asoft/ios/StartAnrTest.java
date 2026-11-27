package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.junit.Test;

/**
 * The ANR of an iOS 26 start on 2026-11-27: the main thread asked Guest.pid() every frame while the start thread held
 * Guest's class lock for the 13 s helper VM run of the 2x screen (Guest.start -> fitScreen26), because Guest.prepare,
 * which does that run off the lock, had returned early on preferences of a disk that was deleted outside the app.
 */
public class StartAnrTest {
    /**
     * pid() is the screens' every-frame read: it must not wait for a start that holds the class lock. Guest cannot be
     * initialized on the JVM (its statics read SystemClock), so the method is looked at without running it.
     */
    @Test
    public void pidIsNotSynchronized() throws Exception {
        Class<?> guest = Class.forName("com.asoft.ios.Guest", false, StartAnrTest.class.getClassLoader());
        Method pid = guest.getDeclaredMethod("pid", Context.class);
        assertTrue(Modifier.isStatic(pid.getModifiers()));
        assertFalse("Guest.pid() waits for the class lock again", Modifier.isSynchronized(pid.getModifiers()));
    }

    @Test
    public void aDiskThatIsNotThereIsAlwaysDue() {
        // the 2x disk was deleted outside the app: its cache entries are still in the preferences
        assertFalse(Screen26.nothingDue(false, true, true, 1_700_000_000_000L));
        assertFalse(Screen26.nothingDue(false, false, true, 1_700_000_000_000L));
        assertFalse(Screen26.nothingDue(false, true, false, 0));
    }

    @Test
    public void aDiskThatIsThereIsDueUntilItsScreenAndFolderAreLookedAt() {
        // 2x: the cache must be known to fit, and the Auto-Lock folder fixed
        assertTrue(Screen26.nothingDue(true, true, true, 1_700_000_000_000L));
        assertFalse(Screen26.nothingDue(true, true, false, 1_700_000_000_000L));
        assertFalse(Screen26.nothingDue(true, true, true, 0));
        // 3x is the installed disk's own screen: only the folder counts
        assertTrue(Screen26.nothingDue(true, false, false, 1_700_000_000_000L));
        assertFalse(Screen26.nothingDue(true, false, true, 0));
    }
}

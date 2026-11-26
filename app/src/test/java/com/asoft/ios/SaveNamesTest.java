package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class SaveNamesTest {
    @Test
    public void theKeyIsTheDiskNameAndTheTag() {
        assertEquals("ios26-2x-user.before_update", SaveNames.key("ios26-2x-user", "before_update"));
        assertEquals("ios16-user.asoft-quick", SaveNames.key("ios16-user", Guest.QUICK));
        // the same tag on two disks is two names
        assertFalse(SaveNames.key("ios26-user", "a").equals(SaveNames.key("ios26-2x-user", "a")));
    }

    @Test
    public void aSavesSideFilesAreTheFivePerSaveNotesBesideTheDisk() {
        List<String> f = SaveNames.sideFiles("watch-user", "tag1");
        assertEquals(Arrays.asList("watch-user.tag1.leds", "watch-user.tag1.cpus", "watch-user.tag1.clock",
                "watch-user.tag1.ram", "watch-user.tag1.nokbd"), f);
        assertFalse(f.contains("watch-user.tag1.apps.tc"));
        assertFalse(f.contains("watch-user.qcow2"));
    }

    @Test
    public void theDisplayNameWinsWhenThereIsOne() {
        assertEquals("Before the update", SaveNames.display("Before the update", "before_update"));
        assertEquals("before update", SaveNames.display(null, "before update"));
        assertEquals("before update", SaveNames.display("  ", "before update"));
    }

    @Test
    public void aTypedNameIsCleanedOrTakenAway() {
        assertEquals("My save", SaveNames.clean("  My   save "));
        assertNull(SaveNames.clean("   "));
        assertNull(SaveNames.clean(null));
        String longName = "x".repeat(60);
        assertEquals(SaveNames.MAX, SaveNames.clean(longName).length());
        assertEquals("a b", SaveNames.clean("a\t\nb"));
    }

    @Test
    public void anErasedDisksNamesAreFoundByTheirPrefixOnly() {
        List<String> all = Arrays.asList("ios16-user.a", "ios16-user.b", "ios26-user.a", "ios16-user-x.c", "other");
        assertEquals(Arrays.asList("ios16-user.a", "ios16-user.b"), SaveNames.keysOfDisk(all, "ios16-user"));
    }

    @Test
    public void theQuickSlotsCannotBeRenamed() {
        assertFalse(SaveNames.renamable(Guest.QUICK));
        assertFalse(SaveNames.renamable(Guest.QUICK_B));
        assertTrue(SaveNames.renamable("my_save"));
    }
}

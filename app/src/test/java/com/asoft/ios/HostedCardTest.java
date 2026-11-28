package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HostedCardTest {
    @Test
    public void theChipIsNamedWhenItsCodeIsKnown() {
        assertEquals("Snapdragon 8 Elite", HostedCard.socName("SM8750"));
        assertEquals("Snapdragon 8 Elite", HostedCard.socName(" sm8750p "));
        assertEquals("Snapdragon 8 Gen 3", HostedCard.socName("SM8650-AC"));
        assertEquals("Snapdragon 8 Elite Gen 5", HostedCard.socName("SM8850"));
        assertEquals("Snapdragon 8s Gen 4", HostedCard.socName("SM8735"));
        // a code the table does not have, another maker's, none at all
        assertNull(HostedCard.socName("SM6375"));
        assertNull(HostedCard.socName("MT6989"));
        assertNull(HostedCard.socName(""));
        assertNull(HostedCard.socName(null));
    }

    @Test
    public void thePromiseNamesTheChipOrSaysItInGeneral() {
        assertEquals("On this phone's Snapdragon 8 Elite. No emulator.", HostedCard.promise("SM8750"));
        assertEquals("On this phone's own CPU and GPU. No emulator.", HostedCard.promise("s5e9945"));
        assertEquals("On this phone's own CPU and GPU. No emulator.", HostedCard.promise(null));
    }

    @Test
    public void theReadyLineHasTheModeTheDataAndTheLastStart() {
        assertEquals("With root · 3.7 GB of data", HostedCard.readyLine(StartChoice.Mode.ROOTED, 3_700_000_000L, 0));
        // the last start's time is the app's own measure: not shown for the rooted mode, whose starts the app does not time
        assertEquals("With root · 3.7 GB of data", HostedCard.readyLine(StartChoice.Mode.ROOTED, 3_700_000_000L, 58));
        assertEquals("Without root · 3.7 GB of data · last start 58 s", HostedCard.readyLine(StartChoice.Mode.ROOTLESS, 3_700_000_000L, 58));
        // no mode kept yet (the first Start asks), no iPhone yet, nothing read yet
        assertEquals("a new iPhone", HostedCard.readyLine(StartChoice.Mode.UNSET, 0, 0));
        assertEquals("Without root · a new iPhone", HostedCard.readyLine(StartChoice.Mode.ROOTLESS, 0, -1));
        assertEquals("Without root", HostedCard.readyLine(StartChoice.Mode.ROOTLESS, -1, 0));
        assertEquals("", HostedCard.readyLine(StartChoice.Mode.UNSET, -1, 0));
        assertEquals("850 MB of data", HostedCard.readyLine(StartChoice.Mode.UNSET, 850_000_000L, 0));
    }

    @Test
    public void theFirstSentenceOfAReason() {
        assertEquals("This phone has 8 GB of RAM.", HostedCard.first("This phone has 8 GB of RAM. iOS 27 needs 10.1 GB.\nMore."));
        assertEquals("No image set", HostedCard.first("No image set\n/data/user/0/x is not there"));
        // a full stop inside a number or a file name ends nothing
        assertEquals("kernel.kc is 12 bytes, the manifest says 93683712", HostedCard.first("kernel.kc is 12 bytes, the manifest says 93683712"));
        assertEquals("Linux 5.4 is older than 5.10.", HostedCard.first("Linux 5.4 is older than 5.10. Not yet."));
        assertEquals("", HostedCard.first(null));
        assertEquals("", HostedCard.first("  "));
    }

    @Test
    public void aBlackFrameIsNoPictureForTheDevice() {
        int[] black = new int[300 * 650];
        java.util.Arrays.fill(black, 0xff000000);
        assertFalse(HostedThumb.lit(black, 37));
        // a start's screen: black with a small white mark in the middle (about 1 % of it)
        int[] logo = black.clone();
        for (int i = 97_000; i < 99_000; i++) {
            logo[i] = 0xffffffff;
        }
        assertFalse(HostedThumb.lit(logo, 37));
        // a lock screen: a mid-grey wallpaper
        int[] wall = new int[300 * 650];
        java.util.Arrays.fill(wall, 0xff605850);
        assertTrue(HostedThumb.lit(wall, 37));
        assertFalse(HostedThumb.lit(null, 37));
        assertFalse(HostedThumb.lit(new int[0], 37));
        assertFalse(HostedThumb.lit(wall, 0));
        // the picture keeps the frame's shape at 300 pixels across
        assertEquals(650, HostedThumb.height(1440, 3120));
        assertEquals(0, HostedThumb.height(0, 3120));
        assertEquals(1, HostedThumb.height(30000, 10));
    }

    @Test
    public void detailsShowsOnlyWhenItSaysMoreThanTheCard() {
        assertTrue(HostedCard.more("One. Two.", "One."));
        assertFalse(HostedCard.more("One.", " One. "));
        assertFalse(HostedCard.more("", "One."));
        assertFalse(HostedCard.more(null, null));
        assertTrue(HostedCard.more("One.", null));
    }
}

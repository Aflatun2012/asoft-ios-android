package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** HostedData: what the Data store takes, erasing it, the room watch of a run, and the texts that say so. */
public class HostedDataTest {
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    /** a file's size is its content's length times 1000: the tests need numbers, not blocks */
    private static final HostedData.Sizer SIZER = f -> f.length() * 1000;
    private File dir;

    @Before
    public void dir() throws IOException {
        dir = Files.createTempDirectory("hosteddata").toFile();
    }

    @After
    public void clean() {
        delete(dir);
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                delete(k);
            }
        }
        f.delete();
    }

    private File write(String name, String content) throws IOException {
        File f = new File(dir, name);
        Files.write(f.toPath(), content.getBytes("UTF-8"));
        return f;
    }

    private static long at(int y, int mo, int d, int h, int mi) {
        return ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ZONE).toInstant().toEpochMilli();
    }

    // -- the store's files

    @Test
    public void bytesCountsTheStoreAndALeftOverNewOne() throws IOException {
        assertEquals(0, HostedData.bytes(dir, SIZER));
        write("data.img", "abc");
        assertEquals(3000, HostedData.bytes(dir, SIZER));
        write("data.img.new", "de");
        assertEquals(5000, HostedData.bytes(dir, SIZER));
    }

    @Test
    public void bytesCountsTheNewOneAlone() throws IOException {
        write("data.img.new", "de");
        assertEquals(2000, HostedData.bytes(dir, SIZER));
    }

    @Test
    public void bytesIgnoresADirectoryOfThatName() {
        assertTrue(new File(dir, "data.img").mkdir());
        assertEquals(0, HostedData.bytes(dir, SIZER));
        assertFalse(HostedData.exists(dir));
    }

    @Test
    public void bytesOfAMissingFolderIsZero() {
        assertEquals(0, HostedData.bytes(new File(dir, "nope"), SIZER));
    }

    @Test
    public void existsSeesEitherFile() throws IOException {
        assertFalse(HostedData.exists(dir));
        write("unique-chip-id", "12345678");
        assertFalse(HostedData.exists(dir));
        File n = write("data.img.new", "x");
        assertTrue(HostedData.exists(dir));
        assertTrue(n.delete());
        write("data.img", "x");
        assertTrue(HostedData.exists(dir));
    }

    @Test
    public void eraseDeletesTheStoreAndKeepsTheRest() throws IOException {
        write("data.img", "abc");
        write("data.img.new", "de");
        File id = write("unique-chip-id", "12345678");
        File lock = write("xnuhost.lock", "");
        assertEquals(5000, HostedData.erase(dir, SIZER));
        assertFalse(new File(dir, "data.img").exists());
        assertFalse(new File(dir, "data.img.new").exists());
        assertTrue(id.isFile());
        assertTrue(lock.isFile());
        assertFalse(HostedData.exists(dir));
    }

    @Test
    public void eraseOfAFolderWithNoStoreIsZero() throws IOException {
        assertEquals(0, HostedData.erase(dir, SIZER));
        File id = write("unique-chip-id", "12345678");
        assertEquals(0, HostedData.erase(dir, SIZER));
        assertTrue(id.isFile());
    }

    @Test
    public void eraseOfAMissingFolderIsZero() throws IOException {
        assertEquals(0, HostedData.erase(new File(dir, "nope"), SIZER));
    }

    // -- the watch

    @Test
    public void plentyOfRoomSaysNothing() {
        HostedData.Watch w = new HostedData.Watch();
        for (int i = 0; i < 5; i++) {
            assertEquals(HostedData.Action.NONE, w.sample(5_000_000_000L));
        }
        assertFalse(w.low());
    }

    @Test
    public void crossingTheWarnLineWarnsOnce() {
        HostedData.Watch w = new HostedData.Watch();
        assertEquals(HostedData.Action.WARN, w.sample(900_000_000L));
        assertTrue(w.low());
        assertEquals(HostedData.Action.NONE, w.sample(880_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(700_000_000L));
        assertTrue(w.low());
    }

    @Test
    public void theWarningIsTakenBackOnlyAboveTheMargin() {
        HostedData.Watch w = new HostedData.Watch();
        assertEquals(HostedData.Action.WARN, w.sample(900_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(1_000_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(1_199_999_999L));
        assertTrue(w.low());
        assertEquals(HostedData.Action.CLEAR, w.sample(1_200_000_000L));
        assertFalse(w.low());
        assertEquals(HostedData.Action.NONE, w.sample(1_300_000_000L));
        assertEquals(HostedData.Action.WARN, w.sample(950_000_000L));
        assertTrue(w.low());
    }

    @Test
    public void droppingBelowTheStopLineStopsOnceAndThenSaysNothing() {
        HostedData.Watch w = new HostedData.Watch();
        assertEquals(HostedData.Action.WARN, w.sample(900_000_000L));
        assertEquals(HostedData.Action.STOP, w.sample(399_999_999L));
        assertEquals(HostedData.Action.NONE, w.sample(300_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(9_000_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(100_000_000L));
    }

    @Test
    public void aFirstSampleBelowTheStopLineStopsAtOnce() {
        HostedData.Watch w = new HostedData.Watch();
        assertEquals(HostedData.Action.STOP, w.sample(100_000_000L));
        assertEquals(HostedData.Action.NONE, w.sample(100_000_000L));
    }

    @Test
    public void theBoundariesAreNotLow() {
        HostedData.Watch w = new HostedData.Watch();
        assertEquals(HostedData.Action.NONE, w.sample(HostedData.WARN_FREE_BYTES));
        assertFalse(w.low());
        assertEquals(HostedData.Action.WARN, w.sample(HostedData.WARN_FREE_BYTES - 1));
        assertEquals(HostedData.Action.NONE, w.sample(HostedData.STOP_FREE_BYTES));
        assertEquals(HostedData.Action.STOP, w.sample(HostedData.STOP_FREE_BYTES - 1));
    }

    // -- the texts

    @Test
    public void sizeIsTenthsOfAGbOrWholeMb() {
        assertEquals("5.1 GB", HostedData.size(5_100_000_000L));
        assertEquals("1.0 GB", HostedData.size(1_000_000_000L));
        assertEquals("999 MB", HostedData.size(999_999_999L));
        assertEquals("400 MB", HostedData.size(400_000_000L));
        assertEquals("0 MB", HostedData.size(0));
    }

    @Test
    public void panelLineWithAndWithoutAStore() {
        assertEquals("Data 5.1 GB · 2.5 GB free on this phone", HostedData.panelLine(5_100_000_000L, 2_500_000_000L));
        assertEquals("No data yet · 2.5 GB free on this phone", HostedData.panelLine(0, 2_500_000_000L));
        assertEquals("Data 5.1 GB · 900 MB free on this phone", HostedData.panelLine(5_100_000_000L, 900_000_000L));
    }

    @Test
    public void panelLowOnlyBelowTheWarnLine() {
        assertNull(HostedData.panelLow(HostedData.WARN_FREE_BYTES));
        assertNull(HostedData.panelLow(3_000_000_000L));
        assertEquals("Low on room: iOS 27 is turned off below 400 MB free, so that its data stays whole.",
                HostedData.panelLow(HostedData.WARN_FREE_BYTES - 1));
    }

    @Test
    public void lowStopAndEraseTexts() {
        assertEquals("The phone is low on room: 900 MB free. iOS 27 is turned off below 400 MB, so that its data stays whole.",
                HostedData.lowText(900_000_000L));
        assertEquals("turned off by the app: the phone had only 380 MB free, and iOS 27's data breaks when its disk cannot grow. "
                + "Free some room on the phone, or erase the iPhone (its menu on the home screen).", HostedData.stopText(380_000_000L));
        assertEquals("The phone had only 380 MB free, and iOS 27's data breaks when its disk cannot grow. "
                + "Free some room on the phone, or erase the iPhone (its menu on the home screen).", HostedData.stopNotice(380_000_000L));
        assertEquals("Low on room: 900 MB free. iOS 27 is turned off below 400 MB.", HostedData.lowToast(900_000_000L));
        assertEquals("iOS 27 was turned off: the phone had only 380 MB free.", HostedData.stopToast(380_000_000L));
        assertEquals("Its settings, accounts and everything downloaded inside iOS go; iOS 27 starts as new. iOS 27 itself stays. "
                + "That frees about 4.8 GB on this phone.", HostedData.eraseMessage(4_800_000_000L));
    }

    @Test
    public void whenSaysTodayYesterdayOrTheDate() {
        long now = at(2026, 11, 23, 15, 0);
        assertEquals("today 13:16", HostedData.when(at(2026, 11, 23, 13, 16), now, ZONE));
        assertEquals("yesterday 13:16", HostedData.when(at(2026, 11, 22, 13, 16), now, ZONE));
        assertEquals("21 Nov, 09:05", HostedData.when(at(2026, 11, 21, 9, 5), now, ZONE));
        assertEquals("3 Oct, 23:59", HostedData.when(at(2026, 10, 3, 23, 59), now, ZONE));
    }

    @Test
    public void whenAroundMidnight() {
        long now = at(2026, 11, 23, 0, 10);
        assertEquals("today 00:01", HostedData.when(at(2026, 11, 23, 0, 1), now, ZONE));
        assertEquals("yesterday 23:59", HostedData.when(at(2026, 11, 22, 23, 59), now, ZONE));
        assertEquals("21 Nov, 23:59", HostedData.when(at(2026, 11, 21, 23, 59), now, ZONE));
    }

    @Test
    public void whenUsesTheZonesDayNotUtcs() {
        // 22:30 UTC on the 22nd is 01:30 on the 23rd in Istanbul (UTC+3)
        long t = Instant.parse("2026-11-22T22:30:00Z").toEpochMilli();
        long now = Instant.parse("2026-11-23T10:00:00Z").toEpochMilli();
        assertEquals("today 01:30", HostedData.when(t, now, ZONE));
    }

    @Test
    public void lastRunLineWithAndWithoutATime() {
        long now = at(2026, 11, 23, 15, 0);
        assertEquals("Last run, today 13:16: stopped", HostedData.lastRunLine("stopped", at(2026, 11, 23, 13, 16), now, ZONE));
        assertEquals("Last run, yesterday 08:00: stopped", HostedData.lastRunLine("stopped", at(2026, 11, 22, 8, 0), now, ZONE));
        assertEquals("Last run: stopped", HostedData.lastRunLine("stopped", 0, now, ZONE));
        assertNotNull(HostedData.lastRunLine("x", -1, now, ZONE));
    }

    // -- the size of a new store

    @Test
    public void onlyTheListedSizesAreTaken() {
        for (int s : HostedData.SIZES_GIB) {
            assertEquals(s, HostedData.sizeGib(s));
        }
        assertEquals(32, HostedData.DEFAULT_GIB);
        assertEquals(32, HostedData.sizeGib(0));
        assertEquals(32, HostedData.sizeGib(-16));
        assertEquals(32, HostedData.sizeGib(48));
        assertEquals(32, HostedData.sizeGib(1024));
        assertEquals("A new iPhone's storage: 64 GB…", HostedData.sizeMenu(64));
        assertEquals("A new iPhone's storage: 32 GB…", HostedData.sizeMenu(7));
        assertEquals("32 GB (usual)", HostedData.sizeLabel(32));
        assertEquals("128 GB", HostedData.sizeLabel(128));
    }

    @Test
    public void aNewStoreIsAnEmptyFileOfTheSizeAndAStoreThatIsThereIsNeverTouched() throws IOException {
        File data = new File(dir, "run/data");
        // the folder is made too; the file has the length, reads as zeros, and nothing is left under the new store's name
        assertTrue(HostedData.create(data, 1L << 20));
        File store = HostedData.store(data);
        assertEquals(1L << 20, store.length());
        byte[] all = Files.readAllBytes(store.toPath());
        for (byte b : all) {
            assertEquals(0, b);
        }
        assertFalse(new File(data, HostedData.STORE_NEW).exists());
        assertTrue(HostedData.exists(data));
        // a second call, with another size: the store stays as it is, content and length
        Files.write(store.toPath(), new byte[] {1, 2, 3});
        assertFalse(HostedData.create(data, 2L << 20));
        assertFalse(HostedData.create(data, 64));
        assertEquals(3, store.length());
        // what an interrupted making left is replaced, not taken for a store
        assertTrue(store.delete());
        Files.write(new File(data, HostedData.STORE_NEW).toPath(), new byte[] {9, 9});
        assertTrue(HostedData.create(data, 8192L));
        assertEquals(8192, store.length());
        assertFalse(new File(data, HostedData.STORE_NEW).exists());
        // a size that is no disk
        assertTrue(store.delete());
        for (long bad : new long[] {0, -4096, 4097}) {
            try {
                HostedData.create(data, bad);
                throw new AssertionError("a store of " + bad + " bytes was made");
            } catch (IOException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("cannot be made"));
            }
            assertFalse(store.exists());
        }
    }

    @Test
    public void theStoreThatIsThereSaysItsOwnSize() throws IOException {
        File data = new File(dir, "run/data");
        assertEquals(0, HostedData.storeGib(data));
        assertTrue(HostedData.create(data, 1L << 20));
        assertEquals(0, HostedData.storeGib(data));          // under a GiB: whole GiB are counted
        String first = HostedData.sizeChosen(64, 0);
        assertTrue(first, first.startsWith("iOS 27's iPhone will have 64 GB at its first start."));
        String later = HostedData.sizeChosen(64, 32);
        assertTrue(later, later.startsWith("The iPhone that is there keeps its 32 GB; 64 GB is for the next one (after Erase the iPhone)."));
        assertTrue(later, later.endsWith("never more than this phone has free."));
    }
}

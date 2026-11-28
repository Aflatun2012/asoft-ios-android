package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.asoft.ios.HostedStoreSeed.Finding;
import com.asoft.ios.HostedStoreSeed.Verdict;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The record of the seed iOS 27's Data store was started from (HostedStoreSeed): the rule that says whether a start would make the
 * guest's kernel erase the store, the record's life (written at a start, gone with Erase and with a new store, kept by what else
 * happens to the set), and the words the user reads. The kernel's side is OneiOS's: a store whose marker is another hash than the
 * set's data.seed is zeroed and started over.
 */
public class HostedStoreSeedTest {
    private static final String A = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String B = "0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c4b5a69788796a5b4c3d2e1f0";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File root, image, data, store;

    @Before
    public void make() throws Exception {
        root = tmp.newFolder("hosted27");
        image = HostedRun.image(root);
        data = HostedRun.data(root);
        store = HostedData.store(data);
        image.mkdirs();
        data.mkdirs();
    }

    // -- the set and the store as files ------------------------------------------------------------------------

    /** A manifest whose Data seed has @sha, with the seed file's own time @seedMs. */
    private void set(String sha, long seedMs) throws IOException {
        String text = "{\"format\": 1, \"files\": ["
                + "{\"path\": \"os.img\", \"size\": 5, \"sha256\": \"" + B + "\", \"role\": \"os\"},"
                + "{\"path\": \"data.seed\", \"size\": 7, \"sha256\": \"" + sha + "\", \"role\": \"data-seed\", \"format\": \"tar\"}]}";
        Files.write(new File(image, "manifest.json").toPath(), text.getBytes(StandardCharsets.UTF_8));
        File seed = new File(image, "data.seed");
        Files.write(seed.toPath(), "a seed".getBytes(StandardCharsets.UTF_8));
        assertTrue(seed.setLastModified(seedMs));
    }

    /** The store, last written at @storeMs. */
    private void store(long storeMs) throws IOException {
        Files.write(store.toPath(), "the user's iPhone".getBytes(StandardCharsets.UTF_8));
        assertTrue(store.setLastModified(storeMs));
    }

    private static final long T = 1_700_000_000_000L;

    // -- the rule ---------------------------------------------------------------------------------------------

    @Test
    public void noStoreIsFreeWhateverTheRecordOrTheSetSay() {
        for (String record : new String[] {null, A, B}) {
            for (String set : new String[] {null, A, B}) {
                Finding f = HostedStoreSeed.decide(set, record, false, T, T + 1);
                assertEquals(Verdict.NO_STORE, f.verdict);
                assertTrue(f.passes());
                assertFalse(f.asks());
            }
        }
    }

    @Test
    public void aRecordThatIsTheSetsSeedIsFineWhateverTheTimes() {
        for (long[] t : new long[][] {{T, T + 1}, {T + 1, T}, {0, 0}, {T, 0}}) {
            Finding f = HostedStoreSeed.decide(A, A, true, t[0], t[1]);
            assertEquals(Verdict.SAME, f.verdict);
            assertTrue(f.passes());
        }
        // a record is compared as the hash it is, not as text (the engine prints lower case; a record by hand may not)
        assertEquals(Verdict.SAME, HostedStoreSeed.decide(A, A.toUpperCase(), true, 0, 0).verdict);
    }

    @Test
    public void aRecordThatIsAnotherSeedThanTheSetsMeansTheNextStartErasesTheStore() {
        // however old the seed file is: the record is the fact, the times are only a guess for a store with no record
        for (long[] t : new long[][] {{T, T + 1}, {T + 1, T}, {0, 0}}) {
            Finding f = HostedStoreSeed.decide(B, A, true, t[0], t[1]);
            assertEquals(Verdict.ERASES, f.verdict);
            assertFalse(f.passes());
            assertTrue(f.asks());
        }
    }

    @Test
    public void aStoreWithNoRecordIsTheSetsOnlyWhenItWasLastWrittenAfterTheSeedWasPutInPlace() {
        assertEquals(Verdict.ADOPT, HostedStoreSeed.decide(A, null, true, T, T + 1).verdict);
        assertEquals(Verdict.ADOPT, HostedStoreSeed.decide(A, null, true, T, T).verdict);
        assertTrue(HostedStoreSeed.decide(A, null, true, T, T + 1).passes());
        // the set was made again after the iPhone's last run: this is the case that erased stores, and the app cannot tell
        Finding newer = HostedStoreSeed.decide(A, null, true, T + 1, T);
        assertEquals(Verdict.UNKNOWN, newer.verdict);
        assertTrue(newer.asks());
        // a time the app cannot read is no evidence
        assertEquals(Verdict.UNKNOWN, HostedStoreSeed.decide(A, null, true, 0, T).verdict);
        assertEquals(Verdict.UNKNOWN, HostedStoreSeed.decide(A, null, true, T, 0).verdict);
        assertEquals(Verdict.UNKNOWN, HostedStoreSeed.decide(A, null, true, 0, 0).verdict);
    }

    @Test
    public void aSetThatNamesNoReadableSeedHasNothingToCompareAndTheEngineCannotLoadItEither() {
        Finding f = HostedStoreSeed.decide(null, A, true, T, T + 1);
        assertEquals(Verdict.NO_SEED, f.verdict);
        assertTrue(f.passes());
    }

    @Test
    public void everyVerdictEitherPassesOrAsksAndOnlyTwoAsk() {
        int asks = 0;
        for (Verdict v : Verdict.values()) {
            Finding f = new Finding(v, A, null, 0, 0);
            assertNotEquals(v.toString(), f.passes(), f.asks());
            asks += f.asks() ? 1 : 0;
        }
        assertEquals(2, asks);
    }

    // -- reading the set -----------------------------------------------------------------------------------------

    @Test
    public void theSetsSeedIsTheManifestsDataSeedHashInLowerCase() throws Exception {
        set(A.toUpperCase(), T);
        assertEquals(A, HostedStoreSeed.setSeed(image));
    }

    @Test
    public void aManifestWithNoUsableSeedEntryGivesNone() throws Exception {
        assertNull(HostedStoreSeed.setSeed(image));       // no manifest
        File mf = new File(image, "manifest.json");
        for (String text : new String[] {
                "not json", "[]", "{\"files\": 3}", "{\"files\": []}",
                "{\"files\": [{\"path\": \"data.seed\", \"size\": 1, \"sha256\": \"abc\", \"role\": \"data-seed\"}]}",
                "{\"files\": [{\"path\": \"../data.seed\", \"size\": 1, \"sha256\": \"" + A + "\", \"role\": \"data-seed\"}]}",
                "{\"files\": [{\"path\": \"os.img\", \"size\": 1, \"sha256\": \"" + A + "\", \"role\": \"os\"}]}"}) {
            Files.write(mf.toPath(), text.getBytes(StandardCharsets.UTF_8));
            assertNull(text, HostedStoreSeed.setSeed(image));
        }
    }

    // -- the record --------------------------------------------------------------------------------------------

    @Test
    public void aRecordIsWrittenAndReadBackAndLivesBesideTheStoreNotInIt() throws Exception {
        assertNull(HostedStoreSeed.recorded(data));
        HostedStoreSeed.write(data, A.toUpperCase());
        assertEquals(A, HostedStoreSeed.recorded(data));
        // beside data.img in the Data folder, one small text file, nothing half-written left
        assertEquals(data, HostedStoreSeed.record(data).getParentFile());
        assertEquals("data.img.seed", HostedStoreSeed.record(data).getName());
        assertFalse(new File(data, HostedStoreSeed.RECORD_NEW).exists());
        assertTrue(HostedStoreSeed.record(data).length() < 100);
        // a second write replaces it
        HostedStoreSeed.write(data, B);
        assertEquals(B, HostedStoreSeed.recorded(data));
    }

    @Test
    public void aWriteMakesTheFolderAndRefusesWhatIsNotAHash() throws Exception {
        File fresh = new File(tmp.getRoot(), "new/run/data");
        HostedStoreSeed.write(fresh, A);
        assertEquals(A, HostedStoreSeed.recorded(fresh));
        assertThrows(IOException.class, () -> HostedStoreSeed.write(data, "abc"));
        assertThrows(IOException.class, () -> HostedStoreSeed.write(data, null));
        assertThrows(IOException.class, () -> HostedStoreSeed.write(data, A.substring(1) + "g"));
        assertNull(HostedStoreSeed.recorded(data));
    }

    @Test
    public void aRecordThatIsNotOneThisAppWroteCountsAsNoRecord() throws Exception {
        File r = HostedStoreSeed.record(data);
        for (String text : new String[] {
                "", A, A + "\n", "asoft hosted27 data seed 2\n" + A + "\n", "asoft hosted27 data seed 1\n" + A.substring(2) + "\n",
                "asoft hosted27 data seed 1\n" + A + "\nmore\n", "asoft hosted27 data seed 1\n" + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz" + "\n"}) {
            Files.write(r.toPath(), text.getBytes(StandardCharsets.UTF_8));
            assertNull(text, HostedStoreSeed.recorded(data));
        }
        Files.write(r.toPath(), new byte[500]);
        assertNull(HostedStoreSeed.recorded(data));
        // a half-written new record is never read
        r.delete();
        Files.write(new File(data, HostedStoreSeed.RECORD_NEW).toPath(), ("asoft hosted27 data seed 1\n" + A + "\n").getBytes(StandardCharsets.UTF_8));
        assertNull(HostedStoreSeed.recorded(data));
    }

    @Test
    public void forgettingDeletesTheRecordAndAHalfWrittenOneAndNothingElse() throws Exception {
        HostedStoreSeed.write(data, A);
        Files.write(new File(data, HostedStoreSeed.RECORD_NEW).toPath(), "x".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(data, "unique-chip-id").toPath(), "chip".getBytes(StandardCharsets.UTF_8));
        store(T);
        assertTrue(HostedStoreSeed.forget(data));
        assertNull(HostedStoreSeed.recorded(data));
        assertFalse(new File(data, HostedStoreSeed.RECORD_NEW).exists());
        assertTrue(new File(data, "unique-chip-id").isFile());
        assertTrue(store.isFile());
        // nothing to forget is not a failure
        assertTrue(HostedStoreSeed.forget(data));
        assertTrue(HostedStoreSeed.forget(new File(tmp.getRoot(), "nowhere")));
    }

    // -- the record's life with the store ---------------------------------------------------------------------

    @Test
    public void eraseTakesTheRecordWithTheStoreAndKeepsTheRestOfTheFolder() throws Exception {
        store(T);
        HostedStoreSeed.write(data, A);
        Files.write(new File(data, "xnuhost.lock").toPath(), new byte[0]);
        Files.write(new File(data, "unique-chip-id").toPath(), "chip".getBytes(StandardCharsets.UTF_8));
        HostedData.erase(data, f -> f.length());
        assertFalse(store.exists());
        assertNull(HostedStoreSeed.recorded(data));
        assertFalse(HostedStoreSeed.record(data).exists());
        assertTrue(new File(data, "xnuhost.lock").isFile());
        assertTrue(new File(data, "unique-chip-id").isFile());
        assertEquals(Verdict.NO_STORE, HostedStoreSeed.check(root).verdict);
    }

    @Test
    public void eraseOfAFolderWhoseStoreWasDeletedByHandStillDropsTheOldRecord() throws Exception {
        HostedStoreSeed.write(data, A);
        assertEquals(0, HostedData.erase(data, f -> f.length()));
        assertNull(HostedStoreSeed.recorded(data));
    }

    @Test
    public void aNewStoreHasNoRecordOfTheOneBeforeIt() throws Exception {
        // the store went by hand (adb, a reinstall of the data): its record is still there; the next store is another iPhone
        HostedStoreSeed.write(data, A);
        assertFalse(store.exists());
        assertTrue(HostedData.create(data, 1L << 20));
        assertTrue(store.isFile());
        assertNull(HostedStoreSeed.recorded(data));
    }

    @Test
    public void aStoreThatIsThereKeepsItsRecordWhenTheAppAsksForOneAgain() throws Exception {
        store(T);
        HostedStoreSeed.write(data, A);
        assertFalse(HostedData.create(data, 1L << 20));
        assertEquals(A, HostedStoreSeed.recorded(data));
    }

    @Test
    public void aRemoveAndAnUpdateOfTheSetDoNotTouchTheRecord() throws Exception {
        // Remove deletes the set's folders only (PhoneSetupHosted.remove: work, inputs, image, import), never run/
        set(A, T);
        store(T + 10);
        HostedStoreSeed.write(data, A);
        HostedSetupCore.deleteTree(image);
        assertFalse(image.exists());
        assertEquals(A, HostedStoreSeed.recorded(data));
        assertTrue(store.isFile());
    }

    // -- a start --------------------------------------------------------------------------------------------------

    @Test
    public void aStartWritesTheSetsSeedAsTheRecordOnceAndNeverRewritesWhatIsThere() throws Exception {
        set(A, T);
        assertTrue(HostedData.create(data, 1L << 20));
        String said = HostedStoreSeed.started(root);
        assertTrue(said, said.startsWith("recorded the set's seed"));
        assertEquals(A, HostedStoreSeed.recorded(data));
        File r = HostedStoreSeed.record(data);
        assertTrue(r.setLastModified(T));
        said = HostedStoreSeed.started(root);
        assertTrue(said, said.startsWith("the record is the set's seed"));
        assertEquals(T, r.lastModified());
    }

    @Test
    public void aStartWithASetThatNamesNoSeedKeepsNoRecordAndDoesNotFail() throws Exception {
        store(T);
        String said = HostedStoreSeed.started(root);
        assertTrue(said, said.contains("no record kept"));
        assertNull(HostedStoreSeed.recorded(data));
    }

    @Test
    public void aStartThatCannotWriteTheRecordSaysSoAndDoesNotFail() throws Exception {
        set(A, T);
        // the record's place is a folder that is not empty: the rename cannot put a file over it
        assertTrue(HostedStoreSeed.record(data).mkdirs());
        Files.write(new File(HostedStoreSeed.record(data), "in-the-way").toPath(), new byte[1]);
        String said = HostedStoreSeed.started(root);
        assertTrue(said, said.contains("could not be written"));
    }

    // -- reading the files ----------------------------------------------------------------------------------------

    @Test
    public void theRuleIsReadOffTheFilesOfTheSetAndTheStore() throws Exception {
        set(A, T);
        assertEquals(Verdict.NO_STORE, HostedStoreSeed.check(root).verdict);
        // an old store made before the record, last written after the seed: its seed is the set's
        store(T + 5000);
        Finding f = HostedStoreSeed.check(root);
        assertEquals(f.line(), Verdict.ADOPT, f.verdict);
        assertEquals(A, f.setSeed);
        assertNull(f.recorded);
        // the same store, the seed made again after its last run: the app cannot tell
        set(B, T + 9000);
        f = HostedStoreSeed.check(root);
        assertEquals(f.line(), Verdict.UNKNOWN, f.verdict);
        // with a record the file times do not matter
        HostedStoreSeed.write(data, A);
        f = HostedStoreSeed.check(root);
        assertEquals(f.line(), Verdict.ERASES, f.verdict);
        assertEquals(A, f.recorded);
        assertEquals(B, f.setSeed);
        set(A, T + 9000);
        assertEquals(Verdict.SAME, HostedStoreSeed.check(root).verdict);
    }

    @Test
    public void aLeftOverNewStoreIsNotAStore() throws Exception {
        set(A, T);
        Files.write(new File(data, HostedData.STORE_NEW).toPath(), new byte[10]);
        assertEquals(Verdict.NO_STORE, HostedStoreSeed.check(root).verdict);
    }

    // -- the whole story of the trap -------------------------------------------------------------------------

    @Test
    public void removeThenSetUpWithAnotherSeedIsCaughtAtTheStartAndTheUserDecides() throws Exception {
        // 1. the first start of a new iPhone from set A
        set(A, T);
        assertNull(HostedStoreSeed.startRefusal(root));
        assertTrue(HostedData.create(data, 1L << 20));
        HostedStoreSeed.started(root);
        store(T + 100_000);
        assertEquals(Verdict.SAME, HostedStoreSeed.check(root).verdict);
        assertNull(HostedStoreSeed.startRefusal(root));
        // 2. Remove: the set goes, the iPhone and its record stay; 3. Set up under a build whose seed job makes another seed
        HostedSetupCore.deleteTree(image);
        assertEquals(A, HostedStoreSeed.recorded(data));
        image.mkdirs();
        set(B, T + 200_000);
        // 4. the next start would erase the iPhone: both starts ask the rule and are refused with words, not run
        Finding f = HostedStoreSeed.check(root);
        assertEquals(f.line(), Verdict.ERASES, f.verdict);
        String why = HostedStoreSeed.startRefusal(root);
        assertNotNull(why);
        assertTrue(why, why.contains("would start the iPhone over") && why.contains("erase its data") && why.contains("asks what to do"));
        // 5. the user leaves it: nothing changed, the store and the record are as they were
        assertTrue(store.isFile());
        assertEquals(A, HostedStoreSeed.recorded(data));
        assertNotNull(HostedStoreSeed.startRefusal(root));
        // 6. the user erases it (HostedSeedAsk): the store and the record go, the start makes a new iPhone from set B
        HostedData.erase(data, x -> x.length());
        assertNull(HostedStoreSeed.startRefusal(root));
        assertTrue(HostedData.create(data, 1L << 20));
        HostedStoreSeed.started(root);
        assertEquals(B, HostedStoreSeed.recorded(data));
        store(T + 300_000);
        assertEquals(Verdict.SAME, HostedStoreSeed.check(root).verdict);
        assertNull(HostedStoreSeed.startRefusal(root));
    }

    @Test
    public void aSetRemadeBeforeThisBuildHadARecordIsCaughtByTheFileTimesAndTheUserMayTakeTheChance() throws Exception {
        // an old iPhone (last written at T+1000), then the set was made again (T+5000): no record anywhere
        set(B, T + 5000);
        store(T + 1000);
        Finding f = HostedStoreSeed.check(root);
        assertEquals(Verdict.UNKNOWN, f.verdict);
        String why = HostedStoreSeed.startRefusal(root);
        assertNotNull(why);
        assertTrue(why, why.contains("may start the iPhone over") && why.contains("cannot tell"));
        // "Start" in the dialog notes the set's seed for this store (HostedSeedAsk.goOn): the question is not asked again
        HostedStoreSeed.write(data, f.setSeed);
        assertNull(HostedStoreSeed.startRefusal(root));
    }

    // -- the words --------------------------------------------------------------------------------------------

    @Test
    public void theDialogsSayPlainlyThatIosWouldStartTheIphoneOverAndOfferTheChoices() {
        String e = HostedStoreSeed.erasesText(3_200_000_000L);
        assertTrue(e, e.contains("3.2 GB of data") && e.contains("erases the iPhone's data and starts as new"));
        assertTrue(e, e.contains("Erase it yourself") && e.contains("leave things as they are") && e.contains("untouched"));
        assertFalse(HostedStoreSeed.erasesText(0).contains("GB"));
        String u = HostedStoreSeed.unknownText(0);
        assertTrue(u, u.contains("cannot tell which files") && u.contains("take the chance") && u.contains("erase it yourself"));
        assertTrue(u, u.contains("leave things as they are"));
        assertEquals("iOS 27 would start this iPhone over", HostedStoreSeed.ERASES_TITLE);
        assertEquals("Leave it", HostedStoreSeed.LEAVE);
        assertEquals("Erase and start", HostedStoreSeed.ERASE_AND_START);
        // (the safe answers are never the erase)
        assertNotEquals(HostedStoreSeed.LEAVE, HostedStoreSeed.ERASE_AND_START);
        assertNotEquals(HostedStoreSeed.NOT_NOW, HostedStoreSeed.ERASE_AND_START);
    }

    @Test
    public void thePanelAndTheRefusalNameWhatIsWrongInEachCase() {
        Finding erases = HostedStoreSeed.decide(B, A, true, 0, 0), unknown = HostedStoreSeed.decide(A, null, true, T + 1, T);
        assertTrue(HostedStoreSeed.panelLine(erases), HostedStoreSeed.panelLine(erases).contains("would start your iPhone over")
                && HostedStoreSeed.panelLine(erases).contains("Start asks first"));
        assertTrue(HostedStoreSeed.panelLine(unknown), HostedStoreSeed.panelLine(unknown).contains("cannot tell whether iOS 27 would start your iPhone over"));
        assertNotEquals(HostedStoreSeed.panelLine(erases), HostedStoreSeed.panelLine(unknown));
        assertNotEquals(HostedStoreSeed.refusal(erases), HostedStoreSeed.refusal(unknown));
    }

    @Test
    public void theRemoveDialogTellsTheTruthAboutTheStore() {
        String with = HostedStoreSeed.removeText("17.9 GB", true, 5_100_000_000L);
        assertTrue(with, with.contains("17.9 GB") && with.contains("5.1 GB of data") && with.contains("the files it was started from go with the set"));
        assertTrue(with, with.contains("start the iPhone over and erase its data") && with.contains("asks you first") && with.contains("leave it"));
        assertFalse(with, with.contains("stays where") || with.contains("The Data store of earlier iOS 27 runs stays"));
        String without = HostedStoreSeed.removeText("17.9 GB", false, 0);
        assertTrue(without, without.contains("no iPhone data") && !without.contains("erase"));
    }

    @Test
    public void theSetUpPageTellsWhatASetMadeNowMayDoToTheIphoneThatIsStillThere() {
        String n = HostedStoreSeed.setupNote(2_000_000_000L);
        assertTrue(n, n.contains("2.0 GB of data") && n.contains("still on this phone") && n.contains("erase its data"));
        assertTrue(n, n.contains("asks you before such a start") && n.contains("leave it"));
    }
}

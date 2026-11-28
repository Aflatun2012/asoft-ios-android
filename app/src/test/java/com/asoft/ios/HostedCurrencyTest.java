package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedCurrency.Part;
import com.asoft.ios.HostedCurrency.Result;
import com.asoft.ios.HostedCurrency.SetFacts;
import com.asoft.ios.HostedCurrency.State;

/**
 * Whether a finished set is this build's (HostedCurrency): a manifest written the way the setup writes it, with the kernel
 * and the seed of the real pins (setup/hosted27.json) or of others, against those pins. And the seed job's recipe
 * (HostedSeedJob.recipe), which is half of the seed's answer.
 */
public class HostedCurrencyTest {
    private static final String OTHER = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER2 = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HostedSetupPlan plan;
    private HostedSetupPlan.KernelKit kk;
    private HostedSetupPlan.Expect expect;

    @Before
    public void readThePins() throws Exception {
        plan = HostedK2Fixture.plan(HostedK2Fixture.tree());
        kk = plan.kernelKit;
        expect = plan.seed.expectFor(plan.seed.roottweakArgs);
        assertNotNull("the pins have a reference for the arguments the phone uses", expect);
    }

    private static HostedManifest.FileFact fact(String path, long size, String sha) {
        return new HostedManifest.FileFact(path, size, sha);
    }

    /** The kernel, its list, the seed and the overlay exactly as this build would make them. */
    private HostedManifest.Facts thisBuilds() {
        List<HostedManifest.FileFact> overlay = new ArrayList<>();
        for (HostedSetupPlan.KitFile f : expect.overlay) {
            overlay.add(fact(f.path, f.size, f.sha256));
        }
        Map<String, Object> seedInfo = new LinkedHashMap<>();
        seedInfo.put("format", "tar");
        seedInfo.put("root", "/private/var");
        seedInfo.put("entries", 20864.0);
        seedInfo.put("added", 66.0);
        seedInfo.put("changed", 1.0);
        Map<String, Object> hook = new LinkedHashMap<>();
        hook.put("tool", "userland/roottweak");
        hook.put("build", "24A446");
        return new HostedManifest.Facts(fact("data.seed", expect.seedBytes, expect.seedSha256), seedInfo,
                fact("kernel.kc", kk.kernel.size, kk.kernel.sha256), fact("kernel.kc.hashes", kk.hashes.size, kk.hashes.sha256), overlay, hook);
    }

    private HostedManifest.Facts with(HostedManifest.Facts f, HostedManifest.FileFact seed, HostedManifest.FileFact kernel,
            HostedManifest.FileFact list, List<HostedManifest.FileFact> overlay) {
        return new HostedManifest.Facts(seed != null ? seed : f.seed, f.seedInfo, kernel != null ? kernel : f.kernel,
                list != null ? list : f.kernelList, overlay != null ? overlay : f.overlay, f.hookInfo);
    }

    private String manifest(HostedManifest.Facts f) throws IOException {
        return new String(HostedManifest.build(plan, f), StandardCharsets.UTF_8);
    }

    private SetFacts set(HostedManifest.Facts f) throws IOException {
        SetFacts s = HostedCurrency.parse(manifest(f));
        assertNull(s.problem);
        return s;
    }

    // -- the kernel ----------------------------------------------------------------------------------------------

    @Test
    public void aSetMadeByThisBuildIsCurrentInBothParts() throws Exception {
        Result r = HostedCurrency.check(set(thisBuilds()), plan, null, null, null);
        assertEquals(r.line(), State.CURRENT, r.kernel.state);
        assertEquals(r.line(), State.CURRENT, r.seed.state);
        assertTrue(r.current());
        assertFalse(r.kernel.stale());
        // the facts say what was compared
        assertTrue(r.kernel.facts, r.kernel.facts.contains(kk.kernel.size + " bytes") && r.kernel.facts.contains(kk.kernel.sha256.substring(0, 12)));
        assertTrue(r.seed.facts, r.seed.facts.contains("reference") && r.seed.facts.contains(expect.seedSha256.substring(0, 12)));
    }

    @Test
    public void aKernelOfAnotherKitIsOldAndTheFactsNameBothKernels() throws Exception {
        // the same size, another hash: what a kit with a changed kernel gives
        HostedManifest.Facts f = with(thisBuilds(), null, fact("kernel.kc", kk.kernel.size, OTHER), fact("kernel.kc.hashes", kk.hashes.size, OTHER2), null);
        Part k = HostedCurrency.kernel(set(f), plan, null);
        assertEquals(State.OLD, k.state);
        assertTrue(k.stale());
        assertTrue(k.facts, k.facts.contains(OTHER.substring(0, 12)) && k.facts.contains(kk.kernel.sha256.substring(0, 12)));
        assertTrue(k.facts, k.facts.contains("this version makes"));
        // another size alone is old too
        f = with(thisBuilds(), null, fact("kernel.kc", kk.kernel.size + 4096, kk.kernel.sha256), null, null);
        assertEquals(State.OLD, HostedCurrency.kernel(set(f), plan, null).state);
        // the seed of that set is still this build's: the two parts are judged apart
        assertEquals(State.CURRENT, HostedCurrency.seed(set(f), plan, null, null).state);
    }

    @Test
    public void aKernelWhoseHashListIsNotThePinnedOneIsOld() throws Exception {
        HostedManifest.Facts f = with(thisBuilds(), null, null, fact("kernel.kc.hashes", kk.hashes.size, OTHER), null);
        Part k = HostedCurrency.kernel(set(f), plan, null);
        assertEquals(State.OLD, k.state);
        assertTrue(k.facts, k.facts.contains("hash list"));
    }

    @Test
    public void theKernelTheUserBroughtIsTheirOwnAndNotOld() throws Exception {
        HostedManifest.Facts f = with(thisBuilds(), null, fact("kernel.kc", 95_000_000, OTHER), fact("kernel.kc.hashes", 2944, OTHER2), null);
        Part k = HostedCurrency.kernel(set(f), plan, OTHER);
        assertEquals(State.OWN, k.state);
        assertFalse(k.stale());
        assertTrue(k.facts, k.facts.contains("you brought"));
        // a record of another kernel (one brought before, since replaced) says nothing about this one
        assertEquals(State.OLD, HostedCurrency.kernel(set(f), plan, OTHER2).state);
        // and with no record a set from before the record reads as old: it cannot say that its kernel was brought
        assertEquals(State.OLD, HostedCurrency.kernel(set(f), plan, null).state);
        // the pinned kernel with a stale record of an own one is simply current
        assertEquals(State.CURRENT, HostedCurrency.kernel(set(thisBuilds()), plan, OTHER).state);
    }

    @Test
    public void aSetWhoseFactsCannotBeReadIsNotKnownAndNeverCurrent() throws Exception {
        List<SetFacts> unreadable = new ArrayList<>();
        unreadable.add(null);
        unreadable.add(SetFacts.unreadable("manifest.json could not be read: EIO"));
        unreadable.add(HostedCurrency.parse("not json at all"));
        unreadable.add(HostedCurrency.parse("[1, 2]"));
        unreadable.add(HostedCurrency.parse("{\"format\": 1}"));
        unreadable.add(HostedCurrency.read(tmp.newFolder("empty")));
        unreadable.add(HostedCurrency.read(new File(tmp.getRoot(), "nowhere")));
        for (SetFacts s : unreadable) {
            Result r = HostedCurrency.check(s, plan, null, null, null);
            assertEquals(State.NOT_KNOWN, r.kernel.state);
            assertEquals(State.NOT_KNOWN, r.seed.state);
            assertFalse(r.current());
            assertTrue(r.kernel.stale() && r.seed.stale());
            assertFalse(r.kernel.facts.isEmpty());
        }
        // an own-kernel record or a recipe does not make an unreadable set known
        Result r = HostedCurrency.check(SetFacts.unreadable("gone"), plan, OTHER, OTHER, OTHER);
        assertEquals(State.NOT_KNOWN, r.kernel.state);
        assertEquals(State.NOT_KNOWN, r.seed.state);
    }

    @Test
    public void anEntryWithoutAUsableSizeOrHashIsNotKnown() throws Exception {
        String good = manifest(thisBuilds());
        // the kernel's hash is not one
        String noHash = good.replace(kk.kernel.sha256, "zz");
        assertNotEquals(good, noHash);
        Result r = HostedCurrency.check(HostedCurrency.parse(noHash), plan, null, null, null);
        assertEquals(State.NOT_KNOWN, r.kernel.state);
        assertTrue(r.kernel.facts, r.kernel.facts.contains("no usable entry for the kernel"));
        assertEquals(State.CURRENT, r.seed.state);
        // the list's entry is gone: the kernel alone is not enough to say current
        String noList = good.replace(kk.hashes.sha256, "zz");
        r = HostedCurrency.check(HostedCurrency.parse(noList), plan, null, null, null);
        assertEquals(State.NOT_KNOWN, r.kernel.state);
        assertTrue(r.kernel.facts, r.kernel.facts.contains("hash list"));
        // the seed's hash is not one
        String noSeed = good.replace(expect.seedSha256, expect.seedSha256.toUpperCase(java.util.Locale.ROOT));
        r = HostedCurrency.check(HostedCurrency.parse(noSeed), plan, null, null, null);
        assertEquals(State.NOT_KNOWN, r.seed.state);
        assertEquals(State.CURRENT, r.kernel.state);
    }

    @Test
    public void aBuildThatPinsNoKernelOrNoSeedCannotSayCurrent() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        t.remove("kernelKit");
        HostedSetupPlan noKernel = HostedK2Fixture.plan(t);
        Part k = HostedCurrency.kernel(set(thisBuilds()), noKernel, null);
        assertEquals(State.NOT_KNOWN, k.state);
        assertTrue(k.facts, k.facts.contains("pins no kernel"));
        // (a kernel the user brought is still their own under such a build)
        assertEquals(State.OWN, HostedCurrency.kernel(set(thisBuilds()), noKernel, kk.kernel.sha256).state);
        assertEquals(State.NOT_KNOWN, HostedCurrency.kernel(set(thisBuilds()), null, null).state);
        assertEquals(State.NOT_KNOWN, HostedCurrency.seed(set(thisBuilds()), null, OTHER, OTHER).state);
    }

    // -- the seed -----------------------------------------------------------------------------------------------

    @Test
    public void aSeedOfAnEarlierBuildIsOldWhenNothingSaysOtherwise() throws Exception {
        HostedManifest.Facts f = with(thisBuilds(), fact("data.seed", expect.seedBytes, OTHER), null, null, null);
        Part s = HostedCurrency.seed(set(f), plan, null, null);
        assertEquals(State.OLD, s.state);
        assertTrue(s.facts, s.facts.contains(OTHER.substring(0, 12)) && s.facts.contains(expect.seedSha256.substring(0, 12)));
        // a recipe on one side only compares nothing
        assertEquals(State.OLD, HostedCurrency.seed(set(f), plan, OTHER, null).state);
        assertEquals(State.OLD, HostedCurrency.seed(set(f), plan, null, OTHER).state);
    }

    @Test
    public void aSeedMadeByThisBuildsRecipeIsCurrentWhateverCameOut() throws Exception {
        // the phone's seed is not pinned: one that differs from the PC's reference is still this build's when its recipe is
        HostedManifest.Facts f = with(thisBuilds(), fact("data.seed", expect.seedBytes + 512, OTHER), null, null, null);
        Part s = HostedCurrency.seed(set(f), plan, OTHER2, OTHER2);
        assertEquals(State.CURRENT, s.state);
        assertTrue(s.facts, s.facts.contains("recipe"));
        // another recipe and another seed: old, and the facts name both recipes
        s = HostedCurrency.seed(set(f), plan, OTHER, OTHER2);
        assertEquals(State.OLD, s.state);
        assertTrue(s.facts, s.facts.contains(OTHER.substring(0, 12)) && s.facts.contains(OTHER2.substring(0, 12)));
        // another recipe that gave the reference all the same (a change that does not reach the seed): current
        assertEquals(State.CURRENT, HostedCurrency.seed(set(thisBuilds()), plan, OTHER, OTHER2).state);
    }

    @Test
    public void anOverlayThatIsNotTheReferencesMakesTheSeedOld() throws Exception {
        HostedManifest.Facts base = thisBuilds();
        List<HostedManifest.FileFact> changed = new ArrayList<>(base.overlay);
        HostedManifest.FileFact first = changed.get(0);
        changed.set(0, fact(first.path, first.size, OTHER));
        Part s = HostedCurrency.seed(set(with(base, null, null, null, changed)), plan, null, null);
        assertEquals(State.OLD, s.state);
        assertTrue(s.facts, s.facts.contains("the overlay files differ"));
        // one file fewer, one more
        List<HostedManifest.FileFact> fewer = new ArrayList<>(base.overlay);
        fewer.remove(fewer.size() - 1);
        assertEquals(State.OLD, HostedCurrency.seed(set(with(base, null, null, null, fewer)), plan, null, null).state);
        List<HostedManifest.FileFact> more = new ArrayList<>(base.overlay);
        more.add(fact("overlay/userland/zz-extra.json", 5, OTHER));
        assertEquals(State.OLD, HostedCurrency.seed(set(with(base, null, null, null, more)), plan, null, null).state);
    }

    @Test
    public void withNoReferenceAndNoRecipeTheSeedIsNotKnown() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.block(t, "seed").remove("expect");
        HostedSetupPlan noReference = HostedK2Fixture.plan(t);
        assertNull(noReference.seed.expectFor(noReference.seed.roottweakArgs));
        Part s = HostedCurrency.seed(set(thisBuilds()), noReference, null, null);
        assertEquals(State.NOT_KNOWN, s.state);
        assertTrue(s.facts, s.facts.contains("nothing to compare"));
        // the recipes still decide
        assertEquals(State.CURRENT, HostedCurrency.seed(set(thisBuilds()), noReference, OTHER, OTHER).state);
        assertEquals(State.OLD, HostedCurrency.seed(set(thisBuilds()), noReference, OTHER, OTHER2).state);
    }

    @Test
    public void theSetsFactsKeepTheSeedsWordsAndTheTweaksBlockAsTheyStand() throws Exception {
        SetFacts s = set(thisBuilds());
        assertEquals("[format, root, entries, added, changed]", s.seedInfo.keySet().toString());
        assertEquals("tar", s.seedInfo.get("format"));
        assertEquals(20864.0, s.seedInfo.get("entries"));
        assertEquals("[hook, hook_sha256, commit, dirty, info]", s.tweaks.keySet().toString());
        assertEquals(plan.manifest.hookSha256, s.tweaks.get("hook_sha256"));
        assertEquals(expect.overlay.size(), s.overlay.size());
        assertEquals("kernel.kc.hashes", s.kernelList.path);
        // read from a folder as the app reads it
        File image = tmp.newFolder("image");
        Files.write(new File(image, "manifest.json").toPath(), manifest(thisBuilds()).getBytes(StandardCharsets.UTF_8));
        SetFacts fromFile = HostedCurrency.read(image);
        assertNull(fromFile.problem);
        assertEquals(kk.kernel.sha256, fromFile.kernel.sha256);
        assertEquals(expect.seedSha256, fromFile.seed.sha256);
    }

    // -- the seed job's recipe ----------------------------------------------------------------------------------------

    private static final File SCRIPT = new File("../setup/phone/jobs/hosted27-seed.sh");

    private static String script() throws IOException {
        return new String(Files.readAllBytes(SCRIPT.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void theRecipeIsTheSameForTheSameJobAndAnotherForAnyOtherInput() throws Exception {
        String r = HostedSeedJob.recipe(script(), plan);
        assertTrue(r, r.matches("[0-9a-f]{64}"));
        assertEquals(r, HostedSeedJob.recipe(script(), HostedK2Fixture.plan(HostedK2Fixture.tree())));
        // the script
        assertNotEquals(r, HostedSeedJob.recipe(script().replace("DEVICE_NAME='ASoftware iPhone'", "DEVICE_NAME='Another'"), plan));
        // a constant of the job
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.block(t, "seed").put("epoch", 1790621656.0);
        assertNotEquals(r, HostedSeedJob.recipe(script(), HostedK2Fixture.plan(t)));
        // the kit (a synthetic one in place of the real)
        HostedK2Fixture.Kit kit = new HostedK2Fixture.Kit(tmp.newFolder("kit"));
        assertNotEquals(r, HostedSeedJob.recipe(script(), HostedK2Fixture.plan(kit)));
        // the OS image the job reads
        t = HostedK2Fixture.tree();
        HostedK2Fixture.file(t, "os.img").put("sha256", OTHER);
        assertNotEquals(r, HostedSeedJob.recipe(script(), HostedK2Fixture.plan(t)));
        // not the kernel kit: it has no part in the seed
        t = HostedK2Fixture.tree();
        t.remove("kernelKit");
        assertEquals(r, HostedSeedJob.recipe(script(), HostedK2Fixture.plan(t)));
    }

    @Test
    public void theRecipeIsKeptBesideTheSeedJobsReportsAndGoesWithASeedThatHasNone() throws Exception {
        File keep = tmp.newFolder("seed");
        assertNull(HostedSeedJob.madeRecipe(keep));
        assertNull(HostedSeedJob.madeRecipe(new File(keep, "nowhere")));
        File dir = tmp.newFolder("out"), image = tmp.newFolder("image2");
        answer(dir);
        HostedSeedJob.place(dir, image, keep, OTHER);
        assertEquals(OTHER, HostedSeedJob.madeRecipe(keep));
        assertTrue(new File(image, "data.seed").isFile());
        // a seed placed with no recipe (a build's own tests, a harness) must not inherit the one before it
        answer(dir);
        HostedSeedJob.place(dir, image, keep);
        assertNull(HostedSeedJob.madeRecipe(keep));
        // something that is not a recipe is none
        Files.write(new File(keep, HostedSeedJob.RECIPE).toPath(), "not a hash\n".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedSeedJob.madeRecipe(keep));
    }

    /** What the seed job hands back, small: seedwork/ with the two reports, a seed and an overlay folder. */
    private static void answer(File dir) throws IOException {
        File sw = new File(dir, HostedSeedJob.SEEDWORK);
        new File(sw, "overlay/userland").mkdirs();
        Files.write(new File(sw, "seed.json").toPath(), "{}".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(sw, "hook-info.json").toPath(), "{}".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(sw, "data.seed").toPath(), new byte[1024]);
        Files.write(new File(sw, "overlay/userland/xnuhost.conf").toPath(), "x\n".getBytes(StandardCharsets.US_ASCII));
    }
}

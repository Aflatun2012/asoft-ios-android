package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedCurrency.Part;
import com.asoft.ios.HostedCurrency.Result;
import com.asoft.ios.HostedCurrency.State;
import com.asoft.ios.HostedK2Fixture.KernelMade;
import com.asoft.ios.HostedK2Fixture.Kit;
import com.asoft.ios.HostedK2Fixture.Rec;
import com.asoft.ios.HostedSetupCore.Env;
import com.asoft.ios.HostedUpdate.Action;

/**
 * The update of a finished image set (HostedUpdate): which steps it runs for what HostedCurrency found, and the run itself on
 * a folder, with the two helper VM jobs stood in for by functions. The set is a small one made the way the setup makes it
 * (the pins' files at small sizes, a seed, an overlay, a kernel, the manifest written by the manifest step), "old" where its
 * kernel or seed is not the one the plan pins. What every run is held to: after a success the set is whole and this build's;
 * after a stop, a failure or a kill, it is byte for byte the set it was, or (a kill once the files were moving) the new one.
 */
public class HostedUpdateTest {
    private static final int KERNEL_BYTES = 9 << 20;
    private static final String KIT_NAME = "hosted27-kernel-kit-24A446.tar";
    /** What stands in for the recipe of this build's seed job. */
    private static final String RECIPE_NOW = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Rec rec = new Rec();
    private File root, image, imports, manifest;
    private Kit helper, kernelKit;
    private KernelMade made;
    private HostedSetupPlan plan;
    private byte[] newSeed;
    private final AtomicInteger kernelRuns = new AtomicInteger(), seedRuns = new AtomicInteger();
    /** The step markers a step asked to be cleared: an update must clear none. */
    private final List<String> cleared = new ArrayList<>();

    @Before
    public void make() throws Exception {
        root = tmp.newFolder("hosted27");
        image = HostedSetupCore.image(root);
        image.mkdirs();
        manifest = new File(image, "manifest.json");
        imports = HostedKernelImport.importDir(root);
        helper = new Kit(tmp.newFolder("helperwork"));
        kernelKit = new Kit(tmp.newFolder("kernelwork"), HostedK2Fixture.KERNEL_KIT_PATHS, new String[0]);
        made = new KernelMade(tmp.newFolder("made"), KERNEL_BYTES);
        plan = planFor(helper);
        newSeed = new byte[10240 + 512 * 30];
        new Random(7).nextBytes(newSeed);
    }

    /** The real pins with small images, @helperKit as the kit, and the kernel kit whose job gives @made. */
    @SuppressWarnings("unchecked")
    private HostedSetupPlan planFor(Kit helperKit) throws IOException {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, helperKit, "https://example.invalid/hosted27-kit-24A446.tar");
        HostedK2Fixture.useKernelKit(t, kernelKit, "https://example.invalid/" + KIT_NAME, made);
        long[] sizes = {(3 << 20) + 17, (2 << 20) + 5, 1 << 20};
        String[] images = {"os.img", "systemos.img", "app.img"};
        for (int i = 0; i < 3; i++) {
            Map<String, Object> f = HostedK2Fixture.file(t, images[i]);
            f.put("size", (double) sizes[i]);
            ((Map<String, Object>) f.get("hashes")).put("size", (double) HostedHashList.listSize(sizes[i], HostedSetupPlan.CHUNK));
        }
        for (Object m : (List<Object>) HostedK2Fixture.block(t, "source").get("members")) {
            if ("app".equals(((Map<String, Object>) m).get("role"))) {
                ((Map<String, Object>) m).put("bytes", (double) (1 << 20));
            }
        }
        return HostedK2Fixture.plan(t);
    }

    // -- the jobs of the tests, and the environment -------------------------------------------------------------------

    private HostedSetupCore.KernelJob kernelJob(byte[] kernel, byte[] list) {
        return (e, kitDir, to) -> {
            kernelRuns.incrementAndGet();
            assertNull(HostedKit.problem(kitDir, plan.kernelKit.kit, () -> false));
            Files.write(new File(to, "kernel.kc").toPath(), kernel);
            Files.write(new File(to, "kernel.kc.hashes").toPath(), list);
        };
    }

    /** The seed job: this build's kit must be unpacked for it, and it answers beside the set, never in it. */
    private HostedSetupCore.SeedJob seedJob() {
        return (e, toImage, toKeep) -> {
            seedRuns.incrementAndGet();
            assertEquals(HostedUpdate.stageImage(root), toImage);
            assertEquals(HostedUpdate.stageKeep(root), toKeep);
            assertNull(HostedKit.problem(HostedKit.dir(root), plan.kit, () -> false));
            write(new File(toKeep, "seed.json"), "{\"format\": \"tar\", \"root\": \"/private/var\", \"entries\": 20900, \"added\": 70, \"changed\": 1}\n");
            write(new File(toKeep, "hook-info.json"), "{\"tool\": \"userland/roottweak\", \"build\": \"24A446\", \"marker\": \"the new hook\"}\n");
            write(new File(toKeep, HostedSeedJob.RECIPE), RECIPE_NOW + "\n");
            Files.write(prepare(new File(toImage, "data.seed")).toPath(), newSeed);
            for (String o : new String[] {"owner-trust.json", "xnuhost.conf", "new-file.json"}) {
                write(new File(toImage, "overlay/userland/" + o), "new overlay " + o + "\n");
            }
        };
    }

    private Env env(BooleanSupplier cancelled) throws IOException {
        Env e = new Env(root, plan, rec, cancelled, new IpswFetch[1], null, null, cleared::add, "unused");
        // the kernel kit's tar in import/ under the release's name; the helper kit as a local file in place of the download
        File tar = new File(imports, KIT_NAME);
        if (!tar.isFile()) {
            imports.mkdirs();
            Files.copy(kernelKit.tar.toPath(), tar.toPath());
        }
        e.kernelKitUrl = PhoneSetupHosted.localKernelKit(root, plan);
        e.kitUrl = helper.tar.getPath();
        e.kernelJob = kernelJob(made.kernelBytes, made.hashesBytes);
        e.seedJob = seedJob();
        return e;
    }

    private Env env() throws IOException {
        return env(() -> false);
    }

    private static File prepare(File f) {
        f.getParentFile().mkdirs();
        return f;
    }

    private static void write(File f, String text) throws IOException {
        Files.write(prepare(f).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] read(File f) throws IOException {
        return Files.readAllBytes(f.toPath());
    }

    // -- a finished set ------------------------------------------------------------------------------------------------

    /**
     * The set as a finished setup leaves it. @oldKernel: its kernel is not the one the plan pins (one byte is another), as after
     * an app update that brought a new kernel kit. @kernelThere: the kernel and its list are in the image folder already. Its seed is
     * never the plan's reference (it is noise), as the seed of an earlier build.
     */
    private void finishedSet(boolean oldKernel, boolean kernelThere) throws Exception {
        Random r = new Random(1);
        for (HostedSetupPlan.FileSpec f : plan.files) {
            byte[] b = new byte[(int) f.size];
            r.nextBytes(b);
            Files.write(prepare(new File(image, f.path)).toPath(), b);
            if (f.hashes != null) {
                Files.write(new File(image, f.hashes.path).toPath(), new byte[(int) f.hashes.size]);
            }
        }
        byte[] seed = new byte[10240 + 512 * 20];
        r.nextBytes(seed);
        Files.write(new File(image, "data.seed").toPath(), seed);
        if (!kernelThere) {
            File k = HostedK2Fixture.kernel(new File(image, "kernel.kc"), KERNEL_BYTES, "24A446");
            if (oldKernel) {
                byte[] b = read(k);
                b[5000] ^= 1;
                Files.write(k.toPath(), b);
            }
            HostedHashList.write(k, new File(image, "kernel.kc.hashes"), HostedSetupPlan.CHUNK, d -> { }, () -> false);
        }
        for (String o : new String[] {"owner-trust.json", "xnuhost.conf", "report.txt", "bin/oneios-seed"}) {
            write(new File(image, "overlay/userland/" + o), "overlay " + o + "\n");
        }
        File keep = HostedSeedJob.keep(root);
        write(new File(keep, "seed.json"), "{\"format\": \"tar\", \"root\": \"/private/var\", \"entries\": 20862, \"added\": 64, \"changed\": 1}\n");
        write(new File(keep, "hook-info.json"), "{\"tool\": \"userland/roottweak\", \"build\": \"24A446\", \"marker\": \"the old hook\"}\n");
        HostedSetupCore.manifest(env());
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(c.problem, c.ok);
        rec.steps.clear();
        rec.logs.clear();
    }

    private void finishedSet(boolean oldKernel) throws Exception {
        finishedSet(oldKernel, false);
    }

    /** What HostedCurrency finds about the set now. */
    private Result found() {
        return HostedCurrency.check(HostedCurrency.read(image), plan, HostedSetupCore.ownKernel(root),
                HostedSeedJob.madeRecipe(HostedSeedJob.keep(root)), RECIPE_NOW);
    }

    /** Every file under @dir by its path: its SHA-256. */
    private static Map<String, String> snapshot(File dir) throws IOException {
        Map<String, String> out = new TreeMap<>();
        walk(dir, dir, out);
        return out;
    }

    private static void walk(File base, File dir, Map<String, String> out) throws IOException {
        File[] all = dir.listFiles();
        if (all == null) {
            return;
        }
        for (File f : all) {
            if (f.isDirectory()) {
                walk(base, f, out);
            } else {
                out.put(base.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/'), HostedK2Fixture.sha256(read(f)));
            }
        }
    }

    private static Map<?, ?> doc(File manifest) throws IOException {
        return (Map<?, ?>) MiniJson.parse(new String(read(manifest), StandardCharsets.UTF_8));
    }

    private static Map<?, ?> entry(File manifest, String path) throws IOException {
        for (Object o : (List<?>) doc(manifest).get("files")) {
            if (path.equals(((Map<?, ?>) o).get("path"))) {
                return (Map<?, ?>) o;
            }
        }
        throw new AssertionError("no entry for " + path);
    }

    private void assertTheSetIsAsItWas(String at, Map<String, String> before) throws IOException {
        assertEquals(at, before, snapshot(image));
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(at + ": " + c.problem, c.ok);
        assertFalse(at, HostedUpdate.stage(root).exists());
        assertTrue(at + ": " + cleared, cleared.isEmpty());
    }

    // -- which steps -----------------------------------------------------------------------------------------------

    private static Result result(State kernel, State seed) {
        return new Result(new Part(kernel, "the kernel's facts"), new Part(seed, "the seed's facts"));
    }

    @Test
    public void onlyTheStepsOfWhatIsNotCurrentRunAndTheManifestAfterThem() {
        Action none = HostedUpdate.decide(result(State.CURRENT, State.CURRENT), plan, false);
        assertFalse(none.needed());
        assertEquals(Collections.emptyList(), none.steps());
        for (boolean store : new boolean[] {false, true}) {
            Action k = HostedUpdate.decide(result(State.OLD, State.CURRENT), plan, store);
            assertEquals(Arrays.asList("kernel", "manifest"), k.steps());
            assertTrue(k.needed() && k.kernel && !k.seed && !k.seedHeld);
        }
        Action s = HostedUpdate.decide(result(State.CURRENT, State.OLD), plan, false);
        assertEquals(Arrays.asList("kit", "seed", "manifest"), s.steps());
        assertTrue(s.seed && !s.kernel && !s.seedHeld);
        assertEquals(Arrays.asList("kit", "seed", "kernel", "manifest"), HostedUpdate.decide(result(State.OLD, State.OLD), plan, false).steps());
        // what could not be compared is made again like what is old: never taken for current
        assertEquals(Arrays.asList("kernel", "manifest"), HostedUpdate.decide(result(State.NOT_KNOWN, State.CURRENT), plan, false).steps());
        assertEquals(Arrays.asList("kit", "seed", "manifest"), HostedUpdate.decide(result(State.CURRENT, State.NOT_KNOWN), plan, false).steps());
        // the kernel the user brought is left alone, alone or beside a seed that is made again
        assertFalse(HostedUpdate.decide(result(State.OWN, State.CURRENT), plan, false).needed());
        assertEquals(Arrays.asList("kit", "seed", "manifest"), HostedUpdate.decide(result(State.OWN, State.OLD), plan, false).steps());
        // every step is one of the setup's own, in the setup's order
        List<String> order = new ArrayList<>();
        for (String[] st : PhoneSetupHosted.STEPS) {
            order.add(st[0]);
        }
        List<String> all = HostedUpdate.decide(result(State.OLD, State.OLD), plan, false).steps();
        for (int i = 0; i < all.size(); i++) {
            assertTrue(all.get(i), order.contains(all.get(i)));
            assertTrue(i == 0 || order.indexOf(all.get(i - 1)) < order.indexOf(all.get(i)));
        }
    }

    @Test
    public void withADataStoreTheSeedIsHeldAndIsNeverAStep() {
        Action held = HostedUpdate.decide(result(State.CURRENT, State.OLD), plan, true);
        assertTrue(held.seedHeld);
        assertFalse(held.seed);
        assertFalse(held.needed());
        assertEquals(Collections.emptyList(), held.steps());
        Action both = HostedUpdate.decide(result(State.OLD, State.OLD), plan, true);
        assertEquals(Arrays.asList("kernel", "manifest"), both.steps());
        assertTrue(both.seedHeld && !both.seed);
        assertTrue(HostedUpdate.decide(result(State.CURRENT, State.NOT_KNOWN), plan, true).seedHeld);
        // a current seed is not held: there is nothing to hold
        assertFalse(HostedUpdate.decide(result(State.OLD, State.CURRENT), plan, true).seedHeld);
    }

    @Test
    public void whateverWasFoundTheSeedStepIsNeverSelectedWhileADataStoreExists() {
        // the guest's kernel erases a store whose seed is another one: with a store there, no finding of the check may lead to
        // the seed job (or to the helper kit it runs with); the erase is the user's own act, after which there is no store
        for (State kernel : State.values()) {
            for (State seed : State.values()) {
                Action a = HostedUpdate.decide(result(kernel, seed), plan, true);
                String at = kernel + "/" + seed;
                assertFalse(at, a.seed);
                assertFalse(at, a.steps().contains("seed"));
                assertFalse(at, a.steps().contains("kit"));
                // a seed that is not this build's is held, and held is all it is
                assertEquals(at, seed == State.OLD || seed == State.NOT_KNOWN, a.seedHeld);
                // and the same finding without a store never holds: the two are the one difference a store makes
                Action free = HostedUpdate.decide(result(kernel, seed), plan, false);
                assertFalse(at, free.seedHeld);
                assertEquals(at, a.seedHeld, free.seed);
                assertEquals(at, a.kernel, free.kernel);
            }
        }
    }

    @Test
    public void aBuildThatCannotMakeAPartDoesNotOfferToMakeIt() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        t.remove("kernelKit");
        HostedSetupPlan noKernelKit = HostedK2Fixture.plan(t);
        Action a = HostedUpdate.decide(result(State.NOT_KNOWN, State.CURRENT), noKernelKit, false);
        assertFalse(a.needed());
        // the panel still does not call such a set current
        assertTrue(HostedUpdate.readyNote(a, false), HostedUpdate.readyNote(a, false).startsWith("Not compared with this version of the app: the kernel's facts"));
        assertFalse(HostedUpdate.decide(result(State.OLD, State.OLD), null, false).needed());
    }

    @Test
    public void theUpdateAsksForTheRoomOfItsBiggestStep() {
        assertEquals(0, PhoneSetupHosted.updateNeedBytes((Action) null));
        assertEquals(0, PhoneSetupHosted.updateNeedBytes(HostedUpdate.decide(result(State.CURRENT, State.CURRENT), plan, false)));
        assertEquals((long) ((PhoneSetupHosted.addGB("kernel") + 1.5) * 1e9),
                PhoneSetupHosted.updateNeedBytes(HostedUpdate.decide(result(State.OLD, State.CURRENT), plan, true)));
        assertEquals((long) ((PhoneSetupHosted.addGB("seed") + 1.5) * 1e9),
                PhoneSetupHosted.updateNeedBytes(HostedUpdate.decide(result(State.OLD, State.OLD), plan, false)));
    }

    // -- the words -------------------------------------------------------------------------------------------------

    @Test
    public void thePanelSaysInPlainWordsWhatIsNotThisBuildsAndThatTheDataStays() throws Exception {
        HostedSetupPlan real = HostedK2Fixture.plan(HostedK2Fixture.tree());
        String kernel = HostedUpdate.panelText(HostedUpdate.decide(result(State.OLD, State.CURRENT), real, true), real, null);
        assertEquals("iOS 27 needs a short update before it starts: the kernel on this phone is not the one this version of the app makes. "
                + "About a minute, with a 40 MB download. Your iPhone's apps and data stay as they are.", kernel);
        // with a seed that is held, the panel says why it stays and what would bring the new one
        String held = HostedUpdate.panelText(HostedUpdate.decide(result(State.OLD, State.OLD), real, true), real, null);
        assertTrue(held, held.startsWith(kernel));
        assertTrue(held, held.contains("iOS 27 would start it over") && held.contains("Erase the iPhone"));
        // a seed is made again only where there is no data, and the text says so
        String seed = HostedUpdate.panelText(HostedUpdate.decide(result(State.CURRENT, State.OLD), real, false), real, null);
        assertTrue(seed, seed.contains("the files a new iPhone starts from") && seed.contains("A few minutes") && seed.contains("nothing is lost"));
        assertFalse(seed, seed.contains("kernel"));
        String both = HostedUpdate.panelText(HostedUpdate.decide(result(State.OLD, State.OLD), real, false), real, null);
        assertTrue(both, both.contains("kernel") && both.contains("a new iPhone starts from") && both.contains("40 MB") && both.contains("nothing is lost"));
        // a kernel that could not be compared is not called old
        String unknown = HostedUpdate.panelText(HostedUpdate.decide(result(State.NOT_KNOWN, State.CURRENT), real, true), real, null);
        assertTrue(unknown, unknown.contains("could not be compared"));
        // a try that did not finish is said, under the rest
        String failed = HostedUpdate.panelText(HostedUpdate.decide(result(State.OLD, State.CURRENT), real, true), real, "the server answers 404");
        assertTrue(failed, failed.startsWith(kernel) && failed.endsWith("\nThe last try did not finish: the server answers 404"));
    }

    @Test
    public void aStartWaitsForTheUpdateUnlessTheUserChoseToStartWithoutIt() {
        Action kernel = HostedUpdate.decide(result(State.OLD, State.CURRENT), plan, true);
        String no = HostedUpdate.startRefusal(kernel, false);
        assertEquals("iOS 27 needs a short update first: its panel on the home screen has Update.", no);
        assertNull(HostedUpdate.startRefusal(kernel, true));
        assertEquals(HostedUpdate.WAIVED_LINE, HostedUpdate.readyNote(kernel, true));
        assertNull(HostedUpdate.readyNote(kernel, false));
        // nothing to update: a start is free, with or without a choice
        Action none = HostedUpdate.decide(result(State.CURRENT, State.CURRENT), plan, true);
        assertNull(HostedUpdate.startRefusal(none, false));
        assertNull(HostedUpdate.readyNote(none, false));
        // a held seed does not stand before a start: it is a line on the panel
        Action held = HostedUpdate.decide(result(State.CURRENT, State.OLD), plan, true);
        assertNull(HostedUpdate.startRefusal(held, false));
        assertEquals(HostedUpdate.HELD_LINE, HostedUpdate.readyNote(held, false));
        // the user's own kernel, and a set the setup did not finish here
        assertEquals(HostedUpdate.OWN_KERNEL_LINE, HostedUpdate.readyNote(HostedUpdate.decide(result(State.OWN, State.CURRENT), plan, true), false));
        assertNull(HostedUpdate.startRefusal(null, false));
        assertEquals(HostedUpdate.NOT_COMPARED_LINE, HostedUpdate.readyNote(null, false));
        // the choice is for one finding: another set or another build is another key
        assertNotEquals(kernel.key(), HostedUpdate.decide(new Result(new Part(State.OLD, "another kernel"), new Part(State.CURRENT, "the seed's facts")),
                plan, true).key());
    }

    // -- the kernel made again ---------------------------------------------------------------------------------------

    @Test
    public void anOldKernelIsMadeAgainAndPutInPlaceWithItsListAndTheManifestAndNothingElseChanges() throws Exception {
        finishedSet(true);
        File store = new File(HostedRun.data(root), HostedData.STORE);
        write(store, "the user's iPhone");
        Map<String, String> before = snapshot(image);
        Map<?, ?> seedBefore = entry(manifest, "data.seed");
        Object tweaksBefore = doc(manifest).get("tweaks");
        Result found = found();
        assertEquals(found.line(), State.OLD, found.kernel.state);
        Action a = HostedUpdate.decide(found, plan, HostedData.exists(HostedRun.data(root)));
        assertEquals(Arrays.asList("kernel", "manifest"), a.steps());
        assertTrue(a.seedHeld);

        HostedUpdate.run(env(), a, () -> true);

        assertEquals(1, kernelRuns.get());
        assertEquals(0, seedRuns.get());
        assertArrayEquals(made.kernelBytes, read(new File(image, "kernel.kc")));
        assertArrayEquals(made.hashesBytes, read(new File(image, "kernel.kc.hashes")));
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(c.problem, c.ok);
        assertEquals(State.CURRENT, found().kernel.state);
        // nothing else of the set changed: the same files, and all but the three with the bytes they had
        Map<String, String> after = snapshot(image);
        assertEquals(before.keySet(), after.keySet());
        for (String p : before.keySet()) {
            boolean remade = p.equals("kernel.kc") || p.equals("kernel.kc.hashes") || p.equals("manifest.json");
            assertEquals(p, !remade, before.get(p).equals(after.get(p)));
        }
        // the manifest names the new kernel and says of the seed, word for word, what it said
        assertEquals(HostedK2Fixture.sha256(made.kernelBytes), entry(manifest, "kernel.kc").get("sha256"));
        assertEquals(HostedK2Fixture.sha256(made.hashesBytes), entry(manifest, "kernel.kc.hashes").get("sha256"));
        assertEquals(seedBefore, entry(manifest, "data.seed"));
        assertEquals(tweaksBefore, doc(manifest).get("tweaks"));
        // the user's Data store was not touched, and nothing of the update is left
        assertEquals("the user's iPhone", new String(read(store), StandardCharsets.UTF_8));
        assertFalse(HostedUpdate.stage(root).exists());
        assertFalse(HostedKernelJob.made(root).exists());
        assertFalse(HostedKit.kernelDir(root).exists());
        assertTrue(cleared.toString(), cleared.isEmpty());
        assertEquals("hosted27:manifest 100 " + HostedUpdate.DONE, rec.last());
        // a second update finds nothing to do
        assertFalse(HostedUpdate.decide(found(), plan, true).kernel);
    }

    @Test
    public void anUpdateKeepsTheRecordOfTheSeedTheStoreWasStartedFromAndTheStartStaysFree() throws Exception {
        // the seed is old, a store is there: the update holds the seed, so the record is still the set's, and a start asks nothing
        finishedSet(true);
        File data = HostedRun.data(root);
        write(new File(data, HostedData.STORE), "the user's iPhone");
        String seedSha = (String) entry(manifest, "data.seed").get("sha256");
        HostedStoreSeed.write(data, seedSha);
        assertEquals(HostedStoreSeed.Verdict.SAME, HostedStoreSeed.check(root).verdict);
        Action a = HostedUpdate.decide(found(), plan, true);
        assertTrue(a.kernel && a.seedHeld);

        HostedUpdate.run(env(), a, () -> true);

        assertEquals(seedSha, HostedStoreSeed.recorded(data));
        HostedStoreSeed.Finding f = HostedStoreSeed.check(root);
        assertEquals(f.line(), HostedStoreSeed.Verdict.SAME, f.verdict);
        assertEquals(seedSha, f.setSeed);
        assertNull(HostedStoreSeed.startRefusal(root));
        // and the update touched nothing in the Data folder but what it was told to leave
        assertEquals("the user's iPhone", new String(read(new File(data, HostedData.STORE)), StandardCharsets.UTF_8));
    }

    @Test
    public void anUpdateThatMakesANewSeedHasNoStoreToLoseAndTheFirstStartRecordsTheNewSeed() throws Exception {
        finishedSet(false);
        File data = HostedRun.data(root);
        HostedUpdate.run(env(), HostedUpdate.decide(found(), plan, false), () -> false);
        assertEquals(HostedK2Fixture.sha256(newSeed), entry(manifest, "data.seed").get("sha256"));
        assertNull(HostedStoreSeed.recorded(data));
        assertEquals(HostedStoreSeed.Verdict.NO_STORE, HostedStoreSeed.check(root).verdict);
        assertNull(HostedStoreSeed.startRefusal(root));
        // the first start makes the store and notes the seed it will be started from
        assertTrue(HostedData.create(data, 1L << 20));
        HostedStoreSeed.started(root);
        assertEquals(HostedK2Fixture.sha256(newSeed), HostedStoreSeed.recorded(data));
        assertEquals(HostedStoreSeed.Verdict.SAME, HostedStoreSeed.check(root).verdict);
    }

    @Test
    public void aStopAnywhereBeforeTheFilesArePutInPlaceLeavesTheOldSetAsItWas() throws Exception {
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        Action a = HostedUpdate.decide(found(), plan, true);
        String[] points = {"Checking the iOS 27 kernel files", "Unpacking the iOS 27 kernel files", "Taking in the kernel",
                "Reading what the set is made of", "The new manifest is written"};
        for (String at : points) {
            AtomicBoolean stop = new AtomicBoolean();
            rec.onStep = line -> {
                if (line.contains(at)) {
                    stop.set(true);
                }
            };
            IOException e = assertThrows(at, IOException.class, () -> HostedUpdate.run(env(stop::get), a, () -> true));
            assertEquals(at, "stopped", e.getMessage());
            assertTrue(at, stop.get());
            assertTheSetIsAsItWas(at, before);
            assertEquals(at, State.OLD, found().kernel.state);
        }
        rec.onStep = null;
        // the kernel the job made and the pins confirmed waits: the next try takes it in without making it again
        int runs = kernelRuns.get();
        assertEquals(1, runs);
        HostedUpdate.run(env(), a, () -> true);
        assertEquals(runs, kernelRuns.get());
        assertArrayEquals(made.kernelBytes, read(new File(image, "kernel.kc")));
        assertTrue(HostedImage.check(image).ok);
        assertEquals(State.CURRENT, found().kernel.state);
        assertFalse(HostedKernelJob.made(root).exists());
    }

    @Test
    public void aFailedKernelJobLeavesTheOldSetAsItWas() throws Exception {
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        Action a = HostedUpdate.decide(found(), plan, true);
        Env e = env();
        e.kernelJob = (env, kitDir, to) -> {
            kernelRuns.incrementAndGet();
            // (half of an answer, as a job that died would leave it)
            Files.write(new File(to, "kernel.kc").toPath(), new byte[4096]);
            throw new IOException("the helper VM's kernel job failed (emit: prelink emit failed (exit 4))");
        };
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(e, a, () -> true));
        assertTrue(ex.getMessage(), ex.getMessage().contains("prelink emit failed"));
        assertTheSetIsAsItWas("failed job", before);
        assertFalse(HostedKernelJob.made(root).exists());
        // and the old kernel is still the one its list and the manifest are of
        HostedHashList.verify(new File(image, "kernel.kc.hashes"), new File(image, "kernel.kc"), d -> { }, () -> false);
        assertEquals(State.OLD, found().kernel.state);
    }

    @Test
    public void aKernelThatIsNotThePinnedOneIsNeverPutInPlace() throws Exception {
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        Action a = HostedUpdate.decide(found(), plan, true);
        Env e = env();
        byte[] wrong = made.kernelBytes.clone();
        wrong[9999] ^= 1;
        e.kernelJob = kernelJob(wrong, made.hashesBytes);
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(e, a, () -> true));
        assertTrue(ex.getMessage(), ex.getMessage().startsWith("the kernel made on this phone is not the one this build expects"));
        assertTheSetIsAsItWas("wrong kernel", before);
    }

    @Test
    public void aStepThatWouldGoBackAndFetchInASetupStopsTheUpdateAndClearsNoMarker() throws Exception {
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        Action a = HostedUpdate.decide(found(), plan, true);
        Env e = env();
        e.kernelJob = (env, kitDir, to) -> {
            throw new HostedSetupCore.Refetch("Apple's kernelcache is not there at its size any more: the earlier steps are run again");
        };
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(e, a, () -> true));
        assertFalse(ex instanceof HostedSetupCore.Refetch);
        assertTrue(ex.getMessage(), ex.getMessage().contains("Apple's kernelcache is not there") && ex.getMessage().contains("The update changed nothing"));
        assertTheSetIsAsItWas("refetch", before);
    }

    @Test
    public void aSeedThatIsNoLongerTheFileTheManifestListsStopsTheUpdate() throws Exception {
        finishedSet(true);
        Action a = HostedUpdate.decide(found(), plan, true);
        // the seed that stays is damaged: a manifest with its new hash would make iOS 27 start the iPhone over
        File seed = new File(image, "data.seed");
        byte[] b = read(seed);
        b[700] ^= 1;
        Files.write(seed.toPath(), b);
        Map<String, String> before = snapshot(image);
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(env(), a, () -> true));
        assertTrue(ex.getMessage(), ex.getMessage().startsWith("data.seed is not the file the set's manifest lists"));
        assertTrue(ex.getMessage(), ex.getMessage().contains("starts an iPhone over"));
        assertEquals(before, snapshot(image));
        assertFalse(HostedUpdate.stage(root).exists());
    }

    @Test
    public void theManifestOfASeedThatStaysKeepsItsOwnWordsWhenThisBuildsHookIsAnother() throws Exception {
        finishedSet(true);
        Map<?, ?> seedBefore = entry(manifest, "data.seed");
        Object tweaksBefore = doc(manifest).get("tweaks");
        String hookBefore = plan.manifest.hookSha256;
        // a later build: another helper kit, so another hook in the plan's manifest constants
        File dir = tmp.newFolder("helper2");
        Kit helper2 = new Kit(dir);
        helper2.files.put(HostedSetupPlan.HOOK_IN_KIT, "#!/usr/bin/env python3\n# the hook of a later build\n".getBytes(StandardCharsets.US_ASCII));
        helper2.pack(dir);
        plan = planFor(helper2);
        assertNotEquals(hookBefore, plan.manifest.hookSha256);
        Action a = HostedUpdate.decide(found(), plan, true);
        assertEquals(Arrays.asList("kernel", "manifest"), a.steps());
        HostedUpdate.run(env(), a, () -> true);
        // the kernel is this build's; the seed's entry and the tweaks block still say which hook made that seed
        assertEquals(HostedK2Fixture.sha256(made.kernelBytes), entry(manifest, "kernel.kc").get("sha256"));
        assertEquals(seedBefore, entry(manifest, "data.seed"));
        assertEquals(tweaksBefore, doc(manifest).get("tweaks"));
        assertEquals(hookBefore, ((Map<?, ?>) doc(manifest).get("tweaks")).get("hook_sha256"));
        assertTrue(HostedImage.check(image).ok);
    }

    // -- a kill ------------------------------------------------------------------------------------------------------

    /** Everything staged and checked, as run() has it at the moment before the files move; with the journal when @journal. */
    private Action staged(boolean journal) throws Exception {
        Action a = HostedUpdate.decide(found(), plan, true);
        Env e = env();
        File si = HostedUpdate.stageImage(root);
        si.mkdirs();
        HostedSetupCore.kernelFromKit(e, si, false);
        HostedSetupCore.updateManifest(e, si, HostedUpdate.stageKeep(root));
        if (journal) {
            HostedUpdate.begin(root, a);
        }
        return a;
    }

    private void killAfterMoving(String... names) throws Exception {
        finishedSet(true);
        staged(true);
        for (String n : names) {
            Files.move(new File(HostedUpdate.stageImage(root), n).toPath(), new File(image, n).toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        assertEquals(HostedUpdate.FINISHED, HostedUpdate.settle(root));
        assertArrayEquals(made.kernelBytes, read(new File(image, "kernel.kc")));
        assertArrayEquals(made.hashesBytes, read(new File(image, "kernel.kc.hashes")));
        assertEquals(HostedK2Fixture.sha256(made.kernelBytes), entry(manifest, "kernel.kc").get("sha256"));
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(c.problem, c.ok);
        HostedHashList.verify(new File(image, "kernel.kc.hashes"), new File(image, "kernel.kc"), d -> { }, () -> false);
        assertEquals(State.CURRENT, found().kernel.state);
        assertFalse(HostedUpdate.stage(root).exists());
        assertNull(HostedUpdate.settle(root));
    }

    @Test
    public void aKillBeforeTheFirstFileMovedIsFinishedBySettle() throws Exception {
        killAfterMoving();
    }

    @Test
    public void aKillWithTheKernelMovedAndItsListNotIsFinishedBySettle() throws Exception {
        killAfterMoving("kernel.kc");
    }

    @Test
    public void aKillWithOnlyTheManifestLeftIsFinishedBySettle() throws Exception {
        killAfterMoving("kernel.kc", "kernel.kc.hashes");
    }

    @Test
    public void aKillAfterTheLastFileMovedOnlyClearsUp() throws Exception {
        killAfterMoving("kernel.kc", "kernel.kc.hashes", "manifest.json");
    }

    @Test
    public void aKillBeforeTheFilesWereToMoveLeavesTheOldSetAndWhatWasMadeIsDropped() throws Exception {
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        staged(false);
        assertTrue(HostedUpdate.stage(root).isDirectory());
        assertEquals(before, snapshot(image));
        assertEquals(HostedUpdate.DROPPED, HostedUpdate.settle(root));
        assertTheSetIsAsItWas("no journal", before);
        assertEquals(State.OLD, found().kernel.state);
        assertNull(HostedUpdate.settle(root));
        // and the next update starts from nothing staged and goes through
        HostedUpdate.run(env(), HostedUpdate.decide(found(), plan, true), () -> true);
        assertEquals(State.CURRENT, found().kernel.state);
    }

    // -- the seed ----------------------------------------------------------------------------------------------------

    @Test
    public void withNoDataStoreAnOldSeedIsMadeAgainWithItsOverlayAndItsReports() throws Exception {
        finishedSet(false);
        Result found = found();
        assertEquals(found.line(), State.CURRENT, found.kernel.state);
        assertEquals(found.line(), State.OLD, found.seed.state);
        Action a = HostedUpdate.decide(found, plan, false);
        assertEquals(Arrays.asList("kit", "seed", "manifest"), a.steps());
        byte[] kernel = read(new File(image, "kernel.kc"));
        Map<String, String> before = snapshot(image);

        HostedUpdate.run(env(), a, () -> false);

        assertEquals(1, seedRuns.get());
        assertEquals(0, kernelRuns.get());
        assertArrayEquals(newSeed, read(new File(image, "data.seed")));
        // the overlay is the new one as a whole: what the old one had and the new has not is gone
        assertTrue(new File(image, "overlay/userland/new-file.json").isFile());
        assertFalse(new File(image, "overlay/userland/report.txt").exists());
        assertFalse(new File(image, "overlay/userland/bin").exists());
        // the job's reports and its recipe are the kept ones now, and the manifest is written from them and from this plan
        File keep = HostedSeedJob.keep(root);
        assertEquals(RECIPE_NOW, HostedSeedJob.madeRecipe(keep));
        assertTrue(new String(read(new File(keep, "seed.json")), StandardCharsets.UTF_8).contains("20900"));
        Map<?, ?> seed = entry(manifest, "data.seed");
        assertEquals(HostedK2Fixture.sha256(newSeed), seed.get("sha256"));
        assertEquals(20900.0, seed.get("entries"));
        Map<?, ?> tweaks = (Map<?, ?>) doc(manifest).get("tweaks");
        assertEquals(plan.manifest.hookSha256, tweaks.get("hook_sha256"));
        assertEquals("the new hook", ((Map<?, ?>) tweaks.get("info")).get("marker"));
        // the kernel was not this update's business
        assertArrayEquals(kernel, read(new File(image, "kernel.kc")));
        assertEquals(before.get("kernel.kc.hashes"), snapshot(image).get("kernel.kc.hashes"));
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(c.problem, c.ok);
        // made by this build's recipe: current, although its bytes are not the PC reference's
        assertEquals(State.CURRENT, found().seed.state);
        assertFalse(HostedUpdate.stage(root).exists());
        assertTrue(cleared.toString(), cleared.isEmpty());
    }

    @Test
    public void aSeedIsNeverMadeOrPutInPlaceOnceTheIPhoneHasData() throws Exception {
        finishedSet(false);
        Action a = HostedUpdate.decide(found(), plan, false);
        assertTrue(a.seed);
        Map<String, String> before = snapshot(image);
        String reportBefore = new String(read(new File(HostedSeedJob.keep(root), "seed.json")), StandardCharsets.UTF_8);
        // a store is there when the update begins, although the decision was taken without one: the job does not even run
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(env(), a, () -> true));
        assertTrue(ex.getMessage(), ex.getMessage().contains("has data now") && ex.getMessage().contains("Nothing was changed"));
        assertEquals(0, seedRuns.get());
        assertTheSetIsAsItWas("store at the start", before);
        // a store that came while the job ran (a start from elsewhere): the new seed is made and then not put in place
        ex = assertThrows(IOException.class, () -> HostedUpdate.run(env(), a, () -> seedRuns.get() > 0));
        assertTrue(ex.getMessage(), ex.getMessage().contains("has data now"));
        assertEquals(1, seedRuns.get());
        assertTheSetIsAsItWas("store during the job", before);
        assertEquals(reportBefore, new String(read(new File(HostedSeedJob.keep(root), "seed.json")), StandardCharsets.UTF_8));
        assertNull(HostedSeedJob.madeRecipe(HostedSeedJob.keep(root)));
    }

    @Test
    public void aStopWhileTheSeedIsMadeLeavesTheOldSeedOverlayAndReports() throws Exception {
        finishedSet(true);
        Action a = HostedUpdate.decide(found(), plan, false);
        assertEquals(Arrays.asList("kit", "seed", "kernel", "manifest"), a.steps());
        Map<String, String> before = snapshot(image);
        Map<String, String> keepBefore = snapshot(HostedSeedJob.keep(root));
        // the stop comes when the seed is made and the kernel is next
        AtomicBoolean stop = new AtomicBoolean();
        Env e = env(stop::get);
        HostedSetupCore.SeedJob job = seedJob();
        e.seedJob = (env, toImage, toKeep) -> {
            job.make(env, toImage, toKeep);
            stop.set(true);
        };
        IOException ex = assertThrows(IOException.class, () -> HostedUpdate.run(e, a, () -> false));
        assertEquals("stopped", ex.getMessage());
        assertEquals(1, seedRuns.get());
        assertEquals(0, kernelRuns.get());
        assertTheSetIsAsItWas("stop after the seed job", before);
        assertEquals(keepBefore, snapshot(HostedSeedJob.keep(root)));
        // the whole update, both parts, then goes through in one run
        HostedUpdate.run(env(), a, () -> false);
        Result now = found();
        assertEquals(now.line(), State.CURRENT, now.kernel.state);
        assertEquals(now.line(), State.CURRENT, now.seed.state);
        assertTrue(HostedImage.check(image).ok);
    }

    // -- the user's own kernel ---------------------------------------------------------------------------------------

    @Test
    public void aBroughtKernelIsRecordedAsTheUsersOwnAndIsNotReplaced() throws Exception {
        // the setup's kernel step with a kernel in import/ (built on a PC: not the pinned one)
        File brought = HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        byte[] b = read(brought);
        b[7000] ^= 1;
        Files.write(brought.toPath(), b);
        assertNull(HostedSetupCore.ownKernel(root));
        HostedSetupCore.kernel(env());
        assertEquals(0, kernelRuns.get());
        assertEquals(HostedK2Fixture.sha256(b), HostedSetupCore.ownKernel(root));
        finishedSet(false, true);
        Result found = found();
        assertEquals(found.line(), State.OWN, found.kernel.state);
        Action a = HostedUpdate.decide(found, plan, true);
        assertFalse(a.needed());
        assertEquals(HostedUpdate.HELD_LINE, HostedUpdate.readyNote(a, false));
        // without the record the same set reads as old: that is what a set from before the record looks like
        assertEquals(State.OLD, HostedCurrency.kernel(HostedCurrency.read(image), plan, null).state);
        // a kernel the phone makes later (an update the user asked for by removing theirs is the same code) takes the record away
        HostedUpdate.run(env(), new Action(true, false, true, found), () -> true);
        assertNull(HostedSetupCore.ownKernel(root));
        assertEquals(State.CURRENT, found().kernel.state);
        assertArrayEquals(made.kernelBytes, read(new File(image, "kernel.kc")));
    }

    @Test
    public void theSetupsOwnKernelStepFromTheKitDropsTheRecordOfABroughtOne() throws Exception {
        Files.write(HostedSetupCore.ownKernelFile(root).toPath(), (HostedK2Fixture.sha256(new byte[3]) + "\n").getBytes(StandardCharsets.US_ASCII));
        HostedSetupCore.kernel(env());
        assertEquals(1, kernelRuns.get());
        assertNull(HostedSetupCore.ownKernel(root));
        assertArrayEquals(made.kernelBytes, read(new File(image, "kernel.kc")));
        // something in the file that is not a hash is no record
        Files.write(HostedSetupCore.ownKernelFile(root).toPath(), "kernel.kc\n".getBytes(StandardCharsets.US_ASCII));
        assertNull(HostedSetupCore.ownKernel(root));
    }

    @Test
    public void settleWithNothingStagedDoesNothing() throws Exception {
        assertNull(HostedUpdate.settle(root));
        finishedSet(true);
        Map<String, String> before = snapshot(image);
        assertNull(HostedUpdate.settle(root));
        assertEquals(before, snapshot(image));
        // an update with nothing to make touches nothing either
        HostedUpdate.run(env(), HostedUpdate.decide(result(State.CURRENT, State.CURRENT), plan, true), () -> true);
        assertEquals(before, snapshot(image));
        assertFalse(HostedUpdate.stage(root).exists());
        assertEquals(0, kernelRuns.get() + seedRuns.get());
    }
}

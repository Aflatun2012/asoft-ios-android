package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedK2Fixture.Kit;
import com.asoft.ios.HostedK2Fixture.Rec;
import com.asoft.ios.HostedSetupCore.Env;

/**
 * The kernel step and the manifest step on a folder (HostedSetupCore.kernel, .manifest): the kernel taken in from import/,
 * the stop that says how to bring one, and the manifest made from small stand-ins for the images, the seed and the overlay,
 * checked by the same HostedImage.check the app starts iOS 27 by.
 */
public class HostedKernelManifestStepsTest {
    private static final int KERNEL_BYTES = 9 << 20;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Rec rec = new Rec();
    private File root, image, imports;
    private HostedSetupPlan plan;
    private Kit kit;

    @Before
    public void make() throws Exception {
        root = tmp.newFolder("hosted27");
        image = HostedSetupCore.image(root);
        image.mkdirs();
        imports = HostedKernelImport.importDir(root);
        kit = new Kit(tmp.newFolder("kitwork"));
        plan = HostedK2Fixture.tinyPlan(kit, (3 << 20) + 17, (2 << 20) + 5);
    }

    private Env env(BooleanSupplier cancelled) {
        return new Env(root, plan, rec, cancelled, new IpswFetch[1], null, null, step -> { }, "unused");
    }

    private Env env() {
        return env(() -> false);
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    // -- the kernel ---------------------------------------------------------------------------------------------

    private File brought(boolean withList) throws IOException {
        File k = HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        if (withList) {
            HostedHashList.write(k, new File(imports, "kernel.kc.hashes"), HostedSetupPlan.CHUNK, d -> { }, () -> false);
        }
        return k;
    }

    @Test
    public void withoutAKernelTheStepStopsWithTheWordsThatSayHowToBringOne() {
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(e.getMessage(), e.getMessage().startsWith(HostedKernelImport.NEEDED));
        assertTrue(e.getMessage(), e.getMessage().contains(imports.getPath()));
        assertTrue(OwnAnswer.is(e.getMessage()));
        assertFalse(new File(image, "kernel.kc").exists());
    }

    @Test
    public void aKernelFromImportIsTakenInWithItsHashListAndTheCopiesGo() throws Exception {
        File k = brought(false);
        byte[] bytes = Files.readAllBytes(k.toPath());
        HostedSetupCore.kernel(env());
        assertArrayEquals(bytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        // the list is made here and is the chunk list of the kernel
        HostedHashList.verify(new File(image, "kernel.kc.hashes"), new File(image, "kernel.kc"), d -> { }, () -> false);
        assertEquals(HostedHashList.listSize(KERNEL_BYTES, HostedSetupPlan.CHUNK), new File(image, "kernel.kc.hashes").length());
        assertFalse(imports.exists());
        assertFalse(new File(image, "kernel.kc.part").exists());
        assertTrue(rec.last(), rec.last().startsWith("hosted27:kernel 100 "));
        assertTrue(rec.logs.toString(), rec.logs.get(rec.logs.size() - 1).startsWith("kernel.kc: " + KERNEL_BYTES + " bytes, SHA-256 "));
    }

    @Test
    public void theUsersOwnHashListIsComparedWithTheOneMadeHere() throws Exception {
        brought(true);
        HostedSetupCore.kernel(env());
        assertTrue(rec.logs.toString(), rec.logs.get(rec.logs.size() - 1).contains("the hash list you brought matches"));
        assertFalse(imports.exists());
    }

    @Test
    public void aHashListOfAnotherKernelIsRefusedAndNothingIsTaken() throws Exception {
        brought(true);
        File list = new File(imports, "kernel.kc.hashes");
        byte[] b = Files.readAllBytes(list.toPath());
        b[40] ^= 1;
        Files.write(list.toPath(), b);
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("is not the hash list of kernel.kc"));
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(new File(image, "kernel.kc.hashes").exists());
        // what the user brought stays for them to fix
        assertTrue(new File(imports, "kernel.kc").isFile());
        assertFalse(OwnAnswer.is(e.getMessage()));
    }

    @Test
    public void aKernelOfAnotherBuildIsRefused() throws Exception {
        HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A447");
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("does not name the build 24A446"));
        assertFalse(new File(image, "kernel.kc").exists());
    }

    @Test
    public void aKernelAlreadyInTheImageFolderIsDoneAndTheImportCopiesAreDropped() throws Exception {
        File k = HostedK2Fixture.kernel(new File(image, "kernel.kc"), KERNEL_BYTES, "24A446");
        HostedHashList.write(k, new File(image, "kernel.kc.hashes"), HostedSetupPlan.CHUNK, d -> { }, () -> false);
        byte[] before = Files.readAllBytes(k.toPath());
        brought(false);
        HostedSetupCore.kernel(env());
        assertArrayEquals(before, Files.readAllBytes(k.toPath()));
        assertFalse(imports.exists());
        // and with nothing in import/ at all
        HostedSetupCore.kernel(env());
    }

    @Test
    public void aKernelInTheImageFolderThatIsNotUsableAsksForOneAndSaysWhy() throws Exception {
        HostedK2Fixture.kernel(new File(image, "kernel.kc"), KERNEL_BYTES, "24A446");
        // (no hash list beside it)
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(e.getMessage(), e.getMessage().startsWith(HostedKernelImport.NEEDED));
        assertTrue(e.getMessage(), e.getMessage().contains("The kernel.kc that is in the image folder cannot be used: kernel.kc.hashes is missing"));
        assertTrue(OwnAnswer.is(e.getMessage()));
        // a list that is not this kernel's
        File k = new File(image, "kernel.kc");
        HostedHashList.write(k, new File(image, "kernel.kc.hashes"), HostedSetupPlan.CHUNK, d -> { }, () -> false);
        byte[] b = Files.readAllBytes(k.toPath());
        b[5 << 20] ^= 1;
        Files.write(k.toPath(), b);
        e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("chunk 5"));
        // a good import replaces it
        brought(false);
        HostedSetupCore.kernel(env());
        HostedHashList.verify(new File(image, "kernel.kc.hashes"), new File(image, "kernel.kc"), d -> { }, () -> false);
    }

    @Test
    public void aStopWhileTheKernelIsTakenInLeavesTheImageFolderAsItWas() throws Exception {
        brought(false);
        AtomicBoolean stop = new AtomicBoolean();
        rec.onStep = line -> {
            if (line.contains("Taking in the kernel")) {
                stop.set(true);
            }
        };
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env(stop::get)));
        assertEquals("stopped", e.getMessage());
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(new File(image, "kernel.kc.part").exists());
        assertFalse(new File(image, "kernel.kc.hashes.part").exists());
        assertTrue(new File(imports, "kernel.kc").isFile());
    }

    // -- the manifest ----------------------------------------------------------------------------------------------

    /** The files the earlier steps leave, small: the K1 files at the tiny plan's sizes, a seed, a kernel, an overlay, the job's reports. */
    private void setUpTheSet() throws Exception {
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
        File k = HostedK2Fixture.kernel(new File(image, "kernel.kc"), KERNEL_BYTES, "24A446");
        HostedHashList.write(k, new File(image, "kernel.kc.hashes"), HostedSetupPlan.CHUNK, d -> { }, () -> false);
        for (String o : new String[] {"owner-trust.json", "xnuhost.conf", "report.txt", "bin/oneios-seed"}) {
            Files.write(prepare(new File(image, "overlay/userland/" + o)).toPath(), ("overlay " + o + "\n").getBytes(StandardCharsets.UTF_8));
        }
        File keep = HostedSeedJob.keep(root);
        keep.mkdirs();
        Files.write(new File(keep, "seed.json").toPath(),
                "{\"format\": \"tar\", \"root\": \"/private/var\", \"entries\": 20862, \"added\": 64, \"changed\": 1}\n".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(keep, "hook-info.json").toPath(), ("{\"tool\": \"userland/roottweak\", \"schema\": 1, \"layout\": \"sealed\", "
                + "\"build\": \"24A446\", \"disabled_jobs\": 142, \"off\": [\"camera plugin: none\", \"not \\u00e9\"], \"not_found\": []}\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static File prepare(File f) {
        f.getParentFile().mkdirs();
        return f;
    }

    /** What the step must have measured: the files as they are on disk. */
    private HostedManifest.Facts measured() throws Exception {
        HostedManifest.FileFact seed = fact("data.seed"), kernel = fact("kernel.kc"), list = fact("kernel.kc.hashes");
        List<HostedManifest.FileFact> overlay = new ArrayList<>();
        for (String o : new String[] {"bin/oneios-seed", "owner-trust.json", "report.txt", "xnuhost.conf"}) {
            overlay.add(fact("overlay/userland/" + o));
        }
        return new HostedManifest.Facts(seed, HostedSetupCore.readObject(new File(HostedSeedJob.keep(root), "seed.json")), kernel, list, overlay,
                HostedSetupCore.readObject(new File(HostedSeedJob.keep(root), "hook-info.json")));
    }

    private HostedManifest.FileFact fact(String rel) throws Exception {
        File f = new File(image, rel);
        return new HostedManifest.FileFact(rel, f.length(), HostedK2Fixture.sha256(Files.readAllBytes(f.toPath())));
    }

    @Test
    public void theManifestStepWritesTheManifestAndTheSetChecksOut() throws Exception {
        setUpTheSet();
        HostedSetupCore.manifest(env());
        File mf = new File(image, "manifest.json");
        assertArrayEquals(HostedManifest.build(plan, measured()), Files.readAllBytes(mf.toPath()));
        assertFalse(new File(image, "manifest.json.part").exists());
        HostedImage.Check c = HostedImage.check(image);
        assertTrue(c.problem, c.ok);
        assertEquals("iOS 27.0.1 (24A446) for iPhone18,2", c.name);
        // 9 K1 files and 3 lists, the seed, the kernel and its list, 4 overlay files
        assertEquals(12 + 1 + 2 + 4, c.files);
        // tweaks.info is the hook's, with its characters and its empty list as it wrote them
        String t = text(mf);
        assertTrue(t, t.contains("\"info\": {\n      \"tool\": \"userland/roottweak\",\n"));
        assertTrue(t, t.contains("not \\u00e9"));
        assertTrue(t, t.contains("\"not_found\": []"));
        assertTrue(t, t.endsWith("}\n"));
        assertTrue(rec.last(), rec.last().startsWith("hosted27:manifest 100 The image set is whole (19 files)"));
    }

    @Test
    public void runningItAgainGivesTheSameBytes() throws Exception {
        setUpTheSet();
        HostedSetupCore.manifest(env());
        byte[] first = Files.readAllBytes(new File(image, "manifest.json").toPath());
        HostedSetupCore.manifest(env());
        assertArrayEquals(first, Files.readAllBytes(new File(image, "manifest.json").toPath()));
    }

    @Test
    public void aMissingStepResultIsNamed() throws Exception {
        setUpTheSet();
        assertTrue(new File(image, "data.seed").delete());
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("data.seed is missing: an earlier step did not make it"));
        assertFalse(new File(image, "manifest.json").exists());

        setUpTheSet();
        assertTrue(new File(HostedSeedJob.keep(root), "seed.json").delete());
        e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("seed.json is missing"));

        setUpTheSet();
        assertTrue(new File(image, "kernel.kc.hashes").delete());
        e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("kernel.kc.hashes is missing"));
    }

    @Test
    public void aHookThatRanForAnotherBuildIsRefused() throws Exception {
        setUpTheSet();
        File info = new File(HostedSeedJob.keep(root), "hook-info.json");
        Files.write(info.toPath(), text(info).replace("24A446", "24A447").getBytes(StandardCharsets.UTF_8));
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("manifest.json cannot be made"));
        assertTrue(e.getMessage(), e.getMessage().contains("the hook ran for build 24A447"));
        assertFalse(new File(image, "manifest.json").exists());
    }

    @Test
    public void aFileThatIsNotTheSizeThePinsSayIsFoundByTheImageCheck() throws Exception {
        setUpTheSet();
        File app = new File(image, "app.img");
        Files.write(app.toPath(), new byte[1000]);
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().startsWith("The image set is not whole: "));
        assertTrue(e.getMessage(), e.getMessage().contains("app.img is 1000 bytes"));
    }

    @Test
    public void aFileTooManyForXnuhostIsRefusedBeforeAnythingIsWritten() throws Exception {
        setUpTheSet();
        for (int i = 0; i < 50; i++) {
            Files.write(prepare(new File(image, "overlay/userland/more/file" + i)).toPath(), new byte[1]);
        }
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env()));
        assertTrue(e.getMessage(), e.getMessage().contains("xnuhost reads at most 64"));
        assertFalse(new File(image, "manifest.json").exists());
    }

    @Test
    public void partFilesInTheOverlayAreNotListed() throws Exception {
        setUpTheSet();
        Files.write(new File(image, "overlay/userland/leftover.json.part").toPath(), new byte[5]);
        HostedSetupCore.manifest(env());
        assertFalse(text(new File(image, "manifest.json")).contains("leftover"));
    }

    @Test
    public void aStopWhileHashingLeavesNoManifest() throws Exception {
        setUpTheSet();
        IOException e = assertThrows(IOException.class, () -> HostedSetupCore.manifest(env(() -> true)));
        assertEquals("stopped", e.getMessage());
        assertFalse(new File(image, "manifest.json").exists());
        assertFalse(new File(image, "manifest.json.part").exists());
    }

    @Test
    public void thePhonesSeedAndKernelAreHashedFromTheirFiles() throws Exception {
        setUpTheSet();
        HostedSetupCore.manifest(env());
        Object doc = MiniJson.parse(text(new File(image, "manifest.json")));
        Map<String, Map<?, ?>> byPath = new LinkedHashMap<>();
        for (Object o : (List<?>) ((Map<?, ?>) doc).get("files")) {
            byPath.put(MiniJson.str((Map<?, ?>) o, "path"), (Map<?, ?>) o);
        }
        for (String p : Arrays.asList("data.seed", "kernel.kc", "kernel.kc.hashes", "overlay/userland/owner-trust.json")) {
            Map<?, ?> f = byPath.get(p);
            assertNotNull(p, f);
            assertEquals(p, fact(p).sha256, f.get("sha256"));
            assertEquals(p, (double) fact(p).size, f.get("size"));
        }
        assertEquals("data-seed", byPath.get("data.seed").get("role"));
        assertEquals("kernel", byPath.get("kernel.kc").get("role"));
        assertEquals("kernel.kc.hashes", byPath.get("kernel.kc").get("hashes"));
    }
}

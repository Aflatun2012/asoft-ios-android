package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedK2Fixture.KernelMade;
import com.asoft.ios.HostedK2Fixture.Kit;
import com.asoft.ios.HostedK2Fixture.Rec;
import com.asoft.ios.HostedSetupCore.Env;

/**
 * The kernel step's three ways (HostedSetupCore.kernel), with the helper VM's job stood in for by a function: the kernel the user
 * brought in import/ always wins; else, with the kernel kit at hand (the tar in import/ under the release's name, or the pinned download),
 * the job runs over the unpacked kit and its result, checked against the pins, is taken in like a brought kernel; else the stop
 * with the words that say what would bring one. The kit's own checks (HostedKit) are the helper kit's, run with the kernel kit's words.
 */
public class HostedKernelStepTest {
    private static final int KERNEL_BYTES = 9 << 20;
    private static final String KIT_NAME = "hosted27-kernel-kit-24A446.tar";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Rec rec = new Rec();
    private File root, image, imports;
    private Kit helper, kernelKit;
    private KernelMade made;
    private HostedSetupPlan plan;
    private ServerSocket server;
    private final List<String> asked = new ArrayList<>();

    @Before
    public void make() throws Exception {
        root = tmp.newFolder("hosted27");
        image = HostedSetupCore.image(root);
        image.mkdirs();
        imports = HostedKernelImport.importDir(root);
        helper = new Kit(tmp.newFolder("helperwork"));
        kernelKit = new Kit(tmp.newFolder("kernelwork"), HostedK2Fixture.KERNEL_KIT_PATHS, new String[0]);
        made = new KernelMade(tmp.newFolder("made"), KERNEL_BYTES);
        plan = planFor("https://example.invalid/" + KIT_NAME);
    }

    @After
    public void stop() throws IOException {
        if (server != null) {
            server.close();
        }
    }

    private HostedSetupPlan planFor(String url) throws IOException {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, helper, "https://example.invalid/hosted27-kit-24A446.tar");
        HostedK2Fixture.useKernelKit(t, kernelKit, url, made);
        return HostedK2Fixture.plan(t);
    }

    private Env env(BooleanSupplier cancelled) {
        return new Env(root, plan, rec, cancelled, new IpswFetch[1], null, null, step -> { }, "unused");
    }

    private Env env() {
        return env(() -> false);
    }

    /** The kernel kit's tar in import/ under the release's name, and the env that takes it from there. */
    private Env envWithKitInImport() throws IOException {
        File tar = new File(imports, KIT_NAME);
        imports.mkdirs();
        Files.copy(kernelKit.tar.toPath(), tar.toPath());
        Env e = env();
        e.kernelKitUrl = PhoneSetupHosted.localKernelKit(root, plan);
        assertEquals(tar.getPath(), e.kernelKitUrl);
        return e;
    }

    /** The job of the tests: counts its runs, checks the kit folder it is given, then writes what @give says. */
    private final AtomicInteger runs = new AtomicInteger();

    private HostedSetupCore.KernelJob job(byte[] kernel, byte[] list) {
        return (e, kitDir, to) -> {
            runs.incrementAndGet();
            // the kit as the plan pins it, unpacked, and nothing else
            assertEquals(HostedKit.kernelDir(root), kitDir);
            assertNull(HostedKit.problem(kitDir, plan.kernelKit.kit, () -> false));
            Files.write(new File(to, "kernel.kc").toPath(), kernel);
            Files.write(new File(to, "kernel.kc.hashes").toPath(), list);
        };
    }

    private HostedSetupCore.KernelJob goodJob() {
        return job(made.kernelBytes, made.hashesBytes);
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private void assertNothingOfTheJobIsLeft(boolean kitFolderKept) {
        assertFalse(HostedKernelJob.made(root).exists());
        assertFalse(HostedKernelJob.jobDir(root).exists());
        assertEquals(kitFolderKept, HostedKit.kernelDir(root).isDirectory());
        assertFalse(new File(root, "setup/kernelkit.tar.part").exists());
        assertFalse(new File(root, "setup/kernelkit.tmp").exists());
        assertFalse(new File(image, "kernel.kc.part").exists());
        assertFalse(new File(image, "kernel.kc.hashes.part").exists());
    }

    // -- 1. the kernel the user brought wins -----------------------------------------------------------------------

    @Test
    public void aKernelFromImportWinsAndTheJobIsNotRunNorTheKitFetched() throws Exception {
        File k = HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        byte[] bytes = Files.readAllBytes(k.toPath());
        // the kit is pinned, the job is there, and even the kit's tar is in import/: none of it is touched
        Env e = envWithKitInImport();
        e.kernelJob = goodJob();
        HostedSetupCore.kernel(e);
        assertEquals(0, runs.get());
        assertArrayEquals(bytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        assertFalse(HostedKit.kernelDir(root).exists());
        assertFalse(rec.steps.toString(), rec.steps.toString().contains("kernel files"));
        assertTrue(rec.last(), rec.last().startsWith("hosted27:kernel 100 "));
        // the tar of the kit is the user's: it stays
        assertTrue(new File(imports, KIT_NAME).isFile());
    }

    @Test
    public void aKernelAlreadyInTheImageFolderNeedsNoJobEither() throws Exception {
        HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        HostedSetupCore.kernel(env());
        Env again = env();
        again.kernelJob = goodJob();
        HostedSetupCore.kernel(again);
        assertEquals(0, runs.get());
        assertEquals("hosted27:kernel 100 The kernel is in place", rec.last());
    }

    // -- 2. the kernel made on the phone ---------------------------------------------------------------------------

    @Test
    public void withTheKitInImportTheJobRunsAndItsKernelIsTakenIn() throws Exception {
        Env e = envWithKitInImport();
        e.kernelJob = goodJob();
        HostedSetupCore.kernel(e);
        assertEquals(1, runs.get());
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        // the list in the image folder is the chunk list of that kernel, the job's own (it was compared with the one made here)
        assertArrayEquals(made.hashesBytes, Files.readAllBytes(new File(image, "kernel.kc.hashes").toPath()));
        HostedHashList.verify(new File(image, "kernel.kc.hashes"), new File(image, "kernel.kc"), d -> { }, () -> false);
        // the kit did its work: its folder goes, its tar in import/ is the user's and stays
        assertNothingOfTheJobIsLeft(false);
        assertTrue(new File(imports, KIT_NAME).isFile());
        assertEquals("hosted27:kernel 100 The kernel is in place", rec.last());
        assertTrue(rec.logs.toString(), rec.logs.get(rec.logs.size() - 1).startsWith("kernel.kc: " + KERNEL_BYTES + " bytes, SHA-256 "));
        assertTrue(rec.logs.toString(), rec.logs.get(rec.logs.size() - 1).contains("made on this phone from Apple's kernelcache, its hash list matches"));
        // the progress ran under the kernel step's id only, in words of the kernel files, 0 to 100 and never backwards after the kit
        int last = -2;
        for (String s : rec.steps) {
            assertTrue(s, s.startsWith("hosted27:kernel "));
            int pct = Integer.parseInt(s.split(" ")[1]);
            assertTrue(s, pct >= last || pct == -1);
            if (pct >= 0) {
                last = pct;
            }
        }
        assertTrue(rec.steps.toString(), rec.steps.toString().contains("Unpacking the iOS 27 kernel files"));
    }

    @Test
    public void aKitAlreadyUnpackedIsNotFetchedAgainAfterAFailedJob() throws Exception {
        Env e = envWithKitInImport();
        e.kernelJob = (env, kitDir, to) -> {
            runs.incrementAndGet();
            throw new IOException("the helper VM's kernel job failed (emit: prelink emit failed (exit 4))");
        };
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("prelink emit failed"));
        // the kit stays for the next run; what the job made, if anything, is gone; nothing reached the image folder
        assertNothingOfTheJobIsLeft(true);
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(OwnAnswer.is(ex.getMessage()));
        // the next run: the folder is good, the tar need not be there
        assertTrue(new File(imports, KIT_NAME).delete());
        Env next = env();
        next.kernelJob = goodJob();
        HostedSetupCore.kernel(next);
        assertEquals(2, runs.get());
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        assertNothingOfTheJobIsLeft(false);
    }

    @Test
    public void aResultThatIsNotThePinnedKernelIsNotTakenAndTheStopIsNotAnOwnAnswer() throws Exception {
        Env e = envWithKitInImport();
        byte[] wrong = made.kernelBytes.clone();
        wrong[9999] ^= 1;
        e.kernelJob = job(wrong, made.hashesBytes);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertTrue(ex.getMessage(), ex.getMessage().startsWith("the kernel made on this phone is not the one this build expects: kernel.kc has SHA-256"));
        assertFalse(OwnAnswer.is(ex.getMessage()));
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(new File(image, "kernel.kc.hashes").exists());
        assertNothingOfTheJobIsLeft(true);
    }

    @Test
    public void aResultWithAnotherHashListIsNotTakenEither() throws Exception {
        Env e = envWithKitInImport();
        byte[] list = made.hashesBytes.clone();
        list[40] ^= 1;
        e.kernelJob = job(made.kernelBytes, list);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("kernel.kc.hashes has SHA-256"));
        assertFalse(new File(image, "kernel.kc").exists());
    }

    @Test
    public void aBadKernelInTheImageFolderIsReplacedByTheOneTheJobMade() throws Exception {
        Files.write(new File(image, "kernel.kc").toPath(), new byte[100]);
        Env e = envWithKitInImport();
        e.kernelJob = goodJob();
        HostedSetupCore.kernel(e);
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
    }

    @Test
    public void aJobThatLeavesNothingIsAStopNotACrash() throws Exception {
        Env e = envWithKitInImport();
        e.kernelJob = (env, kitDir, to) -> runs.incrementAndGet();
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("kernel.kc is missing"));
        assertFalse(new File(image, "kernel.kc").exists());
    }

    @Test
    public void theKitInImportMustBeTheOneThePinsName() throws Exception {
        File tar = new File(imports, KIT_NAME);
        imports.mkdirs();
        // a kit of the helper kit's files is not the kernel kit
        Files.copy(helper.tar.toPath(), tar.toPath());
        Env e = env();
        e.kernelKitUrl = tar.getPath();
        e.kernelJob = goodJob();
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        // the file of the user's is not the pinned one: said, not used; and the download (nothing is published at example.invalid) is tried and said too
        assertTrue(ex.getMessage(), ex.getMessage().contains("is not the iOS 27 kernel files this build expects"));
        assertTrue(ex.getMessage(), ex.getMessage().contains("it was not used. Delete it or replace it with the right file."));
        assertEquals(0, runs.get());
        assertFalse(HostedKit.kernelDir(root).exists());
        assertFalse(new File(root, "setup/kernelkit.tar").exists());
    }

    @Test
    public void aWrongKitInImportDoesNotBlockTheDownloadOfTheRightOne() throws Exception {
        serveNothing();
        routes.put("/release/" + KIT_NAME, Files.readAllBytes(kernelKit.tar.toPath()));
        plan = planFor("http://127.0.0.1:" + server.getLocalPort() + "/release/" + KIT_NAME);
        // another tar under the release's name in import/ (the helper kit's)
        imports.mkdirs();
        Files.copy(helper.tar.toPath(), new File(imports, KIT_NAME).toPath());
        Env e = env();
        e.kernelKitUrl = PhoneSetupHosted.localKernelKit(root, plan);
        e.kernelJob = goodJob();
        HostedSetupCore.kernel(e);
        assertEquals(java.util.Collections.singletonList("/release/" + KIT_NAME), asked);
        assertEquals(1, runs.get());
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        assertTrue(rec.logs.toString(), rec.logs.toString().contains("it was not used"));
        // the wrong file is the user's and stays
        assertTrue(new File(imports, KIT_NAME).isFile());
        assertNothingOfTheJobIsLeft(false);
    }

    @Test
    public void aStopWhileTheKitIsTakenStopsTheStepBeforeTheJob() throws Exception {
        Env e = env(() -> rec.steps.toString().contains("Unpacking"));
        File tar = new File(imports, KIT_NAME);
        imports.mkdirs();
        Files.copy(kernelKit.tar.toPath(), tar.toPath());
        e.kernelKitUrl = tar.getPath();
        e.kernelJob = goodJob();
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertEquals("stopped", ex.getMessage());
        assertEquals(0, runs.get());
    }

    // -- the download ---------------------------------------------------------------------------------------------

    private final java.util.Map<String, byte[]> routes = new java.util.HashMap<>();

    private void serveNothing() throws IOException {
        server = new ServerSocket(0);
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket c = server.accept()) {
                    byte[] b = new byte[2048];
                    int n = c.getInputStream().read(b);
                    String path = new String(b, 0, Math.max(0, n), StandardCharsets.ISO_8859_1).split(" ", 3)[1];
                    asked.add(path);
                    byte[] body = routes.get(path);
                    if (body == null) {
                        c.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    } else {
                        c.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.ISO_8859_1));
                        c.getOutputStream().write(body);
                    }
                } catch (IOException ex) {
                    return;
                }
            }
        }, "kernel-step-test-server");
        t.setDaemon(true);
        t.start();
    }

    @Test
    public void withoutTheKitInImportItIsDownloadedAndA404SaysTheKernelFilesAreNotPublishedYet() throws Exception {
        serveNothing();
        plan = planFor("http://127.0.0.1:" + server.getLocalPort() + "/release/" + KIT_NAME);
        Env e = env();
        assertNull(PhoneSetupHosted.localKernelKit(root, plan));
        e.kernelJob = goodJob();
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertEquals(java.util.Collections.singletonList("/release/" + KIT_NAME), asked);
        assertTrue(ex.getMessage(), ex.getMessage().startsWith(HostedKit.KERNEL_NOT_PUBLISHED));
        assertTrue(ex.getMessage(), ex.getMessage().contains("404"));
        // it says what to do meanwhile, and it is its own answer: no record
        assertTrue(ex.getMessage(), ex.getMessage().contains("choose a kernel.kc that was built on a PC"));
        assertTrue(OwnAnswer.is(ex.getMessage()));
        assertTrue(HostedSetupText.kernelAsk(ex.getMessage()));
        assertEquals(0, runs.get());
        assertNothingOfTheJobIsLeft(false);
        assertFalse(new File(image, "kernel.kc").exists());
    }

    // -- what a kill leaves, and what is cleaned ----------------------------------------------------------------------

    @Test
    public void aStopWhileTheMadeKernelIsTakenInKeepsItAndTheNextRunNeedsNeitherTheKitNorTheJob() throws Exception {
        Env first = envWithKitInImport();
        first.kernelJob = goodJob();
        // the stop comes as the taking in starts
        Env e = new Env(root, plan, rec, () -> rec.steps.toString().contains("Taking in the kernel"), new IpswFetch[1], null, null, step -> { },
                "unused");
        e.kernelKitUrl = first.kernelKitUrl;
        e.kernelJob = first.kernelJob;
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertEquals("stopped", ex.getMessage());
        assertEquals(1, runs.get());
        // nothing half-taken is in the image folder, and the checked result waits where the next run looks
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(new File(image, "kernel.kc.part").exists());
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(HostedKernelJob.made(root), "kernel.kc").toPath()));
        assertArrayEquals(made.hashesBytes, Files.readAllBytes(new File(HostedKernelJob.made(root), "kernel.kc.hashes").toPath()));
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        // the next run: no tar, no kit folder, a job that must not run
        assertTrue(new File(imports, KIT_NAME).delete());
        HostedSetupCore.deleteTree(HostedKit.kernelDir(root));
        Env next = env();
        next.kernelJob = (env, kitDir, to) -> {
            throw new IOException("the job must not run again");
        };
        HostedSetupCore.kernel(next);
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        assertEquals(1, runs.get());
        assertNothingOfTheJobIsLeft(false);
        assertTrue(rec.logs.toString(), rec.logs.toString().contains("made by an earlier run is the pinned one"));
    }

    @Test
    public void whatAnEarlierRunLeftInTheMadeFolderIsCheckedAgainstThePinsAndMadeAgainWhenItIsNotThem() throws Exception {
        File left = HostedKernelJob.made(root);
        left.mkdirs();
        byte[] wrong = made.kernelBytes.clone();
        wrong[777] ^= 1;
        Files.write(new File(left, "kernel.kc").toPath(), wrong);
        Files.write(new File(left, "kernel.kc.hashes").toPath(), made.hashesBytes);
        Env e = envWithKitInImport();
        e.kernelJob = goodJob();
        HostedSetupCore.kernel(e);
        assertEquals(1, runs.get());
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(image, "kernel.kc").toPath()));
        assertTrue(rec.logs.toString(), rec.logs.toString().contains("is not the pinned kernel"));
        assertNothingOfTheJobIsLeft(false);
    }

    private void leaveTheJobsThings() throws IOException {
        for (File d : new File[] {HostedKit.kernelDir(root), HostedKernelJob.made(root)}) {
            d.mkdirs();
            Files.write(new File(d, "x").toPath(), new byte[10]);
        }
        Files.write(HostedKit.kernelTar(root).toPath(), new byte[10]);
    }

    @Test
    public void aKernelFromImportLeavesNothingOfAnEarlierKernelJobBehind() throws Exception {
        HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        File tar = new File(imports, KIT_NAME);
        Files.write(tar.toPath(), new byte[5]);
        HostedKit.kernelTar(root).getParentFile().mkdirs();
        leaveTheJobsThings();
        HostedSetupCore.kernel(env());
        assertNothingOfTheJobIsLeft(false);
        assertFalse(HostedKit.kernelTar(root).exists());
        // the user's own file in import/ is theirs
        assertTrue(tar.isFile());
    }

    @Test
    public void aKernelAlreadyGoodInTheImageFolderLeavesNothingOfAnEarlierKernelJobBehindEither() throws Exception {
        HostedK2Fixture.kernel(new File(imports, "kernel.kc"), KERNEL_BYTES, "24A446");
        HostedSetupCore.kernel(env());
        leaveTheJobsThings();
        HostedSetupCore.kernel(env());
        assertNothingOfTheJobIsLeft(false);
        assertFalse(HostedKit.kernelTar(root).exists());
    }

    // -- 3. nothing brought and nothing to make it with ----------------------------------------------------------------

    @Test
    public void withoutAJobTheStepStopsWithWhatWouldBringAKernel() {
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(ex.getMessage(), ex.getMessage().startsWith(HostedKernelImport.NEEDED));
        // the kernel kit's file by its release name, how to give it, and the other way
        assertTrue(ex.getMessage(), ex.getMessage().contains(KIT_NAME));
        assertTrue(ex.getMessage(), ex.getMessage().contains(imports.getPath()));
        assertTrue(ex.getMessage(), ex.getMessage().contains("built on a PC"));
        assertTrue(OwnAnswer.is(ex.getMessage()));
        assertFalse(new File(image, "kernel.kc").exists());
        assertFalse(HostedKit.kernelDir(root).exists());
    }

    @Test
    public void aPlanWithoutTheKernelKitSaysWhatItAlwaysDid() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, helper, "https://example.invalid/hosted27-kit-24A446.tar");
        t.remove("kernelKit");
        plan = HostedK2Fixture.plan(t);
        Env e = env();
        e.kernelJob = goodJob();
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(e));
        assertEquals(HostedKernelImport.neededText(imports), ex.getMessage());
        assertEquals(0, runs.get());
    }

    @Test
    public void whatIsInTheImageFolderThatCannotBeUsedIsSaidToo() throws Exception {
        Files.write(new File(image, "kernel.kc").toPath(), new byte[100]);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.kernel(env()));
        assertTrue(ex.getMessage(), ex.getMessage().contains("The kernel.kc that is in the image folder cannot be used"));
    }

    // -- the room and the network --------------------------------------------------------------------------------------

    @Test
    public void theNetworkIsNeededOnlyWhenNothingToMakeAKernelWithIsOnThePhone() throws Exception {
        assertTrue(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        // a kernel in the image folder, or brought in import/, or the kit's tar there, or its folder: no download
        File k = new File(image, "kernel.kc");
        Files.write(k.toPath(), new byte[1]);
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertTrue(k.delete());
        imports.mkdirs();
        File brought = new File(imports, "kernel.kc");
        Files.write(brought.toPath(), new byte[1]);
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertTrue(brought.delete());
        File tar = new File(imports, KIT_NAME);
        Files.write(tar.toPath(), new byte[1]);
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertEquals(tar.getPath(), PhoneSetupHosted.localKernelKit(root, plan));
        assertTrue(tar.delete());
        assertTrue(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertTrue(HostedKit.kernelDir(root).mkdirs());
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        // a checked result waiting to be taken in needs nothing either
        assertTrue(HostedKit.kernelDir(root).delete());
        assertTrue(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertTrue(HostedKernelJob.made(root).mkdirs());
        Files.write(new File(HostedKernelJob.made(root), "kernel.kc").toPath(), new byte[1]);
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, plan));
        assertTrue(new File(HostedKernelJob.made(root), "kernel.kc").delete());
        assertTrue(HostedKernelJob.made(root).delete());
        // another name in import/ is no kernel kit
        Files.write(new File(imports, "kit.tar").toPath(), new byte[1]);
        assertNull(PhoneSetupHosted.localKernelKit(root, plan));
        assertTrue(PhoneSetupHosted.kernelDownloadLeft(root, plan));
    }

    @Test
    public void aPlanWithoutTheKernelKitNeedsNoDownloadForTheKernel() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        t.remove("kernelKit");
        HostedSetupPlan none = HostedK2Fixture.plan(t);
        assertFalse(PhoneSetupHosted.kernelDownloadLeft(root, none));
        assertNull(PhoneSetupHosted.localKernelKit(root, none));
    }

    @Test
    public void theFilesTheStepLeavesAreAllUnderSetupWhereCancelAndRemoveTakeThem() {
        // PhoneSetupHosted.own() lists the work folder; the kernel step's folders are in it
        for (File f : new File[] {HostedKit.kernelDir(root), HostedKit.kernelTar(root), HostedKernelJob.jobDir(root), HostedKernelJob.made(root)}) {
            assertTrue(f.getPath(), f.getPath().startsWith(new File(root, "setup").getPath() + File.separator));
        }
        assertEquals(new TreeSet<>(java.util.Arrays.asList("kernelkit", "kernelkit.tar", "kerneljob", "kernelmade")),
                new TreeSet<>(java.util.Arrays.asList(HostedKit.kernelDir(root).getName(), HostedKit.kernelTar(root).getName(),
                        HostedKernelJob.jobDir(root).getName(), HostedKernelJob.made(root).getName())));
    }
}

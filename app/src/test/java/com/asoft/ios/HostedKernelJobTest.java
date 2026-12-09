package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedK2Fixture.Kit;
import com.asoft.ios.HostedK2Fixture.KernelMade;

/**
 * The kernel job's pure parts (HostedKernelJob): the placeholders of the job script, the files of its in.tar, the check of what
 * the VM hands back against its sums and the plan's pins, and the placement. The VM run itself needs the phone (the same job ran in the app's own
 * helper VM on a PC, KNOWN-ISSUES 2026-11-23). The real script and prelude are read from setup/, so that a change of the script
 * that this class does not follow shows here.
 */
public class HostedKernelJobTest {
    private static final File PRELUDE = new File("../setup/phone/prelude.sh");
    private static final File SCRIPT = new File("../setup/phone/jobs/hosted27-kernel.sh");
    private static final int KERNEL_BYTES = 9 << 20;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Kit helper, kernelKit;
    private KernelMade made;
    private HostedSetupPlan plan;
    private File kitDir, im4p;

    @Before
    public void make() throws Exception {
        helper = new Kit(tmp.newFolder("helperwork"));
        kernelKit = new Kit(tmp.newFolder("kernelwork"), HostedK2Fixture.KERNEL_KIT_PATHS, new String[0]);
        made = new KernelMade(tmp.newFolder("made"), KERNEL_BYTES);
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, helper, "https://example.invalid/hosted27-kit-24A446.tar");
        HostedK2Fixture.useKernelKit(t, kernelKit, "https://example.invalid/hosted27-kernel-kit-24A446.tar", made);
        plan = HostedK2Fixture.plan(t);
        kitDir = kernelKit.unpacked(tmp.newFolder("kernelkit"));
        im4p = new File(tmp.getRoot(), "kernelcache.release.v54");
        Files.write(im4p.toPath(), "an IM4P of the tests".getBytes(StandardCharsets.US_ASCII));
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    // -- the placeholders ---------------------------------------------------------------------------------------

    @Test
    public void theVarsAreTheBuildAndTheDecodedKernelcachesPin() throws Exception {
        Map<String, String> v = HostedKernelJob.vars(HostedSetupPlan.load(HostedK2Fixture.PINS));
        assertEquals("24A446", v.get("BUILD"));
        assertEquals("349c4692a6a85df0d396681f28d2d48dc04b95c6d60df0f94d84501e3d0c57e3", v.get("KERNELCACHE_SHA256"));
        assertEquals(Arrays.asList("BUILD", "KERNELCACHE_SHA256"), new ArrayList<>(v.keySet()));
    }

    @Test
    public void theRealScriptHasExactlyThePlaceholdersTheVarsFill() throws Exception {
        String script = text(SCRIPT);
        Map<String, String> v = HostedKernelJob.vars(HostedSetupPlan.load(HostedK2Fixture.PINS));
        for (String k : v.keySet()) {
            assertTrue(k + " is not a placeholder of the script any more", script.contains("{" + k + "}"));
        }
        String filled = HostedSeedJob.fill(script, v);
        Matcher left = Pattern.compile("\\{[A-Z][A-Z_0-9]+\\}").matcher(filled);
        boolean found = left.find();
        assertFalse("the script has a placeholder that the runner does not fill: " + (found ? left.group() : ""), found);
        assertTrue(filled, filled.contains("\nBUILD=24A446\n"));
        assertTrue(filled.contains("\nKC_SHA=349c4692a6a85df0d396681f28d2d48dc04b95c6d60df0f94d84501e3d0c57e3\n"));
    }

    @Test
    public void theRealScriptWorksInTheFoldersAndWithTheFilesTheRunnerGives() throws Exception {
        String script = text(SCRIPT);
        // the scratch folder it answers in, the files it writes there (the runner lists them), the kit's checksum file and its input
        assertTrue(script.contains("KW=$A/" + HostedKernelJob.KWORK + "\n"));
        for (String out : HostedKernelJob.OUT) {
            String name = out.substring(out.indexOf('/') + 1);
            assertTrue(name + " is not named in the script", script.contains(name));
        }
        assertTrue(script.contains("K=$A/kit"));
        assertTrue(script.contains("$A/kit.sums"));
        assertTrue(script.contains("$A/" + HostedKernelJob.INPUT));
        // it does not read a disk of its own (the runner gives it none) and never asks for the network or a PC
        assertFalse(script.contains("$A/os.img"));
        // the exit codes the runner decides a retry by
        assertTrue(script.contains("die 3 "));
        assertTrue(script.contains("die 2 "));
        String prelude = text(PRELUDE);
        assertTrue(prelude.contains("A=$ASOFT26"));
        assertTrue(prelude.contains(".job/scratch"));
        assertTrue(prelude.contains("progress()"));
    }

    // -- the in.tar -----------------------------------------------------------------------------------------------

    @Test
    public void theInTarHoldsTheJobsFilesTheKitAndTheKernelcacheAndNothingOfIos26() throws Exception {
        String prelude = text(PRELUDE), script = text(SCRIPT);
        Map<String, Object> files = HostedKernelJob.inFiles(prelude, script, plan, kitDir, im4p);
        List<String> names = new ArrayList<>(files.keySet());
        assertEquals(Arrays.asList(".job/run", ".job/disks", ".job/out", ".job/scratch", "run.sh", "kit.sums"), names.subList(0, 6));
        assertEquals("run.sh\n", files.get(".job/run"));
        assertEquals("", files.get(".job/disks"));
        assertEquals("kwork/kernel.kc\nkwork/kernel.kc.hashes\nkwork/kernel.kc.binds.summary\nkwork/sums.txt\n", files.get(".job/out"));
        assertEquals("kwork\n", files.get(".job/scratch"));
        String run = (String) files.get("run.sh");
        assertTrue(run.startsWith("export ASOFT_S=scripts\n" + prelude + "\n"));
        assertTrue(run.endsWith(HostedSeedJob.fill(script, HostedKernelJob.vars(plan))));
        assertEquals(HostedSeedJob.kitSums(plan.kernelKit.kit), files.get("kit.sums"));
        // the kernel kit's files under kit/, then the kernelcache; the helper kit's files are not in it
        TreeSet<String> kitNames = new TreeSet<>();
        for (String n : names.subList(6, names.size() - 1)) {
            assertTrue(n, n.startsWith("kit/"));
            kitNames.add(n.substring(4));
            assertEquals(new File(kitDir, n.substring(4)), files.get(n));
        }
        assertEquals(new TreeSet<>(kernelKit.files.keySet()), kitNames);
        assertEquals("inputs/kernelcache.im4p", names.get(names.size() - 1));
        assertEquals(im4p, files.get("inputs/kernelcache.im4p"));
        for (String n : names) {
            assertTrue(n, n.getBytes(StandardCharsets.UTF_8).length <= 100);
            assertFalse(n, n.startsWith("steps/") || n.startsWith("scripts/") || n.startsWith("phone/"));
        }
    }

    @Test
    public void theInTarIsAUstarTheHelperReadsBackEmptyDisksFileIncluded() throws Exception {
        Map<String, Object> files = HostedKernelJob.inFiles(text(PRELUDE), text(SCRIPT), plan, kitDir, im4p);
        File tar = new File(tmp.getRoot(), "in.tar"), out = tmp.newFolder("unpacked");
        long n = TarIo.write(tar, files);
        assertEquals(tar.length(), n);
        List<String> read = TarIo.read(tar, tar.length(), out);
        assertEquals(new TreeSet<>(files.keySet()), new TreeSet<>(read));
        assertEquals(files.get("run.sh"), text(new File(out, "run.sh")));
        assertEquals(0, new File(out, ".job/disks").length());
        assertArrayEquals(Files.readAllBytes(im4p.toPath()), Files.readAllBytes(new File(out, "inputs/kernelcache.im4p").toPath()));
        for (Map.Entry<String, byte[]> e : kernelKit.files.entrySet()) {
            assertArrayEquals(e.getKey(), e.getValue(), Files.readAllBytes(new File(out, "kit/" + e.getKey()).toPath()));
        }
    }

    @Test
    public void theLongestRealKitNameStillFitsAUstarNameWithItsFolder() throws Exception {
        HostedSetupPlan real = HostedSetupPlan.load(HostedK2Fixture.PINS);
        for (HostedSetupPlan.KitFile f : real.kernelKit.kit.files) {
            assertTrue(f.path, ("kit/" + f.path).getBytes(StandardCharsets.UTF_8).length <= 100);
        }
    }

    @Test
    public void aJobWhoseInputIsWrongOrWhichIsNotSetUpRightIsNotRetried() {
        assertFalse(HostedKernelJob.retryable(HostedKernelJob.EXIT_NOT_SET_UP));
        assertFalse(HostedKernelJob.retryable(HostedKernelJob.EXIT_INPUT));
        assertTrue(HostedKernelJob.retryable(4));
        assertTrue(HostedKernelJob.retryable(137));
    }

    @Test
    public void theFailureIsTheScriptsOwnLineWhenItPrintedOne() {
        assertEquals("the helper VM's kernel job failed (emit: prelink emit failed (exit 4))",
                HostedKernelJob.failureText(4, "hosted27-fail emit: prelink emit failed (exit 4)", "killed"));
        assertEquals("iOS 27's files are not what this build expects (kernelcache: the decoded kernelcache is 00, the pins say 11)",
                HostedKernelJob.failureText(3, "hosted27-fail kernelcache: the decoded kernelcache is 00, the pins say 11", "x"));
        assertEquals("the helper VM's kernel job failed: killed by Android", HostedKernelJob.failureText(137, null, "killed by Android"));
        assertEquals("the helper VM's kernel job failed: killed by Android", HostedKernelJob.failureText(137, "", "killed by Android"));
    }

    // -- sums.txt ---------------------------------------------------------------------------------------------

    @Test
    public void theProgressWindowsFollowEachOtherAndNeverGoBack() {
        // the kit 0-25 (HostedKit.kernel), the job, its unpack, the checks, the pins, the taking in, the end
        int last = 25;
        for (int p = 0; p <= 100; p += 5) {
            int v = HostedKernelJob.pctJob(p);
            assertTrue(p + " -> " + v, v >= last);
            last = v;
        }
        assertEquals(25, HostedKernelJob.pctJob(0));
        assertEquals(85, HostedKernelJob.pctJob(100));
        assertTrue(HostedKernelJob.PCT_UNPACK > HostedKernelJob.pctJob(100));
        assertTrue(HostedKernelJob.pctVerify(0) > HostedKernelJob.PCT_UNPACK);
        assertTrue(HostedKernelJob.pctCheck(0) > HostedKernelJob.pctVerify(100));
        assertTrue(HostedKernelJob.pctTake(0, 1000) > HostedKernelJob.pctCheck(100));
        assertEquals(94, HostedKernelJob.pctCheck(100));
        assertEquals(95, HostedKernelJob.pctTake(0, 1000));
        // however far the copy and the list count, the line stays under 100 (the step says that itself)
        assertEquals(99, HostedKernelJob.pctTake(2000, 1000));
        // (no division by zero for an empty size)
        assertEquals(99, HostedKernelJob.pctTake(5, 0));
        int prev = 0;
        for (int p = 0; p <= 100; p += 10) {
            int v = HostedKernelJob.pctVerify(p);
            assertTrue(v >= prev);
            prev = v;
        }
    }

    @Test
    public void aKitFileTheVmFoundDamagedIsNotBlamedOnApplesFiles() {
        String text = HostedKernelJob.failureText(3, "hosted27-fail inputs: a kit file is not what kit.sums says", "x");
        assertTrue(text, text.startsWith("a helper file was damaged on its way into the helper VM; tap Resume to try again ("));
        assertFalse(text, text.contains("not what this build expects"));
        assertEquals(text.replace("kernel job", "seed job"), text);
        // the seed job says the same thing for the same line
        assertEquals(text, HostedSeedJob.failureText(3, "hosted27-fail inputs: a kit file is not what kit.sums says", "x"));
        // the other exit-3 lines (the kernelcache's pin) keep their words
        assertTrue(HostedKernelJob.failureText(3, "hosted27-fail kernelcache: the decoded kernelcache is 00", "x").startsWith("iOS 27's files are not what"));
    }

    @Test
    public void theRealScriptNeedsItsKitChecksumFileAndRefusesAnAuditWithoutCounts() throws Exception {
        String script = text(SCRIPT);
        // no kit.sums is a stop (exit 2), not a warning that lets the tool run unchecked
        assertTrue(script.contains("[ -f \"$A/kit.sums\" ] || die 2 "));
        assertFalse(script, script.contains("hosted27-warn"));
        assertFalse(script, script.contains("kit.sums (optional)"));
        // the audit's counts or a stop with exit 6, never the whole report as a summary
        assertTrue(script.contains("the audit report has no counts"));
        assertTrue(script.contains("printf '%s' \"$counts\" > \"$KW/kernel.kc.binds.summary\""));
        assertFalse(script, script.contains("|| true\nstage=sums"));
    }

    @Test
    public void theRealJobsSumsFileIsReadAndItsHashesAreThePlansPins() throws Exception {
        // sums.txt as the helper VM wrote it for kit 5a1b537e's kernel (asoft 0091; D:\asoft-android\tmp-x18\out\sums.txt, 2026-12-09,
        // run in the app's own helper VM on a PC)
        String real = "ce25df67668dc0f51ec3142ab428df209279f7b892f7b4f13620693a2eacf3b6  kernel.kc\n"
                + "5212ed389ba8c8930e0dc24a29d739ecc08967e9d61c94896dcb1c1051e98f47  kernel.kc.hashes\n"
                + "029a631cc26728da09f43d745219970c40808acbd441d4eea846f8fb609f6a4f  kernel.kc.binds.summary\n";
        Map<String, String> sums = HostedKernelJob.parseSums(real);
        HostedSetupPlan.KernelKit pins = HostedSetupPlan.load(HostedK2Fixture.PINS).kernelKit;
        assertEquals(pins.kernel.sha256, sums.get("kernel.kc"));
        assertEquals(pins.hashes.sha256, sums.get("kernel.kc.hashes"));
        assertEquals(pins.summary.sha256, sums.get("kernel.kc.binds.summary"));
        // the audit line is 47 bytes of this, and the plan pins its hash
        byte[] summary = "\"unpaired\":9,\"paired\":2711,\"stub\":93,\"absent\":1".getBytes(StandardCharsets.US_ASCII);
        assertEquals(pins.summary.size, summary.length);
        assertEquals(pins.summary.sha256, HostedK2Fixture.sha256(summary));
    }

    @Test
    public void aMalformedSumsLineOrAPathNamedTwiceIsRefused() throws IOException {
        String h = "9c2131bbe2ed8c8f560b4adb30639b39766914415881b3e204a86fd8ed9619db";
        assertThrows(IOException.class, () -> HostedKernelJob.parseSums(h + " kernel.kc\n"));
        assertThrows(IOException.class, () -> HostedKernelJob.parseSums(h.substring(1) + "  kernel.kc\n"));
        assertThrows(IOException.class, () -> HostedKernelJob.parseSums(h.toUpperCase() + "  kernel.kc\n"));
        assertThrows(IOException.class, () -> HostedKernelJob.parseSums(h + "  ../kernel.kc\n"));
        assertThrows(IOException.class, () -> HostedKernelJob.parseSums(h + "  kernel.kc\n" + h + "  kernel.kc\n"));
        assertEquals(1, HostedKernelJob.parseSums(h + " *kernel.kc\n\n").size());
    }

    // -- the answer -------------------------------------------------------------------------------------------

    /** The out tar's unpacked folder for the synthetic kernel: kwork/ with the three files and their sums. */
    private File answer() throws Exception {
        File dir = tmp.newFolder("answer" + System.nanoTime());
        File kw = new File(dir, "kwork");
        kw.mkdirs();
        Files.write(new File(kw, "kernel.kc").toPath(), made.kernelBytes);
        Files.write(new File(kw, "kernel.kc.hashes").toPath(), made.hashesBytes);
        Files.write(new File(kw, "kernel.kc.binds.summary").toPath(), made.summaryBytes);
        sums(kw);
        return dir;
    }

    private static void sums(File kw) throws IOException {
        StringBuilder b = new StringBuilder();
        for (String n : new String[] {"kernel.kc", "kernel.kc.hashes", "kernel.kc.binds.summary"}) {
            b.append(HostedK2Fixture.sha256(Files.readAllBytes(new File(kw, n).toPath()))).append("  ").append(n).append('\n');
        }
        Files.write(new File(kw, "sums.txt").toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void refuses(File dir, String message) {
        IOException e = assertThrows(IOException.class, () -> HostedKernelJob.verifyOut(dir, plan, p -> { }, () -> false));
        assertTrue(e.getMessage(), e.getMessage().contains(message));
    }

    @Test
    public void anAnswerThatMatchesItsSumsAndThePinsIsAccepted() throws Exception {
        File dir = answer();
        List<Integer> seen = new ArrayList<>();
        HostedKernelJob.verifyOut(dir, plan, seen::add, () -> false);
        assertFalse(seen.isEmpty());
        assertEquals(100, (int) seen.get(seen.size() - 1));
    }

    @Test
    public void aMissingFolderOrFileIsNamed() throws Exception {
        refuses(tmp.newFolder("empty"), "it handed back no kwork folder");
        for (String n : new String[] {"kernel.kc", "kernel.kc.hashes", "kernel.kc.binds.summary", "sums.txt"}) {
            File dir = answer();
            assertTrue(new File(dir, "kwork/" + n).delete());
            refuses(dir, n + " is missing");
        }
    }

    @Test
    public void sumsThatNameOtherFilesThanTheThreeAreRefused() throws Exception {
        File dir = answer();
        File sums = new File(dir, "kwork/sums.txt");
        String body = text(sums);
        Files.write(sums.toPath(), (body + body.substring(0, 64) + "  extra\n").getBytes(StandardCharsets.UTF_8));
        refuses(dir, "sums.txt names");
        File dir2 = answer();
        Files.write(new File(dir2, "kwork/sums.txt").toPath(), body.lines().limit(2).reduce("", (a, b) -> a + b + "\n").getBytes(StandardCharsets.UTF_8));
        refuses(dir2, "sums.txt names");
    }

    @Test
    public void aFileDamagedOnTheWayOutIsFoundBySums() throws Exception {
        File dir = answer();
        File k = new File(dir, "kwork/kernel.kc");
        byte[] b = Files.readAllBytes(k.toPath());
        b[5000] ^= 1;
        Files.write(k.toPath(), b);
        refuses(dir, "kernel.kc has SHA-256");
        refuses(dir, "damaged on the way out of the helper VM");
    }

    @Test
    public void aKernelThatIsNotTheOneThisBuildWasMadeForIsRefusedEvenWithHonestSums() throws Exception {
        File dir = answer();
        File k = new File(dir, "kwork/kernel.kc");
        byte[] b = Files.readAllBytes(k.toPath());
        b[5000] ^= 1;
        Files.write(k.toPath(), b);
        sums(new File(dir, "kwork"));
        refuses(dir, "the kernel made on this phone is not the one this build expects");
        refuses(dir, "kernel.kc has SHA-256");
        // and a list that is another list, or a longer kernel
        File dir2 = answer();
        File l = new File(dir2, "kwork/kernel.kc.hashes");
        byte[] lb = Files.readAllBytes(l.toPath());
        lb[40] ^= 1;
        Files.write(l.toPath(), lb);
        sums(new File(dir2, "kwork"));
        refuses(dir2, "kernel.kc.hashes has SHA-256");
        File dir3 = answer();
        Files.write(new File(dir3, "kwork/kernel.kc").toPath(), new byte[made.kernelBytes.length + 512]);
        sums(new File(dir3, "kwork"));
        refuses(dir3, "is " + (made.kernelBytes.length + 512) + " bytes, this build expects " + made.kernelBytes.length);
    }

    @Test
    public void anAuditThatIsNotTheOnePinnedIsRefused() throws Exception {
        File dir = answer();
        Files.write(new File(dir, "kwork/kernel.kc.binds.summary").toPath(), "\"unpaired\":9,\"paired\":2000".getBytes(StandardCharsets.US_ASCII));
        sums(new File(dir, "kwork"));
        refuses(dir, "the kernel job's audit is not the one this build expects");
    }

    @Test
    public void aStopWhileHashingTheKernelStopsTheCheck() throws Exception {
        File dir = answer();
        AtomicBoolean stop = new AtomicBoolean();
        IOException e = assertThrows(IOException.class, () -> HostedKernelJob.verifyOut(dir, plan, p -> stop.set(true), stop::get));
        assertEquals("stopped", e.getMessage());
    }

    @Test
    public void thePinsCheckWorksOnTheFilesAloneToo() throws Exception {
        HostedKernelJob.checkPins(plan, made.kernel, made.hashes, p -> { }, () -> false);
        File bad = new File(tmp.getRoot(), "other.kc");
        byte[] b = made.kernelBytes.clone();
        b[7] ^= 1;
        Files.write(bad.toPath(), b);
        IOException e = assertThrows(IOException.class, () -> HostedKernelJob.checkPins(plan, bad, made.hashes, p -> { }, () -> false));
        assertTrue(e.getMessage(), e.getMessage().startsWith("the kernel made on this phone is not the one this build expects: kernel.kc"));
        e = assertThrows(IOException.class, () -> HostedKernelJob.checkPins(plan, made.kernel, new File(tmp.getRoot(), "none"), p -> { }, () -> false));
        assertTrue(e.getMessage(), e.getMessage().contains("kernel.kc.hashes is missing"));
    }

    // -- the kernelcache ----------------------------------------------------------------------------------------

    @Test
    public void theKernelcacheIsTheFetchedMemberAtItsSizeAndNothingElse() throws Exception {
        HostedSetupPlan real = HostedSetupPlan.load(HostedK2Fixture.PINS);
        File root = tmp.newFolder("root");
        assertNull(HostedKernelJob.kernelcache(root, real));
        File f = new File(HostedSetupCore.inputs(root), "kernelcache.release.v54");
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), new byte[100]);
        assertNull("a file of another size is not the member", HostedKernelJob.kernelcache(root, real));
        long size = real.memberByRole("kernelcache").bytes;
        assertEquals(23390449L, size);
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) {
            r.setLength(size);
        }
        assertEquals(f, HostedKernelJob.kernelcache(root, real));
    }

    // -- the placement ----------------------------------------------------------------------------------------

    @Test
    public void aCheckedAnswerIsPlacedForTheStepToTakeIn() throws Exception {
        File dir = answer();
        File to = new File(tmp.getRoot(), "setup/kernelmade");
        HostedKernelJob.place(dir, to);
        assertArrayEquals(made.kernelBytes, Files.readAllBytes(new File(to, "kernel.kc").toPath()));
        assertArrayEquals(made.hashesBytes, Files.readAllBytes(new File(to, "kernel.kc.hashes").toPath()));
        assertEquals(new TreeSet<>(Arrays.asList("kernel.kc", "kernel.kc.hashes")), new TreeSet<>(Arrays.asList(to.list())));
        assertFalse(new File(dir, "kwork/kernel.kc").exists());
    }

    @Test
    public void theJobsFoldersAreUnderSetupWhereCancelAndRemoveTakeThem() {
        File root = new File("/data/hosted27");
        assertEquals(new File(root, "setup/kerneljob"), HostedKernelJob.jobDir(root));
        assertEquals(new File(root, "setup/kernelmade"), HostedKernelJob.made(root));
        assertEquals(new File(root, "setup/kernelkit"), HostedKit.kernelDir(root));
        assertEquals(new File(root, "setup/kernelkit.tar"), HostedKit.kernelTar(root));
    }
}

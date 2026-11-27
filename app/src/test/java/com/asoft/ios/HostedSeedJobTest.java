package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedK2Fixture.Kit;

/**
 * The seed job's pure parts (HostedSeedJob): the placeholders of the job script, the files of its in.tar, the check of what
 * the VM hands back and its placement in the image folder. The VM run itself needs the phone. The real script and prelude
 * are read from setup/, so that a change of the script that this class does not follow shows here.
 */
public class HostedSeedJobTest {
    private static final File PRELUDE = new File("../setup/phone/prelude.sh");
    private static final File SCRIPT = new File("../setup/phone/jobs/hosted27-seed.sh");

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Kit kit;
    private HostedSetupPlan plan;
    private File kitDir;

    @Before
    public void make() throws Exception {
        kit = new Kit(tmp.newFolder("kitwork"));
        plan = HostedK2Fixture.plan(kit);
        kitDir = kit.unpacked(tmp.newFolder("kit"));
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    // -- the placeholders ---------------------------------------------------------------------------------------

    @Test
    public void theVarsAreThePlansSeedAndManifestConstants() throws Exception {
        HostedSetupPlan real = HostedSetupPlan.load(HostedK2Fixture.PINS);
        Map<String, String> v = HostedSeedJob.vars(real);
        assertEquals("24A446", v.get("BUILD"));
        assertEquals("1790621655", v.get("EPOCH"));
        assertEquals("3", v.get("SCALE"));
        assertEquals("--no-awake", v.get("ROOTTWEAK_ARGS"));
        assertEquals("20798", v.get("ENTRIES"));
        assertEquals("c2d281a69b14915bc153c54b5120e30de7526a9d", v.get("COMMIT"));
        assertEquals(Arrays.asList("BUILD", "EPOCH", "SCALE", "ROOTTWEAK_ARGS", "ENTRIES", "COMMIT"), new ArrayList<>(v.keySet()));
    }

    @Test
    public void theRealScriptHasExactlyTheSixPlaceholdersTheVarsFill() throws Exception {
        String script = text(SCRIPT);
        Map<String, String> v = HostedSeedJob.vars(HostedSetupPlan.load(HostedK2Fixture.PINS));
        // every one is in the script (so this is no vacuous check), and after the fill no {UPPER_CASE} word is left
        for (String k : v.keySet()) {
            assertTrue(k + " is not a placeholder of the script any more", script.contains("{" + k + "}"));
        }
        String filled = HostedSeedJob.fill(script, v);
        Matcher left = Pattern.compile("\\{[A-Z][A-Z_]+\\}").matcher(filled);
        boolean found = left.find();
        assertFalse("the script has a placeholder that the runner does not fill: " + (found ? left.group() : ""), found);
        assertTrue(filled, filled.contains("\nBUILD=24A446\n"));
        assertTrue(filled.contains("\nEPOCH=1790621655\n"));
        assertTrue(filled.contains("\nSCALE=3\n"));
        assertTrue(filled.contains("\nROOTTWEAK_ARGS='--no-awake'\n"));
        assertTrue(filled.contains("\nENTRIES=20798\n"));
        assertTrue(filled.contains("\nCOMMIT='c2d281a69b14915bc153c54b5120e30de7526a9d'\n"));
    }

    @Test
    public void theEmptyArgumentLineIsFilledAsAnEmptyString() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.block(t, "seed").put("roottweakArgs", "");
        String filled = HostedSeedJob.fill(text(SCRIPT), HostedSeedJob.vars(HostedK2Fixture.plan(t)));
        assertTrue(filled.contains("\nROOTTWEAK_ARGS=''\n"));
    }

    /**
     * The device name of a new Data store (the script's step 2b): configd's preferences.plist, written as text between the
     * hook and the pack. The text is read here as the property list iOS will read: the three names and the encoding.
     */
    @Test
    public void theRealScriptGivesTheSeedOurDeviceName() throws Exception {
        String script = text(SCRIPT);
        assertTrue(script.contains("\nDEVICE_NAME='ASoftware iPhone'\n"));
        assertTrue(script.contains("\nHOST_NAME='ASoftware-iPhone'\n"));
        int hook = script.indexOf("\nstage=hook\n"), name = script.indexOf("\nstage=name\n"), pack = script.indexOf("\nstage=seed-pack\n");
        assertTrue("the name is written after the hook and before the pack", hook > 0 && hook < name && name < pack);
        // where it goes, whose it is, and that it refuses a volume that already has the folder
        assertTrue(script.contains("sc=$SW/data/preferences/SystemConfiguration\n"));
        assertTrue(script.contains("' preferences/SystemConfiguration preferences/SystemConfiguration/preferences.plist \\\n\t>> \"$SW/owners.tsv\""));
        assertTrue(script.contains("printf '%s\\t0\\t0\\t755\\n%s\\t0\\t0\\t644\\n'"));
        assertTrue(script.contains("die 3 \"the copy already has preferences/SystemConfiguration"));
        // the text of the file, with the script's two variables filled as the shell fills them
        int from = script.indexOf("<< PLIST", name), body = script.indexOf('\n', from) + 1, end = script.indexOf("\nPLIST\n", body);
        assertTrue(from > name && end > body && end < pack);
        String xml = script.substring(body, end + 1).replace("$DEVICE_NAME", "ASoftware iPhone").replace("$HOST_NAME", "ASoftware-iPhone");
        assertFalse("nothing else for the shell to fill", xml.contains("$") || xml.contains("`") || xml.contains("\\"));
        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE plist "));
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        org.w3c.dom.Document d = f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        Map<String, Object> top = plistDict(firstElement(d.getDocumentElement()));
        Map<String, Object> want = new LinkedHashMap<>(), system = new LinkedHashMap<>(), network = new LinkedHashMap<>(),
                hosts = new LinkedHashMap<>(), names = new LinkedHashMap<>();
        hosts.put("LocalHostName", "ASoftware-iPhone");
        network.put("HostNames", hosts);
        names.put("ComputerName", "ASoftware iPhone");
        names.put("ComputerNameEncoding", 0x08000100L);   // kCFStringEncodingUTF8
        names.put("HostName", "ASoftware-iPhone");
        system.put("Network", network);
        system.put("System", names);
        want.put("System", system);
        assertEquals(want, top);
    }

    private static org.w3c.dom.Element firstElement(org.w3c.dom.Node parent) {
        for (org.w3c.dom.Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element) {
                return (org.w3c.dom.Element) n;
            }
        }
        throw new AssertionError("no element in <" + parent.getNodeName() + ">");
    }

    /** A plist dict of dicts, strings and integers as a map (key order as written). */
    private static Map<String, Object> plistDict(org.w3c.dom.Element dict) {
        assertEquals("dict", dict.getTagName());
        Map<String, Object> out = new LinkedHashMap<>();
        String key = null;
        for (org.w3c.dom.Node n = dict.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof org.w3c.dom.Element)) {
                continue;
            }
            org.w3c.dom.Element e = (org.w3c.dom.Element) n;
            if (key == null) {
                assertEquals("key", e.getTagName());
                key = e.getTextContent();
                continue;
            }
            Object value;
            switch (e.getTagName()) {
                case "dict":
                    value = plistDict(e);
                    break;
                case "string":
                    value = e.getTextContent();
                    break;
                case "integer":
                    value = Long.parseLong(e.getTextContent());
                    break;
                default:
                    throw new AssertionError("a <" + e.getTagName() + "> in the device name's plist");
            }
            assertFalse(key + " is there twice", out.containsKey(key));
            out.put(key, value);
            key = null;
        }
        assertEquals("a key without a value", null, key);
        return out;
    }

    @Test
    public void theRealScriptAnswersWithTheFilesTheRunnerListsAndReadsTheDisksAndKitItGives() throws Exception {
        String script = text(SCRIPT);
        // the folder it works in, the files it writes there, the kit's checksum file and the disk it reads
        assertTrue(script.contains("SW=$A/" + HostedSeedJob.SEEDWORK + "\n"));
        for (String out : HostedSeedJob.OUT) {
            String name = out.substring(out.indexOf('/') + 1);
            assertTrue(name + " is not named in the script", script.contains(name));
        }
        assertTrue(script.contains("$A/kit.sums"));
        assertTrue(script.contains("K=$A/kit"));
        assertTrue(script.contains("$A/os.img"));
        // the exit codes the runner decides a retry by
        assertTrue(script.contains("die 3 "));
        assertTrue(script.contains("die 2 "));
        // the prelude it runs after: /work, the scratch folders of .job/scratch, progress
        String prelude = text(PRELUDE);
        assertTrue(prelude.contains("A=$ASOFT26"));
        assertTrue(prelude.contains(".job/scratch"));
        assertTrue(prelude.contains("progress()"));
    }

    // -- the in.tar -----------------------------------------------------------------------------------------------

    @Test
    public void theInTarHoldsTheJobsFilesAndTheKitAndNothingOfIos26() throws Exception {
        String prelude = text(PRELUDE), script = text(SCRIPT);
        Map<String, Object> files = HostedSeedJob.inFiles(prelude, script, plan, kitDir);
        List<String> names = new ArrayList<>(files.keySet());
        assertEquals(Arrays.asList(".job/run", ".job/disks", ".job/out", ".job/scratch", "run.sh", "kit.sums"), names.subList(0, 6));
        assertEquals("run.sh\n", files.get(".job/run"));
        assertEquals("d0 os.img\n", files.get(".job/disks"));
        assertEquals("seedwork/data.seed\nseedwork/seed.json\nseedwork/hook-info.json\nseedwork/sums.txt\nseedwork/overlay\n", files.get(".job/out"));
        assertEquals("seedwork\n", files.get(".job/scratch"));
        String run = (String) files.get("run.sh");
        assertTrue(run.startsWith("export ASOFT_S=scripts\n" + prelude + "\n"));
        assertTrue(run.endsWith(HostedSeedJob.fill(script, HostedSeedJob.vars(plan))));
        assertEquals(HostedSeedJob.kitSums(plan.kit), files.get("kit.sums"));
        // every kit file under kit/, as a file to copy from the unpacked folder; nothing else
        TreeSet<String> kitNames = new TreeSet<>();
        for (String n : names.subList(6, names.size())) {
            assertTrue(n, n.startsWith("kit/"));
            kitNames.add(n.substring(4));
            assertEquals(new File(kitDir, n.substring(4)), files.get(n));
        }
        assertEquals(new TreeSet<>(kit.files.keySet()), kitNames);
        for (String n : names) {
            assertTrue(n, n.getBytes(StandardCharsets.UTF_8).length <= 100);
            assertFalse(n, n.startsWith("steps/") || n.startsWith("scripts/") || n.startsWith("phone/"));
        }
    }

    @Test
    public void theInTarIsAUstarTheHelperReadsBack() throws Exception {
        Map<String, Object> files = HostedSeedJob.inFiles(text(PRELUDE), text(SCRIPT), plan, kitDir);
        File tar = new File(tmp.getRoot(), "in.tar"), out = tmp.newFolder("unpacked");
        long n = TarIo.write(tar, files);
        assertEquals(tar.length(), n);
        List<String> read = TarIo.read(tar, tar.length(), out);
        assertEquals(new TreeSet<>(files.keySet()), new TreeSet<>(read));
        assertEquals(files.get("run.sh"), text(new File(out, "run.sh")));
        assertEquals(files.get("kit.sums"), text(new File(out, "kit.sums")));
        for (Map.Entry<String, byte[]> e : kit.files.entrySet()) {
            assertArrayEquals(e.getKey(), e.getValue(), Files.readAllBytes(new File(out, "kit/" + e.getKey()).toPath()));
        }
    }

    @Test
    public void kitSumsAreSha256sumLines() {
        String sums = HostedSeedJob.kitSums(plan.kit);
        String[] lines = sums.split("\n");
        assertEquals(kit.files.size(), lines.length);
        assertTrue(lines[0], lines[0].matches("[0-9a-f]{64} {2}\\S.*"));
        assertTrue(sums.endsWith("\n"));
        assertTrue(lines[0], lines[0].endsWith("  " + plan.kit.files.get(0).path));
    }

    // -- retry and words ---------------------------------------------------------------------------------------

    @Test
    public void aJobWhoseInputIsWrongOrWhichIsNotSetUpRightIsNotRetried() {
        assertFalse(HostedSeedJob.retryable(3));
        assertFalse(HostedSeedJob.retryable(2));
        for (int rc : new int[] {1, 4, 5, 6, 127, 137, -1}) {
            assertTrue("" + rc, HostedSeedJob.retryable(rc));
        }
    }

    @Test
    public void theFailureIsTheScriptsOwnLineWhenItPrintedOne() {
        assertEquals("iOS 27's files are not what this build expects (inputs: os.img is '27.0 24A400', the pins say '27.0.1 24A446')",
                HostedSeedJob.failureText(3, "hosted27-fail inputs: os.img is '27.0 24A400', the pins say '27.0.1 24A446'", "its job failed with exit code 3"));
        assertEquals("the helper VM's seed job failed (tree-copy: tree-copy of /private/var failed)",
                HostedSeedJob.failureText(4, "hosted27-fail tree-copy: tree-copy of /private/var failed", "x"));
        assertEquals("the helper VM's seed job failed: its job failed with exit code 4 while Copying",
                HostedSeedJob.failureText(4, null, "its job failed with exit code 4 while Copying"));
        assertEquals("the helper VM's seed job failed: the helper VM was killed", HostedSeedJob.failureText(-1, "", "the helper VM was killed"));
    }

    // -- what the job hands back -----------------------------------------------------------------------------

    private static final String SEED_JSON = "{\"format\": \"tar\", \"root\": \"/private/var\", \"entries\": 20862, \"added\": 64, \"changed\": 1}\n";
    private static final String HOOK_INFO = "{\"tool\": \"userland/roottweak\", \"schema\": 1, \"build\": \"24A446\", \"not_found\": []}\n";

    private void put(File dir, String rel, byte[] b) throws IOException {
        File f = new File(dir, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), b);
    }

    /** An unpacked out tar: seedwork/ with a tar-sized data.seed, the reports, a small overlay and a sums.txt that names them. */
    private File fakeOut(String name) throws Exception {
        File dir = tmp.newFolder(name);
        byte[] seed = new byte[10240 + 512 * 7];
        new Random(5).nextBytes(seed);
        put(dir, "seedwork/data.seed", seed);
        put(dir, "seedwork/seed.json", SEED_JSON.getBytes(StandardCharsets.UTF_8));
        put(dir, "seedwork/hook-info.json", HOOK_INFO.getBytes(StandardCharsets.UTF_8));
        String[] overlay = {"owner-trust.json", "xnuhost.conf", "report.txt", "bin/oneios-seed"};
        StringBuilder sums = new StringBuilder(HostedK2Fixture.sha256(seed) + "  data.seed\n");
        for (String o : overlay) {
            byte[] b = ("overlay file " + o + "\n").getBytes(StandardCharsets.UTF_8);
            put(dir, "seedwork/overlay/userland/" + o, b);
            sums.append(HostedK2Fixture.sha256(b)).append("  overlay/userland/").append(o).append('\n');
        }
        put(dir, "seedwork/sums.txt", sums.toString().getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    private void verify(File dir) throws IOException {
        HostedSeedJob.verifyOut(dir, plan, p -> { }, () -> false);
    }

    private void refused(File dir, String message) {
        IOException e = assertThrows(IOException.class, () -> verify(dir));
        assertTrue(e.getMessage(), e.getMessage().startsWith("the seed job's answer is not what it should be: "));
        assertTrue(e.getMessage(), e.getMessage().contains(message));
    }

    @Test
    public void anAnswerThatMatchesItsSumsIsAccepted() throws Exception {
        File dir = fakeOut("ok");
        List<Integer> seen = new ArrayList<>();
        HostedSeedJob.Answer a = HostedSeedJob.verifyOut(dir, plan, seen::add, () -> false);
        assertEquals(100, (int) seen.get(seen.size() - 1));
        // what it hands on for the comparison with the reference: the seed as hashed, the overlay by path as the set has it
        File seed = new File(dir, "seedwork/data.seed");
        assertEquals(seed.length(), a.seedBytes);
        assertEquals(HostedK2Fixture.sha256(Files.readAllBytes(seed.toPath())), a.seedSha256);
        List<String> paths = new ArrayList<>();
        for (HostedManifest.FileFact f : a.overlay) {
            paths.add(f.path);
            assertEquals(f.path, new File(dir, "seedwork/" + f.path).length(), f.size);
        }
        assertEquals(Arrays.asList("overlay/userland/bin/oneios-seed", "overlay/userland/owner-trust.json", "overlay/userland/report.txt",
                "overlay/userland/xnuhost.conf"), paths);
    }

    // -- the comparison with the PC build's reference ----------------------------------------------------------------

    private static HostedSetupPlan realPlan() throws IOException {
        return HostedSetupPlan.load(HostedK2Fixture.PINS);
    }

    /** The overlay of a pinned result as the job's answer would list it. */
    private static List<HostedManifest.FileFact> facts(HostedSetupPlan.Expect x) {
        List<HostedManifest.FileFact> out = new ArrayList<>();
        for (HostedSetupPlan.KitFile f : x.overlay) {
            out.add(new HostedManifest.FileFact(f.path, f.size, f.sha256));
        }
        return out;
    }

    private static String compare(HostedSetupPlan plan, HostedSetupPlan.Expect with, List<HostedManifest.FileFact> overlay) {
        return HostedSeedJob.compareWithReference(plan, with.seedSha256, with.seedBytes, overlay);
    }

    @Test
    public void theReferenceResultMatchesItself() throws Exception {
        HostedSetupPlan plan = realPlan();
        HostedSetupPlan.Expect no = plan.needSeed().expectFor("--no-awake");
        assertEquals("matches the PC build's reference (--no-awake)", compare(plan, no, facts(no)));
        // the case of a hash does not matter
        List<HostedManifest.FileFact> upper = new ArrayList<>();
        for (HostedManifest.FileFact f : facts(no)) {
            upper.add(new HostedManifest.FileFact(f.path, f.size, f.sha256.toUpperCase(java.util.Locale.ROOT)));
        }
        assertEquals("matches the PC build's reference (--no-awake)",
                HostedSeedJob.compareWithReference(plan, no.seedSha256.toUpperCase(java.util.Locale.ROOT), no.seedBytes, upper));
    }

    @Test
    public void theAwakeOnArgumentsHaveTheirOwnReference() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.block(t, "seed").put("roottweakArgs", "");
        HostedSetupPlan plan = HostedK2Fixture.plan(t);
        HostedSetupPlan.Expect awake = plan.needSeed().expectFor("");
        assertEquals("matches the PC build's reference (awake on)", compare(plan, awake, facts(awake)));
        // the other arguments' result is not this one's
        String line = compare(plan, plan.needSeed().expectFor("--no-awake"), facts(plan.needSeed().expectFor("--no-awake")));
        assertTrue(line, line.startsWith("differs from the PC build's reference (awake on): data.seed has SHA-256 28cf4d4cc8b1d55f..."));
    }

    @Test
    public void whatDiffersIsNamed() throws Exception {
        HostedSetupPlan plan = realPlan();
        HostedSetupPlan.Expect no = plan.needSeed().expectFor("--no-awake"), awake = plan.needSeed().expectFor("");
        // the PC original's result against the phone's arguments: the seed and the three overlay files the awake keys change
        String line = compare(plan, awake, facts(awake));
        assertEquals("differs from the PC build's reference (--no-awake): data.seed has SHA-256 ab750c150ec4edde..., the reference 28cf4d4cc8b1d55f...; "
                + "overlay/userland/report.json is 5399 bytes, the reference 5398; overlay/userland/report.txt is 2916 bytes, the reference 2919; "
                + "overlay/userland/tweaks.manifest.json has SHA-256 bd11ee72ecd1f087..., the reference 00465712fa4d0067...", line);
        // a size apart in the seed and in a file
        List<HostedManifest.FileFact> f = facts(no);
        f.set(0, new HostedManifest.FileFact(f.get(0).path, f.get(0).size + 1, f.get(0).sha256));
        assertEquals("differs from the PC build's reference (--no-awake): data.seed is 1268551681 bytes, the reference 1268551680; "
                + "overlay/userland/bin/oneios-seed is 69777 bytes, the reference 69776",
                HostedSeedJob.compareWithReference(plan, no.seedSha256, no.seedBytes + 1, f));
    }

    @Test
    public void aMissingAndAnExtraOverlayFileAreNamed() throws Exception {
        HostedSetupPlan plan = realPlan();
        HostedSetupPlan.Expect no = plan.needSeed().expectFor("--no-awake");
        List<HostedManifest.FileFact> f = facts(no);
        HostedManifest.FileFact gone = f.remove(2);
        f.add(new HostedManifest.FileFact("overlay/userland/new.json", 3, gone.sha256));
        assertEquals("differs from the PC build's reference (--no-awake): " + gone.path + " is missing; overlay/userland/new.json is not in the reference",
                compare(plan, no, f));
    }

    @Test
    public void aLongListOfDifferencesIsCutAfterSixAndCounted() throws Exception {
        HostedSetupPlan plan = realPlan();
        HostedSetupPlan.Expect no = plan.needSeed().expectFor("--no-awake");
        String line = HostedSeedJob.compareWithReference(plan, "00" + no.seedSha256.substring(2), 5, new ArrayList<>());
        // the seed's size, its hash and 7 missing files: 9 differences, 6 named
        assertTrue(line, line.startsWith("differs from the PC build's reference (--no-awake): data.seed is 5 bytes, the reference 1268551680; data.seed has SHA-256 00"));
        assertTrue(line, line.endsWith("; and 3 more"));
        assertFalse(line, line.contains("\n"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void withoutAReferenceForTheArgumentsItSaysSoAndNothingElse() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.block(t, "seed").remove("expect");
        assertEquals("no reference for these arguments (--no-awake)",
                HostedSeedJob.compareWithReference(HostedK2Fixture.plan(t), "x", 1, new ArrayList<>()));
        // an expect list that has only the other arguments'
        Map<String, Object> u = HostedK2Fixture.tree();
        ((List<Object>) HostedK2Fixture.block(u, "seed").get("expect")).remove(1);
        assertEquals("no reference for these arguments (--no-awake)",
                HostedSeedJob.compareWithReference(HostedK2Fixture.plan(u), "x", 1, new ArrayList<>()));
    }

    @Test
    public void aDamagedSeedOrOverlayFileIsFound() throws Exception {
        File dir = fakeOut("damaged");
        File seed = new File(dir, "seedwork/data.seed");
        byte[] b = Files.readAllBytes(seed.toPath());
        b[7000] ^= 1;
        Files.write(seed.toPath(), b);
        refused(dir, "data.seed has SHA-256");
        File dir2 = fakeOut("damaged2");
        put(dir2, "seedwork/overlay/userland/owner-trust.json", "{}".getBytes(StandardCharsets.UTF_8));
        refused(dir2, "overlay/userland/owner-trust.json has SHA-256");
    }

    @Test
    public void filesTheSumsDoNotNameOrNameWithoutAFileAreFound() throws Exception {
        File dir = fakeOut("extra");
        put(dir, "seedwork/overlay/userland/extra.json", new byte[3]);
        refused(dir, "overlay/userland/extra.json came back but sums.txt does not name it");
        File dir2 = fakeOut("gone");
        assertTrue(new File(dir2, "seedwork/overlay/userland/report.txt").delete());
        refused(dir2, "sums.txt names overlay/userland/report.txt, which did not come back");
        File dir3 = fakeOut("noseed");
        File sums = new File(dir3, "seedwork/sums.txt");
        String t = text(sums);
        Files.write(sums.toPath(), t.substring(t.indexOf('\n') + 1).getBytes(StandardCharsets.UTF_8));
        refused(dir3, "sums.txt does not name data.seed");
    }

    @Test
    public void aMalformedSumsLineIsRefused() throws Exception {
        for (String bad : new String[] {"abc  data.seed", "0000000000000000000000000000000000000000000000000000000000000000  ../x",
                "0000000000000000000000000000000000000000000000000000000000000000  /abs", "not a line"}) {
            File dir = fakeOut("bad" + Math.abs(bad.hashCode()));
            File sums = new File(dir, "seedwork/sums.txt");
            Files.write(sums.toPath(), (text(sums) + bad + "\n").getBytes(StandardCharsets.UTF_8));
            refused(dir, "a line of sums.txt");
        }
        // a path named twice
        File dir = fakeOut("twice");
        File sums = new File(dir, "seedwork/sums.txt");
        String first = text(sums).split("\n")[0];
        Files.write(sums.toPath(), (text(sums) + first + "\n").getBytes(StandardCharsets.UTF_8));
        refused(dir, "names a path twice");
    }

    @Test
    public void whatIsNotASeedReportIsRefused() throws Exception {
        File dir = fakeOut("notar");
        put(dir, "seedwork/seed.json", SEED_JSON.replace("\"tar\"", "\"apfs-raw\"").getBytes(StandardCharsets.UTF_8));
        refused(dir, "seed.json does not say a tar of /private/var");
        File few = fakeOut("few");
        put(few, "seedwork/seed.json", SEED_JSON.replace("20862", "9000").getBytes(StandardCharsets.UTF_8));
        refused(few, "seed.json says 9000 entries");
        File none = fakeOut("noadd");
        put(none, "seedwork/seed.json", SEED_JSON.replace("\"added\": 64", "\"added\": 0").getBytes(StandardCharsets.UTF_8));
        refused(none, "0 added");
        File frac = fakeOut("frac");
        put(frac, "seedwork/seed.json", SEED_JSON.replace("\"changed\": 1", "\"changed\": 1.5").getBytes(StandardCharsets.UTF_8));
        refused(frac, "no whole number \"changed\"");
        File junk = fakeOut("junk");
        put(junk, "seedwork/seed.json", "not json".getBytes(StandardCharsets.UTF_8));
        refused(junk, "seed.json is not a JSON object");
    }

    @Test
    public void theHooksInfoMustBeForThisBuildAndTheOverlayHasWhatXnuhostReads() throws Exception {
        File dir = fakeOut("build");
        put(dir, "seedwork/hook-info.json", HOOK_INFO.replace("24A446", "24A447").getBytes(StandardCharsets.UTF_8));
        refused(dir, "hook-info.json is for build 24A447, not 24A446");
        File noTrust = fakeOut("notrust");
        // (and out of sums.txt too, or it is "came back"/"did not come back" first)
        assertTrue(new File(noTrust, "seedwork/overlay/userland/owner-trust.json").delete());
        File sums = new File(noTrust, "seedwork/sums.txt");
        StringBuilder keep = new StringBuilder();
        for (String l : text(sums).split("\n")) {
            if (!l.contains("owner-trust")) {
                keep.append(l).append('\n');
            }
        }
        Files.write(sums.toPath(), keep.toString().getBytes(StandardCharsets.UTF_8));
        refused(noTrust, "the hook left no overlay/userland/owner-trust.json");
    }

    @Test
    public void aTruncatedOrMissingAnswerIsRefused() throws Exception {
        File none = tmp.newFolder("none");
        refused(none, "it handed back no seedwork folder");
        File noSeed = fakeOut("missing");
        assertTrue(new File(noSeed, "seedwork/data.seed").delete());
        refused(noSeed, "data.seed is missing");
        File shortSeed = fakeOut("short");
        put(shortSeed, "seedwork/data.seed", new byte[512]);
        refused(shortSeed, "data.seed is 512 bytes, not a tar");
        File odd = fakeOut("odd");
        put(odd, "seedwork/data.seed", new byte[10241]);
        refused(odd, "data.seed is 10241 bytes, not a tar");
        File noSums = fakeOut("nosums");
        assertTrue(new File(noSums, "seedwork/sums.txt").delete());
        refused(noSums, "sums.txt is missing");
    }

    @Test
    public void aStopWhileHashingTheSeedStopsTheCheck() throws Exception {
        File dir = fakeOut("stop");
        AtomicInteger calls = new AtomicInteger();
        BooleanSupplier stop = () -> calls.incrementAndGet() > 0;
        IOException e = assertThrows(IOException.class, () -> HostedSeedJob.verifyOut(dir, plan, p -> { }, stop));
        assertEquals("stopped", e.getMessage());
    }

    // -- the placement --------------------------------------------------------------------------------------

    @Test
    public void aCheckedAnswerIsPlacedInTheImageFolderAndTheSeedFolder() throws Exception {
        File dir = fakeOut("place");
        File image = tmp.newFolder("image"), keep = new File(tmp.getRoot(), "setup/seed");
        // what an earlier run left: another seed, a stale overlay file
        put(image, "data.seed", new byte[1024]);
        put(image, "overlay/userland/stale.json", new byte[2]);
        put(image, "os.img", new byte[8]);
        byte[] seed = Files.readAllBytes(new File(dir, "seedwork/data.seed").toPath());
        HostedSeedJob.place(dir, image, keep);
        assertArrayEquals(seed, Files.readAllBytes(new File(image, "data.seed").toPath()));
        assertEquals(new TreeSet<>(Arrays.asList("data.seed", "os.img", "overlay/userland/owner-trust.json", "overlay/userland/xnuhost.conf",
                "overlay/userland/report.txt", "overlay/userland/bin/oneios-seed")), under(image));
        assertEquals(new TreeSet<>(Arrays.asList("hook-info.json", "seed.json")), under(keep));
        assertEquals(SEED_JSON, text(new File(keep, "seed.json")));
        assertEquals(HOOK_INFO, text(new File(keep, "hook-info.json")));
        // the unpacked folder gave them up
        assertEquals(new TreeSet<>(Arrays.asList("sums.txt")), under(new File(dir, "seedwork")));
        assertEquals("os.img is the K1 set's: untouched", 8, new File(image, "os.img").length());
    }

    private static TreeSet<String> under(File dir) {
        TreeSet<String> out = new TreeSet<>();
        walk(dir, dir, out);
        return out;
    }

    private static void walk(File base, File f, TreeSet<String> out) {
        File[] l = f.listFiles();
        if (l == null) {
            return;
        }
        for (File x : l) {
            if (x.isDirectory()) {
                walk(base, x, out);
            } else {
                out.add(base.toPath().relativize(x.toPath()).toString().replace(File.separatorChar, '/'));
            }
        }
    }

    @Test
    public void theManifestStepReadsWhatThePlacementKept() throws Exception {
        // the two files the manifest step reads are the ones place() keeps, by the same names
        File dir = fakeOut("kept");
        File keep = new File(tmp.getRoot(), "k/seed");
        HostedSeedJob.place(dir, tmp.newFolder("im"), keep);
        assertEquals(new File(tmp.getRoot(), "k/setup/seed").getName(), HostedSeedJob.keep(new File(tmp.getRoot(), "k")).getName());
        Map<String, Object> seed = HostedSetupCore.readObject(new File(keep, "seed.json"));
        assertEquals(new ArrayList<>(Arrays.asList("format", "root", "entries", "added", "changed")), new ArrayList<>(seed.keySet()));
        Map<String, Object> hook = HostedSetupCore.readObject(new File(keep, "hook-info.json"));
        assertEquals("24A446", hook.get("build"));
        assertTrue(new LinkedHashMap<>(hook).containsKey("not_found"));
    }
}

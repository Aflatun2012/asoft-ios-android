package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The issue a port request opens: what is in it, that it fits GitHub's link, and what is cut when it does not. */
public class PortRequestTest {
    private static final String ISSUES = "https://github.com/" + CrashReport.REPO + "/issues/new?title=";

    private static String bodyOf(String url) throws Exception {
        String q = url.substring(url.indexOf("&body=") + 6);
        return URLDecoder.decode(q.replace("+", "%2B"), "UTF-8");
    }

    // ---- an S25-sized request fits whole ----

    @Test
    public void anS25SizedRequestFitsWholeAndComesBackFromItsBlock() throws Exception {
        PortFacts facts = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertTrue("signs in at " + d.signInLength, d.fits && d.signInLength <= PortRequest.MAX_SIGN_IN);
        assertEquals("nothing cut", new ArrayList<String>(), d.shortened);
        assertEquals(facts.lines(), d.facts.lines());
        assertTrue(d.url.startsWith(ISSUES));
        String body = bodyOf(d.url);
        assertEquals(d.body, body);
        assertEquals("the block in the issue is the facts, line for line", facts.lines(), ReportPack.decode(PortRequest.BLOCK, body));
        assertEquals(PortRequest.signInLength(d.url), d.signInLength);
        // 'the link as GitHub's sign-in carries it': encoded once more
        assertEquals(java.net.URLEncoder.encode(d.url, "UTF-8").replace("+", "%20").length(), d.signInLength);
    }

    @Test
    public void theTitleNamesThePhoneAndTheKind() {
        PortFacts f = PortFixtures.s25Facts();
        assertEquals("Rooted mode port request: SM-S938B", PortRequest.title(PortRequest.Kind.NEW_PORT, f));
        assertEquals("Rooted mode port update: SM-S938B", PortRequest.title(PortRequest.Kind.UPDATE, f));
        assertEquals("Rooted mode port request: unknown phone", PortRequest.title(PortRequest.Kind.NEW_PORT, new PortFacts()));
        assertTrue(PortRequest.build(f, PortRequest.Kind.UPDATE, "SDK 36").url.contains("title=Rooted%20mode%20port%20update%3A%20SM-S938B"));
    }

    @Test
    public void theSummaryIsShortAndReadable() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        String summary = d.body.substring(0, d.body.indexOf("<details>"));
        assertTrue(summary.length() < 1600);
        for (String part : new String[] {"Rooted mode port request", "| Phone | SM-S938B (pa3q), samsung |", "| SoC | QTI SM8750, platform sun |",
                "| Android | 17 (SDK 37) |", "| Kernel | 6.6.30-android15-8-31026706-abS938BXXSDDZJ1 |",
                "| Root | me.weishu.kernelsu 12345, su 12345:KernelSU, SELinux Enforcing |",
                "| GPU | Adreno830, kgsl yes, udmabuf yes |", "| Panel | 1440x3120, 60/120 Hz, density 640 |",
                "| Why | this phone has no port |", "**Floors no port can change:** pass.", "Pointer authentication (PAC): pass (yes)",
                "Memory pages of 16 KB or smaller: pass (4096)", "An address space of 39 bits or more: pass (39 bits)",
                "An Adreno GPU through KGSL: pass (kgsl yes, Adreno830)", "Root: pass (this request ran as root).",
                "**Also read (these stop nothing):** Code from shared memory, as the app: yes; /dev/udmabuf: yes."}) {
            assertTrue(part + " in\n" + summary, summary.contains(part));
        }
        assertFalse(summary.contains("Shortened"));
        assertTrue(d.body.contains("<details><summary>All facts (asoft-port-1:)</summary>"));
    }

    @Test
    public void anUpdateSaysWhy() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.UPDATE, "the return step fails after the update");
        assertTrue(d.body, d.body.contains("**Rooted mode port update**"));
        assertTrue(d.body.contains("| Why | update of a port: the return step fails after the update |"));
        assertEquals("Rooted mode port update: SM-S938B", d.title);
    }

    @Test
    public void theBlockIsWrappedInAFence() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        int fence = d.body.indexOf("```\nasoft-port-1:");
        assertTrue(fence > 0);
        String inFence = d.body.substring(fence + 4, d.body.indexOf("\n```\n", fence + 4));
        for (String l : inFence.split("\n")) {
            assertTrue(l.length() <= ReportPack.WIDTH);
        }
        assertTrue(inFence.startsWith(PortRequest.BLOCK));
        // the name of the block is in the fold's title and in the block, nowhere else
        assertEquals(2, d.body.split("asoft-port-1:", -1).length - 1);
    }

    @Test
    public void theUserReadsTheSummaryAndEveryFactThatGoes() {
        PortFacts facts = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertEquals(d.title, d.readable.get(0));
        assertTrue(d.readable.containsAll(facts.lines()));
        assertTrue(d.readable.contains("| Phone | SM-S938B (pa3q), samsung |"));
        for (String l : d.facts.lines()) {
            assertTrue("every fact line passed the filter: " + l, PortFilter.passes(l) || l.startsWith("# asoft"));
        }
    }

    // ---- too large: cut in steps, still fits, decodes back ----

    @Test
    public void aLargeRequestIsCutAndStillFitsAndSaysWhat() throws Exception {
        PortFacts big = PortFixtures.large(7);
        // the whole of it does not fit
        String wholeUrl = CrashText.issueUrl(CrashReport.REPO, "t", "x" + ReportPack.encode(PortRequest.BLOCK, big.lines()));
        assertTrue("the fixture is larger than the limit: " + PortRequest.signInLength(wholeUrl),
                PortRequest.signInLength(wholeUrl) > PortRequest.MAX_SIGN_IN);
        PortRequest.Draft d = PortRequest.build(big, PortRequest.Kind.NEW_PORT, null);
        assertTrue("signs in at " + d.signInLength, d.fits && d.signInLength <= PortRequest.MAX_SIGN_IN);
        assertFalse(d.shortened.isEmpty());
        assertTrue(d.shortened.get(0), d.shortened.get(0).contains("thermal zone names became counts per prefix"));
        // what was cut is in the summary, in words
        String summary = d.body.substring(0, d.body.indexOf("<details>"));
        assertTrue(summary, summary.contains("_Shortened to fit GitHub's link: "));
        for (String note : d.shortened) {
            assertTrue(note, summary.contains(note));
        }
        // and the block decodes back to the lines that were kept
        assertEquals(d.facts.lines(), ReportPack.decode(PortRequest.BLOCK, bodyOf(d.url)));
        assertTrue(d.facts.lines().size() < big.lines().size());
    }

    @Test
    public void theCutsGoInTheOrderThePlanGives() {
        PortFacts big = PortFixtures.large(11);
        List<String> n1 = new ArrayList<>();
        PortFacts l1 = PortRequest.shorten(big, 1, n1);
        assertEquals(1, n1.size());
        assertTrue("thermal names became counts", l1.section(PortFacts.THERMAL).size() <= 17 + 20);
        assertEquals("the services are all still there", big.section(PortFacts.SERVICES), l1.section(PortFacts.SERVICES));
        List<String> n2 = new ArrayList<>();
        PortFacts l2 = PortRequest.shorten(big, 2, n2);
        assertEquals(2, n2.size());
        assertTrue(n2.get(1).contains("only the services with a role"));
        for (String s : l2.section(PortFacts.SERVICES)) {
            assertNotNull(s, PortProbe.role(s));
        }
        assertTrue(l2.section(PortFacts.SERVICES).size() < big.section(PortFacts.SERVICES).size());
        List<String> n3 = new ArrayList<>();
        PortFacts l3 = PortRequest.shorten(big, 3, n3);
        assertEquals(3, n3.size());
        assertEquals(Arrays.asList("power_supply_nodes=" + big.section(PortFacts.POWER).size()), l3.section(PortFacts.POWER));
        for (String g : l3.section(PortFacts.GPU)) {
            assertFalse(g, g.startsWith("kgsl_file="));
        }
        assertEquals("gpu model stays", "Adreno830", l3.get(PortFacts.GPU, "gpu_model"));
        List<String> n4 = new ArrayList<>();
        PortFacts l4 = PortRequest.shorten(big, 4, n4);
        assertEquals(4, n4.size());
        assertEquals(Arrays.asList("thermal_zones=" + big.section(PortFacts.THERMAL).size()), l4.section(PortFacts.THERMAL));
        assertEquals(Arrays.asList("hal_services=" + big.section(PortFacts.SERVICES).size()), l4.section(PortFacts.SERVICES));
        List<String> n5 = new ArrayList<>();
        PortFacts l5 = PortRequest.shorten(big, 5, n5);
        assertEquals(5, n5.size());
        assertEquals(Arrays.asList("phone", "host", "root", "cpu", "display", "gpu"), l5.names());
        assertFalse(l5.has(PortFacts.THERMAL) || l5.has(PortFacts.SERVICES) || l5.has(PortFacts.INPUT) || l5.has(PortFacts.POWER));
        // level 0 is the facts as they are
        assertEquals(big.lines(), PortRequest.shorten(big, 0, new ArrayList<String>()).lines());
    }

    @Test
    public void everyLevelIsNoLongerThanTheOneBefore() {
        PortFacts big = PortFixtures.large(3);
        int before = Integer.MAX_VALUE;
        for (int level = 0; level <= PortRequest.LAST_LEVEL; level++) {
            int size = ReportPack.encode(PortRequest.BLOCK, PortRequest.shorten(big, level, new ArrayList<String>()).lines()).length();
            assertTrue("level " + level + " is " + size + ", before it " + before, size <= before);
            before = size;
        }
    }

    @Test
    public void everyLevelStillHasWhatTheFloorsAndTheSummaryNeed() {
        PortFacts big = PortFixtures.large(5);
        for (int level = 0; level <= PortRequest.LAST_LEVEL; level++) {
            PortFacts f = PortRequest.shorten(big, level, new ArrayList<String>());
            assertEquals("level " + level, "SM8750", f.get(PortFacts.PHONE, "ro.soc.model"));
            assertEquals("level " + level, "Adreno830", f.get(PortFacts.GPU, "gpu_model"));
            assertEquals("level " + level, "1440x3120", f.get(PortFacts.DISPLAY, "panel_size"));
            assertEquals("level " + level, "pass", PortRequest.floorsVerdict(PortRequest.floors(f)));
        }
    }

    @Test
    public void thermalNamesBecomeCountsPerPrefix() {
        assertEquals(Arrays.asList("cpu=3", "cpuss=2", "pm=1", "aoss=2", "xo=1", "battery=1"), PortRequest.thermalCounts(
                Arrays.asList("cpu-0-0-usr", "cpu-1-0-usr", "cpuss-0-usr", "cpu-2-1-usr", "cpuss-1-usr", "pm8750-bcl-lvl0", "aoss0-usr",
                        "aoss1-usr", "xo-therm", "battery")));
        assertEquals(Arrays.asList("(none)=1", "x=1"), PortRequest.thermalCounts(Arrays.asList("-odd", "x")));
    }

    @Test
    public void whenEvenTheLeastDoesNotFitItIsSaidAndStillBuilt() {
        PortFacts f = PortFixtures.s25Facts();
        // a reason of 3000 characters of text that encodes at 3 characters a letter pushes every level over
        StringBuilder why = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            why.append("é");
        }
        PortRequest.Draft d = PortRequest.build(f, PortRequest.Kind.UPDATE, why.toString());
        assertFalse(d.fits);
        assertTrue(d.signInLength > PortRequest.MAX_SIGN_IN);
        assertTrue(PortRequest.sentenceForTooLong(d), PortRequest.sentenceForTooLong(d).contains("" + PortRequest.MAX_SIGN_IN));
    }

    // ---- the floors ----

    @Test
    public void floorsPassAndFail() {
        PortFacts good = PortFixtures.s25Facts();
        assertEquals("pass", PortRequest.floorsVerdict(PortRequest.floors(good)));
        PortProbe.App app = PortFixtures.app();
        app.selftest.pac = "no";
        app.selftest.pageSize = 65536;
        app.selftest.userVaBits = 36;
        PortFacts bad = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5, 0), null), app);
        List<PortRequest.Floor> floors = PortRequest.floors(bad);
        assertEquals("fail", floors.get(0).result);
        assertEquals("fail", floors.get(1).result);
        assertEquals("fail", floors.get(2).result);
        assertEquals("fail", PortRequest.floorsVerdict(floors));
        String summary = PortRequest.build(bad, PortRequest.Kind.NEW_PORT, null).body;
        assertTrue(summary, summary.contains("**Floors no port can change:** fail."));
        assertTrue(summary.contains("Pointer authentication (PAC): fail (no)"));
    }

    @Test
    public void aFloorThatWasNotReadIsNotAPass() {
        PortProbe.App app = PortFixtures.app();
        app.selftest = null;
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5, 0), null), app);
        assertEquals("not read", PortRequest.floors(f).get(0).result);
        assertEquals("not read", PortRequest.floorsVerdict(PortRequest.floors(f)));
        // another GPU than an Adreno, or no kgsl, fails the GPU floor
        java.util.Map<String, List<String>> a = PortFixtures.s25Answers(5, 0);
        a.put("gpu", Arrays.asList("@@values", "@@files"));
        PortFacts mali = PortProbe.collect(PortFixtures.root(a, null), PortFixtures.app());
        List<PortRequest.Floor> m = PortRequest.floors(mali);
        assertEquals("An Adreno GPU through KGSL", m.get(4).what);
        assertEquals("fail", m.get(4).result);
        assertEquals("/dev/udmabuf", m.get(7).what);
        assertEquals("fail", m.get(7).result);
    }

    @Test
    public void onlyAHardFloorThatFailedStopsARequest() {
        // the S25: nothing blocks
        assertTrue(PortRequest.blocking(PortRequest.floors(PortFixtures.s25Facts())).isEmpty());
        assertNull(PortRequest.blockedText(PortRequest.floors(PortFixtures.s25Facts())));
        // no /dev/udmabuf and no code from shared memory for the app: read, said, and nothing is stopped
        java.util.Map<String, List<String>> a = PortFixtures.s25Answers(5, 0);
        List<String> gpu = new ArrayList<>(a.get("gpu"));
        gpu.remove("/dev/udmabuf");
        a.put("gpu", gpu);
        PortProbe.App app = PortFixtures.app();
        app.selftest.memfdExec = "no";
        PortFacts soft = PortProbe.collect(PortFixtures.root(a, null), app);
        assertEquals("no", soft.get(PortFacts.GPU, "udmabuf"));
        assertTrue(PortRequest.blocking(PortRequest.floors(soft)).isEmpty());
        assertEquals("pass", PortRequest.floorsVerdict(PortRequest.floors(soft)));
        String body = PortRequest.build(soft, PortRequest.Kind.NEW_PORT, null).body;
        assertTrue(body, body.contains("**Also read (these stop nothing):** Code from shared memory, as the app: no; /dev/udmabuf: no."));
        // nothing read at all: nothing blocks
        assertTrue(PortRequest.blocking(PortRequest.floors(new PortFacts())).isEmpty());
        // no PAC and a 64 KB page: both are named, with what the phone has
        PortProbe.App old = PortFixtures.app();
        old.selftest.pac = "no";
        old.selftest.pageSize = 65536;
        PortFacts bad = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5, 0), null), old);
        assertEquals(2, PortRequest.blocking(PortRequest.floors(bad)).size());
        String text = PortRequest.blockedText(PortRequest.floors(bad));
        assertTrue(text, text.contains("this phone lacks 2 of them"));
        assertTrue(text, text.contains("\u2022 Pointer authentication (PAC) (this phone: no)"));
        assertTrue(text, text.contains("\u2022 Memory pages of 16 KB or smaller (this phone: 65536)"));
        assertTrue(text, text.contains("no request was made and nothing was sent"));
        // what the app reads without root is enough to stop before root is asked: the host section alone
        PortFacts early = new PortFacts();
        PortProbe.host(early, old, new ArrayList<String>());
        assertEquals(2, PortRequest.blocking(PortRequest.floors(early)).size());
        // another GPU than an Adreno: one floor
        java.util.Map<String, List<String>> g = PortFixtures.s25Answers(5, 0);
        g.put("gpu", Arrays.asList("@@values", "@@files"));
        PortFacts mali = PortProbe.collect(PortFixtures.root(g, null), PortFixtures.app());
        String one = PortRequest.blockedText(PortRequest.floors(mali));
        assertTrue(one, one.contains("this phone lacks one of them"));
        assertTrue(one, one.contains("\u2022 An Adreno GPU through KGSL (this phone: kgsl no)"));
    }

    // ---- the words ----

    @Test
    public void noRootMeansATextAndNoIssue() {
        for (RootedGrant.Answer a : RootedGrant.Answer.values()) {
            if (a == RootedGrant.Answer.ALLOWED) {
                continue;
            }
            String t = PortRequest.noRootText(new RootedGrant.Reading(a, -1, "", "x"));
            assertTrue(a + ": " + t, t.contains("The rooted mode needs root"));
            assertTrue(a + ": " + t, t.contains("can only be read with root"));
            assertTrue(a + ": " + t, t.contains("nothing was read and nothing was sent"));
            assertTrue(a + ": " + t, t.contains("no issue was made"));
        }
        assertTrue(PortRequest.noRootText(new RootedGrant.Reading(RootedGrant.Answer.NO_SU, -1, "", "")).startsWith("This app found no su"));
        assertTrue(PortRequest.noRootText(new RootedGrant.Reading(RootedGrant.Answer.REFUSED, -1, "", "")).startsWith("The root manager did not allow"));
        assertTrue(PortRequest.noRootText(new RootedGrant.Reading(RootedGrant.Answer.NO_ANSWER, -1, "", "")).startsWith("The root manager did not answer"));
        assertTrue(PortRequest.noRootText(null).startsWith("The rooted mode needs root"));
        assertEquals("Root is needed for a port request", PortRequest.noRootTitle());
    }

    @Test
    public void theQuestionSaysWhatIsReadAndWhatIsNot() {
        String q = PortRequest.askText(PortRequest.Kind.NEW_PORT, null);
        for (String part : new String[] {"reads and does nothing else", "serial numbers", "IMEI", "phone numbers", "SIM or account data", "MAC addresses",
                "Wi-Fi names", "location", "your apps", "your files", "You read everything first", "nothing is copied to the clipboard"}) {
            assertTrue(part, q.contains(part));
        }
        assertFalse(q.startsWith("Why:"));
        assertTrue(PortRequest.askText(PortRequest.Kind.UPDATE, "SDK 36").startsWith("Why: SDK 36\n\n"));
    }

    @Test
    public void noClipboardAnywhereInTheRequest() throws Exception {
        for (String name : new String[] {"PortRequestFlow", "PortRequest", "PortProbe", "ReportPack", "PortFacts", "PortFilter"}) {
            java.io.File f = new java.io.File("src/main/java/com/asoft/ios/" + name + ".java");
            if (!f.isFile()) {
                f = new java.io.File("app/src/main/java/com/asoft/ios/" + name + ".java");
            }
            String code = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(name + " uses the clipboard", code.contains("ClipboardManager") || code.contains("ClipData")
                    || code.contains("CrashReport.copy"));
        }
    }
}

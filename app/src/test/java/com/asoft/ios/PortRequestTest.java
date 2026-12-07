package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
    public void aRequestThatFitsGoesWholeAndComesBackFromItsBlock() throws Exception {
        PortFacts facts = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertTrue("signs in at " + d.signInLength, d.fits && d.signInLength <= PortRequest.MAX_SIGN_IN);
        assertFalse("an S25's facts need no file", d.fileNeeded);
        assertEquals("nothing cut", new ArrayList<String>(), d.shortened);
        assertEquals(facts.lines(), d.facts.lines());
        assertTrue(d.url.startsWith(ISSUES));
        String body = bodyOf(d.url);
        assertEquals(d.body, body);
        assertEquals("the block in the issue is the facts, line for line", facts.lines(), ReportPack.decode(PortRequest.BLOCK, body));
        // the longer of the two links (issue, pull request) is the one measured
        assertEquals(Math.max(PortRequest.signInLength(d.url), PortRequest.signInLength(d.prUrl)), d.signInLength);
        // 'the link as GitHub's sign-in carries it': encoded once more
        assertEquals(java.net.URLEncoder.encode(d.url, "UTF-8").replace("+", "%20").length(), PortRequest.signInLength(d.url));
    }

    @Test
    public void anS25sRequestLeavesRoomUnderTheLimit() {
        // The whole point of reading only what a port is written from: the S25's request must fit a link with room to spare,
        // so that the pull request needs no file. (The real phone's is measured on the phone; this is the fixture's.)
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        assertTrue("signs in at " + d.signInLength, d.signInLength < PortRequest.MAX_SIGN_IN - 1000);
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
    public void whatGoesToGitHubIsOneLineAndTheBlock() {
        PortFacts f = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(f, PortRequest.Kind.NEW_PORT, null);
        String brief = "SM-S938B (pa3q), QTI SM8750, Android 17 (SDK 37). Floors: pass.";
        assertEquals(brief, PortRequest.brief(f, PortRequest.Kind.NEW_PORT, null));
        assertEquals(brief + "\n\n```\n" + ReportPack.encode(PortRequest.BLOCK, f.lines()) + "\n```\n", d.body);
        assertEquals("? (?), ? ?, Android ? (SDK ?). Floors: not read.", PortRequest.brief(new PortFacts(), PortRequest.Kind.NEW_PORT, null));
    }

    @Test
    public void theSummaryTheUserReadsIsShortAndReadable() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        String all = String.join("\n", d.readable);
        String summary = all.substring(0, all.indexOf(PortFacts.HEADER));
        assertTrue(summary.length() < 1800);
        for (String part : new String[] {"Rooted mode port request: SM-S938B\n\n" + d.brief + "\n", "\nPhone: SM-S938B (pa3q), samsung\n",
                "\nSoC: QTI SM8750, platform sun\n", "\nAndroid: 17 (SDK 37)\n", "\nKernel: 6.6.30-android15-8-31026706-abS938BXXSDDZJ1\n",
                "\nRoot: me.weishu.kernelsu 12345, su 12345:KernelSU, SELinux Enforcing\n",
                "\nGPU: Adreno830, kgsl yes, udmabuf yes\n", "\nPanel: 1440x3120, 60/120 Hz, density 640\n",
                "\nWhy: this phone has no port\n", "\nFloors no port can change: pass.\n", "\n  Pointer authentication (PAC): pass (yes)\n",
                "\n  Memory pages of 16 KB or smaller: pass (4096)\n", "\n  An address space of 39 bits or more: pass (39 bits)\n",
                "\n  An Adreno GPU through KGSL: pass (kgsl yes, Adreno830)\n", "\n  Root: pass (this request ran as root)\n",
                "\nAlso read (these stop nothing): Code from shared memory, as the app: yes; /dev/udmabuf: yes.\n"}) {
            assertTrue(part + " in\n" + summary, summary.contains(part));
        }
        assertFalse(summary.contains("Shortened"));
        // it is shown in the app as it is: plain text, none of GitHub's markup
        assertFalse(summary, summary.contains("**") || summary.contains("| ") || summary.contains("```"));
    }

    @Test
    public void anUpdateSaysWhy() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.UPDATE, "the return step fails\nafter the update");
        assertTrue(d.body, d.body.startsWith("SM-S938B (pa3q), QTI SM8750, Android 17 (SDK 37). Floors: pass. Update: the return step fails "
                + "after the update.\n\n```\n"));
        String readable = String.join("\n", d.readable);
        assertTrue(readable, readable.startsWith("Rooted mode port update: SM-S938B\n\n" + d.brief + "\n"));
        assertTrue(readable.contains("\nWhy: update of a port: the return step fails after the update\n"));
        assertEquals("Rooted mode port update: SM-S938B", d.title);
    }

    @Test
    public void theBlockIsOneLineInAFence() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        for (String t : new String[] {d.body, PortRequest.fileText(d.title, d.body)}) {
            int fence = t.indexOf("```\nasoft-port-1:");
            assertTrue(fence > 0);
            String inFence = t.substring(fence + 4, t.indexOf("\n```\n", fence + 4));
            // one line: a line end costs five characters in the link
            assertFalse(inFence.contains("\n"));
            assertTrue(inFence.matches("asoft-port-1:[A-Za-z0-9_-]+"));
            // the name of the block is in the block, nowhere else
            assertEquals(1, t.split("asoft-port-1:", -1).length - 1);
        }
    }

    @Test
    public void theUserReadsTheSummaryAndEveryFactThatGoes() {
        PortFacts facts = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertEquals(d.title, d.readable.get(0));
        assertTrue(d.readable.containsAll(facts.lines()));
        assertEquals("the line that goes to GitHub under the title", d.brief, d.readable.get(2));
        assertTrue(d.readable.contains("Phone: SM-S938B (pa3q), samsung"));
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
        assertTrue(d.fileNeeded);
        assertEquals("the file has every fact", big.lines(), ReportPack.decode(PortRequest.BLOCK, d.fileText));
        assertFalse(d.shortened.isEmpty());
        assertTrue(d.shortened.get(0), d.shortened.get(0).contains("the display's modes of other sizes than the panel's"));
        // what was cut is said under the block, in words
        assertTrue(d.body, d.body.contains("_Shortened to fit GitHub's link: "));
        for (String note : d.shortened) {
            assertTrue(note, d.body.contains(note));
        }
        if (d.shortened.contains(PortRequest.BLOCK_ONLY_IN_FILE)) {
            assertFalse(d.body.contains(PortRequest.BLOCK));
        } else {
            // the block decodes back to the lines that were kept
            assertEquals(d.facts.lines(), ReportPack.decode(PortRequest.BLOCK, bodyOf(d.url)));
            assertTrue(d.facts.lines().size() < big.lines().size());
        }
    }

    @Test
    public void theCutsGoInTheOrderThePlanGives() {
        PortFacts big = PortFixtures.large(11);
        // level 0 is the facts as they are
        assertEquals(big.lines(), PortRequest.shorten(big, 0, new ArrayList<String>()).lines());
        // 1: the display's modes of the panel's own size, and only the files that are there
        List<String> n1 = new ArrayList<>();
        PortFacts l1 = PortRequest.shorten(big, 1, n1);
        assertEquals(1, n1.size());
        assertEquals("1440x3120@60,1440x3120@120", l1.get(PortFacts.DISPLAY, "panel_modes"));
        assertEquals("the panel's size and the backlight stay", big.section(PortFacts.DISPLAY).size(), l1.section(PortFacts.DISPLAY).size());
        int there = 0;
        for (String l : big.section(PortFacts.NODES)) {
            there += l.endsWith("=yes") ? 1 : 0;
        }
        assertEquals(there + 1, l1.section(PortFacts.NODES).size());
        assertTrue(l1.section(PortFacts.NODES).contains("checked=" + big.section(PortFacts.NODES).size()));
        for (String l : l1.section(PortFacts.NODES)) {
            assertFalse(l, l.endsWith("=no"));
        }
        assertEquals("the thermal zones are all still there", big.section(PortFacts.THERMAL), l1.section(PortFacts.THERMAL));
        // 2: the thermal zones are counts per prefix
        List<String> n2 = new ArrayList<>();
        PortFacts l2 = PortRequest.shorten(big, 2, n2);
        assertEquals(2, n2.size());
        assertTrue(n2.get(1), n2.get(1).contains("thermal zones became counts per prefix"));
        assertEquals(Arrays.asList("zones=700", "zone=700"), l2.section(PortFacts.THERMAL));
        assertEquals("the init services are all still there", big.section(PortFacts.INIT), l2.section(PortFacts.INIT));
        // 3: init's services that run, the interfaces that are up
        List<String> n3 = new ArrayList<>();
        PortFacts l3 = PortRequest.shorten(big, 3, n3);
        assertEquals(3, n3.size());
        List<String> init = l3.section(PortFacts.INIT);
        assertTrue(init.get(init.size() - 1), init.get(init.size() - 1).startsWith("not_running="));
        for (String l : init.subList(0, init.size() - 1)) {
            assertTrue(l, l.endsWith("=running"));
        }
        assertTrue(init.contains("zygote_next=running") && init.contains("vendor.qti.hardware.display.composer=running"));
        List<String> hal = l3.section(PortFacts.HAL);
        assertEquals("declared_only=305", hal.get(hal.size() - 1));
        assertEquals(4 + 1, hal.size());
        assertEquals("a port names input devices by name: they stay", big.section(PortFacts.INPUT), l3.section(PortFacts.INPUT));
        // 4: what the summary and the floors are made from
        List<String> n4 = new ArrayList<>();
        PortFacts l4 = PortRequest.shorten(big, 4, n4);
        assertEquals(4, n4.size());
        assertEquals(Arrays.asList("phone", "host", "root", "cpu", "display", "gpu"), l4.names());
        assertEquals(4, PortRequest.LAST_LEVEL);
    }

    @Test
    public void aCutThatTakesNothingAwayAddsNothing() {
        // the S25's facts at level 1: four files are not there, and nothing else changes
        PortFacts f = PortFixtures.s25Facts();
        PortFacts l1 = PortRequest.shorten(f, 1, new ArrayList<String>());
        assertEquals(f.section(PortFacts.NODES).size() - 4 + 1, l1.section(PortFacts.NODES).size());
        // every file there: no "checked=" line is added
        PortFacts all = f.with(PortFacts.NODES, Arrays.asList("/dev/watchdog=yes", "/dev/watchdog0=yes"));
        assertEquals(all.section(PortFacts.NODES), PortRequest.shorten(all, 1, new ArrayList<String>()).section(PortFacts.NODES));
        // nothing but running services and registered interfaces: level 3 leaves them as they are
        PortFacts l3 = PortRequest.shorten(all.with(PortFacts.INIT, Arrays.asList("zygote=running")), 3, new ArrayList<String>());
        assertEquals(Arrays.asList("zygote=running"), l3.section(PortFacts.INIT));
    }

    @Test
    public void everyLevelIsNoLongerThanTheOneBefore() {
        for (PortFacts facts : new PortFacts[] {PortFixtures.large(3), PortFixtures.s25Facts()}) {
            int before = Integer.MAX_VALUE;
            for (int level = 0; level <= PortRequest.LAST_LEVEL; level++) {
                int size = ReportPack.encode(PortRequest.BLOCK, PortRequest.shorten(facts, level, new ArrayList<String>()).lines()).length();
                assertTrue("level " + level + " is " + size + ", before it " + before, size <= before);
                before = size;
            }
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
    public void thermalKindsBecomeCountsPerPrefix() {
        assertEquals(Arrays.asList("zones=30", "cpu=19", "cpuss=4", "pm=4", "aoss=2", "xo=1", "battery=1"), PortRequest.thermalCounts(
                Arrays.asList("zones=30", "cpu-#-#-# n=16 trips=105,118,120,125,135", "cpuss-#-# n=4 trips=125,135", "cpu# n=3",
                        "pm#-bcl-lvl# n=3", "pm8550_tz", "aoss-# n=2 trips=125,135", "xo-therm", "battery trips=60")));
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

    private static String readable(PortFacts f) {
        return String.join("\n", PortRequest.build(f, PortRequest.Kind.NEW_PORT, null).readable);
    }

    @Test
    public void floorsPassAndFail() {
        PortFacts good = PortFixtures.s25Facts();
        assertEquals("pass", PortRequest.floorsVerdict(PortRequest.floors(good)));
        PortProbe.App app = PortFixtures.app();
        app.selftest.pac = "no";
        app.selftest.pageSize = 65536;
        app.selftest.userVaBits = 36;
        PortFacts bad = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), app);
        List<PortRequest.Floor> floors = PortRequest.floors(bad);
        assertEquals("fail", floors.get(0).result);
        assertEquals("fail", floors.get(1).result);
        assertEquals("fail", floors.get(2).result);
        assertEquals("fail", PortRequest.floorsVerdict(floors));
        String summary = readable(bad);
        assertTrue(summary, summary.contains("\nFloors no port can change: fail.\n"));
        assertTrue(summary.contains("Pointer authentication (PAC): fail (no)"));
        assertTrue(PortRequest.build(bad, PortRequest.Kind.NEW_PORT, null).body.contains(" Floors: fail.\n"));
    }

    @Test
    public void aFloorThatWasNotReadIsNotAPass() {
        PortProbe.App app = PortFixtures.app();
        app.selftest = null;
        PortFacts f = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), app);
        assertEquals("not read", PortRequest.floors(f).get(0).result);
        assertEquals("not read", PortRequest.floorsVerdict(PortRequest.floors(f)));
        // another GPU than an Adreno, or no kgsl, fails the GPU floor
        java.util.Map<String, List<String>> a = PortFixtures.s25Answers(5);
        a.put("gpu", Arrays.asList("@@values"));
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
        java.util.Map<String, List<String>> a = PortFixtures.s25Answers(5);
        List<String> gpu = new ArrayList<>(a.get("gpu"));
        gpu.remove("/dev/udmabuf");
        a.put("gpu", gpu);
        PortProbe.App app = PortFixtures.app();
        app.selftest.memfdExec = "no";
        PortFacts soft = PortProbe.collect(PortFixtures.root(a, null), app);
        assertEquals("no", soft.get(PortFacts.GPU, "udmabuf"));
        assertTrue(PortRequest.blocking(PortRequest.floors(soft)).isEmpty());
        assertEquals("pass", PortRequest.floorsVerdict(PortRequest.floors(soft)));
        String text = readable(soft);
        assertTrue(text, text.contains("\nAlso read (these stop nothing): Code from shared memory, as the app: no; /dev/udmabuf: no.\n"));
        // nothing read at all: nothing blocks
        assertTrue(PortRequest.blocking(PortRequest.floors(new PortFacts())).isEmpty());
        // no PAC and a 64 KB page: both are named, with what the phone has
        PortProbe.App old = PortFixtures.app();
        old.selftest.pac = "no";
        old.selftest.pageSize = 65536;
        PortFacts bad = PortProbe.collect(PortFixtures.root(PortFixtures.s25Answers(5), null), old);
        assertEquals(2, PortRequest.blocking(PortRequest.floors(bad)).size());
        String blocked = PortRequest.blockedText(PortRequest.floors(bad));
        assertTrue(blocked, blocked.contains("this phone lacks 2 of them"));
        assertTrue(blocked, blocked.contains("\u2022 Pointer authentication (PAC) (this phone: no)"));
        assertTrue(blocked, blocked.contains("\u2022 Memory pages of 16 KB or smaller (this phone: 65536)"));
        assertTrue(blocked, blocked.contains("no request was made and nothing was sent"));
        // what the app reads without root is enough to stop before root is asked: the host section alone
        PortFacts early = new PortFacts();
        PortProbe.host(early, old, new ArrayList<String>());
        assertEquals(2, PortRequest.blocking(PortRequest.floors(early)).size());
        // another GPU than an Adreno: one floor
        java.util.Map<String, List<String>> g = PortFixtures.s25Answers(5);
        g.put("gpu", Arrays.asList("@@values"));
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
                "Wi-Fi names", "location", "your apps", "your files", "You read everything first", "nothing is copied to the clipboard",
                // what is read is named, section by section
                "CPU clusters", "thermal zones and their trip temperatures", "input devices", "backlight", "GPU's model", "display's modes",
                "four system interfaces", "init services", "Wi-Fi interface's name", "QRTR", "never what is in them"}) {
            assertTrue(part, q.contains(part));
        }
        assertFalse(q.startsWith("Why:"));
        assertTrue(PortRequest.askText(PortRequest.Kind.UPDATE, "SDK 36").startsWith("Why: SDK 36\n\n"));
    }

    @Test
    public void noClipboardAnywhereInTheRequest() throws Exception {
        for (String name : new String[] {"PortRequestFlow", "PortRequestActivity", "PortRequest", "PortProbe", "ReportPack",
                "PortFacts", "PortFilter", "Downloads"}) {
            java.io.File f = new java.io.File("src/main/java/com/asoft/ios/" + name + ".java");
            if (!f.isFile()) {
                f = new java.io.File("app/src/main/java/com/asoft/ios/" + name + ".java");
            }
            String code = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            assertFalse(name + " uses the clipboard", code.contains("ClipboardManager") || code.contains("ClipData")
                    || code.contains("CrashReport.copy"));
        }
    }

    // ---- the pull request's file, and the file when a link is too short ----

    private static String param(String url, String name) throws Exception {
        String q = url.substring(url.indexOf('?') + 1);
        for (String kv : q.split("&")) {
            if (kv.startsWith(name + "=")) {
                return URLDecoder.decode(kv.substring(name.length() + 1).replace("+", "%2B"), "UTF-8");
            }
        }
        return null;
    }

    @Test
    public void aRequestThatFitsGoesInTheLinksAndNeedsNoFile() throws Exception {
        PortFacts facts = PortFixtures.s25Facts();
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertFalse("signs in at " + d.signInLength, d.fileNeeded);
        assertNull(d.fileText);
        assertTrue(d.fits && d.signInLength <= PortRequest.MAX_SIGN_IN);
        assertTrue(d.prUrl, d.prUrl.startsWith("https://github.com/" + CrashReport.REPO + "/new/main?filename="));
        assertEquals(d.prPath, param(d.prUrl, "filename"));
        assertTrue(d.prPath, d.prPath.matches("ports/requests/samsung/pa3q/sm-s938b-[0-9a-f]{8}[.]md"));
        assertEquals(d.prPath.substring(d.prPath.lastIndexOf('/') + 1), d.fileName);
        String file = param(d.prUrl, "value");
        assertEquals(PortRequest.fileText(d.title, d.body), file);
        assertTrue(file.startsWith("# Rooted mode port request: SM-S938B\n\nSM-S938B (pa3q), QTI SM8750, Android 17 (SDK 37). Floors: pass.\n\n```\n"));
        assertEquals("the block in the file is the facts, line for line", facts.lines(), ReportPack.decode(PortRequest.BLOCK, file));
        // the file's name carries the block's hash: whoever checks the pull request can tell that the two belong together
        String block = ReportPack.encode(PortRequest.BLOCK, facts.lines());
        assertTrue(file.contains("\n" + block + "\n"));
        assertTrue(d.fileName, d.fileName.endsWith("-" + PortRequest.shortHash(block) + ".md"));
        assertEquals(d.body, bodyOf(d.url));
        assertFalse(d.body.contains("did not fit"));
        assertEquals(Math.max(PortRequest.signInLength(d.url), PortRequest.signInLength(d.prUrl)), d.signInLength);
    }

    @Test
    public void aRequestTooLongForALinkGoesWholeIntoAFileAndTheIssueSaysSo() throws Exception {
        PortFacts facts = PortFixtures.large(13);
        PortRequest.Draft d = PortRequest.build(facts, PortRequest.Kind.NEW_PORT, null);
        assertTrue(d.fileNeeded);
        // the file: every fact, nothing cut, under the title
        assertTrue(d.fileText.startsWith("# Rooted mode port request: SM-S938B\n\n"));
        assertEquals(facts.lines(), ReportPack.decode(PortRequest.BLOCK, d.fileText));
        assertFalse(d.fileText.contains("Shortened to fit"));
        // the issue: within the limit, the note on top naming the file, the facts shortened
        assertTrue(d.fits);
        assertTrue(PortRequest.signInLength(d.url) <= PortRequest.MAX_SIGN_IN);
        String body = bodyOf(d.url);
        assertEquals(d.body, body);
        assertTrue(body, body.startsWith("> **The full facts did not fit in GitHub's link.** They are in the file `" + d.fileName + "`"));
        assertFalse(d.shortened.isEmpty());
        if (!d.shortened.contains(PortRequest.BLOCK_ONLY_IN_FILE)) {
            assertEquals(d.facts.lines(), ReportPack.decode(PortRequest.BLOCK, body));
        }
        // the pull request: the new-file page, the facts shortened under its own note, within the limit too
        assertTrue(d.prUrl, d.prUrl.startsWith("https://github.com/" + CrashReport.REPO + "/new/main?filename="));
        assertTrue(PortRequest.signInLength(d.prUrl) <= PortRequest.MAX_SIGN_IN);
        String prFile = param(d.prUrl, "value");
        assertTrue(prFile, prFile.startsWith("# Rooted mode port request: SM-S938B\n\n> **The full facts did not fit in GitHub's link.**"));
        assertTrue(prFile.contains("added to this pull request's description (\"Add files\" under the text)"));
        assertTrue(body, body.contains("add it to this issue (\"Paste, drop, or click to add files\" under the text)"));
        assertTrue(d.prPath.endsWith("/" + d.fileName));
        // what the user reads names the file and shows every fact
        String readable = String.join("\n", d.readable);
        assertTrue(readable.contains(d.fileName));
        for (String l : facts.lines()) {
            assertTrue(l, d.readable.contains(l));
        }
    }

    @Test
    public void theLimitLeavesRoomForTheBrowsersCookies() {
        assertEquals(4500, PortRequest.MAX_SIGN_IN);
        assertTrue(PortRequest.MAX_SIGN_IN < ReportPack.MAX_SIGN_IN);
    }

    @Test
    public void theSameFactsGetTheSameFileAndAnUpdateSaysSo() {
        PortFacts f = PortFixtures.s25Facts();
        assertEquals(PortRequest.build(f, PortRequest.Kind.NEW_PORT, null).prPath, PortRequest.build(f, PortRequest.Kind.NEW_PORT, null).prPath);
        assertTrue(PortRequest.build(f, PortRequest.Kind.UPDATE, "SDK 36").prPath.matches("ports/requests/samsung/pa3q/sm-s938b-update-[0-9a-f]{8}[.]md"));
        assertEquals("ports/requests/unknown/unknown/phone-abcd1234.md", PortRequest.requestPath(PortRequest.Kind.NEW_PORT, new PortFacts(), "abcd1234"));
    }

    @Test
    public void namesInThePathAreSafe() {
        assertEquals("galaxy-s25-ultra", PortRequest.slug("  Galaxy S25 Ultra ", "x"));
        assertEquals("a-b", PortRequest.slug("../a/../b/..", "x"));
        assertEquals("x", PortRequest.slug("", "x"));
        assertEquals("x", PortRequest.slug(null, "x"));
        assertEquals("x", PortRequest.slug("...", "x"));
        assertEquals(8, PortRequest.shortHash("anything").length());
    }

    @Test
    public void thePageSaysTheTwoStepsOfAPullRequestAndTheIssue() {
        PortRequest.Draft d = PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null);
        PortRequest.Sheet s = PortRequest.Sheet.of(d);
        assertEquals("Request a port for this phone", PortRequest.pageTitle(s));
        assertEquals("SM-S938B (pa3q), QTI SM8750, Android 17 (SDK 37). Floors: pass.", s.brief);
        assertEquals(d.brief, s.brief);
        assertEquals(d.prUrl, s.prUrl);
        assertEquals(d.url, s.issueUrl);
        assertEquals(String.join("\n", d.readable), s.readable);
        assertFalse(s.fileNeeded);
        assertEquals("", s.fileText);
        assertEquals("", s.tooLong);
        // step 1 is GitHub's own page for a copy of the project: short, so it is also where the browser signs in
        assertEquals("https://github.com/" + CrashReport.REPO + "/fork", PortRequest.forkUrl(CrashReport.REPO));
        assertTrue(PortRequest.signInLength(PortRequest.forkUrl(CrashReport.REPO)) < 100);
        for (String part : new String[] {"copy of the project under your own GitHub name", "sign in if it asks", "\"Create fork\"",
                "come back here", "have a fork already"}) {
            assertTrue(part, PortRequest.FORK_TEXT.contains(part));
        }
        // the app does not see GitHub: it says the page was opened, never that the copy is made
        assertNull(PortRequest.forkState(false, false));
        assertTrue(PortRequest.forkState(true, false).startsWith("Opened."));
        assertTrue(PortRequest.forkState(true, true).startsWith("Opened."));
        assertTrue(PortRequest.forkState(false, true).contains("should be there"));
        // step 2: the four taps by the names of GitHub's buttons, in order, and what a missing step 1 looks like
        assertEquals("Step 2: the request, 4 taps on GitHub", PortRequest.prHead(s));
        String h = PortRequest.prText(s);
        int at = 0;
        for (String part : new String[] {"Change nothing", "1. \"Commit changes...\"", "2. \"Propose changes\"",
                "3. \"Create pull request\"", "4. \"Create pull request\" once more", "close the keyboard",
                "Allow edits by maintainers", "\"Whoops\"",
                "do step 1"}) {
            assertTrue(part + "\n" + h, h.indexOf(part, at) >= 0);
            at = h.indexOf(part, at);
        }
        assertFalse(h, h.contains("Downloads") || h.contains("5."));
        // GitHub's mobile pages need no sliding about, and its buttons are named, not placed
        assertFalse(h, h.contains("sideways") || h.contains("top right"));
        // the issue: one tap, no copy
        String i = PortRequest.issueText(s);
        assertTrue(i, i.contains("One tap") && i.contains("no copy of the project") && i.contains("\"Create\"") && i.contains("GitHub account"));
        assertFalse(i, i.contains("Downloads"));
        for (String said : new String[] {PortRequest.PAGE_NOTE, PortRequest.askText(PortRequest.Kind.NEW_PORT, null)}) {
            assertTrue(said, said.contains("clipboard") && said.contains("sen"));
        }
        // an update says so
        PortRequest.Sheet u = PortRequest.Sheet.of(PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.UPDATE, "SDK 38"));
        assertEquals("Request a port update", PortRequest.pageTitle(u));
        assertTrue(u.brief, u.brief.endsWith(" Floors: pass. Update: SDK 38."));
    }

    @Test
    public void aRequestTooLongForALinkGetsTheFileIntoItsSteps() {
        PortRequest.Draft big = PortRequest.build(PortFixtures.large(9), PortRequest.Kind.NEW_PORT, null);
        PortRequest.Sheet s = PortRequest.Sheet.of(big);
        assertTrue(s.fileNeeded);
        assertEquals(big.fileName, s.fileName);
        assertEquals(big.fileText, s.fileText);
        assertEquals("Step 2: the request, 5 taps on GitHub", PortRequest.prHead(s));
        String h = PortRequest.prText(s);
        int at = 0;
        for (String part : new String[] {"more than a GitHub link can carry", "to Downloads as " + big.fileName, "1. \"Commit changes...\"",
                "2. \"Propose changes\"", "3. \"Create pull request\"", "4. On the form, \"Add files\" under the description",
                "wait until its link is in the text", "5. \"Create pull request\"", "close the keyboard", "\"Whoops\""}) {
            assertTrue(part + "\n" + h, h.indexOf(part, at) >= 0);
            at = h.indexOf(part, at);
        }
        String i = PortRequest.issueText(s);
        for (String part : new String[] {"to Downloads as " + big.fileName, "Paste, drop, or click to add files", "\"Create\""}) {
            assertTrue(part, i.contains(part));
        }
        assertEquals("The facts are in Downloads as x (1).md.", PortRequest.savedText("x (1).md"));
        assertTrue(PortRequest.notSavedText("no room").contains("(no room)"));
    }

    @Test
    public void thePageKeepsARequestAsStringsAndReadsItBack() {
        for (PortRequest.Draft d : new PortRequest.Draft[] {PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null),
                PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.UPDATE, "SDK 38"),
                PortRequest.build(PortFixtures.large(9), PortRequest.Kind.NEW_PORT, null)}) {
            PortRequest.Sheet s = PortRequest.Sheet.of(d);
            PortRequest.Sheet back = PortRequest.Sheet.unpack(s.pack());
            assertEquals(s.pack(), back.pack());
            assertEquals(s.update, back.update);
            assertEquals(s.fileNeeded, back.fileNeeded);
            assertEquals(s.prUrl, back.prUrl);
            assertEquals(s.fileText, back.fileText);
            int n = 0;
            for (String x : s.pack()) {
                n += x.length();
            }
            assertEquals(n, s.size());
        }
        // a real phone's request is far below what a saved state can hold
        assertTrue(PortRequest.Sheet.of(PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null)).size() < 40_000);
        // anything that is not a pack is nothing
        assertNull(PortRequest.Sheet.unpack(null));
        assertNull(PortRequest.Sheet.unpack(new ArrayList<String>()));
        ArrayList<String> other = PortRequest.Sheet.of(PortRequest.build(PortFixtures.s25Facts(), PortRequest.Kind.NEW_PORT, null)).pack();
        other.set(0, "2");
        assertNull(PortRequest.Sheet.unpack(other));
        other.set(0, "1");
        other.set(3, null);
        assertNull(PortRequest.Sheet.unpack(other));
    }

    @Test
    public void aSavedFileIsKnownAgainUnderAndroidsNamesForACopy() {
        assertTrue(Downloads.copyOf("sm-s938b-4fe6401c.md", "sm-s938b-4fe6401c", ".md"));
        assertTrue(Downloads.copyOf("sm-s938b-4fe6401c (1).md", "sm-s938b-4fe6401c", ".md"));
        assertTrue(Downloads.copyOf("sm-s938b-4fe6401c (12).md", "sm-s938b-4fe6401c", ".md"));
        assertFalse(Downloads.copyOf("sm-s938b-4fe6401c-old.md", "sm-s938b-4fe6401c", ".md"));
        assertFalse(Downloads.copyOf("sm-s938b-4fe6401c (x).md", "sm-s938b-4fe6401c", ".md"));
        assertFalse(Downloads.copyOf(".md", "sm-s938b-4fe6401c", ".md"));
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.After;
import org.junit.Test;

/** The "how did it go" report: the words, the machine line, the issue's text and its length, and when the app offers it. */
public class PortStatusReportTest {
    @After
    public void forget() {
        PortCatalog.useFetched(null, 0);
    }

    private static PortStatusReport.In in() {
        PortStatusReport.In in = new PortStatusReport.In();
        in.model = "SM-S938B";
        in.device = "pa3q";
        in.soc = "SM8750";
        in.android = "17 (SDK 37)";
        in.app = "0.1.8 (118)";
        in.port = RootedDevice.portOf(new RootedDevice.Phone("SM-S938B", "pa3q", "SM8750"));
        return in;
    }

    private static int machineLines(String text) {
        Matcher m = Pattern.compile("(?m)^asoft-port-status-1:").matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @Test
    public void everyRowStartsAsDidNotTestAndHasFourChoices() {
        Map<String, String> a = PortStatusReport.allUntested();
        assertEquals(10, a.size());
        assertEquals("[boot, touch, gpu3d, audio, wifi, calls, sms, data, camera, return]", a.keySet().toString());
        for (String w : a.values()) {
            assertEquals("untested", w);
        }
        assertEquals("[Works, Partly, Does not work, Did not test]", java.util.Arrays.toString(PortStatusReport.CHOICES));
        assertEquals("[ok, partial, no, untested]", java.util.Arrays.toString(PortStatusReport.WORDS));
        assertEquals("ok", PortStatusReport.word(0));
        assertEquals("partial", PortStatusReport.word(1));
        assertEquals("no", PortStatusReport.word(2));
        assertEquals("untested", PortStatusReport.word(3));
        assertEquals("untested", PortStatusReport.word(9));
        assertEquals(2, PortStatusReport.index("no"));
        assertEquals(3, PortStatusReport.index("nonsense"));
    }

    @Test
    public void theRowsAreTheSchemasAndEachHasAPlainLabel() throws Exception {
        PortSchema schema = PortSchema.parse(PortFiles.schema());
        assertEquals(java.util.Arrays.asList(PortFile.STATUS_ROWS), new java.util.ArrayList<>(schema.fields.get("status").keySet()));
        assertEquals("[ok, partial, no, untested]", schema.fields.get("status").get("boot").values.toString().replace("\"", ""));
        for (String row : PortFile.STATUS_ROWS) {
            assertFalse(row, PortStatusReport.label(row).isEmpty());
        }
        assertEquals("SMS", PortStatusReport.label("sms"));
        assertEquals("Phone calls", PortStatusReport.label("calls"));
        assertEquals("Mobile data", PortStatusReport.label("data"));
        assertEquals("Back to Android", PortStatusReport.label("return"));
        assertEquals("3D graphics", PortStatusReport.label("gpu3d"));
    }

    @Test
    public void theMachineLineHasTheTenRowsInOrderWithTheSchemasWords() {
        Map<String, String> a = PortStatusReport.allUntested();
        a.put("boot", "ok");
        a.put("touch", "ok");
        a.put("gpu3d", "partial");
        a.put("camera", "no");
        assertEquals("asoft-port-status-1: boot=ok touch=ok gpu3d=partial audio=untested wifi=untested calls=untested sms=untested "
                + "data=untested camera=no return=untested", PortStatusReport.machineLine(a));
        assertEquals(a, PortStatusReport.parseMachineLine(PortStatusReport.machineLine(a)));
        // a missing row, or a word that is none of the four, reads untested
        Map<String, String> odd = new LinkedHashMap<>();
        odd.put("boot", "great");
        odd.put("sms", "ok");
        String line = PortStatusReport.machineLine(odd);
        assertTrue(line, line.startsWith("asoft-port-status-1: boot=untested touch=untested"));
        assertTrue(line, line.contains(" sms=ok "));
        assertEquals(PortStatusReport.allUntested().size(), PortStatusReport.parseMachineLine(line).size());
        assertEquals(PortStatusReport.machineLine(PortStatusReport.allUntested()), PortStatusReport.machineLine(null));
    }

    @Test
    public void aMachineLineThatIsNotExactlyRightDoesNotParse() {
        String good = PortStatusReport.machineLine(PortStatusReport.allUntested());
        assertNotNull(PortStatusReport.parseMachineLine(good));
        for (String bad : new String[] {null, "", "boot=ok", good.replace("boot=untested ", ""), good + " extra=ok", good.replace("sms=", "mms="),
                good.replace("boot=untested", "boot=fine"), good.replace("asoft-port-status-1:", "asoft-port-status-2:"), good + " ",
                good.replace("boot=untested touch=untested", "touch=untested boot=untested")}) {
            assertNull(String.valueOf(bad), PortStatusReport.parseMachineLine(bad));
        }
    }

    @Test
    public void theBodyHasTheTableTheFactsThePortAndExactlyOneMachineLine() {
        PortStatusReport.In in = in();
        in.answers.put("boot", "ok");
        in.answers.put("sms", "partial");
        in.answers.put("return", "no");
        in.note = "sound crackles after a minute";
        String body = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        assertTrue(body, body.contains("| Part | How it went |"));
        assertTrue(body, body.contains("| Boot | Works |"));
        assertTrue(body, body.contains("| SMS | Partly |"));
        assertTrue(body, body.contains("| Back to Android | Does not work |"));
        assertTrue(body, body.contains("| Camera | Did not test |"));
        assertTrue(body, body.contains("Anything else: sound crackles after a minute"));
        assertTrue(body, body.contains("- Phone: SM-S938B (pa3q, SM8750)"));
        assertTrue(body, body.contains("- Android: 17 (SDK 37)"));
        assertTrue(body, body.contains("- App: 0.1.8 (118)"));
        assertTrue(body, body.contains("- Port: samsung/pa3q, tier works, revision 1, came with the app"));
        assertEquals(1, machineLines(body));
        assertTrue(body, body.trim().endsWith(PortStatusReport.machineLine(in.answers)));
        assertEquals("Rooted mode report: SM-S938B", PortStatusReport.title(in.model));
        assertEquals("Rooted mode report: unknown phone", PortStatusReport.title(" "));
    }

    @Test
    public void aPortFromGithubSaysSoWithTheDate() throws Exception {
        String xiaomi = PortFiles.text("device/samsung/e3q/port.toml").replace("e3q", "xuanyuan").replace("SM-S928", "25010PN30")
                .replace("format     = 1\n", "format     = 1\nrevision   = 4\n");
        PortCatalog.useFetched(java.util.Collections.singletonMap("device/xiaomi/xuanyuan/port.toml", xiaomi), 1_800_000_000_000L);
        PortStatusReport.In in = in();
        in.port = RootedDevice.portOf(new RootedDevice.Phone("25010PN30G", "xuanyuan", "SM8650"));
        assertNotNull(in.port);
        assertEquals("xiaomi/xuanyuan, tier partial, revision 4, read from GitHub on 2027-01-15", PortStatusReport.portLine(in.port));
        assertEquals("none", PortStatusReport.portLine(null));
    }

    @Test
    public void theFreeLineIsOneShortCleanLine() {
        assertEquals("a b c", PortStatusReport.cleanNote("  a\n b\tc \r\n"));
        assertEquals("", PortStatusReport.cleanNote(null));
        assertEquals("", PortStatusReport.cleanNote("   "));
        String longNote = new String(new char[500]).replace('\0', 'x');
        assertEquals(PortStatusReport.MAX_NOTE, PortStatusReport.cleanNote(longNote).length());
        // a line cannot add a second machine line
        String sneaky = PortStatusReport.cleanNote("hi\nasoft-port-status-1: boot=ok touch=ok");
        assertFalse(sneaky, sneaky.contains("asoft-port-status-1"));
        PortStatusReport.In in = in();
        in.note = "hi\nasoft-port-status-1: boot=ok touch=ok gpu3d=ok audio=ok wifi=ok calls=ok sms=ok data=ok camera=ok return=ok";
        assertEquals(1, machineLines(PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL)));
    }

    @Test
    public void aLineThatLooksLikeSomethingPersonalIsLeftOut() {
        for (String bad : new String[] {"my serial is R5CX12345", "imei 356938035643809", "call 905551234567", "mac aa:bb:cc:dd:ee:ff",
                "AA-BB-CC-DD-EE-FF is the wifi"}) {
            assertEquals(bad, "", PortStatusReport.cleanNote(bad));
            assertTrue(bad, PortStatusReport.noteLeftOut(bad));
            PortStatusReport.In in = in();
            in.note = bad;
            assertFalse(bad, PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL).contains("Anything else"));
        }
        assertFalse(PortStatusReport.noteLeftOut("sound crackles"));
        assertFalse(PortStatusReport.noteLeftOut("  "));
        assertFalse(PortStatusReport.noteLeftOut(null));
    }

    @Test
    public void theLinkStaysWithinTheLimitAndTheMachineLineAlwaysStays() {
        PortStatusReport.In in = in();
        for (String row : PortFile.STATUS_ROWS) {
            in.answers.put(row, "partial");
        }
        String note = "";
        for (int i = 0; i < 20; i++) {
            note += "wörds with ümlauts & symbols = + / ? # ";
        }
        in.note = note;
        String title = PortStatusReport.title(in.model);
        String full = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        assertTrue(CrashText.issueUrl(CrashReport.REPO, title, full).length() <= CrashReport.MAX_URL);
        assertTrue(full.contains("| Boot | Partly |"));
        // a limit that only the facts and the machine line fit in: the note and the table go, those two stay
        int tight = CrashText.issueUrl(CrashReport.REPO, title, PortStatusReport.body(in, "", false)).length();
        String small = PortStatusReport.fit(CrashReport.REPO, in, tight);
        assertFalse(small, small.contains("| Boot |"));
        assertFalse(small, small.contains("Anything else"));
        assertTrue(small, small.contains("- Port: samsung/pa3q"));
        assertEquals(1, machineLines(small));
        assertEquals(PortStatusReport.machineLine(in.answers), small.trim().substring(small.trim().lastIndexOf("asoft-port-status-1:")));
        // a limit in between: the note is shortened first, the table stays
        int mid = CrashText.issueUrl(CrashReport.REPO, title, PortStatusReport.body(in, "", true)).length() + 30;
        String middle = PortStatusReport.fit(CrashReport.REPO, in, mid);
        assertTrue(middle, middle.contains("| Boot | Partly |"));
        assertTrue(CrashText.issueUrl(CrashReport.REPO, title, middle).length() <= mid);
    }

    @Test
    public void nothingThatTellsOnePhoneFromAnotherIsInTheBody() {
        PortStatusReport.In in = in();
        String body = PortStatusReport.fit(CrashReport.REPO, in, CrashReport.MAX_URL);
        for (String line : body.split("\n")) {
            assertTrue(line, PortFilter.passes(line) || line.startsWith(PortStatusReport.LINE_NAME) || line.startsWith("This comes from"));
        }
        assertTrue(body, PortFilter.passes(PortStatusReport.machineLine(in.answers)));
    }

    @Test
    public void theMenuAndTheQuietLineFollowTheSessions() {
        assertFalse("never started", PortStatusReport.menuEntry(0));
        assertTrue("started once (a failed start too)", PortStatusReport.menuEntry(1_800_000_000L));
        assertFalse(PortStatusReport.quietLine(0, 0, false));
        assertTrue("a session came back", PortStatusReport.quietLine(100, 0, false));
        assertFalse("still open", PortStatusReport.quietLine(100, 0, true));
        assertFalse("reported since", PortStatusReport.quietLine(100, 100, false));
        assertFalse("reported since", PortStatusReport.quietLine(100, 200, false));
        assertTrue("a new session after the report", PortStatusReport.quietLine(300, 200, false));
        assertEquals("Report how it went", PortStatusReport.MENU_ITEM);
    }
}

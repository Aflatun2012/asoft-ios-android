package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.Assume;
import org.junit.Test;

public class TestedPhonesTest {
    /** The seed of devices.json at the repository root, as the app fetches it. */
    static final String SEED = "{\"version\":1,\"devices\":["
            + "{\"soc\":\"SM8750\",\"gpu\":\"Adreno (TM) 830\",\"os\":[\"ios26\",\"ios16\",\"watch\"],\"state\":\"works\",\"phone\":\"Samsung SM-S938B\",\"note\":\"\"},"
            + "{\"soc\":\"\",\"gpu\":\"Mali\",\"os\":[\"ios26\",\"watch\"],\"state\":\"fails\",\"phone\":\"\",\"note\":\"no host memory\"},"
            + "{\"soc\":\"\",\"gpu\":\"PowerVR\",\"os\":[\"ios26\",\"watch\"],\"state\":\"fails\",\"phone\":\"\",\"note\":\"\"},"
            + "{\"soc\":\"\",\"gpu\":\"Xclipse\",\"os\":[\"ios26\",\"watch\"],\"state\":\"fails\",\"phone\":\"\",\"note\":\"\"}]}";

    @Test
    public void normIgnoresCaseTmAndSpaces() {
        assertEquals(TestedPhones.norm("adreno 830"), TestedPhones.norm("Adreno (TM) 830"));
        assertEquals("adreno830", TestedPhones.norm(" ADRENO(TM)  830 "));
        assertEquals("", TestedPhones.norm(null));
    }

    @Test
    public void parsesAGoodFile() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertNotNull(l);
        assertEquals(4, l.size());
        assertEquals("SM8750", l.get(0).soc);
        assertTrue(l.get(0).works);
        assertEquals(3, l.get(0).os.size());
        assertEquals("Samsung SM-S938B", l.get(0).phone);
    }

    @Test
    public void aPartialFileKeepsWhatIsUsableAndIgnoresUnknownFields() {
        String json = "{\"version\":2,\"extra\":{\"a\":[1,2]},\"devices\":["
                + "{\"soc\":\"SM8650\",\"gpu\":\"Adreno 750\",\"state\":\"works\",\"new\":true},"
                + "5, \"x\", {\"soc\":\"\",\"gpu\":\"\",\"state\":\"works\"},"
                + "{\"soc\":\"X1\",\"state\":\"maybe\"},"
                + "{\"gpu\":\"Mali\",\"state\":\"FAILS\",\"os\":[\"iOS26\", 3]}]}";
        List<TestedPhones.Entry> l = TestedPhones.parse(json);
        assertNotNull(l);
        assertEquals(2, l.size());
        assertTrue(l.get(0).os.isEmpty());
        assertEquals("ios26", l.get(1).os.get(0));
        assertEquals(1, l.get(1).os.size());
    }

    @Test
    public void aBrokenFileIsNoList() {
        assertNull(TestedPhones.parse(null));
        assertNull(TestedPhones.parse(""));
        assertNull(TestedPhones.parse("<html>404</html>"));
        assertNull(TestedPhones.parse(SEED.substring(0, SEED.length() - 7)));
        assertNull(TestedPhones.parse("[]"));
        assertNull(TestedPhones.parse("{\"devices\":{}}"));
        assertNull(TestedPhones.parse("{\"devices\":[]} trailing"));
        // an empty list is a list
        assertEquals(0, TestedPhones.parse("{\"devices\":[]}").size());
    }

    @Test
    public void exactRowMatchesIgnoringSpellingOfTheGpu() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "sm8750", "adreno 830", "ios26"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8750", "Adreno (TM) 830", "watch"));
        // a neighbour chip is not that row
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", "Adreno (TM) 750", "ios26"));
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8750", "Adreno (TM) 8300", "ios26"));
    }

    @Test
    public void ios16KeyIsTheSocAlone() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8750", "", "ios16"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8750", "something else", "ios16"));
        // a GPU family row does not speak for iOS 16: it uses no GPU
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "MT6985", "Mali-G720", "ios16"));
    }

    @Test
    public void ios27KeyIsTheSocAloneAndOnlyARowNamingIt() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertTrue(TestedPhones.gpuKey("ios26"));
        assertTrue(TestedPhones.gpuKey("watch"));
        assertFalse(TestedPhones.gpuKey("ios16"));
        assertFalse(TestedPhones.gpuKey("ios27"));
        // the S25's row is about iOS 26, iOS 16 and the watch: iOS 27 is not on it
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8750", "Adreno (TM) 830", "ios27"));
        List<TestedPhones.Entry> with = TestedPhones.parse("{\"devices\":["
                + "{\"soc\":\"SM8750\",\"gpu\":\"Adreno (TM) 830\",\"os\":[\"ios27\"],\"state\":\"works\"},"
                + "{\"soc\":\"\",\"gpu\":\"Adreno\",\"os\":[],\"state\":\"fails\"}]}");
        // a row with the SoC matches whether or not the GPU's name is known (the iOS 26 GPU check need not have run)
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(with, "SM8750", "", "ios27"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(with, "SM8750", "Adreno (TM) 830", "ios27"));
        // a GPU family row has no SoC, and iOS 27's key has no GPU: it does not match
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(with, "SM8650", "Adreno (TM) 750", "ios27"));
        // and the Mali/PowerVR/Xclipse rows of the seed are about iOS 26 and the watch only
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "MT6985", "Mali-G720", "ios27"));
    }

    @Test
    public void familyRowsMatchAnyGpuOfTheFamily() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "MT6985", "Mali-G720 Immortalis", "ios26"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "MT6985", "ARM Mali-G715", "watch"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "GS201", "Imagination PowerVR BXM-8-256", "ios26"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "S5E9945", "Samsung Xclipse 940", "ios26"));
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "MT6985", "", "ios26"));
    }

    @Test
    public void aRowOfOtherGuestsDoesNotCount() {
        List<TestedPhones.Entry> l = TestedPhones.parse(
                "{\"devices\":[{\"soc\":\"SM8650\",\"gpu\":\"Adreno 750\",\"os\":[\"ios16\"],\"state\":\"works\"}]}");
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8650", "", "ios16"));
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", "Adreno 750", "ios26"));
    }

    @Test
    public void unknownSocNeverMatchesASocRow() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "", "Adreno (TM) 830", "ios26"));
    }

    @Test
    public void worksWinsOverFails() {
        List<TestedPhones.Entry> l = TestedPhones.parse("{\"devices\":["
                + "{\"gpu\":\"Mali\",\"state\":\"fails\"},{\"soc\":\"MT1\",\"gpu\":\"Mali-G1\",\"state\":\"works\"}]}");
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "MT1", "Mali-G1", "ios26"));
    }

    /** One "works" row of SM8635, about @os (a JSON array), with @gpu as its GPU name ("" = none). */
    private static List<TestedPhones.Entry> row(String gpu, String os) {
        return TestedPhones.parse("{\"devices\":[{\"soc\":\"SM8635\",\"gpu\":\"" + gpu + "\",\"os\":" + os
                + ",\"state\":\"works\"}]}");
    }

    @Test
    public void gpuNameDropsOnlyALeadingTurnip() {
        assertEquals("adreno735", TestedPhones.gpuName("Turnip Adreno (TM) 735"));
        assertEquals("adreno735", TestedPhones.gpuName("  TURNIP   adreno 735 "));
        assertEquals("adreno735", TestedPhones.gpuName("Adreno (TM) 735"));
        assertEquals("adrenoturnip735", TestedPhones.gpuName("Adreno Turnip 735"));
        // a name that is nothing but the prefix stays what it is: it must not become the empty "unknown GPU"
        assertEquals("turnip", TestedPhones.gpuName("Turnip"));
        assertEquals("", TestedPhones.gpuName(null));
        assertEquals("", TestedPhones.gpuName(""));
        // norm itself keeps the prefix
        assertEquals("turnipadreno735", TestedPhones.norm("Turnip Adreno (TM) 735"));
    }

    @Test
    public void theNameFromTheTurnipLogMatchesItsRow() {
        List<TestedPhones.Entry> l = row("Turnip Adreno (TM) 735", "[\"ios26\",\"watch\"]");
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "ios26"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "watch"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "sm8635", "turnip adreno 735", "ios26"));
        // the row is not about iOS 16
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "ios16"));
    }

    @Test
    public void thePrefixOfARowAndOfThePhoneAreIndependent() {
        String turnip = "Turnip Adreno (TM) 735", plain = "Adreno (TM) 735";
        for (String guest : Arrays.asList("ios26", "watch")) {
            for (String rowGpu : Arrays.asList(turnip, plain)) {
                List<TestedPhones.Entry> l = row(rowGpu, "[]");
                for (String phoneGpu : Arrays.asList(turnip, plain)) {
                    assertEquals(rowGpu + " / " + phoneGpu + " / " + guest, TestedPhones.Verdict.WORKS,
                            TestedPhones.lookup(l, "SM8635", phoneGpu, guest));
                }
            }
        }
        // the seed's row is written without the prefix: a phone on the app's driver is still that row
        List<TestedPhones.Entry> seed = TestedPhones.parse(SEED);
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(seed, "SM8750", "Turnip Adreno (TM) 830", "ios26"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(seed, "SM8750", "Turnip Adreno (TM) 830", "watch"));
    }

    @Test
    public void anotherGpuNumberOrSocDoesNotMatchWhateverThePrefix() {
        for (String rowGpu : Arrays.asList("Turnip Adreno (TM) 735", "Adreno (TM) 735")) {
            List<TestedPhones.Entry> l = row(rowGpu, "[]");
            for (String guest : Arrays.asList("ios26", "watch")) {
                for (String other : Arrays.asList("Adreno (TM) 740", "Turnip Adreno (TM) 740", "Turnip Adreno (TM) 7350",
                        "Turnip Adreno (TM) 73", "Turnip", "Turnip Mali-G78")) {
                    assertEquals(rowGpu + " / " + other + " / " + guest, TestedPhones.Verdict.NONE,
                            TestedPhones.lookup(l, "SM8635", other, guest));
                }
                // the same GPU on another SoC is another phone
                assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", "Turnip Adreno (TM) 735", guest));
                assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", "Adreno (TM) 735", guest));
                // and a phone whose SoC is unknown is none
                assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "", "Turnip Adreno (TM) 735", guest));
            }
        }
    }

    @Test
    public void aRowWithASocAndNoGpuMatchesAnyGpuNamePrefixedOrNot() {
        List<TestedPhones.Entry> l = row("", "[\"ios26\"]");
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "ios26"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", "Adreno (TM) 735", "ios26"));
        assertEquals(TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", "", "ios26"));
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", "Turnip Adreno (TM) 735", "ios26"));
    }

    @Test
    public void familyRowsStillSeeAPrefixedPhoneName() {
        List<TestedPhones.Entry> l = TestedPhones.parse(SEED);
        // an Adreno on the app's driver is in none of the Mali / PowerVR / Xclipse rows
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "ios26"));
        assertEquals(TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8635", "Turnip Adreno (TM) 735", "watch"));
        // a Mali still is, with or without a "Turnip " in front
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "MT6985", "Mali-G78", "ios26"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "MT6985", "Turnip Mali-G78", "ios26"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "GS201", "Imagination PowerVR BXM-8-256", "watch"));
        assertEquals(TestedPhones.Verdict.FAILS, TestedPhones.lookup(l, "S5E9945", "Samsung Xclipse 940", "watch"));
    }

    @Test
    public void ios16KeyIsTheSocWhateverTheGpuString() {
        List<TestedPhones.Entry> l = row("Turnip Adreno (TM) 735", "[\"ios16\"]");
        for (String gpu : Arrays.asList("", "Turnip Adreno (TM) 735", "Adreno (TM) 735", "Adreno (TM) 740",
                "Turnip Adreno (TM) 740", "Mali-G78")) {
            assertEquals(gpu, TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, "SM8635", gpu, "ios16"));
            assertEquals(gpu, TestedPhones.Verdict.NONE, TestedPhones.lookup(l, "SM8650", gpu, "ios16"));
        }
    }

    /** The row's GPU name with a leading "Turnip " added, or removed when it has one. */
    private static String otherSpelling(String gpu) {
        return gpu.regionMatches(true, 0, "Turnip ", 0, 7) ? gpu.substring(7).trim() : "Turnip " + gpu;
    }

    @Test
    public void everyWorksRowOfTheRealFileIsFoundWithAndWithoutThePrefix() throws Exception {
        // the JVM tests run in app/, the file is at the repository root; a checkout without it skips the test
        File f = new File("../devices.json");
        Assume.assumeTrue(f.isFile());
        List<TestedPhones.Entry> l = TestedPhones.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        assertNotNull(l);
        int checked = 0, turnipRows = 0;
        for (TestedPhones.Entry e : l) {
            if (e.gpu.regionMatches(true, 0, "Turnip ", 0, 7)) {
                turnipRows++;
            }
            if (!e.works || e.soc.isEmpty() || e.gpu.isEmpty()) {
                continue;
            }
            List<String> guests = e.os.isEmpty() ? Arrays.asList("ios26", "ios16", "watch") : e.os;
            for (String guest : guests) {
                String what = e.soc + " / " + e.gpu + " / " + guest;
                assertEquals(what, TestedPhones.Verdict.WORKS, TestedPhones.lookup(l, e.soc, e.gpu, guest));
                assertEquals(what + " (other spelling)", TestedPhones.Verdict.WORKS,
                        TestedPhones.lookup(l, e.soc, otherSpelling(e.gpu), guest));
                checked++;
            }
        }
        assertTrue("no row with a \"Turnip \" GPU in devices.json", turnipRows > 0);
        assertTrue(checked > 0);
    }
}

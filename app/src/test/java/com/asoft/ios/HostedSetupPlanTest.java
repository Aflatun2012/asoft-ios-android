package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/** setup/hosted27.json as the real file pins it, and what the reader refuses when a pin is mistyped. */
public class HostedSetupPlanTest {
    /** JUnit's working directory is the app/ module folder. */
    private static final File PINS = new File("../setup/hosted27.json");

    private static String text() throws IOException {
        return new String(Files.readAllBytes(PINS.toPath()), StandardCharsets.UTF_8);
    }

    /** @text with the first occurrence of @from replaced; the test fails when there is none, so no check is vacuous. */
    private static String first(String text, String from, String to) {
        assertTrue("the pins have no " + from, text.contains(from));
        return text.replaceFirst(Pattern.quote(from), Matcher.quoteReplacement(to));
    }

    private static String second(String text, String from, String to) {
        int at = text.indexOf(from), again = text.indexOf(from, at + 1);
        assertTrue("the pins have no second " + from, at >= 0 && again > at);
        return text.substring(0, again) + to + text.substring(again + from.length());
    }

    private static String last(String text, String from, String to) {
        int at = text.lastIndexOf(from);
        assertTrue("the pins have no " + from, at >= 0);
        return text.substring(0, at) + to + text.substring(at + from.length());
    }

    private static void refused(String json, String message) {
        IOException e = assertThrows(IOException.class, () -> HostedSetupPlan.parse(json));
        assertTrue(e.getMessage(), e.getMessage().contains(message));
    }

    @Test
    public void theRealPinsAreRead() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.load(PINS);
        assertEquals(13, p.members.size());
        assertEquals(9, p.files.size());
        assertEquals("ios-27.0.1-24A446-iPhone18-2", p.id);
        assertEquals("27.0.1", p.version);
        assertEquals("24A446", p.build);
        assertEquals("iPhone18,2", p.device);
        assertEquals("iOS 27.0.1 (24A446) for iPhone18,2", p.title());
        assertEquals(1048576, p.chunk);
        assertTrue(p.url, p.url.startsWith("https://updates.cdn-apple.com/") && p.url.endsWith("_Restore.ipsw"));
        assertEquals(12708916186L, p.ipswBytes);
        assertEquals(10359930880L, p.file("os.img").size);
        assertEquals(6157238272L, p.file("systemos.img").size);
        assertEquals(16777216L, p.file("app.img").size);
        assertEquals(316192L, p.file("os.img").hashes.size);
        // what the phone downloads: the zip sizes of the deflated members, the stored sizes of the AEA images
        assertEquals(11373922795L, p.downloadBytes());
        assertTrue(p.downloadBytes() < p.ipswBytes);
    }

    @Test
    public void theNineFilesAndTheirMembers() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.load(PINS);
        List<String> to = new ArrayList<>();
        for (HostedSetupPlan.Member m : p.members) {
            if (m.to != null) {
                to.add(m.to);
            }
        }
        assertEquals(Arrays.asList("os.img", "systemos.img", "app.img", "trust/static.trustcache", "trust/system.trustcache",
                "trust/app.trustcache", "trust/os.root_hash", "trust/system.root_hash", "trust/app.root_hash"), to);
        for (String path : to) {
            assertNotNull(path, p.memberFor(path));
            assertNotNull(path, p.file(path));
            assertEquals(p.memberFor(path).role, p.file(path).role);
        }
        assertNull(p.memberFor("kernel.kc"));
        assertNull(p.file("kernel.kc"));
        HostedSetupPlan.Member m = p.memberFor("trust/os.root_hash");
        assertEquals("Firmware/043-69487-662.dmg.aea.root_hash", m.name);
        assertEquals("043-69487-662.dmg.aea.root_hash", m.leaf());
        assertEquals("SHA-384", m.algorithm());
        assertEquals(96, m.digest().length());
        assertEquals("d6a0a8de", m.crc32);
        assertEquals(8, m.method);
        assertEquals(140, m.zipBytes);
        assertEquals(140, m.downloadBytes());
    }

    @Test
    public void theTwoAeaImagesAndTheFourInputs() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.load(PINS);
        List<String> aea = new ArrayList<>(), inputs = new ArrayList<>();
        for (HostedSetupPlan.Member m : p.members) {
            if (m.aea) {
                aea.add(m.leaf());
                assertEquals(0, m.method);
                assertEquals(0, m.zipBytes);
                assertNull(m.digest());
                assertEquals(m.bytes, m.downloadBytes());
            }
            if (m.input) {
                inputs.add(m.leaf());
                assertNull(m.to);
            }
        }
        assertEquals(Arrays.asList("043-69487-662.dmg.aea", "043-70037-715.dmg.aea"), aea);
        assertEquals(Arrays.asList("kernelcache.release.v54", "DeviceTree.v54ap.im4p", "BuildManifest.plist", "Restore.plist"), inputs);
        assertEquals("SHA-256", p.memberByRole("buildmanifest").algorithm());
        assertEquals("SHA-256", p.memberByRole("restore").algorithm());
        List<String> images = new ArrayList<>();
        for (HostedSetupPlan.FileSpec f : p.images()) {
            images.add(f.path);
            assertEquals(f.path + ".hashes", f.hashes.path);
            assertEquals(HostedHashList.listSize(f.size, p.chunk), f.hashes.size);
        }
        assertEquals(Arrays.asList("os.img", "systemos.img", "app.img"), images);
    }

    @Test
    public void upperCaseHexIsTakenAndKeptLowerCase() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.parse(first(text(), "\"crc32\": \"7ceca2a1\"", "\"crc32\": \"7CECA2A1\""));
        assertEquals("7ceca2a1", p.memberByRole("os").crc32);
    }

    // -- what is refused -------------------------------------------------------------------------------------

    @Test
    public void badHexIsRefused() throws IOException {
        refused(first(text(), "\"crc32\": \"7ceca2a1\"", "\"crc32\": \"7ceca2a\""), "\"crc32\" is not 8 hex digits");
        refused(first(text(), "\"crc32\": \"7ceca2a1\"", "\"crc32\": \"7ceca2ag\""), "\"crc32\" is not 8 hex digits");
        // a SHA-384 one digit short, a SHA-256 of a file with a non-hex digit
        refused(first(text(), "\"sha384\": \"0b2e502d", "\"sha384\": \"0b2e50d"), "\"sha384\" is not 96 hex digits");
        refused(first(text(), "\"sha256\": \"37f1a44e", "\"sha256\": \"37f1a44z"), "\"sha256\" is not 64 hex digits");
        // digits of another script are no hex digits either
        refused(first(text(), "\"crc32\": \"7ceca2a1\"", "\"crc32\": \"7ceca2١١\""), "\"crc32\" is not 8 hex digits");
    }

    @Test
    public void unsafePathsAreRefused() throws IOException {
        refused(first(text(), "\"to\": \"os.img\"", "\"to\": \"../os.img\""), "is not a safe relative path");
        refused(first(text(), "\"to\": \"trust/app.trustcache\"", "\"to\": \"/trust/app.trustcache\""), "is not a safe relative path");
        refused(first(text(), "\"to\": \"trust/app.trustcache\"", "\"to\": \"trust\\\\app.trustcache\""), "is not a safe relative path");
        refused(last(text(), "\"path\": \"trust/app.trustcache\"", "\"path\": \"trust//app.trustcache\""), "is not a safe relative path");
        refused(last(text(), "\"path\": \"os.img.hashes\"", "\"path\": \"./os.img.hashes\""), "is not a safe relative path");
        refused(first(text(), "\"name\": \"BuildManifest.plist\"", "\"name\": \"a/../BuildManifest.plist\""), "is not a safe relative path");
    }

    @Test
    public void aMissingOrRepeatedRoleIsRefused() throws IOException {
        refused(first(text(), "\"role\": \"os\",", ""), "has no \"role\"");
        refused(first(text(), "\"role\": \"systemos\",", "\"role\": \"os\","), "two members have the role os");
    }

    @Test
    public void everyMemberNeedsAFileAndEveryFileAMember() throws IOException {
        refused(first(text(), "\"to\": \"trust/app.root_hash\"", "\"to\": \"trust/other.root_hash\""), "has no entry in \"files\"");
        refused(last(text(), "\"path\": \"trust/app.root_hash\"", "\"path\": \"trust/zzz.root_hash\""), "has no entry in \"files\"");
        // a file nothing makes: take its member's "to" away and make it an input
        refused(first(text(), "\"to\": \"trust/app.root_hash\"", "\"input\": true"), "no member makes trust/app.root_hash");
    }

    @Test
    public void aFileAndItsMemberHaveToAgree() throws IOException {
        refused(last(text(), "\"role\": \"roothash-app\"", "\"role\": \"roothash-other\""), "has the role roothash-other");
        refused(first(text(), "\"size\": 863,", "\"size\": 864,"), "is pinned at 864 bytes, its member");
    }

    @Test
    public void aMemberNeedsItsDigestAndItsAeaFlag() throws IOException {
        String t = text();
        String sha = "\"sha384\": \"0b2e502deac6702e00d31d7b625b02cb59b8076ee8a7731220488ba5f4ad7619f7cccfd24193b0962abf3eaad56cdc90\",";
        refused(first(t, sha, ""), "has neither sha384 nor sha256");
        refused(first(t, "\"aea\": true,", ""), "is an .aea file without aea:true");
        // the second AEA member (systemos) alone
        refused(second(t, "\"aea\": true,", ""), "043-70037-715.dmg.aea is an .aea file without aea:true");
    }

    @Test
    public void aMemberGoesToTheSetOrIsAnInputNotBothAndNotNeither() throws IOException {
        refused(first(text(), "\"to\": \"os.img\"", "\"to\": \"os.img\", \"input\": true"), "not both and not neither");
        refused(first(text(), "\"to\": \"trust/app.trustcache\"", "\"component\": \"x\""), "not both and not neither");
    }

    @Test
    public void zipSizesAndMethodsHaveToFit() throws IOException {
        refused(first(text(), "\"zipBytes\": 8955771,", ""), "is deflated and has no zipBytes");
        refused(first(text(), "\"method\": 0,", "\"method\": 9,"), "neither stored (0) nor deflated (8)");
        refused(first(text(), "\"method\": 0,", "\"method\": 0, \"zipBytes\": 5,"), "is stored and has zipBytes");
    }

    @Test
    public void theChunkAndTheHashListPinsHaveToFit() throws IOException {
        refused(first(text(), "\"chunk\": 1048576", "\"chunk\": 4096"), "chunk is not 1048576");
        refused(first(text(), "\"size\": 316192", "\"size\": 316193"), "its hash list is pinned at 316193 bytes");
        refused(last(text(), "\"path\": \"os.img.hashes\"", "\"path\": \"os.hashes\""), "its hash list is called os.hashes");
        refused(first(text(), "\"size\": 10359930880,", "\"size\": 10359930881,"), "its hash list is pinned at 316192 bytes");
    }

    @Test
    public void theImagesNeedTheirHashListPins() throws IOException {
        // the app image's list pin cut out whole
        String t = text();
        int from = t.indexOf("\"hashes\": {", t.indexOf("\"path\": \"app.img\","));
        int to = t.indexOf("}", from) + 1;
        assertTrue(from > 0);
        refused(t.substring(0, from) + "\"x\": 1" + t.substring(to), "app.img is an image and has no hash list pin");
    }

    @Test
    public void notJsonOrAnotherFormatIsRefused() throws IOException {
        refused("", "not a JSON object");
        refused("{", "not a JSON object");
        refused("[]", "not a JSON object");
        refused(first(text(), "\"format\": 1", "\"format\": 2"), "format 2");
        refused(first(text(), "\"url\": \"https://", "\"url\": \"ftp://"), "not an http(s) address");
        refused(first(text(), "\"bytes\": 12708916186", "\"bytes\": 1.5"), "not a whole number");
        assertThrows(IOException.class, () -> HostedSetupPlan.load(new File("../setup/no-such-plan.json")));
    }

    // -- the K2 blocks: manifest, seed, kit, files[].entry ---------------------------------------------------

    /** The real pins as a tree MiniJson made (mutable), for the tests that change one value. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> doc() throws IOException {
        return (Map<String, Object>) MiniJson.parse(text());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> block(Map<String, Object> d, String key) {
        return (Map<String, Object>) d.get(key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> file(Map<String, Object> d, String path) {
        for (Object o : (List<Object>) d.get("files")) {
            if (path.equals(((Map<String, Object>) o).get("path"))) {
                return (Map<String, Object>) o;
            }
        }
        throw new IllegalArgumentException(path);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> kitFile(Map<String, Object> d, String path) {
        for (Object o : (List<Object>) block(d, "kit").get("files")) {
            if (path.equals(((Map<String, Object>) o).get("path"))) {
                return (Map<String, Object>) o;
            }
        }
        throw new IllegalArgumentException(path);
    }

    /** The pins after @change, as the reader sees them: an IOException whose message has @message. */
    private static void refusedAfter(Consumer<Map<String, Object>> change, String message) throws IOException {
        Map<String, Object> d = doc();
        change.accept(d);
        refused(HostedManifest.dumps(d), message);
    }

    @Test
    public void theK2BlocksAreRead() throws IOException {
        HostedSetupPlan p = HostedSetupPlan.load(PINS);
        HostedSetupPlan.ManifestPins m = p.needManifest();
        assertEquals("data.seed", m.dataSeed);
        assertEquals("kernel.kc", m.kernel);
        assertEquals("userland/image-hook", m.hook);
        assertEquals("808e7c5f327aef803128822e77ebbe8cdf0aa0610baddd75ff25185ee1580de6", m.hookSha256);
        // what the reference manifest says (the OneiOS working tree it was made from was not clean)
        assertEquals("c2d281a69b14915bc153c54b5120e30de7526a9d", m.commit);
        assertTrue(m.dirty);
        assertEquals("oneios-image", m.head.get("name"));
        assertEquals(Arrays.asList("format", "name", "id", "os", "version", "build", "device", "board", "arch", "chip_id", "board_id", "profile",
                "source", "stage", "chunk", "data", "kernel"), new ArrayList<>(m.head.keySet()));

        HostedSetupPlan.Seed s = p.needSeed();
        assertEquals(1790621655L, s.epoch);
        assertEquals(3, s.scale);
        assertEquals(20798L, s.entries);
        assertEquals("--no-awake", s.roottweakArgs);

        HostedSetupPlan.Kit k = p.needKit();
        // a release asset of the app's own repository, under a tag that ends in the tar's own SHA-256: a changed kit is a new address
        assertEquals(HostedK2Fixture.releaseUrl("hosted27-kit-24A446.tar", k.sha256), k.url);
        assertEquals("https://github.com/alpersamur3/asoft-ios-android/releases/download/hosted27-kit-24A446-d7368375/hosted27-kit-24A446.tar", k.url);
        assertEquals(36853760L, k.size);
        assertEquals(25, k.files.size());
        assertEquals(m.hookSha256, k.file(HostedSetupPlan.HOOK_IN_KIT).sha256);
        assertNotNull(k.file("bin/NativeAdrenoMetal.bundle/oneios-target"));

        for (HostedSetupPlan.FileSpec f : p.files) {
            assertNotNull(f.path, f.entry);
            // role is the file's own pin; the entry holds what comes after it
            assertFalse(f.path, f.entry.containsKey("role"));
        }
        assertEquals("apfs-raw", p.file("os.img").entry.get("format"));
        assertEquals("root-hash", p.file("trust/os.root_hash").entry.get("format"));
    }

    @Test
    public void aPlanWithoutTheK2BlocksStillReadsAndSaysSoWhenAskedForThem() throws IOException {
        Map<String, Object> d = doc();
        d.remove("manifest");
        d.remove("seed");
        d.remove("kit");
        HostedSetupPlan p = HostedSetupPlan.parse(HostedManifest.dumps(d));
        assertEquals(9, p.files.size());
        assertNull(p.manifest);
        assertNull(p.seed);
        assertNull(p.kit);
        assertTrue(assertThrows(IOException.class, p::needManifest).getMessage().contains("no \"manifest\" block"));
        assertTrue(assertThrows(IOException.class, p::needSeed).getMessage().contains("no \"seed\" block"));
        assertTrue(assertThrows(IOException.class, p::needKit).getMessage().contains("no \"kit\" block"));
    }

    @Test
    public void theManifestBlockMustAgreeWithThePlanAndKeepManifestJsonsOrder() throws IOException {
        refusedAfter(d -> block(d, "manifest").put("id", "other"), "says id \"other\"");
        refusedAfter(d -> block(d, "manifest").put("build", "24A447"), "says build \"24A447\"");
        refusedAfter(d -> block(block(d, "manifest"), "source").put("ipsw_size", 1.0), "is not the IPSW");
        refusedAfter(d -> block(block(d, "manifest"), "source").put("ipsw_url", "https://example.invalid/x.ipsw"), "is not the IPSW");
        refusedAfter(d -> {
            Map<String, Object> m = block(d, "manifest");
            Object kernel = m.remove("kernel");
            m.put("kernel", kernel);
        }, "must have exactly the keys");
        refusedAfter(d -> block(d, "manifest").remove("tweaks"), "must have exactly the keys");
        refusedAfter(d -> block(d, "manifest").put("name", "other-image"), "name must be oneios-image");
        refusedAfter(d -> block(d, "manifest").put("chunk", 4096.0), "chunk is not 1048576");
    }

    @Test
    public void theManifestBlocksConstantsAreChecked() throws IOException {
        refusedAfter(d -> block(block(d, "manifest"), "data").put("store_gib", 0.0), "store_gib 0 is not between 1 and 4096");
        refusedAfter(d -> block(block(d, "manifest"), "data").put("volume_uuid", "1B7DB2B7"), "volume_uuid is not a uuid");
        refusedAfter(d -> block(block(d, "manifest"), "data").put("case_sensitive", "yes"), "case_sensitive is not true or false");
        refusedAfter(d -> block(block(d, "manifest"), "data").put("seed", "data seed"), "is not a path xnuhost accepts");
        refusedAfter(d -> block(d, "manifest").put("kernel", "../kernel.kc"), "is not a path xnuhost accepts");
        refusedAfter(d -> block(block(d, "manifest"), "tweaks").put("hook_sha256", "808e"), "\"hook_sha256\" is not 64 hex digits");
        refusedAfter(d -> block(block(d, "manifest"), "tweaks").put("commit", "c2d281a"), "\"commit\" is not 40 hex digits");
        refusedAfter(d -> block(block(d, "manifest"), "tweaks").put("dirty", "true"), "tweaks.dirty is not true or false");
        refusedAfter(d -> block(block(d, "manifest"), "profile").put("sha256", "00"), "\"sha256\" is not 64 hex digits");
    }

    @Test
    public void everyFileNeedsItsManifestEntry() throws IOException {
        refusedAfter(d -> file(d, "trust/os.root_hash").remove("entry"), "file trust/os.root_hash has no \"entry\"");
        refusedAfter(d -> block(file(d, "trust/os.root_hash"), "entry").put("role", "roothash-os"), "has \"role\"");
        refusedAfter(d -> block(file(d, "os.img"), "entry").put("size", 1.0), "has \"size\"");
        refusedAfter(d -> block(file(d, "os.img"), "entry").put("hashes", "os.hashes"), "names the hash list \"os.hashes\"");
        refusedAfter(d -> block(file(d, "os.img"), "entry").remove("apfs"), "\"apfs\" is not an object");
        refusedAfter(d -> block(file(d, "trust/os.root_hash"), "entry").put("apfs", new LinkedHashMap<String, Object>()), "no hash list pin");
        refusedAfter(d -> block(file(d, "os.img"), "entry").remove("format"), "has no \"format\"");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void theNamesALaterStepMakesAreNotForTheFilesOfThisOne() throws IOException {
        // the file's member goes to the same place, so only the name itself is wrong
        refusedAfter(d -> {
            file(d, "trust/os.root_hash").put("path", "data.seed");
            for (Object m : (List<?>) block(d, "source").get("members")) {
                if ("trust/os.root_hash".equals(((Map<?, ?>) m).get("to"))) {
                    ((Map<String, Object>) m).put("to", "data.seed");
                }
            }
        }, "a name that a later step makes");
    }

    @Test
    public void theSeedBlockOnlyTakesWhatTheJobScriptKnows() throws IOException {
        refusedAfter(d -> block(d, "seed").put("scale", 4.0), "scale 4 is not 2 or 3");
        refusedAfter(d -> block(d, "seed").put("roottweakArgs", "--no-awake --plain-keybag"), "roottweakArgs must be");
        refusedAfter(d -> block(d, "seed").remove("roottweakArgs"), "roottweakArgs must be");
        refusedAfter(d -> block(d, "seed").put("entries", 0.0), "no epoch or no entries");
        refusedAfter(d -> block(d, "seed").put("epoch", "now"), "no number \"epoch\"");
        // the empty argument line is the PC original's (awake on) and is allowed
        Map<String, Object> d = doc();
        block(d, "seed").put("roottweakArgs", "");
        assertEquals("", HostedSetupPlan.parse(HostedManifest.dumps(d)).needSeed().roottweakArgs);
    }

    @Test
    public void theKitBlockIsCheckedPinByPin() throws IOException {
        refusedAfter(d -> block(d, "kit").put("url", "ftp://example.invalid/kit.tar"), "not an http(s) address");
        refusedAfter(d -> block(d, "kit").put("size", 0.0), "has no size");
        refusedAfter(d -> block(d, "kit").put("sha256", "abc"), "\"sha256\" is not 64 hex digits");
        refusedAfter(d -> block(d, "kit").put("files", new ArrayList<>()), "not a list with something in it");
        refusedAfter(d -> kitFile(d, "bin/helpers/dash").put("path", "bin/helpers/dropbear"), "is listed twice");
        refusedAfter(d -> kitFile(d, "bin/helpers/dash").put("path", "../dash"), "is not a safe relative path");
        refusedAfter(d -> kitFile(d, "bin/helpers/dash").put("sha256", "00"), "\"sha256\" is not 64 hex digits");
        refusedAfter(d -> kitFile(d, "bin/helpers/dash").put("size", -1.0), "not a whole number");
        refusedAfter(d -> kitFile(d, "bin/helpers/dropbear").put("path", "bin/helpers/dash/inner"), "is a file and a folder");
        StringBuilder longName = new StringBuilder("bin/");
        while (longName.length() < 97) {
            longName.append('x');
        }
        refusedAfter(d -> kitFile(d, "bin/helpers/dash").put("path", longName.toString()), "longer than 96 bytes");
    }

    @Test
    public void theKitsHookIsTheOneTheManifestNames() throws IOException {
        String wrong = "00" + "808e7c5f327aef803128822e77ebbe8cdf0aa0610baddd75ff25185ee1580de6".substring(2);
        refusedAfter(d -> kitFile(d, HostedSetupPlan.HOOK_IN_KIT).put("sha256", wrong), "is not the hook the manifest's tweaks.hook_sha256 names");
        refusedAfter(d -> kitFile(d, HostedSetupPlan.HOOK_IN_KIT).put("path", "oneios/userland/other-hook"), "is not the hook the manifest's");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> expects(Map<String, Object> d) {
        return (List<Object>) block(d, "seed").get("expect");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> expect(Map<String, Object> d, int i) {
        return (Map<String, Object>) expects(d).get(i);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> overlay(Map<String, Object> d, int i) {
        return (List<Object>) expect(d, i).get("overlay");
    }

    @Test
    public void theSeedBlockPinsWhatTheJobGivesForEachArguments() throws IOException {
        HostedSetupPlan.Seed s = HostedSetupPlan.load(PINS).needSeed();
        assertEquals(2, s.expect.size());
        HostedSetupPlan.Expect awake = s.expectFor("");
        HostedSetupPlan.Expect no = s.expectFor("--no-awake");
        assertEquals("ab750c150ec4eddebaab9bfaec80f4bf8ab43ec72508feadb2fc95d7d982a10e", awake.seedSha256);
        assertEquals("28cf4d4cc8b1d55f0a47ff71daeb20d6dd42726556b9d6f742f08aeda0357e25", no.seedSha256);
        assertEquals(1268551680L, awake.seedBytes);
        assertEquals(1268551680L, no.seedBytes);
        assertEquals(7, awake.overlay.size());
        assertEquals(7, no.overlay.size());
        // what the awake keys change: the report, its text and the manifest of tweaks (and nothing else of the overlay)
        for (HostedSetupPlan.KitFile f : no.overlay) {
            HostedSetupPlan.KitFile a = null;
            for (HostedSetupPlan.KitFile x : awake.overlay) {
                if (x.path.equals(f.path)) {
                    a = x;
                }
            }
            assertNotNull(f.path, a);
            boolean same = a.size == f.size && a.sha256.equals(f.sha256);
            boolean changes = f.path.endsWith("/report.json") || f.path.endsWith("/report.txt") || f.path.endsWith("/tweaks.manifest.json");
            assertEquals(f.path, !changes, same);
        }
        assertEquals(5398L, fileOf(no, "overlay/userland/report.json").size);
        assertEquals(2919L, fileOf(no, "overlay/userland/report.txt").size);
        assertEquals(5399L, fileOf(awake, "overlay/userland/report.json").size);
        assertEquals("f916ca688219e3240fdf9aee0ab4140b32aa628665a43a3bd30ac90dd99c3200", fileOf(no, "overlay/userland/xnuhost.conf").sha256);
        assertNull(s.expectFor("--other"));
    }

    private static HostedSetupPlan.KitFile fileOf(HostedSetupPlan.Expect x, String path) {
        for (HostedSetupPlan.KitFile f : x.overlay) {
            if (f.path.equals(path)) {
                return f;
            }
        }
        throw new IllegalArgumentException(path);
    }

    @Test
    public void theExpectListIsOptional() throws IOException {
        Map<String, Object> d = doc();
        block(d, "seed").remove("expect");
        HostedSetupPlan.Seed s = HostedSetupPlan.parse(HostedManifest.dumps(d)).needSeed();
        assertEquals(0, s.expect.size());
        assertNull(s.expectFor("--no-awake"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void theExpectListIsCheckedEntryByEntry() throws IOException {
        refusedAfter(d -> expect(d, 0).put("roottweakArgs", "--plain-keybag"), "roottweakArgs that is not");
        refusedAfter(d -> expect(d, 1).put("roottweakArgs", ""), "seed.expect for \"\" is listed twice");
        refusedAfter(d -> expect(d, 0).put("seedSha256", "d9daf052"), "\"seedSha256\" is not 64 hex digits");
        refusedAfter(d -> expect(d, 0).put("seedBytes", 0.0), "has no seedBytes");
        refusedAfter(d -> expect(d, 0).put("seedBytes", 1.5), "not a whole number");
        refusedAfter(d -> expect(d, 0).put("overlay", new ArrayList<>()), "not a list with something in it");
        refusedAfter(d -> ((Map<String, Object>) overlay(d, 0).get(0)).put("path", "trust/os.root_hash"), "is not under overlay/");
        refusedAfter(d -> ((Map<String, Object>) overlay(d, 0).get(0)).put("path", "overlay/../x"), "is not a safe relative path");
        refusedAfter(d -> ((Map<String, Object>) overlay(d, 0).get(1)).put("path", ((Map<String, Object>) overlay(d, 0).get(0)).get("path")),
                "is listed twice");
        refusedAfter(d -> ((Map<String, Object>) overlay(d, 0).get(0)).put("sha256", "00"), "\"sha256\" is not 64 hex digits");
        refusedAfter(d -> ((Map<String, Object>) overlay(d, 0).get(0)).put("size", -1.0), "not a whole number");
        refusedAfter(d -> block(d, "seed").put("expect", "none"), "not a list with something in it");
    }
}

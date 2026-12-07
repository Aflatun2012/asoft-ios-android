package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.Test;

/**
 * The "kernelKit" block of setup/hosted27.json (HostedSetupPlan.KernelKit): the real pins read and what they are, and the checks
 * that catch a mistyped pin on the first read, as the kit's and the seed's blocks have.
 */
public class HostedKernelKitPlanTest {
    private static final File PINS = HostedK2Fixture.PINS;

    private static Map<String, Object> kernelKit(Map<String, Object> d) {
        return HostedK2Fixture.block(d, "kernelKit");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> files(Map<String, Object> d) {
        return (List<Object>) kernelKit(d).get("files");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> kitFile(Map<String, Object> d, String path) {
        for (Object o : files(d)) {
            if (path.equals(((Map<String, Object>) o).get("path"))) {
                return (Map<String, Object>) o;
            }
        }
        throw new IllegalArgumentException(path);
    }

    private static void refusedAfter(Consumer<Map<String, Object>> change, String message) throws IOException {
        Map<String, Object> d = HostedK2Fixture.tree();
        change.accept(d);
        IOException e = assertThrows(IOException.class, () -> HostedSetupPlan.parse(HostedManifest.dumps(d)));
        assertTrue(e.getMessage(), e.getMessage().contains(message));
        assertTrue(e.getMessage(), e.getMessage().startsWith("hosted27.json: "));
    }

    // -- the real pins --------------------------------------------------------------------------------------

    @Test
    public void theRealPinsHaveTheKernelKitAndWhatTheJobGaveWhenItWasMade() throws IOException {
        HostedSetupPlan.KernelKit k = HostedSetupPlan.load(PINS).needKernelKit();
        // the tar, as a release asset like the helper kit's: the tag ends in the tar's own SHA-256, so a changed kit is a new address
        assertEquals(HostedK2Fixture.releaseUrl("hosted27-kernel-kit-24A446.tar", k.kit.sha256), k.kit.url);
        assertEquals("https://github.com/alpersamur3/asoft-ios-android/releases/download/hosted27-kernel-kit-24A446-0e532689/hosted27-kernel-kit-24A446.tar",
                k.kit.url);
        assertEquals(39618560L, k.kit.size);
        assertEquals("0e53268934c33ad4490c191145e43e6ea717ec5eaffd01003ba0c8c920721aa7", k.kit.sha256);
        assertEquals(13, k.kit.files.size());
        assertEquals(24487144L, k.kit.file("kernel/xnu.macho").size);
        assertEquals("842ec0e1538d1c8bedff983130d649d6ce6028b2078015d9922a893642492e74", k.kit.file("kernel/xnu.macho").sha256);
        assertEquals(13775768L, k.kit.file("bin/oneios-tool").size);
        // Apple's kernelcache as the IPSW has it (an IM4P) and what it decodes to
        assertEquals("kernelcache.release.v54", k.member);
        assertEquals("kernelcache", HostedSetupPlan.load(PINS).memberByRole("kernelcache").role);
        assertEquals("349c4692a6a85df0d396681f28d2d48dc04b95c6d60df0f94d84501e3d0c57e3", k.decodedSha256);
        // the files the helper VM made on the PC (out\kernel.kc and its list), and the audit's line (kwork/kernel.kc.binds.summary)
        assertEquals(93683712L, k.kernel.size);
        assertEquals("f07c69e521e42016ae804b25f81013ecb6c6e7567390f0b4f7a45f41409f013d", k.kernel.sha256);
        assertEquals(2912L, k.hashes.size);
        assertEquals("9cfbe14a07ea50d18792f014c68465a1f8e9e1add9007c7f8575d3fcd4922d81", k.hashes.sha256);
        assertEquals(HostedHashList.listSize(k.kernel.size, HostedSetupPlan.CHUNK), k.hashes.size);
        assertEquals(47L, k.summary.size);
        assertEquals("029a631cc26728da09f43d745219970c40808acbd441d4eea846f8fb609f6a4f", k.summary.sha256);
        assertEquals("kernel.kc", k.kernel.path);
        assertEquals("kernel.kc.hashes", k.hashes.path);
    }

    @Test
    public void theKitHasEveryFileTheJobScriptStartsWith() throws IOException {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        for (String need : HostedSetupPlan.kernelKitRequired(plan.build)) {
            assertNotNull(need, plan.needKernelKit().kit.file(need));
        }
        // and the script names each of them
        String script = new String(java.nio.file.Files.readAllBytes(new File("../setup/phone/jobs/hosted27-kernel.sh").toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(script.contains("bin/oneios-tool"));
        assertTrue(script.contains("kernel/xnu.macho"));
        assertTrue(script.contains("oneios/external/XnuPrelink/fileset_match.py"));
        assertTrue(script.contains("pairs-$BUILD.json"));
    }

    @Test
    public void theKernelKitIsAnotherTarThanTheHelperKit() throws IOException {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        assertTrue(!plan.kit.url.equals(plan.kernelKit.kit.url));
        assertTrue(!plan.kit.sha256.equals(plan.kernelKit.kit.sha256));
        // none of the kernel kit's files is the hook, which the manifest's tweaks.hook_sha256 names for the helper kit alone
        assertNull(plan.kernelKit.kit.file(HostedSetupPlan.HOOK_IN_KIT));
    }

    @Test
    public void aPlanWithoutTheBlockStillReadsAndSaysSoWhenAskedForIt() throws IOException {
        Map<String, Object> d = HostedK2Fixture.tree();
        d.remove("kernelKit");
        HostedSetupPlan plan = HostedSetupPlan.parse(HostedManifest.dumps(d));
        assertNull(plan.kernelKit);
        IOException e = assertThrows(IOException.class, plan::needKernelKit);
        assertTrue(e.getMessage(), e.getMessage().contains("no \"kernelKit\" block"));
        // the K2 blocks are untouched
        assertNotNull(plan.needKit());
        assertNotNull(plan.needSeed());
    }

    @Test
    public void theHelperKitsMessagesAreWhatTheyWere() throws IOException {
        refusedAfter(d -> {
            Map<String, Object> f = HostedK2Fixture.block(d, "kit");
            @SuppressWarnings("unchecked")
            List<Object> l = (List<Object>) f.get("files");
            @SuppressWarnings("unchecked")
            Map<String, Object> first = (Map<String, Object>) l.get(0);
            first.put("path", "bin/" + new String(new char[100]).replace('\0', 'x'));
        }, "kit file bin/");
        refusedAfter(d -> HostedK2Fixture.block(d, "kit").put("url", "ftp://x/kit.tar"), "\"kit\"'s url");
    }

    // -- what is refused ------------------------------------------------------------------------------------

    @Test
    public void theKitsOwnCheckAppliesToTheKernelKitToo() throws IOException {
        refusedAfter(d -> kernelKit(d).put("url", "ftp://x/kernel.tar"), "\"kernelKit\"'s url");
        refusedAfter(d -> kernelKit(d).put("size", 0.0), "\"kernelKit\" has no size");
        refusedAfter(d -> kernelKit(d).put("sha256", "6ce991c2"), "\"sha256\" is not 64 hex digits");
        refusedAfter(d -> kitFile(d, "kernel/xnu.macho").put("sha256", "00"), "kernel kit file kernel/xnu.macho: \"sha256\" is not 64 hex digits");
        refusedAfter(d -> kitFile(d, "kernel/xnu.macho").put("path", "../xnu.macho"), "is not a safe relative path");
        refusedAfter(d -> kitFile(d, "kernel/xnu.macho").put("path", "bin/oneios-tool"), "kernel kit file bin/oneios-tool is listed twice");
        refusedAfter(d -> kitFile(d, "kernel/xnu.macho").put("path", "k/" + new String(new char[100]).replace('\0', 'x')),
                "has a name longer than 96 bytes");
        refusedAfter(d -> kernelKit(d).put("files", new ArrayList<>()), "\"kernelKit.files\" is not a list with something in it");
        refusedAfter(d -> kitFile(d, "kernel/xnu.macho").put("path", "bin/oneios-tool/more"), "is a file and a folder");
    }

    @Test
    public void everyFileTheScriptNeedsMustBePinned() throws IOException {
        for (String need : HostedSetupPlan.kernelKitRequired("24A446")) {
            refusedAfter(d -> {
                List<Object> l = files(d);
                l.removeIf(o -> need.equals(((Map<?, ?>) o).get("path")));
            }, "has no file " + need);
        }
    }

    @Test
    public void theKernelcacheMustBeThePlansKernelcacheInput() throws IOException {
        refusedAfter(d -> HostedK2Fixture.block(kernelKit(d), "kernelcache").put("member", "Firmware/all_flash/DeviceTree.v54ap.im4p"),
                "is not the plan's kernelcache input");
        refusedAfter(d -> HostedK2Fixture.block(kernelKit(d), "kernelcache").put("member", "kernelcache.release.v99"),
                "is not the plan's kernelcache input");
        refusedAfter(d -> HostedK2Fixture.block(kernelKit(d), "kernelcache").remove("member"), "\"kernelKit\"'s kernelcache has no \"member\"");
        refusedAfter(d -> HostedK2Fixture.block(kernelKit(d), "kernelcache").put("decodedSha256", "349c4692"), "\"decodedSha256\" is not 64 hex digits");
        refusedAfter(d -> kernelKit(d).remove("kernelcache"), "\"kernelKit\"'s kernelcache is not an object");
    }

    @Test
    public void theResultMustBeAKernelCollectionAndItsListTheListOfThat() throws IOException {
        refusedAfter(d -> kernelKit(d).remove("result"), "\"kernelKit\"'s result is not an object");
        refusedAfter(d -> HostedK2Fixture.block(HostedK2Fixture.block(kernelKit(d), "result"), "kernel").put("size", 4096.0),
                "outside what a kernel collection is");
        refusedAfter(d -> HostedK2Fixture.block(HostedK2Fixture.block(kernelKit(d), "result"), "kernel").put("size", 94732288.0),
                "hash list is pinned at 2912 bytes");
        refusedAfter(d -> HostedK2Fixture.block(HostedK2Fixture.block(kernelKit(d), "result"), "hashes").put("size", 2913.0),
                "hash list is pinned at 2913 bytes");
        refusedAfter(d -> HostedK2Fixture.block(HostedK2Fixture.block(kernelKit(d), "result"), "kernel").put("sha256", "9c2131bb"),
                "\"sha256\" is not 64 hex digits");
        refusedAfter(d -> HostedK2Fixture.block(HostedK2Fixture.block(kernelKit(d), "result"), "summary").put("size", 5000.0),
                "audit summary is 5000 bytes");
        refusedAfter(d -> HostedK2Fixture.block(kernelKit(d), "result").remove("summary"), "\"kernelKit.result.summary\" is not an object");
    }
}

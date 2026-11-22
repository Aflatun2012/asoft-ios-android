package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/** The hosted setup's step table: what the screens, the space check and the records read (PhoneSetupHosted). */
public class PhoneSetupHostedTest {
    @Test
    public void theStepsAreInOrderWithUniqueIdsAndWords() {
        Set<String> seen = new HashSet<>();
        for (String[] s : PhoneSetupHosted.STEPS) {
            assertEquals(2, s.length);
            assertTrue(s[0], s[0].matches("[a-z]+"));
            assertFalse(s[1].isEmpty());
            assertTrue("duplicate " + s[0], seen.add(s[0]));
        }
        assertEquals("fetch", PhoneSetupHosted.STEPS[0][0]);
        // the four K1 steps first, in their order, then the helper files, the seed, the kernel and the manifest
        assertEquals(Arrays.asList("fetch", "decrypt", "hashes", "verify", "kit", "seed", "kernel", "manifest"), ids());
        // the decrypt needs what the fetch brings, the hash lists need the decrypted images
        assertTrue(index("fetch") < index("decrypt"));
        assertTrue(index("decrypt") < index("hashes"));
        // the seed job reads os.img and runs the kit's files; the manifest lists everything the others made
        assertTrue(index("decrypt") < index("seed"));
        assertTrue(index("kit") < index("seed"));
        assertTrue(index("seed") < index("manifest"));
        assertTrue(index("kernel") < index("manifest"));
        assertEquals(PhoneSetupHosted.STEPS.length - 1, index("manifest"));
    }

    private static java.util.List<String> ids() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String[] s : PhoneSetupHosted.STEPS) {
            out.add(s[0]);
        }
        return out;
    }

    private static int index(String step) {
        for (int i = 0; i < PhoneSetupHosted.STEPS.length; i++) {
            if (PhoneSetupHosted.STEPS[i][0].equals(step)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    public void everyStepNeedsRoomAndTheFetchAndDecryptNeedMostOfIt() {
        for (String[] s : PhoneSetupHosted.STEPS) {
            assertTrue(s[0], PhoneSetupHosted.addGB(s[0]) > 0);
        }
        // the fetch brings 11.37 GB: its figure must not be below that
        assertTrue(PhoneSetupHosted.addGB("fetch") >= 11.37);
        // the decrypt makes 16.5 GB of images out of 11.3 GB of encrypted ones
        assertTrue(PhoneSetupHosted.addGB("decrypt") >= 5.2);
        assertTrue(PhoneSetupHosted.addGB("hashes") < 1);
        assertTrue(PhoneSetupHosted.addGB("verify") < 1);
    }

    @Test
    public void theK2StepsSizeTheirRoom() {
        // the seed job: its scratch disk 2.6 GB + the out disk 1.3 GB + the unpacked answer 1.3 GB
        assertTrue(PhoneSetupHosted.addGB("seed") >= 5.2);
        assertTrue(PhoneSetupHosted.addGB("seed") < PhoneSetupHosted.addGB("fetch"));
        // the kit is a 37 MB tar and the same again unpacked; the kernel a 96 MB copy; the manifest kilobytes
        assertTrue(PhoneSetupHosted.addGB("kit") >= 0.074);
        assertTrue(PhoneSetupHosted.addGB("kernel") >= 0.096);
        assertTrue(PhoneSetupHosted.addGB("manifest") < 1);
    }

    @Test
    public void theNextStepSaysWhatTheRunNeedsFree() {
        long fresh = PhoneSetupHosted.needBytes(step -> false);
        assertEquals((long) ((PhoneSetupHosted.addGB("fetch") + 1.5) * 1e9), fresh);
        long afterFetch = PhoneSetupHosted.needBytes(step -> step.equals("fetch"));
        assertEquals((long) ((PhoneSetupHosted.addGB("decrypt") + 1.5) * 1e9), afterFetch);
        assertEquals(0, PhoneSetupHosted.needBytes(step -> true));
        // a step done out of order does not hide an earlier one that is not
        assertEquals(fresh, PhoneSetupHosted.needBytes(step -> step.equals("decrypt")));
        // after the four Apple steps the kit is next, then the seed, with its room
        Set<String> k1 = new HashSet<>(Arrays.asList("fetch", "decrypt", "hashes", "verify"));
        assertEquals((long) ((PhoneSetupHosted.addGB("kit") + 1.5) * 1e9), PhoneSetupHosted.needBytes(k1::contains));
        Set<String> withKit = new HashSet<>(k1);
        withKit.add("kit");
        assertEquals((long) ((PhoneSetupHosted.addGB("seed") + 1.5) * 1e9), PhoneSetupHosted.needBytes(withKit::contains));
        Set<String> withSeed = new HashSet<>(withKit);
        withSeed.add("seed");
        assertEquals((long) ((PhoneSetupHosted.addGB("kernel") + 1.5) * 1e9), PhoneSetupHosted.needBytes(withSeed::contains));
        Set<String> withKernel = new HashSet<>(withSeed);
        withKernel.add("kernel");
        assertEquals((long) ((PhoneSetupHosted.addGB("manifest") + 1.5) * 1e9), PhoneSetupHosted.needBytes(withKernel::contains));
        withKernel.add("manifest");
        assertEquals(0, PhoneSetupHosted.needBytes(withKernel::contains));
    }

    @Test
    public void aKitTarInImportIsTakenInsteadOfTheDownload() throws IOException {
        HostedSetupPlan plan = HostedSetupPlan.load(new File("../setup/hosted27.json"));
        File root = Files.createTempDirectory("hostedroot").toFile();
        try {
            assertNull(PhoneSetupHosted.localKit(root, plan));
            File imports = HostedKernelImport.importDir(root);
            assertTrue(imports.mkdirs());
            // another name is no kit
            assertTrue(new File(imports, "kit.tar").createNewFile());
            assertNull(PhoneSetupHosted.localKit(root, plan));
            String url = plan.needKit().url;
            File kit = new File(imports, url.substring(url.lastIndexOf('/') + 1));
            assertTrue(kit.createNewFile());
            assertEquals(kit.getPath(), PhoneSetupHosted.localKit(root, plan));
        } finally {
            File[] l = new File(root, "import").listFiles();
            if (l != null) {
                for (File f : l) {
                    f.delete();
                }
            }
            new File(root, "import").delete();
            root.delete();
        }
    }
}

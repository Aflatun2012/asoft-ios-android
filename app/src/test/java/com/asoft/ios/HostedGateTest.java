package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/** The phone gate's decisions and words (HostedGate): the S25 Ultra passes, the Galaxy S9+ and the others are refused with their own reasons. */
public class HostedGateTest {
    private static final long MIB = 1L << 20;

    /** The S25 Ultra: 12 GB (MemTotal 10,513 MiB), Adreno 830, kernel 6.6, Android 17, the engine's real selftest. */
    private static HostedGate.Facts s25() {
        HostedGate.Facts f = new HostedGate.Facts();
        f.abi = "arm64-v8a";
        f.sdk = 37;
        f.release = "17";
        f.selftest = HostedSelftest.parse(HostedSelftestTest.S25_APP, 0, false);
        f.gpu = HostedGate.GPU_ADRENO;
        f.kernelRelease = "6.6.30-android15-8-g3a1e2b0c4d5f-abogki373145874-4k";
        f.totalRamBytes = 10_513 * MIB;
        f.model = "SM-S938B";
        return f;
    }

    /** The Galaxy S9+ (SM-G965F): Exynos 9810 / Mali-G72, Armv8.0 (no PAC), kernel 4.9, Android 10, 6 GB. */
    private static HostedGate.Facts s9plus() {
        HostedGate.Facts f = new HostedGate.Facts();
        f.abi = "arm64-v8a";
        f.sdk = 29;
        f.release = "10";
        f.selftest = HostedSelftest.parse("[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 9\n"
                + "[ 1.0] xnuhost I host: page 4096, user VA 39 bits, counter 26000000 Hz, PAC no\n"
                + "[ 1.0] xnuhost I selftest: executable shared memfd mapping: yes\n"
                + "[ 1.0] xnuhost I selftest: task factory: started; system-call trapping (seccomp): yes\n"
                + "[ 1.0] xnuhost I selftest: this host lacks something xnuhost needs (see above)\n", 1 << 8, false);
        f.gpu = HostedGate.GPU_MALI;
        f.kernelRelease = "4.9.118-17301850";
        f.totalRamBytes = 5_700 * MIB;
        f.model = "SM-G965F";
        return f;
    }

    @Test
    public void theS25UltraPassesWithoutANote() {
        HostedGate.Verdict v = HostedGate.decide(s25());
        assertTrue(v.reasons.toString(), v.ok());
        assertNull(v.problem());
        assertNull(v.note);
    }

    @Test
    public void aPhoneThatPassesEverythingButWasNotTriedGetsANoteNotARefusal() {
        HostedGate.Facts f = s25();
        f.model = "SM-S928B";        // a Galaxy S24 Ultra with the same Adreno-class numbers
        HostedGate.Verdict v = HostedGate.decide(f);
        assertTrue(v.ok());
        assertNull(v.problem());
        assertEquals("Not tested on this phone model yet: iOS 27 has only been run on the Galaxy S25 Ultra (this is a SM-S928B).", v.note);
        f.model = "";
        assertEquals("Not tested on this phone model yet: iOS 27 has only been run on the Galaxy S25 Ultra.", HostedGate.decide(f).note);
        // the S25 Ultra in its other variants is the tested one
        f.model = "SM-S938U1";
        assertNull(HostedGate.decide(f).note);
    }

    @Test
    public void aRefusedPhoneGetsNoNote() {
        HostedGate.Facts f = s25();
        f.model = "SM-S928B";
        f.gpu = HostedGate.GPU_MALI;
        HostedGate.Verdict v = HostedGate.decide(f);
        assertFalse(v.ok());
        assertNull(v.note);
    }

    @Test
    public void theGalaxyS9PlusIsRefusedForItsCpuAndItsGpu() {
        HostedGate.Verdict v = HostedGate.decide(s9plus());
        assertFalse(v.ok());
        assertEquals(Arrays.asList(
                "This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); iOS 27 needs it.",
                "iOS 27 only runs on phones with a Qualcomm Adreno GPU for now; this phone has a Mali GPU."),
                v.reasons);
        // a Mali phone's kernel is not judged: the GPU reason says it all
        assertFalse(v.problem().contains("kernel"));
        // one line a reason on the panel
        assertEquals(2, v.problem().split("\n").length);
        // its 6 GB is no reason of its own, and a phone that is out gets no caution
        assertNull(v.note);
    }

    @Test
    public void aPhoneWithoutArm64IsRefusedAndSaysWhatItReports() {
        HostedGate.Facts f = s25();
        f.abi = "armeabi-v7a";
        f.selftest = null;      // the engine is not run on it
        HostedGate.Verdict v = HostedGate.decide(f);
        assertEquals(Arrays.asList("iOS 27 needs a 64-bit ARM phone; this one reports armeabi-v7a."), v.reasons);
        f.abi = "";
        assertTrue(HostedGate.decide(f).problem().contains("reports no CPU type"));
    }

    @Test
    public void anOldAndroidIsRefusedWithItsVersion() {
        HostedGate.Facts f = s25();
        f.sdk = 28;
        f.release = "9";
        HostedGate.Verdict v = HostedGate.decide(f);
        assertEquals(Arrays.asList("iOS 27 needs Android 10 or newer; this phone has Android 9."), v.reasons);
        // Android 10 itself is the floor the screen's native code asks for (API 29)
        f.sdk = 29;
        f.release = "10";
        assertTrue(HostedGate.decide(f).ok());
        assertEquals(29, HostedGate.MIN_SDK);
        f.sdk = 27;
        f.release = "";
        assertTrue(HostedGate.decide(f).problem().contains("Android (27)"));
    }

    @Test
    public void theEnginesOwnCheckOfTheCpuAndTheKernelIsOneOfTheReasons() {
        HostedGate.Facts f = s25();
        f.selftest = HostedSelftest.parse("[ 1.0] xnuhost I xnuhost: session ABI 1, mode takeover, pid 9\n"
                + "[ 1.0] xnuhost I host: page 4096, user VA 39 bits, counter 19200000 Hz, PAC yes, keys shared across fork and threads\n"
                + "[ 1.0] xnuhost I selftest: executable shared memfd mapping: yes\n"
                + "[ 1.0] xnuhost I selftest: task factory: started; system-call trapping (seccomp): NO\n"
                + "[ 1.0] xnuhost I selftest: this host lacks something xnuhost needs (see above)\n", 1 << 8, false);
        assertEquals(Arrays.asList("This phone's kernel does not let an app trap system calls (seccomp); iOS 27 needs that."),
                HostedGate.decide(f).reasons);
    }

    @Test
    public void aMissingEngineIsAReasonNotASilentPass() {
        // arm64 and Android pass, so the engine's check would have run: no result means the engine is not in this build, and with
        // no check of the CPU and the kernel the phone cannot be said to pass
        HostedGate.Facts f = s25();
        f.selftest = null;
        HostedGate.Verdict v = HostedGate.decide(f);
        assertFalse(v.ok());
        assertEquals(Arrays.asList("iOS 27's engine (libxnuhost.so) is not in this build, so this phone cannot be checked."), v.reasons);
        assertNull(v.note);
        // on a phone that failed the first checks the engine was left out on purpose: no second reason for it
        f.abi = "armeabi-v7a";
        assertEquals(1, HostedGate.decide(f).reasons.size());
        f.abi = "arm64-v8a";
        f.sdk = 28;
        f.release = "9";
        assertEquals(1, HostedGate.decide(f).reasons.size());
        assertTrue(HostedGate.decide(f).problem().contains("Android 10 or newer"));
    }

    @Test
    public void anAdrenoPhoneWithAnOldKernelHasATooOldGpuDriver() {
        HostedGate.Facts f = s25();
        f.kernelRelease = "5.4.147-qgki-24152309-abG991USQU4AUKB";      // a Snapdragon 888 phone on its launch kernel
        HostedGate.Verdict v = HostedGate.decide(f);
        assertEquals(Arrays.asList("This phone's GPU driver is too old for iOS 27 (Linux kernel 5.4; it needs 5.10 or newer)."), v.reasons);
    }

    @Test
    public void theKernelFloorIs5Point10() {
        HostedGate.Facts f = s25();
        for (String ok : new String[] {"5.10.0", "5.10.168-android12-9-00001-gfd9", "5.15.74-android13-8", "6.1.75", "6.6.30-android15-8", "7.0.1", "10.2"}) {
            f.kernelRelease = ok;
            assertTrue(ok, HostedGate.decide(f).ok());
        }
        for (String old : new String[] {"5.9.9", "5.4.147", "4.19.157-perf", "4.14.186+", "3.18.31-perf"}) {
            f.kernelRelease = old;
            HostedGate.Verdict v = HostedGate.decide(f);
            assertFalse(old, v.ok());
            assertTrue(old, v.problem().startsWith("This phone's GPU driver is too old"));
        }
    }

    @Test
    public void anUnreadableKernelIsSaidAndNotGuessed() {
        HostedGate.Facts f = s25();
        f.kernelRelease = "";
        assertEquals(Arrays.asList("Could not tell this phone's Linux kernel version (\"\"), so its GPU driver cannot be judged."),
                HostedGate.decide(f).reasons);
        f.kernelRelease = "custom";
        assertTrue(HostedGate.decide(f).problem().contains("\"custom\""));
    }

    @Test
    public void aGpuThatIsNeitherAdrenoNorMaliIsNamedForItsMissingNode() {
        HostedGate.Facts f = s25();
        f.gpu = HostedGate.GPU_OTHER;
        assertEquals(Arrays.asList("iOS 27 only runs on phones with a Qualcomm Adreno GPU for now; this phone's GPU is another kind"
                + " (it has no /dev/kgsl-3d0)."), HostedGate.decide(f).reasons);
    }

    @Test
    public void theKernelIsNotJudgedWithoutAnAdreno() {
        HostedGate.Facts f = s25();
        f.gpu = HostedGate.GPU_MALI;
        f.kernelRelease = "4.9.118";
        assertEquals(1, HostedGate.decide(f).reasons.size());
    }

    @Test
    public void theMemoryFloorIsTheGuestPlusWhatAndroidKeeps() {
        // 4096 MiB guest: needBytes = three quarters of it + 1.5 GiB (4608 MiB); Android keeps about 5000 MiB beside it
        assertEquals((4608L + 5000L) * MIB, HostedGate.ramFloorBytes());
        assertEquals(HostedPrefs.needBytes(HostedPrefs.DEFAULT_RAM_MIB) + (HostedGate.ANDROID_BASELINE_MIB << 20), HostedGate.ramFloorBytes());
        // the S25 Ultra's 10,513 MiB is above it by about 900 MiB; an 8 GB phone (7.4 GB) and a 10 GB one (9.4 GB) are not
        HostedGate.Facts f = s25();
        assertTrue(HostedGate.decide(f).ok());
        // below the estimate a phone is let in with a caution and the smallest iOS memory: nothing measured says it cannot run
        f.totalRamBytes = 7_400 * MIB;
        HostedGate.Verdict low = HostedGate.decide(f);
        assertTrue(low.ok());
        assertEquals("This phone has 7.8 GB of memory; iOS 27 has only been run with 10.1 GB or more. iOS gets 3 GB here instead of 4,"
                + " and Android may still close it.", low.note);
        assertEquals(3072, HostedGate.ramFor(f.totalRamBytes));
        f.totalRamBytes = HostedGate.ramFloorBytes() - 1;
        assertTrue(HostedGate.decide(f).ok());
        assertNotNull(HostedGate.decide(f).note);
        assertEquals(3072, HostedGate.ramFor(f.totalRamBytes));
        f.totalRamBytes = HostedGate.ramFloorBytes();
        assertTrue(HostedGate.decide(f).ok());
        assertNull(HostedGate.decide(f).note);
        assertEquals(4096, HostedGate.ramFor(f.totalRamBytes));
        assertEquals(4096, HostedGate.ramFor(0));
        // another model below the estimate carries both cautions, the model's first
        f.totalRamBytes = 7_400 * MIB;
        f.model = "SM-S928B";
        String both = HostedGate.decide(f).note;
        assertTrue(both, both.startsWith("Not tested on this phone model yet") && both.contains("\nThis phone has 7.8 GB"));
        // a phone that is out for another reason gets no caution
        f.gpu = HostedGate.GPU_MALI;
        assertNull(HostedGate.decide(f).note);
    }

    @Test
    public void aDevFileCanSkipTheEstimatesButNotTheFacts() {
        HostedGate.Facts f = s25();
        f.totalRamBytes = 7_400 * MIB;
        f.skip = new HashSet<>(Arrays.asList("ram"));
        assertTrue(HostedGate.decide(f).ok());
        f.skip = HostedGate.skips(Arrays.asList("# comment", "", " RAM ", "kernel", "pointer-authentication", "selftest"));
        assertEquals(new HashSet<>(Arrays.asList("ram", "kernel")), f.skip);
        // gpu skipped: a Mali phone passes the GPU check, and with no Adreno there is no kernel check either
        HostedGate.Facts m = s9plus();
        m.selftest = HostedSelftest.parse(HostedSelftestTest.S25_APP, 0, false);
        m.skip = new HashSet<>(Arrays.asList("gpu", "ram"));
        assertTrue(HostedGate.decide(m).ok());
    }

    @Test
    public void theDevWordForALimitNotSeenLiftedIsALineOfItsOwnAndNoSkip() throws java.io.IOException {
        java.io.File f = java.io.File.createTempFile("dev-gate", ".txt");
        try {
            java.nio.file.Files.write(f.toPath(), Arrays.asList("# the limit screens", "ram", "  Limit-Unseen  "));
            assertTrue(HostedGate.devNames(f, HostedGate.DEV_LIMIT_UNSEEN));
            assertFalse(HostedGate.devNames(f, "phantom"));
            // it is not one of the skips: the gate's own checks never see it
            assertEquals(new HashSet<>(Arrays.asList("ram")), HostedGate.skipsOf(f));
            assertFalse(HostedGate.SKIPPABLE.contains(HostedGate.DEV_LIMIT_UNSEEN));
            java.nio.file.Files.write(f.toPath(), Arrays.asList("limit-unseen-not", "phantom"));
            assertFalse(HostedGate.devNames(f, HostedGate.DEV_LIMIT_UNSEEN));
        } finally {
            f.delete();
        }
        assertFalse(HostedGate.devNames(new java.io.File(f.getPath() + ".gone"), HostedGate.DEV_LIMIT_UNSEEN));
        assertFalse(HostedGate.devNames(null, HostedGate.DEV_LIMIT_UNSEEN));
    }

    @Test
    public void theDevWordForALimitThatCannotBeLiftedIsItsOwnLineToo() throws java.io.IOException {
        assertEquals("limit-cannot", HostedGate.DEV_LIMIT_CANNOT);
        assertFalse(HostedGate.SKIPPABLE.contains(HostedGate.DEV_LIMIT_CANNOT));
        java.io.File f = java.io.File.createTempFile("dev-gate", ".txt");
        try {
            java.nio.file.Files.write(f.toPath(), Arrays.asList("# the warning's screen", " Limit-Cannot "));
            assertTrue(HostedGate.devNames(f, HostedGate.DEV_LIMIT_CANNOT));
            // one word does not stand for the other
            assertFalse(HostedGate.devNames(f, HostedGate.DEV_LIMIT_UNSEEN));
            assertTrue(HostedGate.skipsOf(f).isEmpty());
            java.nio.file.Files.write(f.toPath(), Arrays.asList("limit-unseen"));
            assertFalse(HostedGate.devNames(f, HostedGate.DEV_LIMIT_CANNOT));
        } finally {
            f.delete();
        }
    }

    @Test
    public void theGateNeverSkipsTheCpu() {
        Set<String> skippable = HostedGate.SKIPPABLE;
        assertFalse(skippable.contains("selftest"));
        assertFalse(skippable.contains("arm64"));
        assertFalse(skippable.contains("sdk"));
        assertTrue(skippable.contains("phantom"));
    }

    @Test
    public void everyReasonIsOneSentenceAboutThisPhoneNotJargon() {
        // the S9+ and an old Android on a phone with no Adreno: every line is a sentence ending in a full stop
        HostedGate.Facts f = s9plus();
        f.sdk = 28;
        f.release = "9";
        f.abi = "armeabi-v7a";
        HostedGate.Verdict v = HostedGate.decide(f);
        assertTrue(v.reasons.size() >= 4);
        for (String r : v.reasons) {
            assertTrue(r, r.endsWith("."));
            assertFalse(r, r.contains("\n"));
            assertFalse(r, r.contains("EINVAL") || r.contains("KGSL"));
        }
    }

    @Test
    public void kernelReleasesAsUnameAndProcVersionPrintThem() {
        assertArrayEquals(new int[] {6, 6}, HostedGate.kernelVersion("6.6.30-android15-8-g3a1e2b0c4d5f-ab12-4k"));
        assertArrayEquals(new int[] {5, 10}, HostedGate.kernelVersion("5.10.168-android12-9-00001-gfd9"));
        assertArrayEquals(new int[] {5, 4}, HostedGate.kernelVersion("5.4.147-qgki-g2b6"));
        assertArrayEquals(new int[] {4, 14}, HostedGate.kernelVersion("4.14.186+"));
        assertArrayEquals(new int[] {6, 1}, HostedGate.kernelVersion("6.1"));
        assertArrayEquals(new int[] {6, 6}, HostedGate.kernelVersion("  6.6.30  "));
        // nothing after the minor but letters or nothing at all
        assertArrayEquals(new int[] {5, 15}, HostedGate.kernelVersion("5.15android"));
        assertArrayEquals(new int[] {5, 10}, HostedGate.kernelVersion("5.10"));
        assertArrayEquals(new int[] {6, 12}, HostedGate.kernelVersion("6.12rc1"));
        assertArrayEquals(new int[] {5, 4}, HostedGate.kernelVersion("5.4+"));
        // the minor is the whole number: 5.1 followed by a digit is 5.15, never 5.1
        assertArrayEquals(new int[] {5, 150}, HostedGate.kernelVersion("5.150.1"));
        assertArrayEquals(new int[] {5, 15}, HostedGate.kernelVersion("Linux version 5.15.74-android13-8-gabc (build-user@host) (Android clang)"));
        assertNotNull(HostedGate.kernelVersion("3.18.31-perf"));
        assertNull(HostedGate.kernelVersion(null));
        assertNull(HostedGate.kernelVersion(""));
        assertNull(HostedGate.kernelVersion("six.six"));
        assertNull(HostedGate.kernelVersion("6"));
        assertNull(HostedGate.kernelVersion("6.x.1"));
        assertNull(HostedGate.kernelVersion("99999999999.1"));
    }

    @Test
    public void theTestedModelIsTheS25UltraInAnyVariant() {
        assertTrue(HostedGate.modelOk("SM-S938B"));
        assertTrue(HostedGate.modelOk("SM-S938U"));
        assertFalse(HostedGate.modelOk("SM-S936B"));      // the S25+
        assertFalse(HostedGate.modelOk("SM-G965F"));
        assertFalse(HostedGate.modelOk(null));
    }
}

package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone gate of the hosted XNU mode (iOS 27 without root), as pure decisions: what a phone must have, one check at a
 * time, each with its own words for the screen. HostedDevice reads the facts off the phone (build values, the engine's
 * --selftest, /dev/kgsl-3d0, the kernel release, the memory) and hands them to {@link #decide}; no Android in here, so the
 * JVM tests run it (HostedGateTest).
 *
 * The checks, in the order their reasons are listed (every failed one is listed, so a phone that is out for three reasons says
 * all three): 64-bit ARM; the Android version the screen needs; the engine's own check of the CPU and the kernel (HostedSelftest);
 * an Adreno GPU with a kernel driver new enough; memory. The storage check stays where it was (HostedService.refusal).
 *
 * Where the numbers come from:
 * - Android 10 (API 29): the screen's native code (xhscreen.c) calls by name only what API 29 has (ASurfaceControl and
 *   ASurfaceTransaction, setBuffer + setOnComplete); ASurfaceControl_fromJava (Android 14) and setBufferWithRelease (Android 16)
 *   are looked up at run time, with the older calls and then a copying loop (ANativeWindow_lock) behind them. So the screen
 *   asks no more than the app's own minSdk; the check is here so that a lower minSdk cannot let a phone through unasked.
 * - Kernel 5.10: KGSL of msm-5.4 and older refuses a host pointer into a memfd whose descriptor is open (EINVAL, the published
 *   app's A#148/A#160 finding), and xnuhost keeps its RAM memfd open (its task processes map it); 5.10 and newer take it.
 * - Adreno: drm2kgsl, the guest's GPU layer, speaks KGSL only. Mali and Xclipse have no path.
 * - Memory: the S25 Ultra (12 GB, MemTotal 10,513 MiB) ran a 4096 MiB guest with MemAvailable 1.0-1.8 GB; One UI and the system
 *   took MemTotal - MemAvailable = 4,969 MiB before the guest started. An 8 GB phone is not tried, so less memory than that
 *   estimate is a caution on the card and a smaller iOS memory ({@link #ramFor}), not a refusal: nothing was measured that says
 *   such a phone cannot run it.
 */
final class HostedGate {
    private HostedGate() {}

    /** The lowest Android API level the screen path calls by name (see above). */
    static final int MIN_SDK = 29;
    /** The kernel a KGSL that takes the guest's pages needs: 5.10. */
    static final int MIN_KERNEL_MAJOR = 5, MIN_KERNEL_MINOR = 10;
    /** What Android and the system keep before iOS starts (MemTotal - MemAvailable on the S25 Ultra with One UI up), in MiB. */
    static final long ANDROID_BASELINE_MIB = 5000;

    static final int GPU_ADRENO = 0, GPU_MALI = 1, GPU_OTHER = 2;

    /** The phone's total memory (ActivityManager's totalMem) iOS 27 at its default guest RAM needs, in bytes. */
    static long ramFloorBytes() {
        return (ANDROID_BASELINE_MIB << 20) + HostedPrefs.needBytes(HostedPrefs.DEFAULT_RAM_MIB);
    }

    /**
     * The guest RAM (MiB) a phone with @totalBytes of memory starts with while no other is chosen: the default where the estimate
     * fits, the smallest choice below it. 0 (unknown) counts as fitting. 3072 has not been run on any phone.
     */
    static int ramFor(long totalBytes) {
        return totalBytes <= 0 || totalBytes >= ramFloorBytes() ? HostedPrefs.DEFAULT_RAM_MIB : HostedPrefs.RAM_CHOICES_MIB[0];
    }

    /** Dev builds: checks named in files/hosted27/dev-gate.txt are skipped (see {@link #skips}). */
    static final String DEV_FILE = "dev-gate.txt";
    static final Set<String> SKIPPABLE = new HashSet<>(java.util.Arrays.asList("ram", "kernel", "gpu", "phantom"));

    /** What the phone showed; the checks read these and nothing else. */
    static final class Facts {
        /** Build.SUPPORTED_ABIS[0] ("" when none). */
        String abi = "";
        /** Build.VERSION.SDK_INT and RELEASE. */
        int sdk;
        String release = "";
        /** The engine's --selftest answer; null when it was not run (the first checks failed, or the engine is not there). */
        HostedSelftest.Result selftest;
        int gpu = GPU_OTHER;
        /** uname's release, e.g. "6.6.30-android15-8-g..." ("" when unreadable). */
        String kernelRelease = "";
        /** ActivityManager.MemoryInfo.totalMem. */
        long totalRamBytes;
        String model = "";
        /** Checks to leave out (dev builds only; {@link #skips}). */
        Set<String> skip = new HashSet<>();
    }

    /** The answer: the reasons a phone is out (empty: it is in) and a note for a phone that is in. */
    static final class Verdict {
        final List<String> reasons = new ArrayList<>();
        /** A visible caution on a phone that passes every check; null when there is none. */
        String note;

        boolean ok() {
            return reasons.isEmpty();
        }

        /** The reasons, one a line; null when the phone is in. */
        String problem() {
            return reasons.isEmpty() ? null : String.join("\n", reasons);
        }
    }

    static Verdict decide(Facts f) {
        Verdict v = new Verdict();
        if (!"arm64-v8a".equals(f.abi)) {
            v.reasons.add("iOS 27 needs a 64-bit ARM phone; this one reports " + (f.abi.isEmpty() ? "no CPU type" : f.abi) + ".");
        }
        if (f.sdk < MIN_SDK) {
            v.reasons.add("iOS 27 needs Android 10 or newer; this phone has Android " + (f.release.isEmpty() ? "(" + f.sdk + ")" : f.release) + ".");
        }
        if (f.selftest != null) {
            String why = f.selftest.problem();
            if (why != null) {
                v.reasons.add(why);
            }
        } else if ("arm64-v8a".equals(f.abi) && f.sdk >= MIN_SDK) {
            // the checks above passed and the engine was not run: it is not in this build, and without its check nothing says the
            // CPU and the kernel can do what it needs (on a phone that failed the first checks it was left out on purpose)
            v.reasons.add("iOS 27's engine (" + HostedRun.ENGINE + ") is not in this build, so this phone cannot be checked.");
        }
        if (!f.skip.contains("gpu") && f.gpu != GPU_ADRENO) {
            v.reasons.add("iOS 27 only runs on phones with a Qualcomm Adreno GPU for now; " + (f.gpu == GPU_MALI
                    ? "this phone has a Mali GPU." : "this phone's GPU is another kind (it has no /dev/kgsl-3d0)."));
        } else if (!f.skip.contains("kernel") && f.gpu == GPU_ADRENO) {
            int[] k = kernelVersion(f.kernelRelease);
            if (k == null) {
                v.reasons.add("Could not tell this phone's Linux kernel version (\"" + f.kernelRelease + "\"), so its GPU driver cannot be judged.");
            } else if (k[0] < MIN_KERNEL_MAJOR || k[0] == MIN_KERNEL_MAJOR && k[1] < MIN_KERNEL_MINOR) {
                v.reasons.add("This phone's GPU driver is too old for iOS 27 (Linux kernel " + k[0] + "." + k[1] + "; it needs "
                        + MIN_KERNEL_MAJOR + "." + MIN_KERNEL_MINOR + " or newer).");
            }
        }
        if (v.ok() && !modelOk(f.model)) {
            v.note = "Not tested on this phone model yet: iOS 27 has only been run on the Galaxy S25 Ultra"
                    + (f.model.isEmpty() ? "." : " (this is a " + f.model + ").");
        }
        if (v.ok() && !f.skip.contains("ram") && f.totalRamBytes < ramFloorBytes()) {
            String low = String.format(Locale.ROOT, "This phone has %.1f GB of memory; iOS 27 has only been run with %.1f GB or more."
                            + " iOS gets %d GB here instead of %d, and Android may still close it.", f.totalRamBytes / 1e9,
                    ramFloorBytes() / 1e9, HostedPrefs.RAM_CHOICES_MIB[0] / 1024, HostedPrefs.DEFAULT_RAM_MIB / 1024);
            v.note = v.note == null ? low : v.note + "\n" + low;
        }
        return v;
    }

    /** The phone the mode ran on: the Galaxy S25 Ultra (SM-S938B, -S938U ...). */
    static boolean modelOk(String model) {
        return model != null && model.startsWith("SM-S938");
    }

    private static final Pattern KERNEL = Pattern.compile("^\\s*(\\d+)\\.(\\d+)(?!\\d).*$", Pattern.DOTALL);

    /**
     * {major, minor} of a kernel release as uname prints it ("6.6.30-android15-8-g1234", "5.10.168-android12-9-00001-gfd9",
     * "5.4.147-qgki-g2b6", "4.14.186+", "6.1", "5.15android"); null when it does not start with two numbers. Also takes a
     * /proc/version line ("Linux version 6.6.30 ...").
     */
    static int[] kernelVersion(String release) {
        if (release == null) {
            return null;
        }
        String r = release.trim();
        if (r.startsWith("Linux version ")) {
            r = r.substring("Linux version ".length());
        }
        Matcher m = KERNEL.matcher(r);
        if (!m.matches()) {
            return null;
        }
        try {
            return new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * The checks a dev build's dev-gate.txt names, one a line ("ram", "kernel", "gpu", "phantom"; blank lines and lines starting
     * with # left out, unknown names ignored): for trying the mode on a phone the gate refuses (an 8 GB phone with the 3072 MiB
     * setting, a kernel the app cannot read) or on the S25 whose child-process limit was lifted over adb. Not for the CPU
     * and the engine's self-check: those are facts, not estimates.
     */
    static Set<String> skips(List<String> lines) {
        Set<String> s = new HashSet<>();
        for (String line : lines) {
            String n = line.trim().toLowerCase(Locale.ROOT);
            if (SKIPPABLE.contains(n)) {
                s.add(n);
            }
        }
        return s;
    }

    /**
     * A line of a dev build's dev-gate.txt that is not a skip: with it the app takes Android's child process limit as not seen
     * lifted whatever it read (HostedPhantomAccess.local), so the refusal, the panel's warning and the screen with the steps can
     * be looked at on a phone whose limit is lifted, without changing a setting of the phone. It makes the gate stricter, never
     * looser.
     */
    static final String DEV_LIMIT_UNSEEN = "limit-unseen";

    /**
     * Another line of a dev build's dev-gate.txt that is not a skip: with it the app takes the limit as not seen lifted AND
     * Developer options as blocked by an administrator, whatever it read, so the warning and the start from it (a phone where the
     * limit cannot be lifted, HostedPhantom.State.CANNOT_LIFT) can be looked at on any phone without changing a setting of it.
     * Unlike {@link #DEV_LIMIT_UNSEEN} this one can be looser: on a phone whose limit is really on it turns the refusal into the
     * warned start. A dev build only, like the skips.
     */
    static final String DEV_LIMIT_CANNOT = "limit-cannot";

    /** @file (a dev-gate.txt) has the line @word (spaces round it and case aside); false when it is not there or not readable. */
    static boolean devNames(File file, String word) {
        if (file == null || !file.isFile() || file.length() > 4096) {
            return false;
        }
        try {
            for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                if (line.trim().toLowerCase(Locale.ROOT).equals(word)) {
                    return true;
                }
            }
        } catch (IOException | RuntimeException e) {
            // not readable: not named
        }
        return false;
    }

    /** {@link #skips} of a file; empty when it is not there or not readable. */
    static Set<String> skipsOf(File file) {
        if (file == null || !file.isFile() || file.length() > 4096) {
            return new HashSet<>();
        }
        try {
            return skips(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return new HashSet<>();
        }
    }
}

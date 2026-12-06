package com.asoft.ios;

/**
 * Whether this device can run the engine at all: it is built for arm64 only. An Android emulator on a PC
 * (BlueStacks, an x86 AVD, WSA ...) has an x86 CPU, or one that translates ARM, and the first helper job there ends
 * with QEMU's "exit code 127" (issue #574: BlueStacks on an x86 host). No Android imports: the ABI list is
 * Build.SUPPORTED_ABIS, passed in, so the JVM tests cover the decision.
 */
final class HostArch {
    private HostArch() {
    }

    /** The home screen's and the setup's message. */
    static final String MESSAGE = "This is not an ARM phone (it looks like an Android emulator on a PC), so ASoftware cannot run here."
            + " The PC version is at https://github.com/alpersamur3/asoft-ios";

    /** The same hint, short, for a helper job's exit code 127 (a program that cannot run on this CPU). */
    static final String HINT_127 = "; this device is probably not an ARM phone (an Android emulator on a PC): ASoftware needs an ARM phone,"
            + " the PC version is at https://github.com/alpersamur3/asoft-ios";

    /**
     * True when the device cannot run the engine: no supported ABI is arm64-v8a, or the first one is x86 or x86_64
     * (an x86 host translating ARM lists arm64-v8a after its own). An unknown list (null or empty) is not refused.
     */
    static boolean notArm(String[] abis) {
        if (abis == null || abis.length == 0) {
            return false;
        }
        boolean arm64 = false;
        for (String a : abis) {
            if ("arm64-v8a".equals(a)) {
                arm64 = true;
            }
        }
        return !arm64 || abis[0] == null || abis[0].startsWith("x86");
    }
}

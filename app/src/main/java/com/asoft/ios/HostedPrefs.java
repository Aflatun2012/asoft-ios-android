package com.asoft.ios;

import android.content.Context;

/**
 * The hosted XNU mode's few settings (iOS 27 without root: HostedService, HostedRun). Pure numbers apart from the
 * preference file, so they are unit-tested (HostedRunTest).
 */
final class HostedPrefs {
    private HostedPrefs() {}

    private static final String PREFS = "hosted27";
    private static final String KEY_RAM = "ram-mib";

    /** What the guest may be given (MiB); 4096 is what the S25 runs measured used. */
    static final int[] RAM_CHOICES_MIB = {3072, 4096, 6144};
    static final int DEFAULT_RAM_MIB = 4096;

    /** @mib when it is one of the choices, else the default. */
    static int clampRam(int mib) {
        for (int c : RAM_CHOICES_MIB) {
            if (c == mib) {
                return mib;
            }
        }
        return DEFAULT_RAM_MIB;
    }

    static int ramMiB(Context c) {
        return clampRam(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_RAM, DEFAULT_RAM_MIB));
    }

    static void setRamMiB(Context c, int mib) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_RAM, clampRam(mib)).apply();
    }

    /**
     * What a run takes from the phone's memory, in bytes: three quarters of the guest's RAM (its pages are touched over
     * a session) plus 1.5 GiB for xnuhost's own mappings and the GPU's (the S25 runs: KGSL's mapping 1.4-1.7 GB,
     * MemAvailable 1.0-1.8 GB while it ran at 4096M). An estimate from those runs, not a limit Android states.
     */
    static long needBytes(int ramMiB) {
        long mib = ramMiB * 3L / 4 + 1536;
        return mib << 20;
    }
}

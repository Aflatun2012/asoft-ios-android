package com.asoft.ios;

import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Which phones the rooted mode (iOS 27 as a process of the phone's own kernel, OneiOS's xnuhost) is offered on: the
 * ones its runtime has a profile for, the Galaxy S24 Ultra (SM-S928, e3q, SM8650) and the Galaxy S25 Ultra (SM-S938,
 * pa3q, SM8750). The same three ids the session script checks again as root (the block between DEVICES-BEGIN and DEVICES-END of asoft_session.sh), so the app never
 * offers what root would refuse. Pure but for [here] (RootedDeviceTest).
 */
final class RootedDevice {
    private RootedDevice() {}

    /** The phone as the script reads it: ro.product.model, ro.product.device, ro.soc.model ("" = not known). */
    static final class Phone {
        final String model, device, soc;

        Phone(String model, String device, String soc) {
            this.model = model == null ? "" : model.trim();
            this.device = device == null ? "" : device.trim();
            this.soc = soc == null ? "" : soc.trim();
        }

        String label() {
            return (model.isEmpty() ? "unknown model" : model) + " (" + (device.isEmpty() ? "?" : device) + ", "
                    + (soc.isEmpty() ? "?" : soc) + ")";
        }
    }

    /**
     * The supported phones, as the block between DEVICES-BEGIN and DEVICES-END of asoft_session.sh lists them (a test compares
     * the two): model prefix, device, SoC, and the phone's name for the screen.
     */
    static final String[][] PHONES = {
        {"SM-S928", "e3q", "SM8650", "Galaxy S24 Ultra"},
        {"SM-S938", "pa3q", "SM8750", "Galaxy S25 Ultra"},
    };

    /** null when the mode is offered on @p; else the one line why not, for the screen. */
    static String problem(Phone p) {
        for (String[] row : PHONES) {
            if (p.model.startsWith(row[0])) {
                if (p.device.equals(row[1]) && p.soc.equals(row[2])) {
                    return null;
                }
                return "iOS 27 runs on the " + row[3] + " (" + row[1] + ", " + row[2] + "); this " + row[0] + " is " + p.device + ", "
                        + p.soc + ".";
            }
        }
        return "Not supported on this phone yet: it is made for the Galaxy S24 Ultra and the Galaxy S25 Ultra, and this is "
                + p.label() + ".";
    }

    static boolean supported(Phone p) {
        return problem(p) == null;
    }

    private static Phone here;

    /** This phone (read once: before Android 12 the chip is asked of `getprop`). */
    static synchronized Phone here() {
        if (here == null) {
            String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
            if (soc == null || soc.isEmpty() || soc.equals(Build.UNKNOWN)) {
                soc = prop("ro.soc.model");
            }
            here = new Phone(Build.MODEL, Build.DEVICE, soc);
        }
        return here;
    }

    private static String prop(String name) {
        try {
            Process p = new ProcessBuilder("getprop", name).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[256];
                int n = in.read(b);
                p.waitFor();
                return n <= 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8).trim();
            }
        } catch (IOException | InterruptedException e) {
            return "";
        }
    }
}

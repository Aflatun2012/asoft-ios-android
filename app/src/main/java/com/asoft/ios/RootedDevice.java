package com.asoft.ios;

import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Which phones the rooted mode is offered on: a table of model prefix, device and SoC. The table and the
 * decisions are pure; {@link #here()} reads this phone once. Covered by RootedDeviceTest.
 */
final class RootedDevice {

    /** A phone as its properties say: ro.product.model, ro.product.device, ro.soc.model. Immutable; null reads as "". */
    static final class Phone {
        final String model;
        final String device;
        final String soc;

        Phone(String model, String device, String soc) {
            this.model = model == null ? "" : model.trim();
            this.device = device == null ? "" : device.trim();
            this.soc = soc == null ? "" : soc.trim();
        }

        /** "model (device, soc)"; empty parts read "unknown model" and "?". */
        String describe() {
            return (model.isEmpty() ? "unknown model" : model) + " (" + orQuestion(device) + ", " + orQuestion(soc) + ")";
        }
    }

    /** Model prefix, device, SoC, name. */
    static final String[][] PHONES = {
        {"SM-S928", "e3q", "SM8650", "Galaxy S24 Ultra"},
        {"SM-S938", "pa3q", "SM8750", "Galaxy S25 Ultra"},
    };

    private static final int SOC_BYTES = 256;
    private static final long GETPROP_WAIT_MS = 5_000;
    private static Phone cached;

    private RootedDevice() {
    }

    /** Null when the mode is offered on the phone, else the reason for the screen. */
    static String whyNot(Phone phone) {
        if (phone == null) {
            return whyNot(new Phone(null, null, null));
        }
        String[] sameModel = null;
        for (String[] row : PHONES) {
            if (phone.model.startsWith(row[0])) {
                if (phone.device.equals(row[1]) && phone.soc.equals(row[2])) {
                    return null;
                }
                if (sameModel == null) {
                    sameModel = row;
                }
            }
        }
        if (sameModel != null) {
            return "iOS 27 runs on the " + sameModel[3] + " (" + sameModel[1] + ", " + sameModel[2] + "); this "
                    + sameModel[0] + " is " + orQuestion(phone.device) + ", " + orQuestion(phone.soc) + ".";
        }
        return "Not supported on this phone yet: it is made for the Galaxy S24 Ultra and the Galaxy S25 Ultra, and this is "
                + phone.describe() + ".";
    }

    static boolean fits(Phone phone) {
        return whyNot(phone) == null;
    }

    /** This phone, read once and kept; a reading whose getprop did not give an answer is not kept. */
    static synchronized Phone here() {
        if (cached != null) {
            return cached;
        }
        String soc = null;
        boolean sure = true;
        if (Build.VERSION.SDK_INT >= 31) {
            String fromBuild = Build.SOC_MODEL;
            if (fromBuild != null && !fromBuild.trim().isEmpty() && !fromBuild.equals(Build.UNKNOWN)) {
                soc = fromBuild;
            }
        }
        if (soc == null) {
            String[] answer = getprop("ro.soc.model");   // {text, "ok" or "failed"}
            soc = answer[0];
            sure = answer[1].equals("ok");
        }
        Phone phone = new Phone(Build.MODEL, Build.DEVICE, soc);
        if (sure) {
            cached = phone;
        }
        return phone;
    }

    /** Runs getprop; the second element says whether it ran to its end in time. */
    private static String[] getprop(String name) {
        Process process;
        try {
            process = new ProcessBuilder("getprop", name).start();
        } catch (IOException | RuntimeException e) {
            return new String[] {"", "failed"};
        }
        try {
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> readHead(process.getInputStream(), got, SOC_BYTES), "RootedDevice-getprop");
            Thread dropper = new Thread(() -> readHead(process.getErrorStream(), new ByteArrayOutputStream(), 0),
                    "RootedDevice-getprop-errors");
            reader.setDaemon(true);
            dropper.setDaemon(true);
            reader.start();
            dropper.start();
            process.getOutputStream().close();
            if (!process.waitFor(GETPROP_WAIT_MS, TimeUnit.MILLISECONDS)) {
                return new String[] {"", "failed"};
            }
            reader.join(1_000);
            synchronized (got) {
                return new String[] {new String(got.toByteArray(), StandardCharsets.UTF_8).trim(), "ok"};
            }
        } catch (IOException | RuntimeException e) {
            return new String[] {"", "failed"};
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new String[] {"", "failed"};
        } finally {
            if (process.isAlive()) {
                RootedShell.destroyTree(process);
            }
            RootedShell.closeLater(process.getInputStream(), process.getErrorStream());
        }
    }

    /** Reads a stream to its end; keeps at most the first {@code keep} bytes. */
    private static void readHead(InputStream in, ByteArrayOutputStream into, int keep) {
        byte[] buffer = new byte[SOC_BYTES];
        try (InputStream stream = in) {
            int n;
            while ((n = stream.read(buffer)) != -1) {
                synchronized (into) {
                    int room = keep - into.size();
                    if (room > 0) {
                        into.write(buffer, 0, Math.min(n, room));
                    }
                }
            }
        } catch (IOException e) {
            // Whatever was read stays.
        }
    }

    private static String orQuestion(String s) {
        return s.isEmpty() ? "?" : s;
    }
}

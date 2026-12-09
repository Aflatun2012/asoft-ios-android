package com.asoft.ios;

import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Which phones the rooted mode is offered on: the ones that have a port (ports/device/&lt;maker&gt;/&lt;device&gt;/port.toml,
 * read by {@link PortCatalog}: the build's, and the ones read from GitHub): model prefix, device and SoC. The decisions are pure; {@link #here()} reads this phone
 * once. Covered by RootedDeviceTest.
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

    private static final int SOC_BYTES = 256;
    private static final long GETPROP_WAIT_MS = 5_000;
    private static Phone cached;

    private RootedDevice() {
    }

    /** The port that takes the phone (the ports/ files of this build, or one read from GitHub); null when there is none. */
    static PortFile portOf(Phone phone) {
        return PortCatalog.current().find(phone);
    }

    /** Null when the mode is offered on the phone (it has a port), else the reason for the screen. */
    static String whyNot(Phone phone) {
        if (phone == null) {
            return whyNot(new Phone(null, null, null));
        }
        PortCatalog catalog = PortCatalog.current();
        if (catalog.find(phone) != null) {
            return null;
        }
        String refused = catalog.refusalFor(phone);
        if (refused != null) {
            return refused;
        }
        PortFile sameModel = null;
        String samePrefix = null;
        for (PortFile p : catalog.ports) {
            for (String prefix : p.modelPrefixes) {
                if (sameModel == null && phone.model.startsWith(prefix)) {
                    sameModel = p;
                    samePrefix = prefix;
                }
            }
        }
        if (sameModel != null) {
            return "iOS 27 runs on the " + sameModel.name + " (" + sameModel.device + ", " + sameModel.soc + "); this "
                    + samePrefix + " is " + orQuestion(phone.device) + ", " + orQuestion(phone.soc) + ".";
        }
        return "Not supported on this phone yet: it is made for " + names(catalog) + ", and this is " + phone.describe() + ".";
    }

    /** "the A", "the A and the B", "the A, the B and the C", by name ("the Galaxy S25" before "the Galaxy S25 Ultra"). */
    private static String names(PortCatalog catalog) {
        List<String> names = new ArrayList<>();
        for (PortFile p : catalog.ports) {
            names.add("the " + p.name);
        }
        Collections.sort(names);
        if (names.isEmpty()) {
            return "no phone";
        }
        if (names.size() == 1) {
            return names.get(0);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    /**
     * The flags of the phone's port at Android SDK level @sdk: the port file's own and, when this run of the app has read it
     * (PortRemote.last), what the maintainer's flags file on GitHub says; null when the phone has no port.
     */
    static PortFlags flagsFor(Phone phone, int sdk) {
        PortFile port = portOf(phone);
        return port == null ? null : PortFlags.of(port, sdk, PortRemote.flagOf(PortRemote.last(), port));
    }

    /** The flags of this phone's port (see flagsFor); null when it has none. */
    static PortFlags flagsHere() {
        return flagsFor(here(), Build.VERSION.SDK_INT);
    }

    /**
     * A maintainer's "needs update" for the phone's port (in its file, or in the flags file on GitHub when this run read it) as
     * a sentence for the screen; null when it has none or there is no port.
     */
    static String whyHeld(Phone phone) {
        PortFlags f = flagsFor(phone, 0);
        return f == null || !f.blocked() ? null : StartChoice.blockedText(f);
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

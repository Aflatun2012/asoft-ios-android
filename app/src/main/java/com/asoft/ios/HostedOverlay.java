package com.asoft.ios;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.BatteryManager;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The phone's side of xnuhost's overlay mode (iOS 27 without root): the host bridges an app's sandbox can have talk to
 * the app through files in the session folder (runtime/bridges/README.md, "overlay").
 * <ul>
 * <li>battery: xnuhost reads a power_supply tree, session/power_supply (an app may not read /sys/class/power_supply): this
 *     writes it from the battery broadcast, before xnuhost starts and at every change;</li>
 * <li>vibration: session/haptic, "SEQ LENGTH_MS AMPLITUDE" (0 0 is a stop), becomes the phone's vibrator;</li>
 * <li>brightness: session/brightness (iOS's level on 1..65535, proportional to light) is applied to the screen's window by
 *     HostedScreenActivity (windowBrightness below).</li>
 * </ul>
 * The formats are pure and unit-tested (HostedOverlayTest); the Android parts only carry them.
 */
final class HostedOverlay {
    private static final String TAG = "hosted";
    static final String HAPTIC = "haptic", BRIGHTNESS = "brightness", POWER_SUPPLY = "power_supply", RESOLV = "resolv.conf";

    // -- pure: the formats

    /**
     * session/brightness as the screen window's brightness (0..1, WindowManager.LayoutParams.screenBrightness): iOS's level
     * is the slider's squared (proportional to light), the window's number is the slider's own, so its square root. -1 (the
     * phone's own brightness) while iOS's display is off (the cover is up) and for the lowest level: iOS 27 darkens the
     * panel with level 0 and gives the level back on a wake only through a path xnuhost cannot see (docs/hardware.md,
     * brightness), so a window that kept the lowest level would stay dark after a wake.
     */
    static float windowBrightness(String text, boolean displayOff) {
        if (displayOff || text == null) {
            return -1f;
        }
        long v;
        try {
            v = Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return -1f;
        }
        if (v <= 1 || v > 65535) {
            return v > 65535 ? 1f : -1f;
        }
        double level = Math.sqrt(v / 65535.0);
        return (float) Math.min(1.0, Math.max(0.02, level));
    }

    /** One line of session/haptic: {seq, length ms, amplitude} or null. */
    static long[] parseHaptic(String line) {
        if (line == null) {
            return null;
        }
        String[] p = line.trim().split(" ");
        if (p.length != 3) {
            return null;
        }
        try {
            long seq = Long.parseLong(p[0]), length = Long.parseLong(p[1]), amplitude = Long.parseLong(p[2]);
            if (seq < 0 || length < 0 || length > 60_000 || amplitude < 0 || amplitude > 255) {
                return null;
            }
            return new long[] {seq, length, amplitude};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** android.os.BatteryManager's status as power_supply's text. */
    static String statusText(int batteryStatus) {
        switch (batteryStatus) {
            case 2:
                return "Charging";
            case 3:
                return "Discharging";
            case 4:
                return "Not charging";
            case 5:
                return "Full";
            default:
                return "Unknown";
        }
    }

    /**
     * The files of a power_supply tree for one battery reading, relative to session/power_supply, as xnuhost's battery
     * bridge reads them: battery/{capacity,status,present,temp (tenths of a degree),voltage_now (microvolts)} and the
     * online node of each supply that is plugged (usb, ac, wireless).
     */
    static Map<String, String> batteryTree(int level, int scale, int status, int plugged, int tempTenths, int voltageMv, boolean present) {
        Map<String, String> t = new LinkedHashMap<>();
        int percent = scale > 0 ? Math.max(0, Math.min(100, (int) ((long) level * 100 / scale))) : Math.max(0, Math.min(100, level));
        t.put("battery/capacity", percent + "\n");
        t.put("battery/status", statusText(status) + "\n");
        t.put("battery/present", (present ? 1 : 0) + "\n");
        t.put("battery/temp", tempTenths + "\n");
        t.put("battery/voltage_now", (long) voltageMv * 1000 + "\n");
        t.put("usb/online", ((plugged & BatteryManager.BATTERY_PLUGGED_USB) != 0 ? 1 : 0) + "\n");
        t.put("ac/online", ((plugged & BatteryManager.BATTERY_PLUGGED_AC) != 0 ? 1 : 0) + "\n");
        t.put("wireless/online", ((plugged & BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 ? 1 : 0) + "\n");
        return t;
    }

    /** Writes @files under @root, each whole (a temporary file and a rename: xnuhost reads while this writes). */
    static void writeTree(File root, Map<String, String> files) throws IOException {
        for (Map.Entry<String, String> e : files.entrySet()) {
            File f = new File(root, e.getKey());
            File dir = f.getParentFile();
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("cannot make " + dir.getPath());
            }
            File tmp = new File(dir, f.getName() + ".tmp");
            Files.write(tmp.toPath(), e.getValue().getBytes(StandardCharsets.US_ASCII));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    // -- the phone's side

    private final Context context;
    private final File session;
    /** Everything that reacts to the phone (the battery broadcast, a network change) runs here, never on the main thread. */
    private HandlerThread thread;
    private Handler handler;
    private BroadcastReceiver battery;
    private ConnectivityManager.NetworkCallback network;
    private String lastResolv;
    private FileObserver observer;
    private Vibrator vibrator;
    private long lastSeq = -1;

    private HostedOverlay(Context c, File session) {
        this.context = c.getApplicationContext();
        this.session = session;
    }

    /**
     * Starts the overlay's files: the battery tree is written now (xnuhost reads it when it starts) and at every change, the
     * guest's nameservers follow the phone's network (session/resolv.conf), and the haptic file is watched. Never throws: a
     * bridge that cannot be served is one the guest does without.
     */
    static HostedOverlay start(Context c, File session) {
        HostedOverlay o = new HostedOverlay(c, session);
        o.thread = new HandlerThread("hosted-overlay");
        o.thread.start();
        o.handler = new Handler(o.thread.getLooper());
        try {
            o.startBattery();
        } catch (RuntimeException e) {
            Log.w(TAG, "overlay: battery: " + e);
        }
        try {
            o.startNetwork();
        } catch (RuntimeException e) {
            Log.w(TAG, "overlay: network: " + e);
        }
        try {
            o.startHaptic();
        } catch (RuntimeException e) {
            Log.w(TAG, "overlay: haptic: " + e);
        }
        return o;
    }

    void stop() {
        if (battery != null) {
            try {
                context.unregisterReceiver(battery);
            } catch (RuntimeException e) {
                // already gone
            }
            battery = null;
        }
        if (network != null) {
            try {
                context.getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
            } catch (RuntimeException e) {
                // already gone
            }
            network = null;
        }
        if (observer != null) {
            observer.stopWatching();
            observer = null;
        }
        if (vibrator != null) {
            vibrator.cancel();
            vibrator = null;
        }
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
    }

    /**
     * The guest's DNS follows the phone: libslirp forwards to the first nameserver of session/resolv.conf and reads the file again
     * when it changes (its own patch), so a switch from Wi-Fi to cellular or to another Wi-Fi is a new file, replaced whole.
     */
    private void startNetwork() {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) {
            return;
        }
        network = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
                writeResolv(HostedNet.dnsServers(lp));
            }
        };
        cm.registerDefaultNetworkCallback(network, handler);
    }

    private synchronized void writeResolv(List<String> servers) {
        String text = HostedNet.resolvConf(servers);
        if (text.equals(lastResolv)) {
            return;
        }
        try {
            writeTree(session, Collections.singletonMap(RESOLV, text));
            lastResolv = text;
            Log.i(TAG, "overlay: resolv.conf: " + text.replace('\n', ' ').trim());
        } catch (IOException e) {
            Log.w(TAG, "overlay: resolv.conf: " + e);
        }
    }

    private void writeBattery(Intent i) {
        if (i == null) {
            return;
        }
        Map<String, String> tree = batteryTree(i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0), i.getIntExtra(BatteryManager.EXTRA_SCALE, 100),
                i.getIntExtra(BatteryManager.EXTRA_STATUS, 1), i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0), i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
                i.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true));
        try {
            writeTree(new File(session, POWER_SUPPLY), tree);
        } catch (IOException e) {
            Log.w(TAG, "overlay: power_supply: " + e);
        }
    }

    private void startBattery() {
        // the sticky broadcast comes at once: the tree is there before xnuhost starts
        battery = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                writeBattery(intent);
            }
        };
        // the sticky broadcast comes back from the registration; the changes after it are delivered on the overlay's own thread (eight files
        // are written at each: not on the main thread)
        writeBattery(context.registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, handler));
    }

    private void startHaptic() {
        vibrator = context.getSystemService(Vibrator.class);
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        observer = new FileObserver(session, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
            @Override
            public void onEvent(int event, String path) {
                if (HAPTIC.equals(path)) {
                    haptic();
                }
            }
        };
        observer.startWatching();
    }

    private void haptic() {
        long[] h;
        try {
            h = parseHaptic(new String(Files.readAllBytes(new File(session, HAPTIC).toPath()), StandardCharsets.US_ASCII));
        } catch (IOException e) {
            return;
        }
        Vibrator v = vibrator;
        if (h == null || v == null || h[0] == lastSeq) {
            return;
        }
        lastSeq = h[0];
        try {
            if (h[1] == 0 || h[2] == 0) {
                v.cancel();
            } else {
                v.vibrate(VibrationEffect.createOneShot(h[1], (int) h[2]));
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "overlay: vibrate: " + e);
        }
    }
}

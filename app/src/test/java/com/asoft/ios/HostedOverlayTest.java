package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

import org.junit.Test;

/** HostedOverlay: the formats of the files xnuhost's overlay mode and the app exchange (session/haptic, brightness, power_supply). */
public class HostedOverlayTest {
    @Test
    public void iOSsLevelIsTheSliderSquaredAndTheWindowTakesTheSlider() {
        // 16384 of 65535 is a quarter of the light, half the slider
        assertEquals(0.5f, HostedOverlay.windowBrightness("16384\n", false), 0.001f);
        assertEquals(1f, HostedOverlay.windowBrightness("65535\n", false), 0.0001f);
        assertEquals(Math.sqrt(1000 / 65535.0), HostedOverlay.windowBrightness("1000", false), 0.001);
        assertEquals(1f, HostedOverlay.windowBrightness("70000", false), 0.0001f);          // beyond the scale: full
        // never the window's off: a small level is the least the window is asked for
        assertEquals(0.02f, HostedOverlay.windowBrightness("2", false), 0.0001f);
    }

    @Test
    public void theLowestLevelAndADarkDisplayLeaveTheBrightnessToThePhone() {
        // level 0 is 1: iOS 27 darkens the panel with it and does not give the level back on a wake we can see
        assertEquals(-1f, HostedOverlay.windowBrightness("1\n", false), 0f);
        assertEquals(-1f, HostedOverlay.windowBrightness("0", false), 0f);
        assertEquals(-1f, HostedOverlay.windowBrightness("16384", true), 0f);             // the cover is up: iOS's display is off
        assertEquals(-1f, HostedOverlay.windowBrightness(null, false), 0f);
        assertEquals(-1f, HostedOverlay.windowBrightness("", false), 0f);
        assertEquals(-1f, HostedOverlay.windowBrightness("abc", false), 0f);
    }

    @Test
    public void aHapticLineIsASequenceANumberOfMillisecondsAndAnAmplitude() {
        assertArrayEquals(new long[] {3, 400, 255}, HostedOverlay.parseHaptic("3 400 255\n"));
        assertArrayEquals(new long[] {4, 0, 0}, HostedOverlay.parseHaptic("4 0 0"));            // a stop
        assertArrayEquals(new long[] {0, 0, 0}, HostedOverlay.parseHaptic("0 0 0\n"));          // what xnuhost writes at its start
        assertNull(HostedOverlay.parseHaptic(null));
        assertNull(HostedOverlay.parseHaptic(""));
        assertNull(HostedOverlay.parseHaptic("1 2"));
        assertNull(HostedOverlay.parseHaptic("1 2 3 4"));
        assertNull(HostedOverlay.parseHaptic("1 x 3"));
        assertNull(HostedOverlay.parseHaptic("1 100 256"));                                     // the amplitude is 0..255
        assertNull(HostedOverlay.parseHaptic("1 70000 100"));                                   // a minute is the most
        assertNull(HostedOverlay.parseHaptic("-1 100 100"));
    }

    @Test
    public void theBatteryStatusIsPowerSuppliesOwnText() {
        assertEquals("Charging", HostedOverlay.statusText(2));
        assertEquals("Discharging", HostedOverlay.statusText(3));
        assertEquals("Not charging", HostedOverlay.statusText(4));
        assertEquals("Full", HostedOverlay.statusText(5));
        assertEquals("Unknown", HostedOverlay.statusText(1));
        assertEquals("Unknown", HostedOverlay.statusText(99));
    }

    @Test
    public void theBatteryTreeHasTheNodesTheBridgeReads() {
        // 73 of 100, charging from USB at 31.5 degrees and 4.2 V
        Map<String, String> t = HostedOverlay.batteryTree(73, 100, 2, 2, 315, 4200, true);
        assertEquals("73\n", t.get("battery/capacity"));
        assertEquals("Charging\n", t.get("battery/status"));
        assertEquals("1\n", t.get("battery/present"));
        assertEquals("315\n", t.get("battery/temp"));
        assertEquals("4200000\n", t.get("battery/voltage_now"));                                  // microvolts, as the kernel's node
        assertEquals("1\n", t.get("usb/online"));
        assertEquals("0\n", t.get("ac/online"));
        assertEquals("0\n", t.get("wireless/online"));
        // another scale, on battery, the wall charger and the wireless one
        t = HostedOverlay.batteryTree(150, 200, 3, 0, -50, 3900, true);
        assertEquals("75\n", t.get("battery/capacity"));
        assertEquals("Discharging\n", t.get("battery/status"));
        assertEquals("0\n", t.get("usb/online"));
        assertEquals("1\n", HostedOverlay.batteryTree(50, 100, 2, 1, 0, 0, true).get("ac/online"));
        assertEquals("1\n", HostedOverlay.batteryTree(50, 100, 2, 4, 0, 0, true).get("wireless/online"));
        // a level out of range is clamped, a scale of 0 is read as percent, no battery says so
        assertEquals("100\n", HostedOverlay.batteryTree(300, 100, 2, 0, 0, 0, true).get("battery/capacity"));
        assertEquals("42\n", HostedOverlay.batteryTree(42, 0, 2, 0, 0, 0, true).get("battery/capacity"));
        assertEquals("0\n", HostedOverlay.batteryTree(50, 100, 1, 0, 0, 0, false).get("battery/present"));
    }

    @Test
    public void theTreeIsWrittenWholeAndReplacedInPlace() throws IOException {
        File root = Files.createTempDirectory("overlay").toFile();
        File tree = new File(root, "power_supply");
        HostedOverlay.writeTree(tree, HostedOverlay.batteryTree(73, 100, 3, 0, 300, 4000, true));
        assertEquals("73\n", new String(Files.readAllBytes(new File(tree, "battery/capacity").toPath()), StandardCharsets.US_ASCII));
        HostedOverlay.writeTree(tree, HostedOverlay.batteryTree(72, 100, 3, 0, 300, 4000, true));
        assertEquals("72\n", new String(Files.readAllBytes(new File(tree, "battery/capacity").toPath()), StandardCharsets.US_ASCII));
        File[] kids = new File(tree, "battery").listFiles((d, n) -> n.endsWith(".tmp"));
        assertTrue(kids != null && kids.length == 0);                                         // no temporary file stays
        delete(root);
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                delete(k);
            }
        }
        f.delete();
    }
}

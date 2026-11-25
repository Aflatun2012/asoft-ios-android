package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

/** What a port request never carries. */
public class PortFilterTest {
    @Test
    public void everyNamedWordDropsTheLineInAnyCase() {
        for (String w : PortFilter.WORDS) {
            assertFalse(w, PortFilter.passes("x." + w + "=1"));
            // (ROOT: in Turkish "serial" in capitals has a dotted İ)
            assertFalse(w, PortFilter.passes("X." + w.toUpperCase(java.util.Locale.ROOT) + "=1"));
            assertFalse(w, PortFilter.passes("in the middle of a sentence about " + w.substring(0, 1).toUpperCase(java.util.Locale.ROOT)
                    + w.substring(1)));
        }
        assertEquals(Arrays.asList("serial", "imei", "meid", "iccid", "imsi", "msisdn", "mac", "udid", "ecid", "chipid"),
                Arrays.asList(PortFilter.WORDS));
    }

    @Test
    public void thePropertiesAndNodesThatCarryTheUnit() {
        for (String line : new String[] {"ro.serialno=R5GYB4V4PKL", "ro.boot.serialno=R5GYB4V4PKL", "[ro.boot.em.did]: [x]serial",
                "persist.radio.imei=35", "gsm.sim.iccid=89", "ril.IMSI=2", "ro.ril.oem.meid=A1", "wlan.driver.macaddr=02", "ro.udid=3",
                "ecid=0x12", "gpu_chipid=7", "kgsl_file=gpu_chipid", "msisdn=+90", "/sys/class/net/wlan0/address (mac)"}) {
            assertFalse(line, PortFilter.passes(line));
        }
    }

    @Test
    public void aMacAddressShapeAndLongNumbersGoWithoutTheirWord() {
        assertFalse(PortFilter.passes("hid-aa:bb:cc:dd:ee:ff-battery"));
        assertFalse(PortFilter.passes("peer 02-00-5E-10-00-01 up"));
        assertFalse(PortFilter.passes("address AA:BB:CC:DD:EE:FF"));
        assertFalse(PortFilter.passes("subscriber 123456789012 found"));
        assertFalse(PortFilter.passes("n=35123456789012345"));
        assertTrue("ten digits are a counter, not a number", PortFilter.passes("counter=1000000000"));
        assertTrue("five pairs are not an address", PortFilter.passes("a:b:c:d:e"));
        assertTrue(PortFilter.passes("ro.vendor.version=02:00:5e"));
    }

    @Test
    public void theLinesTheRequestIsMadeOfPass() {
        for (String line : new String[] {"ro.product.model=SM-S938B", "ro.product.device=pa3q", "ro.soc.model=SM8750",
                "ro.build.fingerprint=samsung/pa3qxxx/pa3q:17/CP2A.250805.001/S938BXXSDDZJ1:user/release-keys",
                "cpu-0-0-0-usr", "policy0 related_cpus=0 1 2 3 4 5 min=384000 max=3532800", "kgsl_node=yes", "gpu_chip=0x44050a31",
                "gpu_model=Adreno830", "panel_modes=1440x3120@60,1440x3120@120", "android.hardware.bluetooth.IBluetoothHci/default",
                "device=\"sec_touchscreen\" KEY_VOLUMEUP=no", "selinux=Enforcing", "6.6.30-android15-8-31026706-abS938BXXSDDZJ1"}) {
            assertTrue(line, PortFilter.passes(line));
        }
    }

    @Test
    public void aNullLineIsNotKept() {
        assertFalse(PortFilter.passes(null));
        assertEquals(Arrays.asList("a", "c"), PortFilter.keep(Arrays.asList("a", "ro.serialno=1", "c")));
    }

    @Test
    public void theFactsRefuseAPrivateLineAndCountIt() {
        PortFacts f = new PortFacts();
        assertTrue(f.add("phone", "ro.product.model=SM-S938B"));
        assertFalse(f.add("phone", "ro.serialno=R5GYB4V4PKL"));
        assertFalse(f.add("phone", "wifi mac 02:00:00:00:00:01"));
        assertFalse("a section name is held to the same rule", f.add("serial", "a=1"));
        assertEquals(3, f.dropped());
        for (String l : f.lines()) {
            assertTrue(l, PortFilter.passes(l) || l.startsWith("# asoft"));
        }
        assertEquals(Arrays.asList(PortFacts.HEADER, "[phone]", "ro.product.model=SM-S938B"), f.lines());
    }
}

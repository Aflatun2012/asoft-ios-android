package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class RootedDeviceTest {
    private static final String NOT_SUPPORTED_PREFIX =
            "Not supported on this phone yet: it is made for the Galaxy S24 Ultra and the Galaxy S25 Ultra, and this is ";

    private static RootedDevice.Phone phone(String m, String d, String s) {
        return new RootedDevice.Phone(m, d, s);
    }

    @Test
    public void tableAsGiven() {
        assertEquals(2, RootedDevice.PHONES.length);
        assertEquals(Arrays.asList("SM-S928", "e3q", "SM8650", "Galaxy S24 Ultra"), Arrays.asList(RootedDevice.PHONES[0]));
        assertEquals(Arrays.asList("SM-S938", "pa3q", "SM8750", "Galaxy S25 Ultra"), Arrays.asList(RootedDevice.PHONES[1]));
    }

    @Test
    public void bothRowsFit() {
        assertTrue(RootedDevice.fits(phone("SM-S928", "e3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("SM-S938", "pa3q", "SM8750")));
        assertNull(RootedDevice.whyNot(phone("SM-S938", "pa3q", "SM8750")));
    }

    @Test
    public void longerModelWithThePrefixFits() {
        assertTrue(RootedDevice.fits(phone("SM-S938B", "pa3q", "SM8750")));
        assertTrue(RootedDevice.fits(phone("SM-S928U1", "e3q", "SM8650")));
        assertTrue(RootedDevice.fits(phone("  SM-S938B ", " pa3q ", " SM8750 ")));
    }

    @Test
    public void rightPrefixWrongDeviceOrSoc() {
        assertEquals("iOS 27 runs on the Galaxy S25 Ultra (pa3q, SM8750); this SM-S938 is pa3qxx, SM8750.",
                RootedDevice.whyNot(phone("SM-S938B", "pa3qxx", "SM8750")));
        assertEquals("iOS 27 runs on the Galaxy S24 Ultra (e3q, SM8650); this SM-S928 is e3q, SM8550.",
                RootedDevice.whyNot(phone("SM-S928B", "e3q", "SM8550")));
        assertFalse(RootedDevice.fits(phone("SM-S928B", "pa3q", "SM8750")));
        assertEquals("iOS 27 runs on the Galaxy S24 Ultra (e3q, SM8650); this SM-S928 is ?, ?.",
                RootedDevice.whyNot(phone("SM-S928B", "", null)));
    }

    @Test
    public void anotherPhone() {
        assertEquals(NOT_SUPPORTED_PREFIX + "SM-S918B (dm3q, SM8550).",
                RootedDevice.whyNot(phone("SM-S918B", "dm3q", "SM8550")));
        assertFalse(RootedDevice.fits(phone("Pixel 8", "shiba", "Tensor G3")));
        // The prefix must be at the start, and the case matters.
        assertFalse(RootedDevice.fits(phone("xSM-S928", "e3q", "SM8650")));
        assertFalse(RootedDevice.fits(phone("sm-s928", "e3q", "SM8650")));
    }

    @Test
    public void emptyAndNullFields() {
        assertEquals(NOT_SUPPORTED_PREFIX + "unknown model (?, ?).", RootedDevice.whyNot(phone("", "", "")));
        assertEquals(NOT_SUPPORTED_PREFIX + "unknown model (?, ?).", RootedDevice.whyNot(phone(null, null, null)));
        assertFalse(RootedDevice.fits(phone("SM-S928", null, null)));
    }

    @Test
    public void describe() {
        assertEquals("SM-S938B (pa3q, SM8750)", phone("SM-S938B", "pa3q", "SM8750").describe());
        assertEquals("unknown model (?, ?)", phone(null, "", " ").describe());
        assertEquals("X (?, SM1)", phone(" X ", null, "SM1").describe());
        assertEquals("SM-S928 (e3q, ?)", phone("SM-S928", "e3q", null).describe());
    }

    @Test
    public void fieldsAreTrimmed() {
        RootedDevice.Phone p = phone(" a ", " b ", " c ");
        assertEquals("a", p.model);
        assertEquals("b", p.device);
        assertEquals("c", p.soc);
    }

    @Test
    public void hereIsReadOnce() {
        RootedDevice.Phone first = RootedDevice.here();
        assertNotNull(first);
        // Kept when its reading was sure; on a PC getprop does not exist, so the reading is repeated: same values.
        RootedDevice.Phone second = RootedDevice.here();
        assertEquals(first.model, second.model);
        assertEquals(first.device, second.device);
        assertEquals(first.soc, second.soc);
    }

    @Test
    public void aNullPhoneIsThreeEmptyFields() {
        assertEquals(RootedDevice.whyNot(phone("", "", "")), RootedDevice.whyNot(null));
        assertFalse(RootedDevice.fits(null));
    }
}

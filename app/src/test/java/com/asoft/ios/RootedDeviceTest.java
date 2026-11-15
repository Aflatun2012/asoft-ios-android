package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RootedDeviceTest {
    private static RootedDevice.Phone phone(String model, String device, String soc) {
        return new RootedDevice.Phone(model, device, soc);
    }

    @Test
    public void theGalaxyS25UltraIsOffered() {
        assertNull(RootedDevice.problem(phone("SM-S938B", "pa3q", "SM8750")));
        assertTrue(RootedDevice.supported(phone("SM-S938B", "pa3q", "SM8750")));
    }

    @Test
    public void otherVariantsOfTheS25UltraAreOfferedToo() {
        // the script checks the model by its prefix, as the app does
        for (String m : new String[] {"SM-S938U", "SM-S938N", "SM-S938U1", "SM-S938W"}) {
            assertTrue(m, RootedDevice.supported(phone(m, "pa3q", "SM8750")));
        }
    }

    @Test
    public void theGalaxyS24UltraIsOffered() {
        assertTrue(RootedDevice.supported(phone("SM-S928B", "e3q", "SM8650")));
    }

    @Test
    public void aModelWithTheWrongDeviceOrChipIsNotOffered() {
        String s25 = RootedDevice.problem(phone("SM-S938B", "e3q", "SM8750"));
        assertNotNull(s25);
        assertTrue(s25, s25.contains("Galaxy S25 Ultra"));
        assertNotNull(RootedDevice.problem(phone("SM-S938B", "pa3q", "SM8650")));
        assertNotNull(RootedDevice.problem(phone("SM-S938B", "pa3q", "")));
        String s24 = RootedDevice.problem(phone("SM-S928B", "pa3q", "SM8650"));
        assertNotNull(s24);
        assertTrue(s24, s24.contains("Galaxy S24 Ultra"));
    }

    @Test
    public void otherPhonesAreNotSupportedYet() {
        for (RootedDevice.Phone p : new RootedDevice.Phone[] {
            phone("SM-S931B", "pa1q", "SM8750"),     // Galaxy S25
            phone("SM-S918B", "dm3q", "SM8550"),     // Galaxy S23 Ultra
            phone("Pixel 9 Pro", "caiman", "Tensor G4"),
            phone("", "", ""),
            phone(null, null, null),
        }) {
            String why = RootedDevice.problem(p);
            assertNotNull(p.label(), why);
            assertTrue(why, why.startsWith("Not supported on this phone yet"));
            assertFalse(RootedDevice.supported(p));
        }
    }

    @Test
    public void theWordsNameThePhone() {
        assertEquals("SM-S931B (pa1q, SM8750)", phone("SM-S931B", "pa1q", "SM8750").label());
        assertEquals("unknown model (?, ?)", phone(null, null, null).label());
    }
}

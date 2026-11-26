package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PairingInputTest {
    @Test
    public void sixDigitsAreTheCode() {
        PairingInput r = PairingInput.parse("123456", "", false);
        assertTrue(r.ok());
        assertEquals("123456", r.code);
        assertEquals(0, r.port);
        assertNull(r.error);
    }

    @Test
    public void spacesAreIgnored() {
        assertEquals("123456", PairingInput.parse(" 123 456 ", null, false).code);
        assertEquals("012345", PairingInput.parse("0 1 2 3 4 5", null, false).code);
    }

    @Test
    public void wrongCodesGiveClearErrors() {
        assertFalse(PairingInput.parse("", "", false).ok());
        assertTrue(PairingInput.parse("", "", false).error.contains("six digits"));
        assertTrue(PairingInput.parse("12345", "", false).error.contains("you typed 5"));
        assertTrue(PairingInput.parse("1234567", "", false).error.contains("you typed 7"));
        assertTrue(PairingInput.parse("12a456", "", false).error.contains("digits only"));
        assertTrue(PairingInput.parse(null, "", false).error.contains("six digits"));
    }

    @Test
    public void thePortIsOptionalWhenTheServiceFoundIt() {
        PairingInput r = PairingInput.parse("123456", "  ", false);
        assertTrue(r.ok());
        assertEquals(0, r.port);
    }

    @Test
    public void thePortIsRequiredWhenTheServiceDidNotFindIt() {
        PairingInput r = PairingInput.parse("123456", "", true);
        assertFalse(r.ok());
        assertTrue(r.error, r.error.contains("port"));
    }

    @Test
    public void aTypedPortIsOneToSixtyFiveThousand() {
        assertEquals(37215, PairingInput.parse("123456", " 37215 ", true).port);
        assertEquals(37215, PairingInput.parse("123456", "37215", false).port);
        assertEquals(1, PairingInput.parse("123456", "1", false).port);
        assertEquals(65535, PairingInput.parse("123456", "65535", false).port);
        assertFalse(PairingInput.parse("123456", "0", false).ok());
        assertFalse(PairingInput.parse("123456", "65536", false).ok());
        assertTrue(PairingInput.parse("123456", "65536", false).error.contains("1 and 65535"));
        assertFalse(PairingInput.parse("123456", "99999999", false).ok());
        assertFalse(PairingInput.parse("123456", "-5", false).ok());
        assertFalse(PairingInput.parse("123456", "37215x", false).ok());
        assertFalse(PairingInput.parse("123456", "192.168.1.5:37215", false).ok());
    }

    @Test
    public void thePortErrorsAreMarkedForThePortField() {
        assertTrue(PairingInput.parse("123456", "", true).portError);
        assertTrue(PairingInput.parse("123456", "0", false).portError);
        assertFalse(PairingInput.parse("1234", "", true).portError);
        assertFalse(PairingInput.parse("123456", "37215", true).portError);
    }

    @Test
    public void aBadCodeIsReportedBeforeABadPort() {
        assertTrue(PairingInput.parse("12", "zz", true).error.contains("six digits"));
    }
}

package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

/** The words the hosted setup's screens share (HostedSetupText), and that no screen says iOS 27 starts from an unfinished set. */
public class HostedSetupTextTest {
    /** JUnit's working directory is the app/ module folder. */
    private static final File PINS = new File("../setup/hosted27.json");

    @Test
    public void everyMemberOfThePlanHasAFriendlyName() throws IOException {
        HostedSetupPlan plan = HostedSetupPlan.load(PINS);
        Set<String> seen = new HashSet<>();
        for (HostedSetupPlan.Member m : plan.members) {
            String name = HostedSetupText.memberName(m.role, "\u0000fallback");
            assertNotEquals("no friendly name for the role " + m.role, "\u0000fallback", name);
            assertFalse(name.isEmpty());
            // two members must not read as the same row
            assertTrue("two members are called " + name, seen.add(name));
        }
        assertEquals(13, seen.size());
    }

    @Test
    public void theHomePanelAndTheSetUpSectionSayNative() {
        // the label that sets iOS 27 apart from the two emulated systems, and the section's name with it
        assertEquals("Native", HostedSetupText.NATIVE_TAG);
        assertTrue(HostedSetupText.SECTION_NAME.contains("native"));
        assertTrue(HostedSetupText.SECTION_NAME.contains("experimental"));
        // what it promises: the phone's own CPU and GPU and no root, and that it is experimental and a dev build
        assertTrue(HostedSetupText.PANEL_SUBTITLE.contains("no root"));
        assertTrue(HostedSetupText.PANEL_SUBTITLE.contains("Experimental"));
        assertFalse(HostedSetupText.PANEL_SUBTITLE.contains("emulat") && !HostedSetupText.PANEL_SUBTITLE.contains("no emulat"));
    }

    @Test
    public void aRoleWithoutAFriendlyNameShowsTheFileName() {
        assertEquals("043-1-2.dmg", HostedSetupText.memberName("future-role", "043-1-2.dmg"));
    }

    @Test
    public void theThreeImagesAreNamedForWhatTheyAre() {
        assertTrue(HostedSetupText.memberName("os", "").startsWith("OS image"));
        assertTrue(HostedSetupText.memberName("systemos", "").startsWith("SystemOS image"));
        assertTrue(HostedSetupText.memberName("app", "").startsWith("AppOS image"));
    }

    @Test
    public void theBannerAndTheNotificationSayStartOnlyForAWholeSet() {
        assertEquals("iOS 27's image set is made. Start it from the home screen.", HostedSetupText.banner(true));
        assertEquals("The setup steps are done, but the image set is not whole.", HostedSetupText.banner(false));
        assertFalse(HostedSetupText.banner(false).toLowerCase().contains("start it"));
        assertEquals("iOS 27's image set is made: open ASoftware iOS and start iOS 27", HostedSetupText.notification(true));
        assertEquals("The setup steps are done, but the image set is not whole", HostedSetupText.notification(false));
        assertFalse(HostedSetupText.notification(false).toLowerCase().contains("start"));
    }

    @Test
    public void theHomePanelSaysWhereTheSetComesFrom() {
        // every step done and a file gone since: what the check found, nothing about starting
        assertEquals("The setup steps are done, but the image set is not whole: manifest.json is missing from the image set",
                HostedSetupText.panelDetail(true, "manifest.json is missing from the image set", "/data/hosted27/image"));
        assertEquals("The setup steps are done, but the image set is not whole", HostedSetupText.notWhole(""));
        assertFalse(HostedSetupText.panelDetail(true, "os.img is missing", "/data/hosted27/image").toLowerCase().contains("start"));
        // no word of the four-step days: the seed and the kernel are made by steps now
        assertFalse(HostedSetupText.PARTIAL.contains("still to come"));
        // nothing there at all: the way in, and no file path on the home screen
        String none = HostedSetupText.panelDetail(false, "No image set: /data/hosted27/image is not there", "/data/hosted27/image");
        assertTrue(none, none.startsWith("iOS 27 is not set up yet"));
        assertTrue(none, none.contains("Set up"));
        assertFalse(none, none.contains("/data"));
        // some files there (a set copied in by hand, or one that lost a file): what the check found, then Set up or a hand copy
        String some = HostedSetupText.panelDetail(false, "os.img is missing (10.4 GB)", "/data/hosted27/image");
        assertTrue(some, some.startsWith("os.img is missing (10.4 GB)\n"));
        assertTrue(some, some.contains("Set up"));
        assertTrue(some, some.contains("copied by hand"));
        assertTrue(some, some.endsWith("/data/hosted27/image"));
    }
}

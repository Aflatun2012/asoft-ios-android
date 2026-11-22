package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The setup's three targets ("ios16", "a26", "hosted27") where they are told apart by plain functions: which steps
 * pause, the notification's titles, the record's labels and header, and where the finished run's times are kept. The
 * iOS 16 and iOS 26 / watchOS answers are pinned as they were before the third target came, so that adding it moved
 * nothing for them.
 */
public class SetupTargetTest {
    @Test
    public void hostedTargetIsTheStepGroup() {
        // the service's target and the step ids' prefix are one word: "hosted27:fetch" belongs to target "hosted27"
        assertEquals(PhoneSetupHosted.GROUP, SetupService.HOSTED27);
        assertEquals("hosted27", SetupService.HOSTED27);
    }

    @Test
    public void onlyTheDownloadsTheDecryptAndTheSeedJobOfTheHostedSetupPause() {
        assertTrue(SetupService.pausable("hosted27:fetch"));
        assertTrue(SetupService.pausable("hosted27:decrypt"));
        // the helper files are a small download of their own; the seed is a helper VM job, which is held and goes on
        assertTrue(SetupService.pausable("hosted27:kit"));
        assertTrue(SetupService.pausable("hosted27:seed"));
        // the hash lists and the check read 17 GB in one go: they must not be offered a Pause; nor the kernel and the manifest
        assertFalse(SetupService.pausable("hosted27:hashes"));
        assertFalse(SetupService.pausable("hosted27:verify"));
        assertFalse(SetupService.pausable("hosted27:kernel"));
        assertFalse(SetupService.pausable("hosted27:manifest"));
        // every step of the table is decided, whatever a later step is called
        for (String[] s : PhoneSetupHosted.STEPS) {
            boolean expected = s[0].equals("fetch") || s[0].equals("decrypt") || s[0].equals("kit") || s[0].equals("seed");
            assertEquals(s[0], expected, SetupService.pausable("hosted27:" + s[0]));
        }
    }

    @Test
    public void whatPausedBeforeStillPauses() {
        // iOS 16: its download pauses, a helper VM step and the first start do not
        assertTrue(SetupService.pausable("ipsw"));
        assertTrue(SetupService.pausable(""));
        for (String s : new String[] {"payload", "disk", "pack", "install", "firststart"}) {
            assertFalse(s, SetupService.pausable(s));
        }
        // iOS 26 / watchOS: downloads, decrypts and helper VM jobs pause; the boots, the pack and the unpack do not
        for (String s : new String[] {"shared:fetch", "shared:build", "ios26:fetch", "ios26:decrypt", "ios26:rootfs", "ios26:partition",
                "ios26:persona", "ios26:activation", "ios26:apps", "ios26:gpu", "ios26:locale", "watchos:fetch", "watchos:decrypt",
                "watchos:prep", "watchos:rootfs", "watchos:patches", "watchos:activation"}) {
            assertTrue(s, SetupService.pausable(s));
        }
        for (String s : new String[] {"shared:unpack", "ios26:firstboot", "ios26:wallpaper", "ios26:pack", "watchos:firstboot",
                "watchos:pack"}) {
            assertFalse(s, SetupService.pausable(s));
        }
    }

    @Test
    public void theDownloadKeepsItsStepForTheTargetsWithSteps() {
        assertTrue(SetupService.keepsStep("a26"));
        assertTrue(SetupService.keepsStep("hosted27"));
        assertFalse(SetupService.keepsStep("ios16"));
    }

    @Test
    public void notificationTitles() {
        assertEquals("Installing iOS 16", SetupService.title("ios16", false));
        assertEquals("iOS 16 is set up", SetupService.title("ios16", true));
        assertEquals("Installing iOS 26 / watchOS", SetupService.title("a26", false));
        assertEquals("iOS 26 / watchOS are set up", SetupService.title("a26", true));
        assertEquals("Installing iOS 27", SetupService.title("hosted27", false));
        assertEquals("iOS 27's image set is made", SetupService.title("hosted27", true));
    }

    @Test
    public void stepLabelsOfIos16AreUnchanged() {
        assertEquals("Download from Apple", SetupRecord.label("ios16", "ipsw"));
        assertEquals("Build the iOS disk", SetupRecord.label("ios16", "disk"));
        assertEquals("First start of iOS (once, about 40 min)", SetupRecord.label("ios16", "firststart"));
        assertEquals("its start", SetupRecord.label("ios16", ""));
        assertEquals("odd", SetupRecord.label("ios16", "odd"));
    }

    @Test
    public void stepLabelsOfIos26AreUnchanged() {
        assertEquals("Copy iOS onto its disk (helper VM, about 30 min)", SetupRecord.label("a26", "ios26:rootfs"));
        assertEquals("Decrypt the watchOS image", SetupRecord.label("a26", "watchos:decrypt"));
        assertEquals("Unpack the kernel, firmware and device tree", SetupRecord.label("a26", "shared:unpack"));
        assertEquals("its start", SetupRecord.label("a26", ""));
        assertEquals("ios26:nope", SetupRecord.label("a26", "ios26:nope"));
        assertEquals("plain", SetupRecord.label("a26", "plain"));
    }

    @Test
    public void stepLabelsOfTheHostedSetupComeFromItsTable() {
        for (String[] s : PhoneSetupHosted.STEPS) {
            assertEquals(s[1], SetupRecord.label("hosted27", "hosted27:" + s[0]));
        }
        assertEquals("Decrypt the OS and SystemOS images", SetupRecord.label("hosted27", "hosted27:decrypt"));
        assertEquals("its start", SetupRecord.label("hosted27", ""));
        assertEquals("hosted27:nope", SetupRecord.label("hosted27", "hosted27:nope"));
        // a step of another target's is not this table's
        assertEquals("ios26:rootfs", SetupRecord.label("hosted27", "ios26:rootfs"));
        assertEquals("decrypt", SetupRecord.label("hosted27", "decrypt"));
    }

    @Test
    public void theRecordNamesTheSystem() {
        assertEquals("iOS 16", SetupRecord.system("ios16", "disk"));
        assertEquals("iOS 26", SetupRecord.system("a26", "ios26:rootfs"));
        assertEquals("watchOS", SetupRecord.system("a26", "watchos:rootfs"));
        assertEquals("iOS 26 / watchOS (shared part)", SetupRecord.system("a26", "shared:fetch"));
        assertEquals("iOS 26 / watchOS (shared part)", SetupRecord.system("a26", ""));
        assertEquals("iOS 27", SetupRecord.system("hosted27", "hosted27:fetch"));
        assertEquals("iOS 27", SetupRecord.system("hosted27", ""));
    }

    @Test
    public void theRecordsOsHeader() {
        assertEquals(Guest.IOS16, SetupRecord.osValue("ios16", "disk"));
        assertEquals(Guest.IOS26, SetupRecord.osValue("a26", "ios26:rootfs"));
        assertEquals(Guest.IOS26, SetupRecord.osValue("a26", "shared:fetch"));
        assertEquals(Guest.WATCH, SetupRecord.osValue("a26", "watchos:rootfs"));
        // iOS 27 has no Guest number; its own version is 27, which is Guest.WATCH's number too: a setup record is of the kind
        // "setup" and CrashReport reads the os of guest records only (latestFor, pendingFor)
        assertEquals(27, SetupRecord.osValue("hosted27", "hosted27:fetch"));
    }

    @Test
    public void whereTheFinishedRunsTimesAreKept() {
        assertEquals("setup.ios16", WorksReport.setupKey("ios16"));
        assertEquals("setup.a26", WorksReport.setupKey("a26"));
        assertEquals("setup.hosted27", WorksReport.setupKey("hosted27"));
    }
}

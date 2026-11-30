package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** iOS 26's setup without the DataMigration boot: the switch, the apps step's record, the boot's seed check. */
public class NoDataMigrationTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void beforeTheAppsStepTheSwitchDecides() {
        assertTrue(NoDataMigration.decide(false, null, true));
        assertFalse(NoDataMigration.decide(false, null, false));
        // a record left from an earlier run does not count before the step is done (iosApps deletes it at its start)
        assertTrue(NoDataMigration.decide(false, Boolean.FALSE, true));
    }

    @Test
    public void afterTheAppsStepTheRecordDecides() {
        assertTrue(NoDataMigration.decide(true, Boolean.TRUE, false));
        assertFalse(NoDataMigration.decide(true, Boolean.FALSE, true));
        // apps done by a build without the switch: no seed in that disk, DataMigration runs
        assertFalse(NoDataMigration.decide(true, null, true));
    }

    @Test
    public void theSwitchIsOpenOnlyBeforeTheAppsStep() {
        assertTrue(NoDataMigration.open(false, false));
        assertFalse(NoDataMigration.open(false, true));
        assertFalse(NoDataMigration.open(true, false));
    }

    @Test
    public void recordRoundTrip() throws Exception {
        File f = new File(tmp.getRoot(), "phone/" + NoDataMigration.RECORD);
        assertNull(NoDataMigration.readRecord(f));
        NoDataMigration.writeRecord(f, true);
        assertEquals(Boolean.TRUE, NoDataMigration.readRecord(f));
        NoDataMigration.writeRecord(f, false);
        assertEquals(Boolean.FALSE, NoDataMigration.readRecord(f));
        Files.write(f.toPath(), "1\n".getBytes(StandardCharsets.US_ASCII));
        assertEquals(Boolean.TRUE, NoDataMigration.readRecord(f));
        Files.write(f.toPath(), "yes".getBytes(StandardCharsets.US_ASCII));
        assertNull(NoDataMigration.readRecord(f));
    }

    @Test
    public void seedFromThePlistAnswer() {
        // root26-nodm.py writes a binary plist: the key's name is in it as text
        assertEquals(NoDataMigration.Seed.SEEDED, NoDataMigration.seed("bplist00Ò\u0001\u0002_\u0010\u0011LastSystemVersionU23G90", false));
        assertEquals(NoDataMigration.Seed.MISSING, NoDataMigration.seed("bplist00Ñ\u0001_\u0010\u0015DMUserDataDisposition", false));
        assertEquals(NoDataMigration.Seed.MISSING, NoDataMigration.seed("cat: /var/mobile/Library/Preferences/com.apple.migration.plist: No such file", false));
        assertEquals(NoDataMigration.Seed.UNKNOWN, NoDataMigration.seed(null, false));
        // an answer that came after run() had sent the command again (the console saw it)
        assertEquals(NoDataMigration.Seed.SEEDED, NoDataMigration.seed(null, true));
    }

    @Test
    public void titles() {
        assertEquals(NoDataMigration.TITLE_DM, NoDataMigration.title(false));
        assertTrue(NoDataMigration.title(true).contains("no DataMigration"));
        // the step list's own title is the DataMigration one (records and tests of older runs name it)
        for (String[] s : PhoneSetup26.steps(PhoneSetup26.IOS26)) {
            if ("wallpaper".equals(s[0])) {
                assertEquals(NoDataMigration.TITLE_DM, s[1]);
            }
        }
    }

    @Test
    public void recordText() {
        assertTrue(NoDataMigration.recordText(true, Boolean.TRUE, false).startsWith("left out"));
        assertTrue(NoDataMigration.recordText(true, null, true).startsWith("DataMigration boot"));
        assertTrue(NoDataMigration.recordText(false, null, true).startsWith("to be left out"));
    }

    @Test
    public void theAppsJobHandsTheSwitchToApplyStaged() throws Exception {
        String job = new String(Files.readAllBytes(new File("../setup/phone/jobs/ios26-apps.sh").toPath()), StandardCharsets.UTF_8);
        assertTrue(job.contains("export ASOFT_NODM={NODM}"));
        // before the step bodies that run apply-staged.sh (apps-put)
        assertTrue(job.indexOf("export ASOFT_NODM={NODM}") < job.indexOf("step apps-put"));
    }

    @Test
    public void filledJobLine() {
        java.util.Map<String, String> v = new java.util.LinkedHashMap<>();
        v.put("NODM", "1");
        assertEquals("export ASOFT_NODM=1\n", PhoneSetup26.fill("export ASOFT_NODM={NODM}\n", v));
    }

    @Test
    public void firstFrameWaitIsLongerWithoutDataMigration() {
        assertTrue(SetupLimits.NODM_FIRST_FRAME_MS > 60 * SetupLimits.MIN);
        assertTrue(SetupLimits.NODM_FIRST_FRAME_MS >= 9L * NoDataMigration.PC_FIRST_FRAME_MIN * SetupLimits.MIN);
    }
}

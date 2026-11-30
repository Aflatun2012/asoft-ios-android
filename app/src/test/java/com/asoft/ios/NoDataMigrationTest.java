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
        assertTrue(NoDataMigration.decide(false, null, true, false, null));
        assertFalse(NoDataMigration.decide(false, null, false, false, null));
        // a record left from an earlier run does not count before the step is done (iosApps deletes it at its start)
        assertFalse(NoDataMigration.decide(false, Boolean.TRUE, false, false, null));
        assertTrue(NoDataMigration.decide(false, Boolean.FALSE, true, false, null));
    }

    @Test
    public void afterTheAppsStepTheSeedStaysAndTheSwitchCanStillAddIt() {
        // the apps step wrote the seed: the disk has it whatever the switch says now
        assertTrue(NoDataMigration.decide(true, Boolean.TRUE, false, false, null));
        // apps done with the box off: the switch decides whether the seed is written before the second boot
        assertTrue(NoDataMigration.decide(true, Boolean.FALSE, true, false, null));
        assertFalse(NoDataMigration.decide(true, Boolean.FALSE, false, false, null));
        // apps done by a build without the switch (0.1.7: no record): the same, and the switch is on unless turned off
        assertTrue(NoDataMigration.decide(true, null, true, false, null));
        assertFalse(NoDataMigration.decide(true, null, false, false, null));
    }

    @Test
    public void afterTheSecondBootItsOwnRecordDecides() {
        assertTrue(NoDataMigration.decide(true, null, false, true, Boolean.TRUE));
        // the switch was on but the boot ran DataMigration (the seed could not be written, or was not there at the boot)
        assertFalse(NoDataMigration.decide(true, Boolean.TRUE, true, true, Boolean.FALSE));
        // a second boot of a build before its record: the apps step's record stands (0.1.7: none, DataMigration)
        assertTrue(NoDataMigration.decide(true, Boolean.TRUE, false, true, null));
        assertFalse(NoDataMigration.decide(true, null, true, true, null));
    }

    @Test
    public void theSecondBootsPlan() {
        assertEquals(NoDataMigration.Plan.SEEDED, NoDataMigration.plan(Boolean.TRUE, false));
        assertEquals(NoDataMigration.Plan.SEEDED, NoDataMigration.plan(Boolean.TRUE, true));
        // a setup begun on 0.1.7 that stopped at DataMigration: no record, the switch on by default
        assertTrue(NoDataMigration.DEFAULT);
        assertEquals(NoDataMigration.Plan.LATE, NoDataMigration.plan(null, NoDataMigration.DEFAULT));
        assertEquals(NoDataMigration.Plan.LATE, NoDataMigration.plan(Boolean.FALSE, true));
        assertEquals(NoDataMigration.Plan.MIGRATE, NoDataMigration.plan(null, false));
        assertEquals(NoDataMigration.Plan.MIGRATE, NoDataMigration.plan(Boolean.FALSE, false));
    }

    @Test
    public void theSwitchIsOpenUntilTheSeedIsInTheDiskOrTheSecondBootRuns() {
        // open(appsRunning, appsDone, apps, wallRunning, wallDone)
        assertTrue(NoDataMigration.open(false, false, null, false, false));
        assertFalse(NoDataMigration.open(true, false, null, false, false));
        // the apps step wrote the seed: the disk keeps it
        assertFalse(NoDataMigration.open(false, true, Boolean.TRUE, false, false));
        // apps done without it (the box off, or 0.1.7): still open, the second boot reads it
        assertTrue(NoDataMigration.open(false, true, Boolean.FALSE, false, false));
        assertTrue(NoDataMigration.open(false, true, null, false, false));
        assertFalse(NoDataMigration.open(false, true, null, true, false));
        assertFalse(NoDataMigration.open(false, true, null, false, true));
    }

    @Test
    public void lateMeansAppsDoneWithoutTheSeedAndTheSecondBootToCome() {
        assertTrue(NoDataMigration.late(true, null, false));
        assertTrue(NoDataMigration.late(true, Boolean.FALSE, false));
        assertFalse(NoDataMigration.late(true, Boolean.TRUE, false));
        assertFalse(NoDataMigration.late(false, null, false));
        assertFalse(NoDataMigration.late(true, null, true));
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
        assertTrue(NoDataMigration.recordText(true, Boolean.TRUE, false, false, null).startsWith("left out"));
        assertTrue(NoDataMigration.recordText(false, null, true, false, null).startsWith("to be left out"));
        assertTrue(NoDataMigration.recordText(false, null, false, false, null).startsWith("DataMigration boot"));
        // apps done without the seed: what the second boot will do follows the switch
        assertTrue(NoDataMigration.recordText(true, null, true, false, null).startsWith("to be left out"));
        assertTrue(NoDataMigration.recordText(true, null, true, false, null).contains("before the second boot"));
        assertTrue(NoDataMigration.recordText(true, null, false, false, null).startsWith("DataMigration boot"));
        assertTrue(NoDataMigration.recordText(true, Boolean.FALSE, false, false, null).contains("switch off at the apps step"));
        // after the second boot: what it did
        assertTrue(NoDataMigration.recordText(true, null, true, true, Boolean.TRUE).startsWith("left out"));
        assertTrue(NoDataMigration.recordText(true, null, true, true, Boolean.TRUE).contains("before the second boot"));
        assertTrue(NoDataMigration.recordText(true, Boolean.TRUE, true, true, Boolean.TRUE).contains("the apps step wrote"));
        assertTrue(NoDataMigration.recordText(true, null, true, true, Boolean.FALSE).startsWith("DataMigration boot (the switch was on"));
        assertEquals("DataMigration boot", NoDataMigration.recordText(true, null, false, true, Boolean.FALSE));
        // a second boot of a build before its record
        assertTrue(NoDataMigration.recordText(true, null, true, true, null).startsWith("DataMigration boot (apps step done without"));
        assertTrue(NoDataMigration.recordText(true, Boolean.TRUE, false, true, null).startsWith("left out"));
    }

    @Test
    public void wallRecordRoundTrip() throws Exception {
        File f = new File(tmp.getRoot(), "phone/" + NoDataMigration.WALL_RECORD);
        assertNull(NoDataMigration.readRecord(f));
        NoDataMigration.writeRecord(f, false);
        assertEquals(Boolean.FALSE, NoDataMigration.readRecord(f));
        NoDataMigration.writeRecord(f, true);
        assertEquals(Boolean.TRUE, NoDataMigration.readRecord(f));
        assertFalse(NoDataMigration.RECORD.equals(NoDataMigration.WALL_RECORD));
    }

    @Test
    public void theLateSeedJobRunsTheSameScriptOnTheSecondBootsLayer() throws Exception {
        String job = new String(Files.readAllBytes(new File("../setup/phone/jobs/ios26-nodm.sh").toPath()), StandardCharsets.UTF_8);
        assertFalse("LF line ends: the helper VM's bash reads it", job.indexOf('\r') >= 0);
        // the disk PhoneSetup26.lateSeed hands it, mounted as every job mounts the root
        assertTrue(job.contains("in_root root.qcow2 <<'SEED'\n"));
        // the script the apps job runs through apply-staged.sh, on the mounted root; isolated like the phone's other scripts
        assertTrue(job.contains("python3 -I $S/root26-nodm.py $R\n"));
        assertTrue(job.contains("\nSEED\n"));
        // nothing for the app to fill in (lateSeed sets no variables)
        assertEquals(job, PhoneSetup26.fill(job, new java.util.LinkedHashMap<>()));
        assertFalse(java.util.regex.Pattern.compile("[{][A-Z0-9_]+[}]").matcher(job).find());
        // its progress stays below the boot's own, so the step's bar does not jump back when the boot starts
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^progress ([0-9]+) ").matcher(job);
        int n = 0;
        while (m.find()) {
            n++;
            assertTrue(Integer.parseInt(m.group(1)) <= 5);
        }
        assertTrue(n >= 1);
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

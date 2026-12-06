package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HostArchTest {
    @Test
    public void armPhonesPass() {
        assertFalse(HostArch.notArm(new String[] {"arm64-v8a", "armeabi-v7a", "armeabi"}));
        assertFalse(HostArch.notArm(new String[] {"arm64-v8a"}));
    }

    @Test
    public void pcEmulatorsAreRefused() {
        // plain x86 emulator
        assertTrue(HostArch.notArm(new String[] {"x86_64", "x86"}));
        // BlueStacks (issue #574): x86 host translating ARM, arm64-v8a listed after its own ABIs
        assertTrue(HostArch.notArm(new String[] {"x86_64", "x86", "arm64-v8a", "armeabi-v7a", "armeabi"}));
        // 32-bit ARM only
        assertTrue(HostArch.notArm(new String[] {"armeabi-v7a", "armeabi"}));
    }

    @Test
    public void unknownListIsNotRefused() {
        assertFalse(HostArch.notArm(null));
        assertFalse(HostArch.notArm(new String[0]));
    }

    @Test
    public void helperExit127CarriesTheHint() {
        String f = CrashText.helperFailure(-1, 127 << 8, null, "unpacking", "");
        assertTrue(f, f.startsWith("the helper VM's QEMU ended with exit code 127 while unpacking"));
        assertTrue(f, f.contains("Android emulator on a PC"));
        assertTrue(f, f.contains("https://github.com/alpersamur3/asoft-ios"));
        // other codes stay as they were
        assertEquals("the helper VM's QEMU ended with exit code 1", CrashText.helperFailure(-1, 1 << 8, null, "", ""));
    }
}

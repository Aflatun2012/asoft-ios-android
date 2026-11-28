package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Which processes count as a QEMU an app process before left running (A#480), and what the log says of one. */
public class LeftoverQemuTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final int SELF = 9000;
    private static final String LIB = "/data/app/~~x==/com.asoft.ios-y==/lib/arm64/";

    /** iOS 16's command line, the parts that matter (Guest.start). */
    private static String[] ios16() {
        return new String[] {LIB + "libqemu.so", "-M", "virt,gic-version=3,memory-backend=m0", "-smp", "4",
                "-qmp", "unix:/data/user/0/com.asoft.ios/files/run/qmp.sock,server,nowait",
                "-serial", "file:/data/user/0/com.asoft.ios/files/run/serial.txt",
                "-device", "loader,file=/data/user/0/com.asoft.ios/files/guest/ram.bin,addr=0x100000000,force-raw=on",
                "-drive", "file=/data/user/0/com.asoft.ios/files/ios16-user.qcow2,if=none,id=root,cache=none,format=qcow2"};
    }

    private static String[] ios26() {
        return new String[] {LIB + "libqemu26.so", "-M", "vresearch", "-qmp", "unix:/data/user/0/com.asoft.ios/files/run/qmp.sock,server,nowait",
                "-drive", "file=/data/user/0/com.asoft.ios/files/ios26-user.qcow2,if=none,id=root,format=qcow2",
                "-drive", "if=none,id=nv,format=raw,file=/data/user/0/com.asoft.ios/files/a26/nvram.bin"};
    }

    private static String[] helper() {
        return new String[] {LIB + "libqemu.so", "-M", "virt", "-kernel", "/data/user/0/com.asoft.ios/files/setup/helper/Image",
                "-append", "console=ttyAMA0 asoft.job=build-root quiet",
                "-drive", "file=/data/user/0/com.asoft.ios/files/work/root.img,if=none,id=d0,format=raw"};
    }

    private static LeftoverQemu.Proc p(int pid, int parent, String... argv) {
        return new LeftoverQemu.Proc(pid, parent, argv);
    }

    private static List<Integer> pids(List<LeftoverQemu.Proc> l) {
        List<Integer> out = new ArrayList<>();
        for (LeftoverQemu.Proc x : l) {
            out.add(x.pid);
        }
        return out;
    }

    @Test
    public void whatThisProcessStartedIsNeverALeftover() {
        // the running guest, its stubs (forks of it, with its command line), a helper VM, the engine test, qemu-img
        List<LeftoverQemu.Proc> all = Arrays.asList(
                p(SELF, 800, "com.asoft.ios"),
                p(9100, SELF, ios16()), p(9101, 9100, ios16()), p(9102, 9100, ios16()),
                p(9200, SELF, helper()), p(9201, 9200, helper()),
                p(9300, SELF, LIB + "libqemu26.so", "--version"),
                p(9400, SELF, LIB + "libqemuimg.so", "check", "/data/user/0/com.asoft.ios/files/ios16-user.qcow2"),
                p(9500, SELF, "/system/bin/sh", "-c", "getprop"));
        assertTrue(LeftoverQemu.roots(all, SELF).isEmpty());
    }

    @Test
    public void aQemuOfAProcessBeforeIsOneAndItsStubsGoWithIt() {
        // A#480: the app's process was replaced (pid 9000 now), iOS 16's QEMU of the one before lives on under init
        // (pid 1 is not in an app's /proc)
        LeftoverQemu.Proc old = p(4321, 1, ios16());
        List<LeftoverQemu.Proc> all = Arrays.asList(
                p(SELF, 800, "com.asoft.ios"),
                old, p(4330, 4321, ios16()), p(4331, 4321, ios16()), p(4340, 4330, ios16()),
                p(9100, SELF, ios26()), p(9101, 9100, ios26()));
        List<LeftoverQemu.Proc> roots = LeftoverQemu.roots(all, SELF);
        assertEquals(Collections.singletonList(4321), pids(roots));
        assertEquals(Arrays.asList(4330, 4331, 4340), pids(LeftoverQemu.family(all, old)));
        assertEquals("QEMU 4321 (libqemu.so, ios16-user.qcow2)", LeftoverQemu.describe(old));
    }

    @Test
    public void stubsWhoseQemuIsGoneAndAHelperVmAreOnesToo() {
        List<LeftoverQemu.Proc> all = Arrays.asList(
                p(SELF, 800, "com.asoft.ios"),
                p(5001, 1, ios26()), p(5002, 1, ios26()),       // their QEMU died, init has them
                p(6000, 1, helper()), p(6001, 6000, helper()));
        assertEquals(Arrays.asList(5001, 5002, 6000), pids(LeftoverQemu.roots(all, SELF)));
        assertEquals("the helper VM 6000 (job build-root)", LeftoverQemu.describe(all.get(3)));
        assertEquals("QEMU 5001 (libqemu26.so, ios26-user.qcow2, nvram.bin)", LeftoverQemu.describe(all.get(1)));
    }

    @Test
    public void otherProgramsOfTheAppAreNotEngines() {
        assertTrue(LeftoverQemu.engine(new String[] {"/x/libqemu.so"}));
        assertTrue(LeftoverQemu.engine(new String[] {"libqemu26.so", "-M", "vresearch"}));
        for (String name : new String[] {LIB + "libqemuimg.so", LIB + "libxnuhost.so", "/system/bin/sh", "com.asoft.ios",
                "com.asoft.ios:gpucheck", LIB + "notlibqemu.so.bak", ""}) {
            assertFalse(name, LeftoverQemu.engine(new String[] {name}));
        }
        assertFalse(LeftoverQemu.engine(new String[0]));
        assertFalse(LeftoverQemu.engine(null));
        // an orphan that is not an engine is nobody's business here
        List<LeftoverQemu.Proc> all = Arrays.asList(p(SELF, 800, "com.asoft.ios"), p(7000, 1, LIB + "libxnuhost.so", "--run"),
                p(7001, 1, LIB + "libqemuimg.so", "convert"));
        assertTrue(LeftoverQemu.roots(all, SELF).isEmpty());
    }

    @Test
    public void aLoopInTheParentLinksEndsTheWalk() {
        List<LeftoverQemu.Proc> all = Arrays.asList(p(10, 11, ios16()), p(11, 10, ios16()));
        // neither descends from this process; each has the other above it, so neither is a root, and nothing hangs
        assertTrue(LeftoverQemu.roots(all, SELF).isEmpty());
        assertEquals(Collections.singletonList(11), pids(LeftoverQemu.family(all, all.get(0))));
    }

    @Test
    public void theQmpSocketTheDisksAndTheJobAreReadFromTheCommandLine() {
        assertEquals("/data/user/0/com.asoft.ios/files/run/qmp.sock", LeftoverQemu.qmpPath(ios16()));
        assertNull(LeftoverQemu.qmpPath(helper()));
        assertNull(LeftoverQemu.qmpPath(new String[] {"libqemu.so", "-qmp"}));
        assertNull(LeftoverQemu.qmpPath(new String[] {"libqemu.so", "-qmp", "tcp:127.0.0.1:4444,server"}));
        assertEquals("/a/b.sock", LeftoverQemu.qmpPath(new String[] {"libqemu.so", "-qmp", "unix:/a/b.sock"}));
        // the loader's file= is no disk
        assertEquals(Collections.singletonList("ios16-user.qcow2"), LeftoverQemu.disks(ios16()));
        assertEquals(Arrays.asList("ios26-user.qcow2", "nvram.bin"), LeftoverQemu.disks(ios26()));
        assertTrue(LeftoverQemu.disks(new String[] {"libqemu.so", "-drive"}).isEmpty());
        assertEquals("build-root", LeftoverQemu.job(helper()));
        assertNull(LeftoverQemu.job(ios16()));
    }

    private void proc(File root, int pid, String comm, int parent, String... argv) throws IOException {
        File d = new File(root, String.valueOf(pid));
        assertTrue(d.mkdirs());
        Files.write(new File(d, "stat").toPath(),
                (pid + " (" + comm + ") S " + parent + " " + pid + " " + pid + " 0 -1 4194560 100 0 0 0 5 7 0 0 20 0 9 0 1 2 3\n")
                        .getBytes(StandardCharsets.ISO_8859_1));
        StringBuilder b = new StringBuilder();
        for (String a : argv) {
            b.append(a).append('\0');
        }
        Files.write(new File(d, "cmdline").toPath(), b.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    public void procIsReadAsTheKernelWritesIt() throws IOException {
        File root = tmp.newFolder("proc");
        proc(root, 9000, "com.asoft.ios", 800, "com.asoft.ios");
        // a name with a space and brackets, as the kernel prints a thread's own name
        proc(root, 4321, "qemu (vcpu 0) x", 1, ios16());
        proc(root, 4330, "libqemu.so", 4321, ios16());
        // a zombie has an empty command line; a folder without a stat is a process that just went
        proc(root, 4400, "libqemu.so", 1);
        assertTrue(new File(root, "4500").mkdirs());
        // not processes
        assertTrue(new File(root, "self").mkdirs());
        Files.write(new File(root, "meminfo").toPath(), "MemTotal: 1 kB\n".getBytes(StandardCharsets.ISO_8859_1));
        List<LeftoverQemu.Proc> all = LeftoverQemu.read(root);
        assertEquals(4, all.size());
        LeftoverQemu.Proc old = null, zombie = null;
        for (LeftoverQemu.Proc x : all) {
            if (x.pid == 4321) {
                old = x;
            } else if (x.pid == 4400) {
                zombie = x;
            }
        }
        assertEquals(1, old.parent);
        assertEquals(ios16().length, old.argv.length);
        assertEquals(LIB + "libqemu.so", old.argv[0]);
        assertEquals(0, zombie.argv.length);
        assertEquals(Collections.singletonList(4321), pids(LeftoverQemu.roots(all, 9000)));
        assertEquals(Collections.singletonList(4330), pids(LeftoverQemu.family(all, old)));
        // a folder that is not there reads as nothing
        assertTrue(LeftoverQemu.read(new File(root, "none")).isEmpty());
    }
}

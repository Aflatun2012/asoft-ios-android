package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedSetupCore.Env;
import com.asoft.ios.HostedSetupCore.Refetch;

/**
 * The four steps end to end, offline: a small zip laid out like the IPSW (the 13 pinned member names, tiny contents,
 * two real AEA containers, one of several clusters so that freeing the encrypted bytes happens), pins computed here by
 * code of the test's own, and IpswFetch reading the zip as a local file. What a stopped run, a damaged member and a
 * wrong pin leave behind is as much the point as the set a clean run makes.
 */
public class HostedSetupCoreTest {
    private static final long MIB = 1L << 20;
    private static final String OS = "043-69487-662.dmg.aea", SYSTEMOS = "043-70037-715.dmg.aea";
    private static final String SYSTEM_ROOT_HASH = "Firmware/043-70037-715.dmg.aea.root_hash";
    private static final String APP_TRUSTCACHE = "Firmware/043-69297-793.dmg.trustcache";
    private static final int SEG = 256 << 10, NSEG = 8;

    /** The AEA files carry their own key, so the key service is never asked. */
    private static final Unpack.KeySource NO_KEY_SERVICE = (url, name) -> {
        throw new IOException("the tests' AEA files carry their own key");
    };

    // -- the synthetic IPSW ----------------------------------------------------------------------------------

    /** One zip member and what the plan pins for it. */
    private static final class Pin {
        String name, role, component, crc32, sha384, sha256, to;
        long bytes, zipBytes;
        int method;
        boolean aea, input;
        byte[] content;

        Pin copy() {
            Pin p = new Pin();
            p.name = name;
            p.role = role;
            p.component = component;
            p.crc32 = crc32;
            p.sha384 = sha384;
            p.sha256 = sha256;
            p.to = to;
            p.bytes = bytes;
            p.zipBytes = zipBytes;
            p.method = method;
            p.aea = aea;
            p.input = input;
            p.content = content;
            return p;
        }
    }

    /** One file of the set, with the bytes it has to come out as. */
    private static final class FilePin {
        String path, role, sha256, hashesSha;
        long size, hashesSize;
        boolean image;
        byte[] expected, expectedList;

        FilePin copy() {
            FilePin f = new FilePin();
            f.path = path;
            f.role = role;
            f.sha256 = sha256;
            f.hashesSha = hashesSha;
            f.size = size;
            f.hashesSize = hashesSize;
            f.image = image;
            f.expected = expected;
            f.expectedList = expectedList;
            return f;
        }
    }

    private static File shared;
    private static File zip;
    private static List<Pin> pins;
    private static List<FilePin> filePins;
    private static byte[] osPlain, systemosPlain, appPlain;

    @BeforeClass
    public static void makeIpsw() throws Exception {
        shared = Files.createTempDirectory("hostedcore").toFile();
        byte[] key = new byte[32];
        new Random(5).nextBytes(key);
        // the os image is 3 clusters of the container (2 MiB of plain text each), so a decrypt stopped between them
        // has freed some of the encrypted bytes; systemos is one cluster; app is a plain deflated member
        osPlain = image(1, (int) (5 * MIB + 300_017), false);
        systemosPlain = image(2, (int) (MIB + 700_003), false);
        appPlain = image(3, (int) (3 * MIB + 17), true);
        pins = new ArrayList<>();
        add(aea(osPlain, key), OS, "os", "OS", "os.img", true, false, 0);
        add(aea(systemosPlain, key), SYSTEMOS, "systemos", "Cryptex1,SystemOS", "systemos.img", true, false, 0);
        add(appPlain, "043-69297-793.dmg", "app", "Cryptex1,AppOS", "app.img", false, false, 8);
        add(blob(4, 92_017), "Firmware/043-69487-662.dmg.aea.trustcache", "trust-static", "StaticTrustCache", "trust/static.trustcache", false, false, 8);
        add(blob(5, 3_191), "Firmware/043-70037-715.dmg.aea.trustcache", "trust-system", "Cryptex1,SystemTrustCache", "trust/system.trustcache", false, false, 8);
        add(blob(6, 863), APP_TRUSTCACHE, "trust-app", "Cryptex1,AppTrustCache", "trust/app.trustcache", false, false, 8);
        add(blob(7, 229), "Firmware/043-69487-662.dmg.aea.root_hash", "roothash-os", "SystemVolume", "trust/os.root_hash", false, false, 8);
        // stored, so that a flipped byte in the zip is a CRC failure and not a deflate error (the real ones are deflated)
        add(blob(8, 229), SYSTEM_ROOT_HASH, "roothash-system", "Cryptex1,SystemVolume", "trust/system.root_hash", false, false, 0);
        add(blob(9, 229), "Firmware/043-69297-793.dmg.root_hash", "roothash-app", "Cryptex1,AppVolume", "trust/app.root_hash", false, false, 8);
        add(blob(10, 300_000), "kernelcache.release.v54", "kernelcache", "KernelCache", null, false, true, 8);
        add(blob(11, 68_480), "Firmware/all_flash/DeviceTree.v54ap.im4p", "devicetree", "DeviceTree", null, false, true, 8);
        add(text(12, 200_000), "BuildManifest.plist", "buildmanifest", null, null, false, true, 8);
        add(text(13, 1_093), "Restore.plist", "restore", null, null, false, true, 8);

        zip = new File(shared, "test_Restore.ipsw");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) {
            for (Pin p : pins) {
                ZipEntry e = new ZipEntry(p.name);
                if (p.method == 8) {
                    e.setMethod(ZipEntry.DEFLATED);
                } else {
                    CRC32 crc = new CRC32();
                    crc.update(p.content);
                    e.setMethod(ZipEntry.STORED);
                    e.setSize(p.content.length);
                    e.setCompressedSize(p.content.length);
                    e.setCrc(crc.getValue());
                }
                z.putNextEntry(e);
                z.write(p.content);
                z.closeEntry();
            }
        }
        try (ZipFile zf = new ZipFile(zip)) {
            for (Pin p : pins) {
                ZipEntry e = zf.getEntry(p.name);
                p.crc32 = String.format("%08x", e.getCrc());
                p.zipBytes = p.method == 8 ? e.getCompressedSize() : 0;
            }
        }

        filePins = new ArrayList<>();
        for (Pin p : pins) {
            if (p.to == null) {
                continue;
            }
            FilePin f = new FilePin();
            f.path = p.to;
            f.role = p.role;
            f.expected = p.aea ? (p.role.equals("os") ? osPlain : systemosPlain) : p.content;
            f.size = f.expected.length;
            f.sha256 = hex(digest("SHA-256", f.expected));
            f.image = p.role.equals("os") || p.role.equals("systemos") || p.role.equals("app");
            if (f.image) {
                f.expectedList = list(f.expected, (int) MIB);
                f.hashesSize = f.expectedList.length;
                f.hashesSha = hex(digest("SHA-256", f.expectedList));
            }
            filePins.add(f);
        }
    }

    @AfterClass
    public static void removeIpsw() throws IOException {
        delete(shared);
    }

    private static void add(byte[] content, String name, String role, String component, String to, boolean aea, boolean input, int method) {
        Pin p = new Pin();
        p.name = name;
        p.role = role;
        p.component = component;
        p.to = to;
        p.aea = aea;
        p.input = input;
        p.method = method;
        p.content = content;
        p.bytes = content.length;
        if (!aea) {
            // the plist members carry SHA-256, as in the real pins; the others SHA-384
            if (role.equals("buildmanifest") || role.equals("restore")) {
                p.sha256 = hex(digest("SHA-256", content));
            } else {
                p.sha384 = hex(digest("SHA-384", content));
            }
        }
        pins.add(p);
    }

    private static byte[] image(long seed, int size, boolean compressible) {
        byte[] b = new byte[size];
        Random r = new Random(seed);
        if (compressible) {
            byte[] block = new byte[4096];
            r.nextBytes(block);
            for (int i = 0; i < size; i++) {
                b[i] = (byte) (block[i % 4096] + (i >> 16));
            }
        } else {
            r.nextBytes(b);
        }
        System.arraycopy("NXSB".getBytes(StandardCharsets.US_ASCII), 0, b, 32, 4);
        return b;
    }

    private static byte[] blob(long seed, int size) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        return b;
    }

    private static byte[] text(long seed, int size) {
        byte[] b = new byte[size];
        Random r = new Random(seed);
        for (int i = 0; i < size; i++) {
            b[i] = (byte) ('a' + r.nextInt(4));
        }
        return b;
    }

    private static byte[] digest(String algorithm, byte[] b) {
        try {
            return MessageDigest.getInstance(algorithm).digest(b);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        return Unpack.toHex(b);
    }

    /** The hash list as the format has it, made here and not by HostedHashList. */
    private static byte[] list(byte[] data, int chunk) {
        int n = (data.length + chunk - 1) / chunk;
        ByteBuffer b = ByteBuffer.allocate(32 + 32 * n).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[] {'O', 'I', 'H', 'L', '1', 0, 0, 0}).putInt(chunk).putInt(1).putLong(data.length).putLong(n);
        for (int i = 0; i < n; i++) {
            int from = i * chunk;
            b.put(digest("SHA-256", Arrays.copyOfRange(data, from, Math.min(data.length, from + chunk))));
        }
        return b.array();
    }

    // -- the plan of that zip --------------------------------------------------------------------------------

    private interface Tweak {
        void apply(List<Pin> pins, List<FilePin> files);
    }

    private static Pin pin(List<Pin> pins, String name) {
        for (Pin p : pins) {
            if (p.name.equals(name)) {
                return p;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static FilePin filePin(List<FilePin> files, String path) {
        for (FilePin f : files) {
            if (f.path.equals(path)) {
                return f;
            }
        }
        throw new IllegalArgumentException(path);
    }

    private static HostedSetupPlan plan(Tweak tweak) throws IOException {
        List<Pin> ps = new ArrayList<>();
        for (Pin p : pins) {
            ps.add(p.copy());
        }
        List<FilePin> fs = new ArrayList<>();
        for (FilePin f : filePins) {
            fs.add(f.copy());
        }
        if (tweak != null) {
            tweak.apply(ps, fs);
        }
        StringBuilder b = new StringBuilder();
        b.append("{\"format\":1,\"id\":\"test\",\"version\":\"27.0.1\",\"build\":\"24A446\",\"device\":\"iPhone18,2\",\"chunk\":1048576,")
                .append("\"source\":{\"url\":\"https://example.invalid/test.ipsw\",\"bytes\":").append(zip.length()).append(",\"members\":[");
        for (int i = 0; i < ps.size(); i++) {
            Pin p = ps.get(i);
            b.append(i == 0 ? "" : ",").append("{\"name\":").append(MiniJson.quote(p.name)).append(",\"role\":").append(MiniJson.quote(p.role))
                    .append(",\"component\":").append(MiniJson.quote(p.component == null ? "" : p.component))
                    .append(",\"bytes\":").append(p.bytes).append(",\"method\":").append(p.method);
            if (p.method == 8) {
                b.append(",\"zipBytes\":").append(p.zipBytes);
            }
            b.append(",\"crc32\":").append(MiniJson.quote(p.crc32));
            if (p.sha384 != null) {
                b.append(",\"sha384\":").append(MiniJson.quote(p.sha384));
            }
            if (p.sha256 != null) {
                b.append(",\"sha256\":").append(MiniJson.quote(p.sha256));
            }
            if (p.aea) {
                b.append(",\"aea\":true");
            }
            if (p.to != null) {
                b.append(",\"to\":").append(MiniJson.quote(p.to));
            }
            if (p.input) {
                b.append(",\"input\":true");
            }
            b.append("}");
        }
        b.append("]},\"files\":[");
        for (int i = 0; i < fs.size(); i++) {
            FilePin f = fs.get(i);
            b.append(i == 0 ? "" : ",").append("{\"path\":").append(MiniJson.quote(f.path)).append(",\"role\":").append(MiniJson.quote(f.role))
                    .append(",\"size\":").append(f.size).append(",\"sha256\":").append(MiniJson.quote(f.sha256));
            if (f.image) {
                b.append(",\"hashes\":{\"path\":").append(MiniJson.quote(f.path + ".hashes")).append(",\"size\":").append(f.hashesSize)
                        .append(",\"sha256\":").append(MiniJson.quote(f.hashesSha)).append("}");
            }
            b.append("}");
        }
        return HostedSetupPlan.parse(b.append("]}").toString());
    }

    // -- the AEA container (UnpackAeaTest's builder: profile 1, no compression) -----------------------------------

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.write(p, 0, p.length);
        }
        return o.toByteArray();
    }

    private static byte[] le32(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] mac(byte[] key, byte[] data, byte[] salt) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            m.update(salt);
            m.update(data);
            m.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(salt.length).array());
            return m.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void ctr(byte[] key, byte[] iv, byte[] data) {
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            c.doFinal(data, 0, data.length, data, 0);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[][] material(byte[] key, String info, byte[] more) throws IOException {
        byte[] b = Unpack.hkdf(key, new byte[0], cat(ascii(info), more), 80);
        return new byte[][] {Arrays.copyOfRange(b, 0, 32), Arrays.copyOfRange(b, 32, 64), Arrays.copyOfRange(b, 64, 80)};
    }

    /** An AEA file of @plain whose header names its own key (as Apple's AEA files for the cryptexes can). */
    private static byte[] aea(byte[] plain, byte[] key) throws IOException {
        byte[] salt = new byte[32];
        new Random(9).nextBytes(salt);
        int profileWord = 1;
        byte[] name = ascii("encryption_key"), value = ascii(Unpack.toHex(key));
        byte[] auth = cat(le32(4 + name.length + 1 + value.length), name, new byte[] {0}, value);
        byte[] main = Unpack.hkdf(key, salt, cat(ascii("AEA_AMK"), le32(profileWord)), 32);
        int clusterBytes = NSEG * SEG;
        int clusters = (plain.length + clusterBytes - 1) / clusterBytes;
        byte[][] cluster = new byte[clusters][];
        byte[] nextMac = new byte[32];
        for (int k = clusters - 1; k >= 0; k--) {
            byte[] ck = Unpack.hkdf(main, new byte[0], cat(ascii("AEA_CK"), le32(k)), 32);
            byte[][] chk = material(ck, "AEA_CHEK", new byte[0]);
            byte[] hdr = new byte[8 * NSEG], macs = new byte[32 + 32 * NSEG];
            System.arraycopy(nextMac, 0, macs, 0, 32);
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            ByteBuffer hb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < NSEG; i++) {
                long pos = ((long) k * NSEG + i) * SEG;
                int size = (int) Math.max(0, Math.min(SEG, plain.length - pos));
                hb.putInt(i * 8, size).putInt(i * 8 + 4, size);
                if (size == 0) {
                    continue;
                }
                byte[][] sk = material(ck, "AEA_SK", le32(i));
                byte[] enc = Arrays.copyOfRange(plain, (int) pos, (int) pos + size);
                ctr(sk[1], sk[2], enc);
                System.arraycopy(mac(sk[0], enc, new byte[0]), 0, macs, 32 + 32 * i, 32);
                data.write(enc, 0, enc.length);
            }
            ctr(chk[1], chk[2], hdr);
            nextMac = mac(chk[0], hdr, macs);
            cluster[k] = cat(hdr, macs, data.toByteArray());
        }
        byte[] root = new byte[48];
        ByteBuffer rb = ByteBuffer.wrap(root).order(ByteOrder.LITTLE_ENDIAN);
        rb.putLong(0, plain.length).putInt(16, SEG).putInt(20, NSEG);
        root[24] = '-';
        byte[][] rk = material(main, "AEA_RHEK", new byte[0]);
        ctr(rk[1], rk[2], root);
        byte[] rootMac = mac(rk[0], root, cat(nextMac, auth));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] head = cat(ascii("AEA1"), le32(profileWord), le32(auth.length), auth, salt, rootMac, root, nextMac);
        out.write(head, 0, head.length);
        for (byte[] c : cluster) {
            out.write(c, 0, c.length);
        }
        return out.toByteArray();
    }

    // -- the run ---------------------------------------------------------------------------------------------

    /** What the steps report. */
    private static final class Rec implements PhoneSetup.Progress {
        final List<String> steps = new CopyOnWriteArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();
        final List<Integer> decryptPercents = new CopyOnWriteArrayList<>();
        final AtomicInteger fetches = new AtomicInteger();
        /** Decrypt progress calls with something done: one per cluster. */
        final AtomicInteger clusters = new AtomicInteger();

        @Override
        public void step(String step, int pct, String text) {
            steps.add(step + " " + pct + " " + text);
            if (step.equals(HostedSetupCore.DECRYPT)) {
                decryptPercents.add(pct);
                if (pct > 0) {
                    clusters.incrementAndGet();
                }
            }
        }

        @Override
        public void fetch(List<IpswFetch.Item> items, IpswFetch f) {
            fetches.incrementAndGet();
        }

        @Override
        public void log(String line) {
            logs.add(line);
        }
    }

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Rec rec = new Rec();
    private final List<String> cleared = Collections.synchronizedList(new ArrayList<>());
    private final List<long[]> freed = Collections.synchronizedList(new ArrayList<>());
    private File root;

    private static void zero(String path, long off, long len) {
        try (RandomAccessFile f = new RandomAccessFile(path, "rw")) {
            f.seek(off);
            f.write(new byte[(int) len]);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Env env(HostedSetupPlan plan, BooleanSupplier cancelled) throws IOException {
        return env(plan, cancelled, zip.getPath(), (path, off, len) -> {
            freed.add(new long[] {off, len});
            zero(path, off, len);
        });
    }

    private Env env(HostedSetupPlan plan, BooleanSupplier cancelled, String url, Unpack.Hole hole) throws IOException {
        if (root == null) {
            root = tmp.newFolder("hosted27");
        }
        return new Env(root, plan, rec, cancelled, new IpswFetch[1], NO_KEY_SERVICE, hole, cleared::add, url);
    }

    private static final BooleanSupplier RUNNING = () -> false;

    private void all(Env e) throws IOException {
        HostedSetupCore.fetch(e);
        HostedSetupCore.decrypt(e);
        HostedSetupCore.hashes(e);
        HostedSetupCore.verify(e);
    }

    private static File aeaIn(Env e, String name) {
        return new File(HostedSetupCore.ipsw(e.root), name);
    }

    private static void assertBytes(File f, byte[] want) throws IOException {
        assertTrue(f + " is not there", f.isFile());
        assertArrayEquals(f.getName(), want, Files.readAllBytes(f.toPath()));
    }

    /** The finished state: the 12 files of the set with their bytes, the 4 inputs, nothing else of the set's, no setup folder. */
    private void assertDone() throws IOException {
        File image = HostedSetupCore.image(root);
        TreeSet<String> want = new TreeSet<>();
        for (FilePin f : filePins) {
            assertBytes(new File(image, f.path), f.expected);
            want.add(f.path);
            if (f.image) {
                assertBytes(new File(image, f.path + ".hashes"), f.expectedList);
                want.add(f.path + ".hashes");
            }
        }
        assertEquals(want, files(image));
        TreeSet<String> inputs = new TreeSet<>();
        for (Pin p : pins) {
            if (p.input) {
                assertBytes(new File(HostedSetupCore.inputs(root), p.name.substring(p.name.lastIndexOf('/') + 1)), p.content);
                inputs.add(p.name.substring(p.name.lastIndexOf('/') + 1));
            }
        }
        assertEquals(inputs, files(HostedSetupCore.inputs(root)));
        assertFalse("setup/ is gone with its last file", new File(root, "setup").exists());
    }

    /** The files below @dir by relative path. */
    private static TreeSet<String> files(File dir) throws IOException {
        TreeSet<String> out = new TreeSet<>();
        try (Stream<Path> s = Files.walk(dir.toPath())) {
            s.filter(Files::isRegularFile).forEach(p -> out.add(dir.toPath().relativize(p).toString().replace('\\', '/')));
        }
        return out;
    }

    /** Relative path to size and SHA-256, for "nothing changed". */
    private static TreeMap<String, String> snapshot(File dir) throws IOException {
        TreeMap<String, String> out = new TreeMap<>();
        for (String rel : files(dir)) {
            File f = new File(dir, rel);
            out.put(rel, f.length() + " " + hex(digest("SHA-256", Files.readAllBytes(f.toPath()))));
        }
        return out;
    }

    private static void delete(File f) throws IOException {
        if (f == null || !f.exists()) {
            return;
        }
        try (Stream<Path> s = Files.walk(f.toPath())) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static void flip(File f, long at) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.seek(at);
            int v = r.read();
            r.seek(at);
            r.write(v ^ 0x01);
        }
    }

    // -- the tests ---------------------------------------------------------------------------------------------

    @Test
    public void aCleanRunMakesTheSetAndKeepsTheInputs() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        int[] holds = {0};
        e.hold = () -> holds[0]++;

        HostedSetupCore.fetch(e);
        File image = HostedSetupCore.image(root);
        assertBytes(new File(image, "app.img"), appPlain);
        assertBytes(new File(image, "trust/static.trustcache"), pin(pins, "Firmware/043-69487-662.dmg.aea.trustcache").content);
        assertBytes(new File(image, "trust/app.root_hash"), pin(pins, "Firmware/043-69297-793.dmg.root_hash").content);
        assertBytes(new File(HostedSetupCore.inputs(root), "kernelcache.release.v54"), pin(pins, "kernelcache.release.v54").content);
        assertBytes(new File(HostedSetupCore.inputs(root), "DeviceTree.v54ap.im4p"), pin(pins, "Firmware/all_flash/DeviceTree.v54ap.im4p").content);
        // the fetch left only the two AEA files, with their markers, and none of the others' markers
        TreeSet<String> left = files(HostedSetupCore.ipsw(root));
        assertEquals(new TreeSet<>(Arrays.asList(OS, OS + ".ok", SYSTEMOS, SYSTEMOS + ".ok")), left);
        assertNull(e.current[0]);
        assertTrue(rec.fetches.get() > 0);
        assertFalse(new File(image, "os.img").exists());

        HostedSetupCore.decrypt(e);
        assertBytes(new File(image, "systemos.img"), systemosPlain);
        assertBytes(new File(image, "os.img"), osPlain);
        assertFalse("the encrypted files are deleted once decrypted", HostedSetupCore.ipsw(root).exists());
        assertFalse(freed.isEmpty());
        // one hold per cluster: one of systemos, three of os
        assertEquals(4, holds[0]);
        int last = 0;
        for (int pct : rec.decryptPercents) {
            assertTrue("the percent only goes up: " + rec.decryptPercents, pct >= last && pct <= 100);
            last = pct;
        }
        assertEquals(100, last);

        HostedSetupCore.hashes(e);
        for (FilePin f : filePins) {
            if (f.image) {
                assertBytes(new File(image, f.path + ".hashes"), f.expectedList);
            }
        }
        HostedSetupCore.verify(e);
        assertTrue(rec.logs.toString(), rec.logs.contains("verified 12 files"));
        assertDone();
        assertTrue(cleared.isEmpty());
    }

    @Test
    public void aSecondRunChangesNothingAndFetchesNothing() throws IOException {
        HostedSetupPlan plan = plan(null);
        all(env(plan, RUNNING));
        assertDone();
        TreeMap<String, String> before = snapshot(root);
        int fetchesBefore = rec.fetches.get();
        all(env(plan, RUNNING));
        assertEquals(before, snapshot(root));
        assertEquals("nothing to download the second time", fetchesBefore, rec.fetches.get());
        assertTrue(cleared.isEmpty());
        assertDone();
    }

    @Test
    public void aDamagedMemberIsFetchedAgainOnTheNextRun() throws IOException {
        HostedSetupPlan plan = plan(null);
        // a byte of the stored system root hash flipped inside the zip: IpswFetch's CRC-32 check names it
        byte[] z = Files.readAllBytes(zip.toPath());
        byte[] content = pin(pins, SYSTEM_ROOT_HASH).content;
        int at = indexOf(z, content);
        assertTrue(at > 0);
        z[at + 10] ^= 1;
        File bad = tmp.newFile("bad.ipsw");
        Files.write(bad.toPath(), z);

        Env e = env(plan, RUNNING, bad.getPath(), null);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.fetch(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("damaged in transfer"));
        assertFalse("nothing is placed after a failed fetch", new File(HostedSetupCore.image(root), "trust/system.root_hash").exists());

        // the good zip again (a Resume): the damaged member is fetched again, the others are not
        Env again = env(plan, RUNNING, zip.getPath(), null);
        all(again);
        assertDone();
    }

    @Test
    public void aWrongDigestPinDeletesTheMemberAndItsMarkers() throws IOException {
        HostedSetupPlan wrong = plan((ps, fs) -> {
            Pin p = pin(ps, APP_TRUSTCACHE);
            p.sha384 = (p.sha384.charAt(0) == '0' ? "1" : "0") + p.sha384.substring(1);
        });
        Env e = env(wrong, RUNNING);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.fetch(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("damaged in transfer"));
        assertTrue(ex.getMessage(), ex.getMessage().contains("043-69297-793.dmg.trustcache"));
        File ipsw = HostedSetupCore.ipsw(root);
        for (String suffix : new String[] {"", ".ok", ".done"}) {
            assertFalse("the member's " + suffix + " is deleted", new File(ipsw, "043-69297-793.dmg.trustcache" + suffix).exists());
        }
        // the two before it were placed, the rest waits with its .ok
        assertTrue(new File(HostedSetupCore.image(root), "trust/static.trustcache").isFile());
        assertTrue(new File(HostedSetupCore.image(root), "trust/system.trustcache").isFile());
        assertFalse(new File(HostedSetupCore.image(root), "trust/os.root_hash").exists());
        assertTrue(new File(ipsw, "043-69487-662.dmg.aea.root_hash.ok").isFile());

        // with the right pin, the next run goes on from there
        all(env(plan(null), RUNNING));
        assertDone();
    }

    @Test
    public void aCrcOrSizeThatAppleChangedIsRefusedBeforeTheDownload() throws IOException {
        HostedSetupPlan crc = plan((ps, fs) -> pin(ps, OS).crc32 = "00000000");
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.fetch(env(crc, RUNNING)));
        assertTrue(ex.getMessage(), ex.getMessage().contains("Apple's file list differs from the pinned one for " + OS));
        // nothing of the big images was fetched
        assertFalse(new File(HostedSetupCore.ipsw(root), OS).exists());

        HostedSetupPlan size = plan((ps, fs) -> pin(ps, "Restore.plist").bytes += 1);
        ex = assertThrows(IOException.class, () -> HostedSetupCore.fetch(env(size, RUNNING)));
        assertTrue(ex.getMessage(), ex.getMessage().contains("Apple's file list differs from the pinned one for Restore.plist"));
    }

    @Test
    public void aWrongPinForAnImageDropsItAndClearsTheMarks() throws IOException {
        HostedSetupPlan wrong = plan((ps, fs) -> {
            FilePin f = filePin(fs, "systemos.img");
            f.sha256 = (f.sha256.charAt(0) == '0' ? "1" : "0") + f.sha256.substring(1);
        });
        Env e = env(wrong, RUNNING);
        HostedSetupCore.fetch(e);
        HostedSetupCore.decrypt(e);
        Refetch r = assertThrows(Refetch.class, () -> HostedSetupCore.hashes(e));
        assertTrue(r.getMessage(), r.getMessage().contains("systemos.img is not the one Apple's iOS 27.0.1 (24A446) gives"));
        assertTrue(cleared.toString(), cleared.contains("fetch") && cleared.contains("decrypt"));
        File image = HostedSetupCore.image(root);
        assertFalse(new File(image, "systemos.img").exists());
        assertFalse(new File(image, "systemos.img.hashes").exists());
        for (String name : files(image)) {
            assertFalse("no half-written list is left: " + name, name.endsWith(".part"));
        }

        // what the shell does next: the steps again, with the pins that are right (the plan was the wrong one)
        all(env(plan(null), RUNNING));
        assertDone();
    }

    @Test
    public void aStopInTheMiddleOfTheDecryptGoesOnToTheSameFiles() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env first = env(plan, () -> rec.clusters.get() >= 3);
        HostedSetupCore.fetch(env(plan, RUNNING));
        IOException stop = assertThrows(IOException.class, () -> HostedSetupCore.decrypt(first));
        assertEquals("stopped", stop.getMessage());
        File image = HostedSetupCore.image(root);
        // systemos finished (its input is gone), os has done two of its three clusters
        assertBytes(new File(image, "systemos.img"), systemosPlain);
        assertFalse(aeaIn(first, SYSTEMOS).exists());
        assertTrue(new File(image, "os.img.progress").isFile());
        assertTrue(aeaIn(first, OS).isFile());
        byte[] freedCopy = Files.readAllBytes(aeaIn(first, OS).toPath());

        // a Resume runs the fetch step again first when it was not marked done: it must not touch the half-freed file
        Env resumed = env(plan, RUNNING);
        HostedSetupCore.fetch(resumed);
        assertArrayEquals(freedCopy, Files.readAllBytes(aeaIn(first, OS).toPath()));
        HostedSetupCore.decrypt(resumed);
        HostedSetupCore.hashes(resumed);
        HostedSetupCore.verify(resumed);
        assertDone();
        assertTrue(cleared.isEmpty());
    }

    @Test
    public void anAeaThatIsGoneOrLostItsHeaderIsFetchedAgain() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        HostedSetupCore.fetch(e);

        // gone before its decrypt began
        assertTrue(aeaIn(e, OS).delete());
        Refetch gone = assertThrows(Refetch.class, () -> HostedSetupCore.decrypt(e));
        assertTrue(gone.getMessage(), gone.getMessage().contains("is not there any more"));
        assertEquals(Collections.singletonList("fetch"), cleared);
        assertFalse(new File(aeaIn(e, OS).getPath() + ".ok").exists());
        // (systemos was decrypted before it noticed: that stays)
        assertBytes(new File(HostedSetupCore.image(root), "systemos.img"), systemosPlain);

        // the next run: fetched again, then a decrypt that is stopped after two of its clusters by the freeing of 0.1.6,
        // which took the header with the first one (the clusters counted so far: systemos's, above)
        Env e2 = env(plan, () -> rec.clusters.get() >= 3, zip.getPath(), (path, off, len) -> zero(path, 0, off + len));
        HostedSetupCore.fetch(e2);
        assertTrue(aeaIn(e2, OS).isFile());
        assertThrows(IOException.class, () -> HostedSetupCore.decrypt(e2));
        assertTrue(HostedSetupCore.headerLost(aeaIn(e2, OS), new File(HostedSetupCore.image(root), "os.img")));
        cleared.clear();
        Env e3 = env(plan, RUNNING);
        Refetch lost = assertThrows(Refetch.class, () -> HostedSetupCore.decrypt(e3));
        assertTrue(lost.getMessage(), lost.getMessage().contains("lost its header"));
        assertEquals(Collections.singletonList("fetch"), cleared);
        assertFalse(aeaIn(e3, OS).exists());
        assertFalse(new File(HostedSetupCore.image(root), "os.img").exists());
        assertFalse(new File(HostedSetupCore.image(root), "os.img.progress").exists());

        // and once more from the top
        all(env(plan, RUNNING));
        assertDone();
    }

    @Test
    public void aStopWhileHashingLeavesNoPartAndTheNextRunFinishes() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        HostedSetupCore.fetch(e);
        HostedSetupCore.decrypt(e);
        AtomicInteger calls = new AtomicInteger();
        Env stopping = env(plan, () -> calls.incrementAndGet() > 3);
        IOException stop = assertThrows(IOException.class, () -> HostedSetupCore.hashes(stopping));
        assertEquals("stopped", stop.getMessage());
        for (String name : files(HostedSetupCore.image(root))) {
            assertFalse(name, name.endsWith(".part"));
        }
        HostedSetupCore.hashes(e);
        HostedSetupCore.verify(e);
        assertDone();
    }

    // -- verify ----------------------------------------------------------------------------------------------

    @Test
    public void verifyNamesWhatIsWrong() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        all(e);
        File image = HostedSetupCore.image(root);

        // the later steps' files are no stray
        for (String later : new String[] {"manifest.json", "data.seed", "kernel.kc", "kernel.kc.hashes", "overlay/userland/xnuhost.conf"}) {
            File f = new File(image, later);
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), new byte[] {1});
        }
        HostedSetupCore.verify(e);

        // a pinned file whose bytes are not
        File trust = new File(image, "trust/app.trustcache");
        flip(trust, 5);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("trust/app.trustcache has SHA-256"));
        flip(trust, 5);

        // a size, a missing file, an image that is no APFS container
        File root1 = new File(image, "trust/os.root_hash");
        byte[] keep = Files.readAllBytes(root1.toPath());
        Files.write(root1.toPath(), Arrays.copyOf(keep, 100));
        ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("trust/os.root_hash is 100 bytes, 229 pinned"));
        assertTrue(root1.delete());
        ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("trust/os.root_hash is missing"));
        Files.write(root1.toPath(), keep);
        File app = new File(image, "app.img");
        flip(app, 32);
        ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("app.img is not an APFS container (no NXSB at byte 32)"));
        flip(app, 32);

        // a hash list that is not the pinned one, or is gone
        File list = new File(image, "systemos.img.hashes");
        flip(list, 40);
        ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("systemos.img.hashes has SHA-256"));
        flip(list, 40);
        flip(list, 8);
        ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("systemos.img.hashes: chunk size"));
        flip(list, 8);
        HostedSetupCore.verify(e);
    }

    @Test
    public void verifyRefusesLeftoversAndStrangers() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        all(e);
        File image = HostedSetupCore.image(root);
        Files.write(new File(image, "os.img.progress").toPath(), new byte[] {1});
        Files.write(new File(image, "trust/static.trustcache.part").toPath(), new byte[] {1});
        Files.write(new File(image, "stray.bin").toPath(), new byte[] {1});
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertTrue(ex.getMessage(), ex.getMessage().contains("os.img.progress is left from a step that did not finish"));
        assertTrue(ex.getMessage(), ex.getMessage().contains("trust/static.trustcache.part is left from a step that did not finish"));
        assertTrue(ex.getMessage(), ex.getMessage().contains("stray.bin is not a file of the set"));
    }

    @Test
    public void verifyListsAtMostTwelveProblems() throws IOException {
        HostedSetupPlan plan = plan(null);
        Env e = env(plan, RUNNING);
        all(e);
        File image = HostedSetupCore.image(root);
        for (int i = 0; i < 30; i++) {
            Files.write(new File(image, "stray" + i + ".bin").toPath(), new byte[] {1});
        }
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.verify(e));
        assertEquals(ex.getMessage(), 12, ex.getMessage().split("; ").length);
    }

    @Test
    public void aStopBeforeAnythingIsFetchedLeavesTheFolderClean() throws IOException {
        Env e = env(plan(null), () -> true);
        IOException ex = assertThrows(IOException.class, () -> HostedSetupCore.fetch(e));
        assertEquals("stopped", ex.getMessage());
        assertNull(e.current[0]);
        assertTrue(files(root).isEmpty());
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}

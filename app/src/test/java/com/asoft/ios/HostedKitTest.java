package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.asoft.ios.HostedK2Fixture.Kit;
import com.asoft.ios.HostedK2Fixture.Rec;
import com.asoft.ios.HostedSetupCore.Env;

/**
 * The kit step offline: a synthetic kit tar (the real one's 25 paths, a few bytes each) served from a local path and from a
 * small HTTP server on localhost, and what a clean run, a rerun, a damaged transfer, a tar that is not what the pins say,
 * a release that is not there and a Cancel leave behind.
 */
public class HostedKitTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Rec rec = new Rec();
    private File root, work;
    private Kit kit;
    private HostedSetupPlan plan;
    private final List<Server> servers = new ArrayList<>();

    @Before
    public void make() throws Exception {
        root = tmp.newFolder("hosted27");
        work = tmp.newFolder("kitwork");
        kit = new Kit(work);
        plan = HostedK2Fixture.plan(kit);
    }

    @After
    public void stop() {
        for (Server s : servers) {
            s.close();
        }
    }

    private Env env(HostedSetupPlan p, String url, BooleanSupplier cancelled) {
        Env e = new Env(root, p, rec, cancelled, new IpswFetch[1], null, null, step -> { }, "unused");
        e.kitUrl = url;
        return e;
    }

    private Env env(String url) {
        return env(plan, url, () -> false);
    }

    private TreeSet<String> under(File dir) {
        TreeSet<String> out = new TreeSet<>();
        walk(dir, dir, out);
        return out;
    }

    private static void walk(File base, File f, TreeSet<String> out) {
        File[] l = f.listFiles();
        if (l == null) {
            return;
        }
        for (File x : l) {
            if (x.isDirectory()) {
                walk(base, x, out);
            } else {
                out.add(base.toPath().relativize(x.toPath()).toString().replace(File.separatorChar, '/'));
            }
        }
    }

    private void assertKitIn() throws IOException {
        File dir = HostedKit.dir(root);
        assertEquals(new TreeSet<>(kit.files.keySet()), under(dir));
        for (Map.Entry<String, byte[]> e : kit.files.entrySet()) {
            assertArrayEquals(e.getKey(), e.getValue(), Files.readAllBytes(new File(dir, e.getKey()).toPath()));
        }
    }

    /** Nothing of the step is left but the result (or nothing): no .part, no unpack folder. */
    private void assertTidy(boolean tarKept) {
        assertFalse(new File(root, "setup/kit.tar.part").exists());
        assertFalse(new File(root, "setup/kit.tmp").exists());
        assertEquals(tarKept, HostedKit.tar(root).exists());
    }

    // -- a clean run ------------------------------------------------------------------------------------------

    @Test
    public void aKitFromALocalPathIsCheckedAndUnpacked() throws Exception {
        HostedKit.run(env(kit.tar.getPath()));
        assertKitIn();
        assertTidy(false);
        assertTrue(rec.last(), rec.last().startsWith("hosted27:kit 100 The iOS 27 helper files are here (25 files)"));
        assertTrue(rec.steps.stream().anyMatch(s -> s.contains("Downloading the iOS 27 helper files")));
        assertTrue(rec.steps.stream().anyMatch(s -> s.contains("Unpacking")));
    }

    @Test
    public void aKitTheBuildCarriesIsTakenFromItsStreamAndCheckedTheSame() throws Exception {
        // no path and no url that answers: the shell hands in a stream (the dev build's asset)
        Env e = env(null);
        int[] opened = {0};
        e.kitStream = () -> {
            opened[0]++;
            return new java.io.FileInputStream(kit.tar);
        };
        HostedKit.run(e);
        assertEquals(1, opened[0]);
        assertKitIn();
        assertTidy(false);
        assertTrue(rec.steps.stream().anyMatch(s -> s.contains("Copying the iOS 27 helper files")));
        assertFalse(rec.steps.stream().anyMatch(s -> s.contains("Downloading")));
    }

    @Test
    public void aLocalPathGoesBeforeTheBuildsOwnCopy() throws Exception {
        Env e = env(kit.tar.getPath());
        e.kitStream = () -> {
            throw new IOException("the stream must not be opened");
        };
        HostedKit.run(e);
        assertKitIn();
    }

    @Test
    public void aBuildsOwnCopyOfOtherBytesIsRefusedLikeADownload() throws Exception {
        byte[] bytes = Files.readAllBytes(kit.tar.toPath());
        bytes[bytes.length / 2] ^= 1;
        Env e = env(null);
        e.kitStream = () -> new java.io.ByteArrayInputStream(bytes);
        try {
            HostedKit.run(e);
            org.junit.Assert.fail("a damaged copy was taken");
        } catch (IOException ex) {
            assertTrue(ex.getMessage(), ex.getMessage().contains("damaged in transfer"));
        }
        assertFalse(HostedKit.dir(root).exists());
        assertTidy(false);
    }

    @Test
    public void aSecondRunFetchesNothing() throws Exception {
        HostedKit.run(env(kit.tar.getPath()));
        // the source is gone: a kit that is whole needs none
        HostedKit.run(env(new File(work, "no-such-kit.tar").getPath()));
        assertKitIn();
        assertTidy(false);
    }

    @Test
    public void aWholeTarThatWasNotUnpackedYetIsNotFetchedAgain() throws Exception {
        File tar = HostedKit.tar(root);
        tar.getParentFile().mkdirs();
        Files.copy(kit.tar.toPath(), tar.toPath());
        HostedKit.run(env(new File(work, "no-such-kit.tar").getPath()));
        assertKitIn();
        assertTidy(false);
    }

    @Test
    public void aKitFolderThatWasDamagedIsMadeAgain() throws Exception {
        HostedKit.run(env(kit.tar.getPath()));
        File hook = new File(HostedKit.dir(root), HostedSetupPlan.HOOK_IN_KIT);
        Files.write(hook.toPath(), "tampered".getBytes(StandardCharsets.US_ASCII));
        new File(HostedKit.dir(root), "bin/helpers/stray").getParentFile().mkdirs();
        Files.write(new File(HostedKit.dir(root), "bin/helpers/stray").toPath(), new byte[1]);
        HostedKit.run(env(kit.tar.getPath()));
        assertKitIn();
        assertTidy(false);
    }

    @Test
    public void aKitFileThatIsNotTheSizeOrHashOfItsPinIsFound() throws Exception {
        HostedKit.run(env(kit.tar.getPath()));
        File dir = HostedKit.dir(root);
        assertEquals(null, HostedKit.problem(dir, plan.kit, () -> false));
        File f = new File(dir, "bin/helpers/dash");
        byte[] b = Files.readAllBytes(f.toPath());
        b[0] ^= 1;
        Files.write(f.toPath(), b);
        assertTrue(HostedKit.problem(dir, plan.kit, () -> false), HostedKit.problem(dir, plan.kit, () -> false).contains("bin/helpers/dash has SHA-256"));
        Files.write(f.toPath(), Arrays.copyOf(b, b.length - 1));
        assertTrue(HostedKit.problem(dir, plan.kit, () -> false).contains("bin/helpers/dash is " + (b.length - 1) + " bytes"));
        f.delete();
        assertEquals("the kit lacks bin/helpers/dash", HostedKit.problem(dir, plan.kit, () -> false));
    }

    // -- what is refused --------------------------------------------------------------------------------------

    /** A kit of other files than @kit's, whose tar is not the pinned one. */
    private File otherTar() throws Exception {
        return new Kit(tmp.newFolder("otherwork"), "oneios/userland/roottweak/tweaks.py").tar;
    }

    @Test
    public void aWrongFileInImportIsSaidAndTheDownloadTakesItsPlace() throws Exception {
        File wrong = otherTar();
        Server s = server();
        s.routes.put("/release/kit.tar", new Answer(200, null, tarBytes(), -1));
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, kit, s.url("/release/kit.tar"));
        HostedK2Fixture.useKit(t, kit, s.url("/release/kit.tar"));
        HostedSetupPlan p = HostedK2Fixture.plan(t);
        HostedKit.run(env(p, wrong.getPath(), () -> false));
        // the file was read, found not to be the pinned one, said so in the log, and the pinned download was made
        assertEquals(Arrays.asList("/release/kit.tar"), s.asked);
        assertKitIn();
        assertTidy(false);
        String log = rec.logs.toString();
        assertTrue(log, log.contains("is not the iOS 27 helper files this build expects"));
        assertTrue(log, log.contains("The iOS 27 helper files are fetched from where this build knows them instead."));
        assertTrue(wrong.isFile());
    }

    @Test
    public void aWrongFileInImportGivesWayToTheBuildsOwnCopyToo() throws Exception {
        File wrong = otherTar();
        Env e = env(plan, wrong.getPath(), () -> false);
        e.kitStream = () -> new java.io.FileInputStream(kit.tar);
        HostedKit.run(e);
        assertKitIn();
        assertTrue(rec.logs.toString(), rec.logs.toString().contains("it was not used"));
        assertTrue(rec.steps.toString(), rec.steps.toString().contains("Copying the iOS 27 helper files"));
    }

    @Test
    public void aWrongFileInImportAndAnUnpublishedKitSayBoth() throws Exception {
        File wrong = otherTar();
        Server s = server();
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, kit, s.url("/release/hosted27-kit-24A446.tar"));
        HostedSetupPlan p = HostedK2Fixture.plan(t);
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(p, wrong.getPath(), () -> false)));
        assertTrue(e.getMessage(), e.getMessage().startsWith(HostedKit.NOT_PUBLISHED));
        assertTrue(e.getMessage(), e.getMessage().endsWith("Delete it or replace it with the right file."));
        assertTrue(OwnAnswer.is(e.getMessage()));
    }

    @Test
    public void aStopWhileTheWrongFileIsReadIsAStopAndNotAFallThrough() throws Exception {
        File wrong = otherTar();
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(plan, wrong.getPath(), () -> true)));
        assertEquals("stopped", e.getMessage());
    }

    @Test
    public void aTarWithAnotherSha256IsNotUsedAndLeavesNothing() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, kit, "https://example.invalid/kit.tar");
        HostedK2Fixture.block(t, "kit").put("sha256", "00" + kit.tarSha.substring(2));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(HostedK2Fixture.plan(t), kit.tar.getPath(), () -> false)));
        // a file of the user's that is not the pinned one is not a dead end (it is said and not used), and with no download either, both are said
        assertTrue(e.getMessage(), e.getMessage().contains("is not the iOS 27 helper files this build expects"));
        assertTrue(e.getMessage(), e.getMessage().contains("it was not used. Delete it or replace it with the right file."));
        assertTrue(e.getMessage(), e.getMessage().contains("could not look up the server"));
        assertFalse(HostedKit.dir(root).exists());
        assertTidy(false);
    }

    @Test
    public void aTarOfAnotherSizeIsRefused() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, kit, "https://example.invalid/kit.tar");
        HostedK2Fixture.block(t, "kit").put("size", (double) (kit.tarSize + 512));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(HostedK2Fixture.plan(t), kit.tar.getPath(), () -> false)));
        assertTrue(e.getMessage(), e.getMessage().contains("is not the iOS 27 helper files this build expects"));
        assertTrue(e.getMessage(), e.getMessage().contains("it was not used"));
        assertTidy(false);
    }

    @Test
    public void aTarBiggerThanPinnedIsStoppedWhileItComes() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        HostedK2Fixture.useKit(t, kit, "https://example.invalid/kit.tar");
        HostedK2Fixture.block(t, "kit").put("size", 4096.0);
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(HostedK2Fixture.plan(t), kit.tar.getPath(), () -> false)));
        assertTrue(e.getMessage(), e.getMessage().contains("more than the pinned 4096 bytes"));
        assertTrue(e.getMessage(), e.getMessage().contains("it was not used"));
        assertTidy(false);
    }

    /** A kit made of other files than the pins list: the tar itself is the pinned one (its size and SHA-256 are the tar's). */
    private void assertTarRefused(Kit other, String expectIn) throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        // the pins name the real synthetic kit's files; the tar served is the other one's, whose own size and SHA-256 are pinned
        HostedK2Fixture.useKit(t, kit, "https://example.invalid/kit.tar");
        HostedK2Fixture.block(t, "kit").put("size", (double) other.tarSize);
        HostedK2Fixture.block(t, "kit").put("sha256", other.tarSha);
        HostedSetupPlan p = HostedK2Fixture.plan(t);
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(p, other.tar.getPath(), () -> false)));
        assertTrue(e.getMessage(), e.getMessage().contains("are not what the pins say"));
        assertTrue(e.getMessage(), e.getMessage().contains(expectIn));
        // no half-made kit folder; the tar is kept (it is the pinned one: the pins are what is wrong)
        assertFalse(HostedKit.dir(root).exists());
        assertTidy(true);
    }

    @Test
    public void aTarWithAFileThePinsDoNotListIsRefused() throws Exception {
        File dir = tmp.newFolder("extra");
        Kit other = new Kit(dir);
        other.files.put("bin/helpers/extra", new byte[] {1, 2, 3});
        other.pack(dir);
        assertTarRefused(other, "the kit has a file that the pins do not list: bin/helpers/extra");
    }

    @Test
    public void aTarWithoutAFileThePinsListIsRefused() throws Exception {
        File dir = tmp.newFolder("missing");
        Kit other = new Kit(dir, "bin/helpers/dropbear");
        assertTarRefused(other, "the kit lacks bin/helpers/dropbear");
    }

    @Test
    public void aTarWithAFileOfOtherBytesIsRefused() throws Exception {
        File dir = tmp.newFolder("bytes");
        Kit other = new Kit(dir);
        byte[] b = other.files.get("bin/helpers/dash").clone();
        b[3] ^= 0x55;
        other.files.put("bin/helpers/dash", b);
        other.pack(dir);
        assertTarRefused(other, "bin/helpers/dash has SHA-256");
    }

    @Test
    public void aPlanWithoutAKitSaysSo() throws Exception {
        Map<String, Object> t = HostedK2Fixture.tree();
        t.remove("kit");
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(HostedK2Fixture.plan(t), kit.tar.getPath(), () -> false)));
        assertTrue(e.getMessage(), e.getMessage().contains("no \"kit\" block"));
    }

    @Test
    public void aMissingLocalFileIsAnError() {
        assertThrows(IOException.class, () -> HostedKit.run(env(new File(work, "nothing.tar").getPath())));
        assertTidy(false);
    }

    // -- cancel -----------------------------------------------------------------------------------------------

    @Test
    public void aCancelDuringTheDownloadStopsAndLeavesNothing() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        rec.onStep = line -> {
            if (line.contains("Downloading")) {
                stop.set(true);
            }
        };
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(plan, kit.tar.getPath(), stop::get)));
        assertEquals("stopped", e.getMessage());
        assertFalse(HostedKit.dir(root).exists());
        assertTidy(false);
        // and a later run, not cancelled, does the whole thing
        rec.onStep = null;
        HostedKit.run(env(kit.tar.getPath()));
        assertKitIn();
    }

    @Test
    public void aCancelBeforeTheFirstByteStops() throws Exception {
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(plan, kit.tar.getPath(), () -> true)));
        assertEquals("stopped", e.getMessage());
        assertFalse(HostedKit.dir(root).exists());
    }

    @Test
    public void aCancelWhileUnpackingLeavesNoFolder() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        rec.onStep = line -> {
            if (line.contains("Unpacking")) {
                stop.set(true);
            }
        };
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(plan, kit.tar.getPath(), stop::get)));
        assertEquals("stopped", e.getMessage());
        assertFalse(HostedKit.dir(root).exists());
        assertTidy(true);
    }

    // -- over HTTP --------------------------------------------------------------------------------------------

    /** One canned answer: a status, a Location for a redirect, a body, and how many body bytes to send before hanging up. */
    private static final class Answer {
        final int status;
        final String location;
        final byte[] body;
        final int cut;

        Answer(int status, String location, byte[] body, int cut) {
            this.status = status;
            this.location = location;
            this.body = body;
            this.cut = cut;
        }
    }

    /** A server on localhost that answers GETs from a table and remembers the paths asked. */
    private static final class Server {
        final ServerSocket socket;
        final Map<String, Answer> routes = new LinkedHashMap<>();
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());

        Server() throws IOException {
            socket = new ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
            Thread t = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket c = socket.accept()) {
                        c.setSoTimeout(5000);
                        serve(c);
                    } catch (IOException ignored) {
                        // closed, or a client that left
                    }
                }
            }, "kit-test-server");
            t.setDaemon(true);
            t.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        private void serve(Socket c) throws IOException {
            InputStream in = c.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b, last = 0;
            while ((b = in.read()) >= 0) {
                head.write(b);
                last = (last << 8 | b) & 0xffffffff;
                if (last == 0x0d0a0d0a) {
                    break;
                }
            }
            String request = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
            String path = request.split(" ", 3)[1];
            asked.add(path);
            Answer a = routes.get(path);
            OutputStream out = c.getOutputStream();
            if (a == null) {
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            } else {
                StringBuilder h = new StringBuilder("HTTP/1.1 " + a.status + " X\r\nConnection: close\r\n");
                if (a.location != null) {
                    h.append("Location: ").append(a.location).append("\r\n");
                }
                h.append("Content-Length: ").append(a.body.length).append("\r\n\r\n");
                out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1));
                out.write(a.body, 0, a.cut >= 0 ? Math.min(a.cut, a.body.length) : a.body.length);
            }
            out.flush();
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // gone
            }
        }
    }

    private Server server() throws IOException {
        Server s = new Server();
        servers.add(s);
        return s;
    }

    private byte[] tarBytes() throws IOException {
        return Files.readAllBytes(kit.tar.toPath());
    }

    @Test
    public void theKitComesOverHttpThroughARedirect() throws Exception {
        Server s = server();
        s.routes.put("/release/kit.tar", new Answer(302, "/asset/kit.tar", new byte[0], -1));
        s.routes.put("/asset/kit.tar", new Answer(200, null, tarBytes(), -1));
        HostedKit.run(env(s.url("/release/kit.tar")));
        assertEquals(Arrays.asList("/release/kit.tar", "/asset/kit.tar"), s.asked);
        assertKitIn();
        assertTidy(false);
    }

    @Test
    public void aRedirectNeverLeadsFromHttpsToPlainHttp() throws Exception {
        // a release asset's own redirect: https on to https, a relative place resolved against where it came from
        assertEquals("https://release-assets.example/a/kit.tar",
                HostedKit.hop("https://github.example/dl/kit.tar", "https://release-assets.example/a/kit.tar", "iOS 27 helper files"));
        assertEquals("https://github.example/asset/kit.tar", HostedKit.hop("https://github.example/dl/kit.tar", "/asset/kit.tar", "iOS 27 helper files"));
        // the tests' own plain server may send on to itself
        assertEquals("http://127.0.0.1:8080/asset/kit.tar", HostedKit.hop("http://127.0.0.1:8080/release/kit.tar", "/asset/kit.tar", "iOS 27 helper files"));
        IOException e = assertThrows(IOException.class,
                () -> HostedKit.hop("https://github.example/dl/kit.tar", "http://elsewhere.example/kit.tar", "iOS 27 helper files"));
        assertTrue(e.getMessage(), e.getMessage().contains("not https"));
        assertTrue(e.getMessage(), e.getMessage().contains("github.example"));
        assertTrue(e.getMessage(), e.getMessage().contains("elsewhere.example"));
    }

    @Test
    public void a404SaysTheHelperFilesAreNotPublishedYet() throws Exception {
        Server s = server();
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(s.url("/release/hosted27-kit-24A446.tar"))));
        assertTrue(e.getMessage(), e.getMessage().startsWith("The iOS 27 helper files are not published yet"));
        assertTrue(e.getMessage(), e.getMessage().contains("404"));
        // it is its own answer: no record, no log to share
        assertTrue(OwnAnswer.is(e.getMessage()));
        assertTidy(false);
        assertFalse(HostedKit.dir(root).exists());
    }

    @Test
    public void aGoneReleaseSaysTheSame() throws Exception {
        Server s = server();
        s.routes.put("/kit.tar", new Answer(410, null, new byte[0], -1));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(s.url("/kit.tar"))));
        assertTrue(e.getMessage(), e.getMessage().contains("not published yet"));
    }

    @Test
    public void anotherHttpErrorKeepsItsRecordAndTellsToTryAgain() throws Exception {
        Server s = server();
        s.routes.put("/kit.tar", new Answer(503, null, new byte[0], -1));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(s.url("/kit.tar"))));
        assertTrue(e.getMessage(), e.getMessage().contains("refused the download (HTTP 503)"));
        assertTrue(e.getMessage(), e.getMessage().contains("Tap Resume"));
        assertFalse(e.getMessage(), OwnAnswer.is(e.getMessage()));
        // not worded as Apple's: this is not Apple's server
        assertFalse(e.getMessage(), e.getMessage().contains("Apple"));
    }

    @Test
    public void aBodyThatEndsEarlyIsADamagedTransferAndIsFetchedAgain() throws Exception {
        Server s = server();
        s.routes.put("/kit.tar", new Answer(200, null, tarBytes(), 10_000));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(s.url("/kit.tar"))));
        // (the connection ends before Content-Length bytes: either the stream says so or the size does not match)
        assertTrue(e.getMessage(), e.getMessage().contains("damaged in transfer") || e.getMessage().toLowerCase().contains("premature")
                || e.getMessage().toLowerCase().contains("unexpected end"));
        assertTidy(false);
        // a good copy a moment later is taken
        s.routes.put("/kit.tar", new Answer(200, null, tarBytes(), -1));
        HostedKit.run(env(s.url("/kit.tar")));
        assertKitIn();
    }

    @Test
    public void tooManyRedirectsAreRefused() throws Exception {
        Server s = server();
        s.routes.put("/loop", new Answer(302, "/loop", new byte[0], -1));
        IOException e = assertThrows(IOException.class, () -> HostedKit.run(env(s.url("/loop"))));
        assertTrue(e.getMessage(), e.getMessage().contains("too many redirects"));
    }
}

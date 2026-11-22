package com.asoft.ios;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The kit step of the hosted setup: the OneiOS text files and the signed iOS binaries that the seed job runs, fetched as
 * one tar from the release the plan names (HostedSetupPlan.Kit), checked against the pins and unpacked into setup/kit/.
 * Nothing in it is Apple's. The tar is 36.8 MB, so there is no resume: it is written to kit.tar.part and renamed once its
 * size and SHA-256 are the pinned ones, and a stop or a damaged transfer starts it again.
 *
 * Idempotent: a setup/kit/ that holds exactly the pinned files (every size and SHA-256) is the result and nothing is
 * fetched; a whole kit.tar that was not unpacked yet is unpacked without a new download. Any file the tar has and the
 * pins do not list, or the other way round, is an error. The url may be a local path (the tests', the PC harness'), and
 * the shell may hand in a stream instead (Env.kitStream: the copy a dev build carries); both are checked the same way.
 *
 * No Android classes: it runs on a PC JVM for the tests (HostedKitTest).
 */
final class HostedKit {
    private HostedKit() {}

    static final String STEP = "hosted27:kit";
    /**
     * What a 404 from the release says. The kit is published by the app's owner and a build may be made before that: the
     * message is its own answer (OwnAnswer), a stop with no record to share.
     */
    static final String NOT_PUBLISHED = "The iOS 27 helper files are not published yet";

    static File tar(File root) {
        return new File(root, "setup/kit.tar");
    }

    static File dir(File root) {
        return new File(root, "setup/kit");
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1e6);
    }

    // -- the check ------------------------------------------------------------------------------------------

    /** Every regular file under @dir, as a relative path with "/" (folders are not listed); false in @only when something else is there. */
    private static List<String> walk(File dir, String rel, boolean[] only) {
        List<String> out = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all == null) {
            return out;
        }
        Arrays.sort(all);
        for (File f : all) {
            String name = rel + f.getName();
            if (Files.isSymbolicLink(f.toPath())) {
                only[0] = false;
                out.add(name);
            } else if (f.isDirectory()) {
                out.addAll(walk(f, name + "/", only));
            } else if (f.isFile()) {
                out.add(name);
            } else {
                only[0] = false;
                out.add(name);
            }
        }
        return out;
    }

    /**
     * Why @dir is not exactly the kit @kit names (the first thing wrong, in words), null when it is: the same files, no
     * more and no fewer, regular, at the pinned size and SHA-256.
     */
    static String problem(File dir, HostedSetupPlan.Kit kit, BooleanSupplier cancelled) throws IOException {
        if (!dir.isDirectory()) {
            return dir.getName() + " is not there";
        }
        boolean[] plain = {true};
        List<String> found = walk(dir, "", plain);
        Set<String> want = new HashSet<>();
        for (HostedSetupPlan.KitFile k : kit.files) {
            want.add(k.path);
        }
        for (String f : found) {
            if (!want.contains(f)) {
                return "the kit has a file that the pins do not list: " + f;
            }
        }
        for (HostedSetupPlan.KitFile k : kit.files) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                throw new IOException("stopped");
            }
            File f = new File(dir, k.path);
            if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                return "the kit lacks " + k.path;
            }
            if (f.length() != k.size) {
                return k.path + " is " + f.length() + " bytes, " + k.size + " pinned";
            }
            String got = HostedSetupCore.digest(f, "SHA-256");
            if (!got.equals(k.sha256)) {
                return k.path + " has SHA-256 " + got.substring(0, 16) + "..., " + k.sha256.substring(0, 16) + "... pinned";
            }
        }
        return plain[0] ? null : "the kit has something that is not a regular file";
    }

    // -- the step -------------------------------------------------------------------------------------------

    /** The kit step: setup/kit/ made and checked. */
    static void run(HostedSetupCore.Env e) throws IOException {
        HostedSetupPlan.Kit kit = e.plan.needKit();
        File tar = tar(e.root), dir = dir(e.root), tmp = new File(e.root, "setup/kit.tmp");
        tar.getParentFile().mkdirs();
        HostedSetupCore.stopCheck(e);
        e.progress.step(STEP, -1, "Checking the iOS 27 helper files");
        if (problem(dir, kit, e.cancelled) == null) {
            e.progress.step(STEP, 100, "The iOS 27 helper files are here");
            HostedSetupCore.deleteTree(tar);
            return;
        }
        HostedSetupCore.deleteTree(dir);
        HostedSetupCore.deleteTree(tmp);
        if (!tarWhole(tar, kit)) {
            tar.delete();
            fetch(e, kit);
        }
        HostedSetupCore.stopCheck(e);
        e.progress.step(STEP, 95, "Unpacking the iOS 27 helper files");
        try {
            TarIo.read(tar, tar.length(), tmp);
            String why = problem(tmp, kit, e.cancelled);
            if (why != null) {
                throw new IOException("The iOS 27 helper files are not what the pins say: " + why);
            }
            Files.move(tmp.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            HostedSetupCore.deleteTree(tmp);
        }
        // the tar did its work: the folder is the result
        tar.delete();
        e.progress.step(STEP, 100, "The iOS 27 helper files are here (" + kit.files.size() + " files)");
    }

    /** @tar is the whole pinned tar (size and SHA-256), from a download that finished before the unpack was. */
    private static boolean tarWhole(File tar, HostedSetupPlan.Kit kit) throws IOException {
        return tar.isFile() && tar.length() == kit.size && HostedSetupCore.digest(tar, "SHA-256").equals(kit.sha256);
    }

    private static void fetch(HostedSetupCore.Env e, HostedSetupPlan.Kit kit) throws IOException {
        HostedSetupCore.KitStream own = e.kitUrl == null ? e.kitStream : null;
        String url = own != null ? "the app's own copy" : e.kitUrl != null ? e.kitUrl : kit.url;
        String doing = own != null ? "Copying the iOS 27 helper files: " : "Downloading the iOS 27 helper files: ";
        File part = new File(tar(e.root).getPath() + ".part");
        part.delete();
        e.progress.step(STEP, 0, doing + "0.0 of " + mb(kit.size) + " MB");
        MessageDigest d = sha256();
        long got = 0;
        boolean ok = false;
        InputStream in = null;
        try (OutputStream out = new FileOutputStream(part)) {
            in = own != null ? own.open() : open(url);
            byte[] buf = new byte[1 << 18];
            long lastReport = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                HostedSetupCore.stopCheck(e);
                got += n;
                if (got > kit.size) {
                    throw new IOException("The iOS 27 helper files are bigger than the pinned " + kit.size + " bytes: " + url
                            + " is not the file this build was made for");
                }
                d.update(buf, 0, n);
                out.write(buf, 0, n);
                long now = System.nanoTime();
                if (now - lastReport > 250_000_000L) {
                    lastReport = now;
                    e.progress.step(STEP, (int) Math.min(90, 90 * got / kit.size),
                            doing + mb(got) + " of " + mb(kit.size) + " MB");
                }
            }
            ok = true;
        } catch (UnknownHostException ex) {
            throw new IOException("The phone could not look up the server of the iOS 27 helper files (" + host(url) + "): no internet "
                    + "connection, or a Private DNS, VPN or ad blocker that does not answer for it. Tap Resume once it is reachable.");
        } catch (SocketTimeoutException ex) {
            throw new IOException("The server of the iOS 27 helper files (" + host(url) + ") stopped answering. Tap Resume to try again.");
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // the download is over either way
                }
            }
            if (!ok) {
                part.delete();
            }
        }
        String sha = HostedHashList.hex(d.digest());
        if (got != kit.size || !sha.equals(kit.sha256)) {
            part.delete();
            throw new IOException("The iOS 27 helper files: damaged in transfer (" + got + " bytes, SHA-256 " + sha.substring(0, 16)
                    + "...; pinned " + kit.size + " bytes, " + kit.sha256.substring(0, 16) + "...); they will be fetched again");
        }
        Files.move(part.toPath(), tar(e.root).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
    }

    private static String host(String url) {
        try {
            return new URL(url).getHost();
        } catch (IOException ex) {
            return url;
        }
    }

    /** The body of @url: an http(s) GET with the redirects followed by hand (a release asset goes through one), or a local file. */
    private static InputStream open(String url) throws IOException {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return new FileInputStream(new File(url));
        }
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20_000);
            c.setReadTimeout(30_000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "ASoftware-iOS-setup");
            int code = c.getResponseCode();
            if (code / 100 == 3) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) {
                    throw new IOException("The server of the iOS 27 helper files sent HTTP " + code + " without a place to go to");
                }
                url = new URL(new URL(url), loc).toString();
                continue;
            }
            if (code == 404 || code == 410) {
                c.disconnect();
                throw new IOException(NOT_PUBLISHED + " (the server answers " + code + " for " + url.substring(url.lastIndexOf('/') + 1)
                        + "). This build knows where they will be, but nobody has uploaded them yet.");
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("The server of the iOS 27 helper files (" + host(url) + ") refused the download (HTTP " + code
                        + "). Tap Resume to try again.");
            }
            InputStream in = c.getInputStream();
            return new InputStream() {
                @Override
                public int read() throws IOException {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int o, int n) throws IOException {
                    return in.read(b, o, n);
                }

                @Override
                public void close() {
                    c.disconnect();
                }
            };
        }
        throw new IOException("The server of the iOS 27 helper files sent the phone round in circles (too many redirects)");
    }
}

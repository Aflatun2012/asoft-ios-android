package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.TreeSet;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * tools/port-request/ci.py, which the repository's two port-request workflows run: the check of a pull request (one request
 * file, the app's own, and nothing else) and what is written next to a request after its merge. A folder stands in for the
 * checkout and a file for git's list of changes. Needs a Python 3 on the machine (skipped without).
 */
public class PortRequestCiTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String py;
    private File repo;
    private PortRequest.Draft draft;

    @Before
    public void aCheckoutWithOneRequest() throws IOException {
        py = PortPython.find();
        assumeTrue("no Python 3 on this machine", py != null);
        repo = tmp.newFolder("repo");
        draft = PortRequest.build(PortPython.s25New(), PortRequest.Kind.NEW_PORT, null);
        put(draft.prPath, PortRequest.fileText(draft.title, draft.body));
    }

    private File put(String path, String text) throws IOException {
        File f = new File(repo, path);
        assertTrue(f.getParentFile().isDirectory() || f.getParentFile().mkdirs());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    /** A file of "git diff --name-status" lines: each of @lines is "A path" and the like, a space standing for git's tab. */
    private File changes(String... lines) throws IOException {
        File f = tmp.newFile();
        StringBuilder b = new StringBuilder();
        for (String l : lines) {
            b.append(l.replace(' ', '\t')).append('\n');
        }
        Files.write(f.toPath(), b.toString().getBytes(StandardCharsets.UTF_8));
        return f;
    }

    private String[] ci(String command, File changes, String... more) throws Exception {
        String[] args = new String[4 + 1 + more.length];
        args[0] = command;
        args[1] = "--repo";
        args[2] = repo.getPath();
        args[3] = "--changes";
        args[4] = changes.getPath();
        System.arraycopy(more, 0, args, 5, more.length);
        return PortPython.run(py, PortPython.script("ci.py"), args);
    }

    private TreeSet<String> names(File folder) {
        return new TreeSet<>(Arrays.asList(folder.list()));
    }

    // ---- check-pr ----

    @Test
    public void aPullRequestThatAddsTheAppsFilePasses() throws Exception {
        File page = tmp.newFile("page.md");
        String[] r = ci("check-pr", changes("A " + draft.prPath), "--summary-out", page.getPath());
        assertEquals(r[1] + r[2], "0", r[0]);
        assertFalse(r[1], r[1].contains("FAIL") || r[1].contains("note:"));
        assertTrue(r[1], r[1].startsWith("ok: one request file is added: " + draft.prPath + "\n"));
        assertTrue(r[1], r[1].contains("ok: the id in the name is the block's hash"));
        assertTrue(r[1], r[1].trim().endsWith("ok: nothing else is changed"));
        // the run's page: the check's lines, then the request written out
        String md = new String(Files.readAllBytes(page.toPath()), StandardCharsets.UTF_8);
        assertTrue(md, md.startsWith("## Port request check\n"));
        assertTrue(md, md.contains("- **ok** `nothing else is changed`"));
        assertTrue(md, md.contains("## Rooted mode port request: `SM-S938B`"));
        assertTrue(md, md.contains("**Floors no port can change: pass.**"));
        // nothing was written into the checkout
        assertEquals(1, names(new File(repo, draft.prPath).getParentFile()).size());
    }

    @Test
    public void thePortForTheSamePhoneMayComeAlongAndNothingElse() throws Exception {
        String[] with = ci("check-pr", changes("A " + draft.prPath, "A ports/device/samsung/pa3q/port.toml"));
        assertEquals(with[1] + with[2], "0", with[0]);
        assertTrue(with[1], with[1].contains("note: the pull request also adds the port file ports/device/samsung/pa3q/port.toml"));
        assertFalse(with[1], with[1].contains("FAIL"));
        String[][] others = {
                {"A " + draft.prPath, "M app/build.gradle"},
                {"A " + draft.prPath, "A ports/device/samsung/e3q/port.toml"},
                {"A " + draft.prPath, "D ports/device/samsung/pa3q/port.toml"},
                {"A " + draft.prPath, "M ports/flags.json"},
                {"A " + draft.prPath, "A .github/workflows/x.yml"},
                {"A " + draft.prPath, "M ports/requests/README.md"},
                {"A " + draft.prPath, "A " + draft.prPath.replace(".md", ".summary.md")},
                {"A " + draft.prPath, "R100 tools/port-request/decode.py tools/port-request/other.py"},
        };
        for (String[] lines : others) {
            String[] r = ci("check-pr", changes(lines));
            assertEquals(Arrays.toString(lines) + "\n" + r[1] + r[2], "3", r[0]);
            assertTrue(r[1], r[1].contains("FAIL: the pull request also changes"));
            assertTrue("the request itself is still checked", r[1].contains("ok: the id in the name is the block's hash"));
        }
    }

    @Test
    public void twoRequestsInOnePullRequestFail() throws Exception {
        PortRequest.Draft update = PortRequest.build(PortPython.asked(PortFixtures.s25Facts(), "kind=update", "reason=SDK 38"),
                PortRequest.Kind.UPDATE, "SDK 38");
        put(update.prPath, PortRequest.fileText(update.title, update.body));
        String[] r = ci("check-pr", changes("A " + draft.prPath, "A " + update.prPath));
        assertEquals(r[1] + r[2], "3", r[0]);
        assertTrue(r[1], r[1].contains("FAIL: this pull request adds 2 request files"));
    }

    @Test
    public void aRequestThatIsNotTheAppsFails() throws Exception {
        // at another phone's path
        String moved = draft.prPath.replace("/pa3q/", "/e3q/");
        put(moved, PortRequest.fileText(draft.title, draft.body));
        String[] r = ci("check-pr", changes("A " + moved));
        assertEquals(r[1] + r[2], "3", r[0]);
        assertTrue(r[1], r[1].contains("FAIL: the path is not this phone's"));
        // with a name that is no request's, or deeper or higher than a request is
        for (String path : new String[] {"ports/requests/samsung/pa3q/notes.md", "ports/requests/samsung/x.md",
                "ports/requests/samsung/pa3q/more/sm-s938b-00000000.md"}) {
            put(path, PortRequest.fileText(draft.title, draft.body));
            String[] bad = ci("check-pr", changes("A " + path));
            assertEquals(path + "\n" + bad[1] + bad[2], "3", bad[0]);
            assertTrue(bad[1], bad[1].contains("FAIL: the path is not"));
        }
        // a path that would leave the checkout is never opened
        File outside = new File(repo.getParentFile(), "outside-00000000.md");
        Files.write(outside.toPath(), PortRequest.fileText(draft.title, draft.body).getBytes(StandardCharsets.UTF_8));
        String[] out = ci("check-pr", changes("A ports/requests/../../../outside-00000000.md"));
        assertEquals(out[1] + out[2], "3", out[0]);
        assertTrue(out[1], out[1].contains("FAIL: the request file cannot be read"));
        // a file that is named in the changes and is not there
        String[] gone = ci("check-pr", changes("A ports/requests/samsung/pa3q/sm-s938b-12345678.md"));
        assertEquals(gone[1] + gone[2], "3", gone[0]);
        // words in place of the block
        put(draft.prPath, "# Rooted mode port request: SM-S938B\n\nplease add my phone\n");
        String[] words = ci("check-pr", changes("A " + draft.prPath));
        assertEquals(words[1] + words[2], "3", words[0]);
        assertTrue(words[1], words[1].contains("FAIL: no asoft-port-1: block in the file"));
    }

    @Test
    public void aPullRequestWithoutARequestIsNotThisChecksBusiness() throws Exception {
        for (String[] lines : new String[][] {{"M ports/requests/README.md"}, {"M " + draft.prPath}, {"D " + draft.prPath},
                {"A " + draft.prPath.replace(".md", ".summary.md"), "A " + draft.prPath.replace(".md", ".draft.toml")}, {}}) {
            String[] r = ci("check-pr", changes(lines));
            assertEquals(Arrays.toString(lines) + "\n" + r[1] + r[2], "0", r[0]);
            assertTrue(r[1], r[1].startsWith("note: this pull request adds no port request"));
        }
    }

    @Test
    public void wrongArgumentsAndAChangesFileThatIsNotGitsAreRefused() throws Exception {
        File bad = tmp.newFile();
        Files.write(bad.toPath(), "these are not lines of git\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("64", ci("check-pr", bad)[0]);
        assertEquals("64", ci("check-pr", new File(tmp.getRoot(), "none.txt"))[0]);
        assertEquals("64", ci("something-else", changes("A " + draft.prPath))[0]);
        assertEquals("64", ci("after-merge", changes("A " + draft.prPath), "--summary-out", tmp.newFile().getPath())[0]);
    }

    // ---- after-merge ----

    @Test
    public void afterTheMergeTheSummaryAndTheDraftAreWrittenNextToTheRequest() throws Exception {
        File folder = new File(repo, draft.prPath).getParentFile();
        String stem = draft.prPath.substring(0, draft.prPath.length() - 3);
        String name = stem.substring(stem.lastIndexOf('/') + 1);
        String[] r = ci("after-merge", changes("A " + draft.prPath, "M ports/requests/README.md"));
        assertEquals(r[1] + r[2], "0", r[0]);
        assertEquals("wrote: " + stem + ".draft.toml\nwrote: " + stem + ".summary.md\n", r[1]);
        assertEquals(new TreeSet<>(Arrays.asList(name + ".md", name + ".summary.md", name + ".draft.toml")), names(folder));
        assertEquals("only ports/ is in the checkout", new TreeSet<>(Arrays.asList("ports")), names(repo));
        // the summary is the request, readable
        String summary = new String(Files.readAllBytes(new File(folder, name + ".summary.md").toPath()), StandardCharsets.UTF_8);
        assertTrue(summary, summary.startsWith("<!-- Generated by tools/port-request/ci.py from " + name + ".md"));
        assertTrue(summary, summary.contains("## Rooted mode port request: `SM-S938B`"));
        assertTrue(summary, summary.contains("- **ok** `the id in the name is the block's hash"));
        assertFalse("LF line ends", summary.contains("\r"));
        // the draft says what it is, and is a port file the schema accepts with nothing but comments from the facts
        String toml = new String(Files.readAllBytes(new File(folder, name + ".draft.toml").toPath()), StandardCharsets.UTF_8);
        assertTrue(toml, toml.startsWith("# Generated by tools/port-request/ci.py from " + name + ".md.\n# This is NOT a port"));
        assertTrue(toml, toml.contains("# ports/device/samsung/pa3q/port.toml, written by hand"));
        PortFile.Result parsed = PortFiles.parse("device/samsung/pa3q/port.toml", toml);
        assertEquals(parsed.problems.toString(), 0, parsed.problems.size());
        assertEquals("untested", parsed.port.status.get("boot"));
        // a second run changes nothing
        long stamp = new File(folder, name + ".summary.md").lastModified();
        String[] again = ci("after-merge", changes("A " + draft.prPath));
        assertEquals("same: " + stem + ".draft.toml\nsame: " + stem + ".summary.md\n", again[1]);
        assertEquals(stamp, new File(folder, name + ".summary.md").lastModified());
        // and the two are not requests to the check of a later pull request
        String[] later = ci("check-pr", changes("A " + stem + ".summary.md", "A " + stem + ".draft.toml"));
        assertEquals(later[1] + later[2], "0", later[0]);
        assertTrue(later[1], later[1].startsWith("note: this pull request adds no port request"));
    }

    @Test
    public void afterTheMergeNothingIsWrittenForWhatIsNoRequestOrIsInTheWay() throws Exception {
        File folder = new File(repo, draft.prPath).getParentFile();
        String stem = draft.prPath.substring(0, draft.prPath.length() - 3);
        // a changed request, a deleted one, a file that is no request, a request without facts
        put("ports/requests/samsung/pa3q/sm-s938b-00000000.md", "# words\n");
        String[] r = ci("after-merge", changes("M " + draft.prPath, "D ports/requests/samsung/pa3q/old-11111111.md",
                "A ports/requests/samsung/pa3q/notes.md", "A ports/requests/samsung/pa3q/sm-s938b-00000000.md",
                "A ports/requests/../../../outside-00000000.md", "A ports/device/samsung/pa3q/port.toml"));
        assertEquals(r[1] + r[2], "0", r[0]);
        assertFalse(r[1], r[1].contains("wrote:"));
        assertEquals(2, names(folder).size());
        // a hand-written file at a generated name stays as it is; the other one is written
        put(stem + ".summary.md", "my own notes\n");
        String[] kept = ci("after-merge", changes("A " + draft.prPath));
        assertEquals(kept[1] + kept[2], "0", kept[0]);
        assertTrue(kept[1], kept[1].contains("note: " + stem + ".summary.md is there and was not written by this script"));
        assertTrue(kept[1], kept[1].contains("wrote: " + stem + ".draft.toml"));
        assertEquals("my own notes\n", new String(Files.readAllBytes(new File(repo, stem + ".summary.md").toPath()), StandardCharsets.UTF_8));
        // nothing is ever written outside ports/requests/
        assertEquals(new TreeSet<>(Arrays.asList("ports")), names(repo));
        assertEquals(new TreeSet<>(Arrays.asList("requests")), names(new File(repo, "ports")));
    }

    @Test
    public void aShortenedRequestGetsItsSummaryToo() throws Exception {
        PortRequest.Draft big = PortRequest.build(PortPython.asked(PortFixtures.large(21), "kind=new"), PortRequest.Kind.NEW_PORT, null);
        assertTrue(big.fileNeeded);
        put(big.prPath, PortPython.prFile(big));
        String[] check = ci("check-pr", changes("A " + big.prPath));
        assertEquals(check[1] + check[2], "0", check[0]);
        assertTrue(check[1], check[1].contains("note: a shortened request"));
        String[] r = ci("after-merge", changes("A " + big.prPath));
        assertEquals(r[1] + r[2], "0", r[0]);
        if (big.shortened.contains(PortRequest.BLOCK_ONLY_IN_FILE)) {
            assertTrue(r[1], r[1].contains("has no facts that unpack"));
        } else {
            String stem = big.prPath.substring(0, big.prPath.length() - 3);
            assertTrue(r[1], r[1].contains("wrote: " + stem + ".summary.md"));
            String summary = new String(Files.readAllBytes(new File(repo, stem + ".summary.md").toPath()), StandardCharsets.UTF_8);
            assertTrue(summary, summary.contains("This is a shortened request"));
        }
    }
}

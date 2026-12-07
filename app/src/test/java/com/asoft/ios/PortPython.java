package com.asoft.ios;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The scripts of tools/port-request/ as the JVM tests run them: a Python 3 of the machine, isolated (-I), UTF-8. */
final class PortPython {
    private PortPython() {
    }

    /** The command of a Python 3 on this machine, or null when there is none (the tests that need one are skipped). */
    static String find() {
        for (String name : new String[] {"python3", "python"}) {
            try {
                Process p = new ProcessBuilder(name, "-c", "import sys; sys.exit(0 if sys.version_info[0] == 3 else 1)")
                        .redirectErrorStream(true).start();
                p.getOutputStream().close();
                if (p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return name;
                }
            } catch (IOException | InterruptedException e) {
                // try the next name
            }
        }
        return null;
    }

    /** tools/port-request/@name of the repository. */
    static File script(String name) {
        return new File(PortFiles.dir().getParentFile(), "tools/port-request/" + name);
    }

    /** Runs @script with @args: {exit code, standard output with LF line ends, standard error}. */
    static String[] run(String python, File script, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList(python, "-I", script.getPath()));
        cmd.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("PYTHONUTF8", "1");
        Process p = pb.start();
        p.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread t1 = pump(p.getInputStream(), out);
        Thread t2 = pump(p.getErrorStream(), err);
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError(script.getName() + " did not finish");
        }
        t1.join(5000);
        t2.join(5000);
        return new String[] {String.valueOf(p.exitValue()), new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n"),
                new String(err.toByteArray(), StandardCharsets.UTF_8)};
    }

    private static Thread pump(InputStream in, ByteArrayOutputStream into) {
        Thread t = new Thread(() -> {
            try {
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) != -1) {
                    into.write(b, 0, n);
                }
            } catch (IOException e) {
                // what was read stays
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** @f with the "request" section's lines the app's flow puts first (PortRequestFlow.requestLines): "kind=new" and the like. */
    static PortFacts asked(PortFacts f, String... requestLines) {
        List<String> all = new ArrayList<>();
        all.add(PortFacts.HEADER);
        all.add("[" + PortFacts.REQUEST + "]");
        all.addAll(Arrays.asList(requestLines));
        for (String l : f.lines()) {
            if (!l.equals(PortFacts.HEADER)) {
                all.add(l);
            }
        }
        return PortFacts.parse(all);
    }

    /** The S25-shaped fixture as a new request's facts. */
    static PortFacts s25New() {
        return asked(PortFixtures.s25Facts(), "kind=new");
    }

    /** The text of the file a request's pull-request link fills in (the link's value, decoded). */
    static String prFile(PortRequest.Draft d) throws IOException {
        String mark = "&value=";
        int at = d.prUrl.indexOf(mark);
        if (at < 0) {
            throw new IllegalArgumentException("no value in " + d.prUrl);
        }
        return java.net.URLDecoder.decode(d.prUrl.substring(at + mark.length()), "UTF-8");
    }
}

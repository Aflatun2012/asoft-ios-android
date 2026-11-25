package com.asoft.ios;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rooted mode's development tools, shown in debuggable builds only. One entry for what they run as root: the text of
 * assets/rooted/asoft_dev.sh behind a `set --` line, as one `su -c` (nothing is staged, nothing is left on the phone). The
 * script is written for this app, not adapted from anything. Not run on a phone yet when this was written. Pure but for [on]
 * (RootedDevTest).
 */
final class RootedDev {
    private RootedDev() {}

    static final String ASSET = "rooted/asoft_dev.sh";

    /** The boot screen by itself: the seconds it may be asked for, and the one the screen asks. */
    static final int BOOT_MIN = 10, BOOT_MAX = 60, BOOT_SECONDS = 30;

    /** The limit a first switch test asks for (seconds): the session comes back by itself when iOS is not up by then. */
    static final int RETURN_FIRST = 60;

    private static final int SCRIPT_MAX = 65536, PATH_MAX = 300;
    private static final Pattern PLAIN = Pattern.compile("^[A-Za-z0-9._/=~+-]+$");
    private static final Pattern APK = Pattern.compile("^/data/app/.*/com\\.asoft\\.ios.*/base\\.apk$");
    private static final Pattern SECONDS = Pattern.compile("^[0-9]{1,2}$");
    private static final Pattern LAYER = Pattern.compile("^rooted-bootscreen: layer up, ([0-9]+x[0-9]+)");
    private static final Pattern FRAME = Pattern.compile("^rooted-bootscreen: first frame after ([0-9]+) ms");
    private static final String PREFIX = "rooted-bootscreen: ";

    /** The build is debuggable (the same test as HostedDevice's). */
    static boolean on(Context c) {
        return (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** Problems with this verb and these arguments; empty = the script may be given them. */
    static List<String> problems(String verb, List<String> args) {
        List<String> p = new ArrayList<>();
        if (!"bootscreen".equals(verb)) {
            p.add("'" + cut(verb) + "' is not a verb of the development helper");
            return p;
        }
        if (args.size() != 2) {
            p.add("bootscreen takes 2 arguments, got " + args.size());
            return p;
        }
        String apk = args.get(0);
        if (apk.length() > PATH_MAX || !PLAIN.matcher(apk).matches() || apk.contains("..") || !APK.matcher(apk).matches()) {
            p.add("bootscreen: '" + cut(apk) + "' is not the path of this app's apk");
        }
        String s = args.get(1);
        int n = SECONDS.matcher(s).matches() ? Integer.parseInt(s) : 0;
        if (n < BOOT_MIN || n > BOOT_MAX) {
            p.add("bootscreen: " + BOOT_MIN + " to " + BOOT_MAX + " seconds");
        }
        return p;
    }

    private static String cut(String s) {
        return s == null ? "" : s.length() > 40 ? s.substring(0, 40) : s;
    }

    /** The text for `su -c`: a `set --` line with the words, then @script. */
    static String command(byte[] script, String verb, List<String> args) {
        List<String> p = problems(verb, args);
        if (!p.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", p));
        }
        String bad = RootedRoot.scriptProblem(script);
        if (bad != null) {
            throw new IllegalArgumentException(bad);
        }
        if (script.length > SCRIPT_MAX) {
            throw new IllegalArgumentException("the development script has " + script.length + " bytes");
        }
        StringBuilder line = new StringBuilder("set -- '").append(verb).append('\'');
        for (String a : args) {
            line.append(" '").append(a).append('\'');
        }
        return line.append('\n').append(new String(script, StandardCharsets.UTF_8)).toString();
    }

    /** One line for the screen from the rows the script passed on (the boot screen's own log lines). */
    static String bootScreenSummary(List<String> rows, int seconds) {
        String size = null, first = null, last = null;
        for (String r : rows) {
            if (r.startsWith(PREFIX)) {
                last = r.substring(PREFIX.length());
            }
            Matcher m = LAYER.matcher(r);
            if (m.find()) {
                size = m.group(1);
            }
            m = FRAME.matcher(r);
            if (m.find()) {
                first = m.group(1);
            }
        }
        if (first == null) {
            return "The boot screen did not draw: " + (last == null ? "it said nothing" : last);
        }
        List<String> what = new ArrayList<>();
        if (size != null) {
            what.add("layer " + size);
        }
        what.add("first frame after " + first + " ms");
        return "The boot screen was shown for " + seconds + " s (" + String.join(", ", what) + ").";
    }
}

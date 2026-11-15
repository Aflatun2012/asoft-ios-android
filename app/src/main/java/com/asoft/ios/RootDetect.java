package com.asoft.ios;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Whether this phone has root, found without asking for it: an `su` file where the app can see one, and the apps
 * of the root managers that are installed. Nothing here runs `su`, so no grant prompt comes of it; the grant is
 * asked for (RootedGrant) only when the user enters the rooted mode. KernelSU hides its `su` from an app it has not
 * allowed, which is why its manager app counts as well. Pure but for [detect(Context)] (RootDetectTest).
 */
final class RootDetect {
    private RootDetect() {}

    /** Where `su` is looked for besides PATH. */
    static final String[] SU_DIRS = {"/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk"};

    /**
     * The manager apps (the same list sits in the manifest's `queries`, which Android 11 and later need to answer
     * for another app's package).
     */
    static final String[] MANAGERS = {
        "me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra", "app.kitsusu.manager",
        "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "io.github.huskydg.magisk",
        "me.bmax.apatch",
    };

    /** What the phone is asked: does a file exist, is a package installed. */
    interface Probe {
        boolean fileExists(String path);

        boolean packageInstalled(String pkg);
    }

    static final class Result {
        final List<String> suPaths, managers;

        Result(List<String> suPaths, List<String> managers) {
            this.suPaths = suPaths;
            this.managers = managers;
        }

        boolean found() {
            return !suPaths.isEmpty() || !managers.isEmpty();
        }

        /** "su in /system/bin, me.weishu.kernelsu": what was seen, for the log. */
        String summary() {
            if (!found()) {
                return "no su, no root manager app";
            }
            List<String> parts = new ArrayList<>();
            if (!suPaths.isEmpty()) {
                parts.add("su at " + String.join(", ", suPaths));
            }
            if (!managers.isEmpty()) {
                parts.add("manager app " + String.join(", ", managers));
            }
            return String.join("; ", parts);
        }
    }

    /** @pathEnv is PATH ("" when unset): its folders, then [SU_DIRS], each once. */
    static Result detect(String pathEnv, Probe probe) {
        Set<String> dirs = new LinkedHashSet<>();
        if (pathEnv != null) {
            for (String d : pathEnv.split(":")) {
                String n = d.trim();
                while (n.length() > 1 && n.endsWith("/")) {
                    n = n.substring(0, n.length() - 1);
                }
                if (!n.isEmpty()) {
                    dirs.add(n);
                }
            }
        }
        for (String d : SU_DIRS) {
            dirs.add(d);
        }
        List<String> su = new ArrayList<>();
        for (String d : dirs) {
            String f = d.equals("/") ? "/su" : d + "/su";
            if (probe.fileExists(f)) {
                su.add(f);
            }
        }
        List<String> managers = new ArrayList<>();
        for (String m : MANAGERS) {
            if (probe.packageInstalled(m)) {
                managers.add(m);
            }
        }
        return new Result(su, managers);
    }

    /** This phone: file stats and package lookups only. */
    static Result detect(Context c) {
        final PackageManager pm = c.getPackageManager();
        return detect(System.getenv("PATH"), new Probe() {
            @Override
            public boolean fileExists(String path) {
                try {
                    return new File(path).exists();
                } catch (SecurityException e) {
                    return false;
                }
            }

            @Override
            public boolean packageInstalled(String pkg) {
                try {
                    pm.getPackageInfo(pkg, 0);
                    return true;
                } catch (PackageManager.NameNotFoundException e) {
                    return false;
                }
            }
        });
    }
}

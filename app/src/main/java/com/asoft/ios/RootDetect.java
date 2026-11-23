package com.asoft.ios;

import android.content.Context;
import android.content.pm.PackageManager;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Is there root on this phone, without asking for it: looks for an su file and for the app of a root manager.
 * Nothing here runs su, so no root manager question appears. {@link #look(String, Looker)} is pure; the
 * Context variant asks the phone. Covered by RootDetectTest.
 */
final class RootDetect {
    static final String[] SU_FOLDERS = {"/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk"};
    static final String[] MANAGER_APPS = {
        "me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra", "app.kitsusu.manager",
        "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "io.github.huskydg.magisk", "me.bmax.apatch"
    };

    /** What the phone is asked. */
    interface Looker {
        boolean hasFile(String path);

        boolean hasApp(String packageName);
    }

    /** What was seen. Immutable. */
    static final class Found {
        final List<String> suFiles;       // paths, in the order looked at
        final List<String> managerApps;   // package names, in the order of MANAGER_APPS

        Found(List<String> suFiles, List<String> managerApps) {
            this.suFiles = Collections.unmodifiableList(new ArrayList<>(suFiles));
            this.managerApps = Collections.unmodifiableList(new ArrayList<>(managerApps));
        }

        boolean any() {
            return !suFiles.isEmpty() || !managerApps.isEmpty();
        }

        String oneLine() {
            List<String> parts = new ArrayList<>();
            if (!suFiles.isEmpty()) {
                parts.add("su at " + String.join(", ", suFiles));
            }
            if (!managerApps.isEmpty()) {
                parts.add("manager app " + String.join(", ", managerApps));
            }
            return parts.isEmpty() ? "no su, no root manager app" : String.join("; ", parts);
        }
    }

    private RootDetect() {
    }

    /** The folders of the PATH first, then the usual ones; each once. Pure. */
    static Found look(String pathEnv, Looker looker) {
        if (looker == null) {
            return new Found(new ArrayList<>(), new ArrayList<>());
        }
        Set<String> folders = new LinkedHashSet<>();
        if (pathEnv != null) {
            int start = 0;
            while (start <= pathEnv.length()) {
                int colon = pathEnv.indexOf(':', start);
                int end = colon < 0 ? pathEnv.length() : colon;
                String folder = clean(pathEnv.substring(start, end));
                if (!folder.isEmpty()) {
                    folders.add(folder);
                }
                start = end + 1;
            }
        }
        Collections.addAll(folders, SU_FOLDERS);

        List<String> files = new ArrayList<>();
        for (String folder : folders) {
            String path = folder.equals("/") ? "/su" : folder + "/su";
            if (looker.hasFile(path)) {
                files.add(path);
            }
        }
        List<String> apps = new ArrayList<>();
        for (String name : MANAGER_APPS) {
            if (looker.hasApp(name)) {
                apps.add(name);
            }
        }
        return new Found(files, apps);
    }

    /** This phone: the real PATH, real files, the installed apps. */
    static Found look(Context context) {
        final PackageManager packages = context == null ? null : context.getPackageManager();
        return look(System.getenv("PATH"), new Looker() {
            @Override
            public boolean hasFile(String path) {
                try {
                    return new File(path).exists();
                } catch (SecurityException e) {
                    return false;
                }
            }

            @Override
            public boolean hasApp(String packageName) {
                if (packages == null) {
                    return false;
                }
                try {
                    packages.getPackageInfo(packageName, 0);
                    return true;
                } catch (PackageManager.NameNotFoundException e) {
                    return false;
                } catch (RuntimeException e) {
                    return false;
                }
            }
        });
    }

    /** Trims, and removes trailing slashes; a lone "/" stays. */
    private static String clean(String folder) {
        String s = folder.trim();
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}

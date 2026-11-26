package com.asoft.ios;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * K18, debug builds only (flag file files/setup/a26/phone/k18-sampler): a memory sampler inside the guest for the
 * DataMigration boot (notes/handover-2026-11-25/k18-e0-result.md). DataMigration's own stackshots come only when a
 * migrator plugin runs past 5 min, so a boot whose plugins are quick leaves no memory record at all.
 *
 * The script runs in the guest's bash in the background (nohup, its output in a file, so the console stays quiet)
 * and writes one line about every 10 s: the epoch, vm_stat's page counts (free, active, inactive, speculative,
 * wired down, occupied by compressor; pages of 16 KB) and name=pid:footprint:footprint_peak (kB):jetsam band:dirty
 * state of the processes of the minute-16 peak from /usr/libexec/jetsam_priority -c -l (the migrator plugins'
 * com.apple.migrationpluginwrapper, iconservicesagent with its ~47 MB jetsam limit, backboardd, splashboardd,
 * SpringBoard, datamigrator, lsd); the first line is jetsam_priority's CSV header ("#H"). A changed pid is a kill and
 * a respawn. (ps gives every other process an rss of 0 there: no task port.) The guest has no grep, sed or awk:
 * bash's read and case do the filtering, and only vm_stat, jetsam_priority, sleep and (each minute) sync FILE are
 * started, about 3 processes per line.
 *
 * The script goes over in base64 pieces (each typed line well under the tty's 1 KB input queue, GuestConsole),
 * each piece written to its own file so a command typed again does the same thing; the start command starts the
 * script only when the pid it wrote last is not alive.
 */
final class K18Sampler {
    static final String FLAG = "k18-sampler";
    static final String DIR = "/private/var/tmp";
    static final String OUT = DIR + "/k18-sampler.txt";
    /** Base64 characters per typed piece. */
    static final int CHUNK = 380;
    static final String SCRIPT = """
            F=/private/var/tmp/k18-sampler.txt;T=/private/var/tmp/k18s.tmp;i=0
            while :;do
            vm_stat>$T;echo @>>$T;/usr/libexec/jetsam_priority -c -l>>$T 2>/dev/null
            s=${EPOCHSECONDS:-$(date +%s)};m=v;in=
            while IFS= read -r l;do
            if [ "$l" = @ ];then m=h
            elif [ $m = v ];then case "$l" in Pages\\ free*|Pages\\ active*|Pages\\ inactive*|Pages\\ spec*|Pages\\ wired*|Pages\\ occupied*) k=${l%%:*};k=${k#Pages };v=${l##* };s="$s ${k// /}=${v%.}";;esac
            else l=${l//[\\" ]/};IFS=, read -r -a R<<<"$l"
            case ",$l," in *,pid,*) ip=;in=;if=;ik=;ir=;id=;for n in "${!R[@]}";do case "${R[$n]}" in pid)ip=$n;;name)in=$n;;footprint)if=$n;;footprint_peak)ik=$n;;priority)ir=$n;;dirty)id=$n;;esac;done;[ $i = 0 ]&&echo "#H $l">>$F;continue;;esac
            [ -n "$in" ]&&case "${R[$in]}" in *migration*|*iconserv*|backboardd|splashboardd|SpringBoard|*datami*|lsd) s="$s ${R[$in]}=${R[$ip]}:${R[$if]}:${R[$ik]}:${R[$ir]}:${R[$id]}";;esac
            fi
            done<$T
            echo "$s">>$F
            i=$((i+1));[ $((i%6)) = 0 ]&&sync $F
            sleep 10
            done
            """;

    private K18Sampler() {
    }

    static boolean on(Context c) {
        return (c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && new File(PhoneSetup26.work(c), "phone/" + FLAG).isFile();
    }

    /** The lines typed to the guest's shell, in order: the pieces of the script, then the start. */
    static List<String> startCommands() {
        String b = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_8));
        List<String> l = new ArrayList<>();
        int n = 0;
        for (int i = 0; i < b.length(); i += CHUNK, n++) {
            l.add("echo " + b.substring(i, Math.min(b.length(), i + CHUNK)) + " > " + DIR + "/k18s." + n);
        }
        if (n > 10) {
            throw new IllegalStateException("k18s.[0-9] takes at most 10 pieces");
        }
        l.add("cd " + DIR + " && cat k18s.[0-9] | base64 -d > k18s.sh && { kill -0 $(cat k18s.pid 2> /dev/null) 2> /dev/null"
                + " || { nohup bash k18s.sh > /dev/null 2>&1 < /dev/null & echo $! > k18s.pid; }; }; echo k18-sampler pid $(cat k18s.pid); cd /");
        return l;
    }

    /** Starts the script in the guest (the boot's console, after the UI is up); says in the app log how it went. */
    static void start(Context c, GuestConsole con) {
        String last = null;
        for (String cmd : startCommands()) {
            last = con.run(cmd, 60_000, 30_000, true);
            if (last == null) {
                AppLog.note(c, "setup26: k18-sampler: no answer to \"" + cmd.substring(0, Math.min(48, cmd.length())) + "...\": not started");
                return;
            }
        }
        AppLog.note(c, "setup26: k18-sampler: " + last.trim().replaceAll("\\s+", " "));
    }

    /** Copies the guest's sampler file into files/setup/a26/phone/logs (@when: "dm-done", "boot-end"). */
    static void fetch(Context c, GuestConsole con, String when) {
        long t0 = System.currentTimeMillis();
        String o = con.run("cat " + OUT, 180_000, 60_000, true);
        if (o == null) {
            AppLog.note(c, "setup26: k18-sampler: no answer to cat " + OUT + " (" + when + ")");
            return;
        }
        File dir = new File(PhoneSetup26.work(c), "phone/logs");
        dir.mkdirs();
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date());
        File f = new File(dir, "k18-sampler-" + stamp + "-" + when + ".txt");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(o.replace("\r", "").getBytes(StandardCharsets.UTF_8));
            out.write('\n');
        } catch (IOException e) {
            AppLog.note(c, "setup26: k18-sampler: " + f.getName() + " not written: " + e.getMessage());
            return;
        }
        AppLog.note(c, String.format(Locale.ROOT, "setup26: k18-sampler: %d lines (%s) in phone/logs/%s, read in %d s",
                o.isEmpty() ? 0 : o.split("\r?\n").length, when, f.getName(), (System.currentTimeMillis() - t0) / 1000));
    }
}

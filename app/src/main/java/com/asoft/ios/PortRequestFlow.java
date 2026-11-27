package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * The port request, as the screens start it: for a phone that has no port, and for a port that needs an update (its
 * maintainer's flag, or an Android version it was not run on). A phone without a port that fails a floor no port can change
 * (PortRequest.blocking) is told so and gets no request: before root is asked for what the app reads itself, and after the
 * reading for the GPU. The steps: say what is read and ask; ask root (RootedGrant);
 * without root, say that root is needed and stop (no issue); with root, read the phone read-only (PortProbe, through
 * RootedShell), show the whole text, and only then open GitHub's new-issue page with the summary and the packed facts in the
 * link (PortRequest). Nothing is sent by the app and nothing goes to the clipboard. What can be tested without a phone is in
 * PortRequest, PortProbe, ReportPack and PortFilter.
 */
final class PortRequestFlow {
    private PortRequestFlow() {
    }

    /** A phone with no port. */
    static void forNewPort(Activity a) {
        start(a, PortRequest.Kind.NEW_PORT, null, null);
    }

    /** A port that needs an update; @why is the maintainer's reason or the Android version line. */
    static void forUpdate(Activity a, PortFile port, String why) {
        start(a, PortRequest.Kind.UPDATE, port, why);
    }

    private static void start(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        if (kind != PortRequest.Kind.NEW_PORT) {
            ask(a, kind, port, why);
            return;
        }
        // The engine's own check needs no root: a phone it already rules out is not asked for root.
        AlertDialog checking = waiting(a, "Checking this phone", "A moment.");
        new Thread(() -> {
            String blocked = null;
            try {
                PortProbe.App app = new PortProbe.App();
                app.selftest = HostedDevice.selftest(a);
                PortFacts f = new PortFacts();
                PortProbe.host(f, app, new ArrayList<String>());
                blocked = PortRequest.blockedText(PortRequest.floors(f));
            } catch (RuntimeException e) {
                // not read: the request goes on, and the reading as root decides
            }
            final String text = blocked;
            a.runOnUiThread(() -> {
                if (checking.isShowing()) {
                    checking.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (text != null) {
                    blocked(a, text);
                } else {
                    ask(a, kind, port, why);
                }
            });
        }, "port-request-floors").start();
    }

    private static void blocked(Activity a, String text) {
        new AlertDialog.Builder(a).setTitle(PortRequest.BLOCKED_TITLE).setMessage(text).setPositiveButton("OK", null).show();
    }

    private static void ask(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        new AlertDialog.Builder(a)
                .setTitle(kind == PortRequest.Kind.UPDATE ? PortRequest.ASK_TITLE_UPDATE : PortRequest.ASK_TITLE_NEW)
                .setMessage(PortRequest.askText(kind, why))
                .setPositiveButton(PortRequest.ASK_ROOT, (d, w) -> askRoot(a, kind, port, why))
                .setNegativeButton(StartChoice.CANCEL, null)
                .show();
    }

    private static AlertDialog waiting(Activity a, String title, String text) {
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setMessage(text).setCancelable(false).create();
        d.setCanceledOnTouchOutside(false);
        d.show();
        return d;
    }

    private static boolean gone(Activity a) {
        return a.isFinishing() || a.isDestroyed();
    }

    private static void askRoot(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        AlertDialog asking = waiting(a, StartChoice.ASKING_TITLE, StartChoice.ASKING_TEXT);
        new Thread(() -> {
            RootedGrant.Reading g = RootedGrant.ask();
            a.runOnUiThread(() -> {
                if (asking.isShowing()) {
                    asking.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (g.isRoot()) {
                    read(a, kind, port, why);
                } else {
                    new AlertDialog.Builder(a).setTitle(PortRequest.noRootTitle()).setMessage(PortRequest.noRootText(g))
                            .setPositiveButton("OK", null).show();
                }
            });
        }, "port-request-grant").start();
    }

    private static void read(Activity a, PortRequest.Kind kind, PortFile port, String why) {
        AlertDialog reading = waiting(a, "Collecting the facts", "Read only. It takes a few seconds.");
        new Thread(() -> {
            PortRequest.Draft draft;
            String blocked;
            try {
                PortFacts facts = PortProbe.collect(rootReader(), appFacts(a), requestLines(kind, port, why));
                blocked = kind == PortRequest.Kind.NEW_PORT ? PortRequest.blockedText(PortRequest.floors(facts)) : null;
                draft = PortRequest.build(facts, kind, why);
            } catch (RuntimeException e) {
                a.runOnUiThread(() -> {
                    if (reading.isShowing()) {
                        reading.dismiss();
                    }
                    if (!gone(a)) {
                        new AlertDialog.Builder(a).setTitle("The phone could not be read")
                                .setMessage("Reading failed (" + RootedShell.oneLine(String.valueOf(e.getMessage()))
                                        + "). Nothing was sent.").setPositiveButton("OK", null).show();
                    }
                });
                return;
            }
            final PortRequest.Draft done = draft;
            final String stop = blocked;
            a.runOnUiThread(() -> {
                if (reading.isShowing()) {
                    reading.dismiss();
                }
                if (gone(a)) {
                    return;
                }
                if (stop != null) {
                    blocked(a, stop);
                } else {
                    preview(a, done);
                }
            });
        }, "port-request-read").start();
    }

    /** The lines of the "request" section that say what this is for. */
    static List<String> requestLines(PortRequest.Kind kind, PortFile port, String why) {
        List<String> l = new ArrayList<>();
        l.add("kind=" + (kind == PortRequest.Kind.UPDATE ? "update" : "new"));
        if (port != null) {
            l.add("port=" + port.path);
            l.add("port_tier=" + port.tier);
            l.add("port_tested_sdk=" + (port.hasTestedSdk() ? port.sdkLow + "-" + port.sdkHigh : "none"));
            l.add("port_runtime=" + port.runtime);
        }
        if (why != null) {
            l.add("reason=" + RootedShell.oneLine(why));
        }
        return l;
    }

    /** What the app knows without root: its version, the root manager apps with their versions, the su files, the engine's check. */
    private static PortProbe.App appFacts(Activity a) {
        PortProbe.App app = new PortProbe.App();
        PackageManager pm = a.getPackageManager();
        try {
            android.content.pm.PackageInfo me = pm.getPackageInfo(a.getPackageName(), 0);
            app.appVersion = me.versionName + " (" + me.getLongVersionCode() + ")";
        } catch (PackageManager.NameNotFoundException e) {
            app.appVersion = "?";
        }
        RootDetect.Found found = RootDetect.look(a);
        for (String pkg : found.managerApps) {
            String version = "?";
            try {
                version = String.valueOf(pm.getPackageInfo(pkg, 0).versionName);
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                // listed without a version
            }
            app.managers.add(pkg + " " + version);
        }
        app.suFiles.addAll(found.suFiles);
        try {
            app.selftest = HostedDevice.selftest(a);
        } catch (RuntimeException e) {
            app.selftest = null;
        }
        return app;
    }

    /** Runs each command as root, one su call each, read only, with a limit on silence and on the whole. */
    private static PortProbe.Root rootReader() {
        return command -> {
            List<String> lines = new ArrayList<>();
            RootedShell.Outcome o = new RootedShell(command).run(null, lines::add, () -> 10_000L, 40_000L);
            String problem = o.fault != null ? o.fault : o.cutOff ? "it did not finish in time" : o.stopped ? "it was stopped" : null;
            return new PortProbe.Out(lines, problem);
        };
    }

    /** Everything that will be in the issue, before GitHub opens; Open GitHub is the only way on. */
    private static void preview(Activity a, PortRequest.Draft d) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * a.getResources().getDisplayMetrics().density);
        col.setPadding(pad, pad / 2, pad, 0);
        TextView intro = new TextView(a);
        intro.setText("This is everything that will be in the issue. Nothing was sent, and nothing is on the clipboard: GitHub "
                + "opens with this text filled in, and you press Submit there yourself."
                + (d.fits ? "" : "\n\n" + PortRequest.sentenceForTooLong(d)));
        intro.setTextSize(13);
        col.addView(intro);
        TextView text = new TextView(a);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(11);
        text.setPadding(0, pad / 2, 0, pad / 2);
        text.setText(String.join("\n", d.readable));
        text.setTextIsSelectable(true);
        col.addView(text);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(col);
        new AlertDialog.Builder(a)
                .setTitle("Check the request")
                .setView(scroll)
                .setPositiveButton(PortRequest.OPEN_GITHUB, (x, y) -> open(a, d.url))
                .setNegativeButton(StartChoice.CANCEL, null)
                .show();
    }

    private static void open(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(a, "No browser to open GitHub with", Toast.LENGTH_LONG).show();
        }
    }
}

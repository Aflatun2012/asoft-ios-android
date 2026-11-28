package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Set up's iOS 27 (the hosted XNU mode, in a build that carries its engine): a section of the setup page
 * (SetupSection) with its state in one line, its one action, and under Details the description, the download with a row
 * per member of Apple's IPSW, every step and the Wi-Fi switch. Reads SetupService.state twice a second, as SetupScreen
 * does for iOS 16. It makes the image set (PhoneSetupHosted); starting iOS 27 is the home panel's (HostedPanel).
 *
 * Everything it lists comes from tables: the steps from PhoneSetupHosted.STEPS, the members from the plan
 * (PhoneSetupHosted.plan), so a step or a member added later needs no change here.
 *
 * The kernel is made on the phone (HostedKernelJob) when the plan has the kernel kit; a kernel built on a PC (it links Apple's
 * corecrypto, HostedKernelImport) is the other way, and always wins: while its step is next and no kernel is in the image folder
 * the section offers "Choose kernel file…" (and the hash list from the same build, optional), which copies the pick to import/ for
 * the step to take in at the next Resume.
 *
 * "There" (green) is the set being whole (HostedImage.check ok, also when it was copied in by hand, with no step
 * marks) or every step being done. Then Set up is not offered, because it would write over the set, and Remove is.
 */
final class SetupHostedScreen {
    private static final int GRAY = Ui.DIM, RED = Ui.RED, GREEN = Ui.GREEN, ORANGE = Ui.ORANGE;
    private static final HostedData.Sizer STORE_SIZER = PhoneSetup::allocated;
    /** The image check reads a manifest and stats its files: off the UI thread, this often at most. */
    private static final long CHECK_EVERY_MS = 3000;

    private final Activity a;
    private final SetupSection sec;
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView total, details, free;
    /** Under the actions while an iPhone's data is on the phone and the set is not: what a set made now would do to it. */
    private TextView storeNote;
    private View errorButtons;
    private ProgressBar totalBar;
    private LinearLayout files;
    private TextView primary, cancel, remove;
    /** "Choose kernel file…" and the optional hash list's link: shown while the kernel step is next and no kernel is in the image folder. */
    private TextView chooseKernel, chooseHashes;
    private volatile boolean copying;
    private final Map<String, TextView[]> fileRows = new LinkedHashMap<>();
    private final Map<String, ProgressBar> fileBars = new LinkedHashMap<>();
    private final Map<String, TextView> stepRows = new LinkedHashMap<>();
    /** The plan's members (the download's rows), or null when this build cannot read its plan: the section then has no rows. */
    private HostedSetupPlan plan;
    /** What the last check of the image set found (off the UI thread), null before the first. */
    private volatile HostedImage.Check image;
    private boolean checking;
    private long checkedAt;
    /** What Remove would give back, measured off the UI thread once the set is there; -1 unknown. */
    private volatile long setBytes = -1;
    private boolean measuring, wasThere;
    private volatile boolean removing;
    /** What a tap on Set up or Remove had to say (iOS runs, another install runs), under the state line, for a few seconds. */
    private String said = "";
    private long saidUntil;

    SetupHostedScreen(Activity a) {
        this.a = a;
        sec = new SetupSection(a, HostedSetupText.SECTION_NAME, DeviceView.ISLAND, HostedPanel.TINT);
        build();
        tick();
    }

    /** Its views, for the setup screen to place (again, after it rebuilds its list). */
    View view() {
        if (sec.root.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) sec.root.getParent()).removeView(sec.root);
        }
        return sec.root;
    }

    /** The section's view, for the page to scroll to (view() would take it out of the page). */
    View section() {
        return sec.root;
    }

    /** The set is whole (the last check): iOS 27 can start from it. The finished banner and the notification word themselves by it. */
    boolean setOk() {
        HostedImage.Check c = image;
        return c != null && c.ok;
    }

    private TextView text(LinearLayout to, String s, float size, int color) {
        return Ui.text(a, to, s, size, color);
    }

    /** "Cancel the install?" for iOS 27's setup: its own Cancel and the setup notification's (SetupActivity). */
    void askCancel() {
        if (SetupService.hostedUpdate()) {
            // an update of a finished set: a Cancel drops what it made so far and leaves iOS 27 as it was
            new android.app.AlertDialog.Builder(a)
                    .setTitle(HostedUpdate.CANCEL_TITLE)
                    .setMessage(HostedUpdate.CANCEL_TEXT)
                    .setPositiveButton(HostedUpdate.CANCEL_YES, (d, w) -> SetupService.cancel(a, SetupService.HOSTED27))
                    .setNegativeButton("Keep going", null)
                    .show();
            return;
        }
        new android.app.AlertDialog.Builder(a)
                .setTitle("Cancel the install?")
                .setMessage("What was downloaded and made so far is deleted.")
                .setPositiveButton("Cancel install", (d, w) -> SetupService.cancel(a, SetupService.HOSTED27))
                .setNegativeButton("Keep going", null)
                .show();
    }

    private void build() {
        sec.error.setVisibility(View.GONE);
        errorButtons = SetupScreen.logButtons(a, sec.main, () -> SetupService.state.record);

        primary = Ui.capsule(a, "Set up", false, v -> onPrimary());
        sec.actions.addView(primary, new LinearLayout.LayoutParams(-2, -2));
        cancel = Ui.link(a, "Cancel", RED, v -> askCancel());
        sec.actions.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        remove = Ui.link(a, "Remove", RED, v -> onRemove());
        sec.actions.addView(remove, new LinearLayout.LayoutParams(-2, -2));
        // under the actions, not among them: Resume, this and Cancel side by side do not fit a phone's width
        chooseKernel = Ui.capsule(a, "Choose kernel file…", false, v -> pickKernel(false));
        sec.main.addView(chooseKernel, Ui.top(Ui.dp(a, 10)));
        ((LinearLayout.LayoutParams) chooseKernel.getLayoutParams()).width = -2;
        chooseHashes = Ui.link(a, "Choose kernel.kc.hashes (optional)", Ui.DIM, v -> pickKernel(true));
        sec.main.addView(chooseHashes, Ui.top(Ui.dp(a, 2)));
        ((LinearLayout.LayoutParams) chooseHashes.getLayoutParams()).width = -2;
        storeNote = Ui.text(a, sec.main, "", 12.5f, Ui.DIM);
        storeNote.setLineSpacing(Ui.dp(a, 1.5f), 1f);
        storeNote.setVisibility(View.GONE);
        ((LinearLayout.LayoutParams) storeNote.getLayoutParams()).topMargin = Ui.dp(a, 10);

        // -- Details
        text(sec.body, "iOS 27.0.1 for the hosted mode, from Apple's own servers: about 11.4 GB to download. The phone decrypts "
                + "the OS images itself, makes their hash lists and checks every file against Apple's pins, then fetches OneiOS's helper "
                + "files (37 MB) and makes iOS's Data seed in a helper VM; the set it makes is about 17 GB. The last piece is the kernel "
                + "collection: the phone makes it from Apple's own kernelcache with another helper file (40 MB); or, if you prefer, "
                + "choose a kernel built on a PC when the setup asks. Experimental: tried on the Galaxy S25 Ultra so far. "
                + "Keep the phone on its charger; you can use it meanwhile.", 13.5f, GRAY)
                .setLineSpacing(Ui.dp(a, 1.5f), 1f);
        free = text(sec.body, "", 12.5f, Ui.FAINT);
        free.setPadding(0, Ui.dp(a, 8), 0, 0);

        sec.heading("Download");
        total = text(sec.body, "", 15, Ui.TEXT);
        totalBar = sec.bar(sec.body, 4);
        details = text(sec.body, "", 13, GRAY);
        details.setPadding(0, Ui.dp(a, 8), 0, 0);
        files = new LinearLayout(a);
        files.setOrientation(LinearLayout.VERTICAL);
        sec.body.addView(files, Ui.top(Ui.dp(a, 6)));
        try {
            plan = PhoneSetupHosted.plan(a);
        } catch (java.io.IOException | RuntimeException e) {
            plan = null;        // the rows stay out; the steps, the state and the actions still show
            AppLog.note(a, "setup-hosted: no plan for the screen: " + e.getMessage());
        }

        sec.heading("Steps");
        for (String[] s : PhoneSetupHosted.STEPS) {
            TextView t = text(sec.body, "○  " + s[1], 14.5f, GRAY);
            t.setPadding(0, Ui.dp(a, 5), 0, Ui.dp(a, 5));
            stepRows.put(PhoneSetupHosted.GROUP + ":" + s[0], t);
        }

        Switch wifi = new Switch(a);
        wifi.setText("Download on Wi-Fi only");
        wifi.setTextColor(Ui.TEXT);
        wifi.setTextSize(15);
        // iOS's colours: green when on (the dark theme's own switch hardly shows)
        int[][] states = {{android.R.attr.state_checked}, {}};
        wifi.setThumbTintList(new android.content.res.ColorStateList(states, new int[] {Color.WHITE, 0xffd0d0d0}));
        wifi.setTrackTintList(new android.content.res.ColorStateList(states, new int[] {0xff30d158, 0xff48484a}));
        wifi.setChecked(SetupService.wifiOnly(a));
        wifi.setOnCheckedChangeListener((v, on) -> SetupService.setWifiOnly(a, on));
        sec.body.addView(wifi, Ui.top(Ui.dp(a, 14)));
    }

    // -- the actions

    private void tell(String s) {
        said = s;
        saidUntil = android.os.SystemClock.elapsedRealtime() + 8000;
    }

    /** Why Set up is refused now (the same words as the other screens use), or null. */
    private String refusal() {
        if (HostedService.running()) {
            return "Turn iOS 27 off first: the setup needs its memory and its files.";
        }
        if (Guest.running()) {
            return "Close iOS first (side bar > Saves > Save and close): the setup needs its memory.";
        }
        if (SetupService.state.running) {
            return "Another install is running: let it finish first.";
        }
        return null;
    }

    private void onPrimary() {
        SetupService.State s = SetupService.state;
        said = "";
        boolean mine = SetupService.HOSTED27.equals(s.target);
        if (s.running && mine) {
            switch (PauseAfter.tap(s.paused, SetupService.pausable(s.step), s.pauseAfter)) {
                case RESUME:
                    // (the service goes on with what it was running: the setup, or an update of the finished set)
                    if (SetupService.hostedUpdate()) {
                        SetupService.startHostedUpdate(a);
                    } else {
                        SetupService.startHosted(a);
                    }
                    break;
                case PAUSE: SetupService.pause(a); break;
                case PAUSE_AFTER: SetupService.pauseAfter(a); break;
                default: SetupService.dropPauseAfter(a); break;
            }
            return;
        }
        String no = refusal();
        if (no != null) {
            tell(no);
            return;
        }
        Battery.askOnce(a, "The setup takes about an hour", true, () -> SetupService.startHosted(a));
    }

    private void onRemove() {
        said = "";
        String no = HostedService.running() ? "Turn iOS 27 off first: its files are in use."
                : Guest.running() || SetupService.state.running ? "Another iOS or install is running: let it finish first." : null;
        if (no != null) {
            tell(no);
            return;
        }
        String size = setBytes > 0 ? SetupState.size(setBytes) : "about 17 GB";
        // what the user is told about the iPhone's data: it stays, but the files it was started from go with the set, and a set made
        // with other files makes iOS 27 start the iPhone over (HostedStoreSeed)
        File data = HostedRun.data(HostedRun.root(a));
        boolean store = HostedData.store(data).isFile();
        new android.app.AlertDialog.Builder(a)
                .setTitle("Remove iOS 27's files?")
                .setMessage(HostedStoreSeed.removeText(size, store, store ? HostedData.bytes(data, STORE_SIZER) : 0))
                .setPositiveButton("Remove", (d, w) -> removeNow())
                .setNegativeButton("Keep", null)
                .show();
    }

    /** What PhoneSetupHosted.remove deletes, for the size the dialog names and the state line (as the folders it takes). */
    private static List<File> removable(Context c) {
        File root = PhoneSetupHosted.root(c);
        return Arrays.asList(PhoneSetupHosted.work(c), HostedSetupCore.inputs(root), HostedRun.image(root), HostedKernelImport.importDir(root));
    }

    // -- the kernel file

    private void pickKernel(boolean hashes) {
        if (copying) {
            return;
        }
        a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                hashes ? SetupActivity.PICK_KERNEL_HASHES : SetupActivity.PICK_KERNEL);
    }

    /**
     * The file the user picked (SetupActivity.onActivityResult) copied into import/ as kernel.kc, or as kernel.kc.hashes: off
     * the UI thread, through a .part file, and the kernel checked at once (HostedKernelImport.problem) so that a wrong file
     * is refused here and not after the seed. The step itself takes it in at the next Resume.
     */
    void takePicked(Uri uri, boolean hashes) {
        if (copying) {
            return;
        }
        copying = true;
        Context c = a.getApplicationContext();
        new Thread(() -> {
            String say = null;
            File dir = HostedKernelImport.importDir(PhoneSetupHosted.root(c));
            File to = new File(dir, hashes ? HostedKernelImport.HASHES : HostedKernelImport.KERNEL), part = new File(to.getPath() + ".part");
            try {
                dir.mkdirs();
                try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("the file cannot be opened");
                    }
                    TarIo.copy(in, part);
                }
                if (hashes) {
                    // a chunk list of a 96 MB kernel is 3 KB; anything big is not one
                    if (part.length() > (1 << 20)) {
                        throw new IOException(to.getName() + " is " + part.length() + " bytes: that is not the kernel's hash list (about 3 KB)");
                    }
                } else {
                    String why = HostedKernelImport.problem(part, PhoneSetupHosted.plan(c).build, () -> false);
                    if (why != null) {
                        throw new IOException(why.replace(part.getName(), "The file you chose"));
                    }
                }
                if (!part.renameTo(to)) {
                    throw new IOException("cannot keep " + to.getName());
                }
                // (no word of success here: the info line says that a file is chosen, for as long as it is)
            } catch (IOException | RuntimeException e) {
                part.delete();
                say = (hashes ? "The hash list" : "The kernel") + " was not taken: " + e.getMessage();
                AppLog.note(c, "setup-hosted: choosing " + to.getName() + ": " + e);
            } finally {
                copying = false;
            }
            String shown = say;
            if (shown != null) {
                a.runOnUiThread(() -> tell(shown));
            }
        }, "setup-hosted-kernel").start();
    }

    private void removeNow() {
        removing = true;
        Context c = a.getApplicationContext();
        new Thread(() -> {
            try {
                PhoneSetupHosted.remove(c);
                SetupService.forget(c, SetupService.HOSTED27);
                AppLog.note(c, "setup-hosted: the image set was removed");
            } catch (RuntimeException e) {
                AppLog.note(c, "setup-hosted: remove stopped: " + e);
            } finally {
                image = null;
                setBytes = -1;
                checkedAt = 0;
                removing = false;
            }
        }, "setup-hosted-remove").start();
    }

    // -- following the service

    private void tick() {
        if (a.isFinishing() || a.isDestroyed()) {
            return;
        }
        update();
        h.postDelayed(this::tick, 500);
    }

    /** Starts the image check (it reads the manifest and stats the files) when it is due; the result lands in image. */
    private void checkLater() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (checking || removing || now - checkedAt < CHECK_EVERY_MS && image != null) {
            return;
        }
        checking = true;
        checkedAt = now;
        Context c = a.getApplicationContext();
        new Thread(() -> {
            HostedImage.Check r = HostedImage.check(HostedRun.image(HostedRun.root(c)));
            a.runOnUiThread(() -> {
                checking = false;
                if (!removing) {
                    image = r;
                }
            });
        }, "setup-hosted-check").start();
    }

    private void update() {
        SetupService.State s = SetupService.state;
        boolean mine = SetupService.HOSTED27.equals(s.target);
        boolean running = s.running && mine;
        boolean other = s.running && !mine;        // iOS 16 or iOS 26 / watchOS is being set up: one install at a time
        boolean serviceRuns = HostedService.running();
        checkLater();
        HostedImage.Check img = image;
        boolean setOk = img != null && img.ok;
        boolean filesIn = PhoneSetupHosted.installed(a);
        boolean started = PhoneSetupHosted.started(a);
        // there: the set is whole (made here or copied in by hand), or the steps are all done
        boolean there = !running && !removing && (setOk || filesIn);
        if (there && !wasThere) {
            setBytes = -1;
        }
        wasThere = there;
        if (there && setBytes < 0 && !measuring) {
            measuring = true;
            Context c = a.getApplicationContext();
            new Thread(() -> {
                setBytes = Installer.freedBytes(removable(c));
                measuring = false;
            }, "setup-hosted-size").start();
        }

        // the state line
        String progress = running ? SetupState.runningHosted(a)
                : started && !there ? SetupState.progress(SetupState.planHosted(a, true), -1) : null;
        String stateLine;
        if (removing) {
            stateLine = "Removing…";
        } else if (running && SetupService.hostedUpdate()) {
            // an update of the finished set (the home panel starts it): no step count, the set's steps are all done
            stateLine = s.paused ? "Paused" : HostedUpdate.RUNNING;
        } else if (there && !setOk) {
            // every step is done: the set is whole unless a file has gone since, and the check says which (not yet: "Checking…")
            stateLine = img == null ? "Checking…" : HostedSetupText.notWhole(img.problem);
        } else if (!running && !there && img == null && !started) {
            stateLine = "Checking…";
        } else {
            long when = setOk ? new File(HostedRun.image(HostedRun.root(a)), HostedImage.MANIFEST).lastModified() : 0;
            stateLine = SetupState.line(there, running, s.paused, progress, setBytes > 0 && setOk ? SetupState.size(setBytes) : "",
                    SetupState.day(when));
        }
        sec.setState(there ? SetupSection.THERE : running || removing ? SetupSection.WORKING : SetupSection.OFF, stateLine);
        sec.device.show(null, there, false);

        // a line under it: what to know now
        long freeBytes = a.getFilesDir().getUsableSpace();
        long need = PhoneSetupHosted.needBytes(a);
        String freeLine = need > 0 ? String.format(Locale.ROOT, "%s free on this phone; the next step needs about %s free.",
                SetupScreen.gb(freeBytes), SetupScreen.gb(need)) : SetupScreen.gb(freeBytes) + " free on this phone.";
        free.setText(freeLine);
        free.setTextColor(freeBytes < need ? ORANGE : Ui.FAINT);
        free.setVisibility(there ? View.GONE : View.VISIBLE);
        // the kernel: asked for while its step is next and none is in the image folder (the setup stops there until it is chosen)
        boolean askKernel = !there && !running && !other && !removing && "kernel".equals(PhoneSetupHosted.next(a))
                && !new File(HostedRun.image(HostedRun.root(a)), HostedKernelImport.KERNEL).exists();
        File brought = new File(HostedKernelImport.importDir(PhoneSetupHosted.root(a)), HostedKernelImport.KERNEL);
        String info;
        if (there) {
            info = setOk ? "Start it from the home screen." : "";
        } else if (askKernel && copying) {
            info = "Copying the file…";
        } else if (askKernel && brought.isFile()) {
            info = "Your kernel file is chosen (" + SetupState.size(brought.length()) + "). Tap Resume to take it in.";
        } else if (askKernel && !running && mine && HostedSetupText.kernelAsk(s.error)) {
            // the setup stopped for want of the kernel: that is its own answer, the words say how to bring one
            info = s.error;
        } else if (askKernel) {
            info = HostedSetupText.kernelNext(HostedKernelImport.importDir(PhoneSetupHosted.root(a)), plan);
        } else if (other) {
            info = ("a26".equals(s.target) ? "iOS 26 or watchOS" : "iOS 16") + " is being set up: one install at a time.";
        } else if (running && s.held && s.holdNote != null) {
            info = s.holdNote;      // a hot or flat phone holds the decrypt: say so (HoldRule)
        } else if (running) {
            info = s.text;
        } else if (serviceRuns) {
            info = "iOS 27 is on: turn it off before the setup.";
        } else {
            info = "11.4 GB from Apple, about an hour. Keep the phone on its charger.";
        }
        SetupSection.say(sec.info, info, Ui.DIM);
        // short on room is said outside the details: it stops the install
        SetupSection.say(sec.extra, !there && !running && need > 0 && freeBytes < need ? freeLine : "", ORANGE);
        // the iPhone's data is still here while the set is not: what a set made now may do to it (the store is one stat)
        File dataDir = HostedRun.data(HostedRun.root(a));
        boolean storeThere = !there && !removing && HostedData.store(dataDir).isFile();
        SetupSection.say(storeNote, storeThere ? HostedStoreSeed.setupNote(HostedData.bytes(dataDir, STORE_SIZER)) : "", Ui.DIM);
        String err = mine && s.error != null ? s.error : android.os.SystemClock.elapsedRealtime() < saidUntil ? said : "";
        // (the kernel's words are the info line's above, not a red error)
        SetupSection.say(sec.error, askKernel && HostedSetupText.kernelAsk(err) ? "" : err, RED);
        chooseKernel.setVisibility(askKernel ? View.VISIBLE : View.GONE);
        chooseKernel.setEnabled(!copying);
        chooseHashes.setVisibility(askKernel ? View.VISIBLE : View.GONE);
        errorButtons.setVisibility(mine && s.error != null && s.record != null && !s.running ? View.VISIBLE : View.GONE);

        // the buttons: only the download and the decrypt pause at once (the hash lists and the check would have to start over:
        // there the button asks for a pause after the step)
        primary.setText(running ? PauseAfter.label(s.paused, SetupService.pausable(s.step), s.pauseAfter) : started ? "Resume" : "Set up");
        primary.setVisibility(there || removing ? View.GONE : View.VISIBLE);
        primary.setEnabled(!other);
        primary.setAlpha(other ? 0.4f : 1f);
        cancel.setVisibility(!there && !other && (running || started) ? View.VISIBLE : View.GONE);
        remove.setVisibility(there && !running && !removing ? View.VISIBLE : View.GONE);
        sec.follow(running);

        // the download and its steps (Details)
        List<IpswFetch.Item> items = mine ? s.items : Collections.emptyList();
        Map<String, IpswFetch.Item> byName = new LinkedHashMap<>();
        long got = 0, size = 0;
        for (IpswFetch.Item it : items) {
            byName.put(it.member, it);
            got += it.done.get();
            size += it.total;
        }
        boolean fetchDone = PhoneSetupHosted.done(a, "fetch");
        boolean fetching = running && (PhoneSetupHosted.GROUP + ":fetch").equals(s.step);
        long planned = 0;
        if (plan != null) {
            for (HostedSetupPlan.Member m : plan.members) {
                planned += m.downloadBytes();
                IpswFetch.Item it = byName.get(m.name);
                long own = m.downloadBytes();
                if (it != null) {
                    row(m, it.done.get(), it.total > 0 ? it.total : own, it.state, it.error);
                } else if (fetchDone || there || fetching && !byName.isEmpty()) {
                    // not among the members this run fetches: an earlier run placed and checked it
                    row(m, own, own, "ok", null);
                } else {
                    row(m, 0, own, "waiting", null);
                }
            }
        }
        if (size > 0 && fetching) {
            total.setText(String.format(Locale.ROOT, "%s of %s from Apple", SetupScreen.gb(got), SetupScreen.gb(size)));
            totalBar.setProgress((int) (got * 1000 / size));
        } else {
            boolean downloaded = fetchDone || there;
            total.setText(downloaded ? "Downloaded and checked" : planned > 0 ? SetupScreen.gb(planned) + " from Apple" : "From Apple");
            totalBar.setProgress(downloaded ? 1000 : 0);
        }
        if (fetching && s.mbps > 0) {
            details.setText(String.format(Locale.ROOT, "%.1f MB/s · %s left · %d connections%s", s.mbps,
                    SetupScreen.minutes((size - got) / 1e6 / s.mbps), s.connections, s.servers.isEmpty() ? "" : " · " + s.servers));
        } else if (running && s.waitingForNetwork) {
            details.setText("No internet connection: it goes on by itself when the phone is online again");
        } else if (running && s.waitingForWifi) {
            details.setText("Waiting for Wi-Fi (Download on Wi-Fi only is on)");
        } else if (running && s.held) {
            details.setText(s.holdNote != null ? s.holdNote : "Paused");
        } else if (running && s.paused) {
            details.setText("Paused: what came stays, Resume goes on from there");
        } else if (running && s.pauseAfter) {
            details.setText(PauseAfter.PENDING_TEXT);
        } else {
            details.setText(fetching ? "Finding Apple's fastest servers…" : "");
        }
        for (String[] st : PhoneSetupHosted.STEPS) {
            String key = PhoneSetupHosted.GROUP + ":" + st[0];
            TextView t = stepRows.get(key);
            boolean fetchStep = "fetch".equals(st[0]);
            // (an update runs steps that are done: the one it is at shows as running)
            boolean again = running && key.equals(s.step) && SetupService.hostedUpdate();
            if (PhoneSetupHosted.done(a, st[0]) && !again) {
                t.setText("✓  " + st[1]);
                t.setTextColor(GREEN);
            } else if (running && key.equals(s.step)) {
                t.setText("●  " + st[1] + (s.pct >= 0 && !fetchStep ? " (" + s.pct + "%)" : "")
                        + (s.text.isEmpty() || fetchStep ? "" : "\n    " + s.text));
                t.setTextColor(Ui.TEXT);
            } else {
                t.setText("○  " + st[1]);
                t.setTextColor(GRAY);
            }
        }
    }

    /** One member's row in the download: its friendly name (by role), its state on the right, its bar under. */
    private void row(HostedSetupPlan.Member m, long d, long size, String st0, String err) {
        TextView[] r = fileRows.get(m.name);
        ProgressBar b = fileBars.get(m.name);
        if (r == null) {
            r = sec.fileRow(files, HostedSetupText.memberName(m.role, m.leaf()), fileRows.isEmpty());
            b = sec.bar(files, 3);
            fileRows.put(m.name, r);
            fileBars.put(m.name, b);
        }
        long t = Math.max(1, size);
        String state;
        int color = GRAY;
        switch (st0) {
            case "ok":
                state = "✓ " + SetupScreen.gb(size) + " checked";
                color = GREEN;
                break;
            case "verifying":
                state = "Checking…";
                color = Ui.TEXT;
                break;
            case "failed":
                state = "✕ " + (err == null ? "failed" : err);
                color = RED;
                break;
            case "fetching":
                state = SetupScreen.gb(d) + " of " + SetupScreen.gb(size);
                color = Ui.TEXT;
                break;
            default:
                state = d > 0 ? SetupScreen.gb(d) + " of " + SetupScreen.gb(size) : SetupScreen.gb(size);
                break;
        }
        r[1].setText(state);
        r[1].setTextColor(color);
        b.setProgress((int) (Math.min(d, t) * 1000 / t));
    }
}

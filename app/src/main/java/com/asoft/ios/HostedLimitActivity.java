package com.asoft.ios;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.List;

/**
 * What the panel's Start shows when Android's limit on an app's child processes is, or may be, in force (HostedPhantom): why
 * iOS 27 meets it, the steps in Settings (Android 14 and later have a switch in Developer options), and the app's own way
 * through its Wireless debugging pairing (WirelessAdb), which asks first and says exactly which two settings it changes and how
 * to put them back. "Check again" reads the state again (with adb when the pairing is there). A start needs the limit seen lifted:
 * the user's word is not taken. Where Developer options are blocked by an administrator the limit cannot be lifted: the screen
 * is then the warning (what Android does to iOS 27 under the limit, what to do about it) with a start of its own, shown again at
 * every start. The words are HostedLimitText; the lift and its undo are HostedLift.
 * <p>
 * A configuration change recreates this activity while an adb call runs in its thread: what the call is doing (busy) and what it
 * said (message) live in statics, so the new instance neither starts a second call nor misses the result.
 */
public class HostedLimitActivity extends Activity {
    private static final int REQ_NOTIFICATIONS = 8;

    private LinearLayout box;
    private HostedPhantom.Reading reading;
    private HostedPhantom.State state;
    /**
     * An adb call is running (a lift, its read, an undo): taps wait. Static: a configuration change recreates the activity while the
     * call's thread runs, and the new instance must not start a second one.
     */
    private static volatile boolean busy;
    /** What the last lift, undo or read said, shown on the screen until dismissed. Static, so a result that arrives while the activity is being recreated is not lost. */
    private static volatile String message;
    /** The newest refresh: an older one that comes back later is dropped. */
    private int generation;
    /** The dialog this instance shows, dismissed when it goes (a dialog of a gone activity leaks its window). */
    private AlertDialog dialog;

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFitsSystemWindows(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(22), dp(18), dp(30));
        scroll.addView(box);
        setContentView(scroll);
        Ui.text(this, box, "Checking…", 15, Ui.DIM);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh(true, false);
    }

    /**
     * Reads the state off the main thread (with adb when the pairing is there and in reach), then draws. @force: the user asked
     * (Check again), so a try that failed a moment ago does not stand in for this one; opening the screen and the redraws after a
     * result do not force, and meet the Start's failure at once instead of looking for the port again.
     */
    private void refresh(boolean adb, boolean force) {
        final int gen = ++generation;
        new Thread(() -> {
            HostedPhantom.Reading r = HostedPhantomAccess.read(this, adb, force);
            HostedPhantom.State s = HostedPhantom.decide(r);
            runOnUiThread(() -> {
                if (gen != generation || isFinishing() || isDestroyed()) {
                    return;
                }
                reading = r;
                state = s;
                draw();
            });
        }, "hosted-limit-read").start();
    }

    private TextView add(TextView t, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(topDp);
        box.addView(t, lp);
        return t;
    }

    private TextView text(String s, float sp, int color, int topDp) {
        TextView t = Ui.text(this, box, s, sp, color);
        t.setLineSpacing(dp(2), 1f);
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(topDp);
        return t;
    }

    private void draw() {
        box.removeAllViews();
        boolean blocks = HostedPhantom.blocksStart(state);
        boolean warns = HostedPhantom.startsAfterWarning(state);
        boolean paired = WirelessAdb.paired(this) && !WirelessAdb.refused(this);
        String said = message;
        if (said != null) {
            // the last lift's, undo's or read's own words, until the user has read them
            text(said, 14.5f, Ui.ORANGE, 0);
            add(Ui.link(this, "OK", Ui.LINK, v -> {
                message = null;
                draw();
            }), 2);
            Ui.line(this, box, 14, 8);
        }
        TextView title = text(HostedLimitText.headline(state), 24, Ui.TEXT, 0);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        text(HostedLimitText.finding(state, reading), 14, Ui.DIM, 8);
        if (warns) {
            // Developer options and adb are blocked by the administrator: no steps, no lift button. What Android does to iOS 27
            // under the limit, what to do about it, and the start from here (asked again at every start: nothing is kept)
            text(HostedLimitText.WARNING, 14.5f, Ui.TEXT, 16);
            text(HostedLimitText.WARNING_HEAD, 17, Ui.TEXT, 22).setTypeface(Ui.MEDIUM);
            text(HostedLimitText.warningAdvice(), 14, Ui.DIM, 6);
            add(Ui.capsule(this, HostedLimitText.START_ANYWAY, false, v -> startAfterWarning()), 14);
        } else if (blocks) {
            text(HostedLimitText.WHY, 14.5f, Ui.TEXT, 16);
            drawSettingsWay();
            drawAppWay(paired);
        } else {
            text("iOS 27 can start now: go back and tap Start.", 14.5f, Ui.TEXT, 16);
        }
        String undo = HostedLimitText.undoOffer(HostedPhantomAccess.appliedByApp(this));
        if (undo != null) {
            Ui.line(this, box, 22, 0);
            text(undo, 13.5f, Ui.DIM, 14);
            add(Ui.link(this, "Undo", Ui.RED, v -> undo()), 4);
        }
        Ui.line(this, box, 22, 0);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(Ui.capsule(this, "Check again", !blocks, v -> {
            Toast.makeText(this, "Checking…", Toast.LENGTH_SHORT).show();
            refresh(true, true);
        }), new LinearLayout.LayoutParams(-2, -2));
        row.addView(Ui.link(this, "Back", Ui.LINK, v -> finish()), new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.topMargin = dp(18);
        box.addView(row, rlp);
    }

    /** The Settings way: numbered steps and the button (Android 14 and later), or what an Android without the switch has. */
    private void drawSettingsWay() {
        int sdk = reading.sdk;
        text("In Settings", 17, Ui.TEXT, 22).setTypeface(Ui.MEDIUM);
        List<String> steps = HostedLimitText.settingsSteps(sdk);
        if (steps.isEmpty()) {
            text(HostedLimitText.noSwitchNote(sdk), 14, Ui.DIM, 6);
            return;
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            b.append(i > 0 ? "\n" : "").append(i + 1).append(". ").append(steps.get(i));
        }
        text(b.toString(), 14, Ui.DIM, 6);
        add(Ui.capsule(this, "Open Developer options", false, v -> openDeveloperOptions()), 12);
        text(HostedLimitText.SWITCH_RESET_NOTE, 12.5f, Ui.FAINT, 8);
        if (state == HostedPhantom.State.ASSUMED_ON) {
            text(HostedLimitText.switchUnseenNote(), 12.5f, Ui.FAINT, 8);
        }
    }

    /** The app's own way: through the Wireless debugging pairing. */
    private void drawAppWay(boolean paired) {
        text("Or let the app do it", 17, Ui.TEXT, 26).setTypeface(Ui.MEDIUM);
        if (!WirelessAdb.supported()) {
            text("Needs Android 11 or later.", 14, Ui.DIM, 6);
            return;
        }
        text(HostedLimitText.liftOffer(paired, reading.adbFailure), 14, Ui.DIM, 6);
        add(Ui.capsule(this, HostedLimitText.liftButton(paired), paired, v -> lift()), 12);
    }

    // -- the start from the warning

    /**
     * The start a phone gets where the limit cannot be lifted: what the panel's Start does once the limit is out of the way (the
     * memory sheet, then the service and the screen), with the word that it came from the warning. The service reads the limit
     * again and refuses a start the warning does not cover.
     */
    private void startAfterWarning() {
        if (HostedService.running()) {
            startActivity(new Intent(this, HostedScreenActivity.class));
            finish();
            return;
        }
        if (Guest.running() || Guest.setupOwns() || SetupService.busy()) {
            Toast.makeText(this, "Only one iOS at a time: turn the other off first", Toast.LENGTH_LONG).show();
            return;
        }
        LowMemory.askBeforeStart(this, "iOS 27", HostedPrefs.needBytes(HostedPrefs.ramMiB(this)), () -> {
            try {
                HostedService.start(this, true);
                startActivity(new Intent(this, HostedScreenActivity.class));
                finish();
            } catch (RuntimeException e) {
                Toast.makeText(this, "iOS 27 could not be started: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    // -- the app's own way

    private static String why(Exception e) {
        return HostedPhantomAccess.failure(e);
    }

    /**
     * A call's thread is done: it says @result on the screen (kept in the static message, so a recreated activity shows it) and
     * lets the next call start. Runs on the call's thread.
     */
    private void callDone(String result) {
        if (result != null) {
            message = result;
        }
        busy = false;
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                refresh(false, false);
            }
        });
    }

    private void lift() {
        if (busy) {
            return;
        }
        if (!WirelessAdb.paired(this) || WirelessAdb.refused(this)) {
            startPairing();
            return;
        }
        if (WirelessAdb.switchedOn(this) == 0) {
            Toast.makeText(this, "Turn Wireless debugging on first (Developer options, on Wi-Fi).", Toast.LENGTH_LONG).show();
            openDeveloperOptions();
            return;
        }
        busy = true;
        Toast.makeText(this, "Reading the settings…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            HostedPhantom.AdbRead before = null;
            String error = null;
            try {
                before = HostedPhantomAccess.readViaAdb(this);
            } catch (IOException | RuntimeException e) {
                error = why(e);
            }
            HostedPhantom.AdbRead b = before;
            if (b == null) {
                callDone(HostedLimitText.liftResult(false, error));
                return;
            }
            busy = false;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    confirmLift(b);
                }
            });
        }, "hosted-limit-read").start();
    }

    /** Says exactly what will change and how to undo it; nothing is written before "Lift it". */
    private void confirmLift(HostedPhantom.AdbRead before) {
        dismissDialog();
        dialog = new AlertDialog.Builder(this)
                .setTitle(HostedLimitText.CONFIRM_TITLE)
                .setMessage(HostedLimitText.confirmBody(before, HostedPhantomAccess.appliedByApp(this)))
                .setPositiveButton("Lift it", (d, w) -> doLift(before))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void doLift(HostedPhantom.AdbRead before) {
        if (busy) {
            return;
        }
        busy = true;
        Toast.makeText(this, "Changing the settings…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String result;
            try {
                result = HostedLimitText.liftResult(HostedPhantomAccess.apply(this, before), null);
            } catch (IOException | RuntimeException e) {
                result = HostedLimitText.liftResult(false, why(e));
            }
            callDone(result);
        }, "hosted-limit-lift").start();
    }

    private void undo() {
        if (busy) {
            return;
        }
        busy = true;
        Toast.makeText(this, "Putting the settings back…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            try {
                HostedPhantomAccess.undo(this);
            } catch (IOException | RuntimeException e) {
                error = why(e);
            }
            callDone(HostedLimitText.undoResult(error));
        }, "hosted-limit-undo").start();
    }

    private void dismissDialog() {
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }

    // -- the pairing and Developer options (the same steps as the home screen's Wireless debugging row)

    private void startPairing() {
        // the code goes into a notification: Android 13 and later ask the user for those first
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        dismissDialog();
        dialog = new AlertDialog.Builder(this)
                .setTitle("Pair with Wireless debugging")
                .setMessage("1. Tap Pair: Developer options open.\n"
                        + "2. Wireless debugging (needs Wi-Fi): on, then \"Pair device with pairing code\".\n"
                        + "3. A notification of this app asks for the six digits: type them there, without leaving that screen.\n"
                        + "4. Come back here and tap Check again.\n\n"
                        + "Only this app, on this phone, uses the pairing.")
                .setPositiveButton("Pair", (d, w) -> {
                    WadbPairService.start(this);
                    openDeveloperOptions();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_NOTIFICATIONS) {
            return;
        }
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startPairing();
        } else {
            Toast.makeText(this, "The pairing code is typed into a notification of this app: allow its notifications first.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (RuntimeException e) {
            Toast.makeText(this, "Developer options are off: Settings > About phone > Software information, tap Build number "
                    + "seven times, then open Developer options.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        generation++;
        dismissDialog();
        super.onDestroy();
    }
}

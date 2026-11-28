package com.asoft.ios;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

/**
 * iOS 27's screen (the hosted XNU mode): a full-screen view of xnuhost's frames that sends the touches and the volume
 * keys back, over the session's sockets (HostedScreenView). Only a viewer: the guest belongs to HostedService, so
 * closing this and opening it again (or the system recreating it) reconnects, and a start is never made from here.
 *
 * iOS powers its display off by itself (the lock screen's idle sleep): xnuhost writes session/display-power ("1" / "0")
 * from the guest kernel's power line. While it is 0 a cover lies over the screen; a tap on it presses Home, which wakes
 * iOS's display. The bar's side button presses iOS's side button (KEY_POWER): iOS locks and its display goes off, or
 * a display that is off wakes to the lock screen. That needs the kernel of the 2026-11-23 kit, whose buttons device
 * iOS takes as its lock button; a set made before it ignores the key. With that kernel the volume keys no longer wake
 * a display that is off (as on an iPhone). Until the guest's first frame (session/ready) the cover says it is starting.
 *
 * Leaving the screen (Home, another app from Recents) keeps it on the display as a small window, Android's
 * picture-in-picture, unless the setting is off (SmallWindow says why: a visible window keeps the guest's speed). The
 * small window has no bar, takes no touches, and does not set the phone's brightness.
 */
public class HostedScreenActivity extends Activity {
    private static final String TAG = "hosted";
    private static final long POLL_MS = 300, KEY_HOLD_MS = 100, GONE_MS = 4000;
    private static final int COVER_NONE = 0, COVER_STARTING = SmallWindow.COVER_STARTING, COVER_OFF = SmallWindow.COVER_OFF;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HostedScreenView screenView;
    private TextView cover;
    private HostedBar bar;
    private int coverState = COVER_NONE;
    private File session;
    /** In the small window (picture-in-picture) now. */
    private boolean small;
    /** The window holds the phone's display on (FLAG_KEEP_SCREEN_ON is set). */
    private boolean keepsDisplayOn = true;
    /** The phone has picture-in-picture and took this screen's parameters. */
    private boolean pipHasIt;
    /** What Android was last told about the small window: whether to make it on leaving, and its shape. */
    private boolean pipSent, pipWant;
    private int pipNum, pipDen;
    /** Uptime (ms) when the guest was first seen gone; 0 while it runs. */
    private long goneSince;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (screenView == null) {
                return;
            }
            pollCover();
            pollBrightness();
            pollSmallWindow();
            pollGuest();
            keepThumb(false);
            ui.postDelayed(this, POLL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // A start while the phone sleeps wakes the screen: a top app behind a dark screen is frozen (its child
        // processes stop in do_freezer_trap), and the guest is the app's own child.
        setTurnScreenOn(true);
        setShowWhenLocked(true);
        if (!HostedService.running()) {
            // a restore from Recents after the guest ended: nothing to show, and nothing to start from here
            Toast.makeText(this, "iOS 27 is not running", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        session = HostedRun.session(HostedRun.root(this));
        screenView = new HostedScreenView(this, session);
        cover = makeCover();
        FrameLayout frame = new FrameLayout(this);
        frame.addView(screenView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // above the cover: the bar's buttons work while iOS's display is off or it is starting
        bar = new HostedBar(this, new HostedBar.Actions() {
            @Override
            public void home() {
                homeAction();
            }

            @Override
            public void sideButton() {
                sideAction();
            }

            @Override
            public void touchLock(boolean locked) {
                if (screenView != null) {
                    screenView.setTouchLocked(locked);
                }
            }
        });
        frame.addView(bar.view(), bar.layoutParams());
        frame.addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or, ob) -> {
            if (b2 - t != ob - ot) {
                bar.place();
            }
        });
        bar.view().post(bar::place);
        setContentView(frame);
        applySystemBars();
        pipHasIt = getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
        small = isInPictureInPictureMode();
        if (small) {
            bar.view().setVisibility(View.GONE);
        }
        pollCover();
        pollSmallWindow();
        ui.post(poll);
        Log.i(TAG, "screen: showing " + session.getPath());
    }

    // Black, so the panel shows nothing while there is no picture; it takes every touch (none reaches the guest).
    private TextView makeCover() {
        TextView c = new TextView(this);
        c.setBackgroundColor(Color.BLACK);
        c.setTextColor(Color.rgb(110, 110, 110));
        c.setTextSize(SmallWindow.textSize(false, 16));
        c.setGravity(Gravity.CENTER);
        c.setText(SmallWindow.coverText(COVER_STARTING, false));
        c.setVisibility(View.GONE);
        c.setClickable(true);                 // it swallows the touches while it is up, whatever it says
        c.setOnClickListener(v -> {
            if (coverState == COVER_OFF) {
                wakeGuest();
            }
        });
        return c;
    }

    private void pollCover() {
        if (cover == null) {
            return;
        }
        // a missing display-power file is "on": xnuhost writes it only at the guest's first change and removes it at its start
        boolean ready = new File(session, "ready").exists();
        boolean off = "0".equals(readSmall(new File(session, "display-power")));
        int want = !ready ? COVER_STARTING : off ? COVER_OFF : COVER_NONE;
        if (want == coverState) {
            return;
        }
        coverState = want;
        coverSince = SystemClock.uptimeMillis();
        showCover();
        keepDisplay();
        Log.i(TAG, "screen: cover " + (want == COVER_NONE ? "hidden" : want == COVER_OFF ? "shown: iOS's display is off" : "shown: starting"));
    }

    /** The cover as its state and the window's size ask: hidden, or its words in the size that fits. */
    private void showCover() {
        if (cover == null) {
            return;
        }
        if (coverState != COVER_NONE) {
            cover.setTextSize(SmallWindow.textSize(small, 16));
            cover.setText(SmallWindow.coverText(coverState, small));
        }
        cover.setVisibility(coverState == COVER_NONE ? View.GONE : View.VISIBLE);
    }

    /** FLAG_KEEP_SCREEN_ON as SmallWindow.keepsDisplayOn says: always on the full screen, in the small window while iOS's display is on. */
    private void keepDisplay() {
        boolean keep = SmallWindow.keepsDisplayOn(small, coverState == COVER_OFF);
        if (keep == keepsDisplayOn) {
            return;
        }
        keepsDisplayOn = keep;
        if (keep) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        Log.i(TAG, "screen: the window " + (keep ? "holds the phone's display on" : "lets the phone's display sleep"));
    }

    /**
     * iOS's brightness slider on this window (xnuhost's overlay mode publishes it as session/brightness, HostedOverlay): the
     * phone's own while iOS's display is off or at its lowest level.
     */
    private float brightness = -2f;

    private void pollBrightness() {
        float want = SmallWindow.brightness(small,
                HostedOverlay.windowBrightness(readSmall(new File(session, HostedOverlay.BRIGHTNESS)), coverState == COVER_OFF));
        if (want == brightness) {
            return;
        }
        brightness = want;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = want < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : want;
        getWindow().setAttributes(lp);
        Log.i(TAG, "screen: window brightness " + (want < 0 ? "the phone's own" : String.format(java.util.Locale.ROOT, "%.3f", want)));
    }

    // ---- the small window (picture-in-picture, SmallWindow) -----------------------------------------------------------

    private boolean smallWindowWanted() {
        return SmallWindow.wanted(HostedPrefs.smallWindow(this), pipHasIt, HostedService.running());
    }

    private PictureInPictureParams smallWindowParams(boolean want, int[] aspect) {
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder().setAspectRatio(new Rational(aspect[0], aspect[1]));
        if (Build.VERSION.SDK_INT >= 31) {
            // Android 12 and later make the window themselves when the screen is left, in one motion with the Home gesture
            b.setAutoEnterEnabled(want);
        }
        return b.build();
    }

    /**
     * Tells Android the small window's shape (the frame's) and whether to make it when the screen is left; sent again
     * only when one of the two changed (the setting, the guest ending, the frame's size from xnuhost's hello).
     */
    private void pollSmallWindow() {
        if (screenView == null || !pipHasIt) {
            return;
        }
        boolean want = smallWindowWanted();
        int[] a = SmallWindow.aspect(screenView.frameWidth(), screenView.frameHeight());
        if (pipSent && want == pipWant && a[0] == pipNum && a[1] == pipDen) {
            return;
        }
        try {
            setPictureInPictureParams(smallWindowParams(want, a));
            pipSent = true;
            pipWant = want;
            pipNum = a[0];
            pipDen = a[1];
            Log.i(TAG, "screen: small window " + (want ? "on leaving, " : "not made, ") + a[0] + ":" + a[1]);
        } catch (RuntimeException e) {
            // Android takes no picture-in-picture for this screen here: it is left as before, with no window
            pipHasIt = false;
            Log.i(TAG, "screen: no small window on this phone: " + e);
        }
    }

    // Android 11 and older have no auto-enter: the screen asks for the small window when the user leaves it.
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT >= 31 || screenView == null || !smallWindowWanted() || isInPictureInPictureMode()) {
            return;
        }
        try {
            boolean in = enterPictureInPictureMode(
                    smallWindowParams(true, SmallWindow.aspect(screenView.frameWidth(), screenView.frameHeight())));
            Log.i(TAG, "screen: small window asked for on leaving: " + in);
        } catch (RuntimeException e) {
            Log.i(TAG, "screen: no small window: " + e);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inSmallWindow, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inSmallWindow, newConfig);
        small = inSmallWindow;
        if (screenView == null) {
            return;
        }
        // the bar's buttons could not be touched in the small window, and would cover a third of it
        bar.view().setVisibility(inSmallWindow ? View.GONE : View.VISIBLE);
        if (!inSmallWindow) {
            bar.view().post(bar::place);
        }
        showCover();
        keepDisplay();
        pollBrightness();
        if (inSmallWindow && HostedPrefs.smallWindowFirstTime(this)) {
            Toast.makeText(this, SmallWindow.firstTimeToast("iOS 27"), Toast.LENGTH_LONG).show();
        }
        Log.i(TAG, "screen: " + (inSmallWindow ? "in the small window" : "back from the small window"));
    }

    /** The guest ended (the stop from the notification, a crash): this screen has nothing left to show. */
    private void pollGuest() {
        long now = SystemClock.uptimeMillis();
        if (HostedService.running()) {
            goneSince = 0;
        } else if (goneSince == 0) {
            goneSince = now;
        } else if (now - goneSince > GONE_MS) {
            Log.i(TAG, "screen: the guest ended, closing");
            finish();
        }
    }

    /** The bar's Home: iOS's display off, it wakes (Home key); starting, nothing; else the swipe up from the bottom edge. */
    private void homeAction() {
        if (screenView == null) {
            return;
        }
        if (coverState == COVER_OFF) {
            wakeGuest();
        } else if (coverState == COVER_NONE) {
            screenView.swipeHome();
            Log.i(TAG, "screen: bar Home: swipe up sent");
        }
    }

    /** The bar's side button: one short press of iOS's own (it locks, or wakes a display that is off); starting, nothing. */
    private void sideAction() {
        if (screenView == null || coverState == COVER_STARTING) {
            return;
        }
        boolean off = coverState == COVER_OFF;
        pressKey(HostedInputLink.KEY_POWER);
        if (off) {
            cover.setText("waking iOS…");
        }
        Log.i(TAG, "screen: bar side button: sent with iOS's display " + (off ? "off" : "on"));
    }

    private void wakeGuest() {
        if (screenView == null) {
            return;
        }
        pressKey(HostedInputLink.KEY_HOMEPAGE);
        cover.setText("waking iOS…");
        Log.i(TAG, "screen: cover tapped: Home sent");
    }

    /** One short press of a guest key: down now, up KEY_HOLD_MS later. */
    private void pressKey(int code) {
        final HostedScreenView v = screenView;
        v.sendKey(code, true);
        ui.postDelayed(() -> v.sendKey(code, false), KEY_HOLD_MS);
    }

    // The bars hidden (transient by swipe) and the content reaching the panel's edges, cutout included.
    @SuppressWarnings("deprecation")
    private void applySystemBars() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(lp);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) {
                return;
            }
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && screenView != null) {
            applySystemBars();
            if (bar != null) {
                bar.showToggles();
            }
        }
    }

    // the phone's volume keys go to the guest while its screen is shown; every other key is left alone (the phone's own
    // side key stays Android's: iOS's side button is on the bar)
    private static int guestKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP ? HostedInputLink.KEY_VOLUMEUP
                : keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ? HostedInputLink.KEY_VOLUMEDOWN : 0;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int code = guestKey(keyCode);
        if (screenView != null && code != 0) {
            if (event.getRepeatCount() == 0) {
                screenView.sendKey(code, true);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int code = guestKey(keyCode);
        if (screenView != null && code != 0) {
            screenView.sendKey(code, false);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    // Android's back (the side-edge gesture) would finish the activity and leave the guest without a screen: it is
    // dropped (the edges' middle bands go to the guest, HostedScreenView). The way out is Home; the guest ends from
    // the notification's button or the panel's Stop.
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (screenView != null) {
            Log.i(TAG, "back ignored while the screen is shown");
            return;
        }
        super.onBackPressed();
    }

    /** Uptime (ms) of the last picture kept for the home card, of the last try, and of the cover's last change. */
    private long thumbAt, thumbTryAt, coverSince;

    /**
     * Keeps the home card's picture of iOS 27 (HostedThumb): every 20 s while iOS's own picture is live on the full screen,
     * and at once when this screen is left (@now). Not under a cover (a start, iOS's display off) and not in the small
     * window: the picture before stays. A display that just came on fades in from
     * black, and on its lock screen iOS turns it off again after about six seconds: so the first try waits a second after
     * the cover went, and a try whose picture was black (not kept) is repeated after 2.5 s instead of 20.
     */
    private void keepThumb(boolean now) {
        long up = SystemClock.uptimeMillis();
        if (screenView == null || session == null || coverState != COVER_NONE || small || !new File(session, "ready").exists()) {
            return;
        }
        if (!now && (up - coverSince < 1_000 || up - thumbAt < 20_000 || up - thumbTryAt < 2_500)) {
            return;
        }
        thumbTryAt = up;
        HostedThumb.keep(screenView, HostedThumb.file(HostedRun.root(this)), () -> thumbAt = SystemClock.uptimeMillis());
    }

    @Override
    protected void onPause() {
        keepThumb(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(poll);
        if (screenView != null) {
            screenView.release();
            screenView = null;
        }
        super.onDestroy();
    }

    private static String readSmall(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String s = r.readLine();
            return s == null ? "" : s;
        } catch (IOException e) {
            return "";
        }
    }
}

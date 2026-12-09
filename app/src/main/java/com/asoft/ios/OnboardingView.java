package com.asoft.ios;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The first-run screen, in three phases on the app's black. Intro: the app's iPhone pops in, the Home-button iPhone
 * and the watch slide out from behind it, then the title, a line and "Check this phone" fade in. Check: the family
 * leaves, the iPhone shrinks to the top inside a ring with one part per row, and the rows of the phone check appear
 * as results come in. Result: the ring goes, the device grows back, the pick's texts and button fade in.
 *
 * <p>The devices are the home screen's own {@link DeviceView}s and are only ever moved (translation, scale, alpha), so
 * they never reflow; the texts live in a scroll area below them, so a small phone scrolls the text and never the
 * devices. Every delay is scaled by the system's animation scale, so with animations off each phase just shows its end.
 * The probe's callbacks may arrive during a transition: they wait in a queue until the check page is up.
 */
final class OnboardingView extends LinearLayout {
    /** What the screen asks of its activity. */
    interface Host {
        /** "Check this phone" was tapped: start the check. */
        void check();

        /** "Skip, I'll pick myself". */
        void skip();

        /** The main button of the result (or "Close" when {@code pick.guest} is empty). */
        void main(OnboardingPick.Pick pick);
    }

    private static final int INTRO = 0, MOVING = 1, CHECK = 2, WAITING = 3, RESULT = 4;
    private static final long POP_MS = RootedBootMotion.POP_MS, POP_FADE_MS = RootedBootMotion.POP_FADE_MS;
    /** The family slides out this long after the pop began. */
    private static final long FAMILY_AT_MS = 1200, FAMILY_MS = 600;
    private static final long FADE_MS = 350, STAGGER_MS = 120;
    /** The result comes this long after the last row's result, so the ring's last part is seen to close. */
    private static final long RESULT_PAUSE_MS = 900;
    private static final float SIDE_SCALE = 0.76f, CHECK_SCALE = 0.42f, RESULT_SCALE = 0.76f;
    /** The overshoot of the boot screen's logo (RootedBootMotion's number). */
    private static final float BACK = 2.7f;

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> waiting = new ArrayList<>();
    private final FrameLayout stage;
    private final DeviceView centre, home, watch;
    private final OnboardingRing ring;
    private final LinearLayout intro, check, result;
    private final View[] rowBox = new View[OnboardingProbe.ROWS];
    private final TextView[] rowValue = new TextView[OnboardingProbe.ROWS];
    private final boolean[] rowShown = new boolean[OnboardingProbe.ROWS];
    private final View skip;
    private final ScrollView scroll;

    private int phase = INTRO;
    private boolean started;
    private long lastResultMs;
    // sizes in px, set once the view is measured
    private int stageH, deviceW, deviceH, ringD, sideX;

    OnboardingView(Context c, Host host) {
        super(c);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);

        // the devices and the texts are one block in the middle of the screen: a spacer above and one below share
        // what is left over (a page that grows, the check's rows, moves the block up rather than off the screen)
        setClipChildren(false);
        addView(new View(c), new LayoutParams(-1, 0, 1f));
        stage = new FrameLayout(c);
        stage.setClipChildren(false);
        addView(stage, new LayoutParams(-1, 0));

        home = device(c, DeviceView.HOME);
        watch = device(c, DeviceView.WATCH);
        centre = device(c, DeviceView.ISLAND);
        ring = new OnboardingRing(c, OnboardingProbe.ROWS);
        ring.setAlpha(0f);
        stage.addView(ring, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        for (View v : new View[] {home, watch, centre}) {
            v.setAlpha(0f);
        }

        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout column = new LinearLayout(c);
        column.setOrientation(VERTICAL);
        column.setPadding(dp(24), dp(10), dp(24), dp(12));
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        addView(scroll, new LayoutParams(-1, -2));
        addView(new View(c), new LayoutParams(-1, 0, 1f));

        intro = group(c, column, Gravity.CENTER_HORIZONTAL);
        check = group(c, column, Gravity.START);
        result = group(c, column, Gravity.CENTER_HORIZONTAL);
        buildIntro(c);
        buildCheck(c);
        for (View g : new View[] {intro, check, result}) {
            g.setVisibility(INVISIBLE);
        }
        check.setVisibility(GONE);
        result.setVisibility(GONE);

        LinearLayout bottom = new LinearLayout(c);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(0, 0, 0, dp(8));
        skip = Ui.link(c, "Skip, I'll pick myself", Ui.LINK, v -> host.skip());
        skip.setAlpha(0f);
        skip.setVisibility(INVISIBLE);
        bottom.addView(skip);
        addView(bottom, new LayoutParams(-1, -2));
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private DeviceView device(Context c, int kind) {
        DeviceView d = new DeviceView(c, kind, null);
        d.show(null, true, true);
        stage.addView(d, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        return d;
    }

    private LinearLayout group(Context c, LinearLayout into, int gravity) {
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(VERTICAL);
        g.setGravity(gravity);
        into.addView(g, new LayoutParams(-1, -2));
        return g;
    }

    private TextView centred(Context c, LinearLayout to, String s, float sp, int color, int topDp) {
        TextView t = Ui.text(c, to, s, sp, color);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setLineSpacing(0, 1.12f);
        ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(topDp);
        return t;
    }

    private void buildIntro(Context c) {
        TextView title = centred(c, intro, "ASoftware iOS", 22, Ui.TEXT, 0);
        title.setTypeface(Ui.MEDIUM);
        centred(c, intro, "iOS, right on this phone. First, a look at what this phone can run.", 15, Ui.DIM, 8);
        TextView go = Ui.capsule(c, "Check this phone", false, v -> startCheck());
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.topMargin = dp(20);
        intro.addView(go, lp);
        centred(c, intro, "About a minute. Nothing is downloaded yet.", 13, Ui.FAINT, 10);
    }

    private void buildCheck(Context c) {
        TextView heading = centred(c, check, "Looking at this phone", 17, Ui.TEXT, 0);
        heading.setTypeface(Ui.MEDIUM);
        heading.setGravity(Gravity.START);
        for (int i = 0; i < OnboardingProbe.ROWS; i++) {
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(VERTICAL);
            if (i == 0) {
                ((LinearLayout.LayoutParams) heading.getLayoutParams()).bottomMargin = dp(6);
            } else {
                Ui.line(c, box, 0, 0);
            }
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), 0, dp(11));
            Ui.text(c, row, OnboardingProbe.label(i), 15, Ui.TEXT);
            TextView value = new TextView(c);
            value.setTextSize(15);
            value.setGravity(Gravity.END);
            value.setPadding(dp(14), 0, 0, 0);
            value.setTextColor(Ui.FAINT);
            row.addView(value, new LayoutParams(0, -2, 1f));
            box.addView(row, new LayoutParams(-1, -2));
            box.setAlpha(0f);
            check.addView(box, new LayoutParams(-1, -2));
            rowBox[i] = box;
            rowValue[i] = value;
        }
    }

    // ---- sizes -------------------------------------------------------------------------------------------------

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (started || w <= 0 || h <= 0) {
            return;
        }
        started = true;
        // not here: a layout asked for inside a layout pass is dropped, and the stage would stay 0 px high
        post(() -> size(h));
    }

    private void size(int h) {
        // The stage is a share of the screen so the texts below keep room on a small phone.
        stageH = Math.round(Math.max(dp(180), Math.min(dp(300), h * 0.38f)));
        deviceH = stageH - dp(24);
        deviceW = Math.round(deviceH * 0.488f) + dp(4);
        ringD = Math.round(deviceH * CHECK_SCALE) + dp(30);
        sideX = Math.round(deviceW * (0.5f + SIDE_SCALE * 0.5f)) + dp(10);
        stage.getLayoutParams().height = stageH;
        for (View v : new View[] {home, watch, centre}) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.width = deviceW;
            lp.height = deviceH;
        }
        FrameLayout.LayoutParams rp = (FrameLayout.LayoutParams) ring.getLayoutParams();
        rp.width = ringD;
        rp.height = ringD;
        stage.requestLayout();
        requestLayout();
        post(this::playIntro);
    }

    /** The translationY that puts a device's middle at {@code middle} px from the stage's top. */
    private float top(float middle) {
        return middle - deviceH / 2f;
    }

    // ---- timing helpers ----------------------------------------------------------------------------------------

    /** A delay scaled by the system's animation scale (0 = at once). */
    private long scaled(long ms) {
        return Math.round(ms * ValueAnimator.getDurationScale());
    }

    private void at(long ms, Runnable r) {
        long d = scaled(ms);
        if (d <= 0) {
            r.run();
        } else {
            handler.postDelayed(r, d);
        }
    }

    private static void fade(View v, float to, long ms) {
        v.animate().alpha(to).setDuration(ms).start();
    }

    /** A line of text coming in: it fades in and rises 6 dp. */
    private void rise(View v, long delay) {
        v.setAlpha(0f);
        v.setTranslationY(dp(6));
        at(delay, () -> v.animate().alpha(1f).translationY(0f).setDuration(FADE_MS).setInterpolator(new DecelerateInterpolator()).start());
    }

    private void riseAll(LinearLayout g, long first) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v.getVisibility() == VISIBLE) {
                rise(v, first + i * STAGGER_MS);
            }
        }
    }

    private void moveDevice(View v, float x, float y, float scale, float alpha, long ms, Interpolator i) {
        v.animate().translationX(x).translationY(y).scaleX(scale).scaleY(scale).alpha(alpha).setDuration(ms).setInterpolator(i).start();
    }

    private void stageHeight(int to, long ms) {
        ValueAnimator a = ValueAnimator.ofInt(stage.getLayoutParams().height, to);
        a.setDuration(ms);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(u -> {
            stage.getLayoutParams().height = (int) u.getAnimatedValue();
            stage.requestLayout();
        });
        a.start();
    }

    // ---- phase 1 -----------------------------------------------------------------------------------------------

    private void playIntro() {
        float y = top(stageH / 2f);
        centre.setTranslationY(y);
        centre.setScaleX(0.55f);
        centre.setScaleY(0.55f);
        for (DeviceView d : new DeviceView[] {home, watch}) {
            d.setTranslationY(y);
            d.setScaleX(SIDE_SCALE * 0.9f);
            d.setScaleY(SIDE_SCALE * 0.9f);
        }
        // the pop: the boot screen's overshoot and quick fade
        centre.animate().scaleX(1f).scaleY(1f).setDuration(POP_MS).setInterpolator(new OvershootInterpolator(BACK)).start();
        ObjectAnimator.ofFloat(centre, ALPHA, 0f, 1f).setDuration(POP_FADE_MS).start();
        at(FAMILY_AT_MS, () -> {
            moveDevice(home, -sideX, y, SIDE_SCALE, 1f, FAMILY_MS, new DecelerateInterpolator());
            moveDevice(watch, sideX, y, SIDE_SCALE, 1f, FAMILY_MS, new DecelerateInterpolator());
        });
        long t = FAMILY_AT_MS + 300;
        at(t, () -> {
            intro.setVisibility(VISIBLE);
            riseAll(intro, 0);
            skip.setVisibility(VISIBLE);
            rise(skip, 4 * STAGGER_MS);
        });
    }

    // ---- phase 2 -----------------------------------------------------------------------------------------------

    private void startCheck() {
        if (phase != INTRO) {
            return;
        }
        phase = MOVING;
        host.check();
        handler.removeCallbacksAndMessages(null);   // a tap during the intro skips what is left of it
        DecelerateInterpolator ease = new DecelerateInterpolator();
        intro.animate().alpha(0f).setDuration(200).start();
        at(200, () -> {
            intro.setVisibility(GONE);
            check.setVisibility(VISIBLE);
            check.setAlpha(1f);
            rise(check.getChildAt(0), 0);
        });
        for (View side : new View[] {home, watch}) {
            side.animate().translationX(0f).alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(350).setInterpolator(new AccelerateInterpolator()).start();
        }
        int stage2 = ringD + dp(16);
        float middle = stage2 / 2f;
        moveDevice(centre, 0f, top(middle), CHECK_SCALE, 1f, 450, ease);
        skip.setVisibility(VISIBLE);
        fade(skip, 1f, 200);
        stageHeight(stage2, 450);
        ring.setTranslationY(middle - ringD / 2f);
        at(300, () -> fade(ring, 1f, 300));
        at(500, () -> {
            phase = CHECK;
            lastResultMs = SystemClock.uptimeMillis();
            List<Runnable> run = new ArrayList<>(waiting);
            waiting.clear();
            for (Runnable r : run) {
                r.run();
            }
        });
    }

    /** One row of the check; called on the main thread by the probe. */
    void row(int index, String label, String value, int state) {
        if (phase < CHECK) {
            waiting.add(() -> row(index, label, value, state));
            return;
        }
        if (index < 0 || index >= OnboardingProbe.ROWS) {
            return;
        }
        if (!rowShown[index]) {
            rowShown[index] = true;
            rowBox[index].setTranslationY(dp(6));
            rowBox[index].animate().alpha(1f).translationY(0f).setDuration(250).start();
        }
        TextView v = rowValue[index];
        if (state == OnboardingProbe.CHECKING) {
            v.setText(value == null || value.isEmpty() ? "checking" : value);
            v.setTextColor(Ui.FAINT);
            ring.creep(index);
            return;
        }
        v.setText(value);
        boolean caution = state == OnboardingProbe.CAUTION;
        if (caution) {
            v.setTextColor(Ui.ORANGE);
        } else if (state == OnboardingProbe.NEUTRAL) {
            v.setTextColor(Ui.DIM);
        } else {
            v.setTextColor(value != null && value.toLowerCase().contains("passed") ? Ui.GREEN : Ui.TEXT);
        }
        ring.fill(index, caution);
        lastResultMs = SystemClock.uptimeMillis();
    }

    // ---- phase 3 -----------------------------------------------------------------------------------------------

    /** The check is over; called on the main thread by the probe. */
    void done(OnboardingPick.Pick pick) {
        if (phase < CHECK) {
            waiting.add(() -> done(pick));
            return;
        }
        if (phase >= WAITING) {
            return;
        }
        phase = WAITING;
        long wait = lastResultMs + scaled(RESULT_PAUSE_MS) - SystemClock.uptimeMillis();
        handler.postDelayed(() -> showResult(pick), Math.max(0, wait));
    }

    private void showResult(OnboardingPick.Pick pick) {
        phase = RESULT;
        DecelerateInterpolator ease = new DecelerateInterpolator();
        fade(ring, 0f, 300);
        fade(skip, 0f, 200);
        int stage3 = Math.round(deviceH * RESULT_SCALE) + dp(24);
        float y = top(stage3 / 2f);
        stageHeight(stage3, 500);
        DeviceView target = pick.device == DeviceView.HOME ? home : pick.device == DeviceView.WATCH ? watch : centre;
        if (target == centre) {
            moveDevice(centre, 0f, y, RESULT_SCALE, 1f, 500, ease);
        } else {
            // cross-fade into the pick's own kind of device
            target.setTranslationX(0f);
            target.setTranslationY(y);
            target.setScaleX(RESULT_SCALE);
            target.setScaleY(RESULT_SCALE);
            fade(target, 1f, 500);
            moveDevice(centre, 0f, y, RESULT_SCALE, 0f, 500, ease);
        }
        check.animate().alpha(0f).setDuration(250).start();
        at(250, () -> {
            check.setVisibility(GONE);
            skip.setVisibility(GONE);
            buildResult(getContext(), pick);
            result.setVisibility(VISIBLE);
            scroll.scrollTo(0, 0);
            riseAll(result, 0);
        });
    }

    private void buildResult(Context c, OnboardingPick.Pick pick) {
        result.removeAllViews();
        TextView title = centred(c, result, pick.title, 22, Ui.TEXT, 0);
        title.setTypeface(Ui.MEDIUM);
        centred(c, result, pick.line, 15, Ui.DIM, 8);
        if (!pick.caution.isEmpty()) {
            centred(c, result, pick.caution, 14, Ui.ORANGE, 10);
        }
        if (!pick.also.isEmpty()) {
            centred(c, result, pick.also, 13, Ui.FAINT, 10);
        }
        boolean none = pick.guest.isEmpty();
        TextView main = Ui.capsule(c, none ? "Close" : pick.button, !none && pick.quiet, v -> host.main(pick));
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.topMargin = dp(20);
        result.addView(main, lp);
        if (!none && !pick.otherLink.isEmpty()) {
            TextView other = Ui.link(c, pick.otherLink, Ui.LINK, v -> showOthers(pick));
            LayoutParams ol = new LayoutParams(-2, -2);
            ol.topMargin = dp(6);
            result.addView(other, ol);
        }
    }

    private void showOthers(OnboardingPick.Pick pick) {
        StringBuilder text = new StringBuilder();
        for (String s : pick.others) {
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append(s);
        }
        new AlertDialog.Builder(getContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(text.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }
}

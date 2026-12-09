package com.asoft.ios;

import android.app.Activity;
import android.os.Bundle;

/**
 * The first-run screen's page: it hosts {@link OnboardingView} and owns the phone check ({@link OnboardingProbe}).
 * Skip, Back and the main button all end it as "seen" ({@link Onboarding#markDone}); the main button then starts the
 * setup of the guest the check picked. Leaving in the middle of a check (the system closing the page) only stops the
 * check and does not mark it seen, so the next start offers it again. The page is portrait and keeps itself through
 * rotation (see the manifest), so the check and the animation are never restarted by the system.
 *
 * <p>A debuggable build also takes {@code --es demo strong|weak} from adb: the screen then plays a scripted check
 * ({@link OnboardingDemo}) and its buttons only close the page, so the look can be seen without the logic.
 */
public class OnboardingActivity extends Activity implements OnboardingView.Host, OnboardingProbe.Listener {
    /** The adb extra of the demo, and its two values. */
    static final String EXTRA_DEMO = "demo";

    private OnboardingView view;
    private OnboardingProbe probe;
    private Runnable demoStop;
    private boolean demo;
    private boolean strong;
    private boolean leaving;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        DevNight.apply(this);
        String want = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                ? getIntent().getStringExtra(EXTRA_DEMO) : null;
        demo = "strong".equals(want) || "weak".equals(want);
        strong = "strong".equals(want);
        view = new OnboardingView(this, this);
        view.setFitsSystemWindows(true);
        setContentView(view);
    }

    @Override
    public void check() {
        if (demo) {
            demoStop = OnboardingDemo.play(strong, this);
        } else {
            probe = new OnboardingProbe(this, this);
            probe.start();
        }
    }

    @Override
    public void row(int index, String label, String value, int state) {
        view.row(index, label, value, state);
    }

    @Override
    public void done(OnboardingPick.Pick pick) {
        view.done(pick);
    }

    @Override
    public void skip() {
        leave(null);
    }

    @Override
    public void main(OnboardingPick.Pick pick) {
        leave(pick);
    }

    @Override
    public void onBackPressed() {
        skip();
    }

    /** Marks the screen seen and ends it; with a pick that names a guest, the setup of it starts. */
    private void leave(OnboardingPick.Pick pick) {
        if (leaving) {
            return;
        }
        leaving = true;
        if (!demo) {
            Onboarding.markDone(this);
            if (pick != null && !pick.guest.isEmpty()) {
                Onboarding.startSetup(this, pick.guest);
            }
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        if (probe != null) {
            probe.cancel();
        }
        if (demoStop != null) {
            demoStop.run();
        }
        super.onDestroy();
    }
}

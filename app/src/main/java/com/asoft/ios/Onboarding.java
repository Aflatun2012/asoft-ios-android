package com.asoft.ios;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import java.io.File;

/**
 * The first-run screen's gate: when the app opens on it instead of the home screen, and how its Set up button starts a
 * system. The screen itself is OnboardingActivity, the checks are OnboardingProbe and the answer is OnboardingPick.
 * <p>
 * It shows on a phone where it was never finished (the "done" key of the "onboarding" preferences: the screen marks it
 * when the user leaves it, by Set up or by skipping) and where none of our systems is there: iOS 16, iOS 26, watchOS
 * or iOS 27 (its files, {@link PhoneSetupHosted#installed}, whether or not the panel is shown in this build, and
 * the rooted mode runs the same set, so it is counted by it too). A setup that is running counts as "something is
 * there" (SetupService.busy), and so does a phone that is not ARM (HostArch: the home screen's dialog says so).
 * <p>
 * Debug builds can force it, to test the screen on a phone that already has systems (adb: run-as PACKAGE touch
 * files/onboarding-force, then open the app; rm it to go back). The file overrides "installed" and "done" only: a
 * running setup and a non-ARM phone still keep it away.
 */
final class Onboarding {
    private Onboarding() {}

    private static final String PREFS = "onboarding", DONE = "done", FORCE_FILE = "onboarding-force";

    /** Pure part of {@link #shouldShow}. @force: the debug file is there in a debuggable build. */
    static boolean wanted(boolean done, boolean anyInstalled, boolean setupBusy, boolean notArm, boolean force) {
        if (setupBusy || notArm) {
            return false;
        }
        return force || !done && !anyInstalled;
    }

    static boolean shouldShow(Context c) {
        boolean debug = (c.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        boolean force = debug && new File(c.getFilesDir(), FORCE_FILE).exists();
        boolean done = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE, false);
        return wanted(done, anyInstalled(c), SetupService.busy(), HostArch.notArm(android.os.Build.SUPPORTED_ABIS), force);
    }

    /** Any of the four systems is there, as the home screen counts them (HomeHint), iOS 27 by its files alone. */
    static boolean anyInstalled(Context c) {
        return Guest.available(c) || Guest.available26(c) || WatchProfile.available(c) || PhoneSetupHosted.installed(c);
    }

    /** The first-run screen is over: it does not open again on its own. */
    static void markDone(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DONE, true).apply();
    }

    /**
     * What the home screen's Set up does for @guest (TestedPhones.IOS27 / IOS26 / IOS16), copied from where it does it:
     * iOS 16 opens the setup page (MainActivity.primaryAction), iOS 26 the same page at the iOS 26 and watchOS part
     * (EXTRA_IOS26, the same place), iOS 27 the page at its section (EXTRA_HOSTED, HostedPanel.primaryAction).
     * Nothing else starts here: the page has its own checks, questions and Start button.
     */
    static void startSetup(Activity a, String guest) {
        Intent i = new Intent(a, SetupActivity.class);
        if (TestedPhones.IOS27.equals(guest)) {
            i.putExtra(SetupActivity.EXTRA_HOSTED, true);
        } else if (TestedPhones.IOS26.equals(guest)) {
            i.putExtra(SetupActivity.EXTRA_IOS26, true);
        } else if (!TestedPhones.IOS16.equals(guest)) {
            return;
        }
        a.startActivity(i);
    }

    /**
     * The system's animation scale (0 = animations off). ValueAnimator.getDurationScale came with Android 13; before it
     * the scale is 1 here (the animators themselves still follow the system's setting).
     */
    static float animationScale() {
        return android.os.Build.VERSION.SDK_INT >= 33 ? android.animation.ValueAnimator.getDurationScale() : 1f;
    }
}

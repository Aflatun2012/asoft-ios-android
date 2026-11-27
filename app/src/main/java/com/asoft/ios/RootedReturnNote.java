package com.asoft.ios;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * The notice of how a rooted session ended, and what makes it reach the user. While iOS runs Android's framework is down and
 * this app does not run, so nothing can be said then. Afterwards:
 * <ul>
 * <li>a return that ends in place tells the app itself, as its last act (rooted-session-spec R-7.42): RootedReturnReceiver
 * gets the lines of return.outcome and return.cause and posts the notice;</li>
 * <li>a return that restarts the phone can tell nothing. For that, a start arms RootedBootReceiver (off in the manifest, so
 * the app starts at boot only after a rooted start) and notes the phone's boot count: a boot with another count while a
 * session is unaccounted for is that restart.</li>
 * </ul>
 * A tap on the notice opens the rooted mode's page, which reads the same from root. The words are RootedReturn's.
 */
final class RootedReturnNote {
    private RootedReturnNote() {
    }

    private static final String CHANNEL = "rooted";
    private static final int NOTE_ID = 0x27f0;

    /** How many times the phone has started (Settings.Global.BOOT_COUNT); 0 when it cannot be read. */
    static int bootCount(Context c) {
        try {
            return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Right before a start: a session is unaccounted for from now on, and the phone's next start is looked at. */
    static void armed(Context c) {
        new RootedPrefs(c).sessionStarted(bootCount(c), System.currentTimeMillis() / 1000);
        boot(c, true);
    }

    /** How the session ended was said (a notice, or the page showed it), or nothing was started: nothing is owed. */
    static void said(Context c) {
        RootedPrefs p = new RootedPrefs(c);
        if (p.sessionPending()) {
            p.sessionSaid();
        }
        boot(c, false);
    }

    private static void boot(Context c, boolean on) {
        try {
            c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, RootedBootReceiver.class),
                    on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) {
            // the restart's notice is all this costs
        }
    }

    static void post(Context c, String title, String text) {
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (nm == null) {
                return;
            }
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "iOS 27 with root", NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = new Intent(c, RootedActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, NOTE_ID, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(NOTE_ID, n);
        } catch (RuntimeException e) {
            // a notice that cannot be shown: the page still says it
        }
    }
}

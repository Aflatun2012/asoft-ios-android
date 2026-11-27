package com.asoft.ios;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The phone started while a rooted session was unaccounted for (RootedReturnNote): with another boot count than at the
 * session's start, the session ended with a restart of the phone (the fail-safe, or a restart that was asked), which no
 * script could tell the app about. Off in the manifest; a rooted start switches it on and the notice switches it off, so the
 * app is started at boot only then.
 * <p>
 * A return in place starts Android's framework again without a new boot: the same broadcast comes with the same count, and
 * the return's own word follows (RootedReturnReceiver). It is only noted here, so that a later restart of the phone is not
 * taken for this session's end.
 */
public final class RootedBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null || !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) {
            return;
        }
        RootedPrefs p = new RootedPrefs(c);
        if (!p.sessionPending()) {
            RootedReturnNote.said(c);
            return;
        }
        if (RootedReturnNote.bootCount(c) == p.sessionBootCount()) {
            p.sessionCameBackInPlace();
            return;
        }
        if (!p.sessionBackInPlace()) {
            RootedReturnNote.post(c, RootedReturn.RESTART_TITLE, RootedReturn.RESTART_TEXT);
        }
        RootedReturnNote.said(c);
    }
}

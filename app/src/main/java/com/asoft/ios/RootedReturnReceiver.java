package com.asoft.ios;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The return's word to the app (rooted-session-spec R-7.42): Android is back in place, with the lines of return.outcome and
 * return.cause. Not exported: only root and the system can send it, so the lines are the return script's. They are still read
 * as text that may be anything (RootedReturn takes only the forms of R-7.40 and R-7.40a).
 */
public final class RootedReturnReceiver extends BroadcastReceiver {
    static final String ACTION = "com.asoft.ios.ROOTED_RETURN";

    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null || !ACTION.equals(i.getAction())) {
            return;
        }
        RootedReturn.Outcome o = RootedReturn.outcome(i.getStringExtra("outcome"));
        RootedReturn.Cause why = RootedReturn.cause(i.getStringExtra("cause"));
        RootedReturnNote.post(c, RootedReturn.title(o, why), RootedReturn.text(o, why));
        RootedReturnNote.said(c);
    }
}

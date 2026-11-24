package com.asoft.ios;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * What the rooted mode keeps on the phone, in its own preferences file: that the start-up question was asked
 * ([RootedAsk.Store]), that root was allowed once, the app version whose warnings the user has read, and the one line
 * home shows under the entry (home never asks root for anything, so it shows what the screen last read).
 */
final class RootedPrefs implements RootedAsk.Store {
    private final SharedPreferences p;

    RootedPrefs(Context c) {
        p = c.getApplicationContext().getSharedPreferences("rooted", Context.MODE_PRIVATE);
    }

    @Override
    public boolean getBoolean(String key) {
        return p.getBoolean(key, false);
    }

    @Override
    public void putBoolean(String key, boolean value) {
        p.edit().putBoolean(key, value).apply();
    }

    /** Root was allowed at least once (the entry stays on home even where the su file is hidden again). */
    boolean grantedBefore() {
        return getBoolean("granted");
    }

    void setGranted(boolean v) {
        putBoolean("granted", v);
    }

    /**
     * iOS 27's start mode as the first Start's question or the panel's switch left it: the word of a [StartChoice.Mode]
     * ("rooted", "rootless"), "" when it was never chosen.
     */
    String startMode() {
        return p.getString("start_mode", "");
    }

    void setStartMode(String word) {
        p.edit().putString("start_mode", word == null ? "" : word).apply();
    }

    /** The app version (versionCode) whose warnings were read to the end; 0 = never. */
    int warningsRead() {
        return p.getInt("warnings", 0);
    }

    void setWarningsRead(int versionCode) {
        p.edit().putInt("warnings", versionCode).apply();
    }

    /** The render size the next switch takes ("full" or "fast", see [RootedLauncher.RENDERS]); anything kept but those is full. */
    String render() {
        return RootedLauncher.render(p.getString("render", null));
    }

    void setRender(String v) {
        p.edit().putString("render", RootedLauncher.render(v)).apply();
    }

    /** The marker of the image set root last listed ({@link RootedRuntime#imageStamp}); "" = never kept. */
    String imageStamp() {
        return p.getString("image_stamp", "");
    }

    void setImageStamp(String v) {
        p.edit().putString("image_stamp", v == null ? "" : v).apply();
    }

    /** What the screen last read, for home: one of [HomeLine]'s states and its words. */
    int homeState() {
        return p.getInt("home_state", HomeLine.UNKNOWN);
    }

    String homeDetail() {
        return p.getString("home_detail", "");
    }

    void setHome(int state, String detail) {
        p.edit().putInt("home_state", state).putString("home_detail", detail).apply();
    }
}

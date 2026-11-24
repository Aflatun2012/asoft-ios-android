package com.asoft.ios;

import android.system.ErrnoException;
import android.system.Os;

import java.io.File;
import java.util.List;

/**
 * The Data store ({@code files/hosted27/run/data}) after a rooted session (R-14.8): the engine wrote as root, and when
 * the give-back could not run (a failsafe restart) some files are left with root's owner, which the app can no longer
 * open. {@link #foreign} looks for that before the rootless start; the words of the dialog are here too.
 * {@link #anyForeign} is pure (RootedStoreTest).
 */
final class RootedStore {
    private RootedStore() {}

    /** At most this many direct entries of the store are looked at. */
    static final int ENTRIES_MAX = 64;

    static final String TITLE = "iOS 27's data is with root";
    static final String TEXT = "iOS 27's data was last used by the rooted mode, and its files still belong to root. "
            + "Root is needed once to give them back to the app. Open the rooted screen to do that, then start again.";
    static final String OPEN = "Open the rooted screen";
    static final String CANCEL = "Cancel";

    /** True when one of @uids (the owners of the store and of its entries) is not @myUid. */
    static boolean anyForeign(int myUid, List<Integer> uids) {
        if (uids != null) {
            for (Integer u : uids) {
                if (u != null && u != myUid) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the store folder or one of its first {@link #ENTRIES_MAX} direct entries has another owner than this app.
     * A store that is not there, or an entry that cannot be looked at, is not foreign (the start makes or reports it).
     */
    static boolean foreign(File store) {
        if (!store.isDirectory()) {
            return false;
        }
        int me = android.os.Process.myUid();
        java.util.ArrayList<Integer> uids = new java.util.ArrayList<>();
        try {
            uids.add(Os.stat(store.getPath()).st_uid);
        } catch (ErrnoException e) {
            return false;
        }
        String[] names = store.list();
        if (names != null) {
            for (int i = 0; i < names.length && i < ENTRIES_MAX; i++) {
                try {
                    uids.add(Os.lstat(new File(store, names[i]).getPath()).st_uid);
                } catch (ErrnoException e) {
                    // not readable: left to the start
                }
            }
        }
        return anyForeign(me, uids);
    }
}

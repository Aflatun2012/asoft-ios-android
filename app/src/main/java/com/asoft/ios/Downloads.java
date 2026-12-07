package com.asoft.ios;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A text file put into the phone's Downloads through MediaStore (Android 10 and later: no permission, and the file is the
 * user's, in the Files app and in every file picker). Used by the port request when its facts are more than a GitHub link
 * can carry: the user adds the file on GitHub themselves; the app sends nothing.
 */
final class Downloads {
    private Downloads() {
    }

    /**
     * Saves @text as @name (type @mime) in Downloads and returns the name it has there: Android adds " (1)" and the like when
     * the name is taken. A file this app saved before under that name with the same text is used as it is, so a second try
     * of the same request leaves no second copy. Not on the main thread.
     */
    static String save(Context c, String name, String mime, String text) throws IOException {
        ContentResolver r = c.getContentResolver();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        String had = same(r, name, bytes);
        if (had != null) {
            return had;
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) {
            throw new IOException("Downloads did not take the file");
        }
        try (OutputStream out = r.openOutputStream(uri)) {
            if (out == null) {
                throw new IOException("the file could not be opened");
            }
            out.write(bytes);
        } catch (IOException | RuntimeException e) {
            r.delete(uri, null, null);
            throw e;
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        r.update(uri, done, null, null);
        try (Cursor cur = r.query(uri, new String[] {MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                String got = cur.getString(0);
                if (got != null && !got.isEmpty()) {
                    return got;
                }
            }
        }
        return name;
    }

    /**
     * The name of a file in Downloads that is @name (or @name with Android's " (1)" and the like) and holds exactly @bytes;
     * null when there is none. Without a permission an app sees there only the files it saved itself, which are the ones
     * meant; after a reinstall it sees none of them, and one more copy is made. Any trouble with the look is "none".
     */
    private static String same(ContentResolver r, String name, byte[] bytes) {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String end = dot > 0 ? name.substring(dot) : "";
        try (Cursor cur = r.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[] {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME},
                MediaStore.MediaColumns.SIZE + "=?", new String[] {String.valueOf(bytes.length)}, null)) {
            while (cur != null && cur.moveToNext()) {
                String got = cur.getString(1);
                if (got == null || !got.startsWith(stem) || !got.endsWith(end) || !copyOf(got, stem, end)) {
                    continue;
                }
                Uri uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0));
                try (InputStream in = r.openInputStream(uri)) {
                    if (in != null && Arrays.equals(bytes, read(in, bytes.length + 1))) {
                        return got;
                    }
                } catch (IOException | RuntimeException e) {
                    // not this one
                }
            }
        } catch (RuntimeException e) {
            // no look: the file is saved as new
        }
        return null;
    }

    /** @got is @stem + @end, or that with " (N)" between the two. */
    static boolean copyOf(String got, String stem, String end) {
        if (got.length() < stem.length() + end.length()) {
            return false;
        }
        return got.substring(stem.length(), got.length() - end.length()).matches("( \\([0-9]{1,4}\\))?");
    }

    private static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while (out.size() < limit && (n = in.read(b, 0, Math.min(b.length, limit - out.size()))) != -1) {
            out.write(b, 0, n);
        }
        return out.toByteArray();
    }
}

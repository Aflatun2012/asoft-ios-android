package com.asoft.ios;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Surface;

import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The screen the rooted mode shows between the stop of Android's framework and the first picture of iOS: the
 * ASoftware logo on black, a line for how far iOS's boot has got, and the way back. A root process of its own, run by the
 * session script through app_process with this APK as its class path (`CLASSPATH=<apk> app_process /system/bin
 * com.asoft.ios.RootedBootScreen <apk> <stage> <seconds>`), not by the app: the app is gone with the framework.
 * It needs only surfaceflinger, so it draws on a SurfaceControl layer it makes itself, below the display helper's layer, which
 * covers it when iOS draws and which this process then leaves.
 *
 * Optional like everything of it: any failure here ends this process and nothing else; the switch and the way back
 * do not wait for it, read nothing of it and run the same without it. Reads only the stage's logs (session/xnuhost.log,
 * control/state, control/display.log); writes nothing but its own log lines and, in control/, its pid (the script).
 * Every android.* class that is not public API is reached by reflection, so a renamed method is a log line, not a
 * crash of anything else. The technique (a BLAST layer built by reflection, drawn with lockCanvas, z-order under the
 * display helper's) is that of OneOS's boot status renderer and OneiOS's display helper; how close this file is to
 * the first is measured in ROOTED-MODE-CREDITS.md. Not run on a phone yet when this was written.
 *
 * With a fourth argument, `alone`, it is the development helper's boot screen by itself (RootedDev): it reads nothing of a
 * session, walks through the stages by the clock (RootedBootStage.sample) and ends at the bound.
 */
public final class RootedBootScreen {
    private RootedBootScreen() {}

    /** Below the display helper's layer (Integer.MAX_VALUE - 1), above everything else. */
    private static final int Z = 2_000_000_000;
    static final String LOGO = "assets/rooted/bootlogo.webp";
    static final String HINT = "Hold Volume Up + Volume Down for 3 seconds to go back to Android.";

    private static Class<?> sc, tx;

    private static void log(String s) {
        System.err.println("rooted-bootscreen: " + s);
    }

    public static void main(String[] args) {
        int code = 0;
        try {
            run(args);
        } catch (Throwable t) {
            // nothing of this is allowed to matter to the switch
            log("ended: " + t);
            t.printStackTrace(System.err);
        }
        System.err.flush();
        System.exit(code);
    }

    private static void run(String[] args) throws Exception {
        if (args.length < 2 || android.os.Process.myUid() != 0) {
            log("needs root, the apk and the stage folder");
            return;
        }
        final File apk = new File(args[0]), stage = new File(args[1]);
        long bound = 1800;
        final boolean alone = args.length > 3 && args[3].equals("alone");
        if (args.length > 2) {
            try {
                bound = Math.max(10, Math.min(7200, Long.parseLong(args[2])));
            } catch (NumberFormatException plain) {
                // the default
            }
        }
        final long started = SystemClock.elapsedRealtime(), deadline = started + bound * 1000;
        if (alone) {
            log("alone: the stages by the clock for " + bound + " s");
        }
        Bitmap logo = logo(apk);
        sc = Class.forName("android.view.SurfaceControl");
        tx = Class.forName("android.view.SurfaceControl$Transaction");
        Object builder = Class.forName("android.view.SurfaceControl$Builder").getConstructor().newInstance();
        call(builder, "setName", new Class<?>[] {String.class}, "ASoftware iOS boot screen");
        call(builder, "setBLASTLayer", new Class<?>[] {});
        Object layer = call(builder, "build", new Class<?>[] {});
        Object transaction = tx.getConstructor().newInstance();
        call(transaction, "setLayer", new Class<?>[] {sc, int.class}, layer, Z);
        try {
            call(transaction, "setLayerStack", new Class<?>[] {sc, int.class}, layer, 0);
        } catch (Exception noStack) {
            log("no setLayerStack: the layer stays on the default stack");
        }
        call(transaction, "show", new Class<?>[] {sc}, layer);
        call(transaction, "apply", new Class<?>[] {});
        int[] size = dimensions();
        log("layer up, " + size[0] + "x" + size[1]);
        Class<?> blast = Class.forName("android.graphics.BLASTBufferQueue");
        Object queue;
        try {
            queue = blast.getConstructor(String.class, sc, int.class, int.class, int.class)
                    .newInstance("ASoftware iOS boot screen buffers", layer, size[0], size[1], 1);
        } catch (NoSuchMethodException changed) {
            queue = blast.getConstructor(String.class, boolean.class).newInstance("ASoftware iOS boot screen buffers", false);
            call(queue, "update", new Class<?>[] {sc, int.class, int.class, int.class}, layer, size[0], size[1], 1);
        }
        Surface surface = (Surface) call(queue, "createSurface", new Class<?>[] {});
        try {
            Typeface.class.getMethod("loadPreinstalledSystemFontMap").invoke(null);
        } catch (Exception noFonts) {
            log("no font map: the default font");
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        File xnuhost = new File(stage, "session/xnuhost.log"), state = new File(stage, "control/state"),
                display = new File(stage, "control/display.log"), stop = new File(stage, "control/bootscreen.stop");
        long offset = 0;
        int step = 0;
        String ended = "", shown = "";
        long handedOver = 0, returning = 0;
        boolean native_ = false, first = true;
        try {
            while (SystemClock.elapsedRealtime() < deadline && (alone || !stop.exists())) {
                // xnuhost's log since the last look
                long size0 = alone ? 0 : xnuhost.length();
                if (size0 < offset) {
                    offset = 0;
                }
                if (size0 > offset) {
                    List<String> lines = new ArrayList<>();
                    offset = readNew(xnuhost, offset, lines);
                    RootedBootStage.Reading s = RootedBootStage.follow(lines, step);
                    step = s.stage;
                    if (s.bootBegan) {
                        ended = "";
                    }
                    String e = s.howEnded();
                    if (!e.isEmpty()) {
                        ended = e;
                    }
                }
                String st = alone ? "" : text(state);
                boolean back = st.equals("returning") || st.equals("returned") || st.equals("failed");
                if (alone) {
                    RootedBootStage.Sample al = RootedBootStage.sample(SystemClock.elapsedRealtime() - started, bound * 1000);
                    step = al.stage;
                    ended = al.notice;
                    back = al.goingBack;
                }
                String display0 = alone ? "" : tail(display);
                // The display helper sets the display's projection to the panel's own mode when it connects: the layer
                // space is that mode's pixels from then on.
                if (!native_ && display0.contains("oneios-display: display projection set to the active mode")) {
                    native_ = true;
                }
                int[] now = null;
                if (native_) {
                    try {
                        now = mode();
                    } catch (Exception unreadable) {
                        now = null;
                    }
                }
                if (now == null) {
                    now = dimensions();
                }
                if (now[0] != size[0] || now[1] != size[1]) {
                    size = now;
                    call(queue, "update", new Class<?>[] {sc, int.class, int.class, int.class}, layer, size[0], size[1], 1);
                    shown = "";
                }
                // iOS has the screen: the display helper's layer is above this one
                boolean up = !alone && RootedBootStage.helperHasPicture(display0, new File(stage, "session/ready").exists());
                if (up && handedOver == 0) {
                    handedOver = SystemClock.elapsedRealtime();
                    log("iOS draws: leaving");
                }
                if (handedOver != 0 && SystemClock.elapsedRealtime() - handedOver > 1500) {
                    break;
                }
                if (back && returning == 0) {
                    returning = SystemClock.elapsedRealtime();
                }
                if (returning != 0 && SystemClock.elapsedRealtime() - returning > 20_000) {
                    break;
                }
                long seconds = (SystemClock.elapsedRealtime() - started) / 1000;
                String title = back ? "Returning to Android" : "iOS 27";
                String line = back ? (ended.isEmpty() ? "" : ended) : !ended.isEmpty() ? ended : RootedBootStage.caption(step);
                String key = size[0] + "x" + size[1] + "|" + title + "|" + line + "|" + step + "|" + (seconds / 5);
                if (!key.equals(shown)) {
                    shown = key;
                    Canvas canvas = surface.lockCanvas(null);
                    try {
                        draw(canvas, paint, logo, size[0], size[1], title, line, back ? 0 : step, seconds, back || !ended.isEmpty());
                    } finally {
                        surface.unlockCanvasAndPost(canvas);
                    }
                    if (first) {
                        first = false;
                        log("first frame after " + (SystemClock.elapsedRealtime() - started) + " ms");
                    }
                }
                Thread.sleep(250);
            }
        } finally {
            try {
                call(transaction, "remove", new Class<?>[] {sc}, layer);
                call(transaction, "apply", new Class<?>[] {});
            } catch (Exception ignored) {
                // the layer goes with this process
            }
            surface.release();
            try {
                call(queue, "destroy", new Class<?>[] {});
            } catch (Exception ignored) {
                // same
            }
            log("layer removed");
        }
    }

    // -- drawing: a black screen, the logo, a line, the way back

    private static void draw(Canvas c, Paint p, Bitmap logo, int w, int h, String title, String line, int step, long seconds,
            boolean notice) {
        c.drawColor(Color.BLACK);
        float unit = Math.min(w / 412f, h / 880f);
        // the logo: the picture is 600x600 with room round the writing
        float edge = Math.min(w * 0.80f, 360 * unit);
        float cy = h * 0.36f;
        if (logo != null) {
            c.drawBitmap(logo, null, new RectF((w - edge) / 2, cy - edge / 2, (w + edge) / 2, cy + edge / 2), p);
        }
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(30 * unit);
        float y = cy + edge / 2 + 34 * unit;
        c.drawText(title, w / 2f, y, p);
        // the stage, as a thin line and its words
        if (step > 0) {
            float bw = Math.min(w * 0.5f, 220 * unit), bh = Math.max(2, 3 * unit), by = y + 30 * unit;
            p.setColor(0xff26262a);
            c.drawRoundRect(new RectF((w - bw) / 2, by, (w + bw) / 2, by + bh), bh, bh, p);
            p.setColor(0xffe4e4ea);
            c.drawRoundRect(new RectF((w - bw) / 2, by, (w - bw) / 2 + bw * step / RootedBootStage.TOP, by + bh), bh, bh, p);
            y = by + bh;
        }
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        p.setTextSize(19 * unit);
        p.setColor(notice ? 0xffffb25a : 0xffb4b4bc);
        float ly = y + 36 * unit;
        for (String l : wrap(p, line, w - 56 * unit, 4)) {
            c.drawText(l, w / 2f, ly, p);
            ly += 27 * unit;
        }
        if (step > 0 && seconds > 0) {
            p.setTextSize(14 * unit);
            p.setColor(0xff636366);
            c.drawText(seconds + " s", w / 2f, ly + 6 * unit, p);
        }
        // the way back: always at the bottom
        p.setTextSize(16 * unit);
        p.setColor(0xff8e8e93);
        List<String> hint = wrap(p, HINT, w - 64 * unit, 3);
        float hy = h - 64 * unit - (hint.size() - 1) * 24 * unit;
        for (String l : hint) {
            c.drawText(l, w / 2f, hy, p);
            hy += 24 * unit;
        }
    }

    /** Whole words to lines of at most @width; what does not fit in @max lines ends in an ellipsis. */
    static List<String> wrap(Paint p, String s, float width, int max) {
        List<String> out = new ArrayList<>();
        String line = "";
        for (String word : s.split(" ")) {
            if (word.isEmpty()) {
                continue;
            }
            String next = line.isEmpty() ? word : line + " " + word;
            if (!line.isEmpty() && p.measureText(next) > width) {
                out.add(line);
                line = word;
            } else {
                line = next;
            }
        }
        if (!line.isEmpty()) {
            out.add(line);
        }
        if (out.size() > max) {
            String last = out.get(max - 1) + "…";
            while (out.size() >= max) {
                out.remove(out.size() - 1);
            }
            out.add(last);
        }
        return out;
    }

    // -- the logo, the stage's files

    private static Bitmap logo(File apk) {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry(LOGO);
            if (e == null) {
                log("no " + LOGO + " in the apk: no logo");
                return null;
            }
            try (InputStream in = z.getInputStream(e)) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Exception e) {
            log("the logo could not be read: " + e);
            return null;
        }
    }

    private static String text(File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** The end of a log (128 KiB at most), as text. */
    private static String tail(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length(), from = Math.max(0, len - 131072);
            byte[] b = new byte[(int) (len - from)];
            r.seek(from);
            r.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** The lines of @f from byte @from on (1 MiB at most); returns where to go on from. */
    private static long readNew(File f, long from, List<String> lines) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            if (len <= from) {
                return from;
            }
            // a marker cut in two by the last read is read whole: start a little before
            long start = Math.max(0, from - 510);
            int n = (int) Math.min(len - start, 1 << 20);
            byte[] b = new byte[n];
            r.seek(start);
            r.readFully(b);
            String t = new String(b, StandardCharsets.UTF_8);
            for (String l : t.split("\n")) {
                lines.add(l.replace("\u0000", ""));
            }
            return start + n;
        } catch (Exception e) {
            return from;
        }
    }

    // -- android.*, by reflection

    private static Object call(Object o, String name, Class<?>[] types, Object... args) throws Exception {
        return o.getClass().getMethod(name, types).invoke(o, args);
    }

    /** The display's logical size. */
    private static int[] dimensions() throws Exception {
        try {
            Class<?> dm = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object instance = dm.getMethod("getInstance").invoke(null);
            Object info = dm.getMethod("getDisplayInfo", int.class).invoke(instance, 0);
            return new int[] {info.getClass().getField("logicalWidth").getInt(info), info.getClass().getField("logicalHeight").getInt(info)};
        } catch (Exception unavailable) {
            int[] m = mode();
            if (m == null) {
                throw unavailable;
            }
            return m;
        }
    }

    /** The first physical display's active mode, or null when it names none. */
    private static int[] mode() throws Exception {
        long[] ids = (long[]) sc.getMethod("getPhysicalDisplayIds").invoke(null);
        Object info = sc.getMethod("getDynamicDisplayInfo", long.class).invoke(null, ids[0]);
        int active = info.getClass().getField("activeDisplayModeId").getInt(info);
        Object[] modes = (Object[]) info.getClass().getField("supportedDisplayModes").get(info);
        for (Object m : modes) {
            if (m.getClass().getField("id").getInt(m) == active) {
                return new int[] {m.getClass().getField("width").getInt(m), m.getClass().getField("height").getInt(m)};
            }
        }
        return null;
    }
}

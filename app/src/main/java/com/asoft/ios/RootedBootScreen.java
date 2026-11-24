package com.asoft.ios;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;
import android.view.SurfaceControl;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The boot screen of the rooted mode: a process of its own that fills the gap between "Android's windows are gone" and
 * "iOS draws", and (started by the return with the word {@code back}) the gap between "the way back began" and "the
 * return restarts the display". It needs only the display compositor, not Android's framework. It is optional:
 * whatever fails here ends this process and nothing else. All decisions live in {@link RootedBootFrame}; this class
 * only talks to the platform.
 */
public final class RootedBootScreen {
    private static final String TAG = "rooted-bootscreen: ";
    private static final String LAYER_NAME = "ASoftware iOS boot screen";
    private static final String QUEUE_NAME = "ASoftware iOS boot screen buffers";
    // The display helper that shows iOS sits at MAX_VALUE - 1; this layer is over it and over Android. So iOS's
    // console frame (black) stays hidden until iOS's compositor draws, and on the way back the panel shows this
    // screen until the return restarts the display.
    private static final int LAYER_Z = Integer.MAX_VALUE;
    private static final long ROUND_MS = 250;
    private static final int MAX_SIZE_LINES = 10;
    private static final int MAX_FAILED_DRAWS = 20;

    /** Messages already logged, so a failure that repeats every round is written once. */
    private static final Set<String> LOGGED = new HashSet<>();

    private RootedBootScreen() {}

    public static void main(String[] args) {
        try {
            show(args);
        } catch (Throwable t) {
            try {
                log("ended: " + describe(t));
                t.printStackTrace();
            } catch (Throwable loggingFailed) {
                // Nothing more can be said; the exit below still happens.
            }
        } finally {
            // The Android runtime's own threads would keep the process alive, and its exit code must never look like
            // a failure of the session. Nothing above may skip this, not even a failure while logging.
            try {
                System.err.flush();
            } catch (Throwable flushFailed) {
                // Ignored for the same reason.
            }
            System.exit(0);
        }
    }

    private static void log(String text) {
        System.err.println(TAG + text);
    }

    private static void logOnce(String text) {
        if (LOGGED.add(text)) {
            log(text);
        }
    }

    /** The throwable as a log text; a failure that reflection wrapped is named by its cause. */
    private static String describe(Throwable t) {
        Throwable cause = t instanceof InvocationTargetException && t.getCause() != null ? t.getCause() : t;
        return cause.toString();
    }

    /** The two things the buffers consist of; they are freed at the end whatever state they reached. */
    private static final class Buffers {
        Object queue;
        Surface surface;
    }

    // ------------------------------------------------------------------ the run

    private static void show(String[] words) throws Exception {
        long startMs = SystemClock.elapsedRealtime();
        RootedBootFrame.Order order = RootedBootFrame.order(words);
        if (order == null || Process.myUid() != 0) {
            log("needs root, the apk and the stage folder");
            return;
        }
        if (order.alone) {
            log("alone: the stages by the clock for " + order.boundSeconds + " s");
        }
        if (order.back) {
            log("back: the return's screen, following return.log");
        }
        Bitmap logo = loadLogo(order.apk);
        try {
            SurfaceControl layer = buildLayer();
            Buffers buffers = new Buffers();
            try {
                showLayer(layer);
                drawOnLayer(order, startMs, layer, logo, buffers);
            } finally {
                // The layer goes first, so the black picture leaves the panel even if freeing the buffers hangs.
                dropLayer(layer);
                releaseSurface(buffers.surface);
                destroyQueue(buffers.queue);
            }
        } finally {
            if (logo != null) {
                logo.recycle();
            }
        }
    }

    /** Size, buffers, fonts and the loop. What it makes is left in {@code buffers} for the caller to free. */
    private static void drawOnLayer(RootedBootFrame.Order order, long startMs, SurfaceControl layer, Bitmap logo,
            Buffers buffers) throws Exception {
        int[] size = logicalSize();
        if (size == null) {
            size = physicalSize();
        }
        if (size == null) {
            log("no panel size is known, nothing can be drawn");
            return;
        }
        log("layer up, " + size[0] + "x" + size[1]);
        newQueue(buffers, layer, size[0], size[1]);
        buffers.surface = (Surface) invoke(buffers.queue, "createSurface", new Class<?>[0]);
        if (buffers.surface == null) {
            throw new IllegalStateException("the buffer queue gave no surface");
        }
        loadFonts();
        loop(order, startMs, layer, buffers, logo, size);
    }

    private static void loop(RootedBootFrame.Order order, long startMs, SurfaceControl layer, Buffers buffers,
            Bitmap logo, int[] first) throws Exception {
        RootedBootFrame.Watch watch = order.alone
                ? new RootedBootFrame.Watch(startMs, order.boundSeconds * 1000)
                : order.back ? RootedBootFrame.Watch.forReturn(startMs) : new RootedBootFrame.Watch(startMs);
        // The return's screen reads only what the return writes from now on; the boot screen the engine's whole log.
        File followedLog = order.back ? new File(order.stage, "return.log")
                : new File(order.stage, "session/xnuhost.log");
        File stateFile = new File(order.stage, "control/state");
        File displayLog = new File(order.stage, "control/display.log");
        File readyFile = new File(order.stage, "session/ready");
        File stopFile = new File(order.stage, order.back ? "control/backscreen.stop" : "control/bootscreen.stop");
        long deadline = startMs + order.boundSeconds * 1000;
        long position = order.back ? followedLog.length() : 0;
        int width = first[0];
        int height = first[1];
        String drawnKey = null;
        int drawnWidth = 0;
        int drawnHeight = 0;
        boolean posted = false;
        int sizeLines = 0;
        int failedDraws = 0;
        while (true) {
            long now = SystemClock.elapsedRealtime();
            if (now > deadline) {
                log("time bound reached");
                return;
            }
            if (!order.alone) {
                if (stopFile.exists()) {
                    log("stop mark found");
                    return;
                }
                List<String> lines = new ArrayList<>();
                position = RootedBootFrame.take(followedLog, position, lines);
                watch.lines(lines);
                watch.look(now, RootedBootFrame.word(stateFile), RootedBootFrame.end(displayLog),
                        readyFile.exists());
                String reason = watch.leave(now);
                if (reason != null) {
                    log("leaving: " + reason);
                    return;
                }
            }
            int[] size = watch.panelIsNative() ? physicalSize() : null;
            if (size == null) {
                size = logicalSize();
            }
            if (size != null && (size[0] != width || size[1] != height)) {
                try {
                    updateQueue(buffers.queue, layer, size[0], size[1]);
                    width = size[0];
                    height = size[1];
                    if (sizeLines < MAX_SIZE_LINES) {
                        sizeLines++;
                        log("panel size is now " + width + "x" + height);
                    }
                } catch (Exception e) {
                    // The old size stays in use, so picture and buffer agree; the next round tries again.
                    logOnce("buffer resize failed: " + describe(e));
                }
            }
            RootedBootFrame.Picture picture = watch.picture(now);
            String key = picture.key();
            if (!key.equals(drawnKey) || width != drawnWidth || height != drawnHeight) {
                try {
                    draw(buffers.surface, width, height, logo, picture);
                    failedDraws = 0;
                    drawnKey = key;
                    drawnWidth = width;
                    drawnHeight = height;
                    if (!posted) {
                        posted = true;
                        log("first frame after " + (SystemClock.elapsedRealtime() - startMs) + " ms");
                    }
                } catch (Exception e) {
                    // One failed draw (for example while the panel changes mode) is not worth ending the screen.
                    logOnce("draw failed: " + describe(e));
                    failedDraws++;
                    if (failedDraws >= MAX_FAILED_DRAWS) {
                        log(MAX_FAILED_DRAWS + " draws failed in a row, ending");
                        return;
                    }
                }
            }
            Thread.sleep(ROUND_MS);
        }
    }

    // ---------------------------------------------------------------- the layer

    private static SurfaceControl buildLayer() throws Exception {
        SurfaceControl.Builder builder = new SurfaceControl.Builder();
        builder.setName(LAYER_NAME);
        // Without this the layer cannot take buffers from a buffer queue, so a failure here ends the run.
        invoke(builder, "setBLASTLayer", new Class<?>[0]);
        return builder.build();
    }

    private static void showLayer(SurfaceControl layer) throws Exception {
        SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        try {
            t.setLayer(layer, LAYER_Z);
            try {
                // A layer with no parent is only seen once it is put on a display; stack 0 is the built-in panel.
                invoke(t, "setLayerStack", new Class<?>[] {SurfaceControl.class, int.class}, layer, 0);
            } catch (Exception e) {
                log("the layer could not be put on the display: " + describe(e));
            }
            t.setVisibility(layer, true);
            t.apply();
        } finally {
            t.close();
        }
    }

    private static void dropLayer(SurfaceControl layer) {
        try {
            SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            try {
                t.reparent(layer, (SurfaceControl) null);
                t.apply();
            } finally {
                t.close();
            }
        } catch (Throwable t) {
            log("layer reparent failed: " + describe(t));
        }
        try {
            layer.release();
        } catch (Throwable t) {
            log("layer release failed: " + describe(t));
        }
        log("layer removed");
    }

    // ----------------------------------------------------------------- the queue

    /** Makes the queue and keeps it in {@code buffers} at once, so it is freed even if giving it its size fails. */
    private static void newQueue(Buffers buffers, SurfaceControl layer, int width, int height) throws Exception {
        Class<?> type = Class.forName("android.graphics.BLASTBufferQueue");
        try {
            buffers.queue = type.getConstructor(String.class, SurfaceControl.class, int.class, int.class, int.class)
                    .newInstance(QUEUE_NAME, layer, width, height, PixelFormat.RGBA_8888);
            return;
        } catch (NoSuchMethodException e) {
            log("buffer queue: the five-argument constructor is missing, using the short one");
        }
        buffers.queue = type.getConstructor(String.class, boolean.class).newInstance(QUEUE_NAME, false);
        updateQueue(buffers.queue, layer, width, height);
    }

    /** Gives the queue its layer and size; the same call carries a new size later. */
    private static void updateQueue(Object queue, SurfaceControl layer, int width, int height) throws Exception {
        invoke(queue, "update", new Class<?>[] {SurfaceControl.class, int.class, int.class, int.class}, layer, width,
                height, PixelFormat.RGBA_8888);
    }

    private static void releaseSurface(Surface surface) {
        if (surface == null) {
            return;
        }
        try {
            surface.release();
        } catch (Throwable t) {
            log("surface release failed: " + describe(t));
        }
    }

    private static void destroyQueue(Object queue) {
        if (queue == null) {
            return;
        }
        try {
            invoke(queue, "destroy", new Class<?>[0]);
        } catch (Throwable t) {
            log("queue destroy failed: " + describe(t));
        }
    }

    // ------------------------------------------------------------- the panel size

    /** A size with a side below 1 pixel is no answer (a display service that is not ready reports 0x0). */
    private static int[] usable(int width, int height) {
        return width < 1 || height < 1 ? null : new int[] {width, height};
    }

    /** The size Android's windows use (follows rotation and resolution), or null. */
    private static int[] logicalSize() {
        try {
            Class<?> manager = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object global = invokeStatic(manager, "getInstance", new Class<?>[0]);
            if (global == null) {
                return null;
            }
            Object info = invoke(global, "getDisplayInfo", new Class<?>[] {int.class}, 0);
            if (info == null) {
                return null;
            }
            return usable(intField(info, "logicalWidth"), intField(info, "logicalHeight"));
        } catch (Exception e) {
            logOnce("logical panel size unavailable: " + describe(e));
            return null;
        }
    }

    /** The active mode of the first physical display (the panel's own pixels), or null. */
    private static int[] physicalSize() {
        try {
            long[] ids = (long[]) invokeStatic(SurfaceControl.class, "getPhysicalDisplayIds", new Class<?>[0]);
            if (ids == null || ids.length == 0) {
                return null;
            }
            Object info = invokeStatic(SurfaceControl.class, "getDynamicDisplayInfo", new Class<?>[] {long.class},
                    ids[0]);
            if (info == null) {
                return null;
            }
            int active = intField(info, "activeDisplayModeId");
            Object modes = field(info, "supportedDisplayModes");
            int count = modes == null ? 0 : Array.getLength(modes);
            for (int i = 0; i < count; i++) {
                Object mode = Array.get(modes, i);
                if (intField(mode, "id") == active) {
                    return usable(intField(mode, "width"), intField(mode, "height"));
                }
            }
            return null;
        } catch (Exception e) {
            logOnce("physical panel size unavailable: " + describe(e));
            return null;
        }
    }

    // ------------------------------------------------------------- logo and fonts

    private static Bitmap loadLogo(String apk) {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry entry = zip.getEntry(RootedBootFrame.LOGO_ENTRY);
            if (entry == null) {
                log("no logo: " + RootedBootFrame.LOGO_ENTRY + " is not in the apk");
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                Bitmap bitmap = BitmapFactory.decodeStream(in);
                if (bitmap == null) {
                    log("no logo: the image could not be decoded");
                }
                return bitmap;
            }
        } catch (Exception e) {
            log("no logo: " + describe(e));
            return null;
        }
    }

    /** A process started by app_process has not loaded the system's fonts; without them the default face is used. */
    private static void loadFonts() {
        try {
            invokeStatic(Typeface.class, "loadPreinstalledSystemFontMap", new Class<?>[0]);
        } catch (Exception e) {
            log("system fonts not loaded, using the default typeface: " + describe(e));
        }
    }

    // ----------------------------------------------------------------- drawing

    private static void draw(Surface surface, int width, int height, Bitmap logo, RootedBootFrame.Picture picture) {
        Canvas page = surface.lockCanvas(null);
        try {
            paint(page, width, height, logo, picture);
        } finally {
            surface.unlockCanvasAndPost(page);
        }
    }

    private static Paint text(int color, float size, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return p;
    }

    private static void paint(Canvas canvas, int width, int height, Bitmap logo, RootedBootFrame.Picture picture) {
        float u = RootedBootFrame.unit(width, height);
        float middle = width / 2f;
        canvas.drawColor(Color.BLACK);

        // The logo's square keeps its place when there is no logo, so the texts do not move.
        float side = Math.min(0.8f * width, 300f * u);
        float centreY = 0.36f * height;
        RectF square = new RectF(middle - side / 2f, centreY - side / 2f, middle + side / 2f, centreY + side / 2f);
        if (logo != null) {
            Paint filtered = new Paint(Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(logo, null, square, filtered);
        }

        float titleBase = square.bottom + 30f * u;
        canvas.drawText(picture.title, middle, titleBase, text(0xFFFFFFFF, 26f * u, true));

        float lineStart = titleBase + 32f * u;
        if (picture.bar > 0) {
            float barHeight = Math.max(2f, 2.5f * u);
            float barTop = titleBase + 26f * u;
            float barLeft = middle - 95f * u;
            float radius = barHeight / 2f;
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(0xFF24262B);
            canvas.drawRoundRect(new RectF(barLeft, barTop, barLeft + 190f * u, barTop + barHeight), radius, radius,
                    fill);
            int parts = Math.min(picture.bar, RootedBootStage.TOP);
            fill.setColor(0xFFE6E8EC);
            canvas.drawRoundRect(
                    new RectF(barLeft, barTop, barLeft + 190f * u * parts / RootedBootStage.TOP, barTop + barHeight),
                    radius, radius, fill);
            lineStart = barTop + barHeight + 32f * u;
        }

        float lastBase = lineStart;
        if (!picture.line.isEmpty()) {
            final Paint p = text(picture.warn ? 0xFFFFB454 : 0xFFB8BCC4, 16.5f * u, false);
            List<String> lines = RootedBootFrame.fold(picture.line, width - 48f * u, 3, ruler(p));
            for (int i = 0; i < lines.size(); i++) {
                lastBase = lineStart + 23f * u * i;
                canvas.drawText(lines.get(i), middle, lastBase, p);
            }
        }

        if (picture.bar > 0 && picture.seconds > 0) {
            canvas.drawText(picture.seconds + " s", middle, lastBase + 22f * u, text(0xFF666B73, 12f * u, false));
        }

        if (!picture.hint) {
            return;
        }
        Paint hint = text(0xFF8A8F98, 14f * u, false);
        List<String> hintLines = RootedBootFrame.fold(RootedBootFrame.HINT, width - 56f * u, 2, ruler(hint));
        for (int i = 0; i < hintLines.size(); i++) {
            float base = height - 56f * u - 21f * u * (hintLines.size() - 1 - i);
            canvas.drawText(hintLines.get(i), middle, base, hint);
        }
    }

    /** The paint's own measure, at the size the paint draws with. */
    private static RootedBootFrame.Ruler ruler(final Paint paint) {
        return new RootedBootFrame.Ruler() {
            @Override
            public float width(String text) {
                return paint.measureText(text);
            }
        };
    }

    // -------------------------------------------------------------- reflection

    private static Method method(Class<?> type, String name, Class<?>[] types) throws NoSuchMethodException {
        try {
            return type.getMethod(name, types);
        } catch (NoSuchMethodException e) {
            Method m = type.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m;
        }
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        return method(target.getClass(), name, types).invoke(target, args);
    }

    private static Object invokeStatic(Class<?> type, String name, Class<?>[] types, Object... args)
            throws Exception {
        return method(type, name, types).invoke(null, args);
    }

    private static Object field(Object target, String name) throws Exception {
        Field f;
        try {
            f = target.getClass().getField(name);
        } catch (NoSuchFieldException e) {
            f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
        }
        return f.get(target);
    }

    private static int intField(Object target, String name) throws Exception {
        return ((Number) field(target, name)).intValue();
    }
}

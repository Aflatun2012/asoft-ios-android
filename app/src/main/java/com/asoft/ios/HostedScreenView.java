package com.asoft.ios;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen view of iOS 27: shows its frames (HostedScreen) and sends the touches as evdev multi-touch events
 * (HostedTouch, HostedInputLink), in the frame's pixels. The view is the whole frame: its aspect is the frame's on the
 * S25 Ultra (1440 x 3120), so a view position maps to a frame position by scaling alone.
 */
final class HostedScreenView extends SurfaceView implements SurfaceHolder.Callback {
    private static final int DEFAULT_W = 1440, DEFAULT_H = 3120;

    private final String sessionDir;
    private final HostedScreen screen;
    private final HostedInputLink input;
    private final HostedTouch touch;
    private boolean touchLocked;

    HostedScreenView(Context context, File sessionFolder) {
        super(context);
        sessionDir = sessionFolder.getPath();
        screen = new HostedScreen(new File(sessionFolder, "display.sock").getPath());
        input = new HostedInputLink(new File(sessionFolder, "input.sock").getPath());
        touch = new HostedTouch(input);
        setFocusable(false);
        // no alpha in the layer: the guest's X byte is not an opacity
        getHolder().setFormat(PixelFormat.RGBX_8888);
        getHolder().addCallback(this);
    }

    String sessionDir() {
        return sessionDir;
    }

    /** The frame's size from xnuhost's hello (1440 x 3120 until there is one). */
    int frameWidth() {
        return screen.frameWidth();
    }

    int frameHeight() {
        return screen.frameHeight();
    }

    /** A small copy of the frame as it is now (HostedScreen.snapshot), or null. Any thread. */
    int[] snapshot(int width, int height) {
        return screen.snapshot(width, height);
    }

    /** Ends the display thread and the input thread; the view is not used afterwards. */
    void release() {
        getHolder().removeCallback(this);
        screen.stop();
        input.close();
    }

    // The side edges' middle bands go to the guest (iOS's own edge swipes, e.g. back in Settings) instead of
    // Android's back gesture; Android grants at most 200 dp of height per edge.
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (!changed) {
            return;
        }
        float dp = getResources().getDisplayMetrics().density;
        int w = r - l, h = b - t, band = (int) (199 * dp), edge = (int) (48 * dp), top = Math.max(0, (h - band) / 2);
        List<Rect> rects = new ArrayList<>();
        rects.add(new Rect(0, top, Math.min(edge, w), Math.min(h, top + band)));
        rects.add(new Rect(Math.max(0, w - edge), top, w, Math.min(h, top + band)));
        setSystemGestureExclusionRects(rects);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        SurfaceControl control = null;
        try {
            control = getSurfaceControl();
        } catch (RuntimeException e) {
            // the native side makes the layer from the Surface
        }
        screen.start(holder.getSurface(), control);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        screen.setViewSize(width, height);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        screen.stop();
    }

    // ---- touch ----------------------------------------------------------------------------------------------------

    private int mapX(float x) {
        return HostedTouch.map(x, screen.frameWidth() > 0 ? screen.frameWidth() : DEFAULT_W, getWidth());
    }

    private int mapY(float y) {
        return HostedTouch.map(y, screen.frameHeight() > 0 ? screen.frameHeight() : DEFAULT_H, getHeight());
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (touchLocked) {
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int idx = e.getActionIndex();
                touch.down(e.getPointerId(idx), mapX(e.getX(idx)), mapY(e.getY(idx)));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                // the batched history goes out as frames of its own, oldest first, then the current positions
                int n = e.getHistorySize();
                for (int h = 0; h <= n; h++) {
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        float fx = h < n ? e.getHistoricalX(i, h) : e.getX(i);
                        float fy = h < n ? e.getHistoricalY(i, h) : e.getY(i);
                        touch.move(e.getPointerId(i), mapX(fx), mapY(fy));
                    }
                    touch.endFrame();
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                touch.up(e.getPointerId(e.getActionIndex()));
                break;
            case MotionEvent.ACTION_CANCEL:
                touch.cancelAll();
                break;
            default:
                break;
        }
        return true;
    }

    /** A key (KEY_VOLUMEDOWN / KEY_VOLUMEUP / KEY_HOMEPAGE / KEY_POWER): press or release, each its own frame. */
    void sendKey(int code, boolean press) {
        touch.key(code, press);
    }

    /** The bar's touch lock: touches on the picture stay away from iOS (the fingers down are lifted). */
    void setTouchLocked(boolean locked) {
        touchLocked = locked;
        if (locked) {
            touch.cancelAll();
        }
    }

    boolean touchLocked() {
        return touchLocked;
    }

    /** iOS's Home: the swipe up from the bottom edge (HostedGesture), by the first finger slot that is free. */
    void swipeHome() {
        int free = 0;
        while (free < HostedTouch.SLOTS - 1 && touch.isDown(free)) {
            free++;
        }
        final int slot = free;
        final int[][] points = HostedGesture.homeSwipe(screen.frameWidth() > 0 ? screen.frameWidth() : DEFAULT_W,
                screen.frameHeight() > 0 ? screen.frameHeight() : DEFAULT_H);
        for (int i = 0; i < points.length; i++) {
            final int step = i;
            postDelayed(() -> {
                if (step == 0) {
                    touch.down(slot, points[0][0], points[0][1]);
                } else {
                    touch.move(slot, points[step][0], points[step][1]);
                    touch.endFrame();
                }
                if (step == points.length - 1) {
                    touch.up(slot);
                }
            }, step * HostedGesture.STEP_MS);
        }
    }
}

package com.asoft.ios;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * The ring around the small phone while the check runs: one part per row, drawn like the boot screen's ring (a dark
 * track, round caps, a small gap between parts, the first part starting at the top). A part that is being checked
 * creeps toward {@link RootedBootMotion#CREEP_MAX} by itself so the ring always moves, whatever the check takes;
 * when the result is in, the part fills up in {@link RootedBootMotion#PART_MS} (white, or orange for a caution).
 * It reuses the boot screen's numbers so both rings feel the same.
 */
final class OnboardingRing extends View {
    private static final int IDLE = 0, CREEPING = 1, FILLING = 2, FULL = 3;
    private static final float GAP = 3f;

    private final int parts;
    private final int[] mode, color;
    private final float[] from;
    private final long[] since;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    OnboardingRing(Context c, int parts) {
        super(c);
        this.parts = parts;
        mode = new int[parts];
        color = new int[parts];
        from = new float[parts];
        since = new long[parts];
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Ui.dp(c, 4));
    }

    /** The part's check began: it creeps from nothing. */
    void creep(int part) {
        if (part < 0 || part >= parts || mode[part] != IDLE) {
            return;
        }
        mode[part] = CREEPING;
        since[part] = SystemClock.uptimeMillis();
        invalidate();
    }

    /** The part's result is in: it fills from wherever it is; orange for a caution. */
    void fill(int part, boolean caution) {
        if (part < 0 || part >= parts) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        from[part] = mode[part] == FULL ? 1f : value(part, now);
        color[part] = caution ? Ui.ORANGE : Ui.TEXT;
        mode[part] = FILLING;
        since[part] = now;
        invalidate();
    }

    /** How full the part is at {@code now}, 0 to 1. */
    private float value(int part, long now) {
        long ms = Math.max(0, now - since[part]);
        switch (mode[part]) {
            case CREEPING:
                return RootedBootMotion.CREEP_MAX * (1f - (float) Math.exp(-(double) ms / RootedBootMotion.CREEP_TAU_MS));
            case FILLING:
                // the system's animation scale applies here too: at 0 the part is full at once
                float scale = ValueAnimator.getDurationScale();
                float q = scale <= 0f ? 1f : Math.min(1f, ms / (RootedBootMotion.PART_MS * scale));
                return from[part] + (1f - from[part]) * q;
            case FULL:
                return 1f;
            default:
                return 0f;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float stroke = paint.getStrokeWidth(), half = stroke / 2f;
        oval.set(half, half, getWidth() - half, getHeight() - half);
        float span = 360f / parts;
        long now = SystemClock.uptimeMillis();
        boolean moving = false;
        for (int i = 0; i < parts; i++) {
            float start = -90f + i * span + GAP, sweep = span - 2f * GAP;
            paint.setColor(Ui.LINE);
            canvas.drawArc(oval, start, sweep, false, paint);
            float v = value(i, now);
            if (mode[i] == FILLING && v >= 1f) {
                mode[i] = FULL;
            }
            if (mode[i] == CREEPING || mode[i] == FILLING) {
                moving = true;
            }
            if (v > 0f) {
                paint.setColor(mode[i] == CREEPING ? Ui.TEXT : color[i]);
                canvas.drawArc(oval, start, sweep * v, false, paint);
            }
        }
        if (moving) {
            postInvalidateOnAnimation();
        }
    }
}

package com.asoft.ios;

/**
 * The boot screen's motion, as numbers: how far the ring is filled, how large the logo is while it arrives, how far
 * the opening onto iOS's first picture has grown. No Android classes and no clock of its own, so a test covers it.
 *
 * <p>The ring has one part per stage ({@link RootedBootStage#TOP}). A part fills in {@link #PART_MS} once its stage
 * is reached. While a stage lasts, the next part goes on filling slowly and never completes by itself: it ends at
 * {@link #CREEP_MAX} of a part until the log says the stage is over. So the ring always moves and never shows a stage
 * that has not been read from the log.
 */
final class RootedBootMotion {
    /** One part of the ring fills in this time once its stage was read. */
    static final long PART_MS = 400;
    /** The share of the next part that fills by itself while a stage lasts. */
    static final float CREEP_MAX = 0.85f;
    /** The time constant of that slow filling. */
    static final long CREEP_TAU_MS = 20000;
    /** The logo arrives in this time. */
    static final long POP_MS = 450;
    /** The logo is fully opaque after this time. */
    static final long POP_FADE_MS = 150;
    /** The opening begins this long after iOS drew its first picture, and takes {@link #REVEAL_MS}. */
    static final long REVEAL_DELAY_MS = 250;
    static final long REVEAL_MS = 750;
    /** A longer gap between two looks than this counts as this much (a stalled process must not jump the ring). */
    private static final long MAX_STEP_MS = 1000;
    private static final float BACK = 2.7f;

    private float value;
    private int target = -1;
    private long lastMs;
    private long reachedMs;
    private boolean reached;
    private boolean began;

    /**
     * The ring's fill at {@code nowMs}, in parts (0 to {@link RootedBootStage#TOP}), for {@code stages} stages read
     * so far. It never goes back while the stages do not.
     */
    float ring(long nowMs, int stages) {
        int want = Math.max(0, Math.min(RootedBootStage.TOP, stages));
        long step = began ? Math.max(0, Math.min(MAX_STEP_MS, nowMs - lastMs)) : 0;
        began = true;
        lastMs = nowMs;
        if (want != target) {
            target = want;
            reached = false;
        }
        if (value > target + CREEP_MAX) {
            // The stages went back (a new boot began): the ring follows at once.
            value = target;
            reached = false;
        }
        if (value < target) {
            value = Math.min(target, value + (float) step / PART_MS);
        }
        if (value >= target) {
            if (!reached) {
                reached = true;
                reachedMs = nowMs;
            }
            if (target > 0 && target < RootedBootStage.TOP) {
                double creep = CREEP_MAX * (1.0 - Math.exp(-(double) (nowMs - reachedMs) / CREEP_TAU_MS));
                value = Math.max(value, target + (float) creep);
            }
        }
        return value;
    }

    /** True while a part is filling fast, so the screen should draw every frame. */
    boolean moving() {
        return began && value < target;
    }

    /** The logo's size (1 = its own) {@code sinceMs} after the screen came up: it overshoots a little, then rests. */
    static float popScale(long sinceMs) {
        if (sinceMs >= POP_MS) {
            return 1f;
        }
        if (sinceMs <= 0) {
            return 0f;
        }
        float x = (float) sinceMs / POP_MS - 1f;
        return 1f + (BACK + 1f) * x * x * x + BACK * x * x;
    }

    /** The logo's opacity (0 to 1) {@code sinceMs} after the screen came up. */
    static float popAlpha(long sinceMs) {
        if (sinceMs <= 0) {
            return 0f;
        }
        return Math.min(1f, (float) sinceMs / POP_FADE_MS);
    }

    /**
     * How far the opening onto iOS has grown (0 = closed, 1 = the whole panel), {@code drawsForMs} after iOS drew its
     * first picture; below 0 = it has not drawn yet.
     */
    static float reveal(long drawsForMs) {
        if (drawsForMs < REVEAL_DELAY_MS) {
            return 0f;
        }
        float q = Math.min(1f, (float) (drawsForMs - REVEAL_DELAY_MS) / REVEAL_MS);
        float left = 1f - q;
        return 1f - left * left * left;
    }

    /** True while the opening grows. */
    static boolean revealing(long drawsForMs) {
        return drawsForMs >= REVEAL_DELAY_MS && drawsForMs < REVEAL_DELAY_MS + REVEAL_MS;
    }
}

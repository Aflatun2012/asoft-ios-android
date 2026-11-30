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
    static final long REVEAL_MS = 900;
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
        // slow at both ends: on the phone a fast start was over in three frames
        return q * q * (3f - 2f * q);
    }

    /** The screen comes over what the panel shows in this time (black from clear), instead of at once. */
    static final long FADE_IN_MS = 450;
    /** The return's screen closes over what the panel shows in this time: a round opening that shrinks to nothing. */
    static final long CLOSE_MS = 650;
    /** The light along the panel's edges shows twice: for this long when the screen comes up... */
    static final long EDGE_START_MS = 1400;
    /** ...and for this long from iOS's first picture on (it ends with the opening). */
    static final long EDGE_END_MS = REVEAL_DELAY_MS + REVEAL_MS;

    /** How black the screen is (0 = clear, 1 = black) {@code sinceMs} after it came up. */
    static float fadeIn(long sinceMs) {
        if (sinceMs <= 0) {
            return 0f;
        }
        return Math.min(1f, (float) sinceMs / FADE_IN_MS);
    }

    /**
     * The return's screen: how much of the panel is still open (1 = all of it, 0 = closed) {@code sinceMs} after it
     * came up. It starts slowly and ends fast, the opening's motion the other way round.
     */
    static float closing(long sinceMs) {
        if (sinceMs <= 0) {
            return 1f;
        }
        if (sinceMs >= CLOSE_MS) {
            return 0f;
        }
        float q = (float) sinceMs / CLOSE_MS;
        return 1f - q * q * q;
    }

    /**
     * How bright the light along the panel's edges is (0 to 1): a rise and fall when the screen comes up
     * ({@code sinceMs}) and another from iOS's first picture on ({@code drawsForMs}, below 0 = not yet). Between the
     * two it is off, so nothing circles the panel for the minutes a boot takes.
     */
    static float edge(long sinceMs, long drawsForMs) {
        float start = sinceMs > 0 && sinceMs < EDGE_START_MS
                ? (float) Math.sin(Math.PI * sinceMs / EDGE_START_MS) : 0f;
        float end = drawsForMs >= 0 && drawsForMs < EDGE_END_MS
                ? (float) Math.sin(Math.PI * drawsForMs / EDGE_END_MS) : 0f;
        return Math.max(0f, Math.max(start, end));
    }

    /** The share of the panel's shorter side that its corner radius is taken as when the system does not say. */
    static final float CORNER_SHARE = 0.085f;

    /**
     * The corner radius in pixels for a panel whose shorter side is {@code side}: the system's own radius
     * ({@code systemRadius}, measured on a panel whose shorter side was {@code systemSide}) scaled to it; where the
     * system names none or says 0 (the Galaxy S25 Ultra says 0 and has round corners), {@link #CORNER_SHARE} of the side:
     * a round light on a square panel only stands a little off its corners, a square one on a round panel is cut.
     * Never more than half the side.
     */
    static float corner(int side, int systemRadius, int systemSide) {
        if (side <= 0) {
            return 0f;
        }
        float radius = systemRadius > 0 && systemSide > 0 ? (float) systemRadius * side / systemSide
                : CORNER_SHARE * side;
        return Math.min(radius, side / 2f);
    }

    /** The logo starts to arrive this long after the screen came up, when its ground is nearly black. */
    static final long ARRIVE_MS = 300;

    /** How much of the ring and the texts shows (0 to 1) {@code sinceMs} after the screen came up. */
    static float arrive(long sinceMs) {
        float black = fadeIn(sinceMs);
        return black * black * black;
    }

    /** True while the opening grows. */
    static boolean revealing(long drawsForMs) {
        return drawsForMs >= REVEAL_DELAY_MS && drawsForMs < REVEAL_DELAY_MS + REVEAL_MS;
    }
}

package com.asoft.ios;

/**
 * Touches (and the few keys) as the evdev events xnuhost's input.sock takes: multi-touch protocol B, positions in the
 * frame's pixels, up to ten fingers. One frame is a group of events ended by SYN_REPORT and goes out as one message
 * (HostedInputLink). No Android in here, so the JVM tests run it (HostedInputLinkTest); HostedScreenView turns
 * MotionEvents into these calls. UI thread only.
 */
final class HostedTouch {
    static final int SLOTS = 10;                       // pointer ids above 9 are ignored

    /** Where a finished frame goes. */
    interface Sink {
        void post(byte[] message);
    }

    private final Sink sink;
    private final boolean[] down = new boolean[SLOTS];
    private final int[] lastX = new int[SLOTS], lastY = new int[SLOTS];
    private int downCount;
    private int trackingCounter;                        // 1..65535
    private final int[] ev = new int[3 * HostedInputLink.MAX_EVENTS];
    private int evCount;

    HostedTouch(Sink sink) {
        this.sink = sink;
    }

    static boolean slotOk(int id) {
        return id >= 0 && id < SLOTS;
    }

    boolean isDown(int id) {
        return slotOk(id) && down[id];
    }

    private void put(int type, int code, int value) {
        ev[3 * evCount] = type;
        ev[3 * evCount + 1] = code;
        ev[3 * evCount + 2] = value;
        evCount++;
    }

    private void add(int type, int code, int value) {
        // a frame never holds more than the protocol's limit; SYN_REPORT keeps the last place, the rest is dropped
        if (evCount < HostedInputLink.MAX_EVENTS - 1) {
            put(type, code, value);
        }
    }

    /** Ends the frame being built: SYN_REPORT and the message, when there is anything in it. */
    void endFrame() {
        if (evCount > 0) {
            put(HostedInputLink.EV_SYN, HostedInputLink.SYN_REPORT, 0);
            sink.post(HostedInputLink.encode(ev, evCount));
        }
        evCount = 0;
    }

    /** A finger down (ACTION_DOWN / ACTION_POINTER_DOWN) at frame pixels (x, y): its own frame. */
    void down(int id, int x, int y) {
        if (!slotOk(id) || down[id]) {
            return;
        }
        if (++trackingCounter > 65535) {
            trackingCounter = 1;
        }
        down[id] = true;
        lastX[id] = x;
        lastY[id] = y;
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_SLOT, id);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_TRACKING_ID, trackingCounter);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_POSITION_X, x);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_POSITION_Y, y);
        if (downCount++ == 0) {
            add(HostedInputLink.EV_KEY, HostedInputLink.BTN_TOUCH, 1);
        }
        endFrame();
    }

    /**
     * A finger moved: added to the frame being built, only when its position changed; the caller ends the frame
     * (endFrame) once every finger of the sample (and each batched history sample before it) is in. True when added.
     */
    boolean move(int id, int x, int y) {
        if (!slotOk(id) || !down[id] || x == lastX[id] && y == lastY[id]) {
            return false;
        }
        lastX[id] = x;
        lastY[id] = y;
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_SLOT, id);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_POSITION_X, x);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_POSITION_Y, y);
        return true;
    }

    /** A finger up (ACTION_UP / ACTION_POINTER_UP): its own frame. */
    void up(int id) {
        if (!slotOk(id) || !down[id]) {
            return;
        }
        down[id] = false;
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_SLOT, id);
        add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_TRACKING_ID, -1);
        if (--downCount == 0) {
            add(HostedInputLink.EV_KEY, HostedInputLink.BTN_TOUCH, 0);
        }
        endFrame();
    }

    /** ACTION_CANCEL: every finger up in one frame. */
    void cancelAll() {
        for (int id = 0; id < SLOTS; id++) {
            if (!down[id]) {
                continue;
            }
            down[id] = false;
            add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_SLOT, id);
            add(HostedInputLink.EV_ABS, HostedInputLink.ABS_MT_TRACKING_ID, -1);
        }
        if (downCount > 0) {
            add(HostedInputLink.EV_KEY, HostedInputLink.BTN_TOUCH, 0);
        }
        downCount = 0;
        endFrame();
    }

    /** A key (KEY_VOLUMEDOWN / KEY_VOLUMEUP / KEY_HOMEPAGE / KEY_POWER): press or release, each its own frame. */
    void key(int code, boolean press) {
        add(HostedInputLink.EV_KEY, code, press ? 1 : 0);
        endFrame();
    }

    /** A view coordinate in the frame's pixels, clamped to the frame (the view shows the whole frame). */
    static int map(float v, int frameSize, int viewSize) {
        int vs = Math.max(1, viewSize);
        return Math.max(0, Math.min(frameSize - 1, (int) (v * frameSize / vs)));
    }
}

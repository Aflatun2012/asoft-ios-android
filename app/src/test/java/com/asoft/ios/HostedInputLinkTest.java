package com.asoft.ios;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** The evdev multi-touch encoding of iOS 27's input.sock: the message (HostedInputLink) and the touch frames (HostedTouch). */
public class HostedInputLinkTest {
    private static final int EV_SYN = 0, EV_KEY = 1, EV_ABS = 3, SYN_REPORT = 0;
    private static final int SLOT = 0x2f, X = 0x35, Y = 0x36, TRACKING = 0x39, BTN_TOUCH = 0x14a;

    /** One decoded record. */
    private static final class Ev {
        final int type, code, value;

        Ev(int type, int code, int value) {
            this.type = type;
            this.code = code;
            this.value = value;
        }

        @Override
        public String toString() {
            return type + "/" + code + "=" + value;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Ev && ((Ev) o).type == type && ((Ev) o).code == code && ((Ev) o).value == value;
        }

        @Override
        public int hashCode() {
            return type * 31 + code * 7 + value;
        }
    }

    private static Ev abs(int code, int value) {
        return new Ev(EV_ABS, code, value);
    }

    private static Ev syn() {
        return new Ev(EV_SYN, SYN_REPORT, 0);
    }

    /** A message's records; checks the header on the way. */
    private static List<Ev> decode(byte[] m) {
        assertEquals('X', m[0]);
        assertEquals('H', m[1]);
        assertEquals('I', m[2]);
        assertEquals('1', m[3]);
        ByteBuffer b = ByteBuffer.wrap(m).order(ByteOrder.LITTLE_ENDIAN);
        int count = b.getInt(4);
        assertEquals("flags", 0, b.getInt(8));
        assertEquals("length", 12 + 8 * count, m.length);
        List<Ev> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int at = 12 + 8 * i;
            out.add(new Ev(b.getShort(at) & 0xffff, b.getShort(at + 2) & 0xffff, b.getInt(at + 4)));
        }
        return out;
    }

    private static final class Frames implements HostedTouch.Sink {
        final List<List<Ev>> frames = new ArrayList<>();

        @Override
        public void post(byte[] message) {
            frames.add(decode(message));
        }
    }

    // -- the message

    @Test
    public void aMessageIsTheHeaderAndLittleEndianRecords() {
        int[] ev = {EV_ABS, SLOT, 3, EV_ABS, X, 1439, EV_KEY, BTN_TOUCH, 1, EV_ABS, TRACKING, -1, EV_SYN, SYN_REPORT, 0};
        byte[] m = HostedInputLink.encode(ev, 5);
        assertEquals(12 + 8 * 5, m.length);
        assertArrayEquals(new byte[] {'X', 'H', 'I', '1', 5, 0, 0, 0, 0, 0, 0, 0}, java.util.Arrays.copyOf(m, 12));
        // record 0: type 3 (u16), code 0x2f (u16), value 3 (i32)
        assertArrayEquals(new byte[] {3, 0, 0x2f, 0, 3, 0, 0, 0}, java.util.Arrays.copyOfRange(m, 12, 20));
        // record 1: the x position 1439 = 0x59f
        assertArrayEquals(new byte[] {3, 0, 0x35, 0, (byte) 0x9f, 0x05, 0, 0}, java.util.Arrays.copyOfRange(m, 20, 28));
        // record 2: BTN_TOUCH = 0x14a does not fit a byte
        assertArrayEquals(new byte[] {1, 0, 0x4a, 0x01, 1, 0, 0, 0}, java.util.Arrays.copyOfRange(m, 28, 36));
        // record 3: a tracking id of -1 (finger up) is the i32 -1
        assertArrayEquals(new byte[] {3, 0, 0x39, 0, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff}, java.util.Arrays.copyOfRange(m, 36, 44));
        // record 4: SYN_REPORT, all zero
        assertArrayEquals(new byte[8], java.util.Arrays.copyOfRange(m, 44, 52));
    }

    @Test
    public void theCodesAreLinuxs() {
        assertEquals(0x2f, HostedInputLink.ABS_MT_SLOT);
        assertEquals(0x35, HostedInputLink.ABS_MT_POSITION_X);
        assertEquals(0x36, HostedInputLink.ABS_MT_POSITION_Y);
        assertEquals(0x39, HostedInputLink.ABS_MT_TRACKING_ID);
        assertEquals(0x14a, HostedInputLink.BTN_TOUCH);
        assertEquals(114, HostedInputLink.KEY_VOLUMEDOWN);
        assertEquals(115, HostedInputLink.KEY_VOLUMEUP);
        assertEquals(172, HostedInputLink.KEY_HOMEPAGE);
        assertEquals(116, HostedInputLink.KEY_POWER);
    }

    // -- the touch frames

    @Test
    public void aTapIsADownFrameAndAnUpFrame() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.down(0, 100, 200);
        t.up(0);
        assertEquals(2, f.frames.size());
        assertEquals(java.util.Arrays.asList(abs(SLOT, 0), abs(TRACKING, 1), abs(X, 100), abs(Y, 200),
                new Ev(EV_KEY, BTN_TOUCH, 1), syn()), f.frames.get(0));
        assertEquals(java.util.Arrays.asList(abs(SLOT, 0), abs(TRACKING, -1), new Ev(EV_KEY, BTN_TOUCH, 0), syn()), f.frames.get(1));
    }

    @Test
    public void twoFingersShareOneBtnTouchAndHaveTheirOwnSlotsAndTrackingIds() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.down(0, 10, 20);
        t.down(1, 30, 40);
        assertTrue(t.move(0, 11, 21));
        assertTrue(t.move(1, 31, 41));
        t.endFrame();
        t.up(0);
        t.up(1);
        assertEquals(5, f.frames.size());
        // the second finger: slot 1, the next tracking id, no BTN_TOUCH again
        assertEquals(java.util.Arrays.asList(abs(SLOT, 1), abs(TRACKING, 2), abs(X, 30), abs(Y, 40), syn()), f.frames.get(1));
        // both moves in one frame, ended once
        assertEquals(java.util.Arrays.asList(abs(SLOT, 0), abs(X, 11), abs(Y, 21), abs(SLOT, 1), abs(X, 31), abs(Y, 41), syn()),
                f.frames.get(2));
        // the first finger up leaves BTN_TOUCH held; the last one releases it
        assertEquals(java.util.Arrays.asList(abs(SLOT, 0), abs(TRACKING, -1), syn()), f.frames.get(3));
        assertEquals(java.util.Arrays.asList(abs(SLOT, 1), abs(TRACKING, -1), new Ev(EV_KEY, BTN_TOUCH, 0), syn()), f.frames.get(4));
    }

    @Test
    public void aMoveToTheSamePixelSendsNothing() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.down(0, 5, 6);
        assertTrue(!t.move(0, 5, 6));
        t.endFrame();
        assertEquals(1, f.frames.size());          // only the down
        assertTrue(t.move(0, 5, 7));
        t.endFrame();
        assertEquals(2, f.frames.size());
    }

    @Test
    public void anEventForAFingerThatIsNotDownIsIgnored() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        assertTrue(!t.move(0, 1, 1));
        t.up(0);
        t.down(10, 1, 1);                           // ten slots: ids 0..9
        t.down(-1, 1, 1);
        t.endFrame();
        assertEquals(0, f.frames.size());
        t.down(9, 1, 1);
        t.down(9, 2, 2);                            // already down
        assertEquals(1, f.frames.size());
        assertTrue(t.isDown(9));
    }

    @Test
    public void aCancelLiftsEveryFingerInOneFrame() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.down(0, 1, 1);
        t.down(2, 3, 3);
        t.cancelAll();
        assertEquals(3, f.frames.size());
        assertEquals(java.util.Arrays.asList(abs(SLOT, 0), abs(TRACKING, -1), abs(SLOT, 2), abs(TRACKING, -1),
                new Ev(EV_KEY, BTN_TOUCH, 0), syn()), f.frames.get(2));
        t.cancelAll();
        assertEquals("nothing is down: no frame", 3, f.frames.size());
    }

    @Test
    public void aKeyIsAPressFrameAndAReleaseFrame() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.key(HostedInputLink.KEY_HOMEPAGE, true);
        t.key(HostedInputLink.KEY_HOMEPAGE, false);
        assertEquals(java.util.Arrays.asList(new Ev(EV_KEY, 172, 1), syn()), f.frames.get(0));
        assertEquals(java.util.Arrays.asList(new Ev(EV_KEY, 172, 0), syn()), f.frames.get(1));
    }

    @Test
    public void theSideButtonIsLinuxsPowerKey() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        t.key(HostedInputLink.KEY_POWER, true);
        t.key(HostedInputLink.KEY_POWER, false);
        assertEquals(java.util.Arrays.asList(new Ev(EV_KEY, 116, 1), syn()), f.frames.get(0));
        assertEquals(java.util.Arrays.asList(new Ev(EV_KEY, 116, 0), syn()), f.frames.get(1));
        assertEquals(2, f.frames.size());
    }

    @Test
    public void aFrameNeverPassesTheProtocolsLimit() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        for (int id = 0; id < HostedTouch.SLOTS; id++) {
            t.down(id, id, id);
        }
        f.frames.clear();
        // thirty samples of ten fingers in one frame would be 900 events: the frame stops at the limit, SYN_REPORT last
        for (int rep = 0; rep < 30; rep++) {
            for (int id = 0; id < HostedTouch.SLOTS; id++) {
                t.move(id, 100 + rep * 10 + id, 5 + rep);
            }
        }
        t.endFrame();
        assertEquals(1, f.frames.size());
        List<Ev> frame = f.frames.get(0);
        assertEquals(HostedInputLink.MAX_EVENTS, frame.size());
        assertEquals(syn(), frame.get(frame.size() - 1));
        // and the next frame starts clean
        t.move(0, 5000 % 1440, 1);
        t.endFrame();
        assertEquals(4, f.frames.get(1).size());
    }

    @Test
    public void trackingIdsWrapAt65535() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        int last = 0;
        for (int i = 0; i < 65536; i++) {
            t.down(0, 1, 1);
            if (i == 65534) {
                last = f.frames.get(f.frames.size() - 1).get(1).value;
            }
            t.up(0);
            if (i < 65530) {
                f.frames.clear();
            }
        }
        assertEquals(65535, last);
        // the 65536th down: back to 1
        assertEquals(1, f.frames.get(f.frames.size() - 2).get(1).value);
    }

    @Test
    public void aViewPositionMapsToTheFramesPixels() {
        assertEquals(0, HostedTouch.map(0f, 1440, 1440));
        assertEquals(720, HostedTouch.map(360f, 1440, 720));
        assertEquals(1439, HostedTouch.map(5000f, 1440, 1440));     // clamped to the frame
        assertEquals(0, HostedTouch.map(-12f, 1440, 1440));
        assertEquals(3119, HostedTouch.map(1559.9f, 3120, 1560));
        assertEquals(1439, HostedTouch.map(10f, 1440, 0));          // a view with no size yet counts as one pixel wide
    }

    // -- the bar's Home swipe and the bar's place

    @Test
    public void theHomeSwipeGoesUpFromTheBottomEdgeInTheMiddle() {
        int[][] p = HostedGesture.homeSwipe(1440, 3120);
        assertEquals(HostedGesture.STEPS, p.length);
        assertEquals(720, p[0][0]);
        assertTrue("starts inside the bottom edge: " + p[0][1], p[0][1] >= 3120 - 40 && p[0][1] < 3120);
        assertEquals("ends at 45 % of the height", 3120 * 45 / 100, p[p.length - 1][1]);
        for (int i = 1; i < p.length; i++) {
            assertEquals("straight up", p[0][0], p[i][0]);
            assertTrue("every step is higher: " + i, p[i][1] < p[i - 1][1]);
        }
        // the whole flick takes about as long as an `input swipe` of 300 ms
        assertTrue((HostedGesture.STEPS - 1) * HostedGesture.STEP_MS <= 300);
    }

    @Test
    public void theHomeSwipeIsAWholeTouchOnAFreeFinger() {
        Frames f = new Frames();
        HostedTouch t = new HostedTouch(f);
        int[][] p = HostedGesture.homeSwipe(1440, 3120);
        t.down(0, p[0][0], p[0][1]);
        for (int i = 1; i < p.length; i++) {
            assertTrue(t.move(0, p[i][0], p[i][1]));
            t.endFrame();
        }
        t.up(0);
        assertEquals(p.length + 1, f.frames.size());
        assertEquals(new Ev(EV_KEY, BTN_TOUCH, 1), f.frames.get(0).get(4));
        assertEquals(new Ev(EV_KEY, BTN_TOUCH, 0), f.frames.get(f.frames.size() - 1).get(2));
    }

    @Test
    public void theHomeSwipeOfAnyFrameSizeStaysInsideIt() {
        for (int[] size : new int[][] {{1440, 3120}, {1080, 2400}, {100, 100}, {1, 1}}) {
            int[][] p = HostedGesture.homeSwipe(size[0], size[1]);
            for (int[] pt : p) {
                assertTrue(pt[0] >= 0 && pt[0] < Math.max(1, size[0]));
                assertTrue(pt[1] >= 0 && pt[1] < size[1]);
            }
        }
    }

    @Test
    public void theBarStaysWholeOnTheScreen() {
        assertEquals(1000, HostedBar.top(1000, 3000, 500));
        assertEquals(0, HostedBar.top(-50, 3000, 500));
        assertEquals(2500, HostedBar.top(2900, 3000, 500));
        assertEquals("the middle at first", 1250, HostedBar.topFor(-1f, 3000, 500));
        assertEquals("a saved share of the height", 1500, HostedBar.topFor(0.5f, 3000, 500));
        assertEquals("a share too low is pulled up", 2500, HostedBar.topFor(0.99f, 3000, 500));
    }
}

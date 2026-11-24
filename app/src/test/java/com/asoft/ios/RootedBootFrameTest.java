package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Test;

public class RootedBootFrameTest {
    private final List<File> made = new ArrayList<>();

    @After
    public void deleteFiles() {
        for (File f : made) {
            f.delete();
        }
    }

    private File temp() throws IOException {
        File f = File.createTempFile("bootframe", ".tmp");
        made.add(f);
        return f;
    }

    private static void write(File f, byte[] bytes, boolean append) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f, append)) {
            out.write(bytes);
        }
    }

    private static void write(File f, String text, boolean append) throws IOException {
        write(f, text.getBytes(StandardCharsets.UTF_8), append);
    }

    private static List<String> list(String... lines) {
        return new ArrayList<>(Arrays.asList(lines));
    }

    // ---------------------------------------------------------------- order

    @Test
    public void orderNeedsTwoWords() {
        assertNull(RootedBootFrame.order(null));
        assertNull(RootedBootFrame.order(new String[0]));
        assertNull(RootedBootFrame.order(new String[] {"apk"}));
        assertNull(RootedBootFrame.order(new String[] {"", "stage"}));
        assertNull(RootedBootFrame.order(new String[] {"apk", ""}));
        assertNull(RootedBootFrame.order(new String[] {null, "stage"}));
        assertNull(RootedBootFrame.order(new String[] {"apk", null}));
    }

    @Test
    public void orderTakesApkAndStage() {
        RootedBootFrame.Order o = RootedBootFrame.order(new String[] {"/a.apk", "/stage"});
        assertNotNull(o);
        assertEquals("/a.apk", o.apk);
        assertEquals("/stage", o.stage);
        assertEquals(1800, o.boundSeconds);
        assertFalse(o.alone);
        assertFalse(o.back);
    }

    @Test
    public void orderBounds() {
        assertEquals(10, bound("9"));
        assertEquals(10, bound("10"));
        assertEquals(600, bound("600"));
        assertEquals(7200, bound("7200"));
        assertEquals(7200, bound("7201"));
        assertEquals(7200, bound("999999999999999999"));
        assertEquals(10, bound("007"));
        assertEquals(10, bound("0"));
        // A number is 1 to 18 ASCII digits and nothing else.
        assertEquals(1800, bound("1000000000000000000"));
        assertEquals(1800, bound("99999999999999999999999"));
        assertEquals(1800, bound("-5"));
        assertEquals(1800, bound("+15"));
        assertEquals(1800, bound(" 15"));
        assertEquals(1800, bound("15 "));
        assertEquals(1800, bound("30.0"));
        assertEquals(1800, bound("\u0663\u0660"));
        assertEquals(1800, bound("abc"));
        assertEquals(1800, bound(""));
        assertEquals(1800, bound("12x"));
        assertEquals(1800, bound(null));
    }

    private static long bound(String third) {
        return RootedBootFrame.order(new String[] {"a", "s", third}).boundSeconds;
    }

    @Test
    public void orderAlone() {
        assertTrue(RootedBootFrame.order(new String[] {"a", "s", "60", "alone"}).alone);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "60", "Alone"}).alone);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "60", "other"}).alone);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "60"}).alone);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "60", null}).alone);
        RootedBootFrame.Order o = RootedBootFrame.order(new String[] {"a", "s", "bad", "alone"});
        assertEquals(1800, o.boundSeconds);
        assertTrue(o.alone);
        assertFalse(o.back);
    }

    @Test
    public void orderBack() {
        RootedBootFrame.Order o = RootedBootFrame.order(new String[] {"a", "s", "300", "back"});
        assertTrue(o.back);
        assertFalse(o.alone);
        assertEquals(300, o.boundSeconds);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "300", "Back"}).back);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "300", "back "}).back);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "300"}).back);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "300", null}).back);
        assertFalse(RootedBootFrame.order(new String[] {"a", "s", "300", "alone"}).back);
    }

    // ----------------------------------------------------------------- take

    @Test
    public void takeGrowthInSteps() throws IOException {
        File f = temp();
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        assertEquals(0, pos);
        assertTrue(into.isEmpty());
        write(f, "one\ntwo\n", false);
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(8, pos);
        assertEquals(list("one", "two"), into);
        assertEquals(8, RootedBootFrame.take(f, pos, into));
        assertEquals(2, into.size());
        write(f, "three\n\nfive\n", true);
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(list("one", "two", "three", "", "five"), into);
        assertEquals(20, pos);
    }

    @Test
    public void takeUnfinishedLineIsReadLater() throws IOException {
        File f = temp();
        write(f, "done\npart", false);
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        assertEquals(5, pos);
        assertEquals(list("done"), into);
        assertEquals(5, RootedBootFrame.take(f, pos, into));
        assertEquals(1, into.size());
        write(f, "ial\n", true);
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(list("done", "partial"), into);
        assertEquals(13, pos);
    }

    @Test
    public void takeFileThatBecameShorter() throws IOException {
        File f = temp();
        write(f, "a long first log\nsecond\n", false);
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        write(f, "new\n", false);
        into.clear();
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(list("new"), into);
        assertEquals(4, pos);
        write(f, "", false);
        into.clear();
        assertEquals(0, RootedBootFrame.take(f, pos, into));
        assertTrue(into.isEmpty());
    }

    @Test
    public void takeEmptyMissingAndNegative() throws IOException {
        File f = temp();
        List<String> into = new ArrayList<>();
        assertEquals(0, RootedBootFrame.take(f, 0, into));
        assertEquals(0, RootedBootFrame.take(f, -7, into));
        File missing = new File(f.getPath() + ".missing");
        assertEquals(5, RootedBootFrame.take(missing, 5, into));
        assertEquals(0, RootedBootFrame.take(missing, -1, into));
        assertEquals(3, RootedBootFrame.take(null, 3, into));
        assertTrue(into.isEmpty());
        write(f, "x\n", false);
        assertEquals(2, RootedBootFrame.take(f, -3, into) );
        assertEquals(list("x"), into);
    }

    @Test
    public void takeNulAndMultiByteAndCarriageReturn() throws IOException {
        File f = temp();
        byte[] head = "a".getBytes(StandardCharsets.UTF_8);
        write(f, head, false);
        write(f, new byte[] {0, 'b', 0}, true);
        write(f, "\n\u00fc\u20ac\ud83d\ude00\nwin\r\n".getBytes(StandardCharsets.UTF_8), true);
        write(f, new byte[] {'x', (byte) 0xC3, '\n'}, true);
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        assertEquals(f.length(), pos);
        assertEquals(list("ab", "\u00fc\u20ac\ud83d\ude00", "win\r", "x\ufffd"), into);
    }

    @Test
    public void takeMultiByteSplitAcrossCalls() throws IOException {
        File f = temp();
        byte[] euro = "\u20ac".getBytes(StandardCharsets.UTF_8);
        write(f, new byte[] {euro[0], euro[1]}, false);
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        assertEquals(0, pos);
        write(f, new byte[] {euro[2], '\n'}, true);
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(list("\u20ac"), into);
        assertEquals(4, pos);
    }

    @Test
    public void takeMoreThanOneMebibyte() throws IOException {
        File f = temp();
        StringBuilder sb = new StringBuilder();
        int lines = 40000;
        for (int i = 0; i < lines; i++) {
            sb.append("line number ").append(i).append(" with some padding text\n");
        }
        write(f, sb.toString(), false);
        assertTrue(f.length() > 1048576);
        List<String> into = new ArrayList<>();
        long pos = 0;
        int calls = 0;
        while (pos < f.length()) {
            long next = RootedBootFrame.take(f, pos, into);
            assertTrue(next > pos);
            pos = next;
            calls++;
            assertTrue(calls < 10);
        }
        assertTrue(calls >= 2);
        assertEquals(lines, into.size());
        for (int i = 0; i < lines; i++) {
            assertEquals("line number " + i + " with some padding text", into.get(i));
        }
    }

    @Test
    public void takeOneMebibyteWithoutLineEnd() throws IOException {
        File f = temp();
        byte[] block = new byte[1048576];
        Arrays.fill(block, (byte) 'z');
        write(f, block, false);
        List<String> into = new ArrayList<>();
        long pos = RootedBootFrame.take(f, 0, into);
        assertEquals(1048576, pos);
        assertTrue(into.isEmpty());
        write(f, "tail\n", true);
        pos = RootedBootFrame.take(f, pos, into);
        assertEquals(list("tail"), into);
        assertEquals(1048581, pos);
    }

    @Test
    public void takeLessThanOneMebibyteWithoutLineEndWaits() throws IOException {
        File f = temp();
        byte[] block = new byte[1048575];
        Arrays.fill(block, (byte) 'z');
        write(f, block, false);
        List<String> into = new ArrayList<>();
        assertEquals(0, RootedBootFrame.take(f, 0, into));
        assertTrue(into.isEmpty());
    }

    @Test
    public void takeIntoNullStillGivesPosition() throws IOException {
        File f = temp();
        write(f, "a\nb\nc", false);
        assertEquals(4, RootedBootFrame.take(f, 0, null));
        assertEquals(4, RootedBootFrame.take(f, 2, null));
    }

    // ------------------------------------------------------------ end, word

    @Test
    public void endShortLongMissing() throws IOException {
        File f = temp();
        assertEquals("", RootedBootFrame.end(f));
        write(f, "short text\n", false);
        assertEquals("short text\n", RootedBootFrame.end(f));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            sb.append("abcdefgh\n");
        }
        write(f, sb.toString(), false);
        String tail = RootedBootFrame.end(f);
        assertEquals(131072, tail.length());
        assertEquals(sb.substring(sb.length() - 131072), tail);
        assertEquals("", RootedBootFrame.end(new File(f.getPath() + ".missing")));
        assertEquals("", RootedBootFrame.end(null));
    }

    @Test
    public void wordShortLongMissing() throws IOException {
        File f = temp();
        assertEquals("", RootedBootFrame.word(f));
        write(f, "  returning\n", false);
        assertEquals("returning", RootedBootFrame.word(f));
        byte[] big = new byte[5000];
        Arrays.fill(big, (byte) 'q');
        write(f, big, false);
        assertEquals(4096, RootedBootFrame.word(f).length());
        assertEquals("", RootedBootFrame.word(new File(f.getPath() + ".missing")));
        assertEquals("", RootedBootFrame.word(null));
    }

    // ---------------------------------------------------------------- Watch

    private static final String NATIVE = "oneios-display: display projection set to the active mode";

    private static List<String> boot(String... guest) {
        return list(guest);
    }

    @Test
    public void bootStageByStage() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(1000);
        RootedBootFrame.Picture p = w.picture(1000);
        assertEquals(RootedBootFrame.TITLE, p.title);
        assertEquals(RootedBootStage.caption(0), p.line);
        assertFalse(p.warn);
        assertEquals(0, p.bar);
        assertEquals(0, p.seconds);

        w.lines(boot("xnuhost I xnuhost: session ABI 4"));
        assertEquals(1, w.picture(2000).bar);
        w.lines(boot("[   0.512] xnuhost I cpu0: entering the kernel at 0xfffffff007004000"));
        assertEquals(2, w.picture(3000).bar);
        w.lines(boot("guest Darwin Kernel Version 24.0.0: root:xnu"));
        assertEquals(3, w.picture(4000).bar);
        w.lines(boot("guest BSD root: md0, major 2, minor 0", "guest OneiOS Data: first start"));
        assertEquals(5, w.picture(5000).bar);
        assertEquals(RootedBootStage.caption(5), w.picture(5000).line);
        w.lines(boot("guest load_init_program: attempting to load /sbin/launchd"));
        assertEquals(6, w.picture(6000).bar);
        w.lines(boot("guest com.apple.xpc.launchd|"));
        assertEquals(7, w.picture(7000).bar);
        w.lines(boot("guest backboardd[44]: up", "guest SpringBoard[60]: starting"));
        assertEquals(9, w.picture(8000).bar);
        // A line that would lower the stage does not.
        w.lines(boot("guest Darwin Kernel Version 24.0.0"));
        assertEquals(9, w.picture(8500).bar);
        w.lines(boot("xnuhost I guest ready: first frame"));
        RootedBootFrame.Picture last = w.picture(9000);
        assertEquals(10, last.bar);
        assertEquals(RootedBootStage.caption(10), last.line);
        assertEquals(8, last.seconds);
        // Null and empty give nothing.
        w.lines(null);
        w.lines(new ArrayList<String>());
        assertEquals(10, w.picture(9000).bar);
    }

    @Test
    public void endingPartsArriveInDifferentCalls() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("xnuhost I xnuhost: session ABI 4", "guest Darwin Kernel Version 24"));
        w.lines(boot("guest panic(cpu 1 caller 0xabc123): bad thing happened"));
        RootedBootFrame.Picture p = w.picture(5000);
        assertEquals("The iOS kernel panicked: bad thing happened", p.line);
        assertTrue(p.warn);
        assertEquals(3, p.bar);
        w.lines(boot("xnuhost I stopping: guest panicked (reason 5, code 9)"));
        w.lines(boot("xnuhost I exit 134"));
        assertEquals("The iOS kernel panicked: bad thing happened", w.picture(6000).line);
        // A second panic does not replace the first.
        w.lines(boot("guest panic(cpu 0 caller 0xff): another"));
        assertEquals("The iOS kernel panicked: bad thing happened", w.picture(6000).line);
    }

    @Test
    public void endingWithoutPanic() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("xnuhost I stopping: the guest asked to power off (reason 1, code 0)"));
        assertEquals("iOS ended: the guest asked to power off", w.picture(0).line);
        w.lines(boot("xnuhost I exit 7"));
        assertEquals("iOS ended: the guest asked to power off (engine exit code 7)", w.picture(0).line);

        RootedBootFrame.Watch v = new RootedBootFrame.Watch(0);
        v.lines(boot("xnuhost E first problem"));
        v.lines(boot("xnuhost E second problem"));
        v.lines(boot("xnuhost I exit 2"));
        assertEquals("The engine ended with exit code 2: second problem", v.picture(0).line);
        assertTrue(v.picture(0).warn);
    }

    @Test
    public void secondBootForgetsTheTexts() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("xnuhost I xnuhost: session ABI 4", "guest panic(cpu 1 caller 0xabc): oops",
                "xnuhost I stopping: because (reason 1, code 2)", "xnuhost I exit 3", "xnuhost E fault"));
        assertTrue(w.picture(0).warn);
        w.lines(boot("xnuhost I xnuhost: session ABI 4"));
        RootedBootFrame.Picture p = w.picture(0);
        assertFalse(p.warn);
        assertEquals(1, p.bar);
        assertEquals(RootedBootStage.caption(1), p.line);
        // After the new boot only the new texts count.
        w.lines(boot("xnuhost I exit 9"));
        assertEquals("The engine ended with exit code 9", w.picture(0).line);
    }

    @Test
    public void bootInTheMiddleOfOneCallKeepsOnlyNewerTexts() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("guest panic(cpu 1 caller 0xabc): old"));
        w.lines(boot("guest panic(cpu 1 caller 0xabc): older again", "xnuhost I xnuhost: session ABI 4",
                "xnuhost I exit 4"));
        assertEquals("The engine ended with exit code 4", w.picture(0).line);
    }

    @Test
    public void stateWords() {
        String[] back = {"returning", "returned", "failed"};
        for (String s : back) {
            RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
            w.look(100, s, "", false);
            RootedBootFrame.Picture p = w.picture(2000);
            assertEquals(s, RootedBootFrame.TITLE_BACK, p.title);
            assertEquals(s, "", p.line);
            assertTrue(s, p.warn);
            assertEquals(s, 0, p.bar);
        }
        String[] stay = {"running", "starting", "", "Returning", "returning ", "return", null};
        for (String s : stay) {
            RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
            w.look(100, s, "", false);
            assertEquals(RootedBootFrame.TITLE, w.picture(2000).title);
            assertNull(w.leave(1000000));
        }
    }

    @Test
    public void backStaysTrueAndShowsEnding() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("xnuhost I xnuhost: session ABI 4", "xnuhost I stopping: user asked (reason 1, code 2)"));
        w.look(100, "returning", null, false);
        w.look(200, "running", "", false);
        RootedBootFrame.Picture p = w.picture(300);
        assertEquals(RootedBootFrame.TITLE_BACK, p.title);
        assertEquals("iOS ended: user asked", p.line);
        assertTrue(p.warn);
        assertEquals(0, p.bar);
    }

    @Test
    public void leaveWhenIosDraws() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        // The display helper's first frames are iOS's console (black): the screen stays over them.
        w.look(1000, "running", "oneios-display: layer up\noneios-display: first frame posted\n"
                + "oneios-display: first frame shown from its own buffer 0\n", false);
        assertNull(w.leave(100000));
        // The engine's ready sign: iOS's compositor drew a frame of its own.
        w.look(5000, "running", "", true);
        assertNull(w.leave(5000));
        assertNull(w.leave(6500));
        assertEquals("iOS draws", w.leave(6501));
        // The first sighting counts; later looks do not move it.
        w.look(9000, "running", "", true);
        assertEquals("iOS draws", w.leave(6501));
    }

    @Test
    public void readyAloneIsEnough() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.look(10, "", "", true);
        assertEquals("iOS draws", w.leave(1511));
        assertNull(new RootedBootFrame.Watch(0).leave(100000));
    }

    @Test
    public void leaveWhenBackInAndroid() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.look(1000, "returning", "", false);
        assertNull(w.leave(1000));
        assertNull(w.leave(21000));
        assertEquals("back in Android", w.leave(21001));
        w.look(30000, "returned", "", false);
        assertEquals("back in Android", w.leave(21001));
    }

    @Test
    public void drawingWinsOverBack() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.look(0, "returning", "", true);
        assertEquals("iOS draws", w.leave(2000));
    }

    @Test
    public void panelIsNative() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        assertFalse(w.panelIsNative());
        w.look(0, "", "x\noneios-display: layer up\n", true);
        assertFalse(w.panelIsNative());
        w.look(1, "", "a " + NATIVE + " 1080x2340\n", false);
        assertTrue(w.panelIsNative());
        w.look(2, "", "", false);
        assertTrue(w.panelIsNative());
    }

    @Test
    public void secondsNeverNegative() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(5000);
        assertEquals(0, w.picture(1000).seconds);
        assertEquals(0, w.picture(5999).seconds);
        assertEquals(1, w.picture(6000).seconds);
    }

    @Test
    public void aloneAtTheStart() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(1000, 13000);
        RootedBootFrame.Picture p = w.picture(1000);
        assertEquals(RootedBootFrame.TITLE, p.title);
        assertEquals(RootedBootStage.caption(0), p.line);
        assertFalse(p.warn);
        assertEquals(0, p.bar);
        assertEquals(0, p.seconds);
    }

    @Test
    public void aloneInTheMiddle() {
        // 13 slots of 1000 ms: slot 4 is 4000 to 4999 ms after the start.
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(1000, 13000);
        RootedBootFrame.Picture p = w.picture(1000 + 4500);
        assertEquals(4, p.bar);
        assertEquals(RootedBootStage.caption(4), p.line);
        assertFalse(p.warn);
        assertEquals(4, p.seconds);
    }

    @Test
    public void aloneAtTheNoticeAndTheGoingBack() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0, 13000);
        RootedBootFrame.Picture notice = w.picture(11500);
        assertEquals(RootedBootFrame.TITLE, notice.title);
        assertEquals(RootedBootStage.SAMPLE_NOTICE, notice.line);
        assertTrue(notice.warn);
        assertEquals(3, notice.bar);
        assertTrue(notice.hint);
        RootedBootFrame.Picture back = w.picture(12500);
        assertEquals(RootedBootFrame.TITLE_BACK, back.title);
        assertEquals("", back.line);
        assertTrue(back.warn);
        assertEquals(0, back.bar);
        assertEquals(12, back.seconds);
        assertFalse(back.hint);
    }

    // ------------------------------------------------------- the return's screen

    @Test
    public void returnStepLines() {
        assertEquals(1, RootedBootFrame.returnStep("=== [1/5] end the session ==="));
        assertEquals(2, RootedBootFrame.returnStep("2026-11-24 13:23:40 === [2/5] Proof 1: no trace of the session remains ==="));
        assertEquals(5, RootedBootFrame.returnStep("x === [5/5] Proof 3: system_server ==="));
        assertEquals(0, RootedBootFrame.returnStep("=== [0/5] x ==="));
        assertEquals(0, RootedBootFrame.returnStep("=== [a/5] x ==="));
        assertEquals(0, RootedBootFrame.returnStep("=== [2/4] x ==="));
        assertEquals(0, RootedBootFrame.returnStep("=== [2/5]x"));
        assertEquals(0, RootedBootFrame.returnStep("=== [2"));
        assertEquals(0, RootedBootFrame.returnStep("=== ["));
        assertEquals(0, RootedBootFrame.returnStep("=== start 2026-11-24 13:20:39 epoch 1 ==="));
        assertEquals(0, RootedBootFrame.returnStep(""));
        assertEquals(0, RootedBootFrame.returnStep(null));
    }

    @Test
    public void returnScreenFollowsTheSteps() {
        RootedBootFrame.Watch w = RootedBootFrame.Watch.forReturn(1000);
        RootedBootFrame.Picture p = w.picture(1000);
        assertEquals(RootedBootFrame.TITLE_BACK, p.title);
        assertEquals("Ending iOS", p.line);
        assertFalse(p.warn);
        assertFalse(p.hint);
        assertEquals(2, p.bar);
        w.lines(Arrays.asList("say something", "2026-11-24 13:23:34 === [1/5] end the session ==="));
        assertEquals("Ending iOS", w.picture(2000).line);
        assertEquals(2, w.picture(2000).bar);
        w.lines(Arrays.asList("2026-11-24 13:23:40 === [2/5] Proof 1: no trace of the session remains ==="));
        assertEquals("Making sure nothing of iOS is left running", w.picture(7000).line);
        assertEquals(4, w.picture(7000).bar);
        assertEquals(6, w.picture(7000).seconds);
        // A step is never taken back.
        w.lines(Arrays.asList("=== [1/5] again ==="));
        assertEquals(4, w.picture(7000).bar);
        w.lines(Arrays.asList("=== [3/5] Proof 2: display and services ==="));
        assertEquals("Starting Android's display again", w.picture(8000).line);
        assertEquals(6, w.picture(8000).bar);
        w.lines(Arrays.asList("=== [5/5] Proof 3: system_server ==="));
        assertEquals("Starting Android", w.picture(9000).line);
        assertEquals(RootedBootStage.TOP, w.picture(9000).bar);
    }

    @Test
    public void returnScreenNeverLeavesByItself() {
        RootedBootFrame.Watch w = RootedBootFrame.Watch.forReturn(0);
        w.lines(Arrays.asList("xnuhost I xnuhost: session ABI 4", "guest panic(cpu 1 caller 0xabc): x"));
        w.look(0, "returned", "oneios-display: first frame posted " + NATIVE, true);
        assertNull(w.leave(1000000));
        assertFalse(w.panelIsNative());
        assertEquals("Ending iOS", w.picture(10).line);
        assertFalse(w.picture(10).warn);
    }

    @Test
    public void hintOnlyWhileIosIsAhead() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        assertTrue(w.picture(0).hint);
        w.look(1, "returning", "", false);
        assertFalse(w.picture(2).hint);
    }

    @Test
    public void aloneIgnoresEverythingElse() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0, 13000);
        w.lines(boot("xnuhost I xnuhost: session ABI 4", "guest panic(cpu 1 caller 0xabc): oops"));
        w.look(0, "returning", "oneios-display: first frame posted " + NATIVE, true);
        assertFalse(w.panelIsNative());
        assertNull(w.leave(1000000));
        RootedBootFrame.Picture p = w.picture(0);
        assertEquals(RootedBootFrame.TITLE, p.title);
        assertEquals(RootedBootStage.caption(0), p.line);
    }

    @Test
    public void pictureKeys() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
        w.lines(boot("xnuhost I xnuhost: session ABI 4"));
        String a = w.picture(1000).key();
        assertEquals(a, w.picture(4999).key());
        assertNotEquals(a, w.picture(5000).key());
        w.lines(boot("xnuhost I cpu0: entering the kernel at 0x1"));
        assertNotEquals(a, w.picture(1000).key());

        RootedBootFrame.Watch warn = new RootedBootFrame.Watch(0);
        warn.look(0, "returning", "", false);
        RootedBootFrame.Watch plain = new RootedBootFrame.Watch(0);
        assertNotEquals(plain.picture(0).key(), warn.picture(0).key());
        // Two pictures that differ only in the hint.
        assertNotEquals(new RootedBootFrame.Watch(0, 13000).picture(12500).key(),
                RootedBootFrame.Watch.forReturn(0).picture(12500).key());
    }

    // ----------------------------------------------------------------- fold

    private static final RootedBootFrame.Ruler CHARS = new RootedBootFrame.Ruler() {
        @Override
        public float width(String text) {
            return text.length();
        }
    };

    @Test
    public void foldOneLine() {
        assertEquals(list("one two"), RootedBootFrame.fold("one two", 20, 3, CHARS));
        assertEquals(list("one two"), RootedBootFrame.fold("  one   two ", 7, 3, CHARS));
    }

    @Test
    public void foldSeveralLines() {
        assertEquals(list("aaa bbb", "ccc ddd", "eee"), RootedBootFrame.fold("aaa bbb ccc ddd eee", 7, 5, CHARS));
        assertEquals(list("aaa", "bbb", "ccc"), RootedBootFrame.fold("aaa bbb ccc", 6, 5, CHARS));
    }

    @Test
    public void foldTooLongWordStandsAlone() {
        assertEquals(list("a", "verylongword", "b"), RootedBootFrame.fold("a verylongword b", 5, 5, CHARS));
        assertEquals(list("verylongword"), RootedBootFrame.fold("verylongword", 3, 2, CHARS));
    }

    @Test
    public void foldEllipsis() {
        assertEquals(list("aa bb", "cc dd\u2026"), RootedBootFrame.fold("aa bb cc dd ee ff", 5, 2, CHARS));
        assertEquals(list("aa\u2026"), RootedBootFrame.fold("aa bb cc", 2, 1, CHARS));
        assertEquals(list("aa", "bb"), RootedBootFrame.fold("aa bb", 2, 2, CHARS));
    }

    @Test
    public void foldEmptyAndNull() {
        assertTrue(RootedBootFrame.fold(null, 10, 3, CHARS).isEmpty());
        assertTrue(RootedBootFrame.fold("", 10, 3, CHARS).isEmpty());
        assertTrue(RootedBootFrame.fold("   ", 10, 3, CHARS).isEmpty());
        assertTrue(RootedBootFrame.fold("abc", 10, 0, CHARS).isEmpty());
        assertTrue(RootedBootFrame.fold("abc", 10, -1, CHARS).isEmpty());
    }

    @Test
    public void foldGivesANewListEachTime() {
        List<String> a = RootedBootFrame.fold("abc", 10, 3, CHARS);
        List<String> b = RootedBootFrame.fold("abc", 10, 3, CHARS);
        assertEquals(a, b);
        a.add("more");
        assertEquals(1, b.size());
        assertNotEquals(a, RootedBootFrame.fold("abc", 10, 3, CHARS));
    }

    // ----------------------------------------------------------------- unit

    @Test
    public void unitIsTheSmallerSideOver360() {
        assertEquals(3f, RootedBootFrame.unit(1080, 2400), 0.0001f);
        assertEquals(3f, RootedBootFrame.unit(2400, 1080), 0.0001f);
        assertEquals(1f, RootedBootFrame.unit(360, 360), 0.0001f);
        assertEquals(0.5f, RootedBootFrame.unit(180, 900), 0.0001f);
        assertEquals(0f, RootedBootFrame.unit(0, 900), 0.0001f);
    }

    @Test
    public void takeLineEndExactlyAtTheEdge() throws IOException {
        File f = temp();
        byte[] block = new byte[1048576];
        Arrays.fill(block, (byte) 'z');
        block[1048575] = '\n';
        write(f, block, false);
        List<String> into = new ArrayList<>();
        assertEquals(1048576, RootedBootFrame.take(f, 0, into));
        assertEquals(1, into.size());
        assertEquals(1048575, into.get(0).length());
    }

    @Test
    public void takeMultiByteCharacterAcrossTheEdge() throws IOException {
        // Lines of 100 euro signs (301 bytes): the 1 MiB edge falls inside a character.
        StringBuilder one = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            one.append('\u20ac');
        }
        String line = one.toString();
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 3600; i++) {
            all.append(line).append('\n');
        }
        File f = temp();
        write(f, all.toString(), false);
        assertTrue(f.length() > 1048576);
        List<String> into = new ArrayList<>();
        long pos = 0;
        while (pos < f.length()) {
            pos = RootedBootFrame.take(f, pos, into);
        }
        assertEquals(3600, into.size());
        for (String s : into) {
            assertEquals(line, s);
        }
    }

    @Test
    public void takeDroppedPieceCutsACharacter() throws IOException {
        File f = temp();
        write(f, "k\n", false);
        byte[] zs = new byte[1048574];
        Arrays.fill(zs, (byte) 'z');
        write(f, zs, true);
        write(f, "\u20ac\n", true);
        List<String> into = new ArrayList<>();
        long pos = 0;
        while (pos < f.length()) {
            pos = RootedBootFrame.take(f, pos, into);
        }
        // The endless line is dropped; its last byte comes later as a line of its own.
        assertEquals(list("k", "\ufffd"), into);
    }

    @Test
    public void endAndWordAtTheirEdges() throws IOException {
        File f = temp();
        write(f, repeat('q', 131072), false);
        assertEquals(131072, RootedBootFrame.end(f).length());
        write(f, "a" + repeat('q', 131072), false);
        String tail = RootedBootFrame.end(f);
        assertEquals(131072, tail.length());
        assertEquals('q', tail.charAt(0));
        write(f, repeat('q', 4096), false);
        assertEquals(4096, RootedBootFrame.word(f).length());
        write(f, "a" + repeat('q', 4096), false);
        String w = RootedBootFrame.word(f);
        assertEquals(4096, w.length());
        assertEquals('a', w.charAt(0));
        assertEquals('q', w.charAt(4095));
        write(f, repeat('q', 4097), false);
        assertEquals(4096, RootedBootFrame.word(f).length());
    }

    @Test
    public void endAndWordCutACharacter() throws IOException {
        File f = temp();
        write(f, "\u20ac" + repeat('z', 131071), false);
        String tail = RootedBootFrame.end(f);
        assertEquals(131072, tail.length());
        assertEquals('\ufffd', tail.charAt(0));
        write(f, repeat('z', 4095) + "\u20ac", false);
        String w = RootedBootFrame.word(f);
        assertEquals(4096, w.length());
        assertEquals('\ufffd', w.charAt(4095));
    }

    private static String repeat(char c, int n) {
        char[] chars = new char[n];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    @Test
    public void differentPicturesNeverShareAKey() {
        java.util.Map<String, String> keyToLook = new java.util.HashMap<>();
        java.util.Map<String, String> lookToKey = new java.util.HashMap<>();
        String[] panics = {"", "x", "xy", "x y", "0,0", "W0,0", "1:x", "N"};
        String[] states = {"", "returning"};
        long[] times = {0, 4999, 5000, 9999, 10000, 123456};
        int[] feeds = {0, 1, 2, 5, 10};
        for (String panic : panics) {
            for (String state : states) {
                for (long now : times) {
                    for (int feed : feeds) {
                        RootedBootFrame.Watch w = new RootedBootFrame.Watch(0);
                        w.lines(feedLines(feed));
                        if (!panic.isEmpty()) {
                            w.lines(list("guest panic(cpu 0 caller 0x1): " + panic));
                        }
                        w.look(now, state, "", false);
                        RootedBootFrame.Picture p = w.picture(now);
                        String look = p.title + "|" + p.line + "|" + p.warn + "|" + p.bar + "|" + (p.seconds / 5);
                        String key = p.key();
                        String other = keyToLook.put(key, look);
                        assertTrue(key, other == null || other.equals(look));
                        String otherKey = lookToKey.put(look, key);
                        assertTrue(look, otherKey == null || otherKey.equals(key));
                    }
                }
            }
        }
        assertTrue(keyToLook.size() > 50);
    }

    private static List<String> feedLines(int stage) {
        switch (stage) {
            case 0:
                return list();
            case 1:
                return list("xnuhost I xnuhost: session ABI 4");
            case 2:
                return list("xnuhost I cpu0: entering the kernel at 0x1");
            case 5:
                return list("guest OneiOS Data: first start");
            default:
                return list("xnuhost I guest ready: first frame");
        }
    }

    @Test
    public void timesGoingBackwards() {
        RootedBootFrame.Watch w = new RootedBootFrame.Watch(5000);
        assertEquals(0, w.picture(1000).seconds);
        w.look(10000, "returning", "", true);
        // Earlier looks and leaves do not move what was remembered, and nothing throws.
        w.look(2000, "returned", "", true);
        assertNull(w.leave(5000));
        assertNull(w.leave(11500));
        assertEquals("iOS draws", w.leave(11501));
        RootedBootFrame.Watch v = new RootedBootFrame.Watch(0);
        v.look(9000, "returning", "", false);
        v.look(5000, "returned", "", false);
        assertNull(v.leave(29000));
        assertEquals("back in Android", v.leave(29001));
        assertNull(v.leave(0));
    }

    @Test
    public void aloneWithBoundZeroOrBelow() {
        long[] bounds = {0, -1, -5000, Long.MIN_VALUE};
        for (long bound : bounds) {
            RootedBootFrame.Watch w = new RootedBootFrame.Watch(0, bound);
            assertNotNull(w.picture(0));
            assertEquals(RootedBootFrame.TITLE_BACK, w.picture(100).title);
            assertNull(w.leave(100));
            assertNotNull(w.picture(Long.MAX_VALUE / 2));
        }
    }

    @Test
    public void foldWithAnOddRuler() {
        RootedBootFrame.Ruler throwing = new RootedBootFrame.Ruler() {
            @Override
            public float width(String text) {
                throw new IllegalStateException("no measure");
            }
        };
        RootedBootFrame.Ruler notANumber = new RootedBootFrame.Ruler() {
            @Override
            public float width(String text) {
                return Float.NaN;
            }
        };
        assertEquals(list("a b c"), RootedBootFrame.fold("a b c", 1, 3, throwing));
        assertEquals(list("a b c"), RootedBootFrame.fold("a b c", 1, 3, notANumber));
        assertEquals(list("abc", "de"), RootedBootFrame.fold("abc de", 3, 3, null));
        assertEquals(list("a", "b"), RootedBootFrame.fold("a b", 0, 3, CHARS));
        assertEquals(list("a", "b"), RootedBootFrame.fold("a b", -4, 3, CHARS));
    }

    @Test
    public void foldNewListsAreIndependent() {
        List<String> a = RootedBootFrame.fold("one two", 20, 3, CHARS);
        List<String> b = RootedBootFrame.fold("one two", 20, 3, CHARS);
        assertNotSame(a, b);
        a.set(0, "changed");
        assertEquals(list("one two"), b);
        assertEquals(list("one two"), RootedBootFrame.fold("one two", 20, 3, CHARS));
    }

    @Test
    public void fixedTexts() {
        assertEquals("To go back to Android, press both volume keys together for 3 seconds.", RootedBootFrame.HINT);
        assertEquals("iOS 27", RootedBootFrame.TITLE);
        assertEquals("Returning to Android", RootedBootFrame.TITLE_BACK);
        assertEquals("assets/rooted/bootlogo.webp", RootedBootFrame.LOGO_ENTRY);
    }
}

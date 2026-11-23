package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class ForeignCrashTest {
    /** @t with a stack made of @frames ("class.method", top first). */
    private static <T extends Throwable> T stack(T t, String... frames) {
        StackTraceElement[] s = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            int dot = frames[i].lastIndexOf('.');
            s[i] = new StackTraceElement(frames[i].substring(0, dot), frames[i].substring(dot + 1), "X.java", 10 + i);
        }
        t.setStackTrace(s);
        return t;
    }

    /** A#365: the nubia game assistant's HandlerThread (the report of app 0.1.7 on a nubia NP03J, Android 16). */
    private static Throwable a365() {
        return stack(new NullPointerException("Attempt to invoke virtual method 'void android.view.KeyMapObserver.stop(android.app.Activity)' on a null object reference"),
                "com.zte.gameassist.app.GameActivityStub.unregisterObserver",
                "com.zte.gameassist.app.GameActivityStub$WorkHandler.handleMessage",
                "android.os.Handler.dispatchMessage",
                "android.os.Looper.loopOnce",
                "android.os.Looper.loop",
                "android.os.HandlerThread.run");
    }

    private static ForeignCrash.Outcome decide(Throwable e, boolean main) {
        return ForeignCrash.decide(ForeignCrash.classify(e), main, new ForeignCrash.Guard(), 0);
    }

    // -- the classifier

    @Test
    public void a365IsForeignAndNamesTheGameAssistant() {
        ForeignCrash.Verdict v = ForeignCrash.classify(a365());
        assertTrue(v.foreign());
        assertFalse(v.ours);
        assertFalse(v.error);
        assertEquals(Collections.singletonList("com.zte.gameassist"), v.packages);
        assertEquals("java.lang.NullPointerException@com.zte.gameassist.app.GameActivityStub.unregisterObserver", v.signature);
        assertEquals(ForeignCrash.Outcome.CONTAINED, decide(a365(), false));
    }

    @Test
    public void ourWorkerThreadCalledThroughPlatformFramesStaysOurs() {
        // a HandlerThread of ours: the platform's frames around a frame of the app's own lambda
        Throwable e = stack(new IllegalStateException("boom"),
                "android.os.Handler.handleCallback",
                "com.asoft.ios.GuestService$$ExternalSyntheticLambda3.run",
                "android.os.Handler.dispatchMessage",
                "android.os.Looper.loop",
                "android.os.HandlerThread.run");
        ForeignCrash.Verdict v = ForeignCrash.classify(e);
        assertTrue(v.ours);
        assertFalse(v.foreign());
        assertEquals(ForeignCrash.Outcome.OURS, decide(e, false));
    }

    @Test
    public void ourFrameUnderForeignFramesIsOurs() {
        // a phone maker's hook called from our code, and failing: ours to end the app, as before
        Throwable e = stack(new RuntimeException("x"),
                "com.zte.gameassist.app.Hook.call",
                "com.asoft.ios.MainActivity.onResume",
                "android.app.Activity.performResume");
        assertEquals(ForeignCrash.Outcome.OURS, decide(e, false));
    }

    @Test
    public void ourFrameInACauseOrASuppressedExceptionMakesItOurs() {
        Throwable foreignTop = stack(new RuntimeException("wrapped"), "com.zte.gameassist.app.A.run", "java.lang.Thread.run");
        foreignTop.initCause(stack(new IllegalStateException("inner"), "java.util.ArrayList.get", "com.asoft.ios.Helper.run"));
        assertEquals(ForeignCrash.Outcome.OURS, decide(foreignTop, false));

        Throwable withSuppressed = stack(new RuntimeException("x"), "com.zte.gameassist.app.A.run", "java.lang.Thread.run");
        withSuppressed.addSuppressed(stack(new RuntimeException("s"), "com.asoft.ios.Qmp.send"));
        assertEquals(ForeignCrash.Outcome.OURS, decide(withSuppressed, false));
    }

    @Test
    public void aLibraryBuiltIntoTheApkIsOurs() {
        Throwable e = stack(new RuntimeException("tls"), "org.conscrypt.NativeCrypto.SSL_do_handshake", "java.lang.Thread.run");
        assertEquals(ForeignCrash.Outcome.OURS, decide(e, false));
        // the system's own copy (com.android.org.conscrypt) is the platform's, not foreign code either
        Throwable sys = stack(new RuntimeException("tls"), "com.android.org.conscrypt.NativeCrypto.SSL_do_handshake", "java.lang.Thread.run");
        assertFalse(ForeignCrash.classify(sys).foreign());
    }

    @Test
    public void aStackOfPlatformPackagesAloneKeepsTodaysBehaviour() {
        Throwable e = stack(new NullPointerException("npe"),
                "android.view.ViewRootImpl.performTraversals",
                "androidx.core.Foo.bar",
                "com.android.internal.os.ZygoteInit.main",
                "java.util.concurrent.ThreadPoolExecutor.runWorker",
                "javax.net.ssl.SSLSocket.read",
                "kotlin.collections.CollectionsKt.first",
                "kotlinx.coroutines.DispatchedTask.run",
                "dalvik.system.VMRuntime.x",
                "libcore.io.Linux.read",
                "sun.nio.ch.Foo.x",
                "jdk.internal.misc.Unsafe.x",
                "org.json.JSONObject.get",
                "java.lang.Thread.run");
        ForeignCrash.Verdict v = ForeignCrash.classify(e);
        assertFalse(v.foreign());
        assertTrue(v.packages.isEmpty());
        assertEquals(ForeignCrash.Outcome.OURS, decide(e, false));
    }

    @Test
    public void thePhoneMakersAndGooglesPackagesAreForeign() {
        for (String cls : new String[] {"com.miui.powerkeeper.Foo", "com.samsung.android.Bar", "com.oplus.x.Y", "com.vivo.x.Y",
                "com.google.android.gms.Z", "miui.os.Build", "org.chromium.base.X"}) {
            Throwable e = stack(new RuntimeException("x"), cls + ".run", "java.lang.Thread.run");
            assertTrue(cls, ForeignCrash.classify(e).foreign());
            assertEquals(cls, ForeignCrash.Outcome.CONTAINED, decide(e, false));
        }
    }

    @Test
    public void theMainThreadIsNeverContained() {
        assertEquals(ForeignCrash.Outcome.MAIN_THREAD, decide(a365(), true));
    }

    @Test
    public void anErrorIsNeverContained() {
        Throwable oom = stack(new OutOfMemoryError("Failed to allocate"), "com.zte.gameassist.app.A.run", "java.lang.Thread.run");
        assertEquals(ForeignCrash.Outcome.ERROR, decide(oom, false));
        Throwable so = stack(new StackOverflowError(), "com.zte.gameassist.app.A.run");
        assertEquals(ForeignCrash.Outcome.ERROR, decide(so, false));
        // an Exception that an Error caused
        Throwable wrapped = stack(new RuntimeException("wrapped"), "com.zte.gameassist.app.A.run");
        wrapped.initCause(stack(new NoClassDefFoundError("x"), "com.zte.gameassist.app.B.load"));
        assertEquals(ForeignCrash.Outcome.ERROR, decide(wrapped, false));
        // an Error that is only suppressed does not count: the crash itself is an Exception
        Throwable sup = stack(new RuntimeException("x"), "com.zte.gameassist.app.A.run");
        sup.addSuppressed(stack(new OutOfMemoryError(), "java.util.ArrayList.grow"));
        assertEquals(ForeignCrash.Outcome.CONTAINED, decide(sup, false));
    }

    @Test
    public void aCauseLoopOrAHugeChainEnds() {
        Throwable a = stack(new RuntimeException("a"), "com.zte.gameassist.app.A.run");
        Throwable b = stack(new RuntimeException("b"), "java.lang.Thread.run");
        a.initCause(b);
        // (initCause refuses a loop through itself; a chain of 100 is read to its limit and still answers)
        Throwable t = b;
        for (int i = 0; i < 100; i++) {
            Throwable n = stack(new RuntimeException("n" + i), "java.lang.Thread.run");
            t.initCause(n);
            t = n;
        }
        assertTrue(ForeignCrash.classify(a).foreign());
        // a real loop (a to b to a): initCause only refuses a cause that is the exception itself
        Throwable x = stack(new RuntimeException("x"), "com.zte.gameassist.app.A.run");
        Throwable y = stack(new RuntimeException("y"), "java.lang.Thread.run");
        x.initCause(y);
        y.initCause(x);
        assertTrue(ForeignCrash.classify(x).foreign());
    }

    @Test
    public void noStackAtAllIsNotForeign() {
        Throwable e = new RuntimeException("no frames");
        e.setStackTrace(new StackTraceElement[0]);
        assertFalse(ForeignCrash.classify(e).foreign());
        assertEquals(ForeignCrash.Outcome.OURS, decide(e, false));
    }

    @Test
    public void packagesAreNamedInOrderAndCapped() {
        Throwable e = stack(new RuntimeException("x"),
                "com.zte.gameassist.app.A.run", "com.zte.gameassist.util.B.run", "com.vivo.x.C.run", "miui.os.D.run",
                "com.samsung.android.E.run", "java.lang.Thread.run");
        assertEquals(Arrays.asList("com.zte.gameassist", "com.vivo.x", "miui.os"), ForeignCrash.classify(e).packages);
    }

    @Test
    public void groupCutsAClassToThreeNames() {
        assertEquals("com.zte.gameassist", ForeignCrash.group("com.zte.gameassist.app.GameActivityStub$WorkHandler"));
        assertEquals("com.miui", ForeignCrash.group("com.miui.Foo"));
        assertEquals("miui.os", ForeignCrash.group("miui.os.Build"));
        assertEquals("Foo", ForeignCrash.group("Foo"));
        assertEquals("a", ForeignCrash.group("a.b"));
        assertEquals("com.x.y", ForeignCrash.group("com.x.y.z.w.V"));
    }

    // -- the Guard

    @Test
    public void theGuardAllowsFiveInAMinuteAndThenRefuses() {
        ForeignCrash.Guard g = new ForeignCrash.Guard();
        for (int i = 0; i < 5; i++) {
            assertTrue("crash " + i, g.allow(1000L * i));
        }
        assertFalse(g.allow(5000));
        assertFalse(g.allow(59_000));
        // the first one is a minute old at 60 s: one more is allowed, the sixth after it again is not
        assertTrue(g.allow(60_000));
        assertFalse(g.allow(60_500));
        assertEquals(6, g.total());
    }

    @Test
    public void slowCrashesAreAllowedUpToTheLifetimeCap() {
        ForeignCrash.Guard g = new ForeignCrash.Guard();
        for (int i = 0; i < ForeignCrash.Guard.MAX_TOTAL; i++) {
            assertTrue("crash " + i, g.allow(i * 120_000L));
        }
        assertFalse(g.allow(ForeignCrash.Guard.MAX_TOTAL * 120_000L));
    }

    @Test
    public void aRefusedCrashIsNotCountedAndDecideEndsTheApp() {
        ForeignCrash.Guard g = new ForeignCrash.Guard();
        ForeignCrash.Verdict v = ForeignCrash.classify(a365());
        for (int i = 0; i < 5; i++) {
            assertEquals(ForeignCrash.Outcome.CONTAINED, ForeignCrash.decide(v, false, g, i));
        }
        assertEquals(ForeignCrash.Outcome.TOO_MANY, ForeignCrash.decide(v, false, g, 10));
        assertEquals(5, g.total());
        // crashes that are not foreign, on the main thread or Errors do not use up the guard
        ForeignCrash.Guard fresh = new ForeignCrash.Guard();
        ForeignCrash.decide(v, true, fresh, 0);
        ForeignCrash.decide(ForeignCrash.classify(stack(new RuntimeException("x"), "com.asoft.ios.A.run")), false, fresh, 0);
        assertEquals(0, fresh.total());
    }

    @Test
    public void aRepeatedCrashGetsNoSecondRecord() {
        ForeignCrash.Guard g = new ForeignCrash.Guard();
        String sig = ForeignCrash.classify(a365()).signature;
        assertTrue(g.first(sig));
        assertFalse(g.first(sig));
        assertTrue(g.first("java.lang.IllegalStateException@com.zte.gameassist.app.Other.run"));
    }

    // -- the texts

    @Test
    public void theRecordSaysThatNotTheAppsCodeCrashedAndNamesIt() {
        Throwable e = a365();
        ForeignCrash.Verdict v = ForeignCrash.classify(e);
        String what = ForeignCrash.what(v, "the iOS 26 setup was running (First boot of iOS)", e);
        assertTrue(what, what.startsWith("Code that is not the app's (com.zte.gameassist) crashed inside the app while the iOS 26 setup was running"));
        assertTrue(what, what.contains("NullPointerException: Attempt to invoke virtual method"));
        assertFalse(what, what.startsWith("The app crashed"));
        assertEquals("Code that is not the app's (com.zte.gameassist) crashed inside the app: IllegalStateException",
                ForeignCrash.what(v, null, new IllegalStateException()));
        assertEquals("Code that is not the app's (com.zte.gameassist) crashed inside the app: IllegalStateException",
                ForeignCrash.what(v, "  ", new IllegalStateException()));
    }

    @Test
    public void everyOutcomeSaysWhatBecameOfTheApp() {
        assertTrue(ForeignCrash.outcome(ForeignCrash.Outcome.CONTAINED, "GameActivityStub").contains("only the thread \"GameActivityStub\" ended"));
        assertTrue(ForeignCrash.outcome(ForeignCrash.Outcome.CONTAINED, "t").contains("went on"));
        assertTrue(ForeignCrash.outcome(ForeignCrash.Outcome.MAIN_THREAD, "main").contains("main thread"));
        assertTrue(ForeignCrash.outcome(ForeignCrash.Outcome.ERROR, "t").contains("Error"));
        assertTrue(ForeignCrash.outcome(ForeignCrash.Outcome.TOO_MANY, "t").contains("more than 5 such crashes within 60 s"));
        assertNotNull(ForeignCrash.reason(ForeignCrash.Outcome.CONTAINED));
        assertTrue(ForeignCrash.reason(ForeignCrash.Outcome.CONTAINED).contains("ended that thread only"));
        assertFalse(ForeignCrash.reason(ForeignCrash.Outcome.MAIN_THREAD).contains("ended that thread only"));
    }
}

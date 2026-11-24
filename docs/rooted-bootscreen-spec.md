<!-- The description the boot screen (RootedBootFrame, RootedBootScreen) was written from, as its author got it and as
     it stood after the review (2026-11-23). Paths in it are those of the working folder: `../spec/rooted-session-spec.md`
     is `docs/rooted-session-spec.md` here; `RULES.md` (the rule sheet of the authors) and the `java3/` folders are not
     in the repository. See ROOTED-MODE-CREDITS.md, section 1, "Java files". -->

# The boot screen of the rooted mode, written anew (clean-room author JC)

You write two Java classes and one JUnit test class from this file. `../RULES.md` applies in what it says about the one
source, the hard limits and the notes file (its shell rules do not concern you): open nothing outside
`D:\asoft-android\tmp-rooted-k0\cleanroom\`, use no network at all (everything you need is in this file), and never look
for other implementations of a boot screen like this one: they exist elsewhere, in this project and in others, and you
must not see them. Inside the clean room you read only: this file, `../RULES.md`, `java3/given/`, `java3/lib/`, and, if
you want the background, sections R-6.24, R-7.14, R-8.2, R-8.3 and R-8.4 of `../spec/rooted-session-spec.md`. Do not
read `../java2/`, the `NOTES-*`, `REVIEW*` or `FIX*` files, or `../scripts/`.

| What | Where |
|---|---|
| Sources | `java3/main/com/asoft/ios/RootedBootFrame.java`, `java3/main/com/asoft/ios/RootedBootScreen.java` |
| Test | `java3/test/com/asoft/ios/RootedBootFrameTest.java` |
| Given (read it, call it, do not change it) | `java3/given/com/asoft/ios/RootedBootStage.java` |
| Class output | `java3/out/` (JDK build), `java3/out-android/` (the Android check) |
| Your notes | `../NOTES-JC.md` |

## What it is

The app's rooted mode runs iOS on the phone's own kernel. To do that a root script stops Android's framework (the
window manager, the apps: the screen would go dark), starts the engine, and a display helper later shows iOS's picture.
Between "Android's windows are gone" and "iOS draws" the user must not look at a black panel without a word. The boot
screen fills that gap: a root process of its own that draws the project's logo, one line saying how far iOS's boot has
got, and how to get back to Android. It needs only the display compositor (surfaceflinger), not the framework.
The same program is the return's screen: from the start of the way back until the return restarts the display, the
panel shows "Returning to Android" and the return's step instead of a dark panel.

The root script starts it like this (fixed, the script exists):

    CLASSPATH=<apk> app_process /system/bin com.asoft.ios.RootedBootScreen <apk> <stage> <seconds> [alone|back]

`<apk>` is the app's own APK (the class and the logo are in it), `<stage>` the root-only folder of the session's files,
`<seconds>` the longest time it may stay. With the fourth word `alone` it is a development helper: no session exists, it
walks through the stages by the clock and ends at the bound. With the fourth word `back` it is the return's screen
(R-7.14a): it follows the step lines the return writes to `<stage>/return.log` and leaves only at its own stop mark
(`control/backscreen.stop`), when killed, or at the bound. Standard error goes to a log file that the script and the
app read; the return script ends the process by its command line (`RootedBootScreen`) and by the stop mark below.

It is optional by design: whatever fails here ends this process and nothing else. The session neither waits for it nor
reads anything from it. It reads three files of the stage and writes nothing but its log lines.

## Rules for the code
- Package `com.asoft.ios`. Java 17 language level. No libraries. Plain, boring Java; no cleverness.
- `RootedBootFrame`: `final class`, package-private, PURE (no `android.*` at all, no clock, no threads): everything
  that can be decided without a phone lives here and is tested. `RootedBootScreen`: `public final class` with a
  private constructor and `public static void main(String[])`: the Android part, as thin as it can be.
- The names of the classes and of the members listed under "Fixed members" are fixed (the script, the app and other
  code use them). Everything else is yours to name and design.
- Texts given in quotes are fixed, character for character. Where this file says "wording is yours", write a short
  plain sentence.
- The app is compiled against Android's class library and runs from Android 10 (API 29) on: sources and the test must
  pass "the Android check" below, and of what compiles there use only what Android 10 already has (nothing added to
  `java.*` after Java 8 unless you know Android 10 has it; for example no `Files.readString`, no `List.of`, no
  `String.repeat`, no `InputStream.readAllBytes`).
- Public Android API is called directly (imports, no reflection). What is not public API is reached by reflection,
  each such call in a place where its failure becomes one log line and the fallback this file names.
- Never throw out of a `RootedBootFrame` method for bad input (missing files, null, odd numbers). In
  `RootedBootScreen` anything may throw: `main` catches everything (below).
- Comments say why, for a reader who has never seen the phone. No comment mentions other projects' code.
- Locale: this PC runs a Turkish locale; no `toLowerCase()` / `toUpperCase()` / `String.format` without `Locale.ROOT`.

## Build and test (from `java3/`, in Git Bash)
```
JDK="/c/Program Files/Eclipse Adoptium/jdk-17.0.14.7-hotspot/bin"
CP="lib/junit.jar;lib/hamcrest.jar;lib/android.jar"
"$JDK/javac" --release 17 -encoding UTF-8 -cp "$CP" -d out $(find given -name '*.java')
"$JDK/javac" --release 17 -encoding UTF-8 -Xlint:all -Werror -cp "out;$CP" -d out $(find main test -name '*.java')
"$JDK/java" -cp "out;$CP" org.junit.runner.JUnitCore com.asoft.ios.RootedBootFrameTest
# the Android check (compile only; it must give no error)
JBR="/c/Program Files/Android/Android Studio/jbr/bin"
"$JBR/javac" --system lib/android-system -source 17 -target 17 -encoding UTF-8 -Xlint:-options \
  -cp "$CP" -d out-android $(find given main test -name '*.java')
```
Use relative class paths as shown (a `/c/...` path inside a `;`-joined class path is not converted). `lib/android.jar`
is the SDK's stub jar: its methods throw when called, so `RootedBootScreen` cannot be run on this PC and has no test;
it must compile, and it must be simple enough to be checked by reading. The test class must not touch `android.*`.

---

## 1. `RootedBootFrame` (pure)

Fixed members:
```java
final class RootedBootFrame {
    static final String HINT = "To go back to Android, press both volume keys together for 3 seconds.";
    static final String TITLE = "iOS 27";
    static final String TITLE_BACK = "Returning to Android";
    static final String LOGO_ENTRY = "assets/rooted/bootlogo.webp";

    /** The command line. Immutable. */
    static final class Order {
        final String apk, stage;
        final long boundSeconds;
        final boolean alone;
        final boolean back;     // the return's screen
    }
    static Order order(String[] args);                       // null when it cannot be used
    static int returnStep(String line);                      // the step of a step line of the return's log, else 0
    static String returnCaption(int step);

    static long take(java.io.File file, long from, java.util.List<String> into);
    static String end(java.io.File file);
    static String word(java.io.File file);

    /** What one picture shows. Immutable. */
    static final class Picture {
        final String title;     // TITLE or TITLE_BACK
        final String line;      // "" = none
        final boolean warn;     // the line is in the warning colour
        final int bar;          // 0 = no bar; 1 to RootedBootStage.TOP = that many parts of TOP are filled
        final long seconds;     // seconds since the start
        final boolean hint;     // the way-back hint (HINT) is drawn
        String key();           // two pictures with equal keys look the same
    }

    /** Follows one run. One per run, used from one thread. */
    static final class Watch {
        Watch(long startMs);                       // a session is watched
        Watch(long startMs, long boundMs);         // "alone": the stages by the clock
        static Watch forReturn(long startMs);      // the return's screen
        void lines(java.util.List<String> newLogLines);
        void look(long nowMs, String stateWord, String displayLogEnd, boolean ready);
        boolean panelIsNative();
        String leave(long nowMs);                  // null = stay; else why it leaves
        Picture picture(long nowMs);
    }

    /** Measures a text; the screen gives a real one, a test a simple one. */
    interface Ruler { float width(String text); }
    static java.util.List<String> fold(String text, float maxWidth, int maxLines, Ruler ruler);
    static float unit(int width, int height);
}
```

### 1.1 `order(args)`
1. `args` null or fewer than two words, or the first or second word null or empty: null.
2. `apk` is the first word, `stage` the second.
3. `boundSeconds`: the third word as a decimal number, held between 10 and 7200; no third word or not a number: 1800.
   A number here is 1 to 18 ASCII digits and nothing else (a sign, a space, other digits, more digits: not a number).
4. `alone`: there is a fourth word and it is exactly `alone`.
5. `back`: there is a fourth word and it is exactly `back`.

### 1.2 Reading the stage's files
`take(file, from, into)` gives the lines that were added to a growing log since position `from` and returns the
position to go on from.
1. The file cannot be read, or its length equals `from`: nothing is added, `from` is returned. `from` below 0 is 0.
2. The length is below `from` (the log was started again): reading starts at 0.
3. One call reads at most 1 MiB (1,048,576 bytes), starting at the start position.
4. Only whole lines are given. The piece read is cut after its last `\n`: the lines before it are added (each without
   its `\n`; a `\r` at a line's end is left alone, the reader of the lines removes it), and the position after that
   `\n` is returned. The rest (an unfinished line) is read again by the next call.
5. A piece with no `\n` in it: when it is a full 1 MiB it is dropped and the position after it is returned (that is
   no log line; what follows of that line comes later as a line of its own, which its reader does not know and
   ignores); otherwise nothing is added and the start position is returned.
6. Bytes are UTF-8 (a broken sequence becomes the replacement character); NUL characters are removed from the lines.
7. `into` null: the position is still worked out and returned.

`end(file)`: the last 131,072 bytes of the file (all of it when shorter) as UTF-8 text; "" when it cannot be read.

`word(file)`: at most the first 4096 bytes as UTF-8 text, trimmed; "" when it cannot be read.

### 1.3 `Watch`: what the run has seen
The given class does the reading of the engine's log: `RootedBootStage.follow(lines, stageSoFar)` returns a `Reading`
(stage, `bootBegan`, `panic`, `cause`, `exitCode`, `lastFault`, and `howEnded()`: one line, "" while nothing ended).
`follow` carries only the stage from call to call; the texts of earlier calls are this class's to keep.
`RootedBootStage.Reading` has a no-argument constructor and assignable fields.

A watched session (`Watch(startMs)`):
1. `lines(newLogLines)`: `follow` them with the stage so far; the stage becomes the reading's. When the reading says
   `bootBegan`: every kept text is forgotten first (a new boot). Then: a panic text is kept when none is kept yet; a
   cause, an exit code and a last fault each replace what is kept when they are not empty. Null or empty list: nothing.
2. The ending text is `howEnded()` of a `Reading` that holds the kept texts (do not write that rule a second time).
3. `look(nowMs, stateWord, displayLogEnd, ready)`:
   - "back" is true from the first look whose `stateWord` is exactly `returning`, `returned` or `failed`, and stays
     true; the time of that first look is remembered;
   - when `ready` is true for the first time, that time is remembered (iOS draws). The engine writes
     `session/ready` at the first frame iOS's compositor shows of its own; before it the display helper shows the
     guest's console frame, which is black, and this screen stays over it;
   - `panelIsNative()` is true from the first look whose `displayLogEnd` contains
     `oneios-display: display projection set to the active mode`, and stays true.
   Null words are "".
4. `leave(nowMs)`: `iOS draws` when more than 1500 ms have passed since iOS was first seen drawing; else
   `back in Android` when more than 20,000 ms have passed since "back" was first seen; else null.
5. `picture(nowMs)`: title `TITLE_BACK` when back, else `TITLE`. Line: when back, the ending text (it may be "");
   otherwise the ending text when there is one, else `RootedBootStage.caption(stage)`. `warn`: back, or there is an
   ending text. `bar`: 0 when back, else the stage. `seconds`: `(nowMs - startMs) / 1000`, at least 0. `hint`:
   not back.

The return's screen (`Watch.forReturn(startMs)`): `lines` takes lines of the return's log; the step is the largest
`returnStep` of all lines taken so far (it never goes down; 0 before the first step line). `look` does nothing,
`panelIsNative()` is false, `leave` is always null. `picture(nowMs)`: title `TITLE_BACK`, line
`returnCaption(step)`, `warn` false, `bar` the smaller of `RootedBootStage.TOP` and twice the larger of 1 and the
step, `seconds` as in rule 5, `hint` false.

`returnStep(line)`: the return writes each step as `=== [<n>/5] <title> ===`, with its time in front. When the line
has `=== [` and right after it a digit 1 to 9 followed by `/5] `, that digit; else 0 (also for null).
`returnCaption(step)`, fixed texts: 0 and 1 `Ending iOS`; 2 `Making sure nothing of iOS is left running`;
3 `Starting Android's display again`; anything higher `Starting Android`.

Alone (`Watch(startMs, boundMs)`): `lines` and `look` do nothing, `panelIsNative()` is false, `leave` is always null.
`picture(nowMs)` takes `RootedBootStage.sample(nowMs - startMs, boundMs)`: its `stage` is the stage, its `notice` the
ending text, its `goingBack` is "back"; then rule 5.

`Picture.key()`: a text made of the title, the line, `warn`, `hint`, the bar and `seconds / 5` (so a picture is drawn again
every 5 s at least while a bar is shown), in a form where different pictures cannot give the same key.

### 1.4 `fold` and `unit`
`fold(text, maxWidth, maxLines, ruler)`: the text as lines of whole words.
1. Words are what stands between spaces; empty words are dropped. Null or empty text, or `maxLines` below 1: no lines.
2. Greedy: a word joins the current line (with one space) when the joined line is not wider than `maxWidth`; else it
   starts a new line. A single word wider than `maxWidth` stands alone on its line, not broken.
3. More lines than `maxLines`: only the first `maxLines` are kept, and the last kept one gets `…` (U+2026) at its end
   (it may then be a little wider than `maxWidth`: accepted).
4. The list is a new list each time.
5. A null ruler counts characters. A ruler that throws, or gives a value that is not a number, is taken as "fits"
   (width 0): nothing is thrown.

`unit(width, height)`: the smaller of the two, divided by 360 (as `float`); below 1 pixel sizes it is still that value
(no clamp). The whole drawing is laid out in these units, so it looks the same on every panel.

### Tests (`RootedBootFrameTest`)
`order`: every rule (no words, one word, bounds 9 / 10 / 7200 / 7201 / `abc` / missing, `alone` and another fourth
word). `take` with real temporary files: growth in several steps, an unfinished last line that is finished later, a
file that became shorter, an empty and a missing file, NUL characters, a multi-byte character, a `\r\n` line, more
than 1 MiB in one go (several calls give everything, nothing twice, nothing lost), 1 MiB without a line end, `into`
null. `end` and `word`: short, long, missing. `Watch`: a boot stage by stage (use real-looking engine lines: read
`RootedBootStage` for the markers it knows), an ending whose parts arrive in different calls (a panic first, an exit
code two calls later: the picture names the panic), a second boot forgetting the texts, each state word, the two
`leave` rules at their edges (1500 / 1501 ms, 20,000 / 20,001 ms), `panelIsNative`, every branch of `picture`,
the alone mode at the start, in the middle, at the notice and at the going back; `key()` equal and different; the
return's screen (`returnStep` for good and bad lines, the steps in order and a lower one later, that nothing else
moves it and it never leaves); `hint` in each mode.
`fold`: one line, several, a too-long word, the ellipsis, empty and null, a ruler that counts characters. `unit`.
Temporary files are made with `java.io.File.createTempFile` and deleted by the test.

---

## 2. `RootedBootScreen` (the Android part)

Fixed members: `public final class RootedBootScreen` with `public static void main(String[] args)`.

### 2.1 `main`
1. Everything runs inside one try block. Whatever is thrown (`Throwable`): the log line `ended: <its toString()>`,
   then its stack trace on standard error. For a failure that reflection wrapped (`InvocationTargetException` with a
   cause) the line names the cause.
2. In every case, at the very end, in a `finally` that nothing can skip (not even a failure while logging): flush
   standard error and call `System.exit(0)`. (The process has threads of the
   Android runtime that would keep it alive; and its exit code must never look like a failure of the session.)
3. Log lines go to standard error, each as `rooted-bootscreen: <text>`. Fixed texts (the app reads some of them):
   - `needs root, the apk and the stage folder` (the order is null, or `android.os.Process.myUid()` is not 0; then it
     ends)
   - `alone: the stages by the clock for <boundSeconds> s` (alone mode, at the start)
   - `back: the return's screen, following return.log` (the return's screen, at the start)
   - `layer up, <width>x<height>` (after the layer is shown and the size is known)
   - `first frame after <ms> ms` (after the first picture was posted; ms since the start)
   - `leaving: <reason of Watch.leave>`
   - `layer removed` (right after the layer was dropped, in every run that got as far as the layer)
   - other lines (a missing logo, a fallback taken): wording is yours.

### 2.2 The platform, as facts
What exists on the phones this runs on (Android 14 to 16). Marked *public* = public API, call it directly. Marked
*hidden* = not in the SDK, reach it by reflection; its absence must not end the run unless said so.

- A process started by `app_process` is not an app: the runtime's restriction on non-SDK members is not applied to
  it (the platform's own shell commands work the same way), so reflection reaches the *hidden* members below and no
  exemption call is needed.
- The clock is `android.os.SystemClock.elapsedRealtime()` (*public*).
- A layer: `new android.view.SurfaceControl.Builder()` (*public*), `setName(String)` (*public*), then the *hidden*
  method `setBLASTLayer()` of the builder (no arguments; it makes the layer one that takes buffers from a
  `BLASTBufferQueue`; without it nothing can be drawn: a failure here ends the run), then `build()` (*public*).
  The layer's name: `ASoftware iOS boot screen`.
- Changes to layers go through `new android.view.SurfaceControl.Transaction()` (*public*): `setLayer(layer, z)`
  (*public*), `setVisibility(layer, true)` (*public*), `apply()` (*public*). The *hidden* method
  `setLayerStack(SurfaceControl, int)` puts a layer that has no parent onto a display: stack 0 is the built-in
  panel. When that method is missing: one log line, and go on (the layer may then not be seen).
- The z order: the display helper that shows iOS puts its layer at `Integer.MAX_VALUE - 1`. This layer is over it
  and over everything of Android: `Integer.MAX_VALUE`. So iOS's black console frame stays hidden until the screen
  leaves at the ready sign, and on the way back the return's screen covers the panel while the guest and the display
  helper are ended. (Until 2026-11-24 it was `Integer.MAX_VALUE - 1000`, under the helper: it left at the helper's
  first frame, which is the console's black, and the user saw a dark panel for most of the boot.)
- Dropping the layer: `reparent(layer, null)` (*public*) and `apply()`, then `layer.release()` (*public*).
- Buffers: the *hidden* class `android.graphics.BLASTBufferQueue`. Its constructor is
  `(String name, SurfaceControl layer, int width, int height, int format)`; on some versions only
  `(String name, boolean updateDestinationFrame)` exists, used with `false` and followed by the method
  `update(SurfaceControl layer, int width, int height, int format)`. `update(...)` with the same four arguments is
  also how a new size is given later. `createSurface()` returns an `android.view.Surface`. `destroy()` at the end.
  The format is `android.graphics.PixelFormat.RGBA_8888` (*public*). The queue's name:
  `ASoftware iOS boot screen buffers`. No queue or no surface: the run ends.
- Drawing: `Surface.lockCanvas(null)` gives a software `android.graphics.Canvas`, `unlockCanvasAndPost(canvas)`
  shows it (*public*); `Surface.release()` at the end (*public*).
- Fonts: a process started by `app_process` has not loaded the system's fonts. The *hidden* static method
  `android.graphics.Typeface.loadPreinstalledSystemFontMap()` (no arguments) loads them. Missing: one log line, the
  default typeface is used.
- The panel's size, two ways:
  (a) the logical size (what Android's windows use; it follows rotation and the resolution setting): the *hidden*
      class `android.hardware.display.DisplayManagerGlobal`, static `getInstance()`, then
      `getDisplayInfo(int displayId)` with 0; the object it returns has the int fields `logicalWidth` and
      `logicalHeight`. It needs Android's display service, which the session is about to stop: it can fail or
      return null at any time.
  (b) the active mode of the first physical display (the panel's own pixels): the *hidden* static methods
      `android.view.SurfaceControl.getPhysicalDisplayIds()` (returns `long[]`) and
      `android.view.SurfaceControl.getDynamicDisplayInfo(long displayId)`; the object it returns has the int field
      `activeDisplayModeId` and the array field `supportedDisplayModes`, whose elements have the int fields `id`,
      `width` and `height`. The active mode is the element whose `id` equals `activeDisplayModeId`. On some
      versions one of these does not exist or the list is empty: then (b) has no answer.
- The logo: the APK is a zip file; its entry `RootedBootFrame.LOGO_ENTRY` is an image that
  `android.graphics.BitmapFactory.decodeStream` reads (*public*). Missing or unreadable: no logo, one log line.

### 2.3 The run
1. The order, the uid check, the alone line (2.1).
2. The logo. The layer: build, z, stack, visible, apply.
3. The first size: (a); when (a) has no answer, (b); when neither has one, the run ends (nothing can be drawn
   without a size). An answer with a width or a height below 1 is no answer, here and in the loop. Then the log line
   `layer up, <w>x<h>`.
4. The queue and the surface with that size. The fonts.
5. A `RootedBootFrame.Watch` (alone, the return's screen with `back`, else a watched session) started at the
   clock's value taken at the very start of the run.
6. The loop, one round every 250 ms, until one of: the clock has passed the start plus the bound; not alone and the
   stop mark exists (`<stage>/control/backscreen.stop` with `back`, else `<stage>/control/bootscreen.stop`);
   `Watch.leave` gives a reason (log it). In each round:
   - not alone: `take` into `Watch.lines` from `<stage>/return.log` with `back` (the position starts at its length
     at the start of the run: only what the return writes from then on), else from `<stage>/session/xnuhost.log`
     (from 0); the position is kept between rounds;
     `Watch.look` with `word(<stage>/control/state)`, `end(<stage>/control/display.log)` and whether
     `<stage>/session/ready` exists;
   - the size: when `Watch.panelIsNative()`, (b), and when (b) has no answer, (a); otherwise (a). No answer at
     all: the last size stays (never an error inside the loop). A size that changed is given to the queue with
     `update`, and the picture is drawn again; when that `update` fails the old size stays in use and it is tried
     again in the next round (logged once). Of the lines about a changed size at most 10 are logged in a run;
   - the picture is drawn when its key or the size differs from what was drawn last; after the first posted
     picture the line `first frame after <ms> ms`. A draw that fails (the canvas cannot be locked or posted) is
     logged once and tried again in the next round; after 20 failed draws in a row the run ends with one line.
7. At the end, whatever happened after the layer was built (a `finally`), in this order and each on its own so that
   one failure does not skip the others: drop the layer and log `layer removed` (first, so that the black layer
   leaves the panel even when the rest hangs); release the surface; destroy the queue. A queue that was made but
   could not be given its size (the short constructor's `update` failed) is destroyed as well.

### 2.4 The picture
All sizes are in units `u = RootedBootFrame.unit(w, h)`; text is centred on the panel's middle, anti-aliased; the
logo is drawn filtered.
- Background: black (`#000000`), the whole panel.
- Logo (when there is one): a square of edge `min(0.8 * w, 300u)`, centred horizontally, its centre at `0.36 * h`.
- Title: bold, `26u`, white, its baseline `30u` under the logo square's bottom edge (the square's place counts also
  when there is no logo).
- Bar (when `bar > 0`): `190u` wide, `max(2, 2.5u)` high, its top `26u` under the title's baseline, with fully
  rounded ends; the track in `#24262B`, over it from the left the filled part in `#E6E8EC`, as wide as
  `bar / RootedBootStage.TOP` of the track.
- Line (when not ""): regular, `16.5u`, `#B8BCC4`, or `#FFB454` when `warn`; folded with `fold` to at most 3 lines
  of width `w - 48u`; the first baseline `32u` under the bar's bottom (under the title's baseline when there is no
  bar), `23u` from line to line.
- Seconds (when `bar > 0` and `seconds > 0`): the text `<seconds> s`, `12u`, `#666B73`, its baseline `22u` under
  the last line's baseline (under the place of the first line when there is no line).
- Hint: `RootedBootFrame.HINT`, regular, `14u`, `#8A8F98`, folded to at most 2 lines of width `w - 56u`, the last
  line's baseline `56u` above the panel's bottom, `21u` from line to line. Drawn when `picture.hint`.
The `Ruler` for `fold` is the paint's own text measure at the size the text is drawn with.

---

## Final message
What you wrote (files, line counts), the result of the JDK build, of the test (the JUnit summary line) and of the
Android check, every choice you made where this file was silent (also in `../NOTES-JC.md`), and anything here you
found unclear, contradictory or doubtful about the platform.

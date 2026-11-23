<!-- The description the seven classes RootedShell, RootedGrant, RootDetect, RootedDevice, RootedReply, RootedBootStage and
     RootedLogs were written from, as their authors got it and as it stood after the reviews (2026-11-23). Paths in it
     are those of the working folder: `../spec/rooted-session-spec.md` is `docs/rooted-session-spec.md` here; `RULES.md`
     (the rule sheet of the authors: read nothing but this file and the specification) and the `java2/` folders are
     not in the repository. See ROOTED-MODE-CREDITS.md, section 1, "Java files". -->

# Java side, second part: seven small classes written anew (clean-room authors JA and JB)

You write Java classes and their JUnit tests from this file and from the specification `../spec/rooted-session-spec.md`
(the sections named below). `../RULES.md` applies: above all, open nothing outside
`D:\asoft-android\tmp-rooted-k0\cleanroom\`; earlier implementations of these classes exist elsewhere (in Java and in
another language) and you must never look at them or look for them. The shell rules of RULES.md do not concern you;
its "one source", "hard limits" and notes-file rules do.

Two authors work at the same time, each in its own folders:

| Author | Classes | Sources | Tests | Class output | Notes file |
|---|---|---|---|---|---|
| JA | `RootedShell`, `RootedGrant`, `RootDetect`, `RootedDevice` | `java2/a/main/com/asoft/ios/` | `java2/a/test/com/asoft/ios/` | `java2/a/out/` | `../NOTES-JA.md` |
| JB | `RootedReply`, `RootedLogs`, `RootedBootStage` | `java2/b/main/com/asoft/ios/` | `java2/b/test/com/asoft/ios/` | `java2/b/out/` | `../NOTES-JB.md` |

Do not read or write the other author's folders.

## Rules for the code
- Package `com.asoft.ios`. Java 17 language level. No libraries; tests use JUnit 4.13 only. Android classes are used
  only where this file says so (`lib/android.jar` is on the class path for compiling; its methods do nothing in a test).
- The app is compiled against Android's class library, not the JDK's, and runs from Android 10 (API 29) on: a `java.*`
  class or method that Android does not have (for example `ProcessHandle`, `Process.toHandle()`, `Process.pid()`,
  `ProcessBuilder.Redirect.DISCARD`) does not compile in the app. Sources AND tests must also compile with the second
  command line under "Build and test", which uses Android's `java.*` (`lib/android-system`). Of what compiles there,
  use only what Android 10 already has (nothing added to `java.*` after Java 8 unless you know Android 10 has it).
- Each class: `final class`, package-private, with a class comment that says what it is, whether it is pure, and which
  test covers it. Plain, boring Java. No reflection. A regular expression only where it is short and obvious.
- The names of the classes and of the members listed under "The app calls" are fixed (other code is written against
  them at the same time). Everything else (private members, helper types, constants) is yours to name and design.
- Texts for the screen that are given in quotes here are fixed, character for character. Where this file says
  "wording is yours", write a short plain sentence.
- These classes sit between the app and a root shell. Be strict: what does not have its shape is ignored or reported,
  never repaired silently; never throw for bad input from the other side.
- Tests: one test class per class (`<Class>Test`), covering every rule and every limit stated here, the edges
  (empty, null where a null can arrive, too long, wrong shape), and for `RootedShell` and `RootedGrant.ask` real
  processes. A test that needs a POSIX `sh` checks first that `sh -c "echo ok"` works and is skipped otherwise
  (`org.junit.Assume`). Tests must pass on Windows (Git's `sh` on PATH) and on Linux, and must not depend on the
  locale (this PC runs a Turkish locale: no `toLowerCase()` / `toUpperCase()` without `Locale.ROOT`).

## Build and test (from `java2/`, in Git Bash)
```
JDK="/c/Program Files/Eclipse Adoptium/jdk-17.0.14.7-hotspot/bin"
# author JA
"$JDK/javac" --release 17 -encoding UTF-8 -Xlint:all -Werror -cp "lib/junit.jar;lib/hamcrest.jar;lib/android.jar" \
  -d a/out $(find a/main a/test -name '*.java')
"$JDK/java" -cp "a/out;lib/junit.jar;lib/hamcrest.jar;lib/android.jar" org.junit.runner.JUnitCore \
  com.asoft.ios.RootedShellTest com.asoft.ios.RootedGrantTest com.asoft.ios.RootDetectTest com.asoft.ios.RootedDeviceTest
# author JB (the two given classes are compiled first, without lint)
"$JDK/javac" --release 17 -encoding UTF-8 -d b/out $(find given -name '*.java')
"$JDK/javac" --release 17 -encoding UTF-8 -Xlint:all -Werror -cp "b/out;lib/junit.jar;lib/hamcrest.jar" \
  -d b/out $(find b/main b/test -name '*.java')
"$JDK/java" -cp "b/out;lib/junit.jar;lib/hamcrest.jar" org.junit.runner.JUnitCore \
  com.asoft.ios.RootedReplyTest com.asoft.ios.RootedLogsTest com.asoft.ios.RootedBootStageTest
```
The Android check (compile only, both authors; it must give no error; warnings about `-source`/system modules do not
count):
```
JBR="/c/Program Files/Android/Android Studio/jbr/bin"
mkdir -p a/out-android     # author JB: b/out-android, and add given/ to the sources
"$JBR/javac" --system lib/android-system -source 17 -target 17 -encoding UTF-8 -Xlint:-options \
  -cp "lib/junit.jar;lib/hamcrest.jar;lib/android.jar" -d a/out-android $(find a/main a/test -name '*.java')
```
Run them in the foreground. Leave no background process behind (a test that starts a process ends it; where the
platform does not let a test end a shell's child, the child is one that ends by itself within a few seconds).

---

# Author JA

## 1. `RootedShell`: one command as root, fed and read while it runs
The app runs every verb of its root script as one process: `su -c <command text>`. Some verbs take a file on standard
input (the script itself, or a file to stage), all answer on standard output line by line, and a few run for minutes.
This class is that one process. It blocks until the process has ended; the app calls it off the main thread.

The app calls:
```java
final class RootedShell {
    /** Supplies what goes to the command's standard input. */
    interface Source { void pour(java.io.OutputStream sink) throws java.io.IOException; }

    /** How one run ended. Immutable. */
    static final class Outcome {
        final Integer exit;     // the command's exit code; null when it never started, was stopped, or was cut off
        final String errors;    // the end of what the command wrote to standard error ("" when nothing)
        final boolean stopped;  // stop() was called
        final boolean cutOff;   // this class ended the process: a limit passed, or the source failed
        final String fault;     // it could not be started, or the source failed (one line); null otherwise
        final long sent;        // bytes written to standard input
    }

    RootedShell(String commandText);                                   // the process is: "su", "-c", commandText
    RootedShell(String commandText, java.util.List<String> prefix);    // the process is: prefix..., commandText
    void stop();                                                       // from any thread, at any time
    Outcome run(Source source, java.util.function.Consumer<String> eachLine,
                java.util.function.LongSupplier quietLimitMs, long wholeLimitMs);
}
```
Rules:
1. `stop()` before `run`: `run` starts nothing and returns `stopped` true, `exit` null, `errors` "", `sent` 0.
   `stop()` during `run`: the process is destroyed forcibly, `run` returns soon after with `stopped` true and `exit`
   null (also when the process had just ended by itself and `run` had not returned yet). `stop()` twice, or after
   `run` has returned, does nothing more. A second `run` on the same object is a programming error:
   `IllegalStateException`. `stop()` never waits for the start of the process (no lock is held across starting it):
   a stop that arrives during the start destroys the process as soon as it exists.
2. The process cannot be started: `fault` is `could not start su: <the exception's message>`, everything else empty.
   A null prefix is the default one (`su`, `-c`).
3. Standard input: `source.pour(sink)` runs on a thread of its own; when it returns the stream is flushed and closed
   (also when `source` is null: closed at once). Every byte that was written counts in `sent`: the sink passes a
   large write on in pieces of at most 4096 bytes and counts each piece that went through.
   - When writing fails because the command closed its end or ended, that is NOT a fault: the command has what it
     needs or has refused, and its answer says which. Pouring stops quietly. This also holds when the source swallows
     that failure and then fails for a reason of its own: the command had closed its input.
   - When the source itself fails (anything thrown that is not such a closed pipe, a `RuntimeException` or an `Error`
     included): `fault` is `<simple class name>: <message>`, `cutOff` is true and the process is destroyed forcibly.
     Root must never take a part of a file for the whole file.
   - The `sink` given to the source must make the two cases distinguishable whatever the source does with the
     exception (the source may wrap or rethrow an `IOException` it got from `sink`).
   - A source that is still inside `pour` when the run ends is interrupted and waited for (rule 7); when it does not
     come back it is left behind as a daemon thread.
   - Once the process has ended by itself, or this class has decided how the run ended, nothing the source does
     afterwards changes the `Outcome`: no fault, no `cutOff`, no destroy, and the exit code stays.
4. Standard output: read as UTF-8 text, line by line; each line (without its line end) goes to `eachLine` in order,
   on the calling thread. A line ends at `\n`; one `\r` directly before it is removed; a `\r` anywhere else is part
   of the line. A line is at most 16384 characters: the rest, up to its line end, is read and dropped. Memory stays
   bounded whatever the command writes; a cut never leaves half of a surrogate pair (it is made one character
   earlier). A last line without a line end is delivered when the output ends, and what was read of it also when
   reading stops under rule 7 or after a cut-off. The calling thread never waits in a read that has no bound
   (rule 9). A null `eachLine` drops the lines.
   - `eachLine` runs on the calling thread and `run` cannot leave it: the bounds of rules 7 and 9 do not include
     the time `eachLine` itself takes. A slow consumer slows the command down; no line is dropped because the
     consumer is slow (the reader keeps a small, fixed number of lines waiting, 64 or fewer).
   - After `stop()` no further line is delivered (lines still waiting are dropped). After a cut-off the lines
     already read are still delivered.
5. Standard error: read on a thread of its own so that it can never block the command; kept are at most the last
   8 KiB or so (when it grows past 8192 characters the oldest 4096 are dropped), each line cut at 500 characters.
   An unfinished last line that was read before the stream ended or was closed is kept too.
6. Limits, looked at every 250 ms from the start until `run` returns (also after the process has ended, as long as
   `run` still reads): "activity" is the moment of the start, of each read of output data (also before its line
   end: steady output without line ends is not silence), of each return of `eachLine` (the time a line's consumer
   takes is not silence) and of each piece written to standard input. When there was no
   activity for more than `quietLimitMs.getAsLong()` (asked each time: the caller may change it during the run; a
   null supplier means no quiet limit) or the run has lasted more than `wholeLimitMs`: destroy the process forcibly,
   `cutOff` true. A limit of 0 or less cuts at the first look. Times are compared without adding to a limit (a limit
   of `Long.MAX_VALUE` never cuts and never overflows).
7. The end. When standard output has ended, wait up to 10 s for the process; still alive: destroy it, `cutOff` true.
   The other way round, when the process has ended by itself and standard output has not ended (something else
   holds the pipe): reading goes on while data keeps coming and while lines that were read still wait for
   `eachLine`; when nothing was read for 2 s (counted from the process's end or from the last data read, whichever
   is later) and no line waits: stop reading. Every line that was read is delivered, `exit` is the exit code,
   `cutOff` stays false.
   Then wait up to 5 s for the input thread and 1 s for the error thread. `exit` is the exit code only when the
   process ended by itself (not stopped, not cut off). No thread of a run outlives `run` by more than those waits
   (the exceptions are rule 3's source and rule 9's readers); all helper threads are daemon threads.
8. An interrupt of the calling thread while the process lives: destroy the process, `cutOff` true, keep the
   interrupt flag set. After the process has ended by itself an interrupt only cuts the remaining waits short: the
   outcome stays, the flag stays set.
9. What "destroy forcibly" can and cannot do. `Process.destroyForcibly()` ends only the process this class started.
   On a phone that is `su`; the root process behind it can be one the app may not signal, and it (or, in a test, a
   child of the shell) can keep the pipes open after the destroy. Android has no way to find descendants: do not
   look for them. Therefore: once this class has destroyed the process (rules 1, 3, 6, 7, 8, 10), `run` returns
   within 2 s plus the waits of rule 7, whether or not standard output or standard error have ended. Before it
   returns it closes its own ends of the three streams (once). A reader that is still blocked then is left behind as a
   daemon thread that holds nothing but its stream; nothing it reads later reaches `eachLine` or the `Outcome`.
   The class comment says this plainly: `stopped` and `cutOff` say what this class did, not that the root command
   is gone.
10. Whatever is thrown anywhere inside `run`: before `run` is left the process is destroyed and the threads are
    released as in rule 9. Anything thrown by `eachLine` or by the quiet-limit supplier: `cutOff` true and `fault`
    `<simple class name>: <message>`; when it was an `Error` thrown by `eachLine`, `run` throws it again after that
    cleanup instead of returning. `run` never throws for what the command does.
11. `fault` is one line: line breaks in it become single spaces, it is cut at 500 characters, and a class with an
    empty simple name is named by its full name.

Tests (real processes through `new RootedShell(text, Arrays.asList("sh", "-c"))`): output lines in order and the exit
code; a source whose bytes the command reads back (`cat`), with `sent`; a command that closes its input early while
the source still writes much (no fault, the answer arrives); a source that throws (fault, cut off, process gone); a
silent command against a small quiet limit; a talking command against a small whole limit; `stop()` from another
thread; `stop()` before `run`; `stop()` twice and after `run`; `run` twice; a prefix that does not exist (fault of
rule 2, with the message after the fixed words); a null prefix is not tested with a real `su`; standard error kept
and cut, with the exact arithmetic (a 1000-character line kept as 500; what is kept after 8192 was passed); a quiet
limit that the caller raises during the run; and the cases the first version missed:
- something else holds the output pipe: after a cut-off (`sleep 6 & echo hi; sleep 6` against a quiet limit of 1 s:
  `run` is back within the bounds of rule 9) and after the process ended by itself (`sleep 5 & echo hi`: the line,
  exit 0, back about 2 s after the end);
- output without line ends (three million characters in one line, then a normal line): one line of 16384
  characters, then the normal line, exit 0; the same amount on standard error while standard output stays quiet,
  then one line: the command is not blocked;
- `eachLine` that throws a `RuntimeException` (fault, cut off) and one that throws an `Error` (thrown again, and the
  process was destroyed);
- limits 0 and negative (cut at the first look) and `Long.MAX_VALUE` (no cut);
- output closed while the process lives on for longer than 10 s (rule 7's first wait);
- a source that blocks in `pour` and never writes (cut by the quiet limit; `run` is back within rule 7's waits);
- slow writes to standard input count as activity; `sent` after a cut-off;
- the two line-end rules of rule 4 (`\r\n`, a lone `\r` inside a line, a last line without a line end).
- from the second review: a slow consumer with a backlog (300 lines from a command that ends at once, a consumer
  that takes 20 ms per line: all 300 delivered in order, exit 0); an unfinished last line while something else
  holds the pipe (`sleep 5 & printf abc`: `abc` is delivered); a source that blocks, and throws when it is
  interrupted, after the command has ended by itself (exit 0, not cut off, no fault); a source that ignores
  interrupts (`run` is back within rule 7's waits); `stop()` while something else holds the pipe, `stop()` and an
  interrupt each with an asserted time bound; a consumer that is slow when `stop()` comes (no line is delivered
  after the one in progress); steady output without line ends against a quiet limit (not cut); the cut at 16384
  with a surrogate pair across it. A test of the 2 s rule may not rely on how fast it returns when the runtime
  itself closes the pipe of an ended process (a desktop JVM on Linux often does): assert the lines, the exit code
  and an upper bound.
Timing: no test depends on a margin below one second (a quiet limit under test starts at 1500 ms or more), every
process test ends its process in a `finally`, and every `sleep` a test starts ends by itself within 15 s.

## 2. `RootedGrant`: asking for root once
When the user enters the rooted mode the app runs `su -c id` once: the only moment a root manager's question may
appear. `id` changes nothing; its output has `uid=<n>(...)` and, with SELinux, `context=<label>`.

The app calls:
```java
final class RootedGrant {
    static final long WAIT_MS = 30_000;
    enum Answer { ALLOWED, REFUSED, NO_SU, NO_ANSWER, FAULT }

    /** What came back. Immutable. */
    static final class Reading {
        final Answer answer;
        final int uid;            // the uid that id printed; -1 when none
        final String seContext;   // the SELinux context that id printed; "" when none
        final String said;        // what the command printed, trimmed, at most 500 characters; or why it could not run
        Reading(Answer answer, int uid, String seContext, String said);   // the app builds one too; a null text is ""
        boolean isRoot();         // answer == ALLOWED
        String line();            // one line for the screen
    }
    static Reading read(String idOutput, int exit);       // pure
    static Reading ask();                                 // su -c id, WAIT_MS
    static Reading ask(String[] command, long waitMs);    // for tests
}
```
Rules:
1. `read`: the uid is the digits after the first `uid=` that starts a word; the context is the non-blank text after
   the first `context=` that starts a word. `ALLOWED` only when the exit code is 0 AND the uid is 0; otherwise
   `REFUSED`. A number that does not fit an `int` is "none". `said` is the output trimmed and cut at 500 characters.
2. `ask`: start the command with standard error joined to standard output and standard input closed at once. Cannot
   be started: `NO_SU`, `said` the exception's message ("" when it has none). No end within `waitMs`: destroy the
   process forcibly, `NO_ANSWER`, `said` = `the root manager gave no answer in <waitMs / 1000> s`. Otherwise `read`
   of the output (UTF-8) and the exit code. Any other failure, an interrupt included (keep the interrupt flag):
   `FAULT`, `said` the message or the exception's simple class name. The output is read on a thread of its own so
   that a talking command cannot block; the process never outlives `ask`, and `ask` is back within `waitMs` plus 2 s
   also when something else keeps the output pipe open (the reader is then left behind as a daemon thread, as in
   section 1 rule 9; `Process.destroyForcibly()` only, no search for descendants).
2a. `said` is one line for every answer: line breaks become single spaces, then it is cut at 500 characters. A
   `Reading` built with a null answer is a `FAULT`.
3. `line()`, fixed texts:
   - `ALLOWED`: `Root is allowed.`, or `Root is allowed (<seContext>).` when the context is not empty
   - `REFUSED`: `Root was not allowed. Tap Allow root and accept the root manager's question.`
   - `NO_SU`: `This phone has no su that this app can run.`
   - `NO_ANSWER`: `The root manager did not answer in <WAIT_MS / 1000> s.`
   - `FAULT`: `Asking for root failed: <said>`

Tests: `read` with real-looking outputs (KernelSU, Magisk, a plain shell user, no uid, uid 0 with exit 1, a huge uid,
`context=` absent, `euid=0` must not count as `uid=`), the 500 cut; `ask` with `sh -c` commands for every answer kind
that can be made (`NO_SU` by a command that does not exist, `NO_ANSWER` by `sleep` and a small wait); every `line()`.

## 3. `RootDetect`: is there root on this phone, without asking for it
Before the user enters the mode, the app only looks: is there an `su` file where an app can see one, and is the app
of a root manager installed. Nothing here runs `su`, so no question appears. (KernelSU hides its `su` from an app it
has not allowed: that is why the manager apps count as well.)

The app calls:
```java
final class RootDetect {
    static final String[] SU_FOLDERS;      // exactly: "/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk"
    static final String[] MANAGER_APPS;    // exactly, in this order (the app's manifest lists the same):
        // "me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra", "app.kitsusu.manager",
        // "com.topjohnwu.magisk", "io.github.vvb2060.magisk", "io.github.huskydg.magisk", "me.bmax.apatch"

    /** What the phone is asked. */
    interface Looker { boolean hasFile(String path); boolean hasApp(String packageName); }

    /** What was seen. Immutable. */
    static final class Found {
        final java.util.List<String> suFiles;       // paths, in the order looked at
        final java.util.List<String> managerApps;   // package names, in the order of MANAGER_APPS
        boolean any();
        String oneLine();
    }
    static Found look(String pathEnv, Looker looker);        // pure
    static Found look(android.content.Context context);      // this phone
}
```
Rules:
1. Folders looked at: those of `pathEnv` (split at `:`; trimmed; trailing slashes removed, but `/` stays `/`; empty
   ones dropped; `pathEnv` may be null), then `SU_FOLDERS`; each folder once, first place kept. In each: `<folder>/su`
   (for `/` that is `/su`).
2. `oneLine()`: nothing seen: `no su, no root manager app`. Otherwise the parts that apply joined by `; `:
   `su at <paths joined by ", ">` and `manager app <names joined by ", ">`.
3. `look(Context)`: `pathEnv` is the environment's `PATH`; a file "is there" when `java.io.File.exists()` says so (a
   `SecurityException` is "no"); an app "is there" when `context.getPackageManager().getPackageInfo(name, 0)` does not
   throw `PackageManager.NameNotFoundException`.
4. `look(pathEnv, null)`: nothing is seen (no throw).

Tests: with a fake `Looker`: the order, each folder once, a PATH with empty parts, trailing slashes, `/`, null and ""
PATH, only an app, only a file, nothing; `oneLine()` for each shape; the two constant lists as given above.

## 4. `RootedDevice`: which phones the mode is offered on
The specification's R-1.7 has the table (the session script checks the same again as root): model prefix, device,
SoC. Here it also carries the phone's name for the screen.

The app calls:
```java
final class RootedDevice {
    /** A phone as its properties say: ro.product.model, ro.product.device, ro.soc.model. Immutable; null reads as "". */
    static final class Phone {
        final String model, device, soc;     // trimmed
        Phone(String model, String device, String soc);
        String describe();                    // "<model> (<device>, <soc>)"; an empty model is "unknown model", an empty device or soc is "?"
    }
    static final String[][] PHONES;   // exactly: {"SM-S928", "e3q", "SM8650", "Galaxy S24 Ultra"}, {"SM-S938", "pa3q", "SM8750", "Galaxy S25 Ultra"}
    static String whyNot(Phone phone);   // null when the mode is offered on it
    static boolean fits(Phone phone);    // whyNot(phone) == null
    static Phone here();                 // this phone, read once
}
```
Rules:
1. A phone fits a row when its model starts with the row's prefix and its device and SoC equal the row's.
2. `whyNot`, fixed texts: the model starts with a row's prefix but device or SoC differ:
   `iOS 27 runs on the <name> (<device of the row>, <SoC of the row>); this <prefix> is <phone's device>, <phone's soc>.`
   No row's prefix matches:
   `Not supported on this phone yet: it is made for the Galaxy S24 Ultra and the Galaxy S25 Ultra, and this is <describe()>.`
3. `here()`: model `android.os.Build.MODEL`, device `android.os.Build.DEVICE`; SoC `android.os.Build.SOC_MODEL` on
   API 31 and later (`Build.VERSION.SDK_INT >= 31`); when that is null, empty or `Build.UNKNOWN`, or on an older
   Android, the output of the command `getprop ro.soc.model` (first 256 bytes, trimmed; "" when it cannot run). Read
   once and kept; safe to call from several threads. A reading whose `getprop` could not run, was interrupted or
   took longer than 5 s is given back but not kept: the next `here()` tries again. The command's standard error is
   read and dropped (or joined to its output and not used), with Android's own classes only.
4. `whyNot(null)` and `fits(null)`: a null phone is a phone with three empty fields.

Tests: both rows fit; a longer model with the prefix fits (`SM-S938B`); right prefix with a wrong device or SoC;
another phone; empty and null fields; `describe()`; the table as given.

---

# Author JB

Given, to compile against and to call (read them; do not change them): `given/com/asoft/ios/RootedLauncher.java`
(`RootedLauncher.validLogId(String)` is the rule for a log id) and `given/com/asoft/ios/RootedStatus.java`
(`RootedStatus.parse(results, rows)` reads, among others, the `session` row).

## 5. `RootedReply`: what one verb answered
The answer format is R-4.2 of the specification, the exit codes R-4.13. This class takes the lines of one answer as
they arrive and holds them apart. It is pure.

The app calls:
```java
final class RootedReply {
    static final int CODE_DONE = 0, CODE_REFUSED = 2, CODE_USAGE = 3, CODE_FAILED = 4;
    final java.util.List<String> steps;        // the texts of the @@STEP lines, in order
    final java.util.List<String> results;      // the rows of the @@RESULT lines, in order
    final java.util.List<String> rows;         // the texts of the "| " data rows, in order
    final java.util.List<String> otherLines;   // every line that is none of the kinds of R-4.2
    String okText, refusedText, failedText;    // the text after the closing tag of that kind; null while none came
    String add(String line);                   // one line; returns the step's text for a @@STEP line, else null
    boolean worked(Integer exit);
    String trouble(Integer exit);
}
```
Rules:
1. A line may still carry its line end (`\r`, `\n`, any number of them at the end): remove it first.
2. Kinds: `@@STEP <text>`; `@@RESULT <row>`; the closing lines `@@OK`, `@@REFUSED`, `@@FAILED`, each alone or followed
   by a space and text (alone: the text is ""); a data row is `|` alone (an empty row) or `| ` and its text. A tag
   must be the whole first word: `@@OKAY`, `@@STEPS x` and `|x` are other lines. `@@STEP` and `@@RESULT` alone are
   that kind with the text "". The text after a tag is trimmed (white space at both ends) and cut at 500 characters;
   a cut never leaves half of a surrogate pair (it is then made one character earlier). A later closing line of the
   same kind replaces the earlier text.
3. Limits: at most 4000 data rows are kept (more are dropped; a data row is not cut); at most 1000 step texts and
   1000 result rows (`add` still returns the text of a step that was not kept); at most 200 other lines, each cut at
   500 characters. The last other line that came is remembered apart, also when it was not kept.
4. `worked(exit)`: `exit` is not null, is `CODE_DONE`, and an `@@OK` line came.
5. `trouble(exit)`: null when it worked. Otherwise the first that applies: a refused line came: its text, or
   `it was refused` when the text is empty; a failed line came: `failed: <failed text>`, or `it failed` when the text
   is empty; for a null exit `it was stopped before it had answered`; else `exit <n>`, followed by
   `: <the last other line that came>` when there is one.

Tests: every kind, the line ends, the look-alikes of rule 2, the limits of rule 3 (4001 rows, 201 other lines, 600
characters), `worked` and each branch of `trouble`, the order of precedence in `trouble`.

## 6. `RootedBootStage`: how far iOS's boot has got
The engine's log lines are R-8.2 of the specification, the display helper's R-8.3. The boot screen shows one line
for the stage the boot has reached, and how it ended when it did. This class reads log lines into that. It is pure.

Stages: 0 = nothing seen yet; 1 to 10 in the order of R-8.2's list (1 = the `session ABI` line, 2 = entering the
kernel, 3 = `Darwin Kernel Version`, 4 = `BSD root: `, 5 = either `OneiOS Data:` line, 6 = `load_init_program`,
7 = `com.apple.xpc.launchd|`, 8 = `backboardd[`, 9 = `SpringBoard[` or `crashed: SpringBoard.`, 10 = the first frame).

The app calls:
```java
final class RootedBootStage {
    static final int TOP = 10;
    static final String SAMPLE_NOTICE = "Sample notice: an ending is shown like this";

    /** What was read. */
    static final class Reading {
        int stage;            // 0, or 1 to TOP
        boolean bootBegan;    // a session ABI line was among the lines (the engine started the guest, again)
        String panic;         // the kernel panic's text; "" = none
        String cause;         // why the engine said it stops; "" = none
        String exitCode;      // the engine's exit code as digits; "" = none
        String lastFault;     // the engine's last error line; "" = none
        String howEnded();    // one line; "" while nothing ended
    }
    static Reading follow(java.util.List<String> newLines, int stageSoFar);
    static boolean helperHasPicture(String displayLogTail, boolean ready);
    static String caption(int stage);

    /** What the boot screen shows when it runs by itself, with no session to read. Immutable. */
    static final class Sample { final int stage; final String notice; final boolean goingBack; }
    static Sample sample(long elapsedMs, long boundMs);
}
```
Rules for `follow`:
1. Each line: every `\r` and `\n` at its end is removed first (the boot screen reads the engine's log
   file itself). Then an optional time stamp at its start, `[`, optional spaces, digits, `.`, exactly three digits, `]`, one
   space, is removed. Then the line is one of: console text (`guest ` and the text; more spaces before the text are
   skipped), an engine information line (`xnuhost I ` and the text), an engine error line (`xnuhost E ` and the
   text), or something else (ignored).
2. Console text: it starts with the marker of stage 3, 4, 5, 6 or 7: that stage. Otherwise, when it is a panic line
   (`panic(cpu <digits> caller 0x<lower-case hex digits>): <text>`, the whole line) and no panic was kept yet: keep
   `<text>`. Independently of both, for every console line: it contains `backboardd[`: stage 8; it contains
   `SpringBoard[` or `crashed: SpringBoard.`: stage 9.
3. Engine information: starts with `xnuhost: session ABI `: the stage becomes 1 (also when it was higher: a boot
   begins again), `bootBegan` true, and panic, cause, exit code and last fault are emptied. Starts with
   `cpu0: entering the kernel at `: stage 2. Starts with `guest ready: first frame`: stage 10. Starts with
   `stopping: `: the cause is the rest, without a tail of the form ` (reason <digits>, code <digits>)` at its end.
   Is exactly `exit <digits>`: the exit code.
4. Engine error: the last fault is its text.
5. Except for rule 3's new boot, a stage only goes up. `follow` starts from `stageSoFar` and from empty texts: only
   the stage is carried between calls, and a caller that passes only the new lines keeps the texts of earlier
   readings itself. The other lines of R-8.2 (the restart line, `sheng-exit`, `[NAME: killed]`, `xnuhost !!`,
   `xnuhost D`) are "something else" of rule 1.
6. `howEnded()`, fixed texts, the first that applies: a panic: `The iOS kernel panicked: <panic>`; a cause:
   `iOS ended: <cause>`, followed by ` (engine exit code <n>)` when there is an exit code; an exit code:
   `The engine ended with exit code <n>`, followed by `: <last fault>` when there is one; else "".

`helperHasPicture(displayLogTail, ready)`: true when the text contains `oneios-display: first frame posted` or
`oneios-display: first frame shown from its own buffer`, or when `ready` is true and it contains
`oneios-display: layer up`.

`caption(stage)`, fixed texts: 1 `Reading the kernel`; 2 `Starting the kernel`; 3 `The kernel is running`;
4 `iOS's system volume is mounted`; 5 `Making iOS's data: the first start takes a few minutes`; 6 `Starting launchd`;
7 `launchd is up`; 8 `The display server (backboardd) is up`; 9 `The home screen (SpringBoard) is starting`;
10 `iOS is running: waiting for its first picture`; anything else `Stopping Android's framework`.

`sample(elapsedMs, boundMs)`: the bound (below 1: taken as 1) is cut into `TOP + 3` equal slots; the elapsed time is
first held between 0 and the bound; slot = elapsed x slots / bound, at most the last slot. Slots 0 to `TOP`: that
stage, notice "", not going back. Slot `TOP + 1`: stage 3 with `SAMPLE_NOTICE`, not going back. The last slot:
stage 0, notice "", going back.

Tests: a whole boot line by line reaching every stage in order; lines out of order (the stage never goes down); a
second boot after stage 9 (back to 1, texts emptied); with and without time stamps (`[    1.234] `, `[12.345] `; a
malformed stamp is not removed); a panic line and a second one (the first stays); cause with and without the tail;
`exit 3` exact and `exit 3 now` (not an exit code); error lines; `backboardd[` and `SpringBoard[` inside a line that
also starts with a stage marker; every branch of `howEnded()`; `helperHasPicture` for all four cases; every caption;
`sample` at the start, in every slot, at and after the bound, with a zero and a negative bound and negative elapsed.

## 7. `RootedLogs`: the logs of the last sessions, as the root script gives them
The `logs` verb is R-4.11 of the specification, `logfile` R-4.12, the session row R-4.4 item 7, the outcome of a
return R-7.40. This class reads those answers (as `RootedReply` holds them: result rows without `@@RESULT `, data
rows without `| `) and has the words for the screen. It is pure.

The app calls:
```java
final class RootedLogs {
    /** One log of a `logs` answer. */
    static final class Log {
        final String id;                         // as R-4.11 lists them
        final long length;                       // bytes
        final long changedSec;                   // epoch seconds
        final java.util.List<String> lastLines;  // its last lines, in order
        String heading();                        // RootedLogs.heading(id)
    }
    static java.util.List<Log> list(java.util.List<String> results, java.util.List<String> rows);
    static boolean saysOpen(java.util.List<String> results);
    static String heading(String id);

    /** One window of a log, a `logfile` answer. */
    static final class Piece {
        final String id;
        final long total;       // the file's size
        final long offset;      // first byte of the first line given
        final long upTo;        // the byte after the last line given
        final java.util.List<String> lines;
    }
    static Piece piece(java.util.List<String> results, java.util.List<String> rows);   // null when the answer has no chunk row
    static String howEnded(java.util.List<String> lines);
    static String returnLine(String kind);
}
```
Rules:
1. `list`: each result row `log <id> <size> <mtime>` whose id is valid (`RootedLauncher.validLogId`) is one log, in
   the order of the rows (a later row with the same id replaces the earlier one in place). A number is one or more
   ASCII digits that fit a `long`; anything else (a sign, a letter, too many digits) reads as 0. Each data row is `<id>`, one space, `<line>`: it is added to that log's last lines; a
   row with no space, or for an id that has no log row, is dropped. Words in a result row are separated by one or
   more spaces; a row with fewer words is ignored.
2. `saysOpen`: whether the answer's `session` row says open, read by `RootedStatus.parse` (do not write its rule a
   second time; look at what `RootedStatus` offers for it).
3. `heading(id)`, fixed texts: `session`: `iOS session (xnuhost)`; `start`: `The start`; `return`: `The return`;
   `display`: `Screen helper`; `feeder`: `Watchdog keeper`; `xnuhost-<n>`: `An earlier session (<n>)`; anything
   else: the id itself.
4. `piece`: the first result row whose first word is `chunk`, read as `chunk <id> <size> <start> <end>` (numbers as
   in rule 1), with a copy of all data rows as its lines. No such row, or that row has fewer than five words or an
   id that is not valid (`RootedLauncher.validLogId`): null. A later `chunk` row is never looked at.
5. `howEnded(lines)`: read the lines with `RootedBootStage.follow(lines, 0)` (author JB writes both: one reader, not
   two). The text is that reading's `howEnded()` when it is not empty; else, when there is a last fault,
   `The engine ended: <last fault>`; else "".
6. `returnLine(kind)`, fixed texts: `inplace`: `Back in Android, in place.`; `reboot`:
   `Back in Android by a restart of the phone.`; `failsafe`: `Back in Android by the fail-safe restart.`; null: "";
   anything else: the word itself.

Tests: a `logs` answer with every id and several earlier sessions; rows for an unknown id; an invalid id; bad
numbers; a repeated id; `saysOpen` for open, none and no row; every heading; `piece` with and without a chunk row;
`howEnded` for a panic, a cause with an exit code, an exit code with an error, an error alone, nothing, and a log
that holds two boots (only the second counts); every `returnLine`.

---

## Final message (each author)
What you wrote (files, line counts), the result of the build and of the tests (the JUnit summary line), every choice
you made where this file was silent (also in your notes file), and anything here you found unclear or contradictory.

# Rooted mode: where its parts come from

Facts for the credit and the licence notices of the rooted mode (iOS 27 on the phone's own kernel). They are not the
public wording; that is the project owner's. Written 2026-11-16 from the two upstream clones on this PC, read only;
sections 1 and 2 rewritten on 2026-11-23, when the shell side was written anew and OneOS's three scripts were removed,
and section 1's Java part the same day, when the seven Java classes that were rewrites of OneOS's Kotlin were written
anew, then the boot screen; that evening the texts of the scripts, the specifications and the callers were measured by
phrase as well and reworded where they were OneOS's.

## 1. OneOS

OneOS: https://github.com/akshaynexus/OneOS (a fork of github.com/fahadalijaved/OneOS), branch `s25-ultra`, commits
`e21f95cef488352b4f4df4b18db9b6d58ebc47fe` and `51d86bf907c123bbe0460d92a43e0dd1205a0506` (its tip; that commit's author
is this project's owner). Its own code is Apache License 2.0, "Copyright 2026 The OneOS Authors" (its `LICENSE`,
`NOTICE`; a copy of the licence text is `licenses/OneOS-Apache-2.0.txt` here). Upstream paths are relative to the
repository's root; blob ids are `git rev-parse e21f95c:<path>`.

### Shell files: none is OneOS's any more (2026-11-23)

Until 2026-11-23 three shell files here were OneOS's, carried over and edited: `oneios_root.sh`,
`oneios_switch.sh`, `oneios_return.sh` (last changed in commit `182e36f`; upstream paths, blobs and the list of edits
are in this file's history). They are removed. In their place, in `app/src/main/assets/rooted/`:

| File | What it is |
| --- | --- |
| `asoft_launcher.sh.in` | the command text the app gives to `su -c`: checks or installs the root script, then runs it |
| `asoft_root.sh` | the verbs `setup`, `status`, `put`, `preflight`, `start`, `return`, `logs`, `logfile` |
| `asoft_session.sh` | the preflight, the session (Android stopped, iOS started) and its helpers |
| `asoft_return.sh` | the way back to Android, its guard and the failsafe restart |
| `asoft_dev.sh` | development builds only: the boot screen by itself |

How they were written, so that the statement above can be judged:

1. A behaviour specification was written first, `docs/rooted-session-spec.md`. Its writer had read OneOS's three scripts,
   OneiOS's `oneos/interface.md` and this project's notes of the runs on the phone. It says what has to be true on the
   phone, in which order and within which limits, and which pitfalls the phone showed; it holds no shell code of those
   scripts. Where the design could be this project's own, it is: an own stage folder (`/data/adb/asoft-ios`, root's
   alone; OneOS's stage `/data/local/tmp/oneios` is only read as the place of the set), other verbs, no staging of a
   runtime by the app, one layer that every changing command goes through and that a test can trace, a `/data` view made
   of four folders, the set's JSON read in Java and not in shell.
2. The scripts and their tests were written from the specification alone, by authors who were never shown OneOS's
   scripts nor any text made from them except the specification. The reviews (script against specification) were made
   under the same rule, and their findings went back to the authors as requirement numbers.
3. What is carried over is therefore behaviour, not text: which Android services and properties are stopped and put back
   and in which order, the waits and limits the S25 proved, the rule that anything unsure ends in a restart of the
   phone, and the answer format (`@@STEP`, `@@RESULT`, `@@OK`, `@@REFUSED`, `@@FAILED`). Whether carrying behaviour over
   needs anyone's permission is not decided here.
4. Measured as in section 2 (trimmed lines of 40 or more characters, comments left out, each distinct line once), the
   new files against the three removed scripts and six scripts of the fork (named below):
   - 40 or more characters: 0 of 1139 distinct lines (`asoft_root.sh` 0 of 238, `asoft_session.sh` 0 of 522,
     `asoft_return.sh` 0 of 325, `asoft_dev.sh` 0 of 23, `asoft_launcher.sh.in` 0 of 31).
   - 30 or more characters: 4 of 1493: `[ $# -eq 0 ] || usage "return"`, the same with `"status"`,
     `[ -e "$1" ] || [ -L "$1" ] || return 0`, and `/data/app/*/com.asoft.ios*/base.apk) ;;` (the last one was this
     project's own line in the adapted files).
   - Below that the common lines are shell idioms of a few words (`[ -L "$1" ] && return 1`, `if [ -n "$BB" ]; then`).

   Before the last pass the same measure had found 6 lines of 40 or more characters, and the specification itself had
   carried five function names and three message texts of the earlier scripts (`ask_return`, `return_asked`,
   `end_for_return`, `session_left`, `wait_found`; the two reasons of the key readers and the guard's outcome
   sentence). They were given this project's own names and wording, in the specification first and then in the
   scripts. The function names the new scripts still share with the earlier ones are ordinary words: `die`,
   `failsafe`, `finished`, `log_path`, `now`, `refuse`, `say`, `step`, `usage`. Of the root script's interface these
   are the same as OneOS's: the verb names `status`, `return`, `logs`, `logfile` (with `logfile`'s three arguments)
   and a few row and answer words (`stage present`, `outcome none`, `return started`, `return nothing`). The compared
   files: the three removed scripts as they were in commit `182e36f`, and the fork's `oneos_root.sh`,
   `boot_status.sh`, `guest_prepare.sh`, `guest_start.sh`, `oneos_switch.sh`, `return_to_oneui.sh` at `51d86bf`.
5. The line measure does not see a sentence that moved into another line. On the evening of 2026-11-23 the texts were
   measured by phrase, against every Kotlin, Java, shell, XML and Markdown file of OneOS's tree at `51d86bf`:
   - word sequences of six or more words (variables folded, two or more content words) inside the scripts' quoted
     texts: the first run found about 30 messages that had come through the specification in OneOS's wording (among
     them `ASOFT_TEST_ROOT is for tests, never as root`, `something is mounted in the stage; restart the phone first`,
     `the root script did not arrive intact`, the return's steps `Gate A`/`Gate B`/`Gate C` and its one-line summary of
     the first gate, `the guest did not report ready within`);
   - near copies (a text of five or more words most of whose words, in order and in runs of two or more, are in one
     line of OneOS's tree; 70 % or more): about 20 more with a word or two changed (the return's start line, the USB
     state line, `asoft inner: ended with status`, the refusal about Android's framework, the wakelock refusal).
   All of them are reworded, in the specification, the scripts and the tests together; the return's three gates are
   now `Proof 1`, `Proof 2`, `Proof 3`. After that: six-word sequences shared, other than paths, property names and
   command lines, 0; near copies, other than paths, the engine's log lines and the composer's interface name, 6, all
   ordinary phrases of five or six words (`could not start the return`, `restarting the display composer`).
6. The specification carried explanatory sentences of OneOS's script comments as well (the reason for a step:
   `AudioService waits for the policy service with no timeout`, the 512-byte line buffer of busybox, the composer that
   last saw another DRM master, and 14 more). They are written anew. Word sequences of eight or more words that the
   three specifications (`docs/rooted-session-spec.md`, `docs/rooted-java-spec.md`, `docs/rooted-bootscreen-spec.md`)
   still share with OneOS's tree: paths, property and service names, the engine's environment and log lines, the
   phone names.

The tests of the scripts are `app/src/test/sh/rooted/` (a fake phone under a folder; run under dash, bash, mksh and
busybox ash on the PC) and are new code as well.

### Java files

No Kotlin file is in the repository. Since 2026-11-23 the seven Java classes that were rewrites of an upstream
Kotlin file are written anew, and so is the boot screen, which was close to an upstream Java file (point 7). Written
from a description, by authors who saw neither OneOS's code nor the earlier Java:

| Here (`app/src/main/java/com/asoft/ios/`) | What it is | Written from |
| --- | --- | --- |
| `RootedLauncher.java` | the verbs, their argument rules, the filling of the launcher text | `docs/rooted-session-spec.md` |
| `RootedStatus.java` | the reading of `status`'s rows | the same |
| `RootedSet.java` | the set's `runtime.json` and `manifest.json` (replaces `RootedRuntime.java`, removed) | the same |
| `RootedShell.java` | one command as root: `su -c` with a fed standard input, read line by line, two limits | `docs/rooted-java-spec.md` section 1 |
| `RootedGrant.java` | `su -c id`, once | section 2 |
| `RootDetect.java` | `su` files and root-manager apps, nothing run as root | section 3 |
| `RootedDevice.java` | which phones the mode is offered on | section 4 |
| `RootedReply.java` | what one verb answered | section 5 |
| `RootedBootStage.java` | how far iOS's boot has got, read from the engine's log | section 6 |
| `RootedLogs.java` | the answers of `logs` and `logfile`, and the words for them | section 7 |
| `RootedBootFrame.java` | the boot screen's plain part: its order, reading the logs, what it shows and when it leaves, the word wrap | `docs/rooted-bootscreen-spec.md` |
| `RootedBootScreen.java` | the boot screen's Android part: the layer, its buffers, the drawing; run as root by the session script with `app_process` | the same |

Until 2026-11-23 the last seven were Java rewrites of what an upstream Kotlin file does (`RootShell.kt`,
`RootScript.kt`, `SuProbe.kt`, `RootProbe.kt`, `Root.kt`, `Oneios.kt`, and the stage markers of OneOS's
`oneios_switch.sh`; the table with paths and blobs is in this file's history). How they were written anew, so that
the statement above can be judged:

1. A description was written first, `docs/rooted-java-spec.md`. Its writer had read the earlier Java and OneOS's
   Kotlin. It says what each class has to do, and it fixes this project's own names for every type, field and method
   the app calls and this project's own wording for every text on the screen; it holds no code of either.
2. The seven classes and their tests were written from that description and the specification alone, by two authors
   who were shown neither the earlier Java nor the Kotlin. The reviews (two passes for `RootedShell`) were made under
   the same rule, and their findings went back as rule numbers. The description was amended after the reviews and
   after the first build inside the app (Android's class library has no `ProcessHandle`); the file in `docs/` is the
   amended one. The callers were then changed to the new names by someone who did not write the classes.
3. What is the same as in OneOS because it is a fact or an interface, not text:
   - the eight root-manager package names and the five folders an `su` file is looked for in, in the same order as
     `RootRules.MANAGER_PACKAGES` in `Root.kt` and `EXTRA_DIRS` in `RootProbe.kt` (the selection is OneOS's);
   - the two phones (model prefix, device, SoC, name);
   - the lines of the engine's and the display helper's logs that the boot stages are read from (OneiOS's own
     lines), `uid=` and `context=` of `id`;
   - the answer format and the row and answer words of the root scripts (above; `RootedJob` compares with
     `return nothing`).
4. Measured against the nine Kotlin files the earlier classes were rewrites of (`core/root/.../RootShell.kt`,
   `RootScript.kt`, `SuProbe.kt`, `RootProbe.kt`, `OneiosRoot.kt`, `SessionLogs.kt`, `core/model/.../Root.kt`,
   `Oneios.kt`, `OneiosLogs.kt`, at `51d86bf`):
   - trimmed lines of 30 or more characters in both: 0 of 495 (the earlier seven classes: 2);
   - string literals of 6 or more characters in both: 38 of 112, all of the kinds of point 3;
   - text literals (14 or more characters, with a space) also found anywhere in OneOS's tree: 12, the log
     lines of point 3 and the two phone names (the earlier seven: 33, among them the stage captions, the log
     headings and the ending sentences, which now have this project's own wording);
   - identifiers in both, the common words of the two languages left out: 87, ordinary words (`line`, `stage`,
     `steps`, `results`, `uid`, `phone`, `source`, `outcome`); the earlier seven had 105, among them the names of
     the types and methods.
5. The same measure against the earlier seven Java classes (commit `cceb463`): 40 of 495 lines of 30 or more
   characters are in both. They are import lines, the two fact tables of point 3, lines the fixed names force
   (`Phone(String model, String device, String soc) {`, `static synchronized Phone here() {`), short Java idioms
   (`Thread.currentThread().interrupt();`), and screen texts that the description kept on purpose because they were
   this project's own wording in the earlier classes (`Back in Android, in place.`, `This phone has no su that this
   app can run.`); none of those texts is in OneOS's tree (that is what the count of 12 above says). One caption of
   `RootedBootStage` that the phrase measure found close to a line of OneOS's documentation is reworded since
   (`iOS runs; its first picture is still to come`).
6. Two leftovers of the first rewrite were found by the measure of all the app's rooted classes and are changed:
   `RootedLauncher`'s enum for what a verb's standard input carries had OneOS's names (`Stdin { NONE, SCRIPT, DATA }`,
   come in through the session specification) and is now `Input { NOTHING, OWN_SCRIPT, PAYLOAD }`; a text of
   `RootedSet` that was OneOS's sentence about the session ABI is reworded.
7. The boot screen. Until 2026-11-23 `RootedBootScreen.java` was close to OneOS's `switcher/patches/OneOSBootStatus.java`
   (Apache-2.0, 194 lines, blob `3afeaf8d12`): 29 of its 143 lines of 30 or more characters and 23 of its 51 string
   literals were in both (the reflection calls that make the layer and the buffer queue, the two readers of the
   display's size, the font loading, the word wrap); an earlier version of this file wrongly said only the technique
   had been taken. It is written anew in two classes from `docs/rooted-bootscreen-spec.md`, by an author who saw
   neither that file nor the earlier class, reviewed under the same rule. Its design is this project's own: a plain
   class that decides what is shown and when the logs say to leave, tested on the PC (52 tests), a thin Android part, its own layout grid and
   colours, its own texts. The technique is the one both references use, because it is how Android lets a root process
   without a window draw over the display: a `SurfaceControl` layer made by reflection (`Builder.setBLASTLayer`),
   buffers from `android.graphics.BLASTBufferQueue`, drawn with `lockCanvas`, the display's size from
   `DisplayManagerGlobal` or, once the display helper has set its projection, from the active physical mode. The
   description names those platform members; it holds no code of either reference. Measured:
   - against `OneOSBootStatus.java`: lines of 30 or more characters in both 8 of 288 (seven `android.graphics` import
     lines and `public static void main(String[] args) {`); string literals of 6 or more characters 17 of 65, all of
     them names of Android's classes, methods and fields reached by reflection (`setBLASTLayer`, `getDisplayInfo`,
     `loadPreinstalledSystemFontMap`, `logicalWidth`, ...); text literals also in OneOS's tree 1, the display
     helper's log line `oneios-display: display projection set to the active mode` (OneiOS's, read as a fact);
   - against OneiOS's `runtime/display/java/OneiOSDisplay.java` (MIT): 3 of 288 lines (an import, `main`, a `for`
     head);
   - against the earlier `RootedBootScreen.java`: 17 of 288 lines: imports, the class line, `main`, two Java idioms,
     and two log lines the description kept because the scripts and `RootedDev` read them (`layer up, <w>x<h>`,
     `needs root, the apk and the stage folder`).
   The boot screen has not run on a phone since it was written anew.

Not a rewrite of an upstream file, but not clean-room work either (their authors had read OneOS's app code):
`RootedCheck.java`, `RootedJob.java`, `RootedRoot.java`, `RootedActivity.java`, `RootedDev.java`, `RootedAsk.java`,
`RootedBusy.java`, `RootedPrefs.java`, `HomeLine.java`. The order of the root calls they make is the specification's
(`setup`, `status`, `put`, `start`), not OneOS's. Measured as in point 4 against all 239 Java and Kotlin files of
OneOS's `app-android/` and `switcher/`: 2 of their 578 lines of 30 or more characters are in both (two import lines).
Their screen texts that shared a sentence with OneOS's tree are reworded (2026-11-23): `The last session`,
`No iOS session is open.`, `root did not answer in time`, `no answer from root`, ` needs its data`, the sentences about
holding Volume Up and Volume Down for 3 seconds, `If it cannot be done in place, the phone restarts.`,
`not set up on this phone yet`, `two thirds of the panel's pixels per side`, `the two session scripts and the boot
screen`, `To come back, hold`, `back by itself after`, `has run on the Galaxy S25 Ultra`. After that, by the measures
of the shell part's point 5, they share with OneOS's tree the phone names and `return nothing`, nothing else.

All of the app's rooted Java (the 21 classes above together, 5,375 lines) against those 239 files: 14 of 1,638
lines of 30 or more characters are in both, 11 import lines, `public static void main(String[] args) {` and two
`} catch (...) {` lines; whole text literals also in OneOS's tree 14, the engine's and the display helper's log lines,
the two phone names and `return nothing`.

`app/src/main/assets/rooted/bootlogo.webp` is the ASoftware logo (600x600, 39,420 bytes, white writing with alpha), fetched
on 2026-11-16 from https://asoftware.com.tr/assets/v3/img/logo.webp at the owner's request. It is the owner's own.

Not taken from OneOS: its UI (screens, layouts, strings, colours, icons), its onboarding, its boot screen (script, icon and Java renderer; this app's boot screen is written anew, point 7), the Android
guest systems and everything that stages or switches them, the hardware checks screen, the logs screen's code, the
download of the runtime from GitHub releases, the image import (`.tar.zst` reading), its tests, and since 2026-11-23 its
session scripts and the Kotlin classes of its root layer (which seven Java classes here used to be rewrites of).

### OneOS's NOTICE (verbatim; kept here for the day a notice has to be carried)

```
OneOS
Copyright 2026 The OneOS Authors

This product is licensed under the Apache License, Version 2.0 (see LICENSE),
except for the parts below, which keep their own terms.

OneOS is built on OneLineage by WeWaffles (https://github.com/WeWaffles/OneLineage).
The session scripts in switcher/assets/ started from OneLineage's scripts.
OneLineage has no license; WeWaffles gave written permission to publish OneOS
on top of it with full credit. That permission is not a license to reuse the
OneLineage-derived parts elsewhere.

The guest images OneOS runs are built with MysticGSI
(https://github.com/MysticGSI/mysticgsi), Copyright 2024-2026 The MysticGSI
Authors, Apache License 2.0, which includes work from the TrebleDroid project by
Pierre-Hugues Husson and contributors. MysticGSI is not part of this repository.

The app uses the OneUIProject libraries (SESL, oneui-design, oneui-icons, MIT
License) and other open-source libraries listed with their licenses in
CREDITS.md.

Galaxy and One UI are trademarks of Samsung Electronics; Android and Pixel of
Google LLC; ColorOS of OPPO. OneOS is not affiliated with any of them.
```

Apache-2.0 section 4: until 2026-11-23 seven Java classes here were derivative works of OneOS's Kotlin, and the boot
screen of OneOS's boot status renderer; they needed this notice. They are written anew (above). As far as the measures
above can tell, no file here is a copy or a rewrite of a file of OneOS's any more. What is left of OneOS is what point 3
lists (facts and interface words) and the behaviour the scripts carry over (the shell part's point 3); whether that
needs a notice is not decided here. The licence text stays in `licenses/` and the notice above stays in this file, for
the day it is needed; for an APK (binary form) a notice would have to be shipped with it or shown by the app (4(d)).

## 2. OneLineage: closed by the rewrite (2026-11-23)

- The question was: OneOS's NOTICE says its session scripts started from OneLineage's (WeWaffles), which has no licence,
  and that WeWaffles' permission is to publish OneOS and "not a license to reuse the OneLineage-derived parts
  elsewhere". Two of the three scripts taken here (`oneios_switch.sh`, `oneios_return.sh`) named a OneLineage-derived
  file as their model and shared lines with it (33 of 212 and 23 of 379 lines of 40 or more characters; the first
  version of this section, in this file's history, has the count and the method).
- That section named two ways out: WeWaffles' permission, or rewriting the files from the documented design. The second
  was taken, for all three files, in the way section 1 describes. No file here is OneOS's or OneLineage's text any more.
- The measure after the rewrite is in section 1, point 4. It is against OneOS's versions of the four OneLineage-derived
  files (`guest_prepare.sh`, `guest_start.sh`, `oneos_switch.sh`, `return_to_oneui.sh`), not against OneLineage's
  originals, which are not on this PC.
- What stays true: the behaviour on the phone was worked out by OneLineage, OneOS and OneiOS before this project, and
  the public credit has to say so.

## 3. OneiOS

OneiOS: https://github.com/akshaynexus/OneiOS, clone `D:\asoft-android\oneios-src`, branch `s25-port` at
`4c2b05f43539e54dee120356e0d067d6e135eb47` (on `c2d281a69b`, upstream main at the time; the branch carries local, unpushed
S25 work). The runtime package used for testing is `oneios-runtime-0.1.30-s25` (17 files, 16,280,290 bytes) built from it.
On 2026-11-23 the S25 work is on branch `s25-radio` (worktree `D:\asoft-android\wt\oneios-radio`, `252cfe697d`, 74
commits past `c2d281a69b`, local) and its package is `oneios-runtime-0.1.82-s25` (17 files, 16,357,942 bytes; the same 17
paths as 0.1.51-s25, the oldest package still on this PC: no copy of 0.1.30 is left to compare). Its `runtime.json`
says format 1, session ABI 1, image formats `[1]`, `bin/xnuhost`, `min_oneos_fork` 0.4.74, `placeholder` false,
`kernel` null, and `oneos/interface.md` on that branch is still "session ABI 1" with the command line the switch script
uses. The app has staged neither package on a phone.

Taken from OneiOS: **no source file** (its display helper was read for a technique, see 1). What this app relies on from it:

- the engine and its helpers (`xnuhost`, `oneios-display`, `oneios-audio`, `oneios-camera`, `oneios-net.sh`, the
  control tools): they are OneiOS's, used as they are in the set on the phone. Since 2026-11-23 the app neither carries
  nor stages a runtime package (the build input `-PoneiosRuntime` and the verbs that staged it are gone): the session
  uses the set where it already is, `/data/local/tmp/oneios` (`runtime/`, `image/`, `data/`), and writes nothing into
  `runtime/` or `image/`;
- the contract: session ABI 1 (the engine's environment `ONEIOS_SESSION_ABI`, `ONEIOS_MODE`, `ONEIOS_RUNTIME`,
  `ONEIOS_IMAGE`, `ONEIOS_DATA`, `ONEIOS_SESSION`), the `runtime.json` / `manifest.json` formats and the lists
  `runtime.sha256`, `image.sha256`, `image.ids`, the engine's command line and its boot stage lines, as
  `oneos/interface.md` gives them. Where the specification departs from that document it says so (its section 12.2).

OneiOS's licence since 2026-11-29: the MIT License. Its `LICENSE` file came with upstream commit
`1de780cc93ecb82412112484217c65a4ceef4f89` (2026-11-29, "docs: rewrite README with Jesvi-iOS-style layout and add MIT
LICENSE"), copyright line "Copyright (c) 2026 akshaynexus and OneiOS contributors" (read on 2026-12-06 from a clone of
`main` at `6d824401`). A copy of the text is `licenses/OneiOS-MIT.txt` here, and the notice (copyright line and
permission text) is at the end of CREDITS.md, which every APK carries as its Credits page.

What OneiOS's repository said about its licence before that (read on 2026-11-16 at `c2d281a69b`; kept as the record of
why the mode waited):

- There is no `LICENSE`, `COPYING` or `NOTICE` file at its top level (top level: `CLAUDE.md README.md docs drivers
  external kernel oneos profiles runtime scripts tools userland`). The README and `CLAUDE.md` say nothing about a licence.
- Its source files carry their own SPDX headers: 190 files outside `external/` and the XNU tree, of which in `runtime/`,
  `tools/`, `scripts/` and `oneos/` 117 say `SPDX-License-Identifier: MIT` and 10 `BSD-2-Clause-Patent`
  (`runtime/display/java/OneiOSDisplay.java` is MIT). So the files are licensed, one by one, even where the repository has no licence file.
- `docs/plan.md` section 7 says: UniXNU is BSD-2-Clause-Patent, DroidVM GPL-3.0, OneOS Apache-2.0 "with OneLineage-derived
  scripts under WeWaffles' terms", "this repository MIT".
- `docs/releases.md` lists `NOTICE` and `LICENSE` among the files of a release ("licences; with a kernel, the APSL
  notice"), but neither is in the repository.
- `tools/oneios-tool/**/Cargo.toml` say `license = "MIT"`.
- `kernel/NOTICE.kernel` (a kernel built from it): XNU under the Apple Public Source License 2.0 (a modified version),
  UniXNU patches BSD-2-Clause-Patent, libfirehose_kernel Apache-2.0, libpthread/libplatform headers APSL-2.0.
  `kernel/README.md`: the kernel built today may not be released (it links Apple's corecrypto under its Internal Use
  License). The runtime package has `"kernel": null`; the kernel is part of the image set, which is not in this app.
- `docs/references.md` names what its host side is built from: drm2kgsl from virglrenderer (MIT), crosvm as a reference
  (BSD-3-Clause), UniXNU and Droid-VM sources (BSD-2-Clause-Patent; DroidVM's app is GPL-3.0 and "not pinned").
  What exactly is linked into `xnuhost` and the other binaries of the runtime package was not audited here.
- The runtime package has its own `NOTICE` (547 bytes): "OneiOS runtime 0.1.30-s25 (https://github.com/akshaynexus/OneiOS)" and
  a list of the local changes. The packages in use are local builds with changes that are not upstream.

So until 2026-11-29 the only licence statement for the repository itself was a sentence in a planning document, and the
question had to be settled with its author before an APK carrying its programs was published. The `LICENSE` file settles
it: MIT. What the MIT License asks of us is that its copyright line and permission text travel with every copy, which the
Credits page and `licenses/OneiOS-MIT.txt` do. Not covered by that file and still to be kept apart: the files with other
SPDX headers (BSD-2-Clause-Patent), the kernel a kit is built into (`kernel/NOTICE.kernel`: APSL 2.0 and the others
named above), and the third-party parts the kits carry.

Since 0.1.8 (the project owner's decision, 2026-11-25): every APK carries the engine and its helpers (`libxnuhost.so`,
`liboneiosaudio.so`, `liboneiosdisplay.so`, `liboneios-display.so`, `liboneioscamera.so`, `oneios-display.dex`,
`oneios-net.sh`), built from our copy of OneiOS's tree: the engine with our changes (`f3e2d840` on the `asoft-maptrim` branch: `5f28f495` of `asoft-names` plus map-trim, which drops the host mappings of tasks idle for 60 s, ported from our macOS engine; `5f28f495` is `4a345e85` of `oneios-sync-all` with our own env names saying ASOFT_ instead of ONEIOS_; `4a345e85` is 25 commits, hand ports of OneiOS's later fixes on `9a75c98` of the `rooted-sms`
branch, which is `rooted-d2` `26fc59e` + three commits), the helpers as OneiOS's tree has them (built at `bfdc036c` on `k2-overlay`; the display, camera and network
helpers are unchanged up to `4ef4cd7`, the sound helper is built with the engine);
`app/src/main/assets/hosted/runtime.json` pins them. Without root only the engine and the sound helper run; root copies
all of them into its stage (RootedRuntime), so the paragraph above about a set already on the phone no longer holds. The two
kits are not in the APK: the iOS 27 setup downloads them. The rebuilt Metal plug-in (`kernel.kc.gpuaddon`, pinned in runtime.json, `gpu_addon`; the app lays it beside the kernel at a start) is not in a release APK either: a release downloads it from the release of this repository that `setup/hosted27.json` (`gpuAddon`) names, and only a debug build carries it as an asset. It is built from NativeMetal, metal2vulkan, Mesa/Turnip (from mesa-droidvm) and the brightness include of OneiOS; their licence notices are those the kits already list.
OneiOS is named in CREDITS.md and the README's licences.

## 4. Not licensing, but not ours

- Apple's files (the image set, `kernel.kc`, anything from an IPSW) are not in git, not in the APK and not in the runtime
  package. The mode adopts an image set that is already on the phone.
- "iOS", "iPhone", "Galaxy", "One UI", "Samsung", "Android" are others' trademarks.

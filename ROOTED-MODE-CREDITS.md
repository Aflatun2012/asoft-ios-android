# Rooted mode: where its parts come from

Facts for the credit and the licence notices of the rooted mode (iOS 27 on the phone's own kernel). They are not the
public wording; that is the project owner's. Written 2026-11-16 from the two upstream clones on this PC, read only.

## 1. Taken or adapted from OneOS

OneOS: https://github.com/akshaynexus/OneOS (a fork of github.com/fahadalijaved/OneOS), branch `s25-ultra`, commit
`e21f95cef488352b4f4df4b18db9b6d58ebc47fe`. Its own code is Apache License 2.0, "Copyright 2026 The OneOS Authors"
(its `LICENSE`, `NOTICE`; a copy of the licence text is `licenses/OneOS-Apache-2.0.txt` here). Upstream paths are
relative to the repository's root; blob ids are `git rev-parse e21f95c:<path>`.

Since 2026-11-23 the two shell files that changed afterwards (`oneios_root.sh`, `oneios_switch.sh`) also carry the
fork's next commit on that branch, `51d86bf907c123bbe0460d92a43e0dd1205a0506` (the switch verb's optional third argument
`full|fast`, `ONEIOS_RENDER`, `--set render=fast` only for an xnuhost whose usage names it), line for line; that commit's
author is this project's owner. Their blobs at `51d86bf` are `7bbe1d8793` and `d0de118d0a`; `oneios_return.sh` did not
change (`a107eeac2e`). `51d86bf` is the tip of the fork's `s25-ultra` and what the phone's pinned scripts are
(`D:\asoft-android\oneos-build\lf-scripts`, same SHA-256 as the fork's files); the fork's app version there is 0.4.86,
which `RootedRuntime.ONEOS_FORK` records for a runtime's `min_oneos_fork`.

### Shell files: carried over, then edited

They go to the phone unchanged by the app (the app pins the SHA-256 of the copy inside the APK). Each file starts with a
notice saying where it comes from, under which licence, and what was changed.

| Here (`app/src/main/assets/rooted/`) | Upstream path | Blob | What was changed |
| --- | --- | --- | --- |
| `oneios_root.sh` | `app-android/app/src/full/assets/root/oneios_root.sh` | 487ee0f96a | header rewritten; the verbs `remove`, `check`, `uncheck`, `checkfile` and the hardware-check code removed (nothing here deletes the stage); `script` takes the two session scripts and one new pointer file, `rooted_boot.path` (OneOS's three boot-screen files are not taken); the switch's log line names this mode |
| `oneios_switch.sh` | `switcher/assets/oneios_switch.sh` | 650ea1bbff | header rewritten; OneOS's boot screen (`boot_status.sh`, its renderer, its icon, the `--bootui` feeder, `display_up`) removed and replaced by `bootscreen_begin`, which starts this app's own `RootedBootScreen` (below); texts that named the other app reworded; comments that named its other scripts reworded |
| `oneios_return.sh` | `switcher/assets/oneios_return.sh` | a107eeac2e | header rewritten (its sentence about the structure of `return_to_oneui.sh` removed, see 2); the boot-screen end-of-session code removed and replaced by `bootscreen_end` (ends this app's own boot screen); one comment reworded |

The file names, `/data/local/tmp/oneios` and the verbs are kept as they are on purpose: they are OneiOS's stage layout, and
the phone already has a stage made with them.

### Java files: written here from the Kotlin, the same rules

No Kotlin file is in the repository; these are Java rewrites of what the upstream file does (the launcher's text and its
argument rules, the reading of the script's answers, the order of the staging verbs). Treat them as derivative works.

| Here (`app/src/main/java/com/asoft/ios/`) | Upstream path (under `app-android/`) | Blob |
| --- | --- | --- |
| `RootedLauncher.java` (the `su -c` launcher text and the verbs' argument rules) | `core/root/src/main/kotlin/com/fahadali/oneos/core/root/OneiosRoot.kt` (`OneiosRoot`) | 51e0b70e8a |
| `RootedStatus.java` | same file (`OneiosStatus`) | 51e0b70e8a |
| `RootedShell.java` (`su -c` with a fed stdin, watchdog) | `core/root/src/main/kotlin/.../core/root/RootShell.kt` | 84982a8fb1 |
| `RootedReply.java` (`@@STEP/@@INFO/@@RESULT/@@OK/@@REFUSED/@@FAILED`) | `core/root/src/main/kotlin/.../core/root/RootScript.kt` (`RootReply`) | 197bf25302 |
| `RootedGrant.java` (`su -c id`) | `core/root/src/main/kotlin/.../core/root/SuProbe.kt`, `core/model/src/main/kotlin/.../core/model/Root.kt` (`RootRules.parseIdOutput`) | 7cadc700e5, ec26258081 |
| `RootDetect.java` (`su` files and root-manager apps, nothing run as root; the manager package list) | `core/root/src/main/kotlin/.../core/root/RootProbe.kt`, `Root.kt` (`RootRules.MANAGER_PACKAGES`) | 6c2f20e453, ec26258081 |
| `RootedRuntime.java` (manifest rules, order of the staging verbs) | `core/model/src/main/kotlin/.../core/model/Oneios.kt` (`OneiosManifests`), `core/root/src/main/kotlin/.../core/root/OneiosImport.kt` (the order: begin, scripts, manifest, files, finish), `app/src/full/kotlin/.../session/OneiosJob.kt` (the order of root calls for a switch: scripts, then `switch <versionCode> 1`) | ed1002e1a5, e9426cd505, f0ff6c6146 |
| `RootedDevice.java` (which phones) | the same three ids as the gate in `oneios_switch.sh` and `OneiosSystem.PROFILE_IDS` in `Oneios.kt` | |
| `RootedLogs.java` (`ending`), `RootedBootStage.java` | the stage markers and the `why_ended` rule of `oneios_switch.sh` (`log_scan`), as Java | 650ea1bbff |
| `RootedBootScreen.java` (the boot screen, below) | `switcher/patches/OneOSBootStatus.java`, read for the technique only; and OneiOS's `runtime/display/java/OneiOSDisplay.java` (blob 819c66a083, MIT per its SPDX header) | 3afeaf8d12 |

`RootedBootScreen` is this app's own boot screen (the ASoftware logo on black, how far iOS's boot has got, the way back), run as
root by the switch script with `app_process` and the app's APK as its class path, in the place of OneOS's boot screen
(`OneOSBootStatus.dex`, `boot_status.sh`, its icon: not taken). Its technique is the one both references use and nothing else
was copied: a `SurfaceControl` layer made by reflection (`Builder.setBLASTLayer`), buffers from a `BLASTBufferQueue`, drawn with
`lockCanvas`, placed under the display helper's layer (`z` 2,000,000,000 against `Integer.MAX_VALUE - 1`) and the display's
size read from `DisplayManagerGlobal` or, once the helper has set the projection, from the active physical mode. The
two references were written for the same phone and their techniques were run there; this class was not.

`app/src/main/assets/rooted/bootlogo.webp` is the ASoftware logo (600x600, 39,420 bytes, white writing with alpha), fetched
on 2026-11-16 from https://asoftware.com.tr/assets/v3/img/logo.webp at the owner's request. It is the owner's own.

Not taken from OneOS: its UI (screens, layouts, strings, colours, icons), its onboarding, its boot screen files and icon, the Android
guest systems and everything that stages or switches them, the hardware checks screen, the logs screen's code, the
download of the runtime from GitHub releases, the image import (`.tar.zst` reading), its tests. Ideas that were only
read (the `ONEIOS_TEST_ROOT` fake-root approach of its script tests) are in `RootedScriptTest`, which is new code.

### OneOS's NOTICE (verbatim, for the notice a distribution of the adapted files has to carry)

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

Apache-2.0 section 4 for the adapted files: the licence text is in `licenses/`, the changes are stated in each file's
header, and the attribution notice above is in this file. For the APK (binary form) the notice has to be shipped with it or
shown by the app (4(d)); neither is done yet.

## 2. OneLineage: the problem with two of the three scripts (needs the owner's decision)

- OneOS's NOTICE (above) and its `CREDITS.md` say its session scripts started from OneLineage's (WeWaffles), which has no
  licence, and that WeWaffles' written permission (2026-10-24) is to publish OneOS and "not a license to reuse the
  OneLineage-derived parts elsewhere". `CREDITS.md` lists four OneLineage-derived files: `guest_prepare.sh`,
  `guest_start.sh`, `oneos_switch.sh`, `return_to_oneui.sh`. The three files taken here are not in that table.
- `oneios_switch.sh` and `oneios_return.sh` were written by "Akshay CM" (git author, 2026-11-10, commit `2c9a205` and later).
  Upstream's `oneios_switch.sh` header says it is "Modelled on oneos_switch.sh" (kept out of our copy). Upstream's
  `oneios_return.sh` header said "In place (the structure of return_to_oneui.sh, docs/inplace-return.md, shorter: ...)"
  (removed from our copy). Both name a OneLineage-derived file as their model.
- Measured by the same trimmed-line comparison (lines of 40 or more characters, comments left out, each distinct line
  once): `oneios_return.sh` and `return_to_oneui.sh` share 34 of 239 lines, `oneios_switch.sh` and `oneos_switch.sh` 20 of 473;
  the other two pairs 2 each. Measured again on 2026-11-23 on the adapted copies here against the fork's four
  OneLineage-derived files at `51d86bf`: `oneios_return.sh` shares 33 of its 212 such lines (all 33 with
  `return_to_oneui.sh`), `oneios_switch.sh` 23 of 379 (20 with `oneos_switch.sh`), `oneios_root.sh` 3 of 155 (with
  `oneos_switch.sh`). The comparison is with OneOS's versions of those four files, not with OneLineage's originals, so it
  cannot say which of the shared lines OneLineage wrote and which OneOS added to them later. The lines are in
  `side-session-notes/local_3df5750e-2d9a-4456-9301-6f1c0527f6b6/rooted-k0-shared-lines-with-onelineage-derived-scripts.txt`
  (outside the repository; the file of the first count, under `local_753f24c8-...`, no longer exists). The lines of
  `51d86bf` are in none of the four. Most are shell idioms of a few words (`case "$(stat -c '%u %A' "$1" ...`, `setprop ctl.start ...`,
  the same busybox and resetprop path lists, the same failsafe sentences). Whether that is copying in a legal sense is not
  decided here.
- OneiOS's own planning document says the same of OneOS (`docs/plan.md`, section 7): reusing OneOS script text in an app
  needs the permission OneOS obtained; writing scripts from OneOS's documented design does not.
- So: either WeWaffles' permission is asked to cover this app too, or `oneios_return.sh` (the larger overlap) and the shared
  lines of `oneios_switch.sh` are rewritten from OneiOS's documented design (`oneos/interface.md`). `oneios_root.sh` is not in this question: it is OneOS's own (Apache-2.0), derived from its
  `oneos_root.sh`, which is not in the OneLineage table.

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

- the runtime package, as an input of the build (`-PoneiosRuntime=<folder>`), never in git; it ends up in the APK's
  `assets/rooted-runtime/` only in a build made with that option;
- the contract: session ABI 1, the `runtime.json` / `manifest.json` formats, the stage layout under `/data/local/tmp/oneios`
  (`runtime/`, `image/`, `data/`, `session/`, `control/`, `logs/`), `oneos/interface.md`.

What OneiOS's repository says about its licence:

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

So the only licence statement for the repository itself is a sentence in a planning document. Before an APK that
carries the runtime package is published, that has to be settled with its author (a licence file, or written permission),
and the package's NOTICE and the components' notices have to travel with it.

## 4. Not licensing, but not ours

- Apple's files (the image set, `kernel.kc`, anything from an IPSW) are not in git, not in the APK and not in the runtime
  package. The mode adopts an image set that is already on the phone.
- "iOS", "iPhone", "Galaxy", "One UI", "Samsung", "Android" are others' trademarks.

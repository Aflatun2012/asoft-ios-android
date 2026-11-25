# The test suite

POSIX sh only. In this repository the scripts under test are the app's assets and the layer text lies beside this
folder. From the repository's root:

```
ASOFT_SCRIPTS="$PWD/app/src/main/assets/rooted" ASOFT_LAYER="$PWD/app/src/test/sh/rooted/layer.inc" \
  sh app/src/test/sh/rooted/tests/run.sh sh [filter]
```

Run it as an unprivileged user on Linux or in WSL for the whole suite (as root the scripts refuse the test mode).
Under Git's `sh` on Windows only the tests that need no links and no mode bits run. `RootedShSuiteTest` runs the
suite once with the JVM tests. It was written against dash, bash, mksh and busybox ash.

`run.sh <shell> [filter]` copies scripts, tests and tools to a fresh `/tmp/asoft-suite.*` folder, loads `lib.sh`, every
`lib_*.sh` and every `t_*.sh` (alphabetical), and runs each registered test in a subshell on its own fake phone.
It prints `ok|FAIL|skip T-nn name`, a failing test's output, and `passed N failed N skipped N`; exit 1 on any failure.
`filter` is a substring of `"<id> <name>"` (`T-29`, `launcher`, `L-0`). `ASOFT_VERBOSE=1` also prints the output of passing tests.
The shell given as the argument is the shell of the runner, of the scripts (`ASOFT_TEST_SH`) and of the hooks.
The whole suite takes two to five minutes per shell (no real waits: the clock is virtual; the time goes into the
many small processes).

## Where the scripts are found

* `ASOFT_SCRIPTS`: folder with `asoft_*.sh` and `asoft_launcher.sh.in` (default: `../scripts` beside `tests/`).
* `ASOFT_LAYER`: path of `layer.inc` (default `$ASOFT_SCRIPTS/layer.inc`; when absent, the layer-identity test only compares the scripts' blocks with each other).

`run.sh` copies both and then exports `ASOFT_SCRIPTS`, `ASOFT_LAYER` (empty when none), `ASOFT_TESTS`, `ASOFT_TOOLS` (all pointing into the work folder).
Inside tests and libs use the variables `$SCRIPTS`, `$TESTS`, `$TOOLS` (set by `lib.sh` from those) and never a relative path.

Portable-only mode (R-9.9): `run.sh` probes for real symbolic links and POSIX mode bits; when either is missing (Git's sh on Windows) only tests registered `portable` run and the count left out is printed.

## Laying out a test file

`tests/t_<nn>_<area>.sh`, sourced by `run.sh`. Define one function per test and register it:

```sh
test_T37() {            # function name = test_ + id without the dash (T-37 -> test_T37, L-01 -> test_L01)
  good_phone
  run_session --session bin/xnuhost 1 full 600
  assert_rc 0
  assert_trace_order '^SPAWN watcher ' '^SPAWN keys '
}
reg T-37 session_timeline          # optional third word: portable (the test needs no links, no mode bits)
```

Each test gets a fresh `$T` (the fake phone) and `$TW` (a scratch folder outside `$T`: put temporary files there, snapshots do not see it).
It runs in a subshell: `fail`/an assertion exits it. A test ends with a failed assertion, `skip "reason"`, or by returning.
Variables private to a test: use names starting with `_`. Registered ids may be any word (`T-nn` of the spec; `L-nn` for layer tests).

B and C: add `tests/lib_session.sh` / `tests/lib_return.sh` (loaded automatically) for your own helpers, and your own `t_6x_session.sh`, `t_7x_return.sh` etc.
Do not edit `lib.sh`, `lib_lint.sh` or my `t_*.sh` files; if you need a new fixture, write a function in your `lib_*.sh`.

### Stub or real session / return script
`stage_direct` (called by `good_phone`) puts into the stage the real `asoft_session.sh` / `asoft_return.sh` when they exist in `$SCRIPTS`,
else the stubs of `tests/stubs/`. So T-28 to T-32 run unchanged against the real scripts once they exist.
`use_stub_session` / `use_stub_return` (call before `good_phone`) force the stub. `session_is_stub` / `return_is_stub` tell which one is in use
(for tests that break the phone through the stub's fixture only when it is the stub). Stub fixtures:
* `.asoft/stub_preflight`: first word `pass` (default), `refuse <text>`, `failed <text>`, `silent` (no closing line), `noisy` (junk around a pass).
* `.asoft/stub_calls` (appended): `<args> | ASOFT_APP=<v> ASOFT_ACK=<v>` of every stub session call; `.asoft/stub_return_calls`: the return stub's arguments.
Both are ignored by `snap`.

## lib.sh: functions

Registering / failing: `reg id name [portable]`, `fail msg...`, `skip reason`, `note text`.

Assertions (all take an optional last message): `assert_eq expected actual`, `assert_ne`, `assert_contains hay needle`, `assert_not_contains`,
`assert_match ERE text`, `assert_rc n` (RC of the last run), `assert_file path`, `assert_nofile path` (nothing, not even a link), `assert_dir`,
`assert_file_eq path text`, `assert_mode path octal`, `assert_grep file ERE`, `assert_no_grep`, `assert_out_contains`, `assert_err_contains`,
`assert_out_line line` (exact line of stdout), `assert_closing line`, `assert_closing_kind '@@OK'|'@@REFUSED'|'@@FAILED'`, `check_answer`
(whole stdout obeys R-4.2: line kinds, no CR, one closing line last, exit code agrees), `out_rows prefix`.

Trace (the trace is `.asoft/trace`; patterns are ERE matched against `KIND detail`, i.e. without sequence number and time):
`assert_trace_order pat...` (in this order, other lines may lie between), `assert_no_trace pat`, `assert_trace_count pat n`, `assert_trace_empty`,
`trace_has pat`, `trace_count pat`, `trace_line pat [n]` (whole line with number and time), `trace_ms n` (virtual time of line n), `trace_body`.

Snapshots: `snap name`, `assert_snap_same name` (types, modes, sizes, link targets, contents of the whole `$T` except `.asoft/stub_*`).

Values: `sha_of file`, `size_of file`, `make_lines file n [prefix]`, `put_file path [text]`, `put_link target linkpath`.

Building the phone (`new_phone` is called by the runner; `good_phone` builds the rest):
`good_phone [s24|s25]` = `ph_props`, `ph_procs`, `ph_android_up`, `ph_tools`, `ph_keys`, `ph_battery`, `ph_misc`, `stage_direct`, `ph_bootpath`, `ph_runtime`, `ph_image`.
* `ph_props model` sets the three model properties and `sys.boot_completed` (s25 = `SM-S938B pa3q SM8750`, s24 = `SM-S928B e3q SM8650`).
* `ph_android_up`: `init.svc.*` of zygote, surfaceflinger, vold, keystore2, servicemanager, hwservicemanager, logd, lmkd, installd = running; processes system_server(1500), zygote64(1400), surfaceflinger(600), vold(410), keystore2(411), servicemanager(412).
* `ph_procs`: init's and this shell's `ns/mnt` links (`mnt:[4026531841]`), `boot_id` (`00000000-0000-4000-8000-000000000001`), mount tables (`ph_mountinfo [extra lines]`).
* `ph_tools`: stand-in busybox (answers `--list` with `sh mount unshare nsenter setsid awk grep sed cat ls`) and resetprop at `/data/adb/ksu/bin/`.
* `ph_keys`: two key devices, `/dev/input/event2` (volume down, up) and `/dev/input/event0` (power). `ph_battery [cap [temp [status]]]` (80, 250, Discharging).
* `ph_misc`: `statfs` 3000000 x 4096, SELinux Enforcing, empty `wake_lock`, `wake_unlock`, `cgroup.procs`, `cgroup.controllers`, `/dev/watchdog`, `/dev/softdog` and `chardevs`, an executable `/system/bin/reboot`.
* `ph_stage_dirs` (stage, bin, logs, view, 0700), `stage_direct` (copy root, session, return scripts into `bin/`), `stage_via_app [session [return]]` (the app's way: launcher `setup` + `put`), `ph_bootpath`.
* `ph_runtime` (`runtime.json`, `bin/xnuhost` ELF header arm64, `runtime.sha256`; set folder 0700) and `ph_runtime_sums` (recompute after you change a file); `ph_image` (`manifest.json`, `os.img`, `image.sha256`, `image.ids`) and `ph_image_sums`. The set is `$SET` = `$T/data/local/tmp/oneios`.
* Break one thing at a time with the small setters: `set_prop`, `del_prop`, `get_prop`, `set_pids name pid...`, `add_proc pid comm [cmdline [nslink]]`, `rm_proc pid comm`, `put_file`, `chmod`, `rm`, `ph_battery`, `fake_uid n`, `set_clock ms`, `clock_ms`, `fake_keydev dev [KEYS]`, `fake_stream dev text` (what `getevent -lq dev` prints), `fake_hold from_ms to_ms KEY` (key shows `*` in `getevent -pl` during that virtual time), `fake_service name` (`service check` says found).
* Processes live in `$T/proc/<pid>/{comm,cmdline,stat,ns/mnt,oom_score_adj,fd/}`; `add_proc` also adds the pid to `.asoft/pids/<comm>` (what `pidof` prints).

Running scripts: `run_sc script args...` (env `ASOFT_TEST_ROOT=$T ASOFT_TEST_SH=$SH`, stdin from `$RUN_IN`, extra env `$RUN_ENV` as `"A=1 B=2"` without spaces in values) sets `OUT ERR` (text), `OUTF ERRF` (files), `RC`.
`run_root`, `run_session`, `run_return` run the staged scripts, `run_dev` the dev script from `$SCRIPTS`. `run_notest` runs without `ASOFT_TEST_ROOT` (only for stopping at the uid check; `$T/bin` first in PATH so `fake_uid` works).
A helper script that needs the layer: see `lay` in `t_05_layer.sh` (layer block + snippet).

Hooks (in `.asoft/`, run by `ASOFT_TEST_SH`; they see `ASOFT_TEST_ROOT` in the environment): `hook_nap 'snippet'` (replaces `on_nap`, `$1` = new clock in ms), `hook_act 'snippet'` (replaces `on_act`, `$1` = the trace line), `hook_nap_after secs 'snippet'` (adds: once, when virtual time has advanced that far from now), `hook_act_on 'glob' 'snippet'` (adds: at every trace line matching the glob, e.g. `'*PROP ctl.stop zygote*'`). Use them to create a request file mid-wait or to snapshot a file at a trace line.

The stage is `/data/adb/asoft-ios` (`$STAGE`); its parent `$T/data/adb` is made by `new_phone` with mode 0700 and the invoking
user as owner, which is what "root's" means in test mode (a test that wants a parent that is not root's does `chmod 770 "$T/data/adb"`).
The set stays `$T/data/local/tmp/oneios`.

Launcher: `launcher_text verb args...` (the app's side: R-3.1 check, fills the placeholders from `$STAGE`, `$T/proc`, `$SH`, the invoking uid and `$LAUNCH_ROOT` = the app's copy of the root script, default `scripts/asoft_root.sh`), `launch verb args...` (run it with `sh -c`, stdin `$RUN_IN`; sets OUT ERR RC). `LAUNCH_PRE` is shell text put before the
launcher text for the next `launch` calls (stand-in functions such as `stat() { ...; }` or `mkdir() { return 1; }`); `_launch_with <text> verb args...`
(in `t_20_launcher.sh`) sets it for one call. `_timed_root args...` (in `t_35_root_stage.sh`) is `run_root` under `timeout 20`: a verb that blocks on a FIFO gives RC 124.

Lint helpers (`lib_lint.sh`): `script_files`, `layer_text script`, `has_layer`, `code_lines script [keep]`, `command_words`, `lint_layer_calls`, `lint_forbidden`, `lint_arith`.
`lint_layer_calls` also reports an acting command behind `exec`, behind `env` with options or behind `nice`, as an argument of `xargs`, inside the text of `sh -c "..."` or of `eval`, and as an applet of the busybox written as a word (`busybox mount`). `lint_forbidden` also reports a special
builtin with a redirection after `&&`, `||` or `;`, and (through `lint_arith`) every `$(( ))` that contains `*` or a name standing for a size or a time in milliseconds
(ms, size, sz, bytes, blocks, free, clock, mib, kib as a word between non-letters); counters and epoch seconds are fine. `T-04b` proves the lint on a script of bypasses.

## Fixture files in `$T/.asoft/` (all optional unless said)

| File | Meaning |
|---|---|
| `trace` | the trace, append only (always there) |
| `clock_ms` | virtual clock, ms (default 1700000000000) |
| `next_pid` | next fake pid for spawns (default 20000) |
| `prop/<name>` | one property (`getprop`; `setprop` writes it, except `ctl.*`, `sys.powerctl`) |
| `pids/<name>` | pids `pidof <name>` prints, one per line |
| `enforce`, `statfs` (`<free blocks> <block size>`), `chardevs` (paths that are character devices), `settings/<key>`, `services/<name>`, `lshal`, `am` | what the fake `getenforce`, `stat -f .../data`, `settings get global`, `service check`, `lshal list -i`, `am get-started-user-state 0` answer |
| `getevent/dev/<flat path>`, `getevent/lq/<flat path>`, `getevent/hold` | `getevent -pl` devices, `-lq` streams, held-key windows (use the `fake_*` functions) |
| `immortal/<pid>`, `mortal_on_term/<pid>` | KILL does not remove the process; TERM removes it |
| `spawn_fail/<name>` (also `busybox-copy`, `session`, `guard`), `inner_fail` | that helper "died" at once: traced, no process, no pid file (a failed `session` spawn leaves no `control/state`) |
| `no_wakelock_effect` | `wake_lock` writes have no effect (a phone that refuses the lock) |
| `write_fail` | paths (one per line, without `$T`) whose `a_write` fails (still traced); `write_through`: writes to existing fake nodes really happen |
| `move_fail`, `view_leak` (names), `view_rw` (`runtime` / `image`), `view/` | cover emulation (R-9.4); each traced `--bind <source> <stage>/view/<name>` links `view/<name>` to `$T<source>` at once, the cover only completes the entries no bind made (it never replaces one), and the layer's `view_path <name>` prints the path the view is read through (`$TD/view/<name>` in test mode) |
| `sync_hang` | `a_sync` polls the full 25 rounds |
| `no_awk` | PATH counts as having no awk (the layer's own awk calls still work); with a busybox the busybox's awk becomes the script's `awk`, without one `have_awk` fails and the root script refuses (remove `$T/data/adb/ksu/bin/busybox` too) |
| `return_stub` | executable run (with the test shell) instead of the real return when a script runs `a_return` |
| `on_nap`, `on_act`, `max_ms` | hooks and the time limit |

## Things to know

* busybox `ash` runs its own applets before looking at PATH: in test mode the layer routes `id`, `stat`, `pidof`, `ps` through `$T/bin` by shell functions. Any other command you fake that busybox also has as an applet (e.g. `timeout`, `readlink`) is NOT faked under `ash`; do not fake those (tests that need a fake `timeout` or `grep` skip that part under ash).
* `snap` needs GNU `find -printf`; such tests are not portable.
* Text compared with mountinfo content is data (R-9.2): write the logical path (`/data/adb/asoft-ios/...`) in the fake mount tables (the root form, field 4, is `/adb/asoft-ios`), except for launcher tests where the placeholder text (the fake path) is what is compared.
* The layer's `rd1` and `read_state` read only regular files that are no links (a FIFO or a link reads as absent); `/proc/self/fd/<n>` is the one link they follow.
* Stub session fixture `long` (in `.asoft/stub_preflight`): a step, a result and a closing line of 700 characters each.
* `L-17` runs the phone branch of `a_spawn` for real (test mode off, `env -i`, background job, redirections) with `env` and `/bin/sh`.
* `fx_dead_awk` (in `lib_session.sh`): no awk that runs: PATH counts as having none and the busybox lists the applet but its awk does nothing.
* `sess_fake_timeout` notes every call of `timeout` as `<bound> <command>` in `.asoft/timeout_calls` (the tests of the bounded reads of `session/` use it); `run_helper_timed` (in `lib_helpers.sh`) is a helper run under 20 s of real time, like `_timed_root`.

## The port file (port.conf, spec section 15)

* `golden-s25.port.conf` is the file the S25 resolves to (a copy of the contract's golden file). `run.sh` copies the whole `tests/`
  folder, so it is at `$TESTS/golden-s25.port.conf`. `good_phone [s24|s25]` calls `ph_port` (in `lib_port.sh`), which puts it
  into the stage as `bin/port.conf` (mode 0600; for the s24 only the three id lines change). `ret_session` also leaves the
  session's copy `control/port.conf`, and `inner_phone` leaves `session/port.conf`.
* `lib_port.sh`: `ph_port`, `pc_set <key> <value> [file]`, `pc_del <key> [file]`, `pc_text <printf text>`, `pc_file <name> <lines...>`
  (a file in `$TW`), `pc_lay <snippet> [args]` (the layer block plus a snippet: the reader's own tests), `pcv_phone` (a session
  phone of a made-up make "acme" whose nodes have other names than the S25's, with its own port file).
* Tests: `t_90_port_reader.sh` (the reader, `put port.conf`, the status row), `t_91_port_session.sh` (preflight, session, inner,
  clock and watchdog keys, the feeder), `t_92_port_return.sh` (the return: both copies, no usable file, each `back.*` key, the
  clock allow list), T-119 (the launcher). T-100 to T-119.

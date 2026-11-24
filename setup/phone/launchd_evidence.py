"""What launchd and ReportCrash wrote on a guest's disk, summed up for the setup's record (PhoneSetup26.collectLaunchd,
in the helper VM inside in_root, on a throwaway overlay of the stalled DataMigration boot's root.qcow2). K18: iOS 26's second
boot loses a program at about minute 20 and launchd then respawns things in a loop; the console prints no process
names, launchd's own text log does (notes/handover-2026-11-24/k18-pc-vs-phone.md, section 4).

    launchd_evidence.py R --out FILE [--budget SECONDS] [--max-bytes N]

R is the guest's root (the helper's mount point). Reads, never writes there:
  R/private/var/log/com.apple.xpc.launchd/launchd.log   the newest boot (launchd rotates one file per boot)
  ... launchd.log.1                                      the boot before it (a healthy one for comparison): counts only
  ... launchd_cache_loader.log
  R/private/var/mobile/Library/Logs/CrashReporter        names, sizes and times only
FILE gets sections, each starting with a line "== NAME" (LaunchdEvidence.java reads them):
  digest, files, boot, exits by service, abnormal exits, first abnormal exits, first bash exit, minutes,
  clock steps, previous boot, tail, cache loader, crash reporter
Every section is capped (CAPS) and a cut says what went: "... N lines cut". A line is cut at LINE chars.
The onset is what matters, so nothing is kept as "the last N KB": the whole file is read once, in order,
and what is kept is picked by what the lines are (the exits, the first of the abnormal ones, the lines around the first
exit of com.asoft.bash, the guest's own bash, which launchd starts once per healthy boot and again after every death).
"""
import argparse, collections, os, re, sys, time

LOGDIR = 'private/var/log/com.apple.xpc.launchd'
CRASH = 'private/var/mobile/Library/Logs/CrashReporter'
BASH = 'com.asoft.bash'
# the two services a healthy boot already respawns every 10 s (measured on a healthy PC boot: 366 and 332 exits in 63 min)
QUIET = ('com.apple.watchdogd', 'com.apple.aonsensed')

LINE = 240                          # characters of a kept line
BEFORE, AFTER = 80, 40              # lines around the first exit of the guest's bash
RECENT = 600                        # exits kept to find the ones just before it
WINDOW_S = 180                      # ... the ones within this many seconds before it
CAPS = {                            # lines per section
    'exits by service': 45, 'abnormal exits': 45, 'first abnormal exits': 30, 'first bash exit': BEFORE + AFTER + 50,
    'minutes': 70, 'clock steps': 14, 'previous boot': 30, 'tail': 60, 'cache loader': 12, 'crash reporter': 60,
    'files': 20, 'boot': 14,
}

TS = re.compile(r'^(\d{4})-(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+) ')
HEAD = re.compile(r'^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d+ (?:\((.*?)\) )?<(\w+)>: (.*)$')
PID = re.compile(r' \[(\d+)\]$')
DOMAIN = re.compile(r'^(?:system|user/\d+|gui/\d+|login/\d+|pid/\d+|session/\d+)/')
UUID = re.compile(r'\.[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}$')
SENT = re.compile(r'^exited due to (\w+)(?: \| sent by ([^,]+?))?(?:, ran for (\d+)ms)?$')
EXIT = re.compile(r'^exited due to exit\((\d+)\)(?:, ran for (\d+)ms)?')
REASON = re.compile(r'^exited with exit reason \(namespace: (\d+) code: (0x[0-9a-fA-F]+)\) - (\S+)')
RAN = re.compile(r'ran for (\d+)ms')


def clean(s):
    s = ''.join(ch if ch >= ' ' or ch == '\t' else '?' for ch in s)
    return s if len(s) <= LINE else s[:LINE] + '...'


def service(who):
    """(name, pid) of the "(user/501/com.apple.X [123])" part of a line; the domain, the pid and a container's
    UUID are taken off, so that the same service counts as one."""
    if not who:
        return '(launchd)', 0
    m = PID.search(who)
    pid = int(m.group(1)) if m else 0
    name = PID.sub('', who)
    name = UUID.sub('', DOMAIN.sub('', name))
    return name, pid


def classify(msg):
    """(kind, abnormal, ran_ms) of an "exited ..." message, or None when it is not one."""
    if not msg.startswith('exited'):
        return None
    ran = RAN.search(msg)
    ms = int(ran.group(1)) if ran else -1
    m = EXIT.match(msg)
    if m:
        code = int(m.group(1))
        return 'exit(%d)' % code, code != 0, ms
    m = REASON.match(msg)
    if m:
        return 'reason ns%s %s %s' % (m.group(1), m.group(2), m.group(3).rstrip(',;')), True, ms
    m = SENT.match(msg)
    if m:
        by = re.sub(r'\[\d+\]', '', m.group(2) or '')
        return (m.group(1) + (' by ' + by if by else '')), True, ms
    return 'other: ' + msg[:50], True, ms


class Reader:
    """One pass over a launchd.log: counts, the exits that matter, the lines around the guest bash's first exit."""

    def __init__(self, path, budget_s, max_bytes, full):
        self.path, self.full = path, full
        self.deadline = time.monotonic() + budget_s
        self.max_bytes = max_bytes
        self.size = os.path.getsize(path)
        self.lines = self.bytes = self.nul = 0
        self.first = self.last = ''
        self.cut = ''
        self.hello = []                                 # (line number, stamp)
        self.boot_args = ''
        self.counts = collections.OrderedDict()         # (service, kind) -> [n, first stamp, last stamp, abnormal]
        self.exits = self.abnormal = self.spawns = 0
        self.spawn_by = collections.Counter()
        self.first_abnormal = []
        self.seen_bad = set()
        self.minutes = collections.OrderedDict()        # minute since the first line -> [lines, exits, abnormal, spawns]
        self.steps = []
        self.tail = collections.deque(maxlen=CAPS['tail'])
        # around the first exit of the guest's bash
        self.ring = collections.deque(maxlen=BEFORE + 1)        # the exit's own line is the last of it
        self.recent = collections.deque(maxlen=RECENT)
        self.bash_exits = self.bash_spawns = 0
        self.bash_first = None                          # dict: line number, stamp, text, before, recent, after
        self.after_left = 0

    def run(self):
        t0 = day = prev = None
        day_s = 0
        with open(self.path, 'rb') as f:
            for raw in f:
                self.bytes += len(raw)
                if self.bytes > self.max_bytes:
                    self.cut = 'read stopped at %d MB of %d MB (the cap); the rest is not counted' % (self.max_bytes >> 20, self.size >> 20)
                    break
                self.lines += 1
                if self.lines % 5000 == 0 and time.monotonic() > self.deadline:
                    self.cut = 'read stopped at line %d (%d of %d MB): the time budget ran out; the rest is not counted' % (
                        self.lines, self.bytes >> 20, self.size >> 20)
                    break
                if b'\0' in raw:
                    self.nul += raw.count(b'\0')
                    raw = raw.replace(b'\0', b'')
                line = raw.decode('utf-8', 'replace').rstrip('\r\n')
                m = TS.match(line)
                if not m:
                    self.tail.append(clean(line))
                    if self.after_left > 0 and self.bash_first is not None:
                        self.bash_first['after'].append(clean(line))
                        self.after_left -= 1
                    continue
                stamp = line[:19]
                if day is None:
                    day = m.group(1, 2, 3)
                elif m.group(1, 2, 3) != day:
                    day = m.group(1, 2, 3)
                    day_s += 86400
                ts = day_s + int(m.group(4)) * 3600 + int(m.group(5)) * 60 + int(m.group(6))
                if t0 is None:
                    t0 = ts
                    self.first = stamp
                self.last = stamp
                if prev is not None and (ts - prev > 120 or ts - prev < -2) and len(self.steps) < 40:
                    self.steps.append((self.lines, prev_stamp, stamp, ts - prev))
                prev, prev_stamp = ts, stamp
                mm = self.minutes.get((ts - t0) // 60)
                if mm is None:
                    mm = self.minutes[(ts - t0) // 60] = [0, 0, 0, 0]
                mm[0] += 1
                text = clean(line)
                self.tail.append(text)
                self.ring.append(text)
                if self.after_left > 0 and self.bash_first is not None:
                    self.bash_first['after'].append(text)
                    self.after_left -= 1
                h = HEAD.match(line)
                if not h:
                    continue
                who, msg = h.group(1), h.group(3)
                if msg.startswith('hello, launchd'):
                    self.hello.append((self.lines, stamp))
                elif msg.startswith('boot-args') and not self.boot_args:
                    self.boot_args = clean(msg)
                if msg.startswith('xpcproxy spawned with pid') or msg.startswith('service spawned with pid'):
                    name, _ = service(who)
                    self.spawns += 1
                    mm[3] += 1
                    self.spawn_by[name] += 1
                    if name == BASH:
                        self.bash_spawns += 1
                    continue
                c = classify(msg)
                if c is None:
                    continue
                kind, bad, ms = c
                name, pid = service(who)
                self.exits += 1
                mm[1] += 1
                if bad:
                    self.abnormal += 1
                    mm[2] += 1
                e = self.counts.get((name, kind))
                if e is None:
                    self.counts[(name, kind)] = [1, stamp, stamp, bad]
                else:
                    e[0] += 1
                    e[2] = stamp
                # the first exit of each service and kind that is not exit(0): one widget's watchdog 30 times says less
                # than 30 different services
                if bad and (name, kind) not in self.seen_bad and len(self.first_abnormal) < CAPS['first abnormal exits']:
                    self.first_abnormal.append(text)
                if bad:
                    self.seen_bad.add((name, kind))
                if not (name in QUIET and not bad):
                    self.recent.append((ts, text))
                if name == BASH:
                    self.bash_exits += 1
                    if self.bash_first is None:
                        self.bash_first = {
                            'line': self.lines, 'stamp': stamp, 'text': text, 'before': list(self.ring)[:-1],
                            'recent': [t for (s, t) in self.recent if s >= ts - WINDOW_S][:-1], 'after': []}
                        self.after_left = AFTER


def fmt_counts(counts, only_bad, limit):
    rows = [(v[0], k[0], k[1], v[1][11:], v[2][11:]) for k, v in counts.items() if (v[3] or not only_bad)]
    rows.sort(key=lambda r: (-r[0], r[1], r[2]))
    out = ['%6d  %s  %s  (%s .. %s)' % (n, svc, kind, a, b) for n, svc, kind, a, b in rows[:limit]]
    if len(rows) > limit:
        out.append('... %d more service/kind pairs cut (%d exits in them)' % (len(rows) - limit, sum(r[0] for r in rows[limit:])))
    return out


def minutes_rows(r):
    keys = list(r.minutes.keys())
    out = ['minute since the first line: lines, exits, abnormal exits, spawns (guest clock %s ...)' % r.first[11:]]
    pick = keys if len(keys) <= CAPS['minutes'] - 3 else keys[:50] + keys[50::max(1, (len(keys) - 50) // 15)]
    for k in pick:
        v = r.minutes[k]
        out.append('%5d  %7d %6d %6d %6d' % (k, v[0], v[1], v[2], v[3]))
    if len(pick) < len(keys):
        out.append('... %d of %d minutes shown (every minute for the first 50, then a sample)' % (len(pick), len(keys)))
    return out


def cap(lines, name):
    n = CAPS.get(name)
    if n is None or len(lines) <= n:
        return lines
    return lines[:n - 1] + ['... %d lines cut' % (len(lines) - n + 1)]


def crash_listing(root):
    d = os.path.join(root, CRASH)
    if not os.path.isdir(d):
        return ['no %s' % CRASH]
    rows = []
    for e in os.scandir(d):
        try:
            st = e.stat(follow_symlinks=False)
        except OSError:
            continue
        rows.append((st.st_mtime, st.st_size, e.name + ('/' if e.is_dir(follow_symlinks=False) else '')))
    rows.sort(reverse=True)
    groups = collections.Counter(re.split(r'[-.]20\d\d|-\d{4}-', n, 1)[0] for _, _, n in rows)
    out = ['%d entries; by name: %s' % (len(rows), ', '.join('%s x%d' % kv for kv in groups.most_common(14)))]
    for t, size, n in rows[:CAPS['crash reporter'] - 3]:
        out.append('%s  %8d  %s' % (time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime(t)), size, clean(n)))
    if len(rows) > CAPS['crash reporter'] - 3:
        out.append('... %d older entries cut' % (len(rows) - CAPS['crash reporter'] + 3))
    return out


def main():
    a = argparse.ArgumentParser()
    a.add_argument('root')
    a.add_argument('--out', required=True)
    a.add_argument('--budget', type=float, default=200)
    a.add_argument('--max-bytes', type=int, default=400 << 20)
    o = a.parse_args()
    d = os.path.join(o.root, LOGDIR)
    sec = collections.OrderedDict()
    cur = os.path.join(d, 'launchd.log')
    files = []
    if os.path.isdir(d):
        for n in sorted(os.listdir(d)):
            try:
                st = os.stat(os.path.join(d, n))
                files.append('%s  %d bytes  %s' % (n, st.st_size, time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime(st.st_mtime))))
            except OSError:
                files.append(n + '  (no stat)')
    else:
        vl = os.path.join(o.root, 'private/var/log')
        files.append('no %s; /private/var/log has: %s' % (LOGDIR, ', '.join(sorted(os.listdir(vl))) if os.path.isdir(vl) else '(no such folder)'))
    sec['files'] = files
    if not os.path.isfile(cur):
        sec['digest'] = ['launchd.log: not on this disk (%s)' % ('see files' if os.path.isdir(d) else LOGDIR + ' is missing')]
        sec['crash reporter'] = crash_listing(o.root)
        write(o.out, sec)
        return
    r = Reader(cur, o.budget, o.max_bytes, True)
    r.run()
    sec['boot'] = ['%d lines, %d bytes of %d read, %d NUL bytes (a log cut by an unclean stop reads as NULs)' % (r.lines, r.bytes, r.size, r.nul),
                   'first %s, last %s' % (r.first, r.last),
                   'hello, launchd x%d: %s' % (len(r.hello), ', '.join('line %d %s' % h for h in r.hello[:6])),
                   r.boot_args or 'boot-args: (not seen)']
    if r.cut:
        sec['boot'].append('CUT: ' + r.cut)
    sec['exits by service'] = ['exits %d (abnormal %d), spawns %d; count, service, kind (first .. last time of day, guest clock)' % (r.exits, r.abnormal, r.spawns)] \
        + fmt_counts(r.counts, False, CAPS['exits by service'] - 2)
    sec['abnormal exits'] = fmt_counts(r.counts, True, CAPS['abnormal exits'] - 1) or ['none']
    sec['first abnormal exits'] = r.first_abnormal or ['none']
    b = r.bash_first
    if b is None:
        sec['first bash exit'] = ['%s: %d spawns, no exit in this file (healthy: one launch per boot)' % (BASH, r.bash_spawns)]
    else:
        lines = ['%s: %d spawns, %d exits; first exit at line %d, %s' % (BASH, r.bash_spawns, r.bash_exits, b['line'], b['stamp']),
                 'EXIT: ' + b['text'],
                 '-- exits in the %d s before it (without exit(0) of %s):' % (WINDOW_S, ' and '.join(QUIET))]
        lines += b['recent'][-30:]
        lines += ['-- the %d lines before it:' % len(b['before'])] + b['before'] + ['-- the %d lines after it:' % len(b['after'])] + b['after']
        sec['first bash exit'] = lines
    sec['minutes'] = minutes_rows(r)
    sec['clock steps'] = (['line, from, to, seconds (a step over 120 s or back over 2 s between two lines)']
                          + ['%d  %s  %s  %+d' % s for s in r.steps]) if r.steps else ['none: no two lines are over 120 s apart or out of order']
    prev = os.path.join(d, 'launchd.log.1')
    if os.path.isfile(prev):
        p = Reader(prev, max(30.0, o.budget / 3), 120 << 20, False)
        p.run()
        sec['previous boot'] = ['launchd.log.1: %d lines, first %s, last %s, exits %d (abnormal %d), spawns %d%s' % (
            p.lines, p.first, p.last, p.exits, p.abnormal, p.spawns, ', CUT: ' + p.cut if p.cut else '')] + fmt_counts(p.counts, False, 12)
        sec['previous boot'].append('%s: %d spawns, %d exits' % (BASH, p.bash_spawns, p.bash_exits))
    sec['tail'] = list(r.tail)
    try:
        with open(os.path.join(d, 'launchd_cache_loader.log'), 'rb') as f:
            sec['cache loader'] = [clean(x) for x in f.read(4000).decode('utf-8', 'replace').splitlines()]
    except OSError:
        pass
    sec['crash reporter'] = crash_listing(o.root)
    first_bad = r.first_abnormal[0][:150] if r.first_abnormal else 'none'
    digest = ['launchd.log: %d lines (%.1f MB), exits %d (abnormal %d), spawns %d, %s exits %d (first at line %s)%s' % (
        r.lines, r.size / 1048576.0, r.exits, r.abnormal, r.spawns, BASH, r.bash_exits, b['line'] if b else '-',
        ', CUT' if r.cut else ''),
        'first abnormal exit: ' + first_bad,
        'clock steps: %d; NUL bytes: %d' % (len(r.steps), r.nul)]
    if b:
        digest.append('first %s exit: %s' % (BASH, b['text'][:200]))
    sec['digest'] = digest
    write(o.out, sec)
    for l in digest:
        print('ASOFT: ' + l, flush=True)


def write(path, sec):
    order = ['digest', 'files', 'boot', 'first bash exit', 'first abnormal exits', 'abnormal exits', 'exits by service', 'minutes',
             'clock steps', 'previous boot', 'tail', 'cache loader', 'crash reporter']
    with open(path, 'w', encoding='utf-8') as f:
        for k in order:
            if k in sec:
                f.write('== %s\n' % k)
                for l in cap(sec[k], k):
                    f.write(l + '\n')
    os.sync() if hasattr(os, 'sync') else None


if __name__ == '__main__':
    main()

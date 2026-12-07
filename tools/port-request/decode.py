#!/usr/bin/env python3
"""Reads a rooted-mode port request (the ports/requests/... file of a pull request, or the text of a GitHub issue, made by the
app's "Request a port for this phone") and prints what it holds.

    python tools/port-request/decode.py ports/requests/samsung/pa3q/sm-s938b-4fe6401c.md   (a pull request's file)
    python tools/port-request/decode.py issue.txt        (the issue's text in a file)
    python tools/port-request/decode.py < issue.txt      (or on standard input)
        the facts as readable lines, and a draft ports/device/<maker>/<device>/port.toml made from them
    python tools/port-request/decode.py --facts FILE     only the facts
    python tools/port-request/decode.py --summary FILE   a readable summary as Markdown: the rows the app showed, the floors,
                                                         what a port file is written from, then every fact
    python tools/port-request/decode.py --check FILE --path ports/requests/<maker>/<device>/<name>.md
        checks a pull request's file against the path it is added at; one line per check ("ok:", "FAIL:", "note:")

Exit codes: 0 done (for --check: nothing failed), 1 no block in the text, 2 the block does not unpack, 3 a check of --check
failed (a missing or broken block is a failed check there), 64 the arguments are wrong.

The facts are the block "asoft-port-1:<raw deflate in base64url, no padding>"; a pull request's file has it on one line in a
code fence, an older issue wrapped in lines of about 100 characters (the line ends do not matter). The file's name ends in the
first 8 hex digits of the SHA-256 of that block, prefix included. Standard library only; nothing is run or fetched.

Everything in the facts is text a stranger's phone typed. The draft keeps it out of the data: what cannot be checked here
stays a placeholder (maintainer, the engine commit, the tested SDK, the rows of [status], all untested as ports/README.md
asks), and what the facts suggest for the other tables is written as comments only. The summary puts it into code spans and
code blocks only, cut to a length. tools/port-request/ci.py runs --check and --summary for the repository's workflows.
"""
import base64
import hashlib
import re
import sys
import zlib

PREFIX = "asoft-port-1:"
HEADER = "# asoft port request, format 1"

# a block unpacks to at most this (ReportPack.decode's limit)
MAX_UNPACKED = 4 * 1024 * 1024
# what --check allows of a pull request's file: the file, the facts it unpacks to, and their lines. The app's own link
# carries about 4 KB; the limits leave room for a whole request that a maintainer adds by hand.
MAX_FILE = 64 * 1024
MAX_FACTS = 512 * 1024
MAX_FACT_LINES = 5000
# the summary: an untrusted value, a row list, a line of the facts, and the whole text are cut at these
MAX_VALUE = 160
MAX_ROWS = 130
MAX_FACT_LINE = 2000
MAX_HEAD = 40000
MAX_SUMMARY = 64000

# the line the app writes above a request whose facts did not fit in GitHub's link (PortRequest.attachNote)
ATTACH_NOTE = "> **The full facts did not fit in GitHub's link.**"


# ---- the block ----

_BLOCK = re.compile(re.escape(PREFIX) + r"([A-Za-z0-9_-][A-Za-z0-9_\s-]*)")


def find_blocks(text):
    """The letters (one string each, no spaces) of every asoft-port-1 block in text, in order."""
    # the letters start right after the prefix (an older issue names the prefix in its fold's title, with ")" after it)
    return [re.sub(r"\s+", "", m.group(1)) for m in _BLOCK.finditer(text)]


def find_block(text):
    """The block's letters of the first asoft-port-1 block in text, or None."""
    blocks = find_blocks(text)
    return blocks[0] if blocks else None


def unpack(block, limit=MAX_UNPACKED):
    """The facts text a block holds. ValueError (or zlib.error) when it does not unpack or is more than limit bytes."""
    data = base64.urlsafe_b64decode(block + "=" * (-len(block) % 4))
    d = zlib.decompressobj(-15)
    out = d.decompress(data, limit + 1)
    if len(out) > limit:
        raise ValueError("the block unpacks to more than %d bytes" % limit)
    if not d.eof:
        raise ValueError("the block is cut short")
    return out.decode("utf-8")


def short_hash(s):
    """The first 8 hex digits of the SHA-256 of s (PortRequest.shortHash)."""
    return hashlib.sha256(s.encode("utf-8")).hexdigest()[:8]


# ---- the facts ----

def sections(text):
    """Section name to its lines, in order; lines before the first [section] are the header and are not kept."""
    out = {}
    current = None
    for line in text.split("\n"):
        if line.startswith("[") and line.endswith("]"):
            current = line[1:-1]
            out.setdefault(current, [])
        elif current is not None and line != "":
            out[current].append(line)
    return out


def get(facts, section, key, default=""):
    prefix = key + "="
    for line in facts.get(section, []):
        if line.startswith(prefix):
            return line[len(prefix):]
    return default


def every(facts, section, key):
    """The values of all "key=value" lines of a section."""
    prefix = key + "="
    return [line[len(prefix):] for line in facts.get(section, []) if line.startswith(prefix)]


_JAVA_SPACE = "".join(chr(c) for c in range(33))


def _trim(s):
    """Java's String.trim."""
    return s.strip(_JAVA_SPACE)


def _or(s, other):
    """PortRequest.or: s trimmed, or other when there is nothing."""
    return other if s is None or _trim(s) == "" else _trim(s)


def slug(s, empty):
    """s as a file or folder name (PortRequest.slug): lower case letters, digits, . _ - only; empty when nothing is left."""
    t = _trim(s or "").lower()
    t = re.sub(r"[^a-z0-9._-]+", "-", t)
    t = re.sub(r"\.{2,}", "-", t)
    t = re.sub(r"-{2,}", "-", t)
    t = re.sub(r"^[-.]+|[-.]+$", "", t)
    return t or empty


def request_kind(facts, text="", path=None):
    """"update" or "new": the facts' kind= line, else the file's name, else the title in the text."""
    kind = get(facts, "request", "kind", None)
    if kind in ("update", "new"):
        return kind
    if path is not None:
        return "update" if re.search(r"-update-[0-9a-f]{8}\.md$", path) else "new"
    return "update" if re.search(r"(?m)^# Rooted mode port update: ", text) else "new"


def request_reason(facts, text=""):
    """An update's reason: the facts' reason= line, else what the brief line says after "Update:"; None when there is none."""
    reason = get(facts, "request", "reason", None)
    if reason is not None:
        return reason
    m = re.search(r"(?m)\. Floors: (?:pass|fail|not read)\. Update: (.*)\.[ \t\r]*$", text)
    return m.group(1) if m else None


# ---- the floors no port can change (PortRequest.floors) ----

def _number(s):
    if s is None:
        return None
    t = _trim(s)
    return int(t) if re.fullmatch(r"[+-]?[0-9]{1,18}", t) else None


def floors(facts):
    """(what, result, detail, hard) for each floor, hard ones first; result is "pass", "fail" or "not read"."""
    out = []
    pac = get(facts, "host", "pac", None)
    out.append(("Pointer authentication (PAC)",
                "not read" if pac is None or pac == "unknown" else "pass" if pac.startswith("yes") else "fail",
                "" if pac is None else pac.split(",")[0], True))
    page = _number(get(facts, "host", "page", None))
    unread = page is None or page < 0
    out.append(("Memory pages of 16 KB or smaller", "not read" if unread else "pass" if page <= 16384 else "fail",
                "" if unread else str(page), True))
    va = _number(get(facts, "host", "va_bits", None))
    unread = va is None or va < 0
    out.append(("An address space of 39 bits or more", "not read" if unread else "pass" if va >= 39 else "fail",
                "" if unread else "%d bits" % va, True))
    sec = get(facts, "host", "seccomp", None)
    out.append(("System-call trapping (seccomp)",
                "not read" if sec is None or sec == "unknown" else "pass" if sec == "yes" else "fail", sec or "", True))
    kgsl = get(facts, "gpu", "kgsl_node", None)
    model = get(facts, "gpu", "gpu_model", None)
    adreno = model is not None and "adreno" in model.lower()
    out.append(("An Adreno GPU through KGSL", "not read" if kgsl is None else "pass" if kgsl == "yes" and adreno else "fail",
                ("" if kgsl is None else "kgsl " + kgsl) + ("" if not model else ", " + model), True))
    out.append(("Root", "pass", "this request ran as root", True))
    mem = get(facts, "host", "exec_memfd", None)
    out.append(("Code from shared memory, as the app",
                "not read" if mem is None or mem == "unknown" else "pass" if mem == "yes" else "fail", mem or "", False))
    dma = get(facts, "gpu", "udmabuf", None)
    out.append(("/dev/udmabuf", "not read" if dma is None else "pass" if dma == "yes" else "fail", dma or "", False))
    return out


def floors_verdict(rows):
    """Of the hard floors: "pass" when every one was read and passed, "fail" for any that failed, else "not read"."""
    unread = False
    for _, result, _, hard in rows:
        if not hard:
            continue
        if result == "fail":
            return "fail"
        unread = unread or result == "not read"
    return "not read" if unread else "pass"


# ---- the words the app writes around the block ----

def rates(modes):
    """"60/120" from "1440x3120@60,1440x3120@120" (PortRequest.rates)."""
    out = []
    for m in (modes or "").split(","):
        at = m.find("@")
        if at > 0 and m[at + 1:] not in out:
            out.append(m[at + 1:])
    return "/".join(out)


def summary_rows(facts, kind, reason):
    """The rows the app shows before GitHub opens (PortRequest.summaryRows): (name, value). The last one is the Why row."""
    def phone(key, other="?"):
        return _or(get(facts, "phone", key, None), other)
    manager = get(facts, "root", "manager_app", None)
    hz = rates(get(facts, "display", "panel_modes", None))
    return [
        ("Phone", "%s (%s), %s" % (phone("ro.product.model"), phone("ro.product.device"), phone("ro.product.manufacturer"))),
        ("SoC", "%s %s, platform %s" % (phone("ro.soc.manufacturer"), phone("ro.soc.model"), phone("ro.board.platform"))),
        ("Android", "%s (SDK %s)" % (phone("ro.build.version.release"), phone("ro.build.version.sdk"))),
        ("Kernel", phone("kernel")),
        ("Root", "%s, su %s, SELinux %s" % (_or(manager, "?"), _or(get(facts, "root", "su_version", None), "?"),
                                            _or(get(facts, "host", "selinux", None), "?"))),
        ("GPU", "%s, kgsl %s, udmabuf %s" % (_or(get(facts, "gpu", "gpu_model", None), "no kgsl model"),
                                             _or(get(facts, "gpu", "kgsl_node", None), "?"),
                                             _or(get(facts, "gpu", "udmabuf", None), "?"))),
        ("Panel", "%s%s, density %s" % (_or(get(facts, "display", "panel_size", None), "?"), ", %s Hz" % hz if hz else "",
                                        _or(get(facts, "display", "panel_density", None), "?"))),
        ("Why", _or(reason, "no reason was given") if kind == "update" else ""),
    ]


def title(facts, kind):
    """The request's title (PortRequest.title)."""
    model = _or(get(facts, "phone", "ro.product.model", None), "unknown phone")
    return ("Rooted mode port update: " if kind == "update" else "Rooted mode port request: ") + model


def brief(facts):
    """The line above the block (PortRequest.brief), without an update's reason."""
    def phone(key):
        return _or(get(facts, "phone", key, None), "?")
    return "%s (%s), %s %s, Android %s (SDK %s). Floors: %s." % (
        phone("ro.product.model"), phone("ro.product.device"), phone("ro.soc.manufacturer"), phone("ro.soc.model"),
        phone("ro.build.version.release"), phone("ro.build.version.sdk"), floors_verdict(floors(facts)))


# ---- untrusted text ----

def plain(s, limit=MAX_VALUE):
    """Untrusted text as one line: whatever is not a printable character (line ends, controls, marks that turn the reading
    direction) becomes a space, and the line is cut at limit."""
    t = "".join(c if c.isprintable() else " " for c in s)
    return t if len(t) <= limit else t[:max(0, limit - 3)] + "..."


def code(s, limit=MAX_VALUE):
    """An untrusted value as a Markdown code span, the only place the summary puts one outside the code block of the facts.
    A code span shows its text as it is (no markup, no HTML, no link, no mention), and nothing but a backtick ends it, so
    backticks become apostrophes; < > & need no escape there and would show as written if they had one."""
    t = plain(s, limit).replace("`", "'")
    return "`" + t + "`" if t.strip() else "(empty)"


def cell(s, limit=MAX_VALUE):
    """code() for a table cell: a pipe would end the cell even inside a code span."""
    return code(s, limit).replace("|", "\\|")


def codes(values, limit=40):
    """Several untrusted values as code spans in one line; past limit only their count is said."""
    shown = ", ".join(code(v) for v in values[:limit])
    return shown + (" and %d more" % (len(values) - limit) if len(values) > limit else "")


def fenced(lines):
    """Lines as a fenced code block; the fence is longer than any run of backticks in them."""
    longest = max([len(m) for line in lines for m in re.findall(r"`+", line)] or [0])
    fence = "`" * max(3, longest + 1)
    return [fence + "text"] + lines + [fence]


# ---- what the sections say ----

# The zone names of ports/soc/qcom/_family.toml, the one SoC layer there is: key, what it is, names. A name that ends in -
# is the start of a zone's type, any other is the whole type.
ZONE_GROUPS = (
    ("zone_cpu", "CPU", ("cpu-", "cpuss-")),
    ("zone_gpu", "GPU", ("gpuss-",)),
    ("zone_ddr", "memory", ("ddr",)),
    ("zone_xo", "board crystal", ("xo-therm",)),
)
# what a zone kind starts with to be a candidate for each key on a phone the layer's names do not fit
ZONE_WORDS = (("zone_cpu", "cpu"), ("zone_gpu", "gpu"), ("zone_ddr", "ddr"), ("zone_xo", "xo"))

_ZONE_LINE = re.compile(r"^(.*?)(?: n=([0-9]{1,6}))?(?: trips=([0-9,]{1,400}))?$")
_ZONE_COUNT = re.compile(r"^([^ =]+)=([0-9]{1,6})$")


def thermal(facts):
    """(zones, kinds, counts): the zones= value or None; [(kind, n, trips)] as PortProbe.thermal wrote them, digits as #;
    and [(prefix, n)] when a shortened request has only counts per prefix."""
    zones = None
    kinds = []
    counts = []
    for line in facts.get("thermal", []):
        if line.startswith("zones="):
            zones = line[len("zones="):]
        elif line.startswith("more_kinds="):
            continue
        elif _ZONE_COUNT.match(line):
            m = _ZONE_COUNT.match(line)
            counts.append((m.group(1), int(m.group(2))))
        else:
            m = _ZONE_LINE.match(line)
            kinds.append((m.group(1), int(m.group(2) or 1), [t for t in (m.group(3) or "").split(",") if t]))
    return zones, kinds, counts


def zone_matches(kind, name):
    return kind.startswith(name) if name.endswith("-") else kind == name


def zone_group(kind):
    """(key, name) of the SoC layer's zone name a kind matches, or None."""
    for key, _, names in ZONE_GROUPS:
        for name in names:
            if zone_matches(kind, name):
                return key, name
    return None


_ZONE_NAME = re.compile(r"[a-z][a-z0-9_-]{1,31}")


def zone_candidates(kinds, word):
    """(names, unnamed): what a port could name the zone kinds by that start with word. A kind without a number is its whole
    name; one with numbers is named by its start up to the first number when that ends in -; any other kind cannot be named."""
    names = []
    unnamed = []
    for kind, _, _ in kinds:
        if not kind.lower().startswith(word):
            continue
        name = kind if "#" not in kind else kind.split("#")[0]
        if ("#" in kind and not name.endswith("-")) or not _ZONE_NAME.fullmatch(name):
            unnamed.append(kind)
        elif name not in names:
            names.append(name)
    return names, unnamed


_INPUT_LINE = re.compile(r'^device="(.*)"((?: [A-Z][A-Z0-9_]*)*)$')
_ROLES = (("ABS_MT_POSITION_X", "touch panel"), ("KEY_VOLUMEUP", "volume up key"), ("KEY_VOLUMEDOWN", "volume down key"),
          ("KEY_POWER", "power key"), ("FF_PERIODIC", "vibrator"))


def inputs(facts):
    """[(name, [events])] of the input section's device lines."""
    out = []
    for line in facts.get("input", []):
        m = _INPUT_LINE.match(line)
        if m:
            out.append((m.group(1), m.group(2).split()))
    return out


def backlights(facts):
    """[(name, max_brightness)] of the display section."""
    out = []
    for value in every(facts, "display", "backlight"):
        m = re.match(r"^(.*) max_brightness=(.*)$", value)
        out.append((m.group(1), m.group(2)) if m else (value, ""))
    return out


_HIDL = re.compile(r"^([A-Za-z0-9_.]+)@([0-9.]+)::([A-Za-z0-9_]+)/(.+)$")
_AIDL = re.compile(r"^([A-Za-z0-9_.]+)\.(I[A-Za-z0-9_]+)/(.+)$")


def hal_parts(name):
    """(format, package, version, interface, instance) of a HAL name, or None."""
    m = _HIDL.match(name)
    if m:
        return "hidl", m.group(1), m.group(2), m.group(3), m.group(4)
    m = _AIDL.match(name)
    if m:
        return "aidl", m.group(1), None, m.group(2), m.group(3)
    return None


def hals(facts):
    """[(name, registered, declared format or None)] of the hal section, in first-seen order."""
    seen = {}
    for name in every(facts, "hal", "registered"):
        seen.setdefault(name, [False, None])[0] = True
    for value in every(facts, "hal", "declared"):
        fmt, _, name = value.partition(" ")
        seen.setdefault(name, [False, None])[1] = fmt
    return [(name, v[0], v[1]) for name, v in seen.items()]


def hal_of(facts, package, interface):
    """The parts of every HAL name of one interface: [(format, package, version, interface, instance)]."""
    out = []
    for name, _, _ in hals(facts):
        p = hal_parts(name)
        if p and p[1] == package and p[3] == interface and p not in out:
            out.append(p)
    return out


def services(facts):
    """[(name, state)] of the init section."""
    out = []
    for line in facts.get("init", []):
        name, eq, state = line.rpartition("=")
        if eq and name != "not_running":
            out.append((name, state))
    return out


def nodes(facts):
    """Path to "yes" or "no" for the files the app looked for, in order."""
    out = {}
    for line in facts.get("nodes", []):
        path, eq, there = line.rpartition("=")
        if eq and path.startswith("/") and there in ("yes", "no"):
            out[path] = there
    return out


# ---- the summary ----

def _pick(names, words):
    """The first name with one of words in it, else None."""
    for name in names:
        if any(w in name.lower() for w in words):
            return name
    return None


def summary(facts_text, text="", path=None):
    """A request as Markdown for a reader on GitHub: the rows the app showed, the floors, what a port file is written from,
    and all facts. facts_text is what the block unpacked to; text is the request's own text (for an update's reason)."""
    facts = sections(facts_text)
    kind = request_kind(facts, text, path)
    reason = request_reason(facts, text)
    out = []
    model = _or(get(facts, "phone", "ro.product.model", None), "unknown phone")
    out.append("## Rooted mode port %s: %s" % ("update" if kind == "update" else "request", code(model)))
    out.append("")
    out.append("Read-only facts about this phone, made by the app; the person who sent this read them before GitHub opened. "
               "Whatever is in `code` is the phone's own text: nobody has checked it.")
    out.append("")
    out.append("| | |")
    out.append("|---|---|")
    for name, value in summary_rows(facts, kind, reason):
        if name != "Why":
            out.append("| %s | %s |" % (name, cell(value)))
        elif kind == "update":
            out.append("| Why | update of a port: %s |" % cell(value))
        else:
            out.append("| Why | this phone has no port |")
    out.append("")
    rows = floors(facts)
    out.append("**Floors no port can change: %s.**" % floors_verdict(rows))
    out.append("")
    out.append("| Floor | Result | This phone |")
    out.append("|---|---|---|")
    for what, result, detail, hard in rows:
        if hard:
            out.append("| %s | %s | %s |" % (what, result, cell(detail) if detail else ""))
    also = ["%s: %s" % (what, code(detail) if detail else "not read") for what, _, detail, hard in rows if not hard]
    out.append("")
    out.append("Also read (these stop nothing): " + "; ".join(also) + ".")
    request = [line for line in facts.get("request", []) if not line.startswith(("kind=", "reason="))]
    if request:
        out.append("")
        out.append("About the request itself (the port it updates, what could not be read, how many lines the privacy "
                   "filter dropped): " + codes(request) + ".")
    if text and ATTACH_NOTE in text:
        out.append("")
        out.append("This is a shortened request: the full facts did not fit in GitHub's link, and the file with all of "
                   "them belongs to the pull request's description or the issue.")
    out.append("")
    out.append("### What a port file is written from")
    out.append("")
    out.extend(_summary_sections(facts))
    # all facts, with what is left of the size
    head = "\n".join(out)
    if len(head) > MAX_HEAD:
        kept = []
        size = 0
        for line in out:
            size += len(line) + 1
            if size > MAX_HEAD:
                break
            kept.append(line)
        out = kept + ["", "(The summary is cut here: it is longer than %d characters.)" % MAX_HEAD]
        head = "\n".join(out)
    lines = [plain(line, MAX_FACT_LINE) for line in facts_text.split("\n")]
    room = MAX_SUMMARY - len(head) - 400
    shown = []
    for line in lines:
        room -= len(line) + 1
        if room < 0:
            break
        shown.append(line)
    out.append("")
    out.append("<details><summary>All facts (%d lines)</summary>" % len(lines))
    out.append("")
    out.extend(fenced(shown))
    if len(shown) < len(lines):
        out.append("")
        out.append("%d more lines are not shown; `python tools/port-request/decode.py --facts FILE` prints all."
                   % (len(lines) - len(shown)))
    out.append("")
    out.append("</details>")
    return "\n".join(out) + "\n"


def _summary_sections(facts):
    out = []
    # the CPU clusters
    cpu = facts.get("cpu", [])
    if cpu:
        out.append("**CPU clusters:** " + codes(cpu) + ".")
        out.append("")
    # thermal
    zones, kinds, counts = thermal(facts)
    if kinds:
        out.append("**Thermal zones:** %s zones, %d kinds (a `#` stands for a number; trips in whole degrees). The last "
                   "column is the name of `ports/soc/qcom/_family.toml` the kind matches." % (code(zones or "?"), len(kinds)))
        out.append("")
        out.append("| Kind | Zones | Trips | Matches |")
        out.append("|---|---|---|---|")
        for kind, n, trips in kinds[:MAX_ROWS]:
            group = zone_group(kind)
            out.append("| %s | %d | %s | %s |" % (cell(kind), n, ", ".join(trips),
                                                  "`thermal.%s` by `%s`" % group if group else ""))
        if len(kinds) > MAX_ROWS:
            out.append("")
            out.append("%d more kinds are in the facts below." % (len(kinds) - MAX_ROWS))
        out.append("")
        seen = []
        for _, _, names in ZONE_GROUPS:
            for name in names:
                n = sum(count for kind, count, _ in kinds if zone_matches(kind, name))
                seen.append("`%s` %s" % (name, "%d zones" % n if n else "none"))
        out.append("Zones by that layer's names (a name that ends in `-` is a prefix, any other the whole type): "
                   + ", ".join(seen) + ".")
        out.append("")
    elif counts:
        out.append("**Thermal zones:** %s zones; this request was shortened to counts per prefix: %s."
                   % (code(zones or "?"), ", ".join("%s %d" % (code(p), n) for p, n in counts[:MAX_ROWS])))
        out.append("")
    else:
        out.append("**Thermal zones:** none in the facts.")
        out.append("")
    # input
    devices = inputs(facts)
    if devices:
        out.append("**Input devices** (`ABS_MT_POSITION_X`: a touch panel; `KEY_*`: the keys; `FF_PERIODIC`: a vibrator; "
                   "a device with none of them is a sensor or a switch, and the light sensor is named from those):")
        out.append("")
        out.append("| Device | Events | What it is |")
        out.append("|---|---|---|")
        for name, events in devices[:MAX_ROWS]:
            roles = [role for event, role in _ROLES if event in events]
            out.append("| %s | %s | %s |" % (cell(name), ", ".join("`%s`" % e for e in events), ", ".join(roles)))
        out.append("")
        counted = [line for line in facts.get("input", []) if not line.startswith("device=")]
        if counted:
            out.append("Counts: " + codes(counted) + ".")
            out.append("")
    else:
        out.append("**Input devices:** none in the facts.")
        out.append("")
    # backlight
    lights = backlights(facts)
    out.append("**Backlights:** " + (", ".join("%s (max_brightness %s)" % (code(n), code(m)) for n, m in lights[:20])
                                     if lights else "none in the facts") + ".")
    out.append("")
    # HAL
    interfaces = hals(facts)
    if interfaces:
        out.append("**HAL interfaces** (of the four the engine talks to: Wi-Fi's supplicant, Bluetooth, the composer, the "
                   "camera provider; registered: up when the facts were read; declared: named by the phone's manifests):")
        out.append("")
        out.append("| Interface | Registered | Declared |")
        out.append("|---|---|---|")
        for name, registered, declared in interfaces[:MAX_ROWS]:
            out.append("| %s | %s | %s |" % (cell(name), "yes" if registered else "no", cell(declared) if declared else "no"))
        out.append("")
        only = get(facts, "hal", "declared_only", None)
        if only is not None:
            out.append("Left out when the request was shortened: %s interfaces that are only declared." % code(only))
            out.append("")
    else:
        out.append("**HAL interfaces:** none in the facts.")
        out.append("")
    # init
    init = services(facts)
    if init:
        out.append("**Init services** (the ones with composer, zygote or perf in the name): "
                   + ", ".join("%s %s" % (code(n), code(s)) for n, s in init[:MAX_ROWS])
                   + (" and %d more" % (len(init) - MAX_ROWS) if len(init) > MAX_ROWS else "") + ".")
    else:
        out.append("**Init services:** none in the facts.")
    left = get(facts, "init", "not_running", None)
    if left is not None:
        out.append("Left out when the request was shortened: %s services that are not running." % code(left))
    out.append("")
    # files
    files = nodes(facts)
    there = [p for p, v in files.items() if v == "yes"]
    missing = [p for p, v in files.items() if v == "no"]
    if files:
        out.append("**Files** (only whether each is there was read, never what is in it):")
        out.append("")
        out.append("- there: " + (codes(there, MAX_ROWS) if there else "none"))
        checked = get(facts, "nodes", "checked", None)
        if checked is not None:
            out.append("- not there: left out when the request was shortened (%s were looked for)" % code(checked))
        else:
            out.append("- not there: " + (codes(missing, MAX_ROWS) if missing else "none"))
    else:
        out.append("**Files:** none in the facts.")
    out.append("")
    # radio and Wi-Fi
    radio = facts.get("radio", [])
    out.append("**QRTR:** " + ("protocol %s, nodes: %s" % (code(get(facts, "radio", "qrtr_protocol", "?")),
                                                          codes(every(facts, "radio", "qrtr_node")) or "none")
                               if radio else "not in the facts") + ".")
    out.append("")
    wifi = every(facts, "wifi", "interface")
    out.append("**Wi-Fi interface:** " + (codes(wifi) if wifi else "none seen")
               + ("; %s other network interfaces were only counted" % code(get(facts, "wifi", "other_interfaces"))
                  if get(facts, "wifi", "other_interfaces", None) is not None else "") + ".")
    return out


# ---- the draft port file ----

_MATCH_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]{1,30}")
_INPUT_NAME = re.compile(r"[A-Za-z0-9_.-]{2,40}")
_SERVICE_NAME = re.compile(r"[a-z][A-Za-z0-9._-]{3,79}")
_WIFI_NAME = re.compile(r"[a-z][a-z0-9_.-]{1,14}")
_HAL_INSTANCE = re.compile(r"[a-z][a-z0-9_]{1,30}")


def model_prefix(model):
    """A model without its last letter (SM-S938B is SM-S938), the way Samsung's regional letters are; else the model."""
    return model[:-1] if re.search(r"[0-9][A-Z]$", model) else model


def _quoted(s):
    """Untrusted text as a TOML string on one line."""
    return '"' + plain(s, 60).replace("\\", "\\\\").replace('"', '\\"') + '"'


def _strings(items):
    return "[" + ", ".join('"%s"' % i for i in items) + "]"


def draft(facts):
    """(path under ports/, text) of a draft port file, from the facts."""
    model = get(facts, "phone", "ro.product.model", "unknown")
    device = get(facts, "phone", "ro.product.device", "unknown")
    soc = get(facts, "phone", "ro.soc.model", "unknown")
    maker = re.sub(r"[^a-z0-9-]+", "-", get(facts, "phone", "ro.product.manufacturer", "unknown").lower()).strip("-") or "unknown"
    sdk = get(facts, "phone", "ro.build.version.sdk", "")
    sdk = sdk if re.fullmatch(r"[0-9]{1,3}", sdk) else ""
    size = re.fullmatch(r"([0-9]{3,5})x([0-9]{3,5})", get(facts, "display", "panel_size", ""))
    width, height = size.groups() if size else ("0", "0")
    hz_seen = [float(r) for r in re.findall(r"@([0-9]{1,4}(?:\.[0-9]{1,4})?)", get(facts, "display", "panel_modes"))]
    hz = int(round(max(hz_seen))) if hz_seen else 60
    density = get(facts, "display", "panel_density", "")
    density = "this panel's density is " + density if re.fullmatch(r"[0-9]{2,4}", density) else "the density was not read"

    def name_or_unknown(value, prop):
        # a name the format's pattern refuses is not written as data
        if _MATCH_NAME.fullmatch(value):
            return value, ""
        return "unknown", "      # %s does not fit the format's names: %s" % (prop, plain(value, 80))

    prefix, prefix_note = name_or_unknown(model_prefix(model), "ro.product.model")
    device_name, device_note = name_or_unknown(device, "ro.product.device")
    soc_name, soc_note = name_or_unknown(soc, "ro.soc.model")
    path = "device/%s/%s/port.toml" % (maker, device_name if not device_note else slug(device, "unknown"))
    text = "\n".join([
        "# Draft from a port request. Check every line; the rows of [status] are what YOU saw on the phone, not what it could do.",
        "",
        "[port]",
        "format     = 1",
        "name       = %s      # the marketing name, without the maker" % _quoted(model),
        'maintainer = "your-github-name"      # the person who owns this phone',
        'tier       = "experimental"',
        'runtime    = "000000000000"      # the first 12 characters of the engine commit you ran',
        "tested_sdk = []                  # [%s, %s] after you have run it" % (sdk or "SDK", sdk or "SDK"),
        "",
        "[match]",
        'model_prefix = ["%s"]%s' % (prefix, prefix_note),
        'device       = "%s"%s' % (device_name, device_note),
        'soc          = "%s"%s' % (soc_name, soc_note),
        "",
        "[panel]",
        "width  = %s" % width,
        "height = %s" % height,
        "hz     = %d" % hz,
        "scale  = 3                       # iPhone Pro models are 3x; %s" % density,
        "",
        "[status]",
    ] + ['%-6s = "untested"' % row for row in
         ("boot", "touch", "gpu3d", "audio", "wifi", "calls", "sms", "data", "camera", "return")]
        + [""] + hints(facts)) + "\n"
    return path, text


def _hint(key, width, value, note=""):
    return "# %-*s = %s%s" % (width, key, value, "    # " + note if note else "")


def _names(values, limit=12):
    """Untrusted names in a comment line."""
    shown = ", ".join(plain(v, 60) for v in values[:limit])
    return shown + (" and %d more" % (len(values) - limit) if len(values) > limit else "")


def hints(facts):
    """What the facts suggest for the data tables of a port file, as TOML comment lines only: a "# key = value" line is a
    candidate that fits the key's pattern in ports/schema/port-1.toml, an indented line is something to know. Nothing here
    is data until someone has checked it on the phone and taken the # off."""
    out = [
        "# ---- Hints from the request's facts ----",
        "# Everything below is a comment: nothing the phone said is data until someone has checked it. A line",
        "# \"# key = value\" is a candidate for that key of ports/schema/port-1.toml: check it on the phone, then write it",
        "# under its table without the #. Leave out a key that a layer file named in [port] uses",
        "# (ports/vendor/<name>/rom.toml, ports/soc/<name>/_family.toml) already gives with the same value.",
    ]
    files = nodes(facts)

    def there(path):
        return files.get(path) == "yes"

    def node_hint(key, width, path, extra=""):
        if path not in files:
            return "#   %s: %s was not looked for or the answer was cut" % (key, path)
        if there(path):
            return _hint(key, width, '"%s"' % path, "the file is there" + extra)
        return "#   %s: %s is not there" % (key, path)

    # thermal
    zones, kinds, counts = thermal(facts)
    out += ["#", "# [thermal]"]
    if kinds:
        for key, word in ZONE_WORDS:
            names, unnamed = zone_candidates(kinds, word)
            seen = ["%s (%d)" % (plain(k, 40), n) for k, n, _ in kinds if k.lower().startswith(word)]
            note = "zone kinds and how many: " + ", ".join(seen[:8]) if seen else 'no zone kind starts with "%s"' % word
            if unnamed:
                note += "; no fixed name for: " + _names(unnamed, 4)
            out.append(_hint(key, 8, _strings(names[:6]), note))
        trips = sorted({int(t) for k, _, ts in kinds if k.lower().startswith("cpu") for t in ts if t.isdigit()})
        if trips:
            out.append("#   the kernel's trips of the cpu kinds, whole degrees: %s. skin, soc, battery and heat are in tenths"
                       % ", ".join(str(t) for t in trips))
            out.append("#   of a degree and come from runs on the phone, not from these; looser than the default needs reviewed.")
    elif counts:
        out.append("#   the request was shortened: only counts per prefix are left (%s)"
                   % ", ".join("%s %d" % (plain(p, 30), n) for p, n in counts[:12]))
    else:
        out.append("#   no thermal zones in the facts")
    out.append(node_hint("case_board", 12, "/sys/class/sec/sec-ap-thermistor/temperature", "; tenths of a degree"))
    out.append(node_hint("case_charger", 12, "/sys/class/power_supply/battery/lrp", "; tenths of a degree"))

    # battery
    out += ["#", "# [battery]"]
    battery = "/sys/class/power_supply/battery/"
    if there(battery + "cycle_count"):
        out.append("#   cycle_node: cycle_count is there, which is tried first; nothing to write")
    elif there(battery + "battery_cycle"):
        out.append(_hint("cycle_node", 12, '"battery_cycle"', "cycle_count is not there, battery_cycle is"))
    else:
        out.append("#   cycle_node: neither cycle_count nor battery_cycle was seen")
    if there(battery + "siop_level"):
        out.append(_hint("charge_limit", 12, '"%ssiop_level"' % battery, "the file is there; the host writes 0 to 100 to it"))
    else:
        out.append("#   charge_limit: %ssiop_level is not there" % battery)
    other = [p for p in (battery + "charge_control_limit", "/sys/class/power_supply/bms/charge_cap") if there(p)]
    if other:
        out.append("#   also there: %s. Check what range it takes before naming it: the host writes 0 to 100." % ", ".join(other))

    # brightness
    out += ["#", "# [brightness]"]
    lights = backlights(facts)
    if lights:
        out.append("#   backlights: " + ", ".join("%s (max_brightness %s)" % (plain(n, 40), plain(m, 12)) for n, m in lights[:8]))
        out.append("#   halve_at lists a max_brightness whose upper half is a sun mode; only a run on the phone tells.")
    else:
        out.append("#   no backlight in the facts")

    # sensors, touch, haptics
    devices = inputs(facts)
    bare = [n for n, events in devices if not events]
    touch = [n for n, events in devices if "ABS_MT_POSITION_X" in events]
    shake = [n for n, events in devices if "FF_PERIODIC" in events]

    def name_hint(key, width, chosen, others, what, none):
        if chosen is None:
            return "#   %s: %s" % (key, none)
        if not _INPUT_NAME.fullmatch(chosen):
            return "#   %s: the name does not fit the format: %s" % (key, plain(chosen, 60))
        rest = [n for n in others if n != chosen]
        return _hint(key, width, '"%s"' % chosen, what + ("; also: " + _names(rest) if rest else ""))

    out += ["#", "# [sensors]"]
    light = _pick(bare, ("als", "light"))
    if light is not None:
        out.append(name_hint("als_name", 8, light, bare, "an input device with none of the events the app looks for", ""))
    elif bare:
        out.append("#   als_name: no device has als or light in its name; the ones with none of the events the app looks")
        out.append("#   for: " + _names(bare))
    else:
        out.append("#   als_name: every input device listed has a key, a touch position or a vibration effect")
    out += ["#", "# [touch]"]
    panel = _pick(touch, ("touchscreen",)) or _pick([n for n in touch if "pad" not in n.lower()], ("touch", "ts")) \
        or (touch[0] if touch else None)
    out.append(name_hint("ic_name", 11, panel, touch, "has ABS_MT_POSITION_X", "no input device has ABS_MT_POSITION_X"))
    wake = [p for p in files if there(p) and re.fullmatch(r"/sys/class/sec/tsp[a-z0-9_]{0,13}/enabled", p)]
    if wake:
        out.append(_hint("wake_dir", 11, '"/sys/class/sec"', "there: " + ", ".join(wake[:4])))
        out.append(_hint("wake_prefix", 11, '"tsp"'))
        out.append(_hint("wake_node", 11, '"enabled"'))
    else:
        out.append("#   wake_dir, wake_prefix, wake_node: /sys/class/sec/tsp*/enabled is not there; how this phone's touch")
        out.append("#   controller is woken is not in the facts")
    out += ["#", "# [haptics]"]
    out.append(name_hint("device_name", 11, shake[0] if shake else None, shake, "has FF_PERIODIC",
                         "no input device has FF_PERIODIC"))

    # gpu
    out += ["#", "# [gpu]"]
    kgsl = "/sys/class/kgsl/kgsl-3d0"
    model = plain(get(facts, "gpu", "gpu_model", ""), 40)
    if get(facts, "gpu", "kgsl_node", "") == "yes":
        out.append(_hint("dev", 5, '"/dev/kgsl-3d0"', "kgsl_node=yes" + (", gpu_model " + model if model else "")))
    else:
        out.append("#   dev: /dev/kgsl-3d0 is not there" + (" (gpu_model " + model + ")" if model else ""))
    under = [p[len(kgsl) + 1:] for p in files if there(p) and p.startswith(kgsl + "/")]
    if under:
        out.append(_hint("sysfs", 5, '"%s"' % kgsl, "there: " + ", ".join(under)))
    else:
        out.append("#   sysfs: nothing was seen under %s" % kgsl)

    # clocks
    out += ["#", "# [clocks]"]
    out.append(node_hint("cpu_limit_dir", 13, "/sys/devices/system/cpu/cpufreq_limit"))
    out.append(node_hint("gpu_cap", 13, "/sys/kernel/gpu/gpu_max_clock"))
    out.append(node_hint("gpu_cap_table", 13, "/sys/kernel/gpu/gpu_freq_table"))

    # watchdog
    out += ["#", "# [watchdog]"]
    dogs = [p for p in ("/dev/watchdog", "/dev/softdog") if there(p)]
    if not there("/dev/watchdog") and there("/dev/watchdog0"):
        dogs.insert(0, "/dev/watchdog0")
    seen = [p for p in ("/dev/watchdog", "/dev/watchdog0", "/dev/softdog") if there(p)]
    gone = [p for p in ("/dev/watchdog", "/dev/watchdog0", "/dev/softdog") if files.get(p) == "no"]
    out.append(_hint("devices", 7, _strings(dogs), "there: %s; not there: %s. An item also names what starts with it."
                     % (", ".join(seen) or "none", ", ".join(gone) or "none")))

    # the way back
    out += ["#", "# [back]"]
    init = services(facts)
    fit = [n for n, _ in init if _SERVICE_NAME.fullmatch(n)]
    composer = [n for n in fit if "composer" in n.lower()]
    out.append(_hint("composer", 12, _strings(composer[:6]), "init services with composer in the name"
                     if composer else "no init service with composer in its name was seen"))
    perf = [n for n, state in init if "perf" in n.lower() and state == "running" and n in fit]
    if perf:
        out.append("#   restart_services: running with perf in the name: " + _names(perf))
        out.append("#   Which of them the way back must start again is seen on a run, not here.")
    else:
        out.append("#   restart_services: no running init service with perf in its name was seen")
    extra = [(n, state) for n, state in init if "zygote" in n.lower() and n != "zygote" and n in fit]
    if extra:
        out.append(_hint("zygote_extra", 12, '"%s"' % extra[0][0], "a second zygote service (%s)" % plain(extra[0][1], 20)
                         + ("; also: " + _names([n for n, _ in extra[1:]]) if len(extra) > 1 else "")))
    else:
        out.append("#   zygote_extra: no zygote service but zygote itself was seen")
    out.append("#   launcher: not read (the app reads no list of apps); the home app's package is written by hand.")

    # bluetooth
    out += ["#", "# [bluetooth]"]
    out.append(node_hint("address_file", 12, "/mnt/vendor/efs/bluetooth/bt_addr"))
    hci = hal_of(facts, "android.hardware.bluetooth", "IBluetoothHci")
    hidl = [p for p in hci if p[0] == "hidl"]
    aidl = [p for p in hci if p[0] == "aidl"]
    if hidl:
        versions = sorted({p[2] for p in hidl})
        known = [v for v in versions if v in ("1.0", "1.1")]
        out.append(_hint("hal", 12, '"hidl"', "IBluetoothHci over HIDL, version " + ", ".join(plain(v, 8) for v in versions)))
        if known:
            out.append(_hint("hidl_max", 12, '"%s"' % known[-1]))
        instance = hidl[0][4]
        if _HAL_INSTANCE.fullmatch(instance):
            out.append(_hint("hal_instance", 12, '"%s"' % instance, "the default" if instance == "default" else ""))
    elif aidl:
        out.append("#   Only an AIDL IBluetoothHci is on this phone (%s.IBluetoothHci/%s)." % (aidl[0][1], plain(aidl[0][4], 30)))
        out.append("#   The format's bluetooth.hal has the one value \"hidl\": the engine's Bluetooth backend speaks HIDL. No HIDL")
        out.append("#   IBluetoothHci was seen here, registered or declared, so try Bluetooth on the phone before [status] says")
        out.append("#   anything about it. No key to write from these facts.")
    else:
        out.append("#   hal: no IBluetoothHci was seen, registered or declared")

    # wifi
    out += ["#", "# [wifi]"]
    wifi = [n for n in every(facts, "wifi", "interface") if _WIFI_NAME.fullmatch(n)]
    if wifi:
        out.append(_hint("interface", 19, '"%s"' % wifi[0], ("the default" if wifi[0] == "wlan0" else "not the default wlan0")
                         + ("; also: " + ", ".join(wifi[1:]) if len(wifi) > 1 else "")))
    else:
        out.append("#   interface: no Wi-Fi interface was seen")
    sup = hal_of(facts, "android.hardware.wifi.supplicant", "ISupplicant")
    sup_aidl = [p for p in sup if p[0] == "aidl"]
    if sup_aidl and _HAL_INSTANCE.fullmatch(sup_aidl[0][4]):
        out.append(_hint("supplicant_instance", 19, '"%s"' % sup_aidl[0][4], "ISupplicant over AIDL"
                         + (", the default" if sup_aidl[0][4] == "default" else "")))
    elif sup:
        out.append("#   Only a HIDL ISupplicant is on this phone. The format's wifi.supplicant has the one value \"aidl\":")
        out.append("#   the engine joins a network through the AIDL supplicant only. No key to write.")
    else:
        out.append("#   supplicant_instance: no android.hardware.wifi.supplicant.ISupplicant was seen, registered or declared")

    # modem
    out += ["#", "# [modem]"]
    qrtr = every(facts, "radio", "qrtr_node")
    out.append("#   QRTR: protocol %s, nodes: %s. The bind ids are found on the phone's modem, not read here."
               % (plain(get(facts, "radio", "qrtr_protocol", "not read"), 12), _names(qrtr, 6) if qrtr else "none"))
    return out


# ---- the check of a pull request's file ----

class Check:
    """What --check found: the lines to print, whether a check failed, and the facts when the block unpacked."""

    def __init__(self):
        self.lines = []
        self.failed = False
        self.text = None
        self.facts_text = None

    def ok(self, message):
        self.lines.append("ok: " + message)

    def fail(self, message):
        self.lines.append("FAIL: " + message)
        self.failed = True

    def note(self, message):
        self.lines.append("note: " + message)


REQUEST_PATH = re.compile(r"ports/requests/([^/]+)/([^/]+)/([^/]+)-([0-9a-f]{8})\.md")
PATH_SHAPE = "ports/requests/<maker>/<device>/<model>[-update]-<id>.md"


def check_request(data, path):
    """Checks a pull request's file (its bytes) against the path it is added at (relative to the repository, with /)."""
    c = Check()
    # the file
    if len(data) > MAX_FILE:
        c.fail("the file is %d bytes; a request file is at most %d" % (len(data), MAX_FILE))
        return c
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError:
        c.fail("the file is not UTF-8 text")
        return c
    if any((ord(ch) < 32 and ch not in "\n\r\t") or ord(ch) == 127 for ch in text):
        c.fail("the file has control characters; a request file is plain text")
        return c
    c.ok("the file is text of %d bytes (at most %d)" % (len(data), MAX_FILE))
    c.text = text
    # the path's shape
    m = REQUEST_PATH.fullmatch(path)
    parts = None
    if m and all(slug(part, "") == part for part in m.group(1, 2, 3)):
        parts = m.groups()
        c.ok("the path has the shape " + PATH_SHAPE)
    else:
        c.fail("the path is not %s in lower-case letters, digits, . _ and -: %s" % (PATH_SHAPE, plain(path, 200)))
    # the block
    shortened = any(line.startswith(ATTACH_NOTE) for line in text.split("\n"))
    blocks = find_blocks(text)
    if not blocks:
        if shortened:
            c.note("a shortened request without a block: the facts did not fit in GitHub's link at all. They are in the "
                   "file the pull request's description must carry; nothing of them can be checked here")
        else:
            c.fail("no %s block in the file" % PREFIX)
        return c
    if len(blocks) > 1:
        c.fail("the file has %d %s blocks; a request has one (the first is read)" % (len(blocks), PREFIX))
    block = blocks[0]
    try:
        facts_text = unpack(block, MAX_FACTS)
    except (ValueError, zlib.error) as e:
        c.fail("the block does not unpack: %s" % plain(str(e), 200))
        return c
    c.facts_text = facts_text
    c.ok("the block unpacks: %d characters packed, %d bytes of facts (at most %d)"
         % (len(block), len(facts_text.encode("utf-8")), MAX_FACTS))
    # the facts
    lines = facts_text.split("\n")
    facts = sections(facts_text)
    first = next((i for i, line in enumerate(lines) if line.startswith("[") and line.endswith("]")), len(lines))
    problems = []
    if lines[0] != HEADER:
        problems.append("they do not start with the line \"%s\"" % HEADER)
    if any(line not in ("", HEADER) for line in lines[:first]):
        problems.append("there is a line before the first [section]")
    if "phone" not in facts:
        problems.append("there is no [phone] section")
    if len(lines) > MAX_FACT_LINES:
        problems.append("they have %d lines, more than %d" % (len(lines), MAX_FACT_LINES))
    if any((ord(ch) < 32 and ch not in "\n\t") or ord(ch) == 127 for ch in facts_text):
        problems.append("they have control characters")
    if problems:
        c.fail("the facts are not what the app writes: " + "; ".join(problems))
    else:
        c.ok("the facts start with the header and have %d sections, %d lines" % (len(facts), len(lines)))
    # the path against the facts
    kind = None
    if parts:
        maker, device, front, ident = parts
        want_maker = slug(get(facts, "phone", "ro.product.manufacturer"), "unknown")
        want_device = slug(get(facts, "phone", "ro.product.device"), "unknown")
        want_model = slug(get(facts, "phone", "ro.product.model"), "phone")
        wrong = []
        if maker != want_maker:
            wrong.append("the maker folder is %s, the facts' maker gives %s" % (maker, want_maker))
        if device != want_device:
            wrong.append("the device folder is %s, the facts' device gives %s" % (device, want_device))
        if front == want_model:
            kind = "new"
        elif front == want_model + "-update":
            kind = "update"
        else:
            wrong.append("the name starts with %s, the facts' model gives %s or %s-update" % (front, want_model, want_model))
        if wrong:
            c.fail("the path is not this phone's: " + "; ".join(wrong))
        else:
            c.ok("the folders and the name are this phone's: %s/%s, %s" % (want_maker, want_device, want_model))
        said = get(facts, "request", "kind", None)
        if kind is None:
            pass
        elif said is None:
            c.note("the facts have no kind= line; by its name this is %s" % ("an update" if kind == "update" else "a new request"))
        elif said == kind:
            c.ok("the name and the facts' kind= agree: %s" % kind)
        else:
            c.fail("the name says %s, the facts' kind= says %s" % (kind, plain(said, 40)))
        want_id = short_hash(PREFIX + block)
        if ident == want_id:
            c.ok("the id in the name is the block's hash: %s" % ident)
        elif shortened:
            c.note("a shortened request (the full facts did not fit in GitHub's link): the id in the name, %s, is the hash "
                   "of the full block, which the pull request's description must carry as a file; the block here is the "
                   "shortened one (hash %s), so the two cannot be compared" % (ident, want_id))
        else:
            c.fail("the id in the name is %s, the block's hash is %s: the block or the name was changed" % (ident, want_id))
    elif shortened:
        c.note("a shortened request: the full facts did not fit in GitHub's link")
    # the words around the block
    if not shortened:
        said_kind = kind or request_kind(facts, text)
        head = "# " + title(facts, said_kind) + "\n\n" + brief(facts)
        tail = "\n\n```\n" + PREFIX + block + "\n```"
        got = text.replace("\r\n", "\n").rstrip("\n")
        as_app = got.startswith(head) and got.endswith(tail)
        middle = got[len(head):len(got) - len(tail)] if as_app else ""
        if as_app and (middle == "" if said_kind == "new" else re.fullmatch(r" Update: [^\n]*\.", middle) is not None):
            c.ok("the text around the block is what the app writes for these facts")
        else:
            c.note("the text around the block is not what the app writes for these facts (a title, one line, the block in "
                   "a code fence): read the file before merging")
    return c


# ---- the command line ----

USAGE = """usage: decode.py [--facts | --summary] [FILE]
       decode.py --check FILE --path ports/requests/<maker>/<device>/<name>.md
"""


def main(argv):
    for stream in (sys.stdin, sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    flags = set()
    names = []
    path = None
    args = list(argv)
    while args:
        a = args.pop(0)
        if a == "--path":
            if not args:
                sys.stderr.write(USAGE)
                return 64
            path = args.pop(0)
        elif a in ("--facts", "--summary", "--check"):
            flags.add(a)
        elif a.startswith("--"):
            sys.stderr.write(USAGE)
            return 64
        else:
            names.append(a)
    if len(flags) > 1 or len(names) > 1 or (("--check" in flags) != (path is not None)) or ("--check" in flags and not names):
        sys.stderr.write(USAGE)
        return 64
    if "--check" in flags:
        try:
            with open(names[0], "rb") as f:
                data = f.read(MAX_FILE + 1)
        except OSError as e:
            sys.stderr.write("cannot read %s: %s\n" % (names[0], e))
            return 64
        c = check_request(data, path)
        for line in c.lines:
            print(line)
        return 3 if c.failed else 0
    text = open(names[0], encoding="utf-8").read() if names else sys.stdin.read()
    block = find_block(text)
    if block is None:
        sys.stderr.write("no %s block in the text\n" % PREFIX)
        return 1
    try:
        facts_text = unpack(block)
    except (ValueError, zlib.error) as e:
        sys.stderr.write("the block does not unpack: %s\n" % e)
        return 2
    if "--summary" in flags:
        print(summary(facts_text, text), end="")
        return 0
    print("----- facts -----")
    print(facts_text)
    if "--facts" in flags:
        return 0
    path, toml = draft(sections(facts_text))
    print("----- draft ports/%s -----" % path)
    print(toml, end="")
    print("----- end -----")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

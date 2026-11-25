#!/usr/bin/env python3
"""Reads a rooted-mode port request (the text of a GitHub issue made by the app's "Request a port for this phone") and prints
what it holds: the facts as readable lines, and a draft ports/device/<maker>/<device>/port.toml made from them.

    python tools/port-request/decode.py issue.txt        (the issue's text in a file)
    python tools/port-request/decode.py < issue.txt      (or on standard input)
    python tools/port-request/decode.py --facts issue.txt     (only the facts)

The facts are the block "asoft-port-1:<raw deflate in base64url, no padding>" of the issue, wrapped in lines of about 100
characters (the line ends do not matter). Standard library only. The draft says what it could not know (maintainer, the engine
commit, the tested SDK, the rows of [status]); everything in [status] starts as untested, as ports/README.md asks.
"""
import base64
import re
import sys
import zlib

PREFIX = "asoft-port-1:"


def find_block(text):
    """The block's letters (one string, no spaces) of the first asoft-port-1 block in text, or None."""
    # the letters start right after the prefix (the issue names the prefix in its fold's title, with ")" after it)
    m = re.search(re.escape(PREFIX) + r"([A-Za-z0-9_-][A-Za-z0-9_\s-]*)", text)
    if not m:
        return None
    return re.sub(r"\s+", "", m.group(1))


def unpack(block):
    """The facts text a block holds."""
    data = base64.urlsafe_b64decode(block + "=" * (-len(block) % 4))
    return zlib.decompress(data, -15).decode("utf-8")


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


def model_prefix(model):
    """A model without its last letter (SM-S938B is SM-S938), the way Samsung's regional letters are; else the model."""
    return model[:-1] if re.search(r"[0-9][A-Z]$", model) else model


def draft(facts):
    """(path under ports/, text) of a draft port file, from the facts."""
    model = get(facts, "phone", "ro.product.model", "unknown")
    device = get(facts, "phone", "ro.product.device", "unknown")
    soc = get(facts, "phone", "ro.soc.model", "unknown")
    maker = re.sub(r"[^a-z0-9-]+", "-", get(facts, "phone", "ro.product.manufacturer", "unknown").lower()).strip("-") or "unknown"
    sdk = get(facts, "phone", "ro.build.version.sdk", "")
    size = get(facts, "display", "panel_size", "0x0")
    width, _, height = size.partition("x")
    rates = [float(r) for r in re.findall(r"@([0-9.]+)", get(facts, "display", "panel_modes"))]
    hz = int(round(max(rates))) if rates else 60
    path = "device/%s/%s/port.toml" % (maker, device)
    text = "\n".join([
        "# Draft from a port request. Check every line; the rows of [status] are what YOU saw on the phone, not what it could do.",
        "",
        "[port]",
        "format     = 1",
        'name       = "%s"      # the marketing name, without the maker' % model,
        'maintainer = "your-github-name"      # the person who owns this phone',
        'tier       = "experimental"',
        'runtime    = "000000000000"      # the first 12 characters of the engine commit you ran',
        "tested_sdk = []                  # [%s, %s] after you have run it" % (sdk or "SDK", sdk or "SDK"),
        "",
        "[match]",
        'model_prefix = ["%s"]' % model_prefix(model),
        'device       = "%s"' % device,
        'soc          = "%s"' % soc,
        "",
        "[panel]",
        "width  = %s" % (width or "0"),
        "height = %s" % (height or "0"),
        "hz     = %d" % hz,
        "scale  = 3                       # iPhone Pro models are 3x; check the density below",
        "",
        "[status]",
    ] + ['%-6s = "untested"' % row for row in
         ("boot", "touch", "gpu3d", "audio", "wifi", "calls", "sms", "data", "camera", "return")]) + "\n"
    return path, text


def main(argv):
    for stream in (sys.stdin, sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    only_facts = "--facts" in argv
    names = [a for a in argv if not a.startswith("--")]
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
    print("----- facts -----")
    print(facts_text)
    if only_facts:
        return 0
    path, toml = draft(sections(facts_text))
    print("----- draft ports/%s -----" % path)
    print(toml, end="")
    print("----- end -----")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

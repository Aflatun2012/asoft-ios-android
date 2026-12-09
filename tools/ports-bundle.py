#!/usr/bin/env python3
"""Writes ports/bundle.json: the port files of the repository in one file, which the app reads from GitHub so that a new
port reaches phones without a new app (ports/README.md, "A new port without a new app").

    python tools/ports-bundle.py            write ports/bundle.json
    python tools/ports-bundle.py --check    write nothing; exit 1 when ports/bundle.json differs from the folder
    python tools/ports-bundle.py --stdout   print what would be written

The file is {"format": 1, "files": {"<path under ports/>": "<text>", ...}}. It holds the device files
(device/<maker>/<device>/port.toml) and the layer files (vendor, soc, gpu, modem: <kind>/<name>/<file>.toml) and nothing
else: not the schema (the app only ever reads its own), not requests/, not flags.json, not the README. The output is the
same for the same folder: keys in order, LF line ends, one file per line, a line feed at the end. Run it again whenever a
file under ports/ changes; the app's tests fail when the file is out of date (PortBundleFileTest). Standard library only.

Exit codes: 0 done (--check: the file is current), 1 --check found a difference, 2 a file of ports/ is not readable text,
64 the arguments are wrong.
"""
import json
import os
import re
import sys

FORMAT = 1
LAYER_KINDS = ("vendor", "soc", "gpu", "modem")

_DEVICE = re.compile(r"device/[^/]+/[^/]+/port\.toml")
_LAYER = re.compile(r"(?:%s)/[^/]+/[^/]+\.toml" % "|".join(LAYER_KINDS))


def ports_dir():
    return os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "ports")


def collect(root):
    """{path under ports/: text with LF line ends} of every device file and layer file below root."""
    files = {}
    for top in ("device",) + LAYER_KINDS:
        base = os.path.join(root, top)
        for folder, _dirs, names in os.walk(base):
            for name in names:
                if not name.endswith(".toml"):
                    continue
                rel = os.path.relpath(os.path.join(folder, name), root).replace(os.sep, "/")
                if not (_DEVICE.fullmatch(rel) or _LAYER.fullmatch(rel)):
                    continue
                with open(os.path.join(folder, name), "rb") as f:
                    data = f.read()
                try:
                    files[rel] = data.decode("utf-8").replace("\r\n", "\n")
                except UnicodeDecodeError:
                    raise ValueError("%s is not UTF-8 text" % rel)
    return files


def render(files):
    """The text of bundle.json for files: the same bytes for the same files."""
    lines = ['{', ' "files": {']
    items = sorted(files.items())
    for i, (path, text) in enumerate(items):
        lines.append("  %s: %s%s" % (json.dumps(path), json.dumps(text, ensure_ascii=False), "," if i < len(items) - 1 else ""))
    lines.append(" },")
    lines.append(' "format": %d' % FORMAT)
    lines.append("}")
    return "\n".join(lines) + "\n"


def main(argv):
    flags = [a for a in argv if a.startswith("--")]
    if len(flags) != len(argv) or len(flags) > 1 or (flags and flags[0] not in ("--check", "--stdout")):
        sys.stderr.write(__doc__.split("\n\n")[0] + "\n")
        return 64
    root = ports_dir()
    try:
        text = render(collect(root))
    except (ValueError, OSError) as e:
        sys.stderr.write("cannot read ports/: %s\n" % e)
        return 2
    target = os.path.join(root, "bundle.json")
    if flags == ["--stdout"]:
        sys.stdout.buffer.write(text.encode("utf-8"))
        return 0
    if flags == ["--check"]:
        try:
            with open(target, "rb") as f:
                same = f.read() == text.encode("utf-8")
        except OSError:
            same = False
        if not same:
            sys.stderr.write("ports/bundle.json is out of date: run python tools/ports-bundle.py\n")
            return 1
        return 0
    with open(target, "wb") as f:
        f.write(text.encode("utf-8"))
    print("wrote ports/bundle.json")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

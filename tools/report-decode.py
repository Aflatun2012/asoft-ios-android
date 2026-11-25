#!/usr/bin/env python3
"""Unpacks the logs of a crash report issue made by the app ("Report on GitHub"): the block "asoft-log-1:<raw deflate in
base64url, no padding>", wrapped in lines of about 100 characters, under the fold "The logs at more length, packed".

    python tools/report-decode.py issue.txt      (the issue's text in a file)
    python tools/report-decode.py < issue.txt    (or on standard input)

Prints the logs, each under its "## <name>" line. Any other block of the same form (asoft-<kind>-<n>:) is printed the
same way, under a line that names its kind. Standard library only; nothing is run or fetched.
"""
import base64
import re
import sys
import zlib

# the letters start right after the colon; the fold's title names the kind without one, so it is not read as a block
BLOCK = re.compile(r"(asoft-[a-z]+-[0-9]+):([A-Za-z0-9_-][A-Za-z0-9_\s-]*)")
LIMIT = 4 * 1024 * 1024


def unpack(letters):
    letters = re.sub(r"\s+", "", letters)
    raw = base64.urlsafe_b64decode(letters + "=" * (-len(letters) % 4))
    d = zlib.decompressobj(-15)
    out = d.decompress(raw, LIMIT)
    if d.unconsumed_tail:
        raise ValueError("the block unpacks to more than 4 MB")
    if not d.eof:
        raise ValueError("the block is cut short")
    return out.decode("utf-8", "replace")


def main(argv):
    if len(argv) > 1:
        with open(argv[1], encoding="utf-8", errors="replace") as f:
            text = f.read()
    else:
        text = sys.stdin.read()
    found = 0
    for m in BLOCK.finditer(text):
        found += 1
        try:
            lines = unpack(m.group(2))
        except (ValueError, zlib.error) as e:
            sys.stderr.write("%s block %d does not unpack: %s\n" % (m.group(1), found, e))
            continue
        if found > 1 or m.group(1) != "asoft-log-1":
            print("=== %s ===" % m.group(1))
        print(lines)
    if not found:
        sys.stderr.write("no asoft-log-1 block in the text\n")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

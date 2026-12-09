#!/usr/bin/env python3
"""Reads a rooted-mode "how did it go" report (the text of the GitHub issue the app's "Report how it went" fills in) and prints
the [status] block of a port file that the report's answers make.

    python tools/port-request/status.py issue.txt      (the issue's text in a file)
    python tools/port-request/status.py < issue.txt    (or on standard input)

The report has one machine line, written by the app (PortStatusReport.machineLine):

    asoft-port-status-1: boot=ok touch=ok gpu3d=partial audio=untested wifi=untested calls=ok sms=ok data=ok camera=no return=ok

This script finds it, checks it (the ten rows of ports/schema/port-1.toml's [status], each once, each with ok, partial, no or
untested) and prints

    [status]
    boot   = "ok"
    ...

for the maintainer to read next to the report's other lines (which port, which Android, the free line) before changing a
port file. It changes no file and decides nothing: one person's report is one phone's answer. More than one machine line
that differ (a quoted reply, two reports in one text) is refused: take one report at a time.

Exit codes: 0 done, 1 no machine line in the text, 2 the line is not a valid one (or the text holds two different ones),
64 the arguments are wrong. Standard library only; nothing is run or fetched.
"""
import re
import sys

NAME = "asoft-port-status-1:"
ROWS = ("boot", "touch", "gpu3d", "audio", "wifi", "calls", "sms", "data", "camera", "return")
WORDS = ("ok", "partial", "no", "untested")

# a machine line stands alone on its line; a leading quote mark, bullet or code fence mark is not part of it
_LINE = re.compile(r"^[ \t>*`-]*" + re.escape(NAME) + r"[ \t]*(.*?)[ \t`]*$", re.MULTILINE)


def find_lines(text):
    """The part after the name, of every machine line in text, in order."""
    return [m.group(1) for m in _LINE.finditer(text.replace("\r\n", "\n"))]


def parse_line(rest):
    """{row: word} of a machine line's part after the name. ValueError, saying what is wrong, when it is not valid."""
    got = {}
    for token in rest.split():
        row, eq, word = token.partition("=")
        if not eq:
            raise ValueError("%r is not row=word" % token[:40])
        if row not in ROWS:
            raise ValueError("%r is not a row of [status]" % row[:40])
        if row in got:
            raise ValueError("%s is there twice" % row)
        if word not in WORDS:
            raise ValueError("%s=%s: the word is ok, partial, no or untested" % (row, word[:40]))
        got[row] = word
    missing = [r for r in ROWS if r not in got]
    if missing:
        raise ValueError("missing: %s" % ", ".join(missing))
    return got


def status_block(rows):
    """The [status] block of a port file for {row: word}."""
    out = ["[status]"]
    for row in ROWS:
        out.append('%s = "%s"' % (row.ljust(6), rows[row]))
    return "\n".join(out) + "\n"


def main(argv):
    for stream in (sys.stdin, sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8")
    if len(argv) > 1 or any(a.startswith("--") for a in argv):
        sys.stderr.write(__doc__.split("\n\n")[0] + "\n")
        return 64
    try:
        text = open(argv[0], encoding="utf-8").read() if argv else sys.stdin.read()
    except (OSError, UnicodeError) as e:
        sys.stderr.write("cannot read the text: %s\n" % e)
        return 64
    lines = find_lines(text)
    if not lines:
        sys.stderr.write("no %s line in the text\n" % NAME)
        return 1
    parsed = []
    for rest in lines:
        try:
            parsed.append(parse_line(rest))
        except ValueError as e:
            sys.stderr.write("the %s line is not valid: %s\n" % (NAME, e))
            return 2
    if any(p != parsed[0] for p in parsed):
        sys.stderr.write("the text holds %d different %s lines; take one report at a time\n" % (len(lines), NAME))
        return 2
    sys.stdout.write(status_block(parsed[0]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CREDITS.md as the app's credits page shows it (CreditsActivity): the same file the repository shows on GitHub, read
 * into headings, paragraphs, list items and table rows, with the links of its text kept. It reads only what that file
 * uses: "#", "##" and "###" headings, "- " items with indented continuation lines, "|" tables (the row under the column
 * names is skipped), [text](url) links, and **bold** and `code` marks, which keep only their text. A link to a file of the
 * repository ("DEVICES.md", "README.md#licenses") points at it on GitHub. Pure: no Android in here (CreditsTextTest).
 */
final class CreditsText {
    private CreditsText() {}

    /** Where the file's own links to the repository's files point: those files on GitHub. */
    static final String REPO = "https://github.com/alpersamur3/asoft-ios-android/blob/main/";

    /** The asset the build makes from the repository's CREDITS.md (app/build.gradle, CopyCredits). */
    static final String ASSET = "credits/CREDITS.md";

    /** The page on GitHub, for a build without the asset. */
    static final String PAGE = REPO + "CREDITS.md";

    enum Kind { TITLE, SECTION, SUBSECTION, TEXT, ITEM, ROW }

    /** A link in a text: the characters [start, end) of it and where it goes. */
    static final class Link {
        final int start, end;
        final String url;

        Link(int start, int end, String url) {
            this.start = start;
            this.end = end;
            this.url = url;
        }
    }

    /** A piece of text with its links (the marks of the file taken out). */
    static final class Line {
        final String text;
        final List<Link> links;

        Line(String text, List<Link> links) {
            this.text = text;
            this.links = Collections.unmodifiableList(links);
        }
    }

    /** One thing on the page: a heading, a paragraph or an item (@line), or a table row (@cells, under @head). */
    static final class Block {
        final Kind kind;
        final Line line;
        final List<Line> cells;
        final List<String> head;

        Block(Kind kind, Line line, List<Line> cells, List<String> head) {
            this.kind = kind;
            this.line = line;
            this.cells = cells;
            this.head = head;
        }
    }

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\(([^)\\s]+)\\)");
    private static final Pattern SEPARATOR = Pattern.compile("^\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$");

    /** The blocks of @md, in their order. */
    static List<Block> parse(String md) {
        List<Block> out = new ArrayList<>();
        String[] lines = md.replace("\r", "").split("\n", -1);
        StringBuilder para = null;
        Kind paraKind = null;
        List<String> head = null;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            String t = l.trim();
            boolean continuation = paraKind == Kind.ITEM && l.startsWith("  ") && !t.isEmpty() && !t.startsWith("- ");
            boolean plain = paraKind == Kind.TEXT && !t.isEmpty() && !t.startsWith("#") && !t.startsWith("- ") && !t.startsWith("|");
            if (para != null && (continuation || plain)) {
                para.append(' ').append(t);
                continue;
            }
            if (para != null) {
                out.add(new Block(paraKind, inline(para.toString()), null, null));
                para = null;
                paraKind = null;
            }
            if (!t.startsWith("|")) {
                head = null;
            }
            if (t.isEmpty()) {
                continue;
            }
            if (t.startsWith("### ")) {
                out.add(new Block(Kind.SUBSECTION, inline(t.substring(4).trim()), null, null));
            } else if (t.startsWith("## ")) {
                out.add(new Block(Kind.SECTION, inline(t.substring(3).trim()), null, null));
            } else if (t.startsWith("# ")) {
                out.add(new Block(Kind.TITLE, inline(t.substring(2).trim()), null, null));
            } else if (t.startsWith("|")) {
                if (SEPARATOR.matcher(t).matches()) {
                    continue;
                }
                List<String> cells = cells(t);
                if (head == null && i + 1 < lines.length && SEPARATOR.matcher(lines[i + 1].trim()).matches()) {
                    head = cells;
                    continue;
                }
                List<Line> parsed = new ArrayList<>(cells.size());
                for (String c : cells) {
                    parsed.add(inline(c));
                }
                out.add(new Block(Kind.ROW, null, parsed, head == null ? Collections.<String>emptyList() : head));
            } else if (t.startsWith("- ")) {
                para = new StringBuilder(t.substring(2).trim());
                paraKind = Kind.ITEM;
            } else {
                para = new StringBuilder(t);
                paraKind = Kind.TEXT;
            }
        }
        if (para != null) {
            out.add(new Block(paraKind, inline(para.toString()), null, null));
        }
        return out;
    }

    /** The cells of a table line ("| a | b |"), trimmed; a "\|" is a bar inside a cell. */
    static List<String> cells(String line) {
        String t = line.trim();
        if (t.startsWith("|")) {
            t = t.substring(1);
        }
        if (t.endsWith("|") && !t.endsWith("\\|")) {
            t = t.substring(0, t.length() - 1);
        }
        List<String> out = new ArrayList<>();
        StringBuilder c = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '\\' && i + 1 < t.length() && t.charAt(i + 1) == '|') {
                c.append('|');
                i++;
            } else if (ch == '|') {
                out.add(c.toString().trim());
                c.setLength(0);
            } else {
                c.append(ch);
            }
        }
        out.add(c.toString().trim());
        return out;
    }

    /** @md's text with its links, the bold and code marks taken out. */
    static Line inline(String md) {
        StringBuilder text = new StringBuilder();
        List<Link> links = new ArrayList<>();
        Matcher m = LINK.matcher(md);
        int at = 0;
        while (m.find()) {
            text.append(unmark(md.substring(at, m.start())));
            int start = text.length();
            text.append(unmark(m.group(1)));
            links.add(new Link(start, text.length(), url(m.group(2))));
            at = m.end();
        }
        text.append(unmark(md.substring(at)));
        return new Line(text.toString(), links);
    }

    private static String unmark(String s) {
        return s.replace("**", "").replace("`", "");
    }

    /** @target as a full address: a web address as it is, a file of the repository on GitHub. */
    static String url(String target) {
        if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
            return target;
        }
        String t = target.startsWith("./") ? target.substring(2) : target;
        return REPO + t;
    }
}

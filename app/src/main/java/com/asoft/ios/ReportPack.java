package com.asoft.ios;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * How a report's text rides in the issue's link, so that nothing is left on the clipboard. Three things, all pure and with
 * nothing of this app in them (JDK only, so the file can be copied to another branch as it is):
 * <ul>
 * <li>the block: a prefix that names the kind of block ("asoft-port-1:" for a port request) and then the lines (joined by LF,
 * UTF-8) as raw deflate in base64url without padding. The letters of base64url are not changed when the issue's link is
 * encoded once more (GitHub's sign-in page does that to carry it), which a percent-encoded text would be. {@link #wrap}
 * breaks the block into lines for the issue; {@link #decode} takes a block, or the whole issue text, and gives the lines
 * back;</li>
 * <li>the link's length as the sign-in page carries it, {@link #signInLength}: the link encoded once more, which must stay
 * within {@link #MAX_SIGN_IN}. Measured 2026-11-24: GitHub's sign-in page answers 500 ("Whoops, something went wrong!")
 * when its login link, return_to included, is longer than about 6,950 characters (6,946 rendered, 6,996 did not), and a
 * phone's Chrome showed that page for a link of 7,500; 6,000 leaves room for that. (The 2026-11-10 measurement, a redirect
 * kept up to 7,695 characters, was of the redirect alone, not of the page it leads to.)</li>
 * <li>{@link #fit}: the loop that tries a report at one cut level after another, from the whole of it, until its link fits.</li>
 * </ul>
 * Covered by ReportPackTest; tools/port-request/decode.py reads the port request's blocks.
 */
final class ReportPack {
    private ReportPack() {
    }

    /** Block lines in the issue are at most this long. */
    static final int WIDTH = 100;

    /** The link, encoded once more as GitHub's sign-in page carries it, is at most this many characters. */
    static final int MAX_SIGN_IN = 6000;

    /** @s for a link's query, spaces as %20. */
    static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How long @url is when GitHub's sign-in page carries it in return_to: the link, encoded once more. */
    static int signInLength(String url) {
        return enc(url).length();
    }

    /** One try of a report at a cut level: its link, and what the caller wants kept of it. */
    static final class Built<T> {
        final String url;
        final T value;

        Built(String url, T value) {
            this.url = url;
            this.value = value;
        }
    }

    /** Makes the report at @level (0: whole); adds a sentence to @notes for every cut it made at that level. */
    interface Attempt<T> {
        Built<T> at(int level, List<String> notes);
    }

    /** The try that was kept. */
    static final class Fitted<T> {
        final T value;
        final String url;
        final int level;
        /** What the kept level cut, in the sentences its attempt gave. */
        final List<String> notes;
        final int signInLength;
        /** The link is within the limit; false only for the last level, which is kept when nothing fits. */
        final boolean fits;

        Fitted(T value, String url, int level, List<String> notes, int signInLength, boolean fits) {
            this.value = value;
            this.url = url;
            this.level = level;
            this.notes = notes;
            this.signInLength = signInLength;
            this.fits = fits;
        }
    }

    /**
     * Tries @attempt at level 0, 1, ... @lastLevel and keeps the first whose link is within @maxSignIn; when none is, the last
     * level, with {@code fits} false. A level's cuts include the ones of the levels before it (that is the attempt's business).
     */
    static <T> Fitted<T> fit(int lastLevel, int maxSignIn, Attempt<T> attempt) {
        for (int level = 0; ; level++) {
            List<String> notes = new ArrayList<>();
            Built<T> built = attempt.at(level, notes);
            int len = signInLength(built.url);
            if (len <= maxSignIn || level >= lastLevel) {
                return new Fitted<>(built.value, built.url, level, notes, len, len <= maxSignIn);
            }
        }
    }

    static String encode(String prefix, List<String> lines) {
        byte[] raw = String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
        d.setInput(raw);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) {
            int n = d.deflate(buf);
            out.write(buf, 0, n);
        }
        d.end();
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    /** @block cut into lines of at most @width characters. */
    static List<String> wrap(String block, int width) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < block.length(); i += width) {
            out.add(block.substring(i, Math.min(block.length(), i + width)));
        }
        return out;
    }

    /**
     * The lines of the block that starts with @prefix in @text: a block, wrapped or not, or an issue's text with the block in it
     * (the first one whose letters follow the prefix is read; a mention of the prefix in a title, with a bracket after it, is
     * not). Throws IllegalArgumentException when there is no block or it does not unpack.
     */
    static List<String> decode(String prefix, String text) {
        // the block's letters start right after the prefix
        Matcher m = Pattern.compile(Pattern.quote(prefix) + "([A-Za-z0-9_-][A-Za-z0-9_\\s-]*)").matcher(text == null ? "" : text);
        if (!m.find()) {
            throw new IllegalArgumentException("no " + prefix + " block in the text");
        }
        String b64 = m.group(1).replaceAll("\\s+", "");
        byte[] packed;
        try {
            packed = Base64.getUrlDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the block is not base64url: " + e.getMessage());
        }
        // (an extra byte at the end is what Inflater with no header asks for)
        byte[] input = new byte[packed.length + 1];
        System.arraycopy(packed, 0, input, 0, packed.length);
        Inflater inf = new Inflater(true);
        inf.setInput(input);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) {
                    break;
                }
                out.write(buf, 0, n);
                if (out.size() > 4 * 1024 * 1024) {
                    throw new IllegalArgumentException("the block unpacks to more than 4 MB");
                }
            }
            if (!inf.finished()) {
                throw new IllegalArgumentException("the block is cut short");
            }
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("the block does not unpack: " + e.getMessage());
        } finally {
            inf.end();
        }
        List<String> lines = new ArrayList<>();
        for (String l : new String(out.toByteArray(), StandardCharsets.UTF_8).split("\n", -1)) {
            lines.add(l);
        }
        return lines;
    }
}

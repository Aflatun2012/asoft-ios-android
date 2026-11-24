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
 * The block a report carries its text in, so that the text rides in the issue's link and nothing is left on the clipboard:
 * a prefix that names the kind of block ("asoft-port-1:" for a port request) and then the lines (joined by LF, UTF-8) as raw
 * deflate in base64url without padding. The letters of base64url are not changed when the issue's link is encoded once more
 * (GitHub's sign-in page does that to carry it), which a percent-encoded text would be. {@link #wrap} breaks the block into
 * lines for the issue; {@link #decode} takes a block, or the whole issue text, and gives the lines back. Pure. Covered by
 * ReportPackTest; tools/port-request/decode.py reads the port request's blocks.
 */
final class ReportPack {
    private ReportPack() {
    }

    /** Block lines in the issue are at most this long. */
    static final int WIDTH = 100;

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

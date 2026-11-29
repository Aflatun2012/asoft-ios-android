package com.asoft.ios;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A helper job that takes single scripts of asoft-ios (not the whole scripts folder, as the setup's jobs do) has to
 * take what those scripts source as well. 0.1.8's root26-do.sh sources hfs-settle.sh from its own folder; the
 * screen job and the .ipa job staged root26-do.sh alone, and both ended with "hfs-settle.sh: No such file or
 * directory": iOS 26 did not start after a fresh setup (S25, 2026-11-29). The scripts say what they source in
 * one form, `. "$S/NAME"` with S their own folder, so the job reads it from the script instead of keeping a
 * second list that has to follow asoft-ios by hand.
 */
final class ScriptDeps {
    /** `. "$S/NAME"`, `. $S/NAME`, `source "${S}/NAME"`: a script of the same folder, sourced. */
    private static final Pattern SOURCED = Pattern.compile(
            "^[ \\t]*(?:\\.|source)[ \\t]+\"?\\$\\{?S\\}?/([A-Za-z0-9._-]+)\"?[ \\t]*(?:#.*)?$", Pattern.MULTILINE);

    interface Loader {
        /** The text of the script @name of that folder; throws when the build has none. */
        String load(String name) throws IOException;
    }

    private ScriptDeps() {
    }

    /** The scripts of its own folder that @text sources, in the order they appear, each once. */
    static List<String> sourced(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = SOURCED.matcher(text.replace("\r\n", "\n"));
        while (m.find()) {
            if (!out.contains(m.group(1))) {
                out.add(m.group(1));
            }
        }
        return out;
    }

    /**
     * Puts the script @name into @files as @dir/@name, and after it every script of the same folder it sources
     * (and what those source). A script already in @files is left as it is, so two scripts that source each
     * other end.
     */
    static void put(Map<String, Object> files, String dir, String name, Loader loader) throws IOException {
        String key = dir + "/" + name;
        if (files.containsKey(key)) {
            return;
        }
        String text = loader.load(name);
        files.put(key, text);
        for (String n : sourced(text)) {
            put(files, dir, n, loader);
        }
    }
}

package com.asoft.ios;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The few words the home screen's iOS 27 card has room for. The card used to carry everything the app knows about iOS 27 as
 * paragraphs (the start mode's sentence, why an update is needed, why the seed stays, the last failure's own text): it read
 * as a log, and what sets iOS 27 apart, that it is not emulated, was a tag in the colour of a warning. Now the card has a
 * name, a label, one line that says where iOS runs (the phone's own chip, by its name when this table knows it), a state
 * and one line under it; the paragraphs are behind "Details" (HostedPanel shows them in a dialog, unchanged).
 *
 * No Android classes: HostedCardTest runs it on a PC JVM.
 */
final class HostedCard {
    private HostedCard() {}

    /** The label beside the name. */
    static final String LABEL = "NATIVE";

    /** The link that opens what the card no longer spells out. */
    static final String DETAILS = "Details";

    /** The codes Android reports (Build.SOC_MODEL, ro.soc.model) of the Snapdragons iOS 27's gate can pass, and their names. */
    private static final String[][] SOC = {
            {"SM8850", "Snapdragon 8 Elite Gen 5"},
            {"SM8750", "Snapdragon 8 Elite"},
            {"SM8735", "Snapdragon 8s Gen 4"},
            {"SM8650", "Snapdragon 8 Gen 3"},
            {"SM8635", "Snapdragon 8s Gen 3"},
            {"SM8550", "Snapdragon 8 Gen 2"},
            {"SM8475", "Snapdragon 8+ Gen 1"},
            {"SM8450", "Snapdragon 8 Gen 1"},
            {"SM7675", "Snapdragon 7+ Gen 3"},
            {"SM7550", "Snapdragon 7 Gen 3"},
            {"SM7475", "Snapdragon 7+ Gen 2"},
    };

    /**
     * The chip's name for the model code Android reports, or null when the table does not have it. A code may come with a
     * variant after it ("SM8650-AC", "SM8750P"): the six characters of the model decide.
     */
    static String socName(String model) {
        if (model == null) {
            return null;
        }
        String m = model.trim().toUpperCase(Locale.ROOT);
        for (String[] row : SOC) {
            if (m.startsWith(row[0])) {
                return row[1];
            }
        }
        return null;
    }

    /** The line under the name: where iOS 27 runs. The chip by its name when it is known, else in general words. */
    static String promise(String socModel) {
        String name = socName(socModel);
        return name == null ? "On this phone's own CPU and GPU. No emulator." : "On this phone's " + name + ". No emulator.";
    }

    /** The kept start mode in two words, or null while none is kept (the first Start asks). */
    static String modeWord(StartChoice.Mode kept) {
        return kept == StartChoice.Mode.ROOTED ? "With root" : kept == StartChoice.Mode.ROOTLESS ? "Without root" : null;
    }

    /**
     * The line under "Ready": the start mode, what the iPhone's data takes on the phone (@dataBytes; negative: not read yet,
     * 0: no iPhone yet), and how long the last start took to its first picture (@lastStartS seconds; 0 or less: not known).
     * That time is measured by the app's own service, so it is the mode without root's and is left out for the rooted mode.
     */
    static String readyLine(StartChoice.Mode kept, long dataBytes, int lastStartS) {
        List<String> parts = new ArrayList<>();
        String mode = modeWord(kept);
        if (mode != null) {
            parts.add(mode);
        }
        if (dataBytes == 0) {
            parts.add("a new iPhone");
        } else if (dataBytes > 0) {
            parts.add(HostedData.size(dataBytes) + " of data");
        }
        if (lastStartS > 0 && kept != StartChoice.Mode.ROOTED) {
            parts.add("last start " + lastStartS + " s");
        }
        return String.join(" · ", parts);
    }

    /**
     * The first sentence of @text (up to its first full stop followed by a space or a line end, or its first line), for a
     * state whose reason is a paragraph: the card gets the sentence, "Details" the rest. "" for null.
     */
    static String first(String text) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        int nl = t.indexOf('\n');
        if (nl >= 0) {
            t = t.substring(0, nl).trim();
        }
        for (int i = 0; i + 1 < t.length(); i++) {
            if (t.charAt(i) == '.' && t.charAt(i + 1) == ' ') {
                return t.substring(0, i + 1);
            }
        }
        return t;
    }

    /** Whether "Details" has more to say than the card's own line (@full against @line, spaces aside). */
    static boolean more(String full, String line) {
        if (full == null || full.trim().isEmpty()) {
            return false;
        }
        return line == null || !full.trim().equals(line.trim());
    }
}

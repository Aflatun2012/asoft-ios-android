package com.asoft.ios;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * What the rooted mode's screen and the home line need, made from one {@link RootedStatus}, the app's own script hashes
 * and, once it was asked, the preflight's answer: the set's two JSON files read by {@link RootedSet}, what this build
 * still has to put in the stage, and the one sentence why a start would not work now. Pure (RootedCheckTest).
 *
 * The status alone never says that a start would work: only the root script's {@code preflight} does ("preflight
 * passed"), and only for the arguments it was given. So {@link #ready()} needs that answer, while {@link #mayStart()}
 * is the weaker "nothing known speaks against it", for a screen that has no answer yet (the {@code start} verb runs the
 * preflight itself and its refusal is shown).
 */
final class RootedCheck {
    /** Where the set (runtime, image, guest data) is used: another tool puts it there, this app writes nothing in it. */
    static final String SET = "/data/local/tmp/oneios";

    final RootedStatus status;
    /** runtime.json as read; null when the stage is missing or the file is not usable (see {@link #setProblem}). */
    final RootedSet.Runtime runtime;
    /** manifest.json as read; null likewise. */
    final RootedSet.Image image;
    /** One sentence when the set's JSON cannot be used or the runtime and the image do not fit; null when fine or not known. */
    final String setProblem;
    /** The scripts of this build that the stage lacks or holds with another hash. */
    final List<String> toPut;
    final boolean preflightAsked;
    final boolean preflightPassed;
    /** The preflight's refusal (its words) when it was asked and did not pass; null otherwise. */
    final String preflightSays;

    private RootedCheck(RootedStatus status, RootedSet.Runtime runtime, RootedSet.Image image, String setProblem,
            List<String> toPut, boolean asked, boolean passed, String says) {
        this.status = status;
        this.runtime = runtime;
        this.image = image;
        this.setProblem = setProblem;
        this.toPut = toPut;
        this.preflightAsked = asked;
        this.preflightPassed = passed;
        this.preflightSays = says;
    }

    /** @param mine this build's scripts: name to SHA-256 (what {@link RootedStatus#scriptsToPut} compares). */
    static RootedCheck of(RootedStatus status, Map<String, String> mine) {
        List<String> toPut = Collections.unmodifiableList(status.scriptsToPut(mine));
        RootedSet.Runtime runtime = null;
        RootedSet.Image image = null;
        String problem = null;
        if (status.stagePresent) {
            RootedStatus.Json rj = status.runtimeJson;
            RootedStatus.Json mj = status.manifestJson;
            String why = jsonProblem(rj, "runtime.json", "runtime");
            if (why == null) {
                try {
                    runtime = RootedSet.runtime(rj.text);
                } catch (RootedSet.Problem p) {
                    why = p.getMessage();
                }
            }
            String whyImage = jsonProblem(mj, "manifest.json", "image");
            if (whyImage == null) {
                try {
                    image = RootedSet.image(mj.text);
                } catch (RootedSet.Problem p) {
                    whyImage = p.getMessage();
                }
            }
            problem = why != null ? why : whyImage;
            if (problem == null) {
                problem = RootedSet.mismatch(runtime, image);
            }
        }
        return new RootedCheck(status, runtime, image, problem, toPut, false, false, null);
    }

    /** The same with the preflight's answer: @passed, or its refusal in @says. */
    RootedCheck withPreflight(boolean passed, String says) {
        return new RootedCheck(status, runtime, image, setProblem, toPut, true, passed, passed ? null : says);
    }

    /** The stage exists and holds this build's scripts. */
    boolean setUp() {
        return status.stagePresent && toPut.isEmpty();
    }

    /** Set up, the set is usable, no session is open and the preflight passed. */
    boolean ready() {
        return setUp() && setProblem == null && !status.sessionOpen && preflightAsked && preflightPassed;
    }

    /** Nothing known speaks against a start (the stage may still be missing: the start sets it up first). */
    boolean mayStart() {
        return setProblem == null && !status.sessionOpen;
    }

    /** The one sentence why a start would not work now; null when {@link #ready()}. */
    String notReady() {
        if (!status.stagePresent) {
            return "Nothing is prepared for this mode on this phone yet.";
        }
        if (!toPut.isEmpty()) {
            return "This build's scripts are not in the stage yet.";
        }
        if (setProblem != null) {
            return setProblem;
        }
        if (status.sessionOpen) {
            return "A session is open.";
        }
        if (preflightAsked && !preflightPassed) {
            return preflightSays == null || preflightSays.isEmpty() ? "The preflight refused." : preflightSays;
        }
        if (!preflightAsked) {
            return "Not checked yet.";
        }
        return null;
    }

    // null when the file's text is usable
    private static String jsonProblem(RootedStatus.Json j, String file, String folder) {
        switch (j.state) {
            case "ok":
                return null;
            case "none":
                return "There is no " + folder + " in " + SET + " (" + file + " is missing).";
            case "untrusted":
                return file + " in " + SET + "/" + folder + " is not root's, so it is not used.";
            case "toolarge":
                return file + " in " + SET + "/" + folder + " is too large (" + j.bytes + " bytes).";
            case "broken":
                return file + " did not arrive whole from the phone.";
            default:
                return "The root script did not pass " + file + " on.";
        }
    }
}

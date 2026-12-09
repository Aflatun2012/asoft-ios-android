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
    static final String IMAGE_NOT_READY = "The iOS 27 image set is not ready: run the setup on the iOS 27 panel first.";

    final RootedStatus status;
    /** runtime.json as read; null when the stage is missing or the file is not usable (see {@link #setProblem}). */
    final RootedSet.Runtime runtime;
    /** manifest.json as read; null likewise. */
    final RootedSet.Image image;
    /** One sentence when the set's JSON cannot be used or the runtime and the image do not fit; null when fine or not known. */
    final String setProblem;
    /** The scripts of this build that the stage lacks or holds with another hash. */
    final List<String> toPut;
    /**
     * What root still has to do in the stage besides the scripts, in words ("copy the runtime", "list the image set",
     * "give the Data store back"); empty when nothing, and for a status that does not say (an old stage).
     */
    final List<String> toDo;
    /** Why this build cannot make the runtime (words); null when it can. */
    final String buildProblem;
    final boolean preflightAsked;
    final boolean preflightPassed;
    /** The preflight's refusal (its words) when it was asked and did not pass; null otherwise. */
    final String preflightSays;

    private RootedCheck(RootedStatus status, RootedSet.Runtime runtime, RootedSet.Image image, String setProblem,
            List<String> toPut, List<String> toDo, String buildProblem, boolean asked, boolean passed, String says) {
        this.toDo = toDo;
        this.buildProblem = buildProblem;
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
        return of(status, mine, null);
    }

    /**
     * @param runtimeListSha the SHA-256 of the runtime list this app carries (null: not known, then the stage's
     *     runtime is not compared)
     */
    static RootedCheck of(RootedStatus status, Map<String, String> mine, String runtimeListSha) {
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
        List<String> toDo = new java.util.ArrayList<>();
        if (status.stagePresent) {
            if (RootedRuntime.stageDiffers(status.runtimeList, runtimeListSha)) {
                toDo.add("copy this app's runtime");
            }
            if (status.imageListsSaid && !status.imageListsPresent) {
                toDo.add(LIST_THE_SET);
            }
            if (status.storeOwed()) {
                toDo.add("give the Data store back");
            }
        }
        return new RootedCheck(status, runtime, image, problem, toPut, Collections.unmodifiableList(toDo), null, false,
                false, null);
    }

    /** The same, saying that this build cannot make the runtime (@why: words). */
    RootedCheck withBuildProblem(String why) {
        return new RootedCheck(status, runtime, image, setProblem, toPut, toDo, why, preflightAsked, preflightPassed,
                preflightSays);
    }

    /** The same with the preflight's answer: @passed, or its refusal in @says. */
    RootedCheck withPreflight(boolean passed, String says) {
        return new RootedCheck(status, runtime, image, setProblem, toPut, toDo, buildProblem, true, passed,
                passed ? null : says);
    }

    /**
     * The same check when the image set changed since root last listed it (an update of the kernel files after Set up):
     * listing it again is owed, so the page offers Set up instead of only the preflight's refusal.
     */
    RootedCheck withListOwed() {
        if (!status.stagePresent || toDo.contains(LIST_THE_SET)) {
            return this;
        }
        List<String> owed = new java.util.ArrayList<>(toDo);
        owed.add(LIST_THE_SET);
        return new RootedCheck(status, runtime, image, setProblem, toPut, Collections.unmodifiableList(owed), buildProblem,
                preflightAsked, preflightPassed, preflightSays);
    }

    static final String LIST_THE_SET = "list the image set";

    /** The stage exists, holds this build's scripts and this app's runtime, and has nothing else owed. */
    boolean setUp() {
        return status.stagePresent && toPut.isEmpty() && toDo.isEmpty() && buildProblem == null;
    }

    /** Set up, the set is usable, no session is open and the preflight passed. */
    boolean ready() {
        return setUp() && setProblem == null && !status.sessionOpen && preflightAsked && preflightPassed;
    }

    /** Nothing known speaks against a start (the stage may still be missing: the start sets it up first). */
    boolean mayStart() {
        return setProblem == null && buildProblem == null && !status.sessionOpen;
    }

    /** The one sentence why a start would not work now; null when {@link #ready()}. */
    String notReady() {
        if (buildProblem != null) {
            return buildProblem;
        }
        if (!status.stagePresent) {
            return "Nothing is prepared for this mode on this phone yet.";
        }
        if (!toPut.isEmpty()) {
            return "This build's scripts are not in the stage yet.";
        }
        if (!toDo.isEmpty()) {
            return "Root still has to " + String.join(" and ", toDo) + " (Set up does it).";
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
        boolean image = folder.equals("image");
        switch (j.state) {
            case "ok":
                return null;
            case "none":
                return image ? IMAGE_NOT_READY
                        : "The stage holds no runtime yet (" + file + " is missing): Set up copies the one this app carries.";
            case "untrusted":
                return image ? file + " of the app's iOS 27 image set is not the app's, so it is not used."
                        : file + " in the stage's runtime is not root's, so it is not used.";
            case "toolarge":
                return file + " of the " + (image ? "iOS 27 image set" : "runtime") + " is too large (" + j.bytes + " bytes).";
            case "broken":
                return file + " did not arrive whole from the phone.";
            default:
                return "The root script did not pass " + file + " on.";
        }
    }
}

package com.asoft.ios;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Whether a finished iOS 27 image set is the one this build of the app would make. The setup's last step writes
 * manifest.json and from then on nothing looked at the set's kernel or seed again: a build with a new kernel kit, or a new
 * seed job, found the old set whole, said Ready and ran iOS on the old kernel. This is the comparison that was missing: what
 * the set's own manifest.json records about its kernel and its Data seed (path, size, SHA-256) against the plan of this
 * build (HostedSetupPlan: kernelKit.result and seed.expect), plus two small records the setup leaves from now on.
 *
 * The kernel is simple: one the phone makes is checked against the plan's pins byte for byte before it is taken in
 * (HostedKernelJob.checkPins), so a set's kernel is this build's exactly when its size and SHA-256, and its hash list's,
 * are the pinned ones. A kernel the user brought (built on a PC, HostedKernelImport) is never the pinned one and is not to
 * be replaced: the kernel step records its SHA-256 when it takes one in (HostedSetupCore.ownKernel), and a set whose
 * kernel is that one is OWN, not OLD. A set from before that record cannot say so: its kernel reads as OLD.
 *
 * The seed is not pinned that way: the plan holds the result of a PC build (seed.expect) and the phone's seed is compared
 * with it for the log only. So a seed is this build's when the set's data.seed and overlay are that reference, or when the
 * seed job that made it ran from the same inputs as this build's would (its recipe, HostedSeedJob.recipe, kept beside the
 * job's reports). The second rule is what lets an update end: a seed made by this build is CURRENT whatever came out of it.
 *
 * A set whose facts cannot be read (no manifest, no entry for the kernel or the seed, a size or hash that is not one) is
 * NOT_KNOWN, never CURRENT. No Android classes: HostedCurrencyTest runs it on a PC JVM.
 */
final class HostedCurrency {
    private HostedCurrency() {}

    enum State {
        /** What this build would make. */
        CURRENT,
        /** The kernel the user brought: not this build's, and theirs to keep. */
        OWN,
        /** Made with other pins than this build's. */
        OLD,
        /** The facts to compare are not readable, on the set's side or on the build's. */
        NOT_KNOWN
    }

    /** What the set's manifest.json records about the files a later build may make differently. */
    static final class SetFacts {
        /** Why nothing could be read (the words), null when the manifest was read. */
        final String problem;
        /** The manifest's entries of the kernel, its hash list and the Data seed; null where it has none that is usable. */
        final HostedManifest.FileFact kernel, kernelList, seed;
        /** The overlay's entries, in the manifest's order. */
        final List<HostedManifest.FileFact> overlay;
        /** The Data seed entry's own keys after path, size, sha256 and role (format, root, entries, added, changed), in order. */
        final Map<String, Object> seedInfo;
        /** The manifest's tweaks block as it stands (hook, hook_sha256, commit, dirty, info), or null. */
        final Map<String, Object> tweaks;

        SetFacts(String problem, HostedManifest.FileFact kernel, HostedManifest.FileFact kernelList, HostedManifest.FileFact seed,
                List<HostedManifest.FileFact> overlay, Map<String, Object> seedInfo, Map<String, Object> tweaks) {
            this.problem = problem;
            this.kernel = kernel;
            this.kernelList = kernelList;
            this.seed = seed;
            this.overlay = overlay;
            this.seedInfo = seedInfo;
            this.tweaks = tweaks;
        }

        static SetFacts unreadable(String why) {
            return new SetFacts(why, null, null, null, new ArrayList<>(), null, null);
        }
    }

    /** One of the two things compared: its state, and the facts it was decided on, in words for the log and the screens. */
    static final class Part {
        final State state;
        final String facts;

        Part(State state, String facts) {
            this.state = state;
            this.facts = facts;
        }

        /** Not this build's and not the user's own: an update would make it again. */
        boolean stale() {
            return state == State.OLD || state == State.NOT_KNOWN;
        }
    }

    static final class Result {
        final Part kernel, seed;

        Result(Part kernel, Part seed) {
            this.kernel = kernel;
            this.seed = seed;
        }

        /** Nothing of the set would be made differently by this build. */
        boolean current() {
            return !kernel.stale() && !seed.stale();
        }

        /** One line for the app's log. */
        String line() {
            return "kernel " + kernel.state + " (" + kernel.facts + "); seed " + seed.state + " (" + seed.facts + ")";
        }
    }

    // -- reading the set ----------------------------------------------------------------------------------------

    private static boolean hex64(String s) {
        if (s == null || s.length() != 64) {
            return false;
        }
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) {
                return false;
            }
        }
        return true;
    }

    /** A manifest entry as a fact, or null when its path, size or SHA-256 is not one. */
    private static HostedManifest.FileFact fact(Map<?, ?> f) {
        String path = MiniJson.str(f, "path"), sha = MiniJson.str(f, "sha256");
        double size = MiniJson.num(f, "size", -1);
        if (!HostedImage.safePath(path) || size < 0 || size != Math.rint(size) || !hex64(sha)) {
            return null;
        }
        return new HostedManifest.FileFact(path, (long) size, sha);
    }

    private static Map<String, Object> ordered(Map<?, ?> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    /** The facts of the set in @imageDir (files/hosted27/image), from its manifest.json. */
    static SetFacts read(File imageDir) {
        File mf = new File(imageDir, HostedImage.MANIFEST);
        try {
            if (!mf.isFile() || mf.length() > (4 << 20)) {
                return SetFacts.unreadable(HostedImage.MANIFEST + " is missing from the image set");
            }
            return parse(new String(Files.readAllBytes(mf.toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return SetFacts.unreadable(HostedImage.MANIFEST + " could not be read: " + e.getMessage());
        }
    }

    /** The facts in a manifest's text. An entry that is not usable is left out (its fact stays null); only a text that is no manifest at all is a problem. */
    static SetFacts parse(String text) {
        Object root = MiniJson.parse(text);
        if (!(root instanceof Map)) {
            return SetFacts.unreadable(HostedImage.MANIFEST + " is not a readable manifest");
        }
        Map<?, ?> m = (Map<?, ?>) root;
        Object list = m.get("files");
        if (!(list instanceof List)) {
            return SetFacts.unreadable(HostedImage.MANIFEST + " lists no files");
        }
        HostedManifest.FileFact kernel = null, seed = null;
        String kernelListPath = null;
        Map<String, Object> seedInfo = null;
        Map<String, HostedManifest.FileFact> hashLists = new LinkedHashMap<>();
        List<HostedManifest.FileFact> overlay = new ArrayList<>();
        for (Object o : (List<?>) list) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> f = (Map<?, ?>) o;
            HostedManifest.FileFact fact = fact(f);
            if (fact == null) {
                continue;
            }
            switch (MiniJson.str(f, "role")) {
                case "kernel":
                    kernel = fact;
                    kernelListPath = MiniJson.str(f, "hashes");
                    break;
                case "data-seed":
                    seed = fact;
                    seedInfo = ordered(f);
                    for (String k : new String[] {"path", "size", "sha256", "role"}) {
                        seedInfo.remove(k);
                    }
                    break;
                case "hashes":
                    hashLists.put(fact.path, fact);
                    break;
                case "overlay":
                    overlay.add(fact);
                    break;
                default:
                    break;
            }
        }
        HostedManifest.FileFact kernelList = kernelListPath == null ? null : hashLists.get(kernelListPath);
        Object tweaks = m.get("tweaks");
        return new SetFacts(null, kernel, kernelList, seed, overlay, seedInfo, tweaks instanceof Map ? ordered((Map<?, ?>) tweaks) : null);
    }

    // -- the comparison -----------------------------------------------------------------------------------------

    private static String shortHash(String sha) {
        return sha == null || sha.length() < 12 ? String.valueOf(sha) : sha.substring(0, 12) + "...";
    }

    private static String told(HostedManifest.FileFact f) {
        return f.size + " bytes, SHA-256 " + shortHash(f.sha256);
    }

    private static boolean same(HostedManifest.FileFact have, HostedSetupPlan.KitFile pin) {
        return have.size == pin.size && pin.sha256.equalsIgnoreCase(have.sha256);
    }

    /**
     * The set's kernel against the plan's: CURRENT when the kernel and its hash list are the pinned bytes, OWN when the kernel
     * is the one the user brought (@ownKernelSha256: what the kernel step recorded then, or null), else OLD; NOT_KNOWN when
     * the manifest has no usable entry for either, or the plan pins no kernel.
     */
    static Part kernel(SetFacts set, HostedSetupPlan plan, String ownKernelSha256) {
        if (set == null || set.problem != null) {
            return new Part(State.NOT_KNOWN, set == null ? "the set was not read" : set.problem);
        }
        if (set.kernel == null) {
            return new Part(State.NOT_KNOWN, "the set's manifest has no usable entry for the kernel");
        }
        if (ownKernelSha256 != null && ownKernelSha256.equalsIgnoreCase(set.kernel.sha256)) {
            return new Part(State.OWN, "the kernel you brought, " + told(set.kernel));
        }
        if (plan == null || plan.kernelKit == null) {
            return new Part(State.NOT_KNOWN, "this version of the app pins no kernel to compare with (the set's: " + told(set.kernel) + ")");
        }
        if (set.kernelList == null) {
            return new Part(State.NOT_KNOWN, "the set's manifest has no usable entry for the kernel's hash list");
        }
        HostedSetupPlan.KernelKit kk = plan.kernelKit;
        if (!same(set.kernel, kk.kernel)) {
            return new Part(State.OLD, "the set's kernel is " + told(set.kernel) + "; this version makes " + kk.kernel.size + " bytes, SHA-256 "
                    + shortHash(kk.kernel.sha256));
        }
        if (!same(set.kernelList, kk.hashes)) {
            return new Part(State.OLD, "the set's kernel hash list is " + told(set.kernelList) + "; this version makes " + kk.hashes.size
                    + " bytes, SHA-256 " + shortHash(kk.hashes.sha256));
        }
        return new Part(State.CURRENT, "the kernel this version makes, " + told(set.kernel));
    }

    /** Whether the set's seed and overlay are the reference @x, file for file. */
    static boolean isReference(SetFacts set, HostedSetupPlan.Expect x) {
        if (set.seed.size != x.seedBytes || !x.seedSha256.equalsIgnoreCase(set.seed.sha256) || set.overlay.size() != x.overlay.size()) {
            return false;
        }
        Map<String, HostedManifest.FileFact> have = new LinkedHashMap<>();
        for (HostedManifest.FileFact f : set.overlay) {
            have.put(f.path, f);
        }
        for (HostedSetupPlan.KitFile want : x.overlay) {
            HostedManifest.FileFact f = have.get(want.path);
            if (f == null || !same(f, want)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The set's Data seed against this build's. @madeRecipe: the recipe the seed job recorded when it made the set's seed
     * (null: a set from before that record); @recipeNow: the recipe of this build's seed job (null: not readable here).
     * CURRENT when the two recipes are the same, or when the set's seed and overlay are the plan's reference for its
     * arguments; OLD when one of the two can be compared and none says CURRENT; NOT_KNOWN when neither can.
     */
    static Part seed(SetFacts set, HostedSetupPlan plan, String madeRecipe, String recipeNow) {
        if (set == null || set.problem != null) {
            return new Part(State.NOT_KNOWN, set == null ? "the set was not read" : set.problem);
        }
        if (set.seed == null) {
            return new Part(State.NOT_KNOWN, "the set's manifest has no usable entry for the Data seed");
        }
        if (plan == null || plan.seed == null) {
            return new Part(State.NOT_KNOWN, "this version of the app has no seed pins to compare with (the set's: " + told(set.seed) + ")");
        }
        boolean recipes = madeRecipe != null && recipeNow != null;
        if (recipes && madeRecipe.equalsIgnoreCase(recipeNow)) {
            return new Part(State.CURRENT, "made by this version's seed job (recipe " + shortHash(recipeNow) + "), " + told(set.seed));
        }
        HostedSetupPlan.Expect x = plan.seed.expectFor(plan.seed.roottweakArgs);
        if (x != null && isReference(set, x)) {
            return new Part(State.CURRENT, "this version's reference seed, " + told(set.seed));
        }
        if (x == null && !recipes) {
            return new Part(State.NOT_KNOWN, "nothing to compare the set's seed with (" + told(set.seed) + "): this version has no reference for "
                    + "its arguments and the set has no record of how its seed was made");
        }
        StringBuilder why = new StringBuilder("the set's seed is " + told(set.seed));
        if (x != null) {
            why.append("; this version's reference is ").append(x.seedBytes).append(" bytes, SHA-256 ").append(shortHash(x.seedSha256));
            if (x.seedSha256.equalsIgnoreCase(set.seed.sha256)) {
                why.append(" (the seed is the same, the overlay files differ)");
            }
        }
        if (recipes) {
            why.append("; made by recipe ").append(shortHash(madeRecipe)).append(", this version's is ").append(shortHash(recipeNow));
        }
        return new Part(State.OLD, why.toString());
    }

    /** Both parts for a finished set. */
    static Result check(SetFacts set, HostedSetupPlan plan, String ownKernelSha256, String madeRecipe, String recipeNow) {
        return new Result(kernel(set, plan, ownKernelSha256), seed(set, plan, madeRecipe, recipeNow));
    }
}

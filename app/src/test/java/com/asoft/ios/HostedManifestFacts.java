package com.asoft.ios;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The measured parts of a manifest.json that already exists (data.seed, the kernel and its list, overlay/, the seed
 * report and the hook's info), read back as HostedManifest.Facts: what the tests and the PC harness feed the writer to
 * see whether it gives the same bytes again.
 */
final class HostedManifestFacts {
    private HostedManifestFacts() {}

    static HostedManifest.Facts from(Object doc) {
        Map<?, ?> m = (Map<?, ?>) doc;
        HostedManifest.FileFact seed = null, kernel = null, kernelList = null;
        Map<String, Object> seedInfo = new LinkedHashMap<>();
        List<HostedManifest.FileFact> overlay = new ArrayList<>();
        String kernelListName = null;
        for (Object o : (List<?>) m.get("files")) {
            Map<?, ?> f = (Map<?, ?>) o;
            if ("kernel".equals(f.get("role"))) {
                kernelListName = MiniJson.str(f, "hashes");
            }
        }
        for (Object o : (List<?>) m.get("files")) {
            Map<?, ?> f = (Map<?, ?>) o;
            String role = MiniJson.str(f, "role"), path = MiniJson.str(f, "path");
            HostedManifest.FileFact fact = new HostedManifest.FileFact(path, (long) MiniJson.num(f, "size", -1), MiniJson.str(f, "sha256"));
            if ("data-seed".equals(role)) {
                seed = fact;
                boolean after = false;
                for (Map.Entry<?, ?> e : f.entrySet()) {
                    if (after) {
                        seedInfo.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    after |= "role".equals(e.getKey());
                }
            } else if ("kernel".equals(role)) {
                kernel = fact;
            } else if ("hashes".equals(role) && path.equals(kernelListName)) {
                kernelList = fact;
            } else if ("overlay".equals(role)) {
                overlay.add(fact);
            }
        }
        Map<String, Object> info = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) ((Map<?, ?>) m.get("tweaks")).get("info")).entrySet()) {
            info.put(String.valueOf(e.getKey()), e.getValue());
        }
        return new HostedManifest.Facts(seed, seedInfo, kernel, kernelList, overlay, info);
    }

    /** @f with another SHA-256 (the mutation tests'). */
    static HostedManifest.FileFact withSha(HostedManifest.FileFact f, String sha256) {
        return new HostedManifest.FileFact(f.path, f.size, sha256);
    }
}

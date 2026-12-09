package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a phone's port says that the person starting the rooted mode should know before they do: the tier when it is not
 * "works", every row of [status] that is not ok, a maintainer's "needs update" (no start), and an Android version outside
 * what the port was run on (a warning). Worked out from the port, the phone's SDK level and, when it was read, the maintainer's
 * flags file on GitHub (PortRemote), which can add a block or a warning and takes nothing away; the words are StartChoice's.
 * Immutable and pure. Covered by StartChoiceTest, PortCatalogTest and PortRemoteTest.
 */
final class PortFlags {
    /** The status words that are listed, worst first. */
    static final String[] NOT_OK = {"no", "partial", "untested"};

    final PortFile port;
    /** The maintainer's reason; null when the port may be started. The port file's own comes first, else the flags file's. */
    final String needsUpdate;
    /** The reason is the flags file's on GitHub (PortRemote), not the port file's in this app. */
    final boolean needsUpdateFromGithub;
    /** The flags file's warning for this port; null when it has none. */
    final String warn;
    /** Status word (no, partial, untested) to the rows with it, in the order of the rows; ok rows are not here. */
    final Map<String, List<String>> rows;
    final boolean sdkOutside;
    final int sdk;

    private PortFlags(PortFile port, int sdk, PortRemote.Flag remote) {
        this.port = port;
        this.sdk = sdk;
        // the flags file can only restrict: it adds a block or a warning, and never takes away what the port file says
        needsUpdate = port.needsUpdate != null ? port.needsUpdate : remote == null ? null : remote.block;
        needsUpdateFromGithub = port.needsUpdate == null && needsUpdate != null;
        warn = remote == null ? null : remote.warn;
        Map<String, List<String>> by = new LinkedHashMap<>();
        for (String word : NOT_OK) {
            List<String> rows = new ArrayList<>();
            for (Map.Entry<String, String> r : port.status.entrySet()) {
                if (r.getValue().equals(word)) {
                    rows.add(r.getKey());
                }
            }
            if (!rows.isEmpty()) {
                by.put(word, Collections.unmodifiableList(rows));
            }
        }
        rows = Collections.unmodifiableMap(by);
        sdkOutside = !port.sdkTested(sdk);
    }

    /** The flags of @port for a phone on Android SDK level @sdk. */
    static PortFlags of(PortFile port, int sdk) {
        return new PortFlags(port, sdk, null);
    }

    /** The same with what the flags file on GitHub says about this port (null: nothing, or no file). */
    static PortFlags of(PortFile port, int sdk, PortRemote.Flag remote) {
        return new PortFlags(port, sdk, remote);
    }

    /** The rooted mode does not start: the maintainer marked the port as broken. */
    boolean blocked() {
        return needsUpdate != null;
    }

    /** A warning goes with the start: an Android version the port was not run on, or the flags file's warning. */
    boolean warns() {
        return sdkOutside || warn != null;
    }

    /** Anything at all to say besides "this port works". */
    boolean any() {
        return blocked() || warns() || !rows.isEmpty() || !port.tier.equals("works") || port.fromGithub();
    }
}

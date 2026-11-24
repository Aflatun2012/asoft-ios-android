package com.asoft.ios;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a phone's port says that the person starting the rooted mode should know before they do: the tier when it is not
 * "works", every row of [status] that is not ok, a maintainer's "needs update" (no start), and an Android version outside
 * what the port was run on (a warning). Worked out from the port and the phone's SDK level; the words are StartChoice's.
 * Immutable and pure. Covered by StartChoiceTest and PortCatalogTest.
 */
final class PortFlags {
    /** The status words that are listed, worst first. */
    static final String[] NOT_OK = {"no", "partial", "untested"};

    final PortFile port;
    /** The maintainer's reason; null when the port may be started. */
    final String needsUpdate;
    /** Status word (no, partial, untested) to the rows with it, in the order of the rows; ok rows are not here. */
    final Map<String, List<String>> rows;
    final boolean sdkOutside;
    final int sdk;

    private PortFlags(PortFile port, int sdk) {
        this.port = port;
        this.sdk = sdk;
        needsUpdate = port.needsUpdate;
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
        return new PortFlags(port, sdk);
    }

    /** The rooted mode does not start: the maintainer marked the port as broken. */
    boolean blocked() {
        return needsUpdate != null;
    }

    /** Anything at all to say besides "this port works". */
    boolean any() {
        return blocked() || sdkOutside || !rows.isEmpty() || !port.tier.equals("works");
    }
}

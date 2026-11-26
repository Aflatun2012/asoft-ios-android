package com.asoft.ios;

/**
 * What the user types in the app's "Type the code here" dialog for the Wireless debugging pairing (PairingInputTest):
 * the six digits of Android's pairing dialog (spaces are ignored, so "123 456" is fine) and, when the pairing service has
 * not found the dialog's port by itself, that port, as Android shows it after the colon of "IP address & Port".
 */
final class PairingInput {
    /** The six digits; null when there is an error. */
    final String code;
    /** The port typed, or 0 when none was asked for or typed (the service then uses the one it found). */
    final int port;
    /** What is wrong, in plain words, or null. */
    final String error;
    /** The error is about the port field (the screen puts it there), not the code. */
    final boolean portError;

    private PairingInput(String code, int port, String error, boolean portError) {
        this.code = code;
        this.port = port;
        this.error = error;
        this.portError = portError;
    }

    boolean ok() {
        return error == null;
    }

    /**
     * @param codeText the code field
     * @param portText the port field (null or empty when the dialog has none)
     * @param portNeeded the service has not found the port: the port must be typed
     */
    static PairingInput parse(String codeText, String portText, boolean portNeeded) {
        String digits = codeText == null ? "" : codeText.replaceAll("\\s+", "");
        if (digits.isEmpty()) {
            return fail("Type the six digits the pairing dialog shows.");
        }
        if (!digits.matches("[0-9]+")) {
            return fail("The code has digits only.");
        }
        if (digits.length() != 6) {
            return fail("The code has six digits (you typed " + digits.length() + ").");
        }
        String p = portText == null ? "" : portText.trim();
        if (p.isEmpty()) {
            return portNeeded ? failPort("Type the port the pairing dialog shows after the colon.") : new PairingInput(digits, 0, null, false);
        }
        if (!p.matches("[0-9]{1,6}")) {
            return failPort("The port is a number, the one after the colon in the pairing dialog.");
        }
        int n = Integer.parseInt(p);
        if (n < 1 || n > 65535) {
            return failPort("The port is between 1 and 65535.");
        }
        return new PairingInput(digits, n, null, false);
    }

    private static PairingInput fail(String why) {
        return new PairingInput(null, 0, why, false);
    }

    private static PairingInput failPort(String why) {
        return new PairingInput(null, 0, why, true);
    }
}

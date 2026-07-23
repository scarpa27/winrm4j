package io.cloudsoft.winrm4j.powershell;

import java.util.Locale;

/**
 * The local session's ability to safely accept another request.
 */
public enum SessionHealth {
    READY,
    BROKEN,
    CLOSED;

    public static SessionHealth fromWireValue(String value) {
        if (value == null) {
            return READY;
        }
        try {
            return valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return BROKEN;
        }
    }
}

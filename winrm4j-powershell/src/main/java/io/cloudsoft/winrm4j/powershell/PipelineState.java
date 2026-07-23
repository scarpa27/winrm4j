package io.cloudsoft.winrm4j.powershell;

import java.util.Locale;

/**
 * Terminal or reported state of a PowerShell pipeline.
 */
public enum PipelineState {
    NOT_STARTED,
    RUNNING,
    STOPPING,
    STOPPED,
    COMPLETED,
    FAILED,
    DISCONNECTED,
    UNKNOWN;

    public static PipelineState fromWireValue(String value) {
        if (value == null) {
            return UNKNOWN;
        }
        try {
            return valueOf(value.replace('-', '_').replace(' ', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }
}

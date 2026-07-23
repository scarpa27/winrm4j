package io.cloudsoft.winrm4j.powershell;

/**
 * Controls which PowerShell streams the bridge captures for one request.
 */
public record CaptureOptions(
        boolean output,
        boolean errors,
        boolean warnings,
        boolean verbose,
        boolean debug,
        boolean information,
        boolean progress) {

    public static CaptureOptions defaults() {
        return new CaptureOptions(true, true, true, true, true, true, false);
    }
}

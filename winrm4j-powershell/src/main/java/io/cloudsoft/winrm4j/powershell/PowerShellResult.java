package io.cloudsoft.winrm4j.powershell;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Structured outcome of one PowerShell request. Success is never inferred from rendered output.
 */
public record PowerShellResult(
        UUID requestId,
        PipelineState state,
        boolean hadErrors,
        List<PowerShellValue> output,
        List<PowerShellRecord> errors,
        List<PowerShellRecord> warnings,
        List<PowerShellRecord> verbose,
        List<PowerShellRecord> debug,
        List<PowerShellRecord> information,
        List<PowerShellRecord> progress,
        Integer nativeExitCode,
        boolean nativeCommandInvoked,
        Duration duration,
        SessionHealth sessionHealth) {

    public PowerShellResult {
        requestId = Objects.requireNonNull(requestId, "requestId");
        state = Objects.requireNonNullElse(state, PipelineState.UNKNOWN);
        output = copy(output, "output");
        errors = copy(errors, "errors");
        warnings = copy(warnings, "warnings");
        verbose = copy(verbose, "verbose");
        debug = copy(debug, "debug");
        information = copy(information, "information");
        progress = copy(progress, "progress");
        duration = Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration must not be negative");
        }
        sessionHealth = Objects.requireNonNullElse(sessionHealth, SessionHealth.READY);
    }

    public boolean isSuccessful() {
        return state == PipelineState.COMPLETED && !hadErrors
                && (!nativeCommandInvoked || Integer.valueOf(0).equals(nativeExitCode));
    }

    private static <T> List<T> copy(List<T> value, String name) {
        return List.copyOf(Objects.requireNonNull(value, name));
    }
}

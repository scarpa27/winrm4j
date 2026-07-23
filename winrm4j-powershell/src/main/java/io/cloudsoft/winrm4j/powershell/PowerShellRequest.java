package io.cloudsoft.winrm4j.powershell;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * One sequential script execution request for a persistent PowerShell session.
 */
public record PowerShellRequest(
        UUID requestId,
        String script,
        Duration timeout,
        CaptureOptions capture,
        boolean sensitive) {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration MAX_TIMEOUT = Duration.ofNanos(Long.MAX_VALUE);

    public PowerShellRequest {
        requestId = Objects.requireNonNull(requestId, "requestId");
        if (script == null || script.isBlank()) {
            throw new IllegalArgumentException("script must not be blank");
        }
        timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (timeout.compareTo(MAX_TIMEOUT) > 0) {
            throw new IllegalArgumentException("timeout exceeds the maximum bridge-supported duration");
        }
        capture = Objects.requireNonNull(capture, "capture");
    }

    public static PowerShellRequest script(String script) {
        return new PowerShellRequest(UUID.randomUUID(), script, DEFAULT_TIMEOUT, CaptureOptions.defaults(), false);
    }

    public PowerShellRequest withTimeout(Duration timeout) {
        return new PowerShellRequest(requestId, script, timeout, capture, sensitive);
    }

    public PowerShellRequest withCapture(CaptureOptions capture) {
        return new PowerShellRequest(requestId, script, timeout, capture, sensitive);
    }

    public PowerShellRequest asSensitive() {
        return new PowerShellRequest(requestId, script, timeout, capture, true);
    }

    @Override
    public String toString() {
        return "PowerShellRequest[requestId=" + requestId + ", script=" + (sensitive ? "<redacted>" : script)
                + ", timeout=" + timeout + ", capture=" + capture + ", sensitive=" + sensitive + "]";
    }
}

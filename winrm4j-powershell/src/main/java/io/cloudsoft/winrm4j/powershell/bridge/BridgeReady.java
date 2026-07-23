package io.cloudsoft.winrm4j.powershell.bridge;

/**
 * Handshake sent by a bridge process once its persistent runspace is ready to receive requests.
 */
public record BridgeReady(String sessionToken, String powerShellVersion) {

    public BridgeReady {
        sessionToken = BridgeProtocol.requireSessionToken(sessionToken);
        if (powerShellVersion == null || powerShellVersion.isBlank()) {
            throw new IllegalArgumentException("powerShellVersion must not be blank");
        }
        powerShellVersion = powerShellVersion.trim();
    }
}

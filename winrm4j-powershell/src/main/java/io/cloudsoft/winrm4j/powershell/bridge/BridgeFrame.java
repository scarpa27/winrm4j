package io.cloudsoft.winrm4j.powershell.bridge;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * One authenticated-by-token, length-delimited bridge message.
 */
public record BridgeFrame(String sessionToken, UUID requestId, byte[] payload) {

    public BridgeFrame {
        sessionToken = BridgeProtocol.requireSessionToken(sessionToken);
        requestId = Objects.requireNonNull(requestId, "requestId");
        payload = Arrays.copyOf(Objects.requireNonNull(payload, "payload"), payload.length);
    }

    @Override
    public byte[] payload() {
        return Arrays.copyOf(payload, payload.length);
    }
}

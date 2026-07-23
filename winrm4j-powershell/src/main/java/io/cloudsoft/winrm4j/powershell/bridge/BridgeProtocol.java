package io.cloudsoft.winrm4j.powershell.bridge;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Constants and validation rules for the persistent PowerShell bridge wire format.
 */
public final class BridgeProtocol {

    public static final String VERSION = "PWSHBRIDGE/1";
    public static final int DEFAULT_MAX_PAYLOAD_BYTES = 8 * 1024 * 1024;
    public static final int MAX_HEADER_BYTES = 512;

    private static final Pattern SESSION_TOKEN = Pattern.compile("[A-Za-z0-9_-]{16,256}");

    private BridgeProtocol() {
    }

    static String requireSessionToken(String sessionToken) {
        String value = Objects.requireNonNull(sessionToken, "sessionToken");
        if (!SESSION_TOKEN.matcher(value).matches()) {
            throw new IllegalArgumentException("sessionToken must contain 16-256 URL-safe characters");
        }
        return value;
    }

    static int requirePayloadLimit(int maxPayloadBytes) {
        if (maxPayloadBytes <= 0) {
            throw new IllegalArgumentException("maxPayloadBytes must be positive");
        }
        return maxPayloadBytes;
    }
}

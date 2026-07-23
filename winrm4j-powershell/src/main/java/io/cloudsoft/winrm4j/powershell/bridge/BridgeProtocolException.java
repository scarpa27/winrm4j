package io.cloudsoft.winrm4j.powershell.bridge;

/**
 * Indicates a malformed, unexpected, or corrupted bridge frame.
 */
public class BridgeProtocolException extends RuntimeException {

    public BridgeProtocolException(String message) {
        super(message);
    }

    public BridgeProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}

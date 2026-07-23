package io.cloudsoft.winrm4j.powershell;

/**
 * Indicates that a framed bridge payload does not conform to the PowerShell bridge schema.
 */
public class PowerShellProtocolException extends RuntimeException {

    public PowerShellProtocolException(String message) {
        super(message);
    }

    public PowerShellProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}

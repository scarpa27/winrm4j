package io.cloudsoft.winrm4j.powershell;

/**
 * The persistent bridge can no longer safely accept another request.
 */
public class PowerShellSessionLostException extends IllegalStateException {

    public PowerShellSessionLostException(String message) {
        super(message);
    }

    public PowerShellSessionLostException(String message, Throwable cause) {
        super(message, cause);
    }
}

package io.cloudsoft.winrm4j.powershell;

/**
 * The explicit bootstrap deployment or cleanup command failed before a persistent session could be used.
 */
public class BootstrapDeploymentException extends IllegalStateException {

    public BootstrapDeploymentException(String message) {
        super(message);
    }

    public BootstrapDeploymentException(String message, Throwable cause) {
        super(message, cause);
    }
}

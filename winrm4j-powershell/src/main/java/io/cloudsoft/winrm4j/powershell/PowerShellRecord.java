package io.cloudsoft.winrm4j.powershell;

/**
 * A normalized non-pipeline PowerShell stream record.
 */
public record PowerShellRecord(String message, String category, String fullyQualifiedErrorId, String raw) {

    public PowerShellRecord {
        if (message == null) {
            throw new NullPointerException("message");
        }
    }
}

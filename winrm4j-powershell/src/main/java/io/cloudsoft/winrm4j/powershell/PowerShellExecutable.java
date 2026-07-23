package io.cloudsoft.winrm4j.powershell;

/**
 * PowerShell hosts supported by the persistent-session bridge.
 */
public enum PowerShellExecutable {
    WINDOWS_POWERSHELL("powershell.exe"),
    POWERSHELL("pwsh.exe");

    private final String command;

    PowerShellExecutable(String command) {
        this.command = command;
    }

    /**
     * The executable name to start on the remote Windows host.
     */
    public String command() {
        return command;
    }
}

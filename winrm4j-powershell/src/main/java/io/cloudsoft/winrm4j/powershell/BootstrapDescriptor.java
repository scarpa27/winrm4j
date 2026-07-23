package io.cloudsoft.winrm4j.powershell;

import java.util.List;
import java.util.Objects;

import io.cloudsoft.winrm4j.client.CommandSpec;

/**
 * Location and host executable for a bridge script predeployed on the remote machine.
 *
 * <p>The bridge script is supplied by an administrator. To stage the bundled script temporarily,
 * explicitly select {@link TemporaryBootstrap} instead.</p>
 */
public record BootstrapDescriptor(PowerShellExecutable executable, String remoteScriptPath) {

    public BootstrapDescriptor {
        executable = Objects.requireNonNull(executable, "executable");
        if (remoteScriptPath == null || remoteScriptPath.isBlank()) {
            throw new IllegalArgumentException("remoteScriptPath must not be blank");
        }
    }

    public static BootstrapDescriptor windowsPowerShell(String remoteScriptPath) {
        return new BootstrapDescriptor(PowerShellExecutable.WINDOWS_POWERSHELL, remoteScriptPath);
    }

    public static BootstrapDescriptor powerShell(String remoteScriptPath) {
        return new BootstrapDescriptor(PowerShellExecutable.POWERSHELL, remoteScriptPath);
    }

    /**
     * Builds the WinRM command which starts one bridge process for the lifetime of a session.
     */
    public CommandSpec command(String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) {
            throw new IllegalArgumentException("sessionToken must not be blank");
        }
        return new CommandSpec(executable.command(), List.of(
                "-NoLogo",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy", "Bypass",
                "-File", remoteScriptPath,
                "-SessionToken", sessionToken), true);
    }
}

package io.cloudsoft.winrm4j.powershell;

import java.util.Objects;

/**
 * Explicit opt-in deployment of the bundled bridge to a random user-temporary file on the remote host.
 *
 * <p>The bridge bytes are SHA-256 verified before the persistent process starts and are removed on normal
 * session cleanup. This mode is intended for development and controlled test environments. Use
 * {@link BootstrapDescriptor} when an administrator predeploys the bridge.</p>
 */
public record TemporaryBootstrap(PowerShellExecutable executable) {

    public TemporaryBootstrap {
        executable = Objects.requireNonNull(executable, "executable");
    }

    public static TemporaryBootstrap windowsPowerShell() {
        return new TemporaryBootstrap(PowerShellExecutable.WINDOWS_POWERSHELL);
    }

    public static TemporaryBootstrap powerShell() {
        return new TemporaryBootstrap(PowerShellExecutable.POWERSHELL);
    }
}

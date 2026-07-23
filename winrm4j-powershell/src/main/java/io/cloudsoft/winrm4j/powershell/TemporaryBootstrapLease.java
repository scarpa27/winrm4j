package io.cloudsoft.winrm4j.powershell;

import java.util.Objects;

import io.cloudsoft.winrm4j.client.WinRmShell;

/** One uploaded bridge path and its best-effort cleanup action. */
final class TemporaryBootstrapLease {

    private final PowerShellExecutable executable;
    private final String remotePath;
    private boolean cleaned;

    TemporaryBootstrapLease(PowerShellExecutable executable, String remotePath) {
        this.executable = Objects.requireNonNull(executable, "executable");
        this.remotePath = Objects.requireNonNull(remotePath, "remotePath");
    }

    BootstrapDescriptor descriptor() {
        return new BootstrapDescriptor(executable, remotePath);
    }

    synchronized void cleanup(WinRmShell shell) {
        if (cleaned) {
            return;
        }
        cleaned = true;
        BootstrapCommandRunner.Result result = BootstrapCommandRunner.execute(shell, executable,
                TemporaryBootstrapUploader.cleanupScript(remotePath));
        if (result.exitCode() != null && result.exitCode() != 0) {
            throw new BootstrapDeploymentException("bootstrap cleanup command failed with exit code " + result.exitCode());
        }
        if (result.stderr().length > 0) {
            throw new BootstrapDeploymentException("bootstrap cleanup command wrote to standard error");
        }
    }
}

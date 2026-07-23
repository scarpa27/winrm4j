package io.cloudsoft.winrm4j.powershell;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.expectThrows;

import java.util.List;

import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.client.CommandSpec;

public class BootstrapDescriptorTest {

    @Test
    public void startsWindowsPowerShellWithoutAProfileOrCommandShell() {
        CommandSpec command = BootstrapDescriptor.windowsPowerShell("C:\\ProgramData\\WinRM4J\\bridge.ps1")
                .command("session-token");

        assertEquals(command.command(), "powershell.exe");
        assertEquals(command.arguments(), List.of(
                "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                "-File", "C:\\ProgramData\\WinRM4J\\bridge.ps1", "-SessionToken", "session-token"));
        assertEquals(command.skipCommandShell(), Boolean.TRUE);
    }

    @Test
    public void startsPowerShellSeven() {
        CommandSpec command = BootstrapDescriptor.powerShell("D:\\Tools\\bridge.ps1").command("session-token");

        assertEquals(command.command(), "pwsh.exe");
    }

    @Test
    public void rejectsMissingScriptOrSessionToken() {
        expectThrows(IllegalArgumentException.class, () -> BootstrapDescriptor.powerShell(" "));
        expectThrows(IllegalArgumentException.class,
                () -> BootstrapDescriptor.powerShell("C:\\bridge.ps1").command(" "));
    }
}

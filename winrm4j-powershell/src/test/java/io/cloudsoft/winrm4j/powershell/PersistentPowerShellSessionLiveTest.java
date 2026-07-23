package io.cloudsoft.winrm4j.powershell;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.time.Duration;
import java.util.List;

import org.apache.http.client.config.AuthSchemes;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import io.cloudsoft.winrm4j.client.WinRmClient;
import io.cloudsoft.winrm4j.client.WinRmClientBuilder;

/**
 * Opt-in integration coverage for a real WinRM endpoint; see {@code src/test/windows-container/README.md}.
 */
public class PersistentPowerShellSessionLiveTest {

    @DataProvider
    public Object[][] powerShellExecutables() {
        return new Object[][] {{PowerShellExecutable.WINDOWS_POWERSHELL}, {PowerShellExecutable.POWERSHELL}};
    }

    @DataProvider
    public Object[][] temporaryBootstrapExecutables() {
        return powerShellExecutables();
    }

    @Test(groups = "Live", dataProvider = "powerShellExecutables", timeOut = 120_000)
    public void preservesStateAndSurvivesANonTerminatingError(PowerShellExecutable executable) {
        try (WinRmClient client = createClient();
                PersistentPowerShellSession session = PersistentPowerShellSession.open(client, bootstrap(executable))) {
            PowerShellResult setup = session.execute(PowerShellRequest.script("""
                    Set-Location $env:TEMP
                    $env:WINRM4J_LIVE_MODE = 'present'
                    $global:winrm4jLiveCounter = 41
                    function global:Get-Winrm4jLiveValue { 'function' }
                    Set-Alias -Scope Global -Name winrm4jLiveAlias -Value Get-Winrm4jLiveValue
                    New-PSDrive -Name W4J -PSProvider FileSystem -Root $env:TEMP | Out-Null
                    'configured'
                    """));
            assertTrue(setup.isSuccessful());

            PowerShellResult observed = session.execute(PowerShellRequest.script("""
                    "{0}|{1}|{2}|{3}|{4}" -f (Get-Location).Path, $env:WINRM4J_LIVE_MODE,
                        (++$global:winrm4jLiveCounter), (& winrm4jLiveAlias), (Get-PSDrive -Name W4J).Root
                    """));
            assertTrue(observed.isSuccessful());
            String state = onlyDisplay(observed);
            assertTrue(state.contains("|present|42|function|"), state);

            PowerShellResult error = session.execute(PowerShellRequest.script("Write-Error 'expected non-terminating error'"));
            assertFalse(error.isSuccessful());
            assertFalse(error.errors().isEmpty());
            assertEquals(session.state(), PowerShellSessionState.READY);

            PowerShellResult recovered = session.execute(PowerShellRequest.script("'still alive'"));
            assertTrue(recovered.isSuccessful());
            assertEquals(onlyDisplay(recovered), "still alive");
        }
    }

    @Test(groups = "Live", dataProvider = "powerShellExecutables", timeOut = 120_000)
    public void reportsNativeExitCodeAndUnicode(PowerShellExecutable executable) {
        try (WinRmClient client = createClient();
                PersistentPowerShellSession session = PersistentPowerShellSession.open(client, bootstrap(executable))) {
            PowerShellResult nativeResult = session.execute(PowerShellRequest.script("cmd.exe /c exit 7"));
            assertTrue(nativeResult.nativeCommandInvoked());
            assertEquals(nativeResult.nativeExitCode(), Integer.valueOf(7));

            String unicode = "čćžšđ Привет 你好";
            PowerShellResult unicodeResult = session.execute(PowerShellRequest.script("'" + unicode + "'"));
            assertTrue(unicodeResult.isSuccessful());
            assertEquals(onlyDisplay(unicodeResult), unicode);
        }
    }

    @Test(groups = "Live", dataProvider = "powerShellExecutables", timeOut = 120_000)
    public void quarantinesSessionAfterRequestDeadline(PowerShellExecutable executable) {
        try (WinRmClient client = createClient();
                PersistentPowerShellSession session = PersistentPowerShellSession.open(client, bootstrap(executable))) {
            PowerShellResult timedOut = session.execute(
                    PowerShellRequest.script("Start-Sleep -Seconds 5").withTimeout(Duration.ofMillis(100)));

            assertEquals(timedOut.state(), PipelineState.STOPPED);
            assertEquals(timedOut.sessionHealth(), SessionHealth.BROKEN);
            assertEquals(session.state(), PowerShellSessionState.BROKEN);
        }
    }

    @Test(groups = "Live", dataProvider = "temporaryBootstrapExecutables", timeOut = 120_000)
    public void stagesTheBundledBridgeThroughWinRmStdin(PowerShellExecutable executable) {
        try (WinRmClient client = createClient();
                PersistentPowerShellSession session = PersistentPowerShellSession.open(client,
                        new TemporaryBootstrap(executable))) {
            PowerShellResult first = session.execute(PowerShellRequest.script("$env:WINRM4J_TEMPORARY_BRIDGE = 'ready'"));
            PowerShellResult second = session.execute(PowerShellRequest.script("$env:WINRM4J_TEMPORARY_BRIDGE"));

            assertTrue(first.isSuccessful());
            assertTrue(second.isSuccessful());
            assertEquals(onlyDisplay(second), "ready");
        }
    }

    private static WinRmClient createClient() {
        WinRmClientBuilder builder = WinRmClient.builder(requiredProperty("winrm4j.live.endpoint"));
        builder.authenticationScheme(AuthSchemes.BASIC);
        builder.credentials(requiredProperty("winrm4j.live.username"), requiredProperty("winrm4j.live.password"));
        builder.codePage(WinRmClientBuilder.UTF8_CODEPAGE);
        return builder.build();
    }

    private static BootstrapDescriptor bootstrap(PowerShellExecutable executable) {
        return new BootstrapDescriptor(executable, requiredProperty("winrm4j.live.scriptPath"));
    }

    private static String onlyDisplay(PowerShellResult result) {
        List<PowerShellValue> values = result.output();
        assertEquals(values.size(), 1, result.toString());
        return values.get(0).display();
    }

    private static String requiredProperty(String name) {
        String value = System.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Live test requires -D" + name);
        }
        return value;
    }
}

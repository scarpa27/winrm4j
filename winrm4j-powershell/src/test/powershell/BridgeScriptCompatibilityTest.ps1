[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$BridgeScript,
    [string[]]$TargetHost = @('powershell.exe', 'pwsh.exe')
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$sessionToken = 'abcdefghijklmnopqrst'
$capture = [ordered]@{
    output = $true
    errors = $true
    warnings = $true
    verbose = $true
    debug = $true
    information = $true
    progress = $false
}

function New-TestFrame {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][string]$PayloadJson
    )

    [byte[]]$payload = [System.Text.Encoding]::UTF8.GetBytes($PayloadJson)
    $sha256 = [System.Security.Cryptography.SHA256]::Create()
    try {
        $checksum = ([System.BitConverter]::ToString($sha256.ComputeHash($payload))).Replace('-', '').ToLowerInvariant()
    }
    finally {
        $sha256.Dispose()
    }
    [byte[]]$header = [System.Text.Encoding]::ASCII.GetBytes(
        "PWSHBRIDGE/1 $sessionToken $($RequestId.ToString()) $($payload.Length) $checksum`n")
    [byte[]]$frame = New-Object byte[] ($header.Length + $payload.Length)
    [System.Array]::Copy($header, 0, $frame, 0, $header.Length)
    [System.Array]::Copy($payload, 0, $frame, $header.Length, $payload.Length)
    return ,$frame
}

function New-ExecuteRequest {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][string]$Script,
        [Int64]$TimeoutMs = 30000
    )

    return ([ordered]@{
        type = 'execute'
        requestId = $RequestId.ToString()
        script = $Script
        timeoutMs = $TimeoutMs
        capture = $capture
        sensitive = $false
    } | ConvertTo-Json -Compress -Depth 8)
}

function New-CloseRequest {
    param([Parameter(Mandatory = $true)][Guid]$RequestId)

    return ([ordered]@{
        type = 'close'
        requestId = $RequestId.ToString()
    } | ConvertTo-Json -Compress -Depth 8)
}

function Test-BridgeHost {
    param(
        [Parameter(Mandatory = $true)][string]$HostPath,
        [Parameter(Mandatory = $true)][byte[]]$WireInput
    )

    $processInfo = New-Object System.Diagnostics.ProcessStartInfo
    $processInfo.FileName = $HostPath
    $processInfo.Arguments = "-NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File `"$BridgeScript`" -SessionToken $sessionToken"
    $processInfo.UseShellExecute = $false
    $processInfo.RedirectStandardInput = $true
    $processInfo.RedirectStandardOutput = $true
    $processInfo.RedirectStandardError = $true

    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $processInfo
    if (-not $process.Start()) {
        throw "Could not start $HostPath."
    }
    $process.StandardInput.BaseStream.Write($WireInput, 0, $WireInput.Length)
    $process.StandardInput.Close()
    $output = New-Object System.IO.MemoryStream
    $process.StandardOutput.BaseStream.CopyTo($output)
    $standardError = $process.StandardError.ReadToEnd()
    $process.WaitForExit()

    $text = [System.Text.Encoding]::UTF8.GetString($output.ToArray())
    if ($process.ExitCode -ne 0) {
        throw "$HostPath exited with $($process.ExitCode): $standardError"
    }
    if ($text -notmatch '"type":"ready"' -or $text -notmatch 'present\|1\|function\|' -or
            $text -notmatch 'after-exit' -or
            $text -notmatch '"nativeExitCode":7,"nativeCommandInvoked":true' -or
            $text -notmatch '"pipelineState":"Stopped"' -or $text -notmatch '"sessionHealth":"broken"' -or
            $text -notmatch '"type":"closed"' -or ([regex]::Matches($text, '"type":"result"')).Count -ne 7) {
        throw "$HostPath did not return state persistence, duplicate-request, exit recovery, native-command, timeout, and close results: $text"
    }
    Write-Output "$($HostPath): persistent bridge state verified"
}

$firstId = [Guid]::NewGuid()
$stateId = [Guid]::NewGuid()
$nativeId = [Guid]::NewGuid()
$exitId = [Guid]::NewGuid()
$recoveryId = [Guid]::NewGuid()
$timeoutId = [Guid]::NewGuid()
$closeId = [Guid]::NewGuid()
[byte[]]$firstFrame = New-TestFrame $firstId (New-ExecuteRequest $firstId "Set-Location `$env:TEMP; `$env:WINRM4J_PERSISTENCE_TEST = 'present'; `$global:WINRM4J_DUPLICATE_TEST = 0; function global:Get-Winrm4jBridgeValue { 'function' }; Set-Alias -Scope Global -Name winrm4jBridgeAlias -Value Get-Winrm4jBridgeValue; New-PSDrive -Name W4J -PSProvider FileSystem -Root `$env:TEMP | Out-Null; ++`$global:WINRM4J_DUPLICATE_TEST")
[byte[]]$duplicateFrame = New-TestFrame $firstId (New-ExecuteRequest $firstId "Set-Location `$env:TEMP; `$env:WINRM4J_PERSISTENCE_TEST = 'present'; `$global:WINRM4J_DUPLICATE_TEST = 0; function global:Get-Winrm4jBridgeValue { 'function' }; Set-Alias -Scope Global -Name winrm4jBridgeAlias -Value Get-Winrm4jBridgeValue; New-PSDrive -Name W4J -PSProvider FileSystem -Root `$env:TEMP | Out-Null; ++`$global:WINRM4J_DUPLICATE_TEST")
[byte[]]$stateFrame = New-TestFrame $stateId (New-ExecuteRequest $stateId '"{0}|{1}|{2}|{3}|{4}" -f $PWD.Path, $env:WINRM4J_PERSISTENCE_TEST, $global:WINRM4J_DUPLICATE_TEST, (& winrm4jBridgeAlias), (Get-PSDrive -Name W4J).Root')
[byte[]]$nativeFrame = New-TestFrame $nativeId (New-ExecuteRequest $nativeId 'cmd.exe /c exit 7')
[byte[]]$exitFrame = New-TestFrame $exitId (New-ExecuteRequest $exitId 'exit 23')
[byte[]]$recoveryFrame = New-TestFrame $recoveryId (New-ExecuteRequest $recoveryId "'after-exit'")
[byte[]]$timeoutFrame = New-TestFrame $timeoutId (New-ExecuteRequest $timeoutId 'Start-Sleep -Seconds 2' 100)
[byte[]]$closeFrame = New-TestFrame $closeId (New-CloseRequest $closeId)
[byte[]]$wireInput = New-Object byte[] ($firstFrame.Length + $duplicateFrame.Length + $stateFrame.Length + $nativeFrame.Length + $exitFrame.Length + $recoveryFrame.Length + $timeoutFrame.Length + $closeFrame.Length)
$offset = 0
foreach ($frame in @($firstFrame, $duplicateFrame, $stateFrame, $nativeFrame, $exitFrame, $recoveryFrame, $timeoutFrame, $closeFrame)) {
    [System.Array]::Copy($frame, 0, $wireInput, $offset, $frame.Length)
    $offset += $frame.Length
}

foreach ($hostPath in $TargetHost) {
    Test-BridgeHost $hostPath $wireInput
}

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
        [Parameter(Mandatory = $true)][string]$Script
    )

    return ([ordered]@{
        type = 'execute'
        requestId = $RequestId.ToString()
        script = $Script
        timeoutMs = 30000
        capture = $capture
        sensitive = $false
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
    if ($text -notmatch '"type":"ready"' -or $text -notmatch 'present' -or
            ([regex]::Matches($text, '"type":"result"')).Count -ne 2) {
        throw "$HostPath did not return two successful persistent-session results: $text"
    }
    Write-Output "$($HostPath): persistent bridge state verified"
}

$firstId = [Guid]::NewGuid()
$secondId = [Guid]::NewGuid()
[byte[]]$firstFrame = New-TestFrame $firstId (New-ExecuteRequest $firstId "Set-Location `$env:TEMP; `$env:WINRM4J_PERSISTENCE_TEST = 'present'; 'first'")
[byte[]]$secondFrame = New-TestFrame $secondId (New-ExecuteRequest $secondId '"{0}|{1}" -f $PWD.Path, $env:WINRM4J_PERSISTENCE_TEST')
[byte[]]$wireInput = New-Object byte[] ($firstFrame.Length + $secondFrame.Length)
[System.Array]::Copy($firstFrame, 0, $wireInput, 0, $firstFrame.Length)
[System.Array]::Copy($secondFrame, 0, $wireInput, $firstFrame.Length, $secondFrame.Length)

foreach ($hostPath in $TargetHost) {
    Test-BridgeHost $hostPath $wireInput
}

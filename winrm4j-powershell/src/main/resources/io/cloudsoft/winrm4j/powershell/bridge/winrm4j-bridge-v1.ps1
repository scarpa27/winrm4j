[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[A-Za-z0-9_-]{16,256}$')]
    [string]$SessionToken
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$script:BridgeInput = [System.Console]::OpenStandardInput()
$script:BridgeOutput = [System.Console]::OpenStandardOutput()
$script:Ascii = [System.Text.Encoding]::ASCII
$script:Utf8 = New-Object System.Text.UTF8Encoding($false)
$script:MaximumPayloadBytes = 8 * 1024 * 1024
$script:MaximumHeaderBytes = 512
$script:ProtocolVersion = 'PWSHBRIDGE/1'
$script:CompletedResponseLimit = 128
$script:CompletedResponses = New-Object 'System.Collections.Generic.Dictionary[string,string]'
$script:CompletedResponseOrder = New-Object 'System.Collections.Generic.Queue[string]'

function Get-BridgeSha256Hex {
    param([Parameter(Mandatory = $true)][byte[]]$Bytes)

    $sha256 = [System.Security.Cryptography.SHA256]::Create()
    try {
        return ([System.BitConverter]::ToString($sha256.ComputeHash($Bytes))).Replace('-', '').ToLowerInvariant()
    }
    finally {
        $sha256.Dispose()
    }
}

function Write-BridgeFrame {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][string]$PayloadJson
    )

    $payload = $script:Utf8.GetBytes($PayloadJson)
    if ($payload.Length -gt $script:MaximumPayloadBytes) {
        throw "Bridge response exceeds the maximum payload size."
    }
    $checksum = Get-BridgeSha256Hex $payload
    $header = "$($script:ProtocolVersion) $SessionToken $($RequestId.ToString()) $($payload.Length) $checksum`n"
    $headerBytes = $script:Ascii.GetBytes($header)
    $script:BridgeOutput.Write($headerBytes, 0, $headerBytes.Length)
    if ($payload.Length -gt 0) {
        $script:BridgeOutput.Write($payload, 0, $payload.Length)
    }
    $script:BridgeOutput.Flush()
}

function ConvertTo-BridgeMessageJson {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][System.Collections.IDictionary]$Message
    )

    $Message['requestId'] = $RequestId.ToString()
    return ($Message | ConvertTo-Json -Compress -Depth 8)
}

function Write-BridgeMessage {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][System.Collections.IDictionary]$Message
    )

    Write-BridgeFrame $RequestId (ConvertTo-BridgeMessageJson $RequestId $Message)
}

function Save-CompletedBridgeResponse {
    param(
        [Parameter(Mandatory = $true)][Guid]$RequestId,
        [Parameter(Mandatory = $true)][string]$PayloadJson
    )

    $key = $RequestId.ToString()
    if ($script:CompletedResponses.ContainsKey($key)) {
        return
    }
    $script:CompletedResponses.Add($key, $PayloadJson)
    $script:CompletedResponseOrder.Enqueue($key)
    if ($script:CompletedResponseOrder.Count -gt $script:CompletedResponseLimit) {
        $expiredKey = $script:CompletedResponseOrder.Dequeue()
        [void]$script:CompletedResponses.Remove($expiredKey)
    }
}

function Read-BridgeFrame {
    $headerBytes = New-Object 'System.Collections.Generic.List[byte]'
    while ($true) {
        $next = $script:BridgeInput.ReadByte()
        if ($next -lt 0) {
            if ($headerBytes.Count -eq 0) {
                return $null
            }
            throw 'Bridge input ended in a frame header.'
        }
        if ($next -eq 10) {
            break
        }
        if ($headerBytes.Count -ge $script:MaximumHeaderBytes) {
            throw 'Bridge frame header exceeds the maximum size.'
        }
        [void]$headerBytes.Add([byte]$next)
    }

    $header = $script:Ascii.GetString($headerBytes.ToArray())
    $parts = $header.Split(' ')
    if ($parts.Length -ne 5 -or $parts[0] -ne $script:ProtocolVersion) {
        throw 'Unsupported bridge frame header.'
    }
    if ($parts[1] -ne $SessionToken) {
        throw 'Bridge frame session token mismatch.'
    }

    $requestId = [Guid]::Empty
    if (-not [Guid]::TryParse($parts[2], [ref]$requestId)) {
        throw 'Bridge frame request ID is invalid.'
    }
    $length = 0L
    if (-not [Int64]::TryParse($parts[3], [ref]$length) -or $length -lt 0 -or $length -gt $script:MaximumPayloadBytes) {
        throw 'Bridge frame payload length is invalid.'
    }
    if ($parts[4] -notmatch '^[A-Fa-f0-9]{64}$') {
        throw 'Bridge frame checksum is invalid.'
    }

    $payload = New-Object byte[] ([int]$length)
    $offset = 0
    while ($offset -lt $payload.Length) {
        $read = $script:BridgeInput.Read($payload, $offset, $payload.Length - $offset)
        if ($read -le 0) {
            throw 'Bridge input ended in a frame payload.'
        }
        $offset += $read
    }
    $actualChecksum = Get-BridgeSha256Hex $payload
    if (-not [System.StringComparer]::OrdinalIgnoreCase.Equals($actualChecksum, $parts[4])) {
        throw 'Bridge frame checksum mismatch.'
    }

    return [pscustomobject]@{
        RequestId = $requestId
        Payload = $payload
    }
}

function Get-CaptureOption {
    param(
        [Parameter(Mandatory = $true)]$Capture,
        [Parameter(Mandatory = $true)][string]$Name
    )

    $property = $Capture.PSObject.Properties[$Name]
    return $null -ne $property -and [bool]$property.Value
}

function Convert-BridgeOutputValue {
    param($Value)

    if ($null -eq $Value) {
        return [ordered]@{ kind = 'null'; typeNames = @(); display = $null }
    }
    $kind = if ($Value -is [string]) { 'string' } elseif ($Value -is [bool]) { 'boolean' } `
        elseif ($Value -is [ValueType]) { 'value' } else { 'object' }
    return [ordered]@{
        kind = $kind
        typeNames = @($Value.PSObject.TypeNames)
        display = [string]$Value
    }
}

function Convert-BridgeRecord {
    param([Parameter(Mandatory = $true)]$Record)

    $category = $null
    $errorId = $null
    if ($Record.PSObject.Properties['CategoryInfo']) {
        $category = [string]$Record.CategoryInfo.Category
    }
    if ($Record.PSObject.Properties['FullyQualifiedErrorId']) {
        $errorId = [string]$Record.FullyQualifiedErrorId
    }
    return [ordered]@{
        message = [string]$Record
        category = $category
        fullyQualifiedErrorId = $errorId
        raw = [string]$Record
    }
}

function Convert-BridgeRecords {
    param(
        [Parameter(Mandatory = $true)]$Records,
        [Parameter(Mandatory = $true)][bool]$Capture
    )

    if (-not $Capture) {
        return @()
    }
    return @($Records | ForEach-Object { Convert-BridgeRecord $_ })
}

function Invoke-BridgeRequest {
    param(
        [Parameter(Mandatory = $true)]$Request,
        [Parameter(Mandatory = $true)][System.Management.Automation.Runspaces.Runspace]$Runspace
    )

    if ($Request.type -ne 'execute') {
        throw 'Unsupported bridge request type.'
    }
    if ([string]::IsNullOrWhiteSpace([string]$Request.script)) {
        throw 'Bridge request script is required.'
    }
    if ($null -eq $Request.capture) {
        throw 'Bridge request capture settings are required.'
    }
    $timeoutMs = 0L
    if (-not [Int64]::TryParse([string]$Request.timeoutMs, [ref]$timeoutMs) -or $timeoutMs -le 0) {
        throw 'Bridge request timeoutMs must be a positive integer.'
    }

    $pipeline = [System.Management.Automation.PowerShell]::Create()
    $pipeline.Runspace = $Runspace
    $started = [DateTime]::UtcNow
    $output = @()
    $failure = $null
    $timedOut = $false
    try {
        # False is intentional: command scope must be the shared runspace so cd and variables persist.
        [void]$pipeline.AddScript('$global:LASTEXITCODE = $null', $false)
        [void]$pipeline.AddScript([string]$Request.script, $false)
        $async = $pipeline.BeginInvoke()
        while (-not $async.AsyncWaitHandle.WaitOne(25)) {
            if (([DateTime]::UtcNow - $started).TotalMilliseconds -ge $timeoutMs) {
                $timedOut = $true
                try {
                    $pipeline.Stop()
                }
                catch {
                    # EndInvoke below reports the pipeline terminal state.
                }
                break
            }
        }
        $output = @($pipeline.EndInvoke($async))
    }
    catch {
        $failure = $_
    }
    finally {
        $durationMs = [int64]([DateTime]::UtcNow - $started).TotalMilliseconds
    }

    $state = [string]$pipeline.InvocationStateInfo.State
    if ([string]::IsNullOrWhiteSpace($state)) {
        $state = if ($null -eq $failure) { 'Completed' } else { 'Failed' }
    }
    if ($timedOut) {
        $state = 'Stopped'
    }
    $hadErrors = $pipeline.HadErrors -or $null -ne $failure -or $timedOut
    $lastExitCode = $Runspace.SessionStateProxy.GetVariable('LASTEXITCODE')
    $nativeCommandInvoked = $null -ne $lastExitCode
    $nativeExitCode = if ($nativeCommandInvoked) { [int]$lastExitCode } else { $null }
    $errors = @(Convert-BridgeRecords $pipeline.Streams.Error (Get-CaptureOption $Request.capture 'errors'))
    if ($null -ne $failure -and (Get-CaptureOption $Request.capture 'errors') -and $errors.Count -eq 0) {
        $errors = @(Convert-BridgeRecord $failure)
    }

    $result = [ordered]@{
        type = 'result'
        pipelineState = $state
        hadErrors = $hadErrors
        output = if (Get-CaptureOption $Request.capture 'output') {
            @($output | ForEach-Object { Convert-BridgeOutputValue $_ })
        } else { @() }
        errors = $errors
        warnings = @(Convert-BridgeRecords $pipeline.Streams.Warning (Get-CaptureOption $Request.capture 'warnings'))
        verbose = @(Convert-BridgeRecords $pipeline.Streams.Verbose (Get-CaptureOption $Request.capture 'verbose'))
        debug = @(Convert-BridgeRecords $pipeline.Streams.Debug (Get-CaptureOption $Request.capture 'debug'))
        information = @(Convert-BridgeRecords $pipeline.Streams.Information (Get-CaptureOption $Request.capture 'information'))
        progress = @(Convert-BridgeRecords $pipeline.Streams.Progress (Get-CaptureOption $Request.capture 'progress'))
        nativeExitCode = $nativeExitCode
        nativeCommandInvoked = $nativeCommandInvoked
        durationMs = $durationMs
        sessionHealth = if ($timedOut) { 'broken' } else { 'ready' }
    }
    $pipeline.Dispose()
    return $result
}

$runspace = [System.Management.Automation.Runspaces.RunspaceFactory]::CreateRunspace()
$runspace.Open()
try {
    Write-BridgeMessage ([Guid]::Empty) ([ordered]@{
        type = 'ready'
        sessionToken = $SessionToken
        protocolVersion = $script:ProtocolVersion
        powerShellVersion = $PSVersionTable.PSVersion.ToString()
    })

    while ($true) {
        $frame = Read-BridgeFrame
        if ($null -eq $frame) {
            break
        }
        $requestKey = $frame.RequestId.ToString()
        $cachedResponse = $null
        if ($script:CompletedResponses.TryGetValue($requestKey, [ref]$cachedResponse)) {
            Write-BridgeFrame $frame.RequestId $cachedResponse
            continue
        }
        try {
            $requestJson = $script:Utf8.GetString($frame.Payload)
            $request = $requestJson | ConvertFrom-Json
            if ($request.type -eq 'close') {
                $response = [ordered]@{ type = 'closed' }
                $closeRequested = $true
            }
            else {
                $response = Invoke-BridgeRequest $request $runspace
                $closeRequested = $false
            }
            $responseJson = ConvertTo-BridgeMessageJson $frame.RequestId $response
        }
        catch {
            $closeRequested = $false
            $responseJson = ConvertTo-BridgeMessageJson $frame.RequestId ([ordered]@{
                type = 'protocol-error'
                message = $_.Exception.Message
            })
        }
        Save-CompletedBridgeResponse $frame.RequestId $responseJson
        Write-BridgeFrame $frame.RequestId $responseJson
        if ($closeRequested) {
            break
        }
    }
}
finally {
    $runspace.Dispose()
    $script:BridgeOutput.Dispose()
    $script:BridgeInput.Dispose()
}

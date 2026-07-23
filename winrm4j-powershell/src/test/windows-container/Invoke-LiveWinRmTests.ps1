[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string[]]$JavaHome,
    [string]$ImageName = 'winrm4j-live',
    [string]$ContainerName = 'winrm4j-live'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..\..')).Path
$moduleRoot = Join-Path $repositoryRoot 'winrm4j-powershell'
$dockerfile = Join-Path $PSScriptRoot 'Dockerfile'

& docker build --isolation=hyperv -t $ImageName -f $dockerfile $moduleRoot
if ($LASTEXITCODE -ne 0) {
    throw "Docker build failed with exit code $LASTEXITCODE."
}

& docker run --rm -d --name $ContainerName -p 127.0.0.1::5985 $ImageName
if ($LASTEXITCODE -ne 0) {
    throw "Docker run failed with exit code $LASTEXITCODE."
}

try {
    $healthDeadline = (Get-Date).AddMinutes(2)
    do {
        $health = (& docker inspect --format '{{.State.Health.Status}}' $ContainerName).Trim()
        if ($LASTEXITCODE -ne 0) {
            throw "Could not inspect the WinRM container (exit code $LASTEXITCODE)."
        }
        if ($health -eq 'healthy') {
            break
        }
        if ($health -eq 'unhealthy' -or (Get-Date) -ge $healthDeadline) {
            & docker logs $ContainerName
            throw "WinRM container did not become healthy (state: $health)."
        }
        Start-Sleep -Seconds 2
    } while ($true)

    $port = ((& docker port $ContainerName 5985/tcp).Trim().Split(':')[-1])
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($port)) {
        throw "Could not determine the mapped WinRM port (exit code $LASTEXITCODE)."
    }
    $endpoint = "http://127.0.0.1:$port/wsman"

    foreach ($home in $JavaHome) {
        $jdkHome = (Resolve-Path -LiteralPath $home).Path
        $java = Join-Path $jdkHome 'bin\java.exe'
        if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
            throw "Java executable was not found under $jdkHome."
        }

        $previousJavaHome = $env:JAVA_HOME
        $previousPath = $env:Path
        try {
            $env:JAVA_HOME = $jdkHome
            $env:Path = "$(Join-Path $jdkHome 'bin');$previousPath"
            & mvn -pl winrm4j-powershell -am -PLive test `
                "-Dwinrm4j.live.endpoint=$endpoint" `
                '-Dwinrm4j.live.username=winrm4j-test' `
                '-Dwinrm4j.live.password=WinRm4j!Test123' `
                '-Dwinrm4j.live.scriptPath=C:\ProgramData\winrm4j\winrm4j-bridge-v1.ps1'
            if ($LASTEXITCODE -ne 0) {
                throw "Live WinRM regression failed with exit code $LASTEXITCODE under $jdkHome."
            }
        }
        finally {
            if ($null -eq $previousJavaHome) {
                Remove-Item Env:JAVA_HOME -ErrorAction SilentlyContinue
            }
            else {
                $env:JAVA_HOME = $previousJavaHome
            }
            $env:Path = $previousPath
        }
    }
}
finally {
    & docker stop $ContainerName
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "Could not stop the WinRM container (exit code $LASTEXITCODE)."
    }
}

# Windows-container WinRM regression fixture

This fixture runs a genuine Windows WS-Man endpoint; it is not a protocol mock. It is intentionally
insecure: HTTP plus Basic authentication and a fixed test-only local administrator account. Bind its
port to loopback only, never publish the image to a public registry, and do not reuse its configuration
outside automated tests.

The base image is `mcr.microsoft.com/dotnet/sdk:9.0-windowsservercore-ltsc2025`. It provides `pwsh.exe`
and Windows Server Core provides `powershell.exe`, allowing the same endpoint to validate PowerShell 7
and Windows PowerShell 5.1.

## Prerequisites

- A Windows Server host or Windows 11 Pro/Enterprise host able to run **Windows containers**.
- Docker Desktop/Engine switched to the Windows daemon: `docker version` must report `windows` for the
  server OS.
- Use Hyper-V isolation when host/image compatibility requires it.

Windows 11 Home is not a supported Windows-container host, so this fixture is intended for a compatible
self-hosted CI runner or a disposable Windows Server VM.

## Run the regression lane

From the repository root, use PowerShell:

```powershell
docker build --isolation=hyperv -t winrm4j-live -f winrm4j-powershell/src/test/windows-container/Dockerfile winrm4j-powershell
docker run --rm -d --name winrm4j-live -p 127.0.0.1::5985 winrm4j-live
$healthDeadline = (Get-Date).AddMinutes(2)
do {
  $health = docker inspect --format '{{.State.Health.Status}}' winrm4j-live
  if ($health -eq 'healthy') { break }
  if ($health -eq 'unhealthy' -or (Get-Date) -ge $healthDeadline) {
    docker logs winrm4j-live
    throw "WinRM container did not become healthy (state: $health)"
  }
  Start-Sleep -Seconds 2
} while ($true)
$port = (docker port winrm4j-live 5985/tcp).Split(':')[-1]

$taskJdk21 = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot'
$env:JAVA_HOME = $taskJdk21
$env:Path = "$(Join-Path $taskJdk21 'bin');$env:Path"
mvn -pl winrm4j-powershell -am -PLive test `
  -Dwinrm4j.live.endpoint="http://127.0.0.1:$port/wsman" `
  -Dwinrm4j.live.username=winrm4j-test `
  -Dwinrm4j.live.password='WinRm4j!Test123' `
  -Dwinrm4j.live.scriptPath='C:\ProgramData\winrm4j\winrm4j-bridge-v1.ps1'

docker stop winrm4j-live
```

Repeat the Maven command with Java 25. The `Live` test runs state-persistence, error recovery,
native-exit, and Unicode assertions once through `powershell.exe` and once through `pwsh.exe`.

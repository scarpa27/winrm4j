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

From the repository root, use PowerShell. Pass every JDK to validate; the runner starts one
loopback-only container, waits for a real WS-Man health check, runs the `Live` Maven profile for each
JDK, preserves any Maven failure, and stops the container in `finally`.

```powershell
.\winrm4j-powershell\src\test\windows-container\Invoke-LiveWinRmTests.ps1 `
  -JavaHome @(
    'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot',
    'C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot'
  )
```

The `Live` test runs predeployed and temporary-upload bridge sessions through both `powershell.exe` and
`pwsh.exe`, including state-persistence, error recovery, request-deadline quarantine, native-exit, and Unicode
assertions. The temporary-upload lane verifies the real WS-Man stdin staging path and its normal cleanup sequence.

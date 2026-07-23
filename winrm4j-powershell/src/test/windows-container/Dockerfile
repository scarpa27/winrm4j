# escape=`
# The .NET SDK image contains pwsh. Windows Server Core also supplies Windows PowerShell 5.1.
FROM mcr.microsoft.com/dotnet/sdk:9.0-windowsservercore-ltsc2025

SHELL ["powershell.exe", "-NoLogo", "-NoProfile", "-Command", "$ErrorActionPreference = 'Stop'; $ProgressPreference = 'SilentlyContinue';"]

ENV POWERSHELL_TELEMETRY_OPTOUT=1

COPY src/main/resources/io/cloudsoft/winrm4j/powershell/bridge/winrm4j-bridge-v1.ps1 C:/ProgramData/winrm4j/winrm4j-bridge-v1.ps1
COPY src/test/windows-container/Start-WinRm.ps1 C:/winrm4j/Start-WinRm.ps1

# Deliberately non-secret, test-only account. The image must only be published to a private test registry.
RUN $password = ConvertTo-SecureString 'WinRm4j!Test123' -AsPlainText -Force; `
    New-LocalUser -Name 'winrm4j-test' -Password $password -PasswordNeverExpires -AccountNeverExpires; `
    Add-LocalGroupMember -Group 'Administrators' -Member 'winrm4j-test'; `
    New-ItemProperty -Path 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System' `
        -Name 'LocalAccountTokenFilterPolicy' -PropertyType DWord -Value 1 -Force | Out-Null

EXPOSE 5985

HEALTHCHECK --interval=5s --timeout=10s --start-period=30s --retries=12 `
    CMD powershell.exe -NoLogo -NoProfile -NonInteractive -Command "Test-WSMan -ComputerName localhost -ErrorAction Stop | Out-Null"

ENTRYPOINT ["powershell.exe", "-NoLogo", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "C:\\winrm4j\\Start-WinRm.ps1"]

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

Set-Service -Name WinRM -StartupType Automatic
Enable-PSRemoting -Force -SkipNetworkProfileCheck
Set-Item -Path WSMan:\localhost\Service\Auth\Basic -Value $true
Set-Item -Path WSMan:\localhost\Service\AllowUnencrypted -Value $true
Start-Service -Name WinRM

Write-Host 'WinRM test listener is ready on port 5985.'
while ($true) {
    Start-Sleep -Seconds 3600
}

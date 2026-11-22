param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver'
)

# Обновляет плагин в системной установке DBeaver и перезапускает её с -clean.
# Запускать от администратора: .\tools\verify-setup.ps1
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent

$isAdmin = ([Security.Principal.WindowsPrincipal] `
    [Security.Principal.WindowsIdentity]::GetCurrent()
).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Write-Host 'Нужны права администратора. Запустите PowerShell от имени администратора и повторите:'
    Write-Host "  $($MyInvocation.MyCommand.Path)"
    exit 1
}

Write-Host '1/3 Останавливаю DBeaver...'
Get-Process dbeaver -ErrorAction SilentlyContinue | Stop-Process -Force
Start-Sleep -Seconds 4

Write-Host '2/3 Устанавливаю плагин...'
& (Join-Path $repo 'install.ps1') -DbeaverHome $DbeaverHome -BundlesInfo

Write-Host '3/3 Запускаю DBeaver с -clean...'
Start-Process -FilePath (Join-Path $DbeaverHome 'dbeaver.exe') -ArgumentList '-clean'
Start-Sleep -Seconds 12

$log = Join-Path $env:APPDATA 'DBeaverData\workspace6\.metadata\.log'
if (Test-Path $log) {
    Write-Host ''
    Write-Host 'Записи плагина в логе:'
    Select-String -Path $log -Pattern 'com.dbtools.dbeaver.ai' -Context 0, 1 |
        Select-Object -Last 4 | ForEach-Object { $_.Line; $_.Context.PostContext }
}
Write-Host ''
Write-Host 'Готово. В DBeaver: Window -> Show View -> Other... -> Other -> AI Assistant'

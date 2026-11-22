param(
    [Parameter(Mandatory = $true)]
    [string]$Feed,
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [switch]$Portable,
    [switch]$Force,
    [switch]$SkipRunningCheck
)

# Обновление плагина из папки обновлений (сетевой диск / облако, синхронизируемое локально).
# Проверяет latest.json, сверяет SHA-256 и устанавливает новую версию.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent

$manifestPath = if (Test-Path (Join-Path $Feed 'latest.json')) {
    Join-Path $Feed 'latest.json'
} elseif ($Feed -like '*.json') {
    $Feed
} else {
    throw "Не найден latest.json в $Feed"
}

$manifest = Get-Content $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
$remoteVersion = $manifest.version
$jarName = $manifest.jar
$expectedHash = $manifest.sha256

$target = if ($Portable) { Join-Path $env:LOCALAPPDATA 'DBeaverCE' } else { $DbeaverHome }
$pluginsDir = Join-Path $target 'plugins'
if (-not (Test-Path $pluginsDir)) { throw "DBeaver не найден: $target" }

$installed = Get-ChildItem $pluginsDir -Filter 'com.dbtools.dbeaver.ai_*.jar' |
    Select-Object -First 1
$installedVersion = if ($installed) {
    [regex]::Match($installed.Name, 'com\.dbtools\.dbeaver\.ai_([0-9\.]+)\.jar').Groups[1].Value
} else { '0.0.0' }

Write-Host "Установлено: $installedVersion"
Write-Host "В источнике: $remoteVersion"

function Compare-Version($a, $b) {
    $pa = $a.Split('.'); $pb = $b.Split('.')
    for ($i = 0; $i -lt [Math]::Max($pa.Count, $pb.Count); $i++) {
        $x = if ($i -lt $pa.Count) { [int]$pa[$i] } else { 0 }
        $y = if ($i -lt $pb.Count) { [int]$pb[$i] } else { 0 }
        if ($x -ne $y) { return $x - $y }
    }
    return 0
}

if (-not $Force -and (Compare-Version $remoteVersion $installedVersion) -le 0) {
    Write-Host 'Обновление не требуется.'
    exit 0
}

$sourceJar = if ($manifest.path) {
    Join-Path $Feed $manifest.path
} else {
    Join-Path (Join-Path $Feed $remoteVersion) $jarName
}
if (-not (Test-Path $sourceJar)) { throw "Нет файла сборки: $sourceJar" }

$actualHash = (Get-FileHash $sourceJar -Algorithm SHA256).Hash
if ($actualHash -ne $expectedHash) {
    throw "Контрольная сумма не совпала: ожидалось $expectedHash, получено $actualHash"
}
Write-Host "SHA-256 совпал: $actualHash"

$tempJar = Join-Path $env:TEMP $jarName
Copy-Item $sourceJar $tempJar -Force

if (-not $SkipRunningCheck) {
    Get-Process dbeaver -ErrorAction SilentlyContinue | ForEach-Object {
        Write-Host "Останавливаю DBeaver (PID $($_.Id))..."
        try { Stop-Process -Id $_.Id -Force -ErrorAction Stop }
        catch { Write-Host "  не удалось остановить: $($_.Exception.Message)" }
    }
    Start-Sleep -Seconds 3
    if (Get-Process dbeaver -ErrorAction SilentlyContinue) {
        throw 'DBeaver всё ещё запущен (возможно, от имени администратора). Закройте его и повторите.'
    }
}

$installArgs = @{
    DbeaverHome = $target
    JarPath     = $tempJar
    BundlesInfo = $true
}
if ($Portable) { $installArgs['Portable'] = $true }
& (Join-Path $root 'install.ps1') @installArgs

Remove-Item $tempJar -Force -ErrorAction SilentlyContinue

Write-Host ''
Write-Host "ОБНОВЛЕНО до $remoteVersion."
Write-Host 'Запустите DBeaver с -clean:'
Write-Host "  & '$target\dbeaver.exe' -clean"

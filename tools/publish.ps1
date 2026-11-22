param(
    [Parameter(Mandatory = $true)]
    [string]$Feed,
    [string]$Version = '1.2.0',
    [string]$Notes = ''
)

# Публикует сборку в папку обновлений (сетевой диск, Яндекс.Диск/OneDrive, любая шара).
# Структура:
#   <Feed>\latest.json                       — манифест для плагина и update.ps1
#   <Feed>\<version>\com.dbtools.dbeaver.ai_<version>.jar
#   <Feed>\<version>\com.dbtools.dbeaver.ai_<version>.jar.sha256
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent

& (Join-Path $root 'build.ps1') -Version $Version
& (Join-Path $root 'run-tests.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Тесты не прошли — публикация запрещена' }
& (Join-Path $root 'tools\check-bundle.ps1')
if ($LASTEXITCODE -ne 0) { throw 'Резолв OSGi не прошёл — публикация запрещена' }

$jarName = "com.dbtools.dbeaver.ai_$Version.jar"
$jar = Join-Path $root "dist\$jarName"
$hash = (Get-FileHash $jar -Algorithm SHA256).Hash

$targetDir = Join-Path $Feed $Version
New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
Copy-Item $jar (Join-Path $targetDir $jarName) -Force
"$hash  $jarName" | Set-Content (Join-Path $targetDir "$jarName.sha256") -Encoding ascii

$notesEscaped = $Notes.Replace('\', '\\').Replace('"', '\"')
$manifest = @"
{
  "version": "$Version",
  "jar": "$jarName",
  "path": "$Version/$jarName",
  "sha256": "$hash",
  "published": "$(Get-Date -Format 'yyyy-MM-ddTHH:mm:ssK')",
  "notes": "$notesEscaped"
}
"@
# без BOM: JSON с BOM не разбирается парсером плагина
[System.IO.File]::WriteAllText((Join-Path $Feed 'latest.json'), $manifest,
    (New-Object System.Text.UTF8Encoding($false)))

Write-Host ''
Write-Host "PUBLISHED: $(Join-Path $Feed 'latest.json')"
Write-Host "JAR:       $(Join-Path $targetDir $jarName)"
Write-Host "SHA-256:   $hash"
Write-Host ''
Write-Host 'Разработчикам: обновиться можно командой'
Write-Host "  .\tools\update.ps1 -Feed `"$Feed`""

param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '1.2.0',
    [string]$JarPath = '',
    [switch]$Portable,
    [switch]$BundlesInfo,
    [switch]$Lazy
)

# Определяет механизм установки:
#  - если p2-reconciler.dropins стартует (started=true) -> достаточно dropins;
#  - иначе (типично для DBeaver 25.x, установленного .exe) -> plugins/ + bundles.info.
$ErrorActionPreference = 'Stop'
if ($JarPath -ne '') {
    $jar = $JarPath
    $Version = [regex]::Match((Split-Path $jar -Leaf),
        'com\.dbtools\.dbeaver\.ai_([0-9\.]+)\.jar').Groups[1].Value
    if (-not $Version) { throw "Не удалось определить версию из имени файла: $jar" }
} else {
    $jar = Join-Path $PSScriptRoot "dist\com.dbtools.dbeaver.ai_$Version.jar"
}
if (-not (Test-Path $jar)) { throw "Сначала .\build.ps1 — нет файла $jar" }

if ($Portable) {
    $target = Join-Path $env:LOCALAPPDATA 'DBeaverCE'
    if (-not (Test-Path (Join-Path $target 'dbeaver.exe'))) {
        throw "Распакуйте ZIP-дистрибутив DBeaver в $target и повторите"
    }
} else {
    $target = $DbeaverHome
}

$infoFile = Join-Path $target 'configuration\org.eclipse.equinox.simpleconfigurator\bundles.info'
$reconcilerActive = $false
if (Test-Path $infoFile) {
    $reconciler = (Get-Content $infoFile) |
        Where-Object { $_ -like 'org.eclipse.equinox.p2.reconciler.dropins,*' } |
        Select-Object -First 1
    if ($reconciler -and $reconciler.TrimEnd().EndsWith('true')) {
        $reconcilerActive = $true
    }
}

if ($reconcilerActive -and -not $BundlesInfo) {
    $dropins = Join-Path $target 'dropins'
    New-Item -ItemType Directory -Force -Path $dropins | Out-Null
    Copy-Item $jar $dropins -Force
    Write-Host "INSTALLED (dropins): $dropins"
} else {
    if (-not (Test-Path $infoFile)) {
        throw "Не найден bundles.info: $infoFile"
    }
    $backup = "$infoFile.bak"
    if (-not (Test-Path $backup)) {
        Copy-Item $infoFile $backup -Force
        Write-Host "BACKUP: $backup"
    }

    Copy-Item $jar (Join-Path $target 'plugins') -Force

    # убираем предыдущие версии плагина, чтобы не грузились две сразу
    Get-ChildItem (Join-Path $target 'plugins') -Filter 'com.dbtools.dbeaver.ai_*.jar' |
        Where-Object { $_.Name -ne (Split-Path $jar -Leaf) } |
        ForEach-Object {
            try {
                Remove-Item -LiteralPath $_.FullName -Force -ErrorAction Stop
                Write-Host "удалена старая версия: $($_.Name)"
            } catch {
                Write-Host "не удалось удалить старую версию $($_.Name): $($_.Exception.Message)"
            }
        }

    # started=true -> бандл стартует при запуске и пишет в .log состояние политики.
    # -Lazy -> started=false (как у большинства UI-бандлов DBeaver).
    $started = if ($Lazy) { 'false' } else { 'true' }
    $line = "com.dbtools.dbeaver.ai,$Version,plugins/com.dbtools.dbeaver.ai_$Version.jar,4,$started"

    $lines = [System.IO.File]::ReadAllLines($infoFile)
    $kept = @($lines | Where-Object { $_ -notmatch '^com\.dbtools\.dbeaver\.ai,' })
    $updated = @($kept) + @($line)
    [System.IO.File]::WriteAllLines($infoFile, $updated,
        (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "bundles.info: $line"

    # остаток от предыдущей установки через dropins
    $staleDropins = Join-Path $target "dropins\com.dbtools.dbeaver.ai_$Version.jar"
    if (Test-Path $staleDropins) {
        Remove-Item -LiteralPath $staleDropins -Force
        Write-Host "удалён дубликат из dropins"
    }
    Write-Host "INSTALLED (plugins + bundles.info): $target"
    Write-Host 'Первый запуск после установки: dbeaver.exe -clean'
}

Write-Host 'Перезапустите DBeaver: Window -> Show View -> Other... -> Other -> AI Assistant'


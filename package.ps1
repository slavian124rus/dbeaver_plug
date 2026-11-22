param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '1.2.0'
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot

& (Join-Path $root 'build.ps1') -DbeaverHome $DbeaverHome -Version $Version
& (Join-Path $root 'run-tests.ps1') -DbeaverHome $DbeaverHome
if ($LASTEXITCODE -ne 0) { throw 'Тесты не прошли — релиз запрещён' }

$jar = Join-Path $root "dist\com.dbtools.dbeaver.ai_$Version.jar"
$hash = (Get-FileHash $jar -Algorithm SHA256).Hash
"$hash  $(Split-Path $jar -Leaf)" | Set-Content "$jar.sha256" -Encoding ascii

$sbom = Join-Path $root 'dist\SBOM.txt'
@(
    "Компонент: com.dbtools.dbeaver.ai $Version",
    "Тип: OSGi-бандл для DBeaver CE 25.0.4",
    "Сторонние библиотеки: ОТСУТСТВУЮТ (проверяется: jar tf)",
    "Зависимости предоставляет хост:",
    "  org.jkiss.dbeaver.model, org.jkiss.dbeaver.model.sql, org.jkiss.dbeaver.ui,",
    "  org.jkiss.dbeaver.ui.editors.sql, org.eclipse.core.runtime, org.eclipse.core.expressions,",
    "  org.eclipse.jface, org.eclipse.jface.text, org.eclipse.swt, org.eclipse.ui,",
    "  org.eclipse.ui.editors, org.eclipse.ui.workbench",
    "Сеть: только ai.endpoint из политики, редиректы запрещены",
    "Выполнение SQL: отсутствует",
    "Телеметрия: отсутствует",
    "SHA-256: $hash"
) | Set-Content $sbom -Encoding utf8

$stage = Join-Path $root 'dist\package'
Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Copy-Item $jar, "$jar.sha256", $sbom -Destination $stage
Copy-Item (Join-Path $root 'config\ai-policy.sample.properties') $stage
Copy-Item (Join-Path $root 'INSTALL.md') $stage
Compress-Archive -Path (Join-Path $stage '*') `
    -DestinationPath (Join-Path $root "dist\dbeaver-ai-$Version.zip") -Force

Write-Host "PACKAGE OK: dist\dbeaver-ai-$Version.zip"
Write-Host "SHA-256: $hash"

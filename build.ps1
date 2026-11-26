param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '2.1.0'
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$bundleId = 'com.dbtools.dbeaver.ai'

$plugins = Join-Path $DbeaverHome 'plugins'
if (-not (Test-Path $plugins)) { throw "DBeaver не найден: $plugins" }

$out = Join-Path $root 'build'
$classes = Join-Path $out 'classes'
$dist = Join-Path $root 'dist'
if (Test-Path -LiteralPath $classes) {
    $resolvedClasses = (Resolve-Path -LiteralPath $classes).ProviderPath
    if ($resolvedClasses -ne [IO.Path]::GetFullPath($classes)) {
        throw "Неожиданный путь сборки: $resolvedClasses"
    }
    Remove-Item -LiteralPath $resolvedClasses -Recurse -Force
}
New-Item -ItemType Directory -Force -Path $classes, $dist | Out-Null

$sources = Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
if (-not $sources) { throw 'Нет исходников в src\main\java' }

# classpath собирается из всех бандлов DBeaver, но передаётся через @argfile:
# в командную строку Windows он не влезает (30k+ символов).
# В argfile javac трактует '\' как escape, поэтому пути пишем с прямыми слэшами.
$cp = ((Get-ChildItem $plugins -Filter *.jar | ForEach-Object { $_.FullName }) -join ';')
$cp = $cp.Replace('\', '/')

$argsFile = Join-Path $out 'javac.args'
$argLines = @('-cp', ('"' + $cp + '"')) +
    ($sources | ForEach-Object { $_.Replace('\', '/') })
[System.IO.File]::WriteAllLines($argsFile, $argLines,
    (New-Object System.Text.UTF8Encoding($false)))

# -path исключён: Class-Path в манифестах чужих бандлов даёт безобидный warning.
$ErrorActionPreference = 'Continue'
& javac --release 17 -encoding UTF-8 -Xlint:all,-serial,-path -d $classes "@$argsFile" 2>&1 |
    ForEach-Object { Write-Host $_ }
$javacExit = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($javacExit -ne 0) { throw "javac failed: $javacExit" }

Copy-Item (Join-Path $root 'src\main\resources\*') $classes -Recurse -Force

# манифест выносим наружу, чтобы jar не добавил его вторым экземпляром
$manifest = Join-Path $classes 'META-INF\MANIFEST.MF'
$manifestOut = Join-Path $out 'MANIFEST.MF'
Copy-Item $manifest $manifestOut -Force
Remove-Item $manifest -Force

$jarPath = Join-Path $dist "$($bundleId)_$Version.jar"
& jar --create --file $jarPath --manifest $manifestOut -C $classes .
if ($LASTEXITCODE -ne 0) { throw "jar failed: $LASTEXITCODE" }

$count = (& jar tf $jarPath | Measure-Object).Count
Write-Host "BUILD OK: $jarPath ($count entries)"


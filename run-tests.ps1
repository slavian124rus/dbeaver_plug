param([string]$DbeaverHome = 'C:\Program Files\DBeaver')

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$plugins = Join-Path $DbeaverHome 'plugins'

$mainClasses = Join-Path $root 'build\classes'
if (-not (Test-Path $mainClasses)) { throw 'Сначала .\build.ps1' }

$testClasses = Join-Path $root 'build\test-classes'
Remove-Item $testClasses -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $testClasses | Out-Null

$sources = Get-ChildItem (Join-Path $root 'src\test\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
if (-not $sources) { throw 'Нет исходников в src\test\java' }

# classpath через @argfile с прямыми слэшами: '\' в argfile — escape-символ.
$cp = (@($mainClasses) + @(Get-ChildItem $plugins -Filter *.jar |
    ForEach-Object { $_.FullName })) -join ';'
$cp = $cp.Replace('\', '/')

$argsFile = Join-Path $root 'build\test-javac.args'
$argLines = @('-cp', ('"' + $cp + '"')) +
    ($sources | ForEach-Object { $_.Replace('\', '/') })
[System.IO.File]::WriteAllLines($argsFile, $argLines,
    (New-Object System.Text.UTF8Encoding($false)))

$ErrorActionPreference = 'Continue'
& javac --release 17 -encoding UTF-8 -nowarn -d $testClasses "@$argsFile" 2>&1 |
    ForEach-Object { Write-Host $_ }
$javacExit = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($javacExit -ne 0) { throw "javac (test) failed: $javacExit" }

$runCp = @($testClasses, $mainClasses, (Join-Path $plugins '*')) -join ';'
$ErrorActionPreference = 'Continue'
& java '-Dfile.encoding=UTF-8' -cp $runCp com.dbtools.dbeaver.ai.TestRunner
$testExit = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
exit $testExit


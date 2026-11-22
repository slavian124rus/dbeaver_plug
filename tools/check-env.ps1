param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$RequiredDbeaver = '25.0.4'
)

$ErrorActionPreference = 'Stop'
$script:ok = $true

function Check($name, $actual, $expected) {
    if ("$actual" -like "*$expected*") { Write-Host "OK   $name = $actual" }
    else { Write-Host "FAIL $name = $actual (ожидалось: $expected)"; $script:ok = $false }
}

$javac = Get-Command javac -ErrorAction SilentlyContinue
Check 'javac' ($(if ($javac) { (& javac -version 2>&1) -join ' ' } else { 'NOT FOUND' })) '21'
Check 'dbeaver.ini' (Test-Path (Join-Path $DbeaverHome 'dbeaver.ini')) 'True'

$coreJar = Get-ChildItem (Join-Path $DbeaverHome 'plugins') -Filter 'org.jkiss.dbeaver.core_*.jar' |
    Select-Object -First 1
Check 'dbeaver.core' ($(if ($coreJar) { $coreJar.Name } else { 'MISSING' })) $RequiredDbeaver

$reconciler = Get-ChildItem (Join-Path $DbeaverHome 'plugins') -Filter '*reconciler.dropins*' |
    Select-Object -First 1
Check 'dropins-reconciler' ($(if ($reconciler) { 'present' } else { 'MISSING' })) 'present'

if (-not $script:ok) { exit 1 }
Write-Host 'ENV OK'

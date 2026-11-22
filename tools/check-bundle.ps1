param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Manifest = 'src\main\resources\META-INF\MANIFEST.MF'
)

# Проверяет, что каждый org.* импорт покрыт объявленным Require-Bundle.
# Ловит ошибки, которые не видны при компиляции «плоским» classpath, но валят OSGi-резолв.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$plugins = Join-Path $DbeaverHome 'plugins'
$manifestPath = Join-Path $root $Manifest

Add-Type -AssemblyName System.IO.Compression.FileSystem

$exports = @{}
foreach ($f in Get-ChildItem $plugins -Filter *.jar) {
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($f.FullName)
        $entry = $zip.GetEntry('META-INF/MANIFEST.MF')
        if ($entry) {
            $reader = New-Object System.IO.StreamReader($entry.Open())
            $text = $reader.ReadToEnd()
            $reader.Close()
            $text = $text -replace "`r`n ", ''
            $symbolic = [regex]::Match($text,
                '(?m)^Bundle-SymbolicName:\s*([^;\r\n]+)').Groups[1].Value.Trim()
            $exportMatch = [regex]::Match($text, '(?m)^Export-Package:(.*)$')
            if ($symbolic -and $exportMatch.Success) {
                foreach ($part in ($exportMatch.Groups[1].Value -split ',')) {
                    $pkg = ($part -split ';')[0].Trim()
                    if ($pkg) {
                        if (-not $exports.ContainsKey($pkg)) { $exports[$pkg] = @() }
                        if ($exports[$pkg] -notcontains $symbolic) {
                            $exports[$pkg] += $symbolic
                        }
                    }
                }
            }
        }
        $zip.Dispose()
    } catch {
        # повреждённый/нечитаемый jar пропускаем
    }
}

$manifestText = [System.IO.File]::ReadAllText($manifestPath) -replace "`r`n ", ''
$declared = @()
$requireMatch = [regex]::Match($manifestText, '(?m)^Require-Bundle:(.*)$')
if ($requireMatch.Success) {
    foreach ($item in ($requireMatch.Groups[1].Value -split ',')) {
        $name = ($item -split ';')[0].Trim()
        if ($name) { $declared += $name }
    }
}
Write-Host "Require-Bundle: $($declared.Count) -> $($declared -join ', ')"

$missingBundle = @()
foreach ($b in $declared) {
    if (-not (Test-Path (Join-Path $plugins "$b`_*.jar"))) {
        $missingBundle += $b
    }
}
if ($missingBundle.Count -gt 0) {
    Write-Host "FAIL нет в установке DBeaver: $($missingBundle -join ', ')"
    exit 1
}

$imports = Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java |
    Select-String -Pattern '^import\s+(org\.[\w\.]+);' |
    ForEach-Object { $_.Matches[0].Groups[1].Value } | Sort-Object -Unique

$gaps = 0
foreach ($imp in $imports) {
    $pkg = ($imp -split '\.' | Select-Object -SkipLast 1) -join '.'
    $providers = @()
    if ($exports.ContainsKey($imp)) { $providers = $exports[$imp] }
    elseif ($exports.ContainsKey($pkg)) { $providers = $exports[$pkg] }

    $covered = $false
    foreach ($p in $providers) {
        # системный бандл (org.eclipse.osgi) доступен всегда
        if ($declared -contains $p -or $p -eq 'org.eclipse.osgi') { $covered = $true }
    }
    if (-not $covered) {
        Write-Host "FAIL $imp <- $($providers -join ',')"
        $gaps++
    }
}

Write-Host "imports checked: $($imports.Count), gaps: $gaps"
if ($gaps -gt 0) { exit 1 }
Write-Host 'BUNDLE RESOLUTION OK'

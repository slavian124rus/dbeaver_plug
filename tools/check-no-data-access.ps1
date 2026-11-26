param(
    [string]$SourceDir = 'src\main\java'
)

# Доказательство для ИБ: плагин работает только с текстом кода и метаданными,
# не открывает сессий и не читает строки таблиц.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dir = Join-Path $root $SourceDir

$forbidden = @(
    'openSession\s*\(',
    'createStatement',
    'prepareStatement',
    'createPreparedStatement',
    'executeQuery',
    'executeUpdate',
    'getResultSet',
    'ResultSet',
    'DBCSession',
    'fetchRow',
    'readRow',
    'readData\s*\(',
    'countData\s*\(',
    'DBSDataContainer',
    'DBDDataReceiver',
    'getInputStream'
)

$hits = @()
foreach ($pattern in $forbidden) {
    $matches = Get-ChildItem $dir -Recurse -Filter *.java |
        Select-String -Pattern $pattern
    foreach ($m in $matches) {
        $hits += [pscustomobject]@{
            Pattern = $pattern
            File    = $m.Path.Replace("$root\", '')
            Line    = $m.LineNumber
            Text    = $m.Line.Trim()
        }
    }
}

if ($hits.Count -gt 0) {
    Write-Host 'НАЙДЕН ДОСТУП К ДАННЫМ (это нарушает ограничение):'
    $hits | Format-Table -AutoSize
    exit 1
}

Write-Host "Проверено файлов: $((Get-ChildItem $dir -Recurse -Filter *.java).Count)"
Write-Host 'Запрещённых API доступа к данным не найдено.'
Write-Host 'NO DATA ACCESS OK'

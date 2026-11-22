param([string]$DbeaverHome = 'C:\Program Files\DBeaver')

$ErrorActionPreference = 'Stop'
$plugins = Join-Path $DbeaverHome 'plugins'
$model = (Get-ChildItem $plugins -Filter 'org.jkiss.dbeaver.model_*.jar' |
    Sort-Object Name -Descending | Select-Object -First 1).FullName
$uiSql = (Get-ChildItem $plugins -Filter 'org.jkiss.dbeaver.ui.editors.sql_*.jar' |
    Sort-Object Name -Descending | Select-Object -First 1).FullName

$classes = @(
    'org.jkiss.dbeaver.runtime.DBWorkbench',
    'org.jkiss.dbeaver.model.app.DBPPlatform',
    'org.jkiss.dbeaver.model.DBPContextProvider',
    'org.jkiss.dbeaver.model.exec.DBCExecutionContext',
    'org.jkiss.dbeaver.model.DBPDataSourceContainer',
    'org.jkiss.dbeaver.model.secret.DBSSecretController'
)

$outFile = Join-Path $PSScriptRoot '..\plans\api-snapshot.txt'
& javap -cp $model -public @classes 2>&1 | Set-Content -Path $outFile -Encoding utf8
& javap -cp "$uiSql;$model" -public org.jkiss.dbeaver.ui.editors.sql.SQLEditorBase 2>&1 |
    Add-Content -Path $outFile -Encoding utf8

Write-Host "SNAPSHOT: $outFile"

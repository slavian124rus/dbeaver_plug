# План реализации: AI-ассистент для DBeaver (OpenAI-совместимая LLM)

> Методология: `superpowers:writing-plans` — задачи размером «один шаг», точные пути файлов,
> полный код, точные команды и ожидаемый вывод, коммит после каждой задачи.
> Скилл `superpowers` в текущей среде не установлен (доступен только `pinokio`), поэтому
> формат воспроизведён вручную.

**Дата:** 2026-11-22
**Цель:** OSGi-бандл для DBeaver CE 25.0.4, который берёт SQL и схему из активного
подключения и отправляет их в корпоративную LLM через OpenAI-совместимый `/v1/chat/completions`,
не имея ни одной сторонней зависимости и ни одного секрета в клиенте.

**Архитектура (одна строка):** `SQLEditorBase.getExecutionContext()` → `DBCExecutionContext`
→ `DBPDataSourceContainer` → `SchemaContextBuilder` → `SqlRedactor` → `ContextPreview`
→ `AiClient` (`java.net.http`) → `MiniJson` → UI-вкладка; политика endpoint'а — из
админского файла, лог — в append-only файл, SQL не выполняется никогда.

**Стек:** Java 17 (`--release 17`), SWT/JFace, Equinox OSGi, `java.net.http.HttpClient`,
собственный `MiniJson`. Сборка: `javac` + `jar` (PowerShell-скрипты). Тесты: собственный
`TestRunner` на `main()` + `com.sun.net.httpserver.HttpServer` для offline-проверки HTTP.
## Отклонения, выявленные при реализации (2026-11-22)

Код в плане проверялся компиляцией, но реальная сборка вскрыла шесть проблем.
Ниже — что именно и как исправлено. **Источник истины — файлы в репозитории**;
листинги в задачах оставлены как исходный замысел.

| # | Проблема | Проявление | Исправление в репозитории |
|---|---|---|---|
| R1 | `.ps1` в UTF-8 без BOM | PowerShell 5.1 читает как ANSI, кириллица ломает парсинг: `At build.ps1:24 char:36` | все `.ps1` сохранены в UTF-8 **с BOM** |
| R2 | `Set-Content -Encoding utf8` для списка исходников | BOM попадает в argfile → `error: Invalid filename: ?Z:\...` | `[System.IO.File]::WriteAllLines(..., UTF8Encoding($false))` |
| R3 | classpath из ~150 jar одной строкой | 30 281 символ > лимит командной строки Windows → обрезка, `bad path element` | classpath и список файлов идут через `@argfile`; **в argfile `\` — escape-символ**, поэтому пути конвертируются в прямые слэши |
| R4 | `$ErrorActionPreference='Stop'` + stderr javac | безобидный `warning: [path] bad path element` убивал скрипт | вокруг `javac`/`java` ставится `Continue`, решение по `$LASTEXITCODE`; линт `-Xlint:all,-serial,-path` |
| R5 | `TestRunner.run(String, Runnable)` | `client.complete()` и `Files.*` бросают checked-исключения → `unreported exception` | введён `ThrowingRunnable { void run() throws Throwable; }` |
| R6 | runtime-classpath тестов включал все бандлы DBeaver | лишние 30k символов, риск лимита cmd | тесты не трогают UI: `java -cp "test-classes;classes"` |
| R7 | `dropins` в DBeaver 25.0.4 **не работает** | jar скопирован, но бандл не появился ни в `bundles.info`, ни в логе | `p2.reconciler.dropins` в профиле имеет `started=false`; установка переведена на `plugins/` + строка в `bundles.info` (с бэкапом), первый запуск с `-clean` |
| R8 | бандл без активатора нечем проверить | нельзя доказать, что плагин реально загрузился | добавлен `AiActivator`: пишет в `.log` одну строку о состоянии политики |
| R9 | `$bundlesInfo` и `[switch]$BundlesInfo` — одна переменная (PowerShell регистронезависим) | `Cannot convert value ... to type SwitchParameter` | локальная переменная переименована в `$infoFile` |
| R10 | не хватало двух бандлов в `Require-Bundle` | компиляция проходила, OSGi-резолв упал бы | добавлены `org.eclipse.core.commands`, `org.eclipse.core.jobs`; добавлен `tools/check-bundle.ps1`, который сверяет все импорты с `Require-Bundle` |
| R11 | `ApiKeyDialog.getValue()` читал `Text` после `dialog.open()` | «Не удалось сохранить ключ: Widget is disposed» — ключ не сохранялся | значение фиксируется в `okPressed()`; поле ключа перенесено прямо в Preferences, диалог удалён |
| R12 | ручная правка `settings.properties` с одиночными `\` | `Properties.load()` съедает `\`, путь вида `C:\Users\...` превращался в `C:Users...` | в Preferences кнопка «Выбрать папку...»; в документации требование `/` или `\\`; тест `settings/windows-path-roundtrip` |
| R13 | пользователь вводит base_url (`https://plusvibeapi.com/v1`), а плагину нужен полный путь | запрос уходил бы на `/v1` и падал | `policy/Endpoints.normalize` дописывает `/chat/completions`; тесты `endpoints/*` |

Результат на момент реализации: `BUILD OK (47 entries)`, `Tests: 78, failed: 0`,
`BUNDLE RESOLUTION OK (47 imports, 0 gaps)`.

Доказательство реальной загрузки в DBeaver (`.metadata/.log`):

```
!ENTRY com.dbtools.dbeaver.ai 1 0 2026-11-22 19:48:03.760
!MESSAGE AI Assistant в режиме fail-closed: Файл политики не найден. Ожидаемые расположения: ...

!ENTRY com.dbtools.dbeaver.ai 1 0 2026-11-22 19:49:52.784
!MESSAGE AI Assistant запущен: модель gpt-oss-120b, endpoint https://ai.corp.local/v1/chat/completions
```

## Неймспейс

Пакет — `com.dbtools.dbeaver.ai`, бандл — `com.dbtools.dbeaver.ai`, артефакт —
`dist/com.dbtools.dbeaver.ai_1.0.0.jar`. Название организации в коде, идентификаторах,
путях и артефактах не используется.



## Жёсткие ограничения (нарушение = отказ ИБ)

1. Нет ни одной сторонней библиотеки. `jar tf` показывает только `ru/dbtools/...` и `META-INF`.
2. Нет выполнения SQL из плагина. Вообще. Ни одного `Statement.execute*`.
3. Нет телеметрии, автообновлений, обращений к маркетплейсам, открытых портов.
4. Нет секретов в файлах настроек. Ключ — только в OS keyring через `DBSSecretController`.
5. Нет сетевых запросов без валидной политики (`fail-closed`).
6. Endpoint не редактируется из UI.

## Проверенный API-справочник

Снято `javap` с `C:\Program Files\DBeaver\plugins\*.jar` (DBeaver 25.0.4, 2026-11-22).
Это единственный источник истины для плана; при сомнении — перепроверить задачей 0.3.

| Класс / метод | Бандл | Что даёт |
|---|---|---|
| `DBWorkbench.getPlatform()` / `getPlatformUI()` | `org.jkiss.dbeaver.model` | корень платформы; `showError`, `showNotification`, `copyTextToClipboard(String,boolean)`, `runWithMonitor(DBRRunnableWithReturn<T>)` |
| `DBPPlatform.getWorkspace()` | `org.jkiss.dbeaver.model` | доступ к проектам |
| `DBPWorkspace.getActiveProject()` | там же | активный проект |
| `DBPDataSourceRegistry.getDataSources()` / `getDataSource(String)` | там же | список/поиск подключений |
| `DBPDataSourceContainer.isConnected()` / `getDataSource()` / `getDriver()` / `getConnectionConfiguration()` | там же | состояние и метаданные подключения |
| `DBPDataSource.getContainer()` / `getSQLDialect()` | там же | обратная ссылка + диалект |
| `DBSObjectContainer.getChildren(DBRProgressMonitor)` | там же | обход схем/таблиц/колонок |
| `DBPContextProvider.getExecutionContext()` | там же | контекст выполнения |
| `DBCExecutionContext.getDataSource()` / `getContextName()` / `isConnected()` / `getContextDefaults()` | там же | соединение + текущая схема/каталог |
| `SQLEditorBase implements DBPContextProvider` | `org.jkiss.dbeaver.ui.editors.sql` | **точка входа из редактора** |
| `SQLScriptParser.extractActiveQuery(SQLParserContext,int,int)` | `org.jkiss.dbeaver.model.sql` | запрос под курсором |
| `DBSSecretController.getGlobalSecretController()` → `getPrivateSecretValue` / `setPrivateSecretValue` / `flushChanges` | `org.jkiss.dbeaver.model` | OS keyring |
| `VoidProgressMonitor` | `org.jkiss.dbeaver.model` | монитор-заглушка |

Symbolic names для `Require-Bundle` (подтверждены из `META-INF/MANIFEST.MF` установленных jar):
`org.jkiss.dbeaver.model`, `org.jkiss.dbeaver.model.sql`, `org.jkiss.dbeaver.ui`,
`org.jkiss.dbeaver.ui.editors.sql`, `org.jkiss.dbeaver.core`, `org.jkiss.dbeaver.model.rcp`,
`org.jkiss.dbeaver.ui.editors.base`.

Идентификатор нашего бандла для поиска в `.log`: `com.dbtools.dbeaver.ai`.

---

# Фаза 0 — ратификация решений (0,5 дня)

## Задача 0.1: базовые линии проекта

**Файлы:** создать `.gitignore`

**Шаг 1:** `.gitignore`

```gitignore
build/
dist/
*.jar
!lib/*.jar
.idea/
.vscode/
*.log
```

**Шаг 2:** инициализация репозитория

```powershell
git init
git add .
git commit -m "docs: план и ADR по плагину AI-ассистента для DBeaver"
```

Ожидаемо: `create mode 100644 plans/README.md` и т.п., ошибок нет.

## Задача 0.2: проверка окружения

**Файлы:** создать `tools\check-env.ps1`

**Шаг 1:** скрипт

```powershell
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
```

**Шаг 2:** запуск

```powershell
.\tools\check-env.ps1
```

Ожидаемо:
```
OK   javac = javac 21.0.7
OK   dbeaver.ini = True
OK   dbeaver.core = org.jkiss.dbeaver.core_25.0.4.202505041731.jar
OK   dropins-reconciler = present
ENV OK
```

**Шаг 3:** коммит

```powershell
git add tools/check-env.ps1; git commit -m "chore: проверка окружения (JDK 21, DBeaver 25.0.4, dropins)"
```

## Задача 0.3: снимок API (защита от апгрейда DBeaver)

**Файлы:** создать `tools\snapshot-api.ps1`

**Шаг 1:** скрипт

```powershell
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
```

**Шаг 2:** запуск и проверка ключевых строк

```powershell
.\tools\snapshot-api.ps1
Select-String -Path .\plans\api-snapshot.txt -Pattern 'getPlatform\(\)|getExecutionContext\(\)|getActiveProject\(\)'
```

Ожидаемо: три совпадения — `public static ... DBPPlatform getPlatform();`,
`public abstract ... DBCExecutionContext getExecutionContext();`, `getActiveProject()`.
Если чего-то нет — **остановиться**, API изменился, обновить план.

**Шаг 3:** коммит

```powershell
git add tools/snapshot-api.ps1 plans/api-snapshot.txt
git commit -m "docs: снимок API DBeaver 25.0.4 для сверки после апгрейдов"
```

---

# Фаза 1 — скелет, который видно в DBeaver (1 день)

## Задача 1.1: структура проекта и манифест

**Файлы:**
- Создать: `src\main\resources\META-INF\MANIFEST.MF`
- Создать: `src\main\resources\plugin.xml`

**Шаг 1:** создать каталоги

```powershell
$b = 'ru\dbtools\dbeaver\ai'
New-Item -ItemType Directory -Force -Path `
  "src\main\java\$b\ui", "src\main\java\$b\net", "src\main\java\$b\json", `
  "src\main\java\$b\policy", "src\main\java\$b\sql", "src\main\java\$b\ctx", `
  "src\main\java\$b\audit", "src\main\java\$b\handlers", `
  "src\main\resources\META-INF", "src\test\java\$b", "tools" | Out-Null
```

**Шаг 2:** создать `src\main\resources\META-INF\MANIFEST.MF`

> Критично: строки-продолжения начинаются ровно с **одного пробела**, длина строки ≤ 72 байт,
> файл заканчивается переводом строки. Иначе `jar` молча испортит манифест и бандл не разрешится.

```
Manifest-Version: 1.0
Bundle-ManifestVersion: 2
Bundle-Name: DBTools AI Assistant for DBeaver
Bundle-SymbolicName: com.dbtools.dbeaver.ai;singleton:=true
Bundle-Version: 1.0.0
Bundle-Vendor: DBTools
Bundle-RequiredExecutionEnvironment: JavaSE-17
Require-Capability: osgi.ee;filter:="(&(osgi.ee=JavaSE)(version=17))"
Require-Bundle: org.jkiss.dbeaver.model,
 org.jkiss.dbeaver.model.sql,
 org.jkiss.dbeaver.ui,
 org.jkiss.dbeaver.ui.editors.sql,
 org.eclipse.core.runtime,
 org.eclipse.core.expressions,
 org.eclipse.jface,
 org.eclipse.jface.text,
 org.eclipse.swt,
 org.eclipse.ui,
 org.eclipse.ui.editors,
 org.eclipse.ui.workbench
Bundle-ClassPath: .
```

> Почему `org.eclipse.swt` и `org.eclipse.jface` перечислены отдельно, хотя `org.eclipse.ui`
> их реэкспортирует (`visibility:=reexport` в манифесте `org.eclipse.ui_3.207.100`):
> явное объявление не зависит от того, сохранит ли Eclipse реэкспорт в следующей версии.
> Проверенные symbolic names в этой установке: `org.eclipse.swt` (3.129.0),
> `org.eclipse.jface` (3.36.0), `org.eclipse.jface.text` (3.27.0), `org.eclipse.ui` (3.207.100).

**Шаг 3:** создать `src\main\resources\plugin.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<?eclipse version="3.4"?>
<plugin>

   <extension point="org.eclipse.ui.views">
      <view id="com.dbtools.dbeaver.ai.view.chat"
            name="AI Assistant"
            class="com.dbtools.dbeaver.ai.ui.AiChatView"
            restorable="true"/>
   </extension>

   <extension point="org.eclipse.ui.commands">
      <command id="com.dbtools.dbeaver.ai.cmd.explain"
               name="AI: объяснить запрос"/>
   </extension>

   <extension point="org.eclipse.ui.handlers">
      <handler commandId="com.dbtools.dbeaver.ai.cmd.explain"
               class="com.dbtools.dbeaver.ai.handlers.ExplainQueryHandler"/>
   </extension>

   <extension point="org.eclipse.ui.menus">
      <menuContribution locationURI="popup:org.eclipse.ui.popup.any?after=additions">
         <command commandId="com.dbtools.dbeaver.ai.cmd.explain"
                  label="AI: объяснить запрос"
                  style="push">
            <visibleWhen checkEnabled="false">
               <with variable="activeEditor">
                  <instanceof value="org.jkiss.dbeaver.ui.editors.sql.SQLEditor"/>
               </with>
            </visibleWhen>
         </command>
      </menuContribution>
   </extension>

</plugin>
```

**Шаг 4:** коммит

```powershell
git add src; git commit -m "feat: манифест бандла и plugin.xml (вкладка + команда)"
```

## Задача 1.2: классы-заглушки

**Файлы:**
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\ui\AiChatView.java`
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\handlers\ExplainQueryHandler.java`

**Шаг 1:** `AiChatView.java`

```java
package com.dbtools.dbeaver.ai.ui;

import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.part.ViewPart;

public class AiChatView extends ViewPart {

    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";

    @Override
    public void createPartControl(Composite parent) {
        Label label = new Label(parent, SWT.NONE);
        label.setText("AI Assistant 0.1 — не настроен (нет политики)");
    }

    @Override
    public void setFocus() {
        // пока нет полей ввода
    }
}
```

**Шаг 2:** `ExplainQueryHandler.java` (заглушка обязательна: `plugin.xml` ссылается на класс,
и Eclipse пишет ошибку в `.log`, если класса нет)

```java
package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.handlers.HandlerUtil;

public class ExplainQueryHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) {
        IWorkbenchPart part = HandlerUtil.getActivePart(event);
        System.out.println("AI plugin: active part = "
            + (part == null ? "null" : part.getClass().getName()));
        return null;
    }
}
```

**Шаг 3:** коммит

```powershell
git add src; git commit -m "feat: вкладка-заглушка и обработчик команды"
```

## Задача 1.3: скрипт сборки

**Файлы:** создать `build.ps1`

**Шаг 1:** `build.ps1`

```powershell
param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '1.0.0'
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$bundleId = 'com.dbtools.dbeaver.ai'

$plugins = Join-Path $DbeaverHome 'plugins'
if (-not (Test-Path $plugins)) { throw "DBeaver не найден: $plugins" }

# classpath = все бандлы DBeaver. Нужен только для компиляции, в jar не попадает.
$cp = (Get-ChildItem $plugins -Filter *.jar | ForEach-Object { $_.FullName }) -join ';'

$out = Join-Path $root 'build'
$classes = Join-Path $out 'classes'
$dist = Join-Path $root 'dist'
Remove-Item $classes, $dist -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $classes, $dist | Out-Null

$sources = Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
if (-not $sources) { throw 'Нет исходников в src\main\java' }

$srcList = Join-Path $out 'sources.txt'
$sources | Set-Content -Path $srcList -Encoding utf8

& javac --release 17 -encoding UTF-8 -Xlint:all,-serial -d $classes -cp $cp "@$srcList"
if ($LASTEXITCODE -ne 0) { throw "javac failed: $LASTEXITCODE" }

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
```

**Шаг 2:** сборка

```powershell
.\build.ps1
```

Ожидаемо: `BUILD OK: Z:\...\dist\com.dbtools.dbeaver.ai_1.0.0.jar (7 entries)`
Точное число записей не важно; важно отсутствие `javac failed`.

**Шаг 3:** доказательство «ноль зависимостей» (этот вывод пойдёт в пакет для ИБ)

```powershell
jar tf .\dist\com.dbtools.dbeaver.ai_1.0.0.jar
```

Ожидаемо: только `META-INF/MANIFEST.MF`, `plugin.xml`, `ru/dbtools/...`.
Никаких `org/`, `com/`, `kotlin/`, `okhttp3/`, `com/google/gson/`.

**Шаг 4:** коммит

```powershell
git add build.ps1; git commit -m "build: сборка бандла через javac/jar без внешних зависимостей"
```

## Задача 1.4: установка и smoke-тест

**Файлы:** создать `install.ps1`

**Шаг 1:** `install.ps1` — два режима: системный `dropins` и портативная копия без прав админа

```powershell
param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '1.0.0',
    [switch]$Portable
)

$ErrorActionPreference = 'Stop'
$jar = Join-Path $PSScriptRoot "dist\com.dbtools.dbeaver.ai_$Version.jar"
if (-not (Test-Path $jar)) { throw "Сначала .\build.ps1 — нет файла $jar" }

if ($Portable) {
    $target = Join-Path $env:LOCALAPPDATA 'DBeaverCE'
    if (-not (Test-Path (Join-Path $target 'dbeaver.exe'))) {
        throw "Распакуйте ZIP-дистрибутив DBeaver в $target и повторите"
    }
} else {
    $target = $DbeaverHome
}

$dropins = Join-Path $target 'dropins'
New-Item -ItemType Directory -Force -Path $dropins | Out-Null
Copy-Item $jar $dropins -Force

Write-Host "INSTALLED: $dropins"
Write-Host 'Перезапустите DBeaver: Window -> Show View -> Other... -> Other -> AI Assistant'
```

**Шаг 2:** установка (для `C:\Program Files` нужен запуск от администратора)

```powershell
.\install.ps1
```

Ожидаемо: `INSTALLED: C:\Program Files\DBeaver\dropins`

**Шаг 3:** перезапустить DBeaver → `Window → Show View → Other… → Other → AI Assistant`.

Ожидаемо: вкладка с текстом `AI Assistant 0.1 — не настроен (нет политики)`.

**Шаг 4:** если вкладки нет — смотреть лог (первый шаг любой диагностики)

```powershell
Select-String -Path "$env:APPDATA\DBeaverData\workspace6\.metadata\.log" `
  -Pattern 'com.dbtools.dbeaver.ai|Could not resolve module' -Context 0,3
```

Ожидаемо: пусто. Если `Could not resolve module: com.dbtools.dbeaver.ai` — в сообщении
будет указано, какого пакета/бандла не хватает; добавить его в `Require-Bundle`.

**Шаг 5:** коммит

```powershell
git add install.ps1; git commit -m "build: установка бандла в dropins (системно и портативно)"
```

## Задача 1.5: тест-раннер без JUnit

**Файлы:**
- Создать: `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`
- Создать: `run-tests.ps1`

**Шаг 1:** `TestRunner.java`

```java
package com.dbtools.dbeaver.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Минимальный тест-раннер: без JUnit, чтобы в проект не попала ни одна сторонняя библиотека.
 * Новые тесты регистрируются в main().
 */
public final class TestRunner {

    private static int passed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) {
        run("sanity", () -> check("2+2", 4, 2 + 2));

        System.out.println("Tests: " + (passed + failures.size())
            + ", failed: " + failures.size());
        for (String f : failures) {
            System.out.println("  FAIL " + f);
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    public static void run(String name, ThrowingRunnable test) {
        try {
            test.run();
        } catch (Throwable t) {
            failures.add(name + ": " + t);
        }
    }

    /** Тесты обращаются к методам, бросающим checked-исключения, поэтому не Runnable. */
    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Throwable;
    }

    public static void check(String what, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            failures.add(what + " ожидалось <" + expected + ">, получено <" + actual + ">");
        }
    }

    public static void checkTrue(String what, boolean condition) {
        check(what, Boolean.TRUE, condition);
    }

    private TestRunner() {
    }
}
```

**Шаг 2:** `run-tests.ps1`

```powershell
param([string]$DbeaverHome = 'C:\Program Files\DBeaver')

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$cp = (Get-ChildItem (Join-Path $DbeaverHome 'plugins') -Filter *.jar |
    ForEach-Object { $_.FullName }) -join ';'

$mainClasses = Join-Path $root 'build\classes'
if (-not (Test-Path $mainClasses)) { throw 'Сначала .\build.ps1' }

$testClasses = Join-Path $root 'build\test-classes'
Remove-Item $testClasses -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $testClasses | Out-Null

$sources = Get-ChildItem (Join-Path $root 'src\test\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
$srcList = Join-Path $root 'build\test-sources.txt'
$sources | Set-Content -Path $srcList -Encoding utf8

& javac --release 17 -encoding UTF-8 -d $testClasses -cp "$mainClasses;$cp" "@$srcList"
if ($LASTEXITCODE -ne 0) { throw "javac (test) failed: $LASTEXITCODE" }

& java -cp "$testClasses;$mainClasses;$cp" com.dbtools.dbeaver.ai.TestRunner
exit $LASTEXITCODE
```

**Шаг 3:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо:
```
BUILD OK: ...\dist\com.dbtools.dbeaver.ai_1.0.0.jar (7 entries)
Tests: 1, failed: 0
```

**Шаг 4:** коммит

```powershell
git add src/test run-tests.ps1; git commit -m "test: собственный раннер без JUnit"
```

---

# Фаза 2 — политика и режим fail-closed (0,5 дня)

Смысл фазы: плагин не делает **ни одного** сетевого запроса, пока администратор не положил
файл политики. Это главный аргумент для ИБ и одновременно защита от «слива на левый сервер».

## Задача 2.1: модель политики

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\policy\AiPolicy.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.policy;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Неизменяемая политика использования AI. Задаётся администратором, из UI не редактируется.
 * Если политика невалидна — плагин обязан работать в режиме disabled (никаких сетевых вызовов).
 */
public final class AiPolicy {

    private final String endpoint;
    private final String model;
    private final Set<String> allowedHosts;
    private final int timeoutMs;
    private final int maxPayloadBytes;
    private final int maxContextChars;
    private final boolean maskLiterals;
    private final boolean allowDataSamples;
    private final String auditLogPath;
    private final String systemPrompt;
    private final String problem;

    private AiPolicy(String endpoint, String model, Set<String> allowedHosts, int timeoutMs,
                     int maxPayloadBytes, int maxContextChars, boolean maskLiterals,
                     boolean allowDataSamples, String auditLogPath, String systemPrompt,
                     String problem) {
        this.endpoint = endpoint;
        this.model = model;
        this.allowedHosts = Collections.unmodifiableSet(new LinkedHashSet<>(allowedHosts));
        this.timeoutMs = timeoutMs;
        this.maxPayloadBytes = maxPayloadBytes;
        this.maxContextChars = maxContextChars;
        this.maskLiterals = maskLiterals;
        this.allowDataSamples = allowDataSamples;
        this.auditLogPath = auditLogPath;
        this.systemPrompt = systemPrompt;
        this.problem = problem;
    }

    /** Политика отсутствует или невалидна: плагин только показывает причину. */
    public static AiPolicy disabled(String problem) {
        return new AiPolicy(null, null, Collections.emptySet(), 0, 0, 0, true, false,
            null, null, problem);
    }

    public static AiPolicy of(String endpoint, String model, Set<String> allowedHosts,
                              int timeoutMs, int maxPayloadBytes, int maxContextChars,
                              boolean maskLiterals, boolean allowDataSamples,
                              String auditLogPath, String systemPrompt) {
        return new AiPolicy(endpoint, model, allowedHosts, timeoutMs, maxPayloadBytes,
            maxContextChars, maskLiterals, allowDataSamples, auditLogPath, systemPrompt, null);
    }

    /**
     * Проверка инвариантов. Пустой список = политика пригодна к использованию.
     */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        if (endpoint == null || endpoint.isBlank()) {
            problems.add("не задан ai.endpoint");
            return problems;
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            problems.add("ai.endpoint не является URL: " + endpoint);
            return problems;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            problems.add("ai.endpoint должен быть https, получено: " + uri.getScheme());
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            problems.add("ai.endpoint без host");
        } else if (!allowedHosts.contains(host.toLowerCase())) {
            problems.add("host " + host + " отсутствует в ai.allowed.hosts");
        }
        if (model == null || model.isBlank()) {
            problems.add("не задан ai.model");
        }
        if (timeoutMs < 1000) {
            problems.add("ai.timeout.ms меньше 1000");
        }
        if (maxPayloadBytes < 1024) {
            problems.add("ai.max.payload.bytes меньше 1024");
        }
        if (maxContextChars < 512) {
            problems.add("ai.max.context.chars меньше 512");
        }
        return problems;
    }

    public boolean isEnabled() {
        return problem == null && validate().isEmpty();
    }

    public String getEndpoint() {
        return endpoint;
    }

    public String getModel() {
        return model;
    }

    public Set<String> getAllowedHosts() {
        return allowedHosts;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public int getMaxPayloadBytes() {
        return maxPayloadBytes;
    }

    public int getMaxContextChars() {
        return maxContextChars;
    }

    public boolean isMaskLiterals() {
        return maskLiterals;
    }

    public boolean isAllowDataSamples() {
        return allowDataSamples;
    }

    public String getAuditLogPath() {
        return auditLogPath;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    /** Причина, по которой политика отключена; null, если всё в порядке. */
    public String getProblem() {
        return problem;
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/policy
git commit -m "feat(policy): неизменяемая модель политики с валидацией инвариантов"
```

## Задача 2.2: загрузчик политики

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\policy\PolicyLoader.java`

**Шаг 1:** код загрузчика

```java
package com.dbtools.dbeaver.ai.policy;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Ищет политику только в административных расположениях.
 * Пути, доступные на запись обычному пользователю, намеренно НЕ используются.
 */
public final class PolicyLoader {

    /** Администратор может указать путь явно через dbeaver.ini: -Ddbeaver.ai.policy=... */
    public static final String SYSTEM_PROPERTY = "dbeaver.ai.policy";
    public static final String ENV_VARIABLE = "DBS_AI_POLICY";
    public static final String FILE_NAME = "ai-policy.properties";

    private PolicyLoader() {
    }

    public static AiPolicy load() {
        Path path = resolve();
        if (path == null) {
            return AiPolicy.disabled("Файл политики не найден. Ожидаемые расположения: "
                + String.join(" | ", candidatesAsStrings()));
        }
        try {
            return parse(path);
        } catch (IOException e) {
            return AiPolicy.disabled("Не удалось прочитать политику " + path + ": " + e.getMessage());
        }
    }

    public static Path resolve() {
        String explicit = System.getProperty(SYSTEM_PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            Path p = Path.of(explicit);
            return Files.isReadable(p) ? p : null;
        }
        for (Path p : candidates()) {
            if (Files.isReadable(p)) {
                return p;
            }
        }
        return null;
    }

    public static List<Path> candidates() {
        List<Path> list = new ArrayList<>();
        String env = System.getenv(ENV_VARIABLE);
        if (env != null && !env.isBlank()) {
            list.add(Path.of(env));
        }
        String programData = System.getenv("ProgramData");
        if (programData != null && !programData.isBlank()) {
            list.add(Path.of(programData, "DBTools", "dbeaver-ai", FILE_NAME));
        }
        String appData = System.getenv("APPDATA");
        if (appData != null && !appData.isBlank()) {
            list.add(Path.of(appData, "DBTools", "dbeaver-ai", FILE_NAME));
        }
        return list;
    }

    private static List<String> candidatesAsStrings() {
        List<String> result = new ArrayList<>();
        for (Path p : candidates()) {
            result.add(p.toString());
        }
        return result;
    }

    public static AiPolicy parse(Path path) throws IOException {
        Properties props = new Properties();
        try (Reader reader = new InputStreamReader(
                Files.newInputStream(path), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return fromProperties(props);
    }

    public static AiPolicy fromProperties(Properties props) {
        String endpoint = trim(props.getProperty("ai.endpoint"));
        String model = trim(props.getProperty("ai.model"));

        Set<String> hosts = new LinkedHashSet<>();
        for (String host : trim(props.getProperty("ai.allowed.hosts", "")).split(",")) {
            String h = host.trim().toLowerCase();
            if (!h.isEmpty()) {
                hosts.add(h);
            }
        }

        AiPolicy policy = AiPolicy.of(
            endpoint,
            model,
            hosts,
            intOf(props, "ai.timeout.ms", 120_000),
            intOf(props, "ai.max.payload.bytes", 262_144),
            intOf(props, "ai.max.context.chars", 12_000),
            boolOf(props, "ai.mask.literals", true),
            boolOf(props, "ai.allow.data.samples", false),
            trim(props.getProperty("ai.audit.log")),
            trim(props.getProperty("ai.system.prompt")));

        List<String> problems = policy.validate();
        if (!problems.isEmpty()) {
            return AiPolicy.disabled(String.join("; ", problems));
        }
        return policy;
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static int intOf(Properties props, String key, int fallback) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return -1; // провалит валидацию, а не подставит значение молча
        }
    }

    private static boolean boolOf(Properties props, String key, boolean fallback) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/policy
git commit -m "feat(policy): загрузка политики только из административных путей"
```

## Задача 2.3: образец политики для администратора

**Файлы:** создать `config\ai-policy.sample.properties`

**Шаг 1:** файл

```properties
# Политика AI-ассистента DBeaver. Размещается администратором:
#   %ProgramData%\DBTools\dbeaver-ai\ai-policy.properties
# либо путь задаётся в dbeaver.ini: -Ddbeaver.ai.policy=C:\...\ai-policy.properties
# Пользователь этот файл не редактирует (см. appendix-a, контроль C-02).

ai.endpoint=https://ai.corp.local/v1/chat/completions
ai.model=gpt-oss-120b
ai.allowed.hosts=ai.corp.local
ai.timeout.ms=120000
ai.max.payload.bytes=262144
ai.max.context.chars=12000
ai.mask.literals=true
ai.allow.data.samples=false
ai.audit.log=C:\\ProgramData\\DBTools\\dbeaver-ai\\audit.log
ai.system.prompt=Ты помощник по SQL для промышленной СУБД. Отвечай кратко. Не предлагай DDL и DML без явной просьбы.
```

**Шаг 2:** коммит

```powershell
git add config; git commit -m "docs(config): образец политики для администратора"
```

## Задача 2.4: тесты политики

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** добавить импорты после `import java.util.List;`

```java
import java.util.Properties;
import java.util.Set;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;
```

**Шаг 2:** вставить тесты в `main()` перед строкой `System.out.println("Tests: "...`

```java
        run("policy/https-only", () -> {
            AiPolicy p = AiPolicy.of("http://ai.corp.local/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("http отклонён", !p.isEnabled());
            TestRunner.checkTrue("причина про https", p.validate().toString().contains("https"));
        });

        run("policy/host-not-allowed", () -> {
            AiPolicy p = AiPolicy.of("https://evil.example.com/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("чужой host отклонён", !p.isEnabled());
            TestRunner.checkTrue("причина про allowlist",
                p.validate().toString().contains("ai.allowed.hosts"));
        });

        run("policy/valid", () -> {
            AiPolicy p = AiPolicy.of("https://ai.corp.local/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("валидная политика включена", p.isEnabled());
        });

        run("policy/parse-defaults", () -> {
            Properties props = new Properties();
            props.setProperty("ai.endpoint", "https://ai.corp.local/v1/chat/completions");
            props.setProperty("ai.model", "gpt-oss-120b");
            props.setProperty("ai.allowed.hosts", "AI.corp.local, other.corp.local");
            AiPolicy p = PolicyLoader.fromProperties(props);
            TestRunner.checkTrue("включена", p.isEnabled());
            TestRunner.check("маскирование включено по умолчанию",
                Boolean.TRUE, p.isMaskLiterals());
            TestRunner.check("сэмплы данных выключены по умолчанию",
                Boolean.FALSE, p.isAllowDataSamples());
            TestRunner.check("host нормализован в нижний регистр", Boolean.TRUE,
                p.getAllowedHosts().contains("ai.corp.local"));
        });

        run("policy/missing-endpoint", () -> {
            Properties props = new Properties();
            props.setProperty("ai.model", "m");
            TestRunner.checkTrue("без endpoint отключена",
                !PolicyLoader.fromProperties(props).isEnabled());
        });
```

**Шаг 3:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `Tests: 11, failed: 0` (1 sanity + 10 проверок). Главное — `failed: 0`.

**Шаг 4:** коммит

```powershell
git add src/test; git commit -m "test(policy): https-only, allowlist, дефолты маскирования"
```

---

# Фаза 3 — свой JSON вместо Gson/Jackson (0,5 дня)

Зачем: любая сторонняя библиотека = новый объект аудита для ИБ и лишняя строка в SBOM.
Нужны ровно две операции: собрать тело запроса и вытащить `choices[0].message.content`.

## Задача 3.1: `MiniJson` — экранирование и доступ по пути

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\json\MiniJson.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Минимальный JSON: экранирование, разбор и доступ по пути "choices[0].message.content".
 * Заменяет Gson/Jackson, чтобы в бандле не было сторонних зависимостей.
 */
public final class MiniJson {

    private MiniJson() {
    }

    /** Строка в кавычках с корректным экранированием; null -> литерал null. */
    public static String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }

    /** Разбор в Map/List/String/Long/Double/Boolean/null. */
    public static Object parse(String json) {
        return new JsonParser(json).parseDocument();
    }

    /** Доступ по пути "choices[0].message.content"; null, если путь не найден. */
    public static Object path(Object root, String path) {
        Object current = root;
        for (String token : tokenize(path)) {
            if (current == null) {
                return null;
            }
            if (token.startsWith("[")) {
                if (!(current instanceof List)) {
                    return null;
                }
                int index = Integer.parseInt(token.substring(1, token.length() - 1));
                List<?> list = (List<?>) current;
                if (index < 0 || index >= list.size()) {
                    return null;
                }
                current = list.get(index);
            } else {
                if (!(current instanceof Map)) {
                    return null;
                }
                current = ((Map<?, ?>) current).get(token);
            }
        }
        return current;
    }

    public static String stringAt(Object root, String path) {
        Object value = path(root, path);
        return value instanceof String ? (String) value : null;
    }

    private static List<String> tokenize(String path) {
        List<String> tokens = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '.') {
                if (sb.length() > 0) {
                    tokens.add(sb.toString());
                    sb.setLength(0);
                }
            } else if (c == '[') {
                if (sb.length() > 0) {
                    tokens.add(sb.toString());
                    sb.setLength(0);
                }
                sb.append('[');
            } else if (c == ']') {
                sb.append(']');
                tokens.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            tokens.add(sb.toString());
        }
        return tokens;
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/json
git commit -m "feat(json): MiniJson — экранирование и доступ по пути"
```

## Задача 3.2: `JsonParser` — рекурсивный разбор

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\json\JsonParser.java`

**Шаг 1:** код (пакетно-приватный класс, наружу торчит только `MiniJson`)

```java
package com.dbtools.dbeaver.ai.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Рекурсивный разбор JSON. Пакетно-приватный: используется только из MiniJson. */
final class JsonParser {

    private final String src;
    private int index;

    JsonParser(String src) {
        this.src = src;
    }

    Object parseDocument() {
        Object value = parseValue();
        skipWhitespace();
        if (index < src.length()) {
            throw new IllegalArgumentException("Лишние данные в JSON на позиции " + index);
        }
        return value;
    }

    private Object parseValue() {
        skipWhitespace();
        char c = peek();
        switch (c) {
            case '{': return parseObject();
            case '[': return parseArray();
            case '"': return parseString();
            case 't': literal("true"); return Boolean.TRUE;
            case 'f': literal("false"); return Boolean.FALSE;
            case 'n': literal("null"); return null;
            default: return parseNumber();
        }
    }

    private Map<String, Object> parseObject() {
        Map<String, Object> map = new LinkedHashMap<>();
        index++; // {
        skipWhitespace();
        if (peek() == '}') {
            index++;
            return map;
        }
        while (true) {
            skipWhitespace();
            String key = parseString();
            skipWhitespace();
            expect(':');
            map.put(key, parseValue());
            skipWhitespace();
            char c = next();
            if (c == '}') {
                return map;
            }
            if (c != ',') {
                throw new IllegalArgumentException("Ожидалось , или } на позиции " + index);
            }
        }
    }

    private List<Object> parseArray() {
        List<Object> list = new ArrayList<>();
        index++; // [
        skipWhitespace();
        if (peek() == ']') {
            index++;
            return list;
        }
        while (true) {
            list.add(parseValue());
            skipWhitespace();
            char c = next();
            if (c == ']') {
                return list;
            }
            if (c != ',') {
                throw new IllegalArgumentException("Ожидалось , или ] на позиции " + index);
            }
        }
    }

    private String parseString() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = next();
            if (c == '"') {
                return sb.toString();
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char esc = next();
            switch (esc) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (index + 4 > src.length()) {
                        throw new IllegalArgumentException("Обрыв \\u-escape");
                    }
                    sb.append((char) Integer.parseInt(src.substring(index, index + 4), 16));
                    index += 4;
                    break;
                default:
                    throw new IllegalArgumentException("Неизвестный escape \\" + esc);
            }
        }
    }

    private Object parseNumber() {
        int start = index;
        while (index < src.length() && "+-0123456789.eE".indexOf(src.charAt(index)) >= 0) {
            index++;
        }
        String raw = src.substring(start, index);
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Ожидалось значение на позиции " + start);
        }
        if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0) {
            return Long.valueOf(raw);
        }
        return Double.valueOf(raw);
    }

    private void skipWhitespace() {
        while (index < src.length() && " \t\n\r".indexOf(src.charAt(index)) >= 0) {
            index++;
        }
    }

    private char peek() {
        if (index >= src.length()) {
            throw new IllegalArgumentException("Неожиданный конец JSON");
        }
        return src.charAt(index);
    }

    private char next() {
        char c = peek();
        index++;
        return c;
    }

    private void expect(char expected) {
        if (next() != expected) {
            throw new IllegalArgumentException("Ожидался " + expected + " на позиции " + (index - 1));
        }
    }

    private void literal(String text) {
        if (!src.startsWith(text, index)) {
            throw new IllegalArgumentException("Ожидалось " + text + " на позиции " + index);
        }
        index += text.length();
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/json
git commit -m "feat(json): рекурсивный разборщик JSON без зависимостей"
```

## Задача 3.3: тесты `MiniJson`

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** добавить импорт

```java
import com.dbtools.dbeaver.ai.json.MiniJson;
```

**Шаг 2:** вставить тесты в `main()`

```java
        run("json/quote", () -> {
            TestRunner.check("кавычка", "\"a\\\"b\"", MiniJson.quote("a\"b"));
            TestRunner.check("обратный слэш", "\"a\\\\b\"", MiniJson.quote("a\\b"));
            TestRunner.check("перевод строки", "\"a\\nb\"", MiniJson.quote("a\nb"));
            TestRunner.check("табуляция", "\"a\\tb\"", MiniJson.quote("a\tb"));
            TestRunner.check("управляющий символ", "\"\\u0001\"", MiniJson.quote("\u0001"));
            TestRunner.check("кириллица без экранирования", "\"Привет\"",
                MiniJson.quote("Привет"));
            TestRunner.check("null", "null", MiniJson.quote(null));
        });

        run("json/parse", () -> {
            Object root = MiniJson.parse(
                "{\"a\":1,\"b\":[true,null,\"x\"],\"c\":{\"d\":1.5}}");
            TestRunner.check("число", 1L, MiniJson.path(root, "a"));
            TestRunner.check("строка в массиве", "x", MiniJson.path(root, "b[2]"));
            TestRunner.check("boolean", Boolean.TRUE, MiniJson.path(root, "b[0]"));
            TestRunner.check("null-элемент", null, MiniJson.path(root, "b[1]"));
            TestRunner.check("дробное", 1.5, MiniJson.path(root, "c.d"));
            TestRunner.check("нет такого пути", null, MiniJson.path(root, "c.zzz"));
            TestRunner.check("индекс вне массива", null, MiniJson.path(root, "b[9]"));
        });

        run("json/unicode-escape", () -> {
            Object root = MiniJson.parse("{\"s\":\"\\u041f\\u0440\\u0438\"}");
            TestRunner.check("декодирование \\u", "При", MiniJson.path(root, "s"));
        });

        run("json/openai-response", () -> {
            String body = "{\"id\":\"x\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":\"SELECT 1\"}}]}";
            Object root = MiniJson.parse(body);
            TestRunner.check("content", "SELECT 1",
                MiniJson.stringAt(root, "choices[0].message.content"));
        });

        run("json/broken", () -> {
            boolean thrown = false;
            try {
                MiniJson.parse("{\"a\":}");
            } catch (IllegalArgumentException e) {
                thrown = true;
            }
            TestRunner.checkTrue("битый JSON отвергнут", thrown);
        });
```

**Шаг 3:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`. Количество тестов выросло примерно до 35.

**Шаг 4:** коммит

```powershell
git add src/test; git commit -m "test(json): экранирование, разбор, доступ по пути, битый ввод"
```

---

# Фаза 4 — клиент LLM, аудит, offline-тесты (1 день)

Разделение ответственности, которое делает код тестируемым без корпоративного шлюза:

- `AiTransport` — интерфейс «отправить байты, получить ответ» (в тестах — фейк);
- `HttpTransport` — реальный `java.net.http.HttpClient` (тестируется на локальном `HttpServer`);
- `AiClient` — политика, лимиты, ретраи, разбор ответа, аудит.

## Задача 4.1: контракты транспорта

**Файлы:**
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\net\AiTransport.java`
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\net\AiException.java`

**Шаг 1:** `AiTransport.java` (ответ вложен как запись, чтобы не плодить файлы)

```java
package com.dbtools.dbeaver.ai.net;

import java.io.IOException;

/** Единственная точка выхода в сеть. Реализация должна быть без редиректов. */
public interface AiTransport {

    /** @param bearerToken null, если аутентификацию выполняет шлюз. */
    Response send(String endpoint, String jsonBody, String bearerToken) throws IOException;

    final class Response {

        private final int status;
        private final String body;

        public Response(int status, String body) {
            this.status = status;
            this.body = body;
        }

        public int status() {
            return status;
        }

        public String body() {
            return body;
        }
    }
}
```

**Шаг 2:** `AiException.java`

```java
package com.dbtools.dbeaver.ai.net;

/** Ошибка взаимодействия с LLM. Сообщение пригодно для показа пользователю. */
public class AiException extends Exception {

    private static final long serialVersionUID = 1L;

    public AiException(String message) {
        super(message);
    }

    public AiException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

**Шаг 3:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/net
git commit -m "feat(net): контракт транспорта и тип ошибки"
```

## Задача 4.2: `HttpTransport`

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\net\HttpTransport.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.net;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Реальный транспорт. Принципиально: без редиректов и без прокси-автоконфигурации —
 * чтобы запрос не мог уехать на другой host, чем указан в политике.
 */
public final class HttpTransport implements AiTransport {

    private final HttpClient client;
    private final Duration requestTimeout;

    public HttpTransport(Duration connectTimeout, Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
        this.client = HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    }

    @Override
    public Response send(String endpoint, String jsonBody, String bearerToken)
            throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint))
            .timeout(requestTimeout)
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));

        if (bearerToken != null && !bearerToken.isBlank()) {
            builder.header("Authorization", "Bearer " + bearerToken);
        }

        try {
            HttpResponse<String> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Запрос к LLM прерван", e);
        }
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/net
git commit -m "feat(net): HttpTransport без редиректов"
```

## Задача 4.3: журнал аудита

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\audit\AuditLog.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;

/**
 * Append-only журнал: кто, когда, по какому соединению, сколько символов ушло, хеш payload.
 * Содержимое запроса и ответа в журнал НЕ пишется — только SHA-256, чтобы можно было
 * доказать, что именно отправлялось, не храня сами данные.
 */
public final class AuditLog {

    private final Path path;

    public AuditLog(String path) {
        this.path = (path == null || path.isBlank()) ? null : Path.of(path);
    }

    public boolean isEnabled() {
        return path != null;
    }

    public synchronized void record(String user, String connection, String action,
                                    int chars, String sha256, int status, long durationMs) {
        if (path == null) {
            return;
        }
        String hash = (sha256 == null || sha256.length() < 16) ? "-" : sha256.substring(0, 16);
        String line = String.join("\t",
            Instant.now().toString(),
            safe(user), safe(connection), safe(action),
            Integer.toString(chars), hash, Integer.toString(status), Long.toString(durationMs))
            + System.lineSeparator();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // аудит не должен ломать работу пользователя
            System.err.println("[ai-plugin] аудит не записан: " + e.getMessage());
        }
    }

    private static String safe(String value) {
        if (value == null) {
            return "-";
        }
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/audit
git commit -m "feat(audit): append-only журнал с хешем payload вместо содержимого"
```

## Задача 4.4: разбор ответов OpenAI-совместимого API

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\net\AiResponses.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.net;

import com.dbtools.dbeaver.ai.json.MiniJson;

/** Разбор ответов /v1/chat/completions. Отдельный класс — чтобы AiClient оставался коротким. */
final class AiResponses {

    private static final int MAX_ERROR_BODY = 300;

    private AiResponses() {
    }

    /** Содержимое первого ответа ассистента или null, если структура не та. */
    static String content(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MiniJson.stringAt(MiniJson.parse(body), "choices[0].message.content");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Человекочитаемая ошибка: сначала error.message, иначе обрезанное тело. */
    static String errorMessage(int status, String body) {
        String message = null;
        if (body != null && !body.isBlank()) {
            try {
                message = MiniJson.stringAt(MiniJson.parse(body), "error.message");
            } catch (IllegalArgumentException ignored) {
                message = null;
            }
        }
        if (message == null || message.isBlank()) {
            message = truncate(body);
        }
        return "LLM вернул HTTP " + status + ": " + message;
    }

    private static String truncate(String body) {
        if (body == null) {
            return "(пустой ответ)";
        }
        String flat = body.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= MAX_ERROR_BODY
            ? flat : flat.substring(0, MAX_ERROR_BODY) + "…";
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/net
git commit -m "feat(net): разбор content и error.message из ответа LLM"
```

## Задача 4.5: `AiClient`

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\net\AiClient.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.json.MiniJson;
import com.dbtools.dbeaver.ai.policy.AiPolicy;

/**
 * Собирает запрос, соблюдает лимиты политики, повторяет при 429/5xx, пишет аудит.
 * Ничего не выполняет в БД и не сохраняет содержимое запроса.
 */
public final class AiClient {

    private static final int MAX_RETRIES = 2;

    private final AiPolicy policy;
    private final AiTransport transport;
    private final AuditLog audit;
    private final Supplier<String> tokenSupplier;

    public AiClient(AiPolicy policy, AiTransport transport, AuditLog audit,
                    Supplier<String> tokenSupplier) {
        this.policy = policy;
        this.transport = transport;
        this.audit = audit;
        this.tokenSupplier = tokenSupplier;
    }

    public AiPolicy getPolicy() {
        return policy;
    }

    public String complete(String connectionName, String userContent) throws AiException {
        return complete(connectionName, policy.getSystemPrompt(), userContent);
    }

    public String complete(String connectionName, String systemPrompt, String userContent)
            throws AiException {
        if (!policy.isEnabled()) {
            throw new AiException("AI отключён: " + policy.getProblem());
        }
        if (userContent == null || userContent.isBlank()) {
            throw new AiException("Пустой запрос");
        }
        String body = buildBody(systemPrompt, userContent);
        int size = body.getBytes(StandardCharsets.UTF_8).length;
        if (size > policy.getMaxPayloadBytes()) {
            throw new AiException("Запрос превышает лимит политики: " + size
                + " > " + policy.getMaxPayloadBytes() + " байт. Сократите контекст.");
        }

        String token = tokenSupplier == null ? null : tokenSupplier.get();
        long started = System.nanoTime();
        int status = -1;
        try {
            AiTransport.Response response = sendWithRetry(body, token);
            status = response.status();
            if (status != 200) {
                throw new AiException(AiResponses.errorMessage(status, response.body()));
            }
            String content = AiResponses.content(response.body());
            if (content == null || content.isBlank()) {
                throw new AiException("В ответе нет choices[0].message.content");
            }
            return content;
        } finally {
            long durationMs = (System.nanoTime() - started) / 1_000_000L;
            audit.record(System.getProperty("user.name"), connectionName, "chat",
                body.length(), AuditLog.sha256(body), status, durationMs);
        }
    }

    private String buildBody(String systemPrompt, String userContent) {
        StringBuilder sb = new StringBuilder(userContent.length() + 512);
        sb.append("{\"model\":").append(MiniJson.quote(policy.getModel()));
        sb.append(",\"temperature\":0,\"stream\":false,\"messages\":[");
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            sb.append("{\"role\":\"system\",\"content\":")
              .append(MiniJson.quote(systemPrompt)).append("},");
        }
        sb.append("{\"role\":\"user\",\"content\":")
          .append(MiniJson.quote(userContent)).append("}]}");
        return sb.toString();
    }

    private AiTransport.Response sendWithRetry(String body, String token) throws AiException {
        IOException lastError = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                pause(500L * attempt * attempt);
            }
            try {
                AiTransport.Response response = transport.send(policy.getEndpoint(), body, token);
                if (!isRetryable(response.status()) || attempt == MAX_RETRIES) {
                    return response;
                }
            } catch (IOException e) {
                lastError = e;
                if (attempt == MAX_RETRIES) {
                    break;
                }
            }
        }
        throw new AiException("LLM недоступен: "
            + (lastError == null ? "исчерпаны повторы" : lastError.getMessage()), lastError);
    }

    private static boolean isRetryable(int status) {
        return status == 429 || status == 500 || status == 502
            || status == 503 || status == 504;
    }

    private static void pause(long millis) throws AiException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("Ожидание повтора прервано", e);
        }
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/net
git commit -m "feat(net): AiClient — лимит payload, ретраи, аудит"
```

## Задача 4.6: фейковый транспорт и тесты `AiClient`

**Файлы:** создать `src\test\java\ru\dbtools\dbeaver\ai\FakeTransport.java`

**Шаг 1:** код фейка (позволяет проверить ретраи без сети)

```java
package com.dbtools.dbeaver.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import com.dbtools.dbeaver.ai.net.AiTransport;

/** Отдаёт заранее заданную последовательность ответов; считает вызовы. */
public final class FakeTransport implements AiTransport {

    private final Deque<Response> queue = new ArrayDeque<>();
    private final List<String> bodies = new ArrayList<>();
    private int calls;

    public FakeTransport(int status, String body) {
        queue.add(new Response(status, body));
    }

    public FakeTransport(int status1, String body1, int status2, String body2) {
        queue.add(new Response(status1, body1));
        queue.add(new Response(status2, body2));
    }

    @Override
    public Response send(String endpoint, String jsonBody, String bearerToken) {
        calls++;
        bodies.add(jsonBody);
        Response next = queue.poll();
        if (next == null) {
            throw new IllegalStateException("FakeTransport исчерпан");
        }
        return next;
    }

    public int calls() {
        return calls;
    }

    public String lastBody() {
        return bodies.isEmpty() ? null : bodies.get(bodies.size() - 1);
    }
}
```

**Шаг 2:** добавить в `TestRunner` помощник и тесты

```java
    /** Политика, проходящая валидацию, с настраиваемым лимитом payload. */
    private static AiPolicy policy(int maxPayloadBytes) {
        return AiPolicy.of("https://ai.corp.local/v1/chat/completions", "gpt-oss-120b",
            Set.of("ai.corp.local"), 120_000, maxPayloadBytes, 12_000, true, false,
            null, "ты помощник по SQL");
    }
```

```java
        run("net/ok", () -> {
            FakeTransport transport = new FakeTransport(200,
                "{\"choices\":[{\"message\":{\"content\":\"SELECT 1\"}}]}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            TestRunner.check("content", "SELECT 1", client.complete("conn", "объясни"));
            TestRunner.check("один вызов", 1, transport.calls());
            TestRunner.checkTrue("в теле есть модель",
                transport.lastBody().contains("\"model\":\"gpt-oss-120b\""));
            TestRunner.checkTrue("в теле есть system-сообщение",
                transport.lastBody().contains("\"role\":\"system\""));
        });

        run("net/retry-then-ok", () -> {
            FakeTransport transport = new FakeTransport(503, "{}", 200,
                "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            TestRunner.check("после повтора", "ok", client.complete("conn", "x"));
            TestRunner.check("два вызова", 2, transport.calls());
        });

        run("net/error-message", () -> {
            FakeTransport transport = new FakeTransport(400,
                "{\"error\":{\"message\":\"model not found\"}}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x");
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("сообщение содержит причину",
                message != null && message.contains("model not found"));
        });

        run("net/payload-limit", () -> {
            FakeTransport transport = new FakeTransport(200, "{}");
            AiClient client = new AiClient(policy(1024), transport,
                new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x".repeat(5000));
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("лимит сработал",
                message != null && message.contains("лимит политики"));
            TestRunner.check("сеть не тронута", 0, transport.calls());
        });

        run("net/disabled-policy", () -> {
            AiClient client = new AiClient(AiPolicy.disabled("нет файла"),
                new FakeTransport(200, "{}"), new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x");
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("отказ без политики",
                message != null && message.contains("нет файла"));
        });
```

**Шаг 3:** добавить импорты

```java
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.AiException;
```

**Шаг 4:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`.

**Шаг 5:** коммит

```powershell
git add src/test; git commit -m "test(net): ретраи, лимит payload, отказ без политики"
```

## Задача 4.7: реальный HTTP и аудит — тесты без корпоративной сети

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** импорты

```java
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import com.dbtools.dbeaver.ai.net.AiTransport;
import com.dbtools.dbeaver.ai.net.HttpTransport;
```

**Шаг 2:** тесты в `main()`

```java
        run("net/http-transport", () -> {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/chat/completions", exchange -> {
                byte[] request = exchange.getRequestBody().readAllBytes();
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                byte[] reply = ("{\"auth\":\"" + auth + "\",\"bytes\":"
                    + request.length + "}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
                exchange.close();
            });
            server.createContext("/redirect", exchange -> {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/steal");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.start();
            try {
                String base = "http://127.0.0.1:" + server.getAddress().getPort();
                HttpTransport transport =
                    new HttpTransport(Duration.ofSeconds(2), Duration.ofSeconds(5));

                AiTransport.Response ok = transport.send(base + "/v1/chat/completions",
                    "{\"a\":1}", "tok");
                TestRunner.check("статус 200", 200, ok.status());
                TestRunner.checkTrue("Bearer доехал",
                    ok.body().contains("Bearer tok"));
                TestRunner.checkTrue("тело доехало", ok.body().contains("\"bytes\":7"));

                AiTransport.Response redirect = transport.send(base + "/redirect", "{}", null);
                TestRunner.check("302 не выполняется автоматически", 302, redirect.status());
            } catch (IOException e) {
                TestRunner.check("ошибка HTTP", "нет", e.getMessage());
            } finally {
                server.stop(0);
            }
        });

        run("audit/no-payload", () -> {
            Path dir = Files.createTempDirectory("ai-audit");
            Path log = dir.resolve("audit.log");
            new AuditLog(log.toString()).record("user1", "conn", "chat", 42,
                AuditLog.sha256("SECRET-PAYLOAD"), 200, 15);
            String written = Files.readString(log, StandardCharsets.UTF_8);
            TestRunner.checkTrue("запись создана", written.contains("conn"));
            TestRunner.checkTrue("payload не попал в журнал",
                !written.contains("SECRET-PAYLOAD"));
            TestRunner.checkTrue("хеш присутствует",
                written.contains(AuditLog.sha256("SECRET-PAYLOAD").substring(0, 16)));
        });

        run("audit/disabled", () -> {
            new AuditLog(null).record("u", "c", "chat", 1, null, 200, 1);
            TestRunner.checkTrue("без пути ничего не падает", true);
        });
```

**Шаг 3:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`. Тесты с локальным `HttpServer` работают без доступа в интернет.

**Шаг 4:** коммит

```powershell
git add src/test
git commit -m "test(net,audit): локальный HTTP-сервер, запрет редиректов, отсутствие payload в журнале"
```

---

# Фаза 5 — контекст БД, редактирование данных, предпросмотр (1,5 дня)

Проверенная цепочка (см. `plans/api-snapshot.txt`):

```
IEditorPart → (DBPContextProvider) → DBCExecutionContext
           → getDataSource().getContainer()  → DBPDataSourceContainer (имя, драйвер, isConnected)
           → DBUtils.getActiveInstanceObject(ctx) → DBSSchema (extends DBSStructContainer
                                                     extends DBSObjectContainer)
           → getChildren(monitor) → таблицы (DBSEntity) → getAttributes(monitor) → колонки
```

## Задача 5.1: снимок редактора

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\ctx\EditorContext.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.ctx;

import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextSelection;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.texteditor.ITextEditor;
import org.jkiss.dbeaver.model.DBPContextProvider;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;

/** Снимок состояния редактора: соединение, контекст выполнения и SQL. */
public final class EditorContext {

    private final DBCExecutionContext executionContext;
    private final DBPDataSourceContainer container;
    private final String sql;
    private final boolean selectionOnly;

    private EditorContext(DBCExecutionContext executionContext,
                          DBPDataSourceContainer container, String sql,
                          boolean selectionOnly) {
        this.executionContext = executionContext;
        this.container = container;
        this.sql = sql;
        this.selectionOnly = selectionOnly;
    }

    public static EditorContext from(IEditorPart editor) {
        DBCExecutionContext executionContext = null;
        if (editor instanceof DBPContextProvider) {
            executionContext = ((DBPContextProvider) editor).getExecutionContext();
        }
        DBPDataSourceContainer container = null;
        if (executionContext != null && executionContext.getDataSource() != null) {
            container = executionContext.getDataSource().getContainer();
        }
        String selected = selectionText(editor);
        String sql = selected != null ? selected : documentText(editor);
        return new EditorContext(executionContext, container, sql, selected != null);
    }

    /** Выделенный фрагмент или null. */
    public static String selectionText(IEditorPart editor) {
        if (!(editor instanceof ITextEditor)) {
            return null;
        }
        ITextEditor textEditor = (ITextEditor) editor;
        if (textEditor.getSelectionProvider() == null) {
            return null;
        }
        ISelection selection = textEditor.getSelectionProvider().getSelection();
        if (selection instanceof ITextSelection) {
            ITextSelection textSelection = (ITextSelection) selection;
            if (textSelection.getLength() > 0 && !textSelection.getText().isBlank()) {
                return textSelection.getText();
            }
        }
        return null;
    }

    /** Весь текст редактора или null. */
    public static String documentText(IEditorPart editor) {
        if (!(editor instanceof ITextEditor)) {
            return null;
        }
        ITextEditor textEditor = (ITextEditor) editor;
        IDocument document = textEditor.getDocumentProvider()
            .getDocument(textEditor.getEditorInput());
        return document == null ? null : document.get();
    }

    public DBCExecutionContext getExecutionContext() {
        return executionContext;
    }

    public DBPDataSourceContainer getContainer() {
        return container;
    }

    public String getSql() {
        return sql;
    }

    public boolean isSelectionOnly() {
        return selectionOnly;
    }

    public String getConnectionName() {
        return container == null ? "-" : container.getName();
    }

    /** Можно ли строить контекст схемы. */
    public boolean isConnected() {
        return container != null && container.isConnected();
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ctx
git commit -m "feat(ctx): снимок редактора — соединение, контекст, SQL"
```

## Задача 5.2: плоская модель схемы и её текстовое представление

Зачем промежуточная модель: обход DBeaver-объектов невозможно протестировать без запущенного
DBeaver, а формирование текста — можно. Поэтому «сбор» и «рендер» разделены.

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\ctx\TableInfo.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.ctx;

import java.util.ArrayList;
import java.util.List;

/** Плоское представление таблицы: только имена и типы. Данные строк сюда не попадают. */
public final class TableInfo {

    private final String name;
    private final List<ColumnInfo> columns = new ArrayList<>();

    public TableInfo(String name) {
        this.name = name;
    }

    public void addColumn(String columnName, String typeName) {
        columns.add(new ColumnInfo(columnName, typeName));
    }

    public String getName() {
        return name;
    }

    public List<ColumnInfo> getColumns() {
        return columns;
    }

    /** Колонка: имя + тип. */
    public static final class ColumnInfo {

        private final String name;
        private final String typeName;

        public ColumnInfo(String name, String typeName) {
            this.name = name;
            this.typeName = typeName;
        }

        public String getName() {
            return name;
        }

        public String getTypeName() {
            return typeName;
        }
    }
}
```

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\ctx\SchemaText.java`

**Шаг 2:** код

```java
package com.dbtools.dbeaver.ai.ctx;

import java.util.List;

/** Формирует текст контекста схемы с жёстким бюджетом символов. */
public final class SchemaText {

    private SchemaText() {
    }

    public static String render(String header, List<TableInfo> tables, int maxChars) {
        StringBuilder sb = new StringBuilder();
        if (header != null && !header.isBlank()) {
            sb.append(header).append('\n');
        }
        int omitted = 0;
        for (TableInfo table : tables) {
            StringBuilder block = new StringBuilder();
            block.append("CREATE TABLE ").append(table.getName()).append(" (\n");
            List<TableInfo.ColumnInfo> columns = table.getColumns();
            for (int i = 0; i < columns.size(); i++) {
                TableInfo.ColumnInfo column = columns.get(i);
                block.append("  ").append(column.getName()).append(' ')
                     .append(column.getTypeName());
                block.append(i + 1 < columns.size() ? ",\n" : "\n");
            }
            block.append(");\n");
            if (sb.length() + block.length() > maxChars) {
                omitted++;
                continue;
            }
            sb.append(block);
        }
        if (omitted > 0) {
            sb.append("-- ещё ").append(omitted)
              .append(" таблиц(ы) не поместились в лимит контекста\n");
        }
        return sb.toString();
    }
}
```

**Шаг 3:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ctx
git commit -m "feat(ctx): плоская модель схемы и рендер с бюджетом символов"
```

## Задача 5.3: тесты рендера

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** импорт

```java
import com.dbtools.dbeaver.ai.ctx.SchemaText;
import com.dbtools.dbeaver.ai.ctx.TableInfo;
```

**Шаг 2:** тесты

```java
        run("schema/render", () -> {
            TableInfo t = new TableInfo("dbo.Orders");
            t.addColumn("id", "int");
            t.addColumn("amount", "decimal(18,2)");
            String text = SchemaText.render("-- схема: dbo", List.of(t), 4000);
            TestRunner.checkTrue("заголовок", text.startsWith("-- схема: dbo"));
            TestRunner.checkTrue("имя таблицы", text.contains("CREATE TABLE dbo.Orders ("));
            TestRunner.checkTrue("первая колонка", text.contains("  id int,"));
            TestRunner.checkTrue("последняя колонка без запятой",
                text.contains("  amount decimal(18,2)\n"));
        });

        run("schema/budget", () -> {
            List<TableInfo> tables = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                TableInfo t = new TableInfo("t" + i);
                t.addColumn("col", "int");
                tables.add(t);
            }
            String text = SchemaText.render("", tables, 200);
            TestRunner.checkTrue("бюджет соблюдён", text.length() < 400);
            TestRunner.checkTrue("есть пометка об усечении", text.contains("не поместились"));
        });

        run("schema/order-stable", () -> {
            TableInfo a = new TableInfo("a");
            a.addColumn("x", "int");
            TableInfo b = new TableInfo("b");
            b.addColumn("y", "int");
            String text = SchemaText.render("", List.of(a, b), 4000);
            TestRunner.checkTrue("порядок сохранён",
                text.indexOf("CREATE TABLE a") < text.indexOf("CREATE TABLE b"));
        });
```

**Шаг 3:** добавить импорт `java.util.ArrayList` (если ещё нет) и прогнать

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`.

**Шаг 4:** коммит

```powershell
git add src/test; git commit -m "test(ctx): рендер схемы, бюджет символов, стабильный порядок"
```

## Задача 5.4: сбор схемы из DBeaver

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\ctx\SchemaContextBuilder.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.ctx;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.runtime.VoidProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBSEntityAttribute;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;

/** Собирает схему текущего соединения в плоскую модель. Только метаданные, без данных строк. */
public final class SchemaContextBuilder {

    private static final int MAX_TABLES = 200;
    private static final int MAX_COLUMNS = 100;

    private SchemaContextBuilder() {
    }

    public static List<TableInfo> collect(DBCExecutionContext context, DBRProgressMonitor monitor) {
        List<TableInfo> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        try {
            DBSObject active = DBUtils.getActiveInstanceObject(context);
            if (!(active instanceof DBSObjectContainer)) {
                return result;
            }
            Collection<? extends DBSObject> children =
                ((DBSObjectContainer) active).getChildren(monitor);
            if (children == null) {
                return result;
            }
            List<DBSObject> sorted = new ArrayList<>(children);
            sorted.sort(Comparator.comparing(DBSObject::getName,
                Comparator.nullsLast(String::compareTo)));
            for (DBSObject child : sorted) {
                if (result.size() >= MAX_TABLES) {
                    break;
                }
                if (child instanceof DBSEntity) {
                    result.add(toTable((DBSEntity) child, monitor));
                }
            }
        } catch (DBException e) {
            // недоступные метаданные не должны ломать работу пользователя
        }
        return result;
    }

    private static TableInfo toTable(DBSEntity entity, DBRProgressMonitor monitor) {
        TableInfo table = new TableInfo(entity.getName());
        try {
            List<? extends DBSEntityAttribute> attributes = entity.getAttributes(monitor);
            if (attributes != null) {
                for (DBSEntityAttribute attribute : attributes) {
                    if (table.getColumns().size() >= MAX_COLUMNS) {
                        break;
                    }
                    table.addColumn(attribute.getName(), attribute.getTypeName());
                }
            }
        } catch (DBException e) {
            // таблица без колонок лучше, чем отсутствие таблицы
        }
        return table;
    }

    /** Готовый текст контекста схемы для промпта. */
    public static String buildSchemaText(EditorContext editor, int maxChars) {
        if (editor == null || !editor.isConnected()) {
            return "";
        }
        String driver = editor.getContainer().getDriver() == null
            ? "unknown" : editor.getContainer().getDriver().getName();
        List<TableInfo> tables = collect(editor.getExecutionContext(), new VoidProgressMonitor());
        return SchemaText.render("-- СУБД: " + driver + ", соединение: "
            + editor.getConnectionName(), tables, maxChars);
    }
}
```

**Шаг 2:** smoke-проверка внутри DBeaver (единственный способ проверить обход)

Временно добавить в `ExplainQueryHandler.execute`:

```java
        org.eclipse.ui.IEditorPart editor = HandlerUtil.getActiveEditor(event);
        com.dbtools.dbeaver.ai.ctx.EditorContext snapshot =
            com.dbtools.dbeaver.ai.ctx.EditorContext.from(editor);
        System.out.println("AI plugin: connection=" + snapshot.getConnectionName()
            + " connected=" + snapshot.isConnected()
            + " sqlChars=" + (snapshot.getSql() == null ? 0 : snapshot.getSql().length()));
        System.out.println("AI plugin: schemaChars=" + com.dbtools.dbeaver.ai.ctx
            .SchemaContextBuilder.buildSchemaText(snapshot, 12000).length());
```

**Шаг 3:** собрать, установить, перезапустить DBeaver, открыть SQL-редактор на реальной базе,
нажать `ПКМ → AI: объяснить запрос`, смотреть `Window → Show View → Console` (или лог запуска).

Ожидаемо в консоли: `connection=<имя> connected=true sqlChars=<N>` и `schemaChars=<M>`, где `M > 0`.
Если `schemaChars=0` — соединение не подключено либо `getActiveInstanceObject` вернул не контейнер.

**Шаг 4:** убрать временный `System.out` (он попадёт в релиз иначе), коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ctx
git commit -m "feat(ctx): сбор схемы через DBUtils.getActiveInstanceObject"
```

## Задача 5.5: маскирование значений в SQL

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\sql\SqlRedactor.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.sql;

/**
 * Маскирует значения в SQL до отправки в модель: строковые литералы -> '',
 * длинные числа -> ?. Идентификаторы, ключевые слова и типы не меняются.
 * Задача — не дать уйти в модель реальным ИНН, суммам, ФИО, датам.
 */
public final class SqlRedactor {

    /** Числа короче порога считаются синтаксисом (decimal(18,2)), а не данными. */
    private static final int MIN_DIGITS_TO_MASK = 3;

    private SqlRedactor() {
    }

    public static String mask(String sql) {
        if (sql == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(sql.length());
        int i = 0;
        int length = sql.length();
        while (i < length) {
            char c = sql.charAt(i);
            if (c == '\'') {
                out.append("''");
                i = skipStringLiteral(sql, i);
            } else if (Character.isDigit(c) && !isIdentifierPart(previous(sql, i))) {
                int start = i;
                int digits = 0;
                while (i < length
                        && (Character.isDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
                    if (Character.isDigit(sql.charAt(i))) {
                        digits++;
                    }
                    i++;
                }
                if (digits >= MIN_DIGITS_TO_MASK) {
                    out.append('?');
                } else {
                    out.append(sql, start, i);
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int skipStringLiteral(String sql, int start) {
        int i = start + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == '\'') {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    i += 2; // экранированная кавычка внутри литерала
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return i; // незакрытый литерал — не падаем
    }

    private static char previous(String sql, int index) {
        return index == 0 ? ' ' : sql.charAt(index - 1);
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/sql
git commit -m "feat(sql): маскирование литералов и чисел перед отправкой в модель"
```

## Задача 5.6: тесты маскирования

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** импорт

```java
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
```

**Шаг 2:** тесты

```java
        run("redact/strings", () -> {
            TestRunner.check("литерал ИНН",
                "SELECT * FROM t WHERE inn = ''",
                SqlRedactor.mask("SELECT * FROM t WHERE inn = '7701234567'"));
            TestRunner.check("двойная кавычка внутри литерала",
                "SELECT ''",
                SqlRedactor.mask("SELECT 'it''s'"));
            TestRunner.check("незакрытый литерал: остаток считается данными и отбрасывается",
                "SELECT ''",
                SqlRedactor.mask("SELECT 'abc FROM t"));
            TestRunner.check("пустой литерал", "SELECT ''", SqlRedactor.mask("SELECT ''"));
        });

        run("redact/numbers", () -> {
            TestRunner.check("длинное число маскируется",
                "SELECT * FROM t WHERE amount > ?",
                SqlRedactor.mask("SELECT * FROM t WHERE amount > 123456"));
            TestRunner.check("тип не ломается",
                "ALTER TABLE t ADD x decimal(18,2)",
                SqlRedactor.mask("ALTER TABLE t ADD x decimal(18,2)"));
            TestRunner.check("короткое число остаётся",
                "SELECT TOP 10 * FROM t",
                SqlRedactor.mask("SELECT TOP 10 * FROM t"));
            TestRunner.check("число в имени колонки не трогаем",
                "SELECT col1 FROM t",
                SqlRedactor.mask("SELECT col1 FROM t"));
        });

        run("redact/null", () -> {
            TestRunner.check("null на входе", null, SqlRedactor.mask(null));
        });
```

**Шаг 3:** прогон

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`.

**Шаг 4:** коммит

```powershell
git add src/test; git commit -m "test(sql): маскирование литералов, чисел, типов, незакрытых строк"
```

## Задача 5.7: сборка промпта

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\sql\PromptFactory.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.sql;

/** Собирает текст запроса к модели. Отдельно от клиента — чтобы можно было тестировать. */
public final class PromptFactory {

    public enum Task { EXPLAIN, GENERATE, FIX }

    private PromptFactory() {
    }

    public static String build(Task task, String schemaText, String sql, String userText) {
        StringBuilder sb = new StringBuilder();
        switch (task) {
            case EXPLAIN:
                sb.append("Объясни, что делает SQL-запрос: назначение, какие таблицы читаются, ")
                  .append("условия отбора, риски по производительности. ")
                  .append("Отвечай по-русски, без вступлений.\n\n");
                break;
            case GENERATE:
                sb.append("Напиши SQL-запрос по описанию. Только SQL, без пояснений. ")
                  .append("Используй только таблицы и колонки из схемы ниже.\n\n");
                break;
            case FIX:
                sb.append("Найди причину ошибки SQL и предложи исправленный запрос. ")
                  .append("Сначала одна строка с причиной, затем исправленный SQL.\n\n");
                break;
            default:
                break;
        }
        if (schemaText != null && !schemaText.isBlank()) {
            sb.append("### Схема базы\n").append(schemaText).append('\n');
        }
        if (sql != null && !sql.isBlank()) {
            sb.append("### SQL\n").append(sql).append('\n');
        }
        if (userText != null && !userText.isBlank()) {
            sb.append("### Задание\n").append(userText).append('\n');
        }
        return sb.toString();
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/sql
git commit -m "feat(sql): сборка промпта для explain/generate/fix"
```

## Задача 5.8: диалог предпросмотра payload

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\ui\ContextPreviewDialog.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Показывает ровно тот текст, который уйдёт в модель. Кнопки: Отправить / Отмена. */
public final class ContextPreviewDialog extends Dialog {

    private final String endpoint;
    private final String payload;

    public ContextPreviewDialog(Shell parentShell, String endpoint, String payload) {
        super(parentShell);
        this.endpoint = endpoint;
        this.payload = payload;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: что будет отправлено");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label info = new Label(area, SWT.WRAP);
        info.setText("Сервер: " + endpoint
            + "\nРазмер: " + payload.length() + " символов"
            + "\nПроверьте текст перед отправкой.");

        Text text = new Text(area,
            SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        text.setText(payload);
        GridData data = new GridData(SWT.FILL, SWT.FILL, true, true);
        data.widthHint = 700;
        data.heightHint = 400;
        text.setLayoutData(data);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Отправить", true);
        createButton(parent, IDialogConstants.CANCEL_ID,
            IDialogConstants.CANCEL_LABEL, false);
    }

    public boolean isApproved() {
        return getReturnCode() == IDialogConstants.OK_ID;
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ui
git commit -m "feat(ui): диалог предпросмотра отправляемого текста"
```

---

# Фаза 6 — сценарии и связывание (2 дня)

## Задача 6.1: классификатор SQL (защита от prompt injection)

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\sql\SqlGuard.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.sql;

import java.util.Locale;
import java.util.Set;

/**
 * Классифицирует текст, который вернула модель. Нужен, чтобы DDL/DML нельзя было
 * вставить «в один клик»: даже если модель поддалась инъекции в комментарии к таблице,
 * пользователь увидит предупреждение и подтвердит действие отдельно.
 */
public final class SqlGuard {

    public enum Kind { READ, DML, DDL, UNKNOWN }

    private static final Set<String> READ = Set.of(
        "SELECT", "WITH", "SHOW", "DESCRIBE", "DESC", "EXPLAIN", "VALUES", "TABLE");

    private static final Set<String> DML = Set.of(
        "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "TRUNCATE");

    private static final Set<String> DDL = Set.of(
        "CREATE", "ALTER", "DROP", "RENAME", "COMMENT", "GRANT", "REVOKE",
        "EXEC", "EXECUTE", "CALL", "DECLARE", "SET");

    private SqlGuard() {
    }

    public static Kind classify(String sql) {
        String first = firstKeyword(sql);
        if (first == null) {
            return Kind.UNKNOWN;
        }
        if (READ.contains(first)) {
            return Kind.READ;
        }
        if (DDL.contains(first)) {
            return Kind.DDL;
        }
        if (DML.contains(first)) {
            return Kind.DML;
        }
        return Kind.UNKNOWN;
    }

    /** true, если текст требует отдельного подтверждения пользователя. */
    public static boolean requiresConfirmation(String sql) {
        return classify(sql) != Kind.READ;
    }

    /** Первое ключевое слово, с пропуском комментариев и скобок. */
    static String firstKeyword(String sql) {
        if (sql == null) {
            return null;
        }
        int i = 0;
        int length = sql.length();
        while (i < length) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || c == '(' || c == ';') {
                i++;
            } else if (c == '-' && i + 1 < length && sql.charAt(i + 1) == '-') {
                while (i < length && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < length && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
                    i++;
                }
                i += 2;
            } else if (Character.isLetter(c)) {
                int start = i;
                while (i < length && Character.isLetter(sql.charAt(i))) {
                    i++;
                }
                return sql.substring(start, i).toUpperCase(Locale.ROOT);
            } else {
                return null;
            }
        }
        return null;
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/sql
git commit -m "feat(sql): классификатор READ/DML/DDL для подтверждения действий"
```

## Задача 6.2: тесты классификатора

**Файлы:** изменить `src\test\java\ru\dbtools\dbeaver\ai\TestRunner.java`

**Шаг 1:** тесты

```java
        run("guard/classify", () -> {
            TestRunner.check("select", SqlGuard.Kind.READ,
                SqlGuard.classify("SELECT * FROM t"));
            TestRunner.check("select с комментарием", SqlGuard.Kind.READ,
                SqlGuard.classify("-- пояснение\nSELECT 1"));
            TestRunner.check("select с блочным комментарием", SqlGuard.Kind.READ,
                SqlGuard.classify("/* x */ select 1"));
            TestRunner.check("cte", SqlGuard.Kind.READ,
                SqlGuard.classify("WITH c AS (SELECT 1) SELECT * FROM c"));
            TestRunner.check("update", SqlGuard.Kind.DML,
                SqlGuard.classify("update t set a = 1"));
            TestRunner.check("delete", SqlGuard.Kind.DML,
                SqlGuard.classify("DELETE FROM t"));
            TestRunner.check("drop", SqlGuard.Kind.DDL,
                SqlGuard.classify("DROP TABLE t"));
            TestRunner.check("exec", SqlGuard.Kind.DDL,
                SqlGuard.classify("EXEC sp_who"));
            TestRunner.check("пустой", SqlGuard.Kind.UNKNOWN, SqlGuard.classify("   "));
            TestRunner.check("null", SqlGuard.Kind.UNKNOWN, SqlGuard.classify(null));
        });

        run("guard/confirmation", () -> {
            TestRunner.checkTrue("select без подтверждения",
                !SqlGuard.requiresConfirmation("SELECT 1"));
            TestRunner.checkTrue("drop требует подтверждения",
                SqlGuard.requiresConfirmation("DROP TABLE t"));
            TestRunner.checkTrue("мусор требует подтверждения",
                SqlGuard.requiresConfirmation(""));
        });
```

**Шаг 2:** импорт и прогон

```java
import com.dbtools.dbeaver.ai.sql.SqlGuard;
```

```powershell
.\build.ps1; .\run-tests.ps1
```

Ожидаемо: `failed: 0`.

**Шаг 3:** коммит

```powershell
git add src/test; git commit -m "test(sql): классификация READ/DML/DDL и правило подтверждения"
```

## Задача 6.3: сервис-синглтон

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\AiService.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai;

import java.time.Duration;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.HttpTransport;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;

/** Единственная точка доступа к политике и клиенту. Политика перечитывается по требованию. */
public final class AiService {

    private static AiService instance;

    private final AiPolicy policy;
    private final AiClient client;

    private AiService(AiPolicy policy) {
        this.policy = policy;
        int timeout = policy.getTimeoutMs() > 0 ? policy.getTimeoutMs() : 120_000;
        AuditLog audit = new AuditLog(policy.getAuditLogPath());
        Supplier<String> token = () -> null; // фаза 7 подключит DBSSecretController
        this.client = new AiClient(policy,
            new HttpTransport(Duration.ofSeconds(15), Duration.ofMillis(timeout)),
            audit, token);
    }

    public static synchronized AiService getInstance() {
        if (instance == null) {
            instance = new AiService(PolicyLoader.load());
        }
        return instance;
    }

    /** Сбросить кэш: следующий getInstance() перечитает файл политики. */
    public static synchronized void reload() {
        instance = null;
    }

    public AiPolicy getPolicy() {
        return policy;
    }

    public AiClient getClient() {
        return client;
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/AiService.java
git commit -m "feat: сервис-синглтон с перечитыванием политики"
```

## Задача 6.4: вкладка с журналом ответов

**Файлы:** заменить `src\main\java\ru\dbtools\dbeaver\ai\ui\AiChatView.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.ui;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.policy.AiPolicy;

public class AiChatView extends ViewPart {

    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";

    private StyledText log;
    private Label status;

    @Override
    public void createPartControl(Composite parent) {
        parent.setLayout(new GridLayout(1, false));

        status = new Label(parent, SWT.WRAP);
        status.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        log = new StyledText(parent,
            SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        log.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Button reload = new Button(parent, SWT.PUSH);
        reload.setText("Перечитать политику");
        reload.addListener(SWT.Selection, event -> {
            AiService.reload();
            refreshStatus();
        });

        refreshStatus();
    }

    private void refreshStatus() {
        AiPolicy policy = AiService.getInstance().getPolicy();
        if (policy.isEnabled()) {
            status.setText("Готово. Модель: " + policy.getModel()
                + " | сервер: " + policy.getEndpoint()
                + " | маскирование: " + (policy.isMaskLiterals() ? "вкл" : "выкл"));
        } else {
            status.setText("AI отключён: " + policy.getProblem());
        }
    }

    @Override
    public void setFocus() {
        if (log != null && !log.isDisposed()) {
            log.setFocus();
        }
    }

    /** Дописывает блок в журнал, открывая вкладку при необходимости. */
    public static void appendResult(String title, String text) {
        Display.getDefault().asyncExec(() -> {
            IViewPart part = showView();
            if (part instanceof AiChatView) {
                ((AiChatView) part).append(title, text);
            }
        });
    }

    private static IViewPart showView() {
        if (PlatformUI.getWorkbench().getActiveWorkbenchWindow() == null) {
            return null;
        }
        IWorkbenchPage page =
            PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
        if (page == null) {
            return null;
        }
        try {
            return page.showView(ID);
        } catch (PartInitException e) {
            return null;
        }
    }

    private void append(String title, String text) {
        if (log == null || log.isDisposed()) {
            return;
        }
        log.append("\n=== " + title + " ===\n" + text + "\n");
        refreshStatus();
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ui/AiChatView.java
git commit -m "feat(ui): вкладка журнала с индикатором состояния политики"
```

## Задача 6.5: общий обработчик сценариев

**Файлы:** заменить `src\main\java\ru\dbtools\dbeaver\ai\handlers\ExplainQueryHandler.java`
на `src\main\java\ru\dbtools\dbeaver\ai\handlers\AiTaskHandler.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.window.Window;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.ctx.SchemaContextBuilder;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.AiException;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.ui.AiChatView;
import com.dbtools.dbeaver.ai.ui.ContextPreviewDialog;

/**
 * Общий сценарий: контекст -> предпросмотр -> запрос -> ответ в журнал.
 * SQL никогда не выполняется: у плагина нет доступа к Statement.
 */
public abstract class AiTaskHandler extends AbstractHandler {

    protected abstract PromptFactory.Task task();

    protected abstract String title();

    /** Для генерации текст из редактора — это описание задачи, а не SQL. */
    protected boolean textIsInstruction() {
        return false;
    }

    @Override
    public Object execute(ExecutionEvent event) {
        AiService service = AiService.getInstance();
        AiPolicy policy = service.getPolicy();
        if (!policy.isEnabled()) {
            DBWorkbench.getPlatformUI().showError("AI недоступен", policy.getProblem());
            return null;
        }

        IEditorPart editor = HandlerUtil.getActiveEditor(event);
        EditorContext snapshot = EditorContext.from(editor);
        String text = snapshot.getSql();
        if (text == null || text.isBlank()) {
            DBWorkbench.getPlatformUI().showError("AI",
                "Не удалось получить текст из редактора. Выделите фрагмент или откройте SQL-редактор.");
            return null;
        }

        String prepared = (textIsInstruction() || !policy.isMaskLiterals())
            ? text : SqlRedactor.mask(text);
        String schema = SchemaContextBuilder.buildSchemaText(snapshot,
            policy.getMaxContextChars());
        String prompt = textIsInstruction()
            ? PromptFactory.build(task(), schema, null, prepared)
            : PromptFactory.build(task(), schema, prepared, null);

        ContextPreviewDialog preview = new ContextPreviewDialog(
            HandlerUtil.getActiveShell(event), policy.getEndpoint(), prompt);
        if (preview.open() != Window.OK) {
            return null;
        }

        String connection = snapshot.getConnectionName();
        AiClient client = service.getClient();
        Job job = new Job("AI: " + title()) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    AiChatView.appendResult(title(), client.complete(connection, prompt));
                } catch (AiException e) {
                    AiChatView.appendResult("Ошибка: " + title(), e.getMessage());
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
        return null;
    }
}
```

**Шаг 2:** коммит

```powershell
git add -A src/main/java/ru/dbtools/dbeaver/ai/handlers
git commit -m "feat(handlers): общий сценарий AI-задачи с предпросмотром и асинхронным запросом"
```

## Задача 6.6: три конкретных сценария

**Файлы:**
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\handlers\ExplainQueryHandler.java`
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\handlers\GenerateSqlHandler.java`
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\handlers\FixQueryHandler.java`

**Шаг 1:** три класса

```java
package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class ExplainQueryHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.EXPLAIN;
    }

    @Override
    protected String title() {
        return "Объяснение запроса";
    }
}
```

```java
package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class GenerateSqlHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.GENERATE;
    }

    @Override
    protected String title() {
        return "Генерация SQL";
    }

    @Override
    protected boolean textIsInstruction() {
        return true;
    }
}
```

```java
package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class FixQueryHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.FIX;
    }

    @Override
    protected String title() {
        return "Исправление запроса";
    }
}
```

**Шаг 2:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/handlers
git commit -m "feat(handlers): объяснить / сгенерировать / исправить"
```

## Задача 6.7: регистрация трёх команд в `plugin.xml`

**Файлы:** заменить `src\main\resources\plugin.xml`

**Шаг 1:** код

```xml
<?xml version="1.0" encoding="UTF-8"?>
<?eclipse version="3.4"?>
<plugin>

   <extension point="org.eclipse.ui.views">
      <view id="com.dbtools.dbeaver.ai.view.chat"
            name="AI Assistant"
            class="com.dbtools.dbeaver.ai.ui.AiChatView"
            restorable="true"/>
   </extension>

   <extension point="org.eclipse.ui.commands">
      <command id="com.dbtools.dbeaver.ai.cmd.explain" name="AI: объяснить запрос"/>
      <command id="com.dbtools.dbeaver.ai.cmd.generate" name="AI: сгенерировать SQL"/>
      <command id="com.dbtools.dbeaver.ai.cmd.fix" name="AI: исправить запрос"/>
   </extension>

   <extension point="org.eclipse.ui.handlers">
      <handler commandId="com.dbtools.dbeaver.ai.cmd.explain"
               class="com.dbtools.dbeaver.ai.handlers.ExplainQueryHandler"/>
      <handler commandId="com.dbtools.dbeaver.ai.cmd.generate"
               class="com.dbtools.dbeaver.ai.handlers.GenerateSqlHandler"/>
      <handler commandId="com.dbtools.dbeaver.ai.cmd.fix"
               class="com.dbtools.dbeaver.ai.handlers.FixQueryHandler"/>
   </extension>

   <extension point="org.eclipse.ui.menus">

      <menuContribution locationURI="popup:org.eclipse.ui.popup.any?after=additions">
         <command commandId="com.dbtools.dbeaver.ai.cmd.explain"
                  label="AI: объяснить запрос" style="push">
            <visibleWhen checkEnabled="false">
               <with variable="activeEditor">
                  <instanceof value="org.jkiss.dbeaver.ui.editors.sql.SQLEditor"/>
               </with>
            </visibleWhen>
         </command>
         <command commandId="com.dbtools.dbeaver.ai.cmd.generate"
                  label="AI: сгенерировать SQL по описанию" style="push">
            <visibleWhen checkEnabled="false">
               <with variable="activeEditor">
                  <instanceof value="org.jkiss.dbeaver.ui.editors.sql.SQLEditor"/>
               </with>
            </visibleWhen>
         </command>
         <command commandId="com.dbtools.dbeaver.ai.cmd.fix"
                  label="AI: исправить запрос" style="push">
            <visibleWhen checkEnabled="false">
               <with variable="activeEditor">
                  <instanceof value="org.jkiss.dbeaver.ui.editors.sql.SQLEditor"/>
               </with>
            </visibleWhen>
         </command>
      </menuContribution>

      <menuContribution locationURI="menu:window?after=additions">
         <command commandId="org.eclipse.ui.views.showView"
                  label="AI Assistant"
                  style="push">
            <parameter name="org.eclipse.ui.views.showView.viewId"
                       value="com.dbtools.dbeaver.ai.view.chat"/>
         </command>
      </menuContribution>

   </extension>

</plugin>
```

**Шаг 2:** собрать, установить, перезапустить, проверить

```powershell
.\build.ps1; .\install.ps1
```

Ожидаемо: в контекстном меню SQL-редактора три пункта `AI: …`, в `Window` — пункт `AI Assistant`.

**Шаг 3:** коммит

```powershell
git add src/main/resources/plugin.xml
git commit -m "feat(ui): три команды в контекстном меню SQL-редактора и пункт Window"
```

## Задача 6.8: сквозной smoke-тест на реальном шлюзе

**Предусловие:** администратор положил `ai-policy.properties` в
`C:\ProgramData\DBTools\dbeaver-ai\` и шлюз отвечает по указанному endpoint.

**Шаг 1:** открыть в DBeaver SQL-редактор на рабочей базе, ввести запрос:

```sql
SELECT TOP 10 * FROM sys.objects WHERE name = 'test'
```

**Шаг 2:** `ПКМ → AI: объяснить запрос`.

Ожидаемо:
1. открылся диалог предпросмотра, в тексте видно `### Схема базы` и `WHERE name = ''`
   (литерал замаскирован);
2. после «Отправить» появилась вкладка `AI Assistant` с объяснением;
3. в `C:\ProgramData\DBTools\dbeaver-ai\audit.log` появилась строка:
   `2026-…Z<TAB><user><TAB><соединение><TAB>chat<TAB><символы><TAB><16 hex><TAB>200<TAB><ms>`;
4. в `audit.log` **нет** текста запроса и ответа.

**Шаг 3:** негативные проверки (обязательны для приёмки)

| Проверка | Как | Ожидаемо |
|---|---|---|
| Нет политики | переименовать `ai-policy.properties`, нажать «Перечитать политику» | вкладка показывает «AI отключён: …», запрос не уходит |
| Чужой host | в политике указать `ai.evil.local`, а в `ai.allowed.hosts` — `ai.corp.local` | статус «AI отключён: host … отсутствует в ai.allowed.hosts» |
| http вместо https | `ai.endpoint=http://…` | статус «должен быть https» |
| Большой контекст | открыть запрос на схеме с 5000 таблиц | ответ «превышает лимит политики», сеть не тронута |
| Отмена предпросмотра | закрыть диалог | запроса нет, в `audit.log` новой строки нет |

**Шаг 4:** коммит (если правили код по результатам)

```powershell
git add -A; git commit -m "test: результаты сквозного smoke-теста"
```

---

# Фаза 7 — секреты и настройки (0,5 дня)

Нужна только если шлюз требует ключ от клиента. Если ключ держит шлюз — эту фазу можно пропустить,
и это лучший вариант для ИБ.

## Задача 7.1: ключ только в хранилище ОС

**Файлы:** создать `src\main\java\ru\dbtools\dbeaver\ai\SecretStore.java`

**Шаг 1:** код

```java
package com.dbtools.dbeaver.ai;

import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.secret.DBSSecretController;

/**
 * Ключ LLM хранится только в защищённом хранилище ОС (через DBeaver).
 * В файлах настроек, логах и jar ключа нет и быть не может.
 */
public final class SecretStore {

    public static final String KEY = "com.dbtools.dbeaver.ai/api-key";

    private SecretStore() {
    }

    public static String getApiKey() {
        try {
            DBSSecretController controller = DBSSecretController.getGlobalSecretController();
            if (controller == null) {
                return null;
            }
            String value = controller.getPrivateSecretValue(KEY);
            return (value == null || value.isBlank()) ? null : value;
        } catch (DBException | RuntimeException e) {
            return null;
        }
    }

    public static void setApiKey(String value) throws DBException {
        DBSSecretController controller = DBSSecretController.getGlobalSecretController();
        if (controller == null) {
            throw new DBException("Хранилище секретов DBeaver недоступно");
        }
        controller.setPrivateSecretValue(KEY, value);
        controller.flushChanges();
    }
}
```

**Шаг 2:** подключить в `AiService`

```java
        Supplier<String> token = SecretStore::getApiKey;
```

**Шаг 3:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/SecretStore.java src/main/java/ru/dbtools/dbeaver/ai/AiService.java
git commit -m "feat: ключ LLM только в защищённом хранилище ОС"
```

## Задача 7.2: ввод ключа из UI

**Файлы:**
- Создать: `src\main\java\ru\dbtools\dbeaver\ai\ui\ApiKeyDialog.java`
- Изменить: `src\main\java\ru\dbtools\dbeaver\ai\ui\AiChatView.java`

**Шаг 1:** `ApiKeyDialog.java`

```java
package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Ввод ключа с маскированием. Значение не показывается и не логируется. */
public final class ApiKeyDialog extends Dialog {

    private Text field;

    public ApiKeyDialog(Shell parentShell) {
        super(parentShell);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: ключ API");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label hint = new Label(area, SWT.WRAP);
        hint.setText("Ключ сохраняется в защищённом хранилище ОС.\n"
            + "В файлы настроек и логи он не попадает.");

        field = new Text(area, SWT.BORDER | SWT.PASSWORD);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = 420;
        field.setLayoutData(data);
        return area;
    }

    public String getValue() {
        return field == null ? "" : field.getText();
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Сохранить", true);
        createButton(parent, IDialogConstants.CANCEL_ID,
            IDialogConstants.CANCEL_LABEL, false);
    }
}
```

**Шаг 2:** в `AiChatView.createPartControl` добавить кнопку рядом с «Перечитать политику»

```java
        Button apiKey = new Button(parent, SWT.PUSH);
        apiKey.setText("Задать ключ API");
        apiKey.addListener(SWT.Selection, event -> {
            ApiKeyDialog dialog = new ApiKeyDialog(getSite().getShell());
            if (dialog.open() != Window.OK) {
                return;
            }
            try {
                SecretStore.setApiKey(dialog.getValue());
            } catch (Exception e) {
                DBWorkbench.getPlatformUI().showError("AI", "Не удалось сохранить ключ: "
                    + e.getMessage());
            }
        });
```

импорты:

```java
import org.eclipse.jface.window.Window;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.SecretStore;
```

**Шаг 3:** собрать и проверить, что ключ не попал в артефакт

```powershell
.\build.ps1
Select-String -Path .\dist\com.dbtools.dbeaver.ai_1.0.0.jar -Pattern 'sk-' -Encoding utf8
```

Ожидаемо: пусто (поиск по бинарнику; при наличии ключа строка нашлась бы).

**Шаг 4:** коммит

```powershell
git add src/main/java/ru/dbtools/dbeaver/ai/ui
git commit -m "feat(ui): ввод ключа API с маскированием, хранение в keyring"
```

---

# Фаза 8 — упаковка и передача в ИБ (1 день)

## Задача 8.1: скрипт релизной сборки

**Файлы:** создать `package.ps1`

**Шаг 1:** код

```powershell
param(
    [string]$DbeaverHome = 'C:\Program Files\DBeaver',
    [string]$Version = '1.0.0'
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
    "  org.jkiss.dbeaver.ui.editors.sql, org.eclipse.ui, org.eclipse.ui.editors,",
    "  org.eclipse.core.runtime, org.eclipse.core.expressions, org.eclipse.jface.text",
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
```

**Шаг 2:** прогон

```powershell
.\package.ps1
```

Ожидаемо: `PACKAGE OK: dist\dbeaver-ai-1.0.0.zip` и строка `SHA-256: <64 hex>`.

**Шаг 3:** коммит

```powershell
git add package.ps1; git commit -m "build: релизная сборка с SBOM, sha256 и zip-комплектом"
```

## Задача 8.2: инструкция по установке

**Файлы:** создать `INSTALL.md`

**Шаг 1:** содержимое

````markdown
# AI Assistant для DBeaver — установка и эксплуатация

Требования: DBeaver CE 25.0.4. Собирать ничего не нужно — используется готовый jar.

## 1. Системная установка (нужны права администратора)

```powershell
New-Item -ItemType Directory -Force 'C:\Program Files\DBeaver\dropins'
Copy-Item .\com.dbtools.dbeaver.ai_1.0.0.jar 'C:\Program Files\DBeaver\dropins\'
Get-FileHash 'C:\Program Files\DBeaver\dropins\com.dbtools.dbeaver.ai_1.0.0.jar' -Algorithm SHA256
# сверить с файлом .sha256 из комплекта
```

Перезапустить DBeaver.

## 2. Портативная установка (без прав администратора)

1. Распаковать ZIP-дистрибутив DBeaver в `%LOCALAPPDATA%\DBeaverCE`.
2. `New-Item -ItemType Directory -Force "$env:LOCALAPPDATA\DBeaverCE\dropins"`.
3. Скопировать jar туда и запускать `%LOCALAPPDATA%\DBeaverCE\dbeaver.exe`.

## 3. Политика (задаёт администратор)

Файл `ai-policy.properties` в `C:\ProgramData\DBTools\dbeaver-ai\`,
доступ на чтение — всем, на запись — только администраторам.

Либо явный путь в `C:\Program Files\DBeaver\dbeaver.ini`:

```
-Ddbeaver.ai.policy=C:\ProgramData\DBTools\dbeaver-ai\ai-policy.properties
```

Ограничения, которые обеспечивает плагин:

- `ai.endpoint` только `https`;
- host обязан быть в `ai.allowed.hosts`;
- `ai.mask.literals=true` — значения в SQL заменяются до отправки;
- `ai.allow.data.samples=false` — строки таблиц не отправляются;
- превышение `ai.max.payload.bytes` — отказ без обращения к сети.

## 4. Проверка после установки

1. `Window → Show View → Other… → Other → AI Assistant` — вкладка открылась.
2. Статус: `Готово. Модель: … | сервер: … | маскирование: вкл`.
3. В SQL-редакторе `ПКМ` → три пункта `AI: …`.
4. `ПКМ → AI: объяснить запрос` → предпросмотр → «Отправить» → ответ во вкладке.
5. В `audit.log` появилась строка о запросе.

Если вкладки нет — искать в `%APPDATA%\DBeaverData\workspace6\.metadata\.log`
строку `Could not resolve module: com.dbtools.dbeaver.ai`.

## 5. Удаление

Удалить jar из `dropins`, перезапустить DBeaver. Остаются только `audit.log`
и запись в хранилище секретов ОС (её можно удалить в DBeaver: Window → Preferences → Security).

## 6. Обновление

1. Закрыть DBeaver. 2. Заменить jar. 3. Повторить раздел 4.

При мажорном обновлении DBeaver — сначала `.\run-tests.ps1`, затем раздел 4:
внутренний API `org.jkiss.dbeaver.*` между мажорами не гарантирован.
````

**Шаг 2:** коммит

```powershell
git add INSTALL.md; git commit -m "docs: инструкция по установке, политике и удалению"
```

## Задача 8.3: чек-лист приёмки

**Файлы:** создать `plans/acceptance.md`

**Шаг 1:** шаблон (заполняется по факту прогона)

```markdown
# Приёмка версии 1.0.0

| # | Критерий | Проверка | Статус |
|---|---|---|---|
| 1 | Нет сторонних библиотек | `jar tf` — только `ru/dbtools/**` | |
| 2 | Плагин не выполняет SQL | поиск `Statement`/`execute` в `src/main` | |
| 3 | Без политики нет сети | переименовать файл политики | |
| 4 | http и чужой host отвергаются | правка политики | |
| 5 | Литералы маскируются | предпросмотр payload | |
| 6 | Данные строк не отправляются | предпросмотр payload | |
| 7 | Ключ не в файлах и не в jar | `Select-String` по jar и настройкам | |
| 8 | Аудит без содержимого | просмотр `audit.log` | |
| 9 | Таймаут и ретраи работают | остановить шлюз | |
| 10 | Установка/удаление по инструкции | чистая машина | |
| 11 | Тесты зелёные | `.\run-tests.ps1` → `failed: 0` | |
```

**Шаг 2:** коммит

```powershell
git add plans/acceptance.md; git commit -m "docs: чек-лист приёмки версии 1.0.0"
```

---

# Фаза 9 — резервные варианты (по необходимости)

Нужны, если `dropins` запрещён политикой или нужен результат «за дни».

## Вариант A: MCP-сервер как прототип (2–3 дня)

Локальный процесс по stdio, без сетевого периметра, инструменты:
`get_schema(connection)`, `run_readonly_query(sql)` с проверкой `SqlGuard` и `SET TRANSACTION READ ONLY`.
Используется из Cline/VS Code. Плюс: ИБ любит отсутствие портов. Минус: это не плагин DBeaver.
Ценность: показать эффект и выбить ресурс на плагин.

## Вариант B: расширение VS Code (3–5 дней)

`package.json` с `contributes.commands` + webview для чата; БД — через публичный API расширения
MSSQL (пул соединений уже есть, креды не храним); HTTP — `fetch` к тому же шлюзу.
Устанавливается как `.vsix` без прав администратора. Минус: у пользователя должен быть VS Code.

## Вариант C: если политика запрещает любой клиентский код

Тогда правильный ответ — не плагин, а корпоративный веб-инструмент на стороне шлюза
(запрос уходит с сервера, у пользователя только браузер). Это уже не задача одного разработчика.

---

# Сводка: что должно быть на выходе

| Артефакт | Проверка |
|---|---|
| `dist/com.dbtools.dbeaver.ai_1.0.0.jar` | `jar tf` — только наши классы и ресурсы |
| `dist/SBOM.txt` | «сторонние библиотеки отсутствуют» |
| `dist/*.sha256` | совпадает с `Get-FileHash` |
| `dist/dbeaver-ai-1.0.0.zip` | комплект: jar, хеш, SBOM, образец политики, INSTALL.md |
| `plans/acceptance.md` | все 11 пунктов закрыты |
| `plans/appendix-a-security-checklist.md` | контроли C-01…C-12 с доказательствами |

**Порядок исполнения строго по фазам 0→8.** Фазы 3–5 не начинать раньше фазы 2:
без fail-closed и маскирования работающий клиент уже опасен.


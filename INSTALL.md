# AI Assistant для DBeaver — установка и эксплуатация

Требования: DBeaver CE 25.0.4. Собирать ничего не нужно — используется готовый jar.

## 1. Как ставится плагин (важно)

В DBeaver 25.0.4, установленном инсталлятором, **`dropins` не работает**: бандл
`org.eclipse.equinox.p2.reconciler.dropins` присутствует, но не стартует
(`configuration\org.eclipse.equinox.simpleconfigurator\bundles.info` → `...,4,false`).
Поэтому `install.ps1` определяет механизм сам:

| Условие | Что делает установщик |
|---|---|
| `p2.reconciler.dropins` стартует | копирует jar в `dropins\` |
| не стартует (наш случай) | копирует jar в `plugins\` + добавляет строку в `bundles.info` |

Второй режим требует прав администратора и правки `bundles.info` (бэкап создаётся
автоматически как `bundles.info.bak`).

## 2. Установка (нужны права администратора)

```powershell
# из каталога проекта, PowerShell от администратора
.\install.ps1
```

Ожидаемо:
```
BACKUP: C:\Program Files\DBeaver\configuration\org.eclipse.equinox.simpleconfigurator\bundles.info.bak
bundles.info: com.dbtools.dbeaver.ai,1.0.0,plugins/com.dbtools.dbeaver.ai_1.0.0.jar,4,true
INSTALLED (plugins + bundles.info): C:\Program Files\DBeaver
Первый запуск после установки: dbeaver.exe -clean
```

**Первый запуск — обязательно с `-clean`**, иначе DBeaver использует кэш состояния
фреймворка и не увидит новый бандл:

```powershell
& 'C:\Program Files\DBeaver\dbeaver.exe' -clean
```

Флаги установщика:

| Флаг | Смысл |
|---|---|
| `-Lazy` | записать `started=false` (бандл стартует только при открытии вкладки; тогда строка в `.log` не пишется) |
| `-BundlesInfo` | принудительно использовать `plugins\` + `bundles.info` |
| `-Portable` | ставить в `%LOCALAPPDATA%\DBeaverCE` (без прав администратора) |

## 3. Портативная установка (без прав администратора)

1. Распаковать ZIP-дистрибутив DBeaver в `%LOCALAPPDATA%\DBeaverCE`
   (или скопировать существующую установку: `robocopy "C:\Program Files\DBeaver" "$env:LOCALAPPDATA\DBeaverCE" /E`).
2. `.\install.ps1 -Portable`
3. Запустить `%LOCALAPPDATA%\DBeaverCE\dbeaver.exe -clean`.

## 4. Политика (задаёт администратор)

Файл `ai-policy.properties` в одном из мест (проверяются по порядку):

1. путь из системного свойства `-Ddbeaver.ai.policy=...` (в `dbeaver.ini`);
2. `%DBS_AI_POLICY%` (переменная окружения);
3. `C:\ProgramData\DBTools\dbeaver-ai\ai-policy.properties`;
4. `%APPDATA%\DBTools\dbeaver-ai\ai-policy.properties`.

Каталог `ProgramData` — только на чтение для пользователей, на запись — администраторы.

Ограничения, которые обеспечивает плагин:

- `ai.endpoint` только `https`;
- host обязан быть в `ai.allowed.hosts`;
- `ai.mask.literals=true` — значения в SQL заменяются до отправки;
- `ai.allow.data.samples=false` — строки таблиц не отправляются;
- превышение `ai.max.payload.bytes` — отказ без обращения к сети;
- нет файла политики — **ни одного сетевого запроса** (fail-closed).

## 5. Проверка после установки

1. Посмотреть лог — там сразу видно, загрузился ли плагин и нашлась ли политика:

```powershell
Select-String -Path "$env:APPDATA\DBeaverData\workspace6\.metadata\.log" `
  -Pattern 'com.dbtools.dbeaver.ai' -Context 0,1 | Select-Object -Last 4
```

Ожидаемо одна из строк:

```
!MESSAGE AI Assistant запущен: модель gpt-oss-120b, endpoint https://ai.corp.local/...
!MESSAGE AI Assistant в режиме fail-closed: Файл политики не найден. ...
```

2. `Window → Show View → Other… → Other → AI Assistant` — вкладка открылась.
3. Статус во вкладке: `Готово. Модель: … | сервер: … | маскирование: вкл`
   или `AI отключён: …`.
4. В SQL-редакторе `ПКМ` → три пункта `AI: …`.
5. `ПКМ → AI: объяснить запрос` → предпросмотр → «Отправить» → ответ во вкладке.
6. В `audit.log` появилась строка о запросе (без текста запроса и ответа).

Если вкладки нет — искать в логе строки `Could not resolve module: com.dbtools.dbeaver.ai`.

## 6. Удаление

```powershell
# нужны права администратора
Remove-Item 'C:\Program Files\DBeaver\plugins\com.dbtools.dbeaver.ai_1.0.0.jar'
Copy-Item 'C:\Program Files\DBeaver\configuration\org.eclipse.equinox.simpleconfigurator\bundles.info.bak' `
          'C:\Program Files\DBeaver\configuration\org.eclipse.equinox.simpleconfigurator\bundles.info' -Force
```

Либо вручную удалить строку `com.dbtools.dbeaver.ai,...` из `bundles.info` и файл из `plugins\`.
Остаются только `audit.log` и запись ключа в хранилище секретов ОС.

## 7. Обновление

1. Закрыть DBeaver.
2. `.\build.ps1` → `.\install.ps1` (перезапишет jar и строку в `bundles.info`).
3. Запустить с `-clean`, проверить раздел 5.

При мажорном обновлении DBeaver — сначала `.\run-tests.ps1` и `.\tools\check-bundle.ps1`,
затем раздел 5: внутренний API `org.jkiss.dbeaver.*` между мажорами не гарантирован.

## 8. Сборка из исходников

```powershell
.\tools\check-env.ps1     # проверка JDK и DBeaver
.\build.ps1               # сборка dist\com.dbtools.dbeaver.ai_1.0.0.jar
.\run-tests.ps1           # тесты: ожидается "failed: 0"
.\tools\check-bundle.ps1  # резолв OSGi: все импорты покрыты Require-Bundle
.\install.ps1             # установка (нужен администратор)
.\package.ps1             # релизный комплект: jar + sha256 + SBOM + zip
```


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

## 4. Настройки: адрес API и модель задаёт сам пользователь

`Window → Preferences → AI Assistant` (или кнопка «Настройки» во вкладке AI Assistant).

| Поле | Что задаёт |
|---|---|
| Адрес API | **base_url** — достаточно `https://plusvibeapi.com/v1`, плагин сам допишет `/chat/completions` |
| Модель | имя модели, которое принимает ваш шлюз (например `gpt-5.6-luna`) |
| Ключ API | маскированное поле + «показать» + «Вставить из буфера»; хранится **только** в защищённом хранилище ОС |
| Таймаут | мс, по умолчанию 120000 |
| Глубина истории чата | сколько последних сообщений отправлять |
| Маскировать значения | литералы → `''`, длинные числа → `?` |
| Отправлять схему | имена таблиц и колонок; **строки данных не отправляются никогда** |
| Разрешить http для localhost | только для локальной проверки |
| Системный промпт | инструкция модели |
| Источник обновлений | папка с `latest.json` (кнопка «Выбрать папку...») |
| Удалить сохранённый ключ | стирает ключ из хранилища ОС |
| Проверить подключение | один тестовый запрос к модели с текущими настройками |

Настройки (без ключа!) хранятся в `%APPDATA%\DBTools\dbeaver-ai\settings.properties` —
обычный текстовый файл, читаемый для проверки.

> При ручной правке файла указывайте пути через `/` или `\\`:
> `Properties.load()` трактует одиночный `\` как escape-символ и съедает его.
> Через интерфейс (кнопка «Выбрать папку...») такой проблемы нет.

Проверки безопасности остаются обязательными при любых значениях:
`https` (кроме явно разрешённого loopback), host из allowlist, лимит размера запроса.

## 5. Файл политики (необязательно, для администратора)

Если нужно централизованно зафиксировать настройки, администратор кладёт
`ai-policy.properties` в `C:\ProgramData\DBTools\dbeaver-ai\`.
Ключ `ai.lock.settings=true` запрещает менять поля в Preferences —
тогда действуют значения из файла.

Приоритет: заблокированный файл политики > настройки пользователя > файл политики.

Пути поиска файла политики (по порядку): `-Ddbeaver.ai.policy=...`, `%DBS_AI_POLICY%`,
`C:\ProgramData\DBTools\dbeaver-ai\ai-policy.properties`,
`%APPDATA%\DBTools\dbeaver-ai\ai-policy.properties`.

## 6. Что умеет вкладка AI Assistant

| Действие | Как |
|---|---|
| Свободный чат | ввести любой вопрос в поле снизу, `Ctrl+Enter` или «Спросить» |
| Приложить выделенный код | галочка «выделенный код» (берётся выделение в SQL-редакторе) |
| Приложить схему | галочка «схема (имена таблиц)» — только имена и типы, без данных |
| Новый диалог | кнопка «Новый диалог» (история очищается) |
| Настройки | кнопка «Настройки» или `Window → Preferences → AI Assistant` |
| Проверить обновления | кнопка «Проверить обновления» (читает `latest.json` из заданной папки) |

Если вместе с вопросом уходит код или схема, сначала открывается окно
«AI: что будет отправлено» — можно прочитать и отменить.

## 7. Правка выделенного фрагмента («до/после»)

1. Выделите в SQL-редакторе фрагмент, который хотите изменить.
2. `ПКМ → AI: изменить выделенный фрагмент...`
3. Напишите задание: «добавь фильтр по дате», «перепиши через JOIN» и т.п.
4. Проверьте текст запроса в окне предпросмотра → «Отправить».
5. Откроется окно **«до/после»**: зелёные строки появятся, красные исчезнут.
6. «Применить» — фрагмент в редакторе заменяется (и выделяется). «Отмена» — ничего не меняется.

Запрос при этом **не выполняется**: плагин только меняет текст в редакторе.

## 8. Обновления для команды (сетевой диск или облако)

Публикация (тот, кто выпускает версию):

```powershell
.\tools\publish.ps1 -Feed "\\server\share\dbeaver-ai" -Version 1.2.0 -Notes "что нового"
```

Публикуется: `latest.json`, `1.2.0\com.dbtools.dbeaver.ai_1.2.0.jar` и `.sha256`.
Перед публикацией автоматически прогоняются сборка, тесты и проверка резолва OSGi.

Обновление (любой разработчик):

```powershell
.\tools\update.ps1 -Feed "\\server\share\dbeaver-ai"
```

Скрипт: сравнит версии, сверит SHA-256, остановит DBeaver, заменит jar и строку
в `bundles.info`, удалит старую версию. Затем запустить DBeaver с `-clean`.

Если сетевой диск синхронизируется локально (Яндекс.Диск, OneDrive), укажите
локальный путь — разницы нет.

Проверка из плагина: поле «Источник обновлений» в Preferences + кнопка
«Проверить обновления» во вкладке (плагин только сообщает о новой версии;
скачивание — задачей `update.ps1`, т.к. заменить загруженный бандл на ходу нельзя).

## 9. Проверка после установки

1. Лог — видно версию, модель, источник настроек:

```powershell
Select-String -Path "$env:APPDATA\DBeaverData\workspace6\.metadata\.log" `
  -Pattern 'com.dbtools.dbeaver.ai' -Context 0,1 | Select-Object -Last 4
```

Ожидаемо:

```
!MESSAGE AI Assistant 1.1.0 запущен: модель mock-model, endpoint https://... | источник: настройки пользователя | схема: да
!MESSAGE AI Assistant 1.1.0 в режиме fail-closed: ... (если адрес/модель не заданы)
```

2. `Window → Show View → Other… → Other → AI Assistant` — вкладка открылась.
3. В SQL-редакторе `ПКМ` → четыре пункта `AI: …`.
4. `ПКМ → AI: объяснить запрос` → предпросмотр → «Отправить» → ответ во вкладке.
5. В `audit.log` появилась строка о запросе (без текста запроса и ответа).

Если вкладки нет — искать в логе строки `Could not resolve module: com.dbtools.dbeaver.ai`.

## 10. Удаление

```powershell
# нужны права администратора
Remove-Item 'C:\Program Files\DBeaver\plugins\com.dbtools.dbeaver.ai_1.1.0.jar'
Copy-Item 'C:\Program Files\DBeaver\configuration\org.eclipse.equinox.simpleconfigurator\bundles.info.bak' `
          'C:\Program Files\DBeaver\configuration\org.eclipse.equinox.simpleconfigurator\bundles.info' -Force
```

Либо вручную удалить строку `com.dbtools.dbeaver.ai,...` из `bundles.info` и файл из `plugins\`.
Остаются только `audit.log`, `settings.properties` и запись ключа в хранилище секретов ОС.

## 11. Обновление вручную (без сетевой папки)

1. Закрыть DBeaver.
2. `.\build.ps1` → `.\install.ps1` (перезапишет jar, удалит старую версию, обновит `bundles.info`).
3. Запустить с `-clean`, проверить раздел 9.

При мажорном обновлении DBeaver — сначала `.\run-tests.ps1` и `.\tools\check-bundle.ps1`,
затем раздел 9: внутренний API `org.jkiss.dbeaver.*` между мажорами не гарантирован.

## 12. Сборка из исходников

```powershell
.\tools\check-env.ps1          # проверка JDK и DBeaver
.\build.ps1                    # сборка dist\com.dbtools.dbeaver.ai_1.1.0.jar
.\run-tests.ps1                # тесты: ожидается "failed: 0"
.\tools\check-bundle.ps1       # резолв OSGi: все импорты покрыты Require-Bundle
.\tools\check-no-data-access.ps1  # доказательство: нет доступа к данным БД
.\install.ps1                  # установка (нужен администратор)
.\tools\publish.ps1 -Feed ...  # публикация для команды
.\tools\update.ps1  -Feed ...  # обновление из папки
.\package.ps1                  # релизный комплект: jar + sha256 + SBOM + zip
```



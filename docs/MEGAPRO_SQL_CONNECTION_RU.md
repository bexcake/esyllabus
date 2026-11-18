# Подключение к рабочей MegaPro

## Первичная проверка 18.09.2026

Через открытый пользователем RDP-сеанс `10.1.18.14`, в существующем подключении
SQL Server Management Studio, выполнены только SELECT. Настройки SQL Server,
учётные записи, права и данные MegaPro не изменялись.

- SQL Server: `AITU-MEGAPRO`, экземпляр по умолчанию, TCP `10.1.18.14:1433`.
- SSMS использует Windows-учётную запись `AITU-MEGAPRO\Megapro` с ролью sysadmin.
- Смешанный режим аутентификации разрешён; среди SQL-логинов найден только `sa`.
- Базы `books`, `mega`, `PPSITBD`, `studworks` находятся ONLINE.
- Проверенный библиографический каталог — `books.dbo.DOC` + `books.dbo.DOCREF`.
- Полная проверка JOIN: **3223 строки, 3223 уникальных DOC_ID, 0 пустых TITLE,
  0 пустых ITEM, 0 неверных трёхзначных заголовков MARC-полей**.
- Полные карточки находятся в `DOC.ITEM`, тип `nvarchar(max)`, поля разделены
  U+001E, подполя U+001F. `DOCREF.TITLE` содержит резервное название.
- Режим совместимости базы `books` — **100**. Изменять его для eSyllabus не нужно.
- Пользователь проверил маршрут `10.1.18.32 → 10.1.18.14` и TCP из `esyllabus-app`:
  обе проверки завершились кодом `0`. Это подтверждает сеть, но не SQL-аутентификацию.

## Доступ создан пользователем

Позднее 18.09.2026 пользователь создал SQL-логин `esyllabus_reader`, выполнил
`scripts/megapro/create-reader-view.sql` и проверил вход в отдельном подключении
SSMS. На присланном скриншоте результат `ORIGINAL_LOGIN()` — `esyllabus_reader`,
а `COUNT_BIG(*) FROM books.dbo.esyllabus_books` — **3223**.
Это подтверждает вход сервисного логина и чтение представления через SSMS.
Повторно создавать логин или представление не нужно. Подключение JDBC из
контейнера приложения и импорт в eSyllabus ещё предстоит проверить.

## Обновление backend установлено пользователем

В присланном журнале установки от 18.09.2026 подтверждены проверка SHA-256
`esyllabus-megapro-native-20260918.zip`, резервные копии, сборка и успешное
завершение установщика. Резервная копия:
`/root/esyllabus-backups/release-20260918T115236Z-3557638`.
Установщик сохранил PostgreSQL и прежний `.env`. Этот журнал сам по себе
не подтверждает, что SQL-пароль внесён в приложение или что импорт выполнен.

## Что подготовлено в backend

JDBC-reader принимает прежние канонические колонки либо `external_id`, `marc_record`
и необязательный `fallback_title`. MARC разбирается в Java; SQL использует обычный
SELECT и JOIN, совместимые с текущей базой. Запрос: `scripts/megapro/books-catalog.sql`.

Читаются: 245$a/$b — название, 100/110/111/700/710/711$a — авторы/организации,
020$a или 022$a — ISBN/ISSN, 264 с индикатором публикации либо 260$c — дата,
041$a либо 008/35–37 — язык, 245$h — обозначение материала, 856$u — HTTP(S)-ссылка,
650$a/653$a — предметные метки. Явные канонические колонки имеют приоритет.
Сопоставление сверено с [MARC Library of Congress](https://wwws.loc.gov/marc/umb/um01to06.html)
и [описанием поля языка 041](https://www.loc.gov/marc/bibliographic/bd041.html).

Собственные поля MegaPro 952 не считаются дисциплинами DU. Отсутствующий язык
не угадывается по названию или меткам. В одной просмотренной карточке `eng`
находится внутри 653$a: он остаётся предметной меткой, а язык будет пустым.
Точное соответствие книг дисциплинам DU требует отдельного источника соответствий.

Некорректная MARC-запись, отсутствие стабильного ID или названия прерывает загрузку
до изменения кэша. При ошибке чтения, пустой или слишком большой выгрузке предыдущий
каталог сохраняется. Демонстрационные книги в production отключены.

## Создание доступа (уже выполнено пользователем)

Пошаговое создание логина через SSMS и проверка входа описаны в
[отдельной инструкции](MEGAPRO_CREATE_SQL_LOGIN_RU.md).

Для нового развёртывания администратору нужно создать SQL login **esyllabus_reader** с паролем для сервиса,
без серверных/базовых административных ролей, затем проверить и выполнить
`scripts/megapro/create-reader-view.sql`. Скрипт создаёт новое представление
`books.dbo.esyllabus_books`, сопоставляет пользователя и выдаёт SELECT только на
представление. Существующее представление не перезаписывает. Сам логин и пароль
скрипт не создаёт. [Права на SQL-объект](https://learn.microsoft.com/en-us/sql/t-sql/statements/grant-object-permissions-transact-sql).

Шаблон обращения к администратору при настройке нового развёртывания:

> Нужен SQL login esyllabus_reader для eSyllabus с 10.1.18.32 к
> 10.1.18.14:1433, база books. Каталог: DOC(DOC_ID, ITEM), DOCREF(DOC_ID, TITLE).
> Подготовлен скрипт представления dbo.esyllabus_books и SELECT только на него.
> Логин не должен быть sysadmin/db_owner. Пароль передайте по защищённому каналу
> для внесения на сервере, без отправки в чат.

## Применение после выдачи доступа

Сначала установить новый backend с поддержкой `marc_record` штатным установщиком
из отдельного staging-каталога. Ранее установленный Bridge-релиз этот формат
ещё не разбирает. Процедура установки сохраняет PostgreSQL и `.env`.
Повторную очистку силлабусов/заявок для MegaPro не запускать.

Если ZIP и файл `.sha256` загружены в `/tmp`, в SSH-сессии на `10.1.18.32`:

```bash
(
  set -e
  cd /tmp
  sha256sum -c esyllabus-megapro-native-20260918.zip.sha256
  STAGING=$(mktemp -d /tmp/esyllabus-megapro-XXXXXXXX)
  unzip -q esyllabus-megapro-native-20260918.zip -d "$STAGING"
  cd "$STAGING"
  sudo bash scripts/install-bridge-release.sh /opt/esyllabus
)
```

Название общего установщика осталось `install-bridge-release.sh`; он устанавливает
исходники текущего ZIP. Команда `bridge-cutover.sh --reset-all-test-data`
для подключения MegaPro **не нужна**.

В `/opt/esyllabus/.env` установить параметры ниже. `MEGAPRO_DB_PASSWORD` внести
на сервере из защищённого источника. Реальные значения не хранить в Git/ZIP.

Для ввода пароля без редактора подготовлен отдельный файл
[`configure-megapro.py`](../scripts/megapro/configure-megapro.py). Он добавлен
после выпуска ZIP, поэтому его нужно отдельно перенести через SFTP в
`/tmp/configure-megapro.py` и запустить в SSH:

```bash
sudo python3 /tmp/configure-megapro.py
```

Файл запрашивает пароль дважды через терминал без эха, готовит новые параметры,
проверяет их через реальный Docker Compose (включая точное чтение спецсимволов),
проверяет неизменность остальных настроек Compose, сохраняет прежний `.env`
в закрытом каталоге `/root/esyllabus-backups/megapro-config-.../env.backup` и
атомарно заменяет `.env` с правами `600`, сохраняя владельца.
Файл не запускает контейнеры и не обращается к SQL Server. Успех настройки
обозначается `MEGAPRO_CONFIG_READY`; затем требуется пересоздание только `app`
по командам ниже. При ошибке проверки новые параметры не применяются.

Настройки Docker Compose могут интерпретировать `$` в значениях. Скрипт
экранирует значения и проверяет результат до замены файла;
правила описаны в [документации Docker](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/).
Локальные проверки с синтетическими паролями запускаются командой
`python3 scripts/tests/test-megapro-configuration.py`; они не запускают контейнеры.

При ручном заполнении используются следующие параметры:

```dotenv
MEGAPRO_ENABLED=false
MEGAPRO_DB_ENABLED=true
MEGAPRO_SYNC_ENABLED=true
MEGAPRO_DEMO_DATA_ENABLED=false
MEGAPRO_DB_SYNC_ON_STARTUP=true
MEGAPRO_DB_URL=jdbc:sqlserver://10.1.18.14:1433;databaseName=books;encrypt=true;trustServerCertificate=true;applicationIntent=ReadOnly;loginTimeout=5;socketTimeout=30000
MEGAPRO_DB_USER=esyllabus_reader
MEGAPRO_DB_QUERY=SELECT external_id, marc_record, fallback_title FROM dbo.esyllabus_books
```

`trustServerCertificate=true` шифрует соединение, но не проверяет доверие к
сертификату SQL Server. Если администратор предоставит доверенный сертификат
и DNS-имя сервера, используйте их и `trustServerCertificate=false`.
Текущий университетский pipeline сохраняет существующий `/opt/esyllabus/.env`:
`ENV_PROD` больше не перезаписывает его. Изменения параметров выполняются отдельно
с защищённой резервной копией, как описано в
[инструкции действующего деплоя](CI_RUNNER_RECOVERY_20261110_RU.md).

После резервной копии `.env` и её изменения:

```bash
(
  set -e
  cd /opt/esyllabus
  PROJECT=$(sudo docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' esyllabus-app)
  sudo docker compose -p "$PROJECT" -f docker-compose.prod.yml --env-file .env config --quiet
  sudo docker compose -p "$PROJECT" -f docker-compose.prod.yml --env-file .env up -d --no-deps app
  sudo docker logs --since 5m esyllabus-app 2>&1 | grep -E 'megapro_database_sync_completed|megapro_sync_failed|megapro_sync_finished'
)
```

Импорт выполняется в фоне: сразу после запуска лог успеха может ещё отсутствовать.
Проверить успешный `megapro_database_sync_completed`, затем с рабочим JWT —
`GET /api/library/catalog-status` (`source=DATABASE_CACHE`, `booksCached>0`, свежая дата),
`GET /api/library/books?query=Mathematical` и поиск по ISBN `978-0122265518`.
Количество сверить с `SELECT COUNT_BIG(*) FROM books.dbo.esyllabus_books` в тот же момент.

**Оставшиеся проверки:** вход JDBC именно под сервисным SQL-логином из контейнера,
полный импорт рабочего каталога, чтение API и визуальная проверка книг в интерфейсе.
Открытый SSMS под Windows-администратором эти проверки не заменяет.

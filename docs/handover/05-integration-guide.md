# Integration guide

## 1. Digital University integration

### 1.1. Назначение

Digital University является источником:

- пользовательского JWT для входа в ESyllabus;
- сотрудников и ролей;
- школ;
- образовательных программ;
- дисциплин академической нагрузки.

Все защищенные запросы frontend отправляет с пользовательским DU JWT. Для фоновой синхронизации без активной пользовательской сессии можно отдельно настроить `DU_SYNC_BEARER_TOKEN`, выданный администратором Bridge. Он используется только для чтения справочников, не для входа пользователей.

### 1.2. Настройки

| Variable | Назначение | Пример |
| --- | --- | --- |
| `DU_ENABLED` | Включить DU-интеграцию. | `true` |
| `DU_BASE_URL` | Base URL DU bridge. | `https://bridge-du.astanait.edu.kz` |
| `DU_CONNECT_TIMEOUT` | Timeout установления соединения. | `5s` |
| `DU_READ_TIMEOUT` | Timeout полного ответа, включая большой disciplines snapshot. | `90s` |
| `DU_JWT_ENABLED` | Включить JWT validation. | `true` |
| `DU_JWT_SECRET` | HMAC secret для проверки DU JWT. | Передается секретно |
| `DU_CACHE_ENABLED` | Включить sync справочников. | `true` |
| `DU_CACHE_REFRESH_INTERVAL` | Интервал обновления справочников. | `7d` |
| `DU_CACHE_REFRESH_CRON` | Ежечасная проверка срока; запросы в Bridge только при устаревании. | `0 0 * * * *` |
| `DU_SYNC_BEARER_TOKEN` | Необязательный служебный токен Bridge для sync без пользователей. | Передается секретно |
| `DU_CACHE_PAGE_SIZE` | Размер страницы для paginated employees и teacher disciplines endpoints. | `200` |
| `DU_CACHE_MAX_PAGES` | Защита от бесконечной пагинации. | `50` |

`DU_SERVICE_TOKEN` не используется и не должен задаваться в CI/CD variables.

### 1.3. DU endpoints, которые использует backend

| DU endpoint | Назначение | Локальная таблица |
| --- | --- | --- |
| `GET /api/v1/user/employees` | Список сотрудников, paginated. | `staff_profiles` |
| `GET /api/v1/employees/{employeeId}` | Детальный профиль сотрудника, если нужен точечный lookup. | `staff_profiles.du_raw_json` |
| `GET /api/v1/schools` | Школы. | `schools` |
| `GET /api/v1/education_programs` | Образовательные программы. | `du_programs` |
| `GET /api/v1/teacher_disciplines` | Дисциплины академической нагрузки. | `courses` |

### 1.4. Auth and sync sequence

DU открывает frontend ссылкой такого формата:

```text
https://syllabus.astanait.edu.kz/#token=<DU_JWT>
```

Пример формирования ссылки на стороне DU (значение `userJwt` получает только уже авторизованный пользователь):

```javascript
const syllabusUrl = 'https://syllabus.astanait.edu.kz/#token=' + encodeURIComponent(userJwt);
window.location.assign(syllabusUrl);
```

Frontend читает `token` из URL fragment до запуска React и до первых API-запросов. Параметр сразу удаляется через `history.replaceState`, без создания новой записи истории. Новый токен имеет приоритет над прежней сессией. Пустой, поврежденный или повторяющийся параметр не приводит к входу под предыдущим пользователем.

Токен хранится в `sessionStorage` текущей вкладки и переживает обновление страницы. Старые bearer-сессии из `localStorage` однократно переносятся и удаляются оттуда. При выходе или ответе `401` действующая локальная сессия очищается. Разные вкладки с разными DU-токенами не перезаписывают друг другу учетные записи.

Стартовой модалки ввода токена в рабочем режиме нет. Без токена frontend показывает инструкцию открыть eSyllabus из DU. При истечении срока действия нужно снова открыть приложение из DU с новым токеном: отдельного refresh-token API в этом контракте нет. Временная ошибка `503` не удаляет токен; доступна кнопка повторной проверки.

Fragment `#token=...` браузер не передает nginx или backend. После его обработки все защищенные запросы идут с заголовком `Authorization: Bearer <DU_JWT>`. Не используйте `?token=...`, cookies, Basic Auth или отдельный сервисный токен для этого входа. Backend не принимает токен из query string. Личность и роли определяются только после серверной проверки `/api/me`, а не из неподтвержденного содержимого JWT на frontend.

`DU_JWT_SECRET` по-прежнему задается только на backend. Новых обязательных CI/CD variables нет; токены и HMAC secret нельзя задавать в `VITE_*` переменных. Для локальной отладки фронтенда ручной ввод можно отдельно включить build-time переменной `VITE_ENABLE_MANUAL_LOGIN=true`; в production она должна оставаться `false` (значение по умолчанию).

```mermaid
sequenceDiagram
    participant FE as Frontend
    participant BE as ESyllabus
    participant DB as PostgreSQL
    participant DU as Digital University

    DU-->>FE: open /#token=DU_JWT
    FE->>FE: consume fragment, clean URL, store tab session
    FE->>BE: GET /api/me with Bearer DU_JWT
    BE->>BE: validate JWT by DU_JWT_SECRET
    BE->>BE: store latest valid user token in memory
    BE->>DB: read local staff profile
    BE-->>FE: current user response
    BE->>BE: if reference data stale, schedule background sync
    BE->>DU: GET schools/employees/programs/disciplines using sync or user token
    DU-->>BE: reference data
    BE->>DB: atomic upsert, retain missing records and authored syllabi
```

Sync сначала полностью получает и проверяет все страницы DU. После успешной загрузки backend атомарно добавляет новые записи и обновляет существующие по стабильным идентификаторам. Школы, программы, сотрудники и курсы, отсутствующие в новом ответе, сохраняются без изменения доступности. Содержимое, согласования и связи уже созданных силлабусов не переписываются. Явные изменения должности, статуса занятости и назначений в полученной записи сотрудника продолжают учитываться; отсутствие записи само по себе не означает увольнение.

Роли сотрудников определяются по данным DU: директора — по `schools.schoolHead.employeeId`, преподаватели — по `teacher_disciplines.lessonTypes.teacher.id` и мультиязычным названиям преподавательских должностей, библиотекари — по названию должности. Остальные сотрудники сохраняются с технической ролью `EMPLOYEE`, но не имеют доступа к бизнес-API. Статус `Dismissed` исключает сотрудника из актуальных справочников, статус `On leave` остаётся активным.

### 1.5. Если cron сработал без токена

1. Backend проверяет, есть ли валидный пользовательский токен в memory.
2. Если токена нет, sync помечается как pending.
3. Следующий валидный пользовательский запрос с DU JWT регистрирует токен.
4. Backend запускает pending sync в background.

Если настроен `DU_SYNC_BEARER_TOKEN`, планировщик использует его независимо от входов. Без действующего служебного или пользовательского токена состояние — `WAITING_FOR_TOKEN`: строгое обновление раз в неделю невозможно до появления токена. Frontend проверяет завершение синхронизации и обновляет профиль и курсы; неподтверждённая роль остаётся без доступа к бизнес-API.

### 1.6. Пример проверки текущего пользователя

```bash
TOKEN="<DU_JWT_FROM_FRONTEND>"
BASE_URL="http://localhost:8084"

curl -H "Authorization: Bearer $TOKEN" "$BASE_URL/api/me"
```

Expected response shape:

```json
{
  "email": "user@astanait.edu.kz",
  "displayName": "User Name",
  "roles": ["TEACHER"],
  "employeeId": 123,
  "userId": 456,
  "username": "user@astanait.edu.kz",
  "schoolId": "1",
  "schoolName": "School of ...",
  "positionTitle": "Senior Lecturer",
  "status": "Working",
  "duSyncedAt": "2026-06-29T08:00:00Z",
  "duProfile": {},
  "schoolAssignments": [
    {
      "organizationId": 1,
      "departmentTypeId": 2,
      "schoolId": "1",
      "schoolName": "School of ...",
      "positionTitle": "Senior Lecturer",
      "status": "Working",
      "active": true
    }
  ]
}
```

## 2. MegaPro integration

### 2.1. Назначение

Production-интеграция читает каталог непосредственно из MS SQL Server MegaPro отдельной учётной записью только для чтения. Полный снимок переносится в таблицу `megapro_cache` PostgreSQL при запуске приложения и затем по расписанию. Frontend всегда ищет в локальном кэше и не создаёт нагрузку на рабочую базу MegaPro.

Синхронизация сначала полностью читает и проверяет новый снимок, а затем атомарно заменяет содержимое `megapro_cache` записями с префиксом `megapro-db-`. При недоступности SQL Server, ошибке запроса, превышении лимита или пустом результате прежний рабочий каталог сохраняется. Удалённые в MegaPro записи удаляются из локального кэша только после успешного полного чтения.

Демонстрационный и старый HTTP-режимы сохранены для разработки, но не должны включаться одновременно с database-режимом.

### 2.2. Настройки

| Variable/property | Назначение |
| --- | --- |
| `megapro.enabled` / `MEGAPRO_ENABLED` | Включить старый HTTP client; для DB-режима оставить `false`. |
| `megapro.base-url` / `MEGAPRO_BASE_URL` | Base URL MegaPro API. |
| `megapro.search-path` | Path поиска книг. |
| `megapro.auth-header-name` | Имя header для API key, если нужен. |
| `megapro.auth-header-value` | Значение API key, если нужен. |
| `megapro.sync-enabled` | Включить scheduler sync. |
| `megapro.sync-cron` | Расписание sync. |
| `megapro.sync-limit-per-course` | Лимит книг на курс при sync. |
| `megapro.demo-data-enabled` / `MEGAPRO_DEMO_DATA_ENABLED` | Загрузить локальный каталог для демонстрации. |
| `megapro.database.enabled` / `MEGAPRO_DB_ENABLED` | Включить чтение MS SQL Server. |
| `megapro.database.jdbc-url` / `MEGAPRO_DB_URL` | JDBC URL SQL Server с именем БД, портом и таймаутами. |
| `megapro.database.username` / `MEGAPRO_DB_USER` | SQL login только для чтения. |
| `megapro.database.password` / `MEGAPRO_DB_PASSWORD` | Пароль SQL login; только masked/protected CI variable. |
| `megapro.database.query` / `MEGAPRO_DB_QUERY` | Единственный `SELECT`, возвращающий канонические алиасы. |
| `megapro.database.query-timeout` / `MEGAPRO_DB_QUERY_TIMEOUT` | Timeout полного чтения, по умолчанию `30s`. |
| `megapro.database.fetch-size` / `MEGAPRO_DB_FETCH_SIZE` | JDBC fetch size, по умолчанию `500`. |
| `megapro.database.max-rows` / `MEGAPRO_DB_MAX_ROWS` | Safety limit снимка, по умолчанию `250000`. |
| `megapro.database.sync-on-startup` / `MEGAPRO_DB_SYNC_ON_STARTUP` | Запустить фоновую первичную синхронизацию после старта. |

Production-настройки: `MEGAPRO_DB_ENABLED=true`, `MEGAPRO_ENABLED=false`, `MEGAPRO_SYNC_ENABLED=true`, `MEGAPRO_DEMO_DATA_ENABLED=false`. Расписание по умолчанию: ежедневно в `03:00` через `MEGAPRO_SYNC_CRON`.

Auth header отправляется только если одновременно заданы непустые `auth-header-name` и `auth-header-value`. Этот HTTP-режим оставлен как совместимый, но не нужен для текущего университетского показа.

### 2.3. Backend endpoints для frontend

| Endpoint | Назначение |
| --- | --- |
| `GET /api/library/books?limit=20` | Первые записи локального MegaPro cache. |
| `GET /api/library/books?query=<text>&limit=20` | Поиск по названию, автору, ISBN, языку, дисциплине и тегам. |
| `GET /api/library/catalog-status` | Состояние, источник (`DATABASE_CACHE`, `DEMO`, `LOCAL_CACHE` или `API_CACHE`), размер cache и дата обновления. |
| `GET /api/library/book-tags?search=<text>` | Список тегов книг. |
| `GET /api/library/disciplines?search=<text>` | Дисциплины с количеством синхронизированных книг. |
| `POST /api/library/megapro/sync` | Ручной запуск sync пользователем с правами. |

### 2.4. Контракт SQL-запроса

Для фактической схемы AITU `books.dbo.DOC`/`DOCREF` добавлен режим `marc_record`.
Проверенная схема, доступ и применение описаны в [MEGAPRO_SQL_CONNECTION_RU.md](../MEGAPRO_SQL_CONNECTION_RU.md).

`MEGAPRO_DB_QUERY` должен содержать ровно один `SELECT` без завершающей точки с запятой и возвращать следующие алиасы:

| Алиас | Обязателен | Назначение |
| --- | --- | --- |
| `title` | Да | Название издания. |
| `external_id` | Рекомендуется | Стабильный идентификатор записи MegaPro. При отсутствии вычисляется детерминированный ID. |
| `author` | Нет | Автор или строка авторов. |
| `isbn` | Нет | ISBN/ISSN/другой идентификатор. |
| `publication_year` | Нет | Год издания. |
| `language` | Нет | Язык ресурса. |
| `resource_type` | Нет | Книга, статья, электронный ресурс и т. п. |
| `url` | Нет | Ссылка на карточку или электронный ресурс. |
| `discipline` | Нет | Связанная дисциплина/рубрика. |
| `discipline_tags` | Нет | Теги, разделённые символом `|`. |

Рекомендуется создать на стороне MegaPro представление `dbo.esyllabus_books`, скрывающее внутреннюю схему продукта. Тогда значение переменной выглядит так:

```sql
SELECT external_id, title, author, isbn, publication_year, language,
       resource_type, url, discipline, discipline_tags
FROM dbo.esyllabus_books
```

Учётной записи приложения достаточно `GRANT SELECT ON OBJECT::dbo.esyllabus_books`; права `INSERT`, `UPDATE`, `DELETE`, `ALTER` и `EXECUTE` не выдаются. JDBC-клиент дополнительно устанавливает соединение read-only, выполняет только `executeQuery`, отклоняет дополнительные SQL statements и ограничивает число строк.

### 2.5. Database sync sequence

```mermaid
sequenceDiagram
    participant Startup as Application startup
    participant BE as ESyllabus
    participant MP as MegaPro MS SQL
    participant PG as ESyllabus PostgreSQL
    participant FE as Frontend

    Startup->>BE: ApplicationReadyEvent
    BE->>MP: Read-only SELECT (one complete snapshot)
    MP-->>BE: Canonical catalog rows
    BE->>BE: Validate, normalize and deduplicate
    BE->>PG: Atomic upsert + remove stale megapro-db rows
    FE->>BE: GET /api/library/books?query=...
    BE->>PG: Search local cache
    BE-->>FE: books
```

### 2.6. Переключение на реальную базу

Порядок переключения:

1. Остановить приложение и сделать backup PostgreSQL.
2. Открыть TCP-порт SQL Server только от IP backend-сервера и создать SQL login с доступом `SELECT` только к представлению/таблицам каталога.
3. Установить `MEGAPRO_DB_ENABLED=true`, `MEGAPRO_ENABLED=false`, `MEGAPRO_SYNC_ENABLED=true`, `MEGAPRO_DEMO_DATA_ENABLED=false`.
4. Передать `MEGAPRO_DB_URL`, `MEGAPRO_DB_USER`, `MEGAPRO_DB_PASSWORD` и `MEGAPRO_DB_QUERY` через protected CI/CD variables.
5. Запустить приложение и дождаться лога `megapro_database_sync_completed`.
6. Проверить `GET /api/library/catalog-status` и поиск на русском, казахском, по ISBN.

Пример URL, где `<port>` и `<database>` заменяются фактическими значениями:

```text
jdbc:sqlserver://10.1.18.14:<port>;databaseName=<database>;encrypt=true;trustServerCertificate=true;applicationIntent=ReadOnly;loginTimeout=5;socketTimeout=30000
```

## 3. Справочные screenshots для передачи

Рекомендуемые скриншоты для Confluence/акта:

| Screenshot | Где сделать | Что показать |
| --- | --- | --- |
| Swagger UI | `/swagger-ui.html` | Список API groups и Bearer auth scheme. |
| `/api/me` response | Swagger/Postman/browser devtools | Профиль пользователя после DU auth. |
| Список курсов | Frontend page или `GET /api/courses` | Дисциплины из DU sync. |
| Builder силлабуса | Frontend | Заполнение и progress секций. |
| Review queue | Frontend | Очередь коллеги/директора. |
| Библиотечная заявка | Frontend | Заявка после approval директора. |
| Library feedback | Frontend | Feedback библиотекаря и expected purchase month. |

## 4. Диагностика интеграций

| Симптом | Вероятная причина | Что проверить |
| --- | --- | --- |
| `401 Unauthorized` | JWT отсутствует, истек или подписан другим secret. | `Authorization` header, `DU_JWT_SECRET`, время сервера. |
| `/api/me` возвращает fallback без school | Пользователь еще не синхронизирован из DU. | Дождаться background sync, проверить логи DU sync. |
| DU sync не стартует после рестарта | Еще не было валидного пользовательского токена. | Выполнить любой защищенный запрос с DU JWT. |
| `429 Too Many Requests` от DU | Частые запросы к DU. | Проверить cooldown и cron; обычные API не должны напрямую дергать DU. |
| Пустой список книг в demo | Demo-флаг выключен или инициализация не завершилась. | `MEGAPRO_DEMO_DATA_ENABLED=true`, лог `megapro_demo_catalog_ready`, `GET /api/library/catalog-status`, таблица `megapro_cache`. |
| Пустой список книг из MS SQL | Первичная загрузка не выполнена, TCP недоступен или aliases запроса не совпадают с контрактом. | Логи `megapro_sync_failed`, reader credentials, `MEGAPRO_DB_QUERY`, количество строк в `megapro_cache`. |

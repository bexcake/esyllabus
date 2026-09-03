# Integration guide

## 1. Digital University integration

### 1.1. Назначение

Digital University является источником:

- пользовательского JWT для входа в ESyllabus;
- сотрудников и ролей;
- школ;
- образовательных программ;
- дисциплин академической нагрузки.

Backend не использует Basic Auth и не имеет отдельного DU service token. Все защищенные запросы frontend отправляет с пользовательским DU JWT.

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
| `DU_CACHE_REFRESH_INTERVAL` | TTL локального marker sync. | `24h` |
| `DU_CACHE_REFRESH_CRON` | Ежедневное расписание sync. | `0 0 3 * * *` |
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
    BE->>DU: GET schools/employees/programs/disciplines using user token
    DU-->>BE: reference data
    BE->>DB: atomic upsert and soft-delete missing records
```

Sync сначала полностью получает все ответы DU. Только после успешной загрузки backend обновляет локальные записи и выставляет время удаления тем сотрудникам, школам, программам и дисциплинам, которых больше нет в новом снимке. Повторно появившаяся запись автоматически восстанавливается.

Роли сотрудников определяются по данным DU: директора — по `schools.schoolHead.employeeId`, преподаватели — по `teacher_disciplines.lessonTypes.teacher.id` и мультиязычным названиям преподавательских должностей, библиотекари — по названию должности. Остальные сотрудники сохраняются с технической ролью `EMPLOYEE`, но не имеют доступа к бизнес-API. Статус `Dismissed` исключает сотрудника из актуальных справочников, статус `On leave` остаётся активным.

### 1.5. Если cron сработал без токена

1. Backend проверяет, есть ли валидный пользовательский токен в memory.
2. Если токена нет, sync помечается как pending.
3. Следующий валидный пользовательский запрос с DU JWT регистрирует токен.
4. Backend запускает pending sync в background.

Это предотвращает ошибки из-за отсутствия service token и не блокирует пользовательские запросы.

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

Для университетского показа используется локальный демонстрационный каталог MegaPro: 36 книг по 12 дисциплинам, по одной русской, казахской и английской подборке на каждую дисциплину. Записи хранятся в `megapro_cache`, поэтому поиск не выполняет внешние HTTP-запросы и работает даже без доступа к MegaPro.

Демонстрационные записи имеют отдельный префикс `demo-megapro-`. Инициализация идемпотентна: при каждом запуске записи обновляются, устаревшие demo-записи удаляются, а реальные записи без этого префикса не изменяются. После появления read-only реплики MegaPro demo-режим отключается, а адаптер репликации должен заполнять тот же канонический `megapro_cache`.

### 2.2. Настройки

| Variable/property | Назначение |
| --- | --- |
| `megapro.enabled` / `MEGAPRO_ENABLED` | Включить MegaPro client. |
| `megapro.base-url` / `MEGAPRO_BASE_URL` | Base URL MegaPro API. |
| `megapro.search-path` | Path поиска книг. |
| `megapro.auth-header-name` | Имя header для API key, если нужен. |
| `megapro.auth-header-value` | Значение API key, если нужен. |
| `megapro.sync-enabled` | Включить scheduler sync. |
| `megapro.sync-cron` | Расписание sync. |
| `megapro.sync-limit-per-course` | Лимит книг на курс при sync. |
| `megapro.demo-data-enabled` / `MEGAPRO_DEMO_DATA_ENABLED` | Загрузить локальный каталог для демонстрации. |

В `application.properties` внешний MegaPro client и scheduler по умолчанию выключены. В Docker Compose demo-каталог включён по умолчанию, поэтому рекомендуемые переменные для показа: `MEGAPRO_ENABLED=false`, `MEGAPRO_SYNC_ENABLED=false`, `MEGAPRO_DEMO_DATA_ENABLED=true`.

Auth header отправляется только если одновременно заданы непустые `auth-header-name` и `auth-header-value`. Этот HTTP-режим оставлен как совместимый, но не нужен для текущего университетского показа.

### 2.3. Backend endpoints для frontend

| Endpoint | Назначение |
| --- | --- |
| `GET /api/library/books?limit=20` | Первые записи локального MegaPro cache. |
| `GET /api/library/books?query=<text>&limit=20` | Поиск по названию, автору, ISBN, языку, дисциплине и тегам. |
| `GET /api/library/catalog-status` | Состояние, источник (`DEMO`, `LOCAL_CACHE` или `API_CACHE`), размер cache и дата обновления. |
| `GET /api/library/book-tags?search=<text>` | Список тегов книг. |
| `GET /api/library/disciplines?search=<text>` | Дисциплины с количеством синхронизированных книг. |
| `POST /api/library/megapro/sync` | Ручной запуск sync пользователем с правами. |

### 2.4. Текущий demo sequence

```mermaid
sequenceDiagram
    participant Startup as Application startup
    participant BE as ESyllabus
    participant DB as PostgreSQL
    participant FE as Frontend

    Startup->>BE: MEGAPRO_DEMO_DATA_ENABLED=true
    BE->>DB: idempotent upsert of 36 demo books
    BE->>DB: remove obsolete demo records only
    FE->>BE: GET /api/library/books?query=...
    BE->>DB: search local cache
    BE-->>FE: books
```

### 2.5. Переход на репликацию MegaPro

После предоставления схемы реплики и read-only credentials необходимо реализовать отдельный JDBC-адаптер, который читает реплику и преобразует записи к полям `externalId`, `title`, `author`, `isbn`, `publicationYear`, `language`, `type`, `discipline`, `disciplineTags` и `url`. Существующие frontend API и таблица `megapro_cache` при этом не меняются.

Порядок переключения:

1. Остановить приложение и сделать backup PostgreSQL.
2. Установить `MEGAPRO_DEMO_DATA_ENABLED=false`, оставить `MEGAPRO_ENABLED=false` и `MEGAPRO_SYNC_ENABLED=false`.
3. Настроить read-only подключение к реплике и выполнить первичную синхронизацию адаптера.
4. Запустить приложение и проверить `GET /api/library/catalog-status` и поиск на русском, казахском, по ISBN.

При первом запуске с выключенным demo-режимом удаляются только записи с префиксом `demo-megapro-`; реальные записи реплики не затрагиваются.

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
| Пустой список книг после репликации | Адаптер реплики не выполнил первичную загрузку или mapping не совпадает со схемой MegaPro. | Статус sync-адаптера, read-only DB credentials, количество строк в `megapro_cache`. |

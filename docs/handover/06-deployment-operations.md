# Deployment and operations

## 1. Требования

| Компонент | Версия |
| --- | --- |
| Java | 21 |
| Maven | Maven Wrapper из проекта |
| Docker | Совместимая версия с Compose v2 |
| Database | PostgreSQL 17 Alpine в compose |

## 2. Локальный запуск

```bash
docker compose up -d --build
```

Проверка:

```bash
curl http://localhost:8080/api/public/health
curl http://localhost:8080/actuator/health
curl http://localhost:8080/swagger-ui.html
```

По умолчанию local compose публикует backend на `8080`.

## 3. Production compose

Файл: `docker-compose.prod.yml`

Запуск:

```bash
docker compose -f docker-compose.prod.yml up -d --build
```

Проверка:

```bash
docker compose -f docker-compose.prod.yml ps
docker compose -f docker-compose.prod.yml logs --tail=200 app
curl http://<host>:<APP_PORT>/api/public/health
```

## 4. CI/CD variables

Штатный production pipeline читает `DU_JWT_SECRET` из `ENV_PROD` в формате dotenv (`DU_JWT_SECRET=…`). GitLab поддерживает `ENV_PROD` как текстовую переменную или переменную типа File. Compose получает только ключ подписи из этой переменной. Остальные рабочие настройки берутся из серверного `.env`. После смены ключа в Bridge обновить `ENV_PROD` и запустить новый pipeline для `main`.

Параметры окружения приложения:

| Variable | Required | Пример | Комментарий |
| --- | --- | --- | --- |
| `POSTGRES_DB` | Yes | `esyllabus` | Имя БД. |
| `POSTGRES_USER` | Yes | `esyllabus` | Пользователь БД. |
| `POSTGRES_PASSWORD` | Yes | `***` | Передавать секретно. |
| `APP_PORT` | Yes | `8084` | Внешний порт backend. |
| `DU_ENABLED` | Yes | `true` | Включить DU. |
| `DU_BASE_URL` | Yes | `https://bridge-du.astanait.edu.kz` | DU bridge. |
| `DU_CONNECT_TIMEOUT` | Optional | `5s` | Timeout соединения с DU. |
| `DU_READ_TIMEOUT` | Optional | `90s` | Timeout чтения полного DU snapshot. |
| `DU_JWT_ENABLED` | Yes | `true` | Включить DU JWT validation. |
| `DU_JWT_SECRET` | Yes | `***` | В CI указывается внутри `ENV_PROD`, при ручном запуске — в серверном `.env`. |
| `DU_CACHE_ENABLED` | Recommended | `true` | Включить sync справочников. |
| `DU_CACHE_REFRESH_INTERVAL` | Optional | `7d` | Интервал обновления справочников. |
| `DU_CACHE_REFRESH_CRON` | Optional | `0 0 * * * *` | Проверка срока ежечасно; обращение к Bridge только при устаревшем кэше. |
| `DU_SYNC_BEARER_TOKEN` | Optional | Secret | Служебный токен Bridge для обновления без пользовательских входов. |
| `DU_CACHE_PAGE_SIZE` | Optional | `200` | Page size DU employees and teacher disciplines. |
| `DU_CACHE_MAX_PAGES` | Optional | `50` | Защита от бесконечной пагинации. |
| `DU_CACHE_DATASET_VERSION` | Recommended | `production-v1` | Версия источника; смена принудительно обновляет кэш при следующем пользовательском JWT. |
| `MEGAPRO_DEMO_DATA_ENABLED` | Yes | `false` | В production не смешивать демонстрационные и реальные книги. |
| `MEGAPRO_ENABLED` | Yes | `false` | Включает только старый HTTP client MegaPro; для DB-режима оставить `false`. |
| `MEGAPRO_BASE_URL` | HTTP mode only | `https://<megapro-host>` | Base URL MegaPro API, если университет позже приобретёт API-доступ. |
| `MEGAPRO_SEARCH_PATH` | HTTP mode only | `/api/books/search` | Path поиска книг в API MegaPro. |
| `MEGAPRO_AUTH_HEADER_NAME` | Optional | `X-Api-Key` | Имя auth header, если его требует MegaPro. |
| `MEGAPRO_AUTH_HEADER_VALUE` | Optional/secret | `***` | Значение auth header; не отправляется, если пустое. |
| `MEGAPRO_SYNC_ENABLED` | Yes | `true` | Включить database scheduler. |
| `MEGAPRO_SYNC_CRON` | Optional | `0 0 3 * * *` | Ежедневный sync в 03:00. |
| `MEGAPRO_SYNC_LIMIT_PER_COURSE` | Optional | `12` | Максимум книг на дисциплину за один sync. |
| `MEGAPRO_DB_ENABLED` | Yes | `true` | Включить read-only JDBC-интеграцию. |
| `MEGAPRO_DB_URL` | Yes | `jdbc:sqlserver://10.1.18.14:<port>;databaseName=<db>;...` | JDBC URL без пароля. |
| `MEGAPRO_DB_USER` | Yes | `esyllabus_reader` | SQL login только для чтения. |
| `MEGAPRO_DB_PASSWORD` | Yes | `***` | Masked/protected secret. |
| `MEGAPRO_DB_QUERY` | Yes | `SELECT ... FROM dbo.esyllabus_books` | Один read-only `SELECT` с каноническими алиасами. |
| `MEGAPRO_DB_QUERY_TIMEOUT` | Optional | `30s` | Timeout чтения снимка. |
| `MEGAPRO_DB_FETCH_SIZE` | Optional | `500` | JDBC fetch size. |
| `MEGAPRO_DB_MAX_ROWS` | Optional | `250000` | Максимальное число строк одного снимка. |
| `MEGAPRO_DB_SYNC_ON_STARTUP` | Optional | `true` | Первичный sync после запуска приложения. |

Не задавать:

| Variable | Причина |
| --- | --- |
| `DU_SERVICE_TOKEN` | Не используется. DU sync работает только через пользовательские DU JWT. |
| `APP_USER_*` | Старые basic-auth users не используются. |

## 5. Сборка и тесты

Windows:

```powershell
.\mvnw.cmd -q test
.\mvnw.cmd -q -DskipTests package
```

Linux:

```bash
./mvnw -q test
./mvnw -q -DskipTests package
```

Docker build:

```bash
docker compose build app
```

## 6. Health and observability

Health endpoint:

```http
GET /api/public/health
GET /actuator/health
GET /actuator/info
```

Expected:

```json
{"status":"ok"}
```

Actuator health expected:

```json
{"status":"UP"}
```

HTTP request logs включают:

- requestId;
- method;
- path;
- status;
- durationMs;
- user;
- remoteIp;
- forwardedFor;
- userAgent;
- referer;
- errorType/errorMessage, если было исключение.

Пример:

```text
http_request requestId=757109a4-7bf0-48f2-aad5-8b19bb6dd750 method=GET path="/api/me" status=200 durationMs=18 user=user@astanait.edu.kz remoteIp=10.1.20.5
```

Backend принимает безопасный `X-Request-ID` длиной до 64 символов или генерирует UUID и
возвращает его в response. Параметры query с именами `token`, `password`, `secret`,
`authorization` и `api-key` редактируются в логах.

## 7. Database operations

Текущая схема управляется Hibernate `spring.jpa.hibernate.ddl-auto=update`.

Рекомендации для production:

- делать регулярные PostgreSQL backups;
- перед обновлением версии приложения делать dump БД;
- в будущем рассмотреть Flyway/Liquibase для строгого контроля миграций.

Backup example:

```bash
docker exec esyllabus-postgres pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB" > esyllabus-backup.sql
```

Restore example:

```bash
cat esyllabus-backup.sql | docker exec -i esyllabus-postgres psql -U "$POSTGRES_USER" "$POSTGRES_DB"
```

## 8. Troubleshooting

| Проблема | Что проверить |
| --- | --- |
| App не стартует | `docker compose logs app`, DB healthcheck, `DB_URL`, `DB_USER`, `DB_PASSWORD`. |
| Swagger не открывается | `/swagger-ui.html`, reverse proxy path, SpringDoc settings. |
| `401 Unauthorized` | Bearer token, `DU_JWT_SECRET`, expiration, server time. |
| `/api/me` медленный | Не должно быть DU blocking calls; проверить логи sync и DB latency. |
| DU sync не запускается | Был ли валидный пользовательский JWT после рестарта, `DU_CACHE_ENABLED=true`. |
| Ошибка `429` от DU | Проверить частоту sync, cooldown, frontend не должен напрямую дергать DU через backend compatibility route. |
| Пустой directory/staff | DU sync не прошел или пользовательский token не пришел. |
| Пустые книги | Проверить `GET /api/library/catalog-status` и реальную интеграцию MegaPro. В production демонстрационный каталог отключён. |

## 9. Production hardening recommendations

- Настроить reverse proxy HTTPS.
- Передавать `X-Forwarded-*` headers корректно; приложение использует `server.forward-headers-strategy=framework`.
- Хранить секреты только в CI/CD secret variables.
- Ограничить доступ к Swagger в production, если требуется политика ИБ.
- Добавить централизованный сбор логов.
- Добавить мониторинг `/api/public/health`.
- Добавить автоматический DB backup.

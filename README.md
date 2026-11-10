# ESyllabus backend

Переход с тестового набора на рабочий Bridge: [очистка, импорт и восстановление](docs/BRIDGE_PRODUCTION_CUTOVER_RU.md).

Backend-сервис для управления силлабусами, процессом согласования силлабусов, библиотечными заявками и интеграциями с Digital University и MegaPro.

## Кратко

- Java 21, Spring Boot 4.0.3, Maven.
- PostgreSQL для runtime, H2 для tests/local fallback.
- Read-only JDBC-интеграция с MS SQL Server MegaPro и локальный кэш каталога.
- Stateless authentication через Digital University Bearer JWT.
- Basic Auth и тестовые `APP_USER_*` пользователи не используются.
- OpenAPI доступен через `/swagger-ui.html` и `/v3/api-docs`.
- Actuator health/info доступны публично через `/actuator/health` и `/actuator/info`.
- Docker deployment описан в `docker-compose.yml` и `docker-compose.prod.yml`.

## Документация для передачи

Полный пакет передачи находится в [docs/handover](docs/handover/README.md):

- акт передачи кода;
- архитектура проекта;
- use cases;
- API reference;
- integration guide по Digital University и MegaPro;
- deployment/operations guide;
- checklist приемки.

## Быстрый запуск

`docker-compose.yml` поднимает PostgreSQL, backend и frontend единым стеком.

```bash
docker compose up -d --build
```

Для локального smoke-теста без запросов в DU Bridge используйте отдельный тестовый HMAC secret (никогда не переносите его в production):

```powershell
$env:DU_ENABLED = 'false'
$env:DU_JWT_SECRET = 'dGVzdC1kdS1zZWNyZXQ='
docker compose up -d --build
```

В тестовом JWT должны присутствовать `sub`, `email`, `name`, `roles` и `exp`. В production оставьте `DU_ENABLED=true` и передайте реальный `DU_JWT_SECRET` через CI/CD variables.

Проверка:

```bash
curl http://localhost:8080/api/public/health
curl http://localhost:8080/actuator/health
```

Frontend:

```text
http://localhost:5173
```

Swagger UI:

```text
http://localhost:8080/swagger-ui.html
```

## Тесты

Windows:

```powershell
.\mvnw.cmd -q test
```

Linux/macOS:

```bash
./mvnw -q test
```

## Основные production variables

| Variable | Назначение |
| --- | --- |
| `POSTGRES_DB` | Имя PostgreSQL database. |
| `POSTGRES_USER` | Пользователь PostgreSQL. |
| `POSTGRES_PASSWORD` | Пароль PostgreSQL. |
| `APP_PORT` | Внешний порт приложения. |
| `DU_ENABLED` | Включить Digital University integration. |
| `DU_BASE_URL` | Base URL Digital University bridge. |
| `DU_JWT_ENABLED` | Включить DU JWT validation. |
| `DU_JWT_SECRET` | HMAC secret для DU JWT. |
| `DU_CACHE_ENABLED` | Включить sync справочников DU. |
| `MEGAPRO_DB_ENABLED` | Включить read-only импорт каталога MegaPro из MS SQL Server. |
| `MEGAPRO_DB_URL` | JDBC URL MS SQL Server MegaPro. |
| `MEGAPRO_DB_USER` | SQL login с правом только `SELECT`. |
| `MEGAPRO_DB_PASSWORD` | Пароль MegaPro reader как protected secret. |
| `MEGAPRO_DB_QUERY` | Один `SELECT` с каноническими алиасами каталога. |

`DU_SERVICE_TOKEN` не используется: sync DU работает только через валидные пользовательские DU JWT, полученные от frontend.

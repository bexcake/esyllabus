# Создание SQL-логина esyllabus_reader

Выполняйте действия в SQL Server Management Studio (SSMS) внутри RDP-сеанса
сервера `10.1.18.14`. SQL-команды вставляются в «Создать запрос / New Query».

Цель: отдельный логин приложения с доступом на чтение представления
`books.dbo.esyllabus_books`. Создание логина и выдача прав сами по себе ещё
не подключают eSyllabus: затем нужны настройка приложения и проверка импорта.

## 1. Открыть административное подключение

Используйте существующее подключение SSMS к `AITU-MEGAPRO` с Windows Authentication.
При осмотре 18.09.2026 оно было открыто под `AITU-MEGAPRO\Megapro` с ролью sysadmin;
это сведения предыдущей проверки, а не новое подключение.

При той проверке смешанный режим аутентификации уже был включён. Для создания
логина в этом режиме перезапуск SQL Server не требуется.

## 2. Создать логин через окно SSMS

1. В левом дереве раскройте сервер `AITU-MEGAPRO`.
2. Раскройте **Security / Безопасность** на уровне сервера.
3. Правой кнопкой нажмите **Logins / Имена входа** → **New Login / Создать имя входа**.
4. На странице **General / Общие** заполните поля:

| Поле | Значение |
| --- | --- |
| Login name / Имя входа | `esyllabus_reader` |
| Authentication / Проверка подлинности | **SQL Server authentication** |
| Password / Пароль | Новый уникальный длинный случайный пароль |
| Confirm password / Подтверждение | Повторить пароль |
| Enforce password policy / Требовать использование политики паролей | Включено |
| User must change password at next login / Требовать смены пароля при следующем входе | Выключено |
| Enforce password expiration / Требовать истечения срока действия пароля | Выключено для этого сервисного логина, если правила организации допускают; смену выполнять согласованно с обновлением секрета приложения |
| Default database / База данных по умолчанию | `books` |

Сначала снимите требование смены пароля при следующем входе, затем истечение
срока действия. Приложение не умеет интерактивно менять пароль при входе.
Пароль сохраните в защищённом хранилище; в чат его не отправляйте.

5. На странице **Server Roles / Роли сервера** оставьте только **public**.
6. Страницу **User Mapping / Сопоставление пользователей** пока не меняйте:
   пользователя базы создаст скрипт следующего шага.
7. На странице **Status / Состояние** проверьте **Permission to connect = Grant**
   и **Login = Enabled**.
8. Нажмите **OK**.

До выполнения следующего шага у логина ещё может не быть доступа к `books`.
Если логин с этим именем уже существует, откройте его свойства и проверьте
настройки; не удаляйте его и не меняйте пароль вслепую.

Поля окна описаны в [документации Microsoft](https://learn.microsoft.com/en-us/sql/relational-databases/security/authentication-access/create-a-login?view=sql-server-ver17).

## 3. Создать представление и выдать SELECT

В административном подключении SSMS откройте **New Query / Создать запрос**.
Скопируйте туда целиком содержимое файла
[`scripts/megapro/create-reader-view.sql`](../scripts/megapro/create-reader-view.sql)
и нажмите **Execute / Выполнить** или **F5**.

Файл находится в проекте на вашем компьютере. Если на удалённом сервере файла
нет, откройте его локально, скопируйте текст и вставьте в новое окно запроса SSMS
через RDP. Копировать путь к файлу в SQL-редактор не нужно.

Скрипт создаёт представление `books.dbo.esyllabus_books`, создаёт пользователя
базы для логина и выдаёт ему `SELECT` на представление. Он не выдаёт роли
`sysadmin`, `db_owner` или `db_datareader` и не меняет записи каталога.
Такой порядок «логин → пользователь базы → права на объект» описан
в [руководстве Microsoft](https://learn.microsoft.com/en-us/sql/t-sql/lesson-2-configuring-permissions-on-database-objects?view=sql-server-ver17).

Последний результат — `available_catalog_rows`. При предыдущем осмотре каталог
содержал **3223** записи; текущее количество может отличаться.

Если скрипт сообщает, что `dbo.esyllabus_books` уже существует, он намеренно
останавливается. Проверьте вход и чтение по следующему шагу. При ошибке пришлите
её текст без пароля; удалять представление или выдавать расширенные роли не нужно.

## 4. Проверить реальный вход новым логином

В SSMS создайте **дополнительное подключение** через
**Connect / Подключить → Database Engine / Компонент Database Engine**:

| Поле | Значение |
| --- | --- |
| Server name / Имя сервера | `tcp:10.1.18.14,1433` |
| Authentication | SQL Server Authentication |
| Login | `esyllabus_reader` |
| Password | Созданный пароль |

В SSMS порт указывается через **запятую**, а не двоеточие.
Откройте **New Query** именно у нового подключения и выполните:

```sql
USE [books];

SELECT ORIGINAL_LOGIN() AS connected_as,
       DB_NAME() AS database_name;

SELECT COUNT_BIG(*) AS available_catalog_rows
FROM dbo.esyllabus_books;

SELECT TOP (5) external_id, fallback_title
FROM dbo.esyllabus_books
ORDER BY external_id;

SELECT HAS_PERMS_BY_NAME(N'dbo.esyllabus_books', N'OBJECT', N'SELECT') AS can_select,
       HAS_PERMS_BY_NAME(N'dbo.esyllabus_books', N'OBJECT', N'INSERT') AS can_insert,
       HAS_PERMS_BY_NAME(N'dbo.esyllabus_books', N'OBJECT', N'UPDATE') AS can_update,
       HAS_PERMS_BY_NAME(N'dbo.esyllabus_books', N'OBJECT', N'DELETE') AS can_delete;
```

Ожидаемый результат: `connected_as = esyllabus_reader`, база `books`, положительное
количество книг и названия в выборке. Права: `can_select = 1`, остальные три — `0`.
Это проверка чтения и прав на представление без попыток изменять данные.

Если `connected_as` показывает Windows-учётную запись администратора, запрос
выполнен в старом подключении и не проверяет новый логин.

## 5. Передать параметры приложению

После успешной проверки нужны:

```text
SQL Server: 10.1.18.14:1433
Database: books
Username: esyllabus_reader
Query: SELECT external_id, marc_record, fallback_title FROM dbo.esyllabus_books
```

Пароль затем вносится в `MEGAPRO_DB_PASSWORD` на сервере приложения из защищённого
источника. Следующие шаги установки и настройки описаны в
[инструкции подключения MegaPro](MEGAPRO_SQL_CONNECTION_RU.md).

Успешный вход через SSMS подтверждает логин и чтение каталога. Подключение из
контейнера на `10.1.18.32`, импорт и отображение книг проверяются отдельно после
настройки eSyllabus.

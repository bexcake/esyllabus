-- Administrator handoff. Not executed by the application or installer.
-- First create a dedicated SQL login named esyllabus_reader with a strong
-- password through your normal credential-management procedure.
-- Do not add it to sysadmin, db_owner, or db_datareader.
USE [books];
SET XACT_ABORT ON;
BEGIN TRY
    BEGIN TRANSACTION;
    IF SUSER_ID(N'esyllabus_reader') IS NULL
        THROW 50001, 'Create the dedicated SQL login esyllabus_reader first.', 1;
    IF OBJECT_ID(N'dbo.esyllabus_books') IS NOT NULL
        THROW 50002, 'dbo.esyllabus_books already exists. Review it instead of overwriting.', 1;
    IF DATABASE_PRINCIPAL_ID(N'esyllabus_reader') IS NOT NULL
       AND (SELECT sid FROM sys.database_principals WHERE name=N'esyllabus_reader') <> SUSER_SID(N'esyllabus_reader')
        THROW 50003, 'Existing database user maps to another login. Review its mapping.', 1;
    EXEC(N'CREATE VIEW dbo.esyllabus_books AS
        SELECT CONVERT(nvarchar(50), d.DOC_ID) AS external_id,
               d.ITEM AS marc_record,
               r.TITLE AS fallback_title
        FROM dbo.DOC AS d
        LEFT JOIN dbo.DOCREF AS r ON r.DOC_ID=d.DOC_ID');
    IF DATABASE_PRINCIPAL_ID(N'esyllabus_reader') IS NULL
        CREATE USER [esyllabus_reader] FOR LOGIN [esyllabus_reader];
    GRANT SELECT ON OBJECT::dbo.esyllabus_books TO [esyllabus_reader];
    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
SELECT COUNT_BIG(*) AS available_catalog_rows FROM dbo.esyllabus_books;

package kz.iqadam.esyllabus.integration.megapro;

import java.sql.DriverManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import kz.iqadam.esyllabus.syllabus.service.LibraryService;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:megapro-local-cache;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "digital-university.enabled=false",
        "digital-university.jwt.enabled=false",
        "megapro.enabled=false",
        "megapro.sync-enabled=true",
        "megapro.demo-data-enabled=false",
        "megapro.database.enabled=true",
        "megapro.database.jdbc-url=jdbc:h2:mem:megapro-external-source;DB_CLOSE_DELAY=-1",
        "megapro.database.username=sa",
        "megapro.database.password=",
        "megapro.database.query=select external_id as external_id, title as title, author as author, language as language from source_books",
        "megapro.database.sync-on-startup=false"
})
class MegaProDatabaseIntegrationTests {

    private static final String SOURCE_URL = "jdbc:h2:mem:megapro-external-source;DB_CLOSE_DELAY=-1";

    @Autowired
    private LibraryService libraryService;

    @Autowired
    private MegaProResourceCacheRepository repository;

    @BeforeAll
    static void prepareSourceDatabase() throws Exception {
        try (var connection = DriverManager.getConnection(SOURCE_URL, "sa", "");
                var statement = connection.createStatement()) {
            statement.executeUpdate("create table source_books (external_id varchar(50) primary key, title varchar(500), author varchar(500), language varchar(50))");
            statement.executeUpdate("""
                    insert into source_books values
                    ('kz-1', 'Деректер қоры', 'Қазақ авторы', 'Қазақша'),
                    ('ru-1', 'Проектирование баз данных', 'Русский автор', 'Русский')
                    """);
        }
    }

    @Test
    void importsSearchesAndReconcilesACompleteDatabaseSnapshot() throws Exception {
        var firstSync = libraryService.synchronizeAllCoursesFromMegaPro();

        assertThat(firstSync.booksCached()).isEqualTo(2);
        assertThat(repository.count()).isEqualTo(2);
        assertThat(libraryService.searchBooks("деректер", 20))
                .singleElement()
                .extracting(LibraryService.BookSearchResult::externalId)
                .isEqualTo("kz-1");
        assertThat(libraryService.searchBooks("баз данных", 20))
                .singleElement()
                .extracting(LibraryService.BookSearchResult::externalId)
                .isEqualTo("ru-1");
        assertThat(libraryService.getCatalogStatus().source()).isEqualTo("DATABASE_CACHE");

        try (var connection = DriverManager.getConnection(SOURCE_URL, "sa", "");
                var statement = connection.createStatement()) {
            statement.executeUpdate("delete from source_books where external_id = 'ru-1'");
        }

        var secondSync = libraryService.synchronizeAllCoursesFromMegaPro();

        assertThat(secondSync.booksCached()).isEqualTo(1);
        assertThat(repository.count()).isEqualTo(1);
        assertThat(libraryService.searchBooks("баз данных", 20)).isEmpty();
    }
}

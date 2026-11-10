package kz.iqadam.esyllabus.integration.megapro;

import java.sql.DriverManager;
import kz.iqadam.esyllabus.syllabus.service.LibraryService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:megapro-native-cache;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "digital-university.enabled=false", "digital-university.jwt.enabled=false",
        "megapro.enabled=false", "megapro.sync-enabled=true", "megapro.demo-data-enabled=false",
        "megapro.database.enabled=true",
        "megapro.database.jdbc-url=jdbc:h2:mem:megapro-native-source;DB_CLOSE_DELAY=-1",
        "megapro.database.username=sa", "megapro.database.password=",
        "megapro.database.query=select id as external_id, item as marc_record, ref_title as fallback_title from source_books",
        "megapro.database.sync-on-startup=false"
})
class MegaProNativeCatalogIntegrationTests {
    private static final String SOURCE_URL = "jdbc:h2:mem:megapro-native-source;DB_CLOSE_DELAY=-1";

    @Autowired private LibraryService libraryService;
    @Autowired private MegaProResourceCacheRepository repository;

    @BeforeAll
    static void prepareSource() throws Exception {
        try (var connection = DriverManager.getConnection(SOURCE_URL, "sa", "");
             var statement = connection.createStatement()) {
            statement.executeUpdate("create table source_books (id varchar(50) primary key, item varchar(4000), ref_title varchar(500))");
            try (var insert = connection.prepareStatement("insert into source_books values (?, ?, ?)")) {
                insert.setString(1, "fixture-1");
                insert.setString(2, "24510\u001faДеректер қоры\u001e1001 \u001faӘ. Автор\u001e020  \u001fa978-1234567890\u001e260  \u001fc2024\u001e0410 \u001fakaz\u001e653  \u001faдеректер");
                insert.setString(3, "Reference fallback");
                insert.executeUpdate();
            }
        }
    }

    @Test
    void nativeMarcFlowsThroughCacheAndSearchAndBadSnapshotPreservesPreviousBooks() throws Exception {
        assertThat(libraryService.synchronizeAllCoursesFromMegaPro().booksCached()).isEqualTo(1);
        var book = libraryService.searchBooks("978-1234567890", 20).getFirst();
        assertThat(book.title()).isEqualTo("Деректер қоры");
        assertThat(book.author()).isEqualTo("Ә. Автор");
        assertThat(book.year()).isEqualTo("2024");
        assertThat(book.language()).isEqualTo("kaz");
        assertThat(book.disciplineTags()).containsExactly("деректер");
        assertThat(libraryService.searchBooks("Ә. Автор", 20)).hasSize(1);
        assertThat(libraryService.getCatalogStatus().source()).isEqualTo("DATABASE_CACHE");
        try (var connection = DriverManager.getConnection(SOURCE_URL, "sa", "");
             var statement = connection.createStatement()) {
            statement.executeUpdate("update source_books set item='invalid serialization'");
        }
        assertThatThrownBy(() -> libraryService.synchronizeAllCoursesFromMegaPro())
                .hasMessageContaining("MARC field header");
        assertThat(repository.count()).isEqualTo(1);
        assertThat(libraryService.searchBooks("978-1234567890", 20).getFirst()).isEqualTo(book);
    }
}

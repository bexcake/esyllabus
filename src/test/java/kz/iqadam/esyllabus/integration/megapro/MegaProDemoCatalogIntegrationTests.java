package kz.iqadam.esyllabus.integration.megapro;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import kz.iqadam.esyllabus.syllabus.service.LibraryService;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:megapro-demo;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "digital-university.enabled=false",
        "digital-university.jwt.enabled=false",
        "megapro.enabled=false",
        "megapro.demo-data-enabled=true"
})
class MegaProDemoCatalogIntegrationTests {

    @Autowired
    private MegaProResourceCacheRepository repository;

    @Autowired
    private MegaProDemoCatalogInitializer initializer;

    @Autowired
    private LibraryService libraryService;

    @Test
    void loadsMultilingualUniversityCatalogAndKeepsRealRecords() {
        assertThat(repository.findByExternalIdStartingWith(MegaProDemoCatalogInitializer.DEMO_EXTERNAL_ID_PREFIX))
                .hasSize(36);

        assertThat(libraryService.searchBooks("макроэкономика", 20))
                .extracting(LibraryService.BookSearchResult::title)
                .contains("Макроэкономика");
        assertThat(libraryService.searchBooks("жасанды интеллект", 20))
                .extracting(LibraryService.BookSearchResult::title)
                .contains("Жасанды интеллект негіздері");
        assertThat(libraryService.searchBooks("9786010000308", 20))
                .singleElement()
                .extracting(LibraryService.BookSearchResult::language)
                .isEqualTo("English");
        assertThat(libraryService.searchBooks("%", 20)).isEmpty();
        assertThat(libraryService.searchBooks("_", 20)).isEmpty();

        var status = libraryService.getCatalogStatus();
        assertThat(status.state()).isEqualTo("READY");
        assertThat(status.source()).isEqualTo("DEMO");
        assertThat(status.demoDataEnabled()).isTrue();
        assertThat(status.booksCached()).isEqualTo(36);
        assertThat(status.disciplinesWithBooks()).isEqualTo(12);
        assertThat(libraryService.getDisciplines(null)).hasSize(12);
        assertThat(libraryService.getBookTags("киберқауіпсіздік"))
                .singleElement()
                .satisfies(tag -> assertThat(tag.booksCount()).isEqualTo(3));

        var realBook = new MegaProResourceCacheEntity();
        realBook.setId("real-megapro-cache-1");
        realBook.setCourseId("real-course-1");
        realBook.setDiscipline("Real discipline");
        realBook.setExternalId("real-megapro-1");
        realBook.setTitle("Real replicated book");
        realBook.setSyncedAt(Instant.now());
        repository.save(realBook);

        initializer.run(new DefaultApplicationArguments(new String[0]));

        assertThat(repository.findByExternalIdStartingWith(MegaProDemoCatalogInitializer.DEMO_EXTERNAL_ID_PREFIX))
                .hasSize(36);
        assertThat(repository.findByExternalId("real-megapro-1")).isPresent();
        assertThat(repository.count()).isEqualTo(37);
    }
}

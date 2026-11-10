package kz.iqadam.esyllabus.integration.megapro;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcMegaProDatabaseCatalogTest {

    @Test
    void readsLocalizedCatalogThroughCanonicalColumnAliases() throws Exception {
        var dataSource = dataSource("catalog");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    create table books (
                        record_id varchar(50) primary key,
                        title varchar(500) not null,
                        author varchar(500),
                        isbn varchar(50),
                        published varchar(20),
                        language_name varchar(50),
                        kind varchar(50),
                        discipline_name varchar(200),
                        tags varchar(500)
                    )
                    """);
            statement.executeUpdate("""
                    insert into books values
                    ('1', 'Қазақ тіліндегі кітап', 'А. Автор', '978-1', '2025', 'Қазақша', 'Кітап', 'Ақпараттық жүйелер', 'деректер|ақпарат'),
                    ('2', 'Русская книга', null, null, null, 'Русский', null, null, null)
                    """);
        }

        var catalog = new JdbcMegaProDatabaseCatalog(dataSource, properties("""
                select
                    record_id as external_id,
                    title as title,
                    author as author,
                    isbn as isbn,
                    published as publication_year,
                    language_name as language,
                    kind as resource_type,
                    discipline_name as discipline,
                    tags as discipline_tags
                from books
                order by record_id
                """, 100));

        var records = catalog.loadCatalog();

        assertThat(records).hasSize(2);
        assertThat(records.getFirst().title()).isEqualTo("Қазақ тіліндегі кітап");
        assertThat(records.getFirst().disciplineTagsCsv()).isEqualTo("деректер|ақпарат");
        assertThat(records.get(1).author()).isNull();
        assertThat(records.get(1).url()).isNull();
    }

    @Test
    void rejectsAnythingOtherThanOneReadOnlySelect() {
        var dataSource = dataSource("invalid-query");

        assertThatThrownBy(() -> new JdbcMegaProDatabaseCatalog(
                dataSource,
                properties("select * from books; delete from books", 100)
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("read-only SELECT");
    }

    @Test
    void stopsWhenTheConfiguredSafetyLimitIsExceeded() throws Exception {
        var dataSource = dataSource("limit");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("create table books (title varchar(100))");
            statement.executeUpdate("insert into books values ('one'), ('two'), ('three')");
        }
        var catalog = new JdbcMegaProDatabaseCatalog(
                dataSource,
                properties("select title as title from books", 2)
        );

        assertThatThrownBy(catalog::loadCatalog)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("maxRows=2");
    }

    private DriverManagerDataSource dataSource(String name) {
        return new DriverManagerDataSource("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void importsNativeMarcAndUsesReferenceTitleOnlyAsFallback() throws Exception {
        var dataSource = dataSource("native-marc");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("create table native_books (id varchar(50), item varchar(4000), ref_title varchar(500))");
            try (var insert = connection.prepareStatement("insert into native_books values (?, ?, ?)")) {
                insert.setString(1, "3297");
                insert.setString(2, "24510\u001faFull title\u001fbSubtitle\u001e1001 \u001faAuthor\u001e020  \u001fa978-1");
                insert.setString(3, "Short title");
                insert.executeUpdate();
                insert.setString(1, "3298");
                insert.setString(2, "260  \u001fc2025");
                insert.setString(3, "Reference title");
                insert.executeUpdate();
            }
        }
        var catalog = new JdbcMegaProDatabaseCatalog(dataSource, properties(
                "select id as external_id, item as marc_record, ref_title as fallback_title from native_books order by id", 100));
        var records = catalog.loadCatalog();
        assertThat(records).hasSize(2);
        assertThat(records.getFirst().externalId()).isEqualTo("3297");
        assertThat(records.getFirst().title()).isEqualTo("Full title : Subtitle");
        assertThat(records.getFirst().author()).isEqualTo("Author");
        assertThat(records.getFirst().isbn()).isEqualTo("978-1");
        assertThat(records.get(1).title()).isEqualTo("Reference title");
        assertThat(records.get(1).publicationYear()).isEqualTo("2025");
    }

    @Test
    void rejectsNativeSnapshotWithMissingTitleOrStableIdentifier() {
        var ds = dataSource("native-invalid");
        assertThatThrownBy(() -> new JdbcMegaProDatabaseCatalog(ds, properties(
                "select 'id' as external_id, null as marc_record, null as fallback_title", 100)).loadCatalog())
                .hasMessageContaining("no title");
        assertThatThrownBy(() -> new JdbcMegaProDatabaseCatalog(ds, properties(
                "select null as external_id, null as marc_record, 'Title' as fallback_title", 100)).loadCatalog())
                .hasMessageContaining("no stable external_id");
    }

    private MegaProDatabaseProperties properties(String query, int maxRows) {
        return new MegaProDatabaseProperties(
                true,
                "jdbc:h2:mem:unused",
                "sa",
                "",
                query,
                Duration.ofSeconds(5),
                10,
                maxRows,
                false
        );
    }
}

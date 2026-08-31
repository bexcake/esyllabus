package kz.iqadam.esyllabus.integration.megapro;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import kz.iqadam.esyllabus.syllabus.service.CourseMetadataSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class MegaProDemoCatalogInitializer implements ApplicationRunner {

    static final String DEMO_EXTERNAL_ID_PREFIX = "demo-megapro-";
    private static final Logger log = LoggerFactory.getLogger(MegaProDemoCatalogInitializer.class);

    private final MegaProProperties properties;
    private final MegaProResourceCacheRepository repository;
    private final ObjectMapper objectMapper;

    public MegaProDemoCatalogInitializer(
            MegaProProperties properties,
            MegaProResourceCacheRepository repository,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var existing = repository.findByExternalIdStartingWith(DEMO_EXTERNAL_ID_PREFIX);
        if (!properties.demoDataEnabled()) {
            if (!existing.isEmpty()) {
                repository.deleteAll(existing);
                log.info("megapro_demo_catalog_removed books={}", existing.size());
            }
            return;
        }

        var existingByExternalId = existing.stream().collect(java.util.stream.Collectors.toMap(
                MegaProResourceCacheEntity::getExternalId,
                item -> item,
                (left, right) -> left,
                LinkedHashMap::new
        ));
        var expectedExternalIds = new LinkedHashSet<String>();
        var syncedAt = Instant.now();
        var catalog = readCatalog();

        for (var book : catalog) {
            var externalId = DEMO_EXTERNAL_ID_PREFIX + required(book.id(), "id");
            expectedExternalIds.add(externalId);
            var entity = existingByExternalId.getOrDefault(externalId, new MegaProResourceCacheEntity());
            entity.setId("megapro-demo-" + required(book.id(), "id"));
            entity.setCourseId("demo-course-" + required(book.disciplineId(), "disciplineId"));
            entity.setDiscipline(required(book.discipline(), "discipline"));
            entity.setDisciplineTagsCsv(CourseMetadataSupport.toCsv(book.tags()));
            entity.setExternalId(externalId);
            entity.setTitle(required(book.title(), "title"));
            entity.setAuthor(normalized(book.author()));
            entity.setIsbn(normalized(book.isbn()));
            entity.setPublicationYear(normalized(book.year()));
            entity.setUrl(Objects.toString(book.url(), ""));
            entity.setType(normalized(book.type()));
            entity.setLanguage(normalized(book.language()));
            entity.setSyncedAt(syncedAt);
            repository.save(entity);
        }

        var obsolete = existing.stream()
                .filter(item -> !expectedExternalIds.contains(item.getExternalId()))
                .toList();
        if (!obsolete.isEmpty()) {
            repository.deleteAll(obsolete);
        }
        log.info("megapro_demo_catalog_ready books={} disciplines={}", catalog.size(), catalog.stream()
                .map(DemoBook::disciplineId)
                .distinct()
                .count());
    }

    private List<DemoBook> readCatalog() {
        try (var input = MegaProDemoCatalogInitializer.class.getResourceAsStream("/megapro/demo-catalog.json")) {
            if (input == null) {
                throw new IllegalStateException("MegaPro demo catalog resource is missing");
            }
            var type = objectMapper.getTypeFactory().constructCollectionType(List.class, DemoBook.class);
            return objectMapper.readValue(input, type);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read MegaPro demo catalog", exception);
        }
    }

    private String required(String value, String field) {
        var normalized = normalized(value);
        if (normalized == null) {
            throw new IllegalStateException("MegaPro demo catalog field is required: " + field);
        }
        return normalized;
    }

    private String normalized(String value) {
        if (value == null) {
            return null;
        }
        var result = value.trim();
        return result.isBlank() ? null : result;
    }

    private record DemoBook(
            String id,
            String disciplineId,
            String discipline,
            List<String> tags,
            String title,
            String author,
            String year,
            String isbn,
            String type,
            String language,
            String url
    ) {
    }
}

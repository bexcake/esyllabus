package kz.iqadam.esyllabus.syllabus.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import kz.iqadam.esyllabus.integration.megapro.MegaProClient;
import kz.iqadam.esyllabus.integration.megapro.MegaProBook;
import kz.iqadam.esyllabus.integration.megapro.MegaProCatalogRecord;
import kz.iqadam.esyllabus.integration.megapro.MegaProDatabaseCatalog;
import kz.iqadam.esyllabus.integration.megapro.MegaProProperties;
import kz.iqadam.esyllabus.integration.megapro.MegaProResourceCacheEntity;
import kz.iqadam.esyllabus.integration.megapro.MegaProResourceCacheRepository;
import kz.iqadam.esyllabus.requests.service.LibraryRequestService;
import kz.iqadam.esyllabus.security.CurrentUser;
import kz.iqadam.esyllabus.syllabus.api.DisciplineCatalogItemResponse;
import kz.iqadam.esyllabus.syllabus.api.LibraryBookTagResponse;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class LibraryService {

    private static final Logger log = LoggerFactory.getLogger(LibraryService.class);
    private static final String DATABASE_CACHE_ID_PREFIX = "megapro-db-";
    private static final String DATABASE_CATALOG_COURSE_ID = "megapro-db-catalog";

    private final MegaProClient megaProClient;
    private final MegaProDatabaseCatalog megaProDatabaseCatalog;
    private final MegaProProperties megaProProperties;
    private final CourseRepository courseRepository;
    private final MegaProResourceCacheRepository megaProResourceCacheRepository;
    private final LibraryRequestService libraryRequestService;

    public LibraryService(
            MegaProClient megaProClient,
            MegaProDatabaseCatalog megaProDatabaseCatalog,
            MegaProProperties megaProProperties,
            CourseRepository courseRepository,
            MegaProResourceCacheRepository megaProResourceCacheRepository,
            LibraryRequestService libraryRequestService
    ) {
        this.megaProClient = megaProClient;
        this.megaProDatabaseCatalog = megaProDatabaseCatalog;
        this.megaProProperties = megaProProperties;
        this.courseRepository = courseRepository;
        this.megaProResourceCacheRepository = megaProResourceCacheRepository;
        this.libraryRequestService = libraryRequestService;
    }

    @Transactional(readOnly = true)
    public List<BookSearchResult> searchBooks(String query, int limit) {
        var normalizedQuery = normalized(query);
        int normalizedLimit = Math.max(1, Math.min(limit, 100));
        var pageable = PageRequest.of(0, normalizedLimit, Sort.by(
                Sort.Order.desc("syncedAt"),
                Sort.Order.asc("title").ignoreCase()
        ));
        var cachedEntities = normalizedQuery == null
                ? megaProResourceCacheRepository.findAll(pageable).getContent()
                : megaProResourceCacheRepository.search(likePattern(normalizedQuery), pageable);
        var cached = cachedEntities.stream()
                .map(this::toBookSearchResult)
                .toList();

        if (!cached.isEmpty() || normalizedQuery == null || !megaProProperties.enabled()) {
            return cached;
        }

        return megaProClient.searchBooks(normalizedQuery, normalizedLimit).stream()
                .map(book -> new BookSearchResult(
                        book.externalId(),
                        book.title(),
                        book.author(),
                        book.year(),
                        book.isbn(),
                        book.url(),
                        book.type(),
                        book.language(),
                        null,
                        List.of(),
                        null
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public MegaProCatalogStatus getCatalogStatus() {
        var cachedBooks = megaProResourceCacheRepository.count();
        var integrationEnabled = megaProProperties.enabled() || megaProDatabaseCatalog.enabled();
        long activeDisciplines = courseRepository.findAll().stream()
                .filter(course -> course.isActive())
                .count();
        long disciplinesWithBooks = megaProResourceCacheRepository.countDistinctCourseIds();
        var lastSyncedAt = megaProResourceCacheRepository.findFirstByOrderBySyncedAtDesc()
                .map(MegaProResourceCacheEntity::getSyncedAt)
                .orElse(null);

        String state;
        String message;
        if (cachedBooks > 0) {
            state = "READY";
            message = megaProProperties.demoDataEnabled()
                    ? "MegaPro demo catalog is available from the local database"
                    : "MegaPro catalog is available from the local database";
        } else if (!integrationEnabled) {
            state = "NOT_CONFIGURED";
            message = "MegaPro integration is disabled and the local catalog is empty";
        } else if (!megaProProperties.syncEnabled()) {
            state = "SYNC_DISABLED";
            message = "MegaPro synchronization is disabled and the local catalog is empty";
        } else {
            state = "EMPTY";
            message = "MegaPro is enabled, but no books have been synchronized yet";
        }

        return new MegaProCatalogStatus(
                state,
                integrationEnabled,
                megaProProperties.syncEnabled(),
                catalogSource(),
                megaProProperties.demoDataEnabled(),
                cachedBooks,
                disciplinesWithBooks,
                Math.max(activeDisciplines, disciplinesWithBooks),
                lastSyncedAt,
                message
        );
    }

    private String catalogSource() {
        if (megaProProperties.demoDataEnabled()) {
            return "DEMO";
        }
        if (megaProDatabaseCatalog.enabled()) {
            return "DATABASE_CACHE";
        }
        return megaProProperties.enabled() ? "API_CACHE" : "LOCAL_CACHE";
    }

    @Transactional(readOnly = true)
    public List<DisciplineCatalogItemResponse> getDisciplines(String search) {
        var normalizedSearch = normalized(search);
        var cachedByCourseId = megaProResourceCacheRepository.aggregateByDiscipline().stream()
                .collect(java.util.stream.Collectors.toMap(
                        MegaProResourceCacheRepository.DisciplineAggregate::getCourseId,
                        item -> item,
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
        var result = new ArrayList<DisciplineCatalogItemResponse>();
        var representedCourseIds = new LinkedHashSet<String>();

        courseRepository.findAll().stream()
                .filter(course -> course.isActive())
                .forEach(course -> {
                    representedCourseIds.add(course.getId());
                    var cached = cachedByCourseId.get(course.getId());
                    result.add(new DisciplineCatalogItemResponse(
                            course.getId(),
                            course.getTitle(),
                            course.getCode(),
                            course.getProgram(),
                            course.getSchoolId(),
                            CourseMetadataSupport.parseCsv(course.getDisciplineTagsCsv()),
                            cached == null ? 0 : Math.toIntExact(cached.getBookCount()),
                            cached == null ? null : cached.getSyncedAt()
                    ));
                });

        cachedByCourseId.forEach((courseId, cached) -> {
            if (representedCourseIds.contains(courseId)) {
                return;
            }
            result.add(new DisciplineCatalogItemResponse(
                    courseId,
                    cached.getDiscipline(),
                    "",
                    megaProProperties.demoDataEnabled() ? "MegaPro demo catalog" : "MegaPro catalog",
                    null,
                    CourseMetadataSupport.parseCsv(cached.getDisciplineTagsCsv()),
                    Math.toIntExact(cached.getBookCount()),
                    cached.getSyncedAt()
            ));
        });

        return result.stream()
                .filter(item -> normalizedSearch == null || normalizeForSearch(String.join(" ", List.of(
                        safe(item.courseTitle()),
                        safe(item.code()),
                        safe(item.program()),
                        String.join(" ", item.disciplineTags())
                ))).contains(normalizeForSearch(normalizedSearch)))
                .sorted(Comparator.comparing(item -> safe(item.courseTitle()).toLowerCase(Locale.ROOT)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<LibraryBookTagResponse> getBookTags(String search) {
        var normalizedSearch = normalized(search);
        var countsByTag = new LinkedHashMap<String, Long>();

        for (var tagSet : megaProResourceCacheRepository.aggregateTagSets()) {
            for (var tag : CourseMetadataSupport.parseCsv(tagSet.getTagsCsv())) {
                var normalizedTag = normalized(tag);
                if (normalizedTag == null) {
                    continue;
                }
                countsByTag.merge(normalizedTag, tagSet.getBooksCount(), Long::sum);
            }
        }

        return countsByTag.entrySet().stream()
                .filter(entry -> normalizedSearch == null
                        || entry.getKey().toLowerCase(Locale.ROOT).contains(normalizedSearch.toLowerCase(Locale.ROOT)))
                .sorted(Map.Entry.<String, Long>comparingByKey(String.CASE_INSENSITIVE_ORDER))
                .map(entry -> new LibraryBookTagResponse(
                        entry.getKey(),
                        entry.getKey(),
                        entry.getValue()
                ))
                .toList();
    }

    public MegaProSyncReport syncMegaProCatalog(CurrentUser user) {
        if (!user.hasAnyRole("LIBRARIAN", "DIRECTOR")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only librarian or director can synchronize MegaPro");
        }
        return synchronizeAllCoursesFromMegaPro();
    }

    public MegaProSyncReport synchronizeAllCoursesFromMegaPro() {
        if (megaProDatabaseCatalog.enabled()) {
            if (!megaProProperties.syncEnabled()) {
                return syncReport(0, 0, 0, 0, "MegaPro database synchronization is disabled; existing catalog was preserved");
            }
            return synchronizeDatabaseCatalog();
        }
        if (!megaProProperties.enabled()) {
            return syncReport(0, 0, 0, 0, "MegaPro integration is disabled; existing catalog was preserved");
        }
        if (!megaProProperties.syncEnabled()) {
            return syncReport(0, 0, 0, 0, "MegaPro synchronization is disabled; existing catalog was preserved");
        }

        int disciplinesSynchronized = 0;
        int disciplinesPreserved = 0;
        int disciplinesFailed = 0;
        int booksCached = 0;
        var syncedAt = Instant.now();
        var courses = courseRepository.findAll().stream()
                .filter(course -> course.isActive())
                .toList();
        int limit = Math.max(1, Math.min(megaProProperties.syncLimitPerCourse(), 20));

        for (var course : courses) {
            List<MegaProBook> books;
            try {
                books = deduplicateValidBooks(megaProClient.searchBooks(course.getTitle(), limit));
            } catch (RuntimeException exception) {
                disciplinesFailed++;
                log.warn(
                        "megapro_course_sync_failed courseId={} title=\"{}\" message=\"{}\"",
                        course.getId(),
                        course.getTitle(),
                        exception.getMessage()
                );
                continue;
            }

            // An empty remote response can also mean a temporary upstream problem. Never erase good data for it.
            if (books.isEmpty()) {
                disciplinesPreserved++;
                continue;
            }

            megaProResourceCacheRepository.deleteByCourseId(course.getId());
            for (var book : books) {
                var entity = new MegaProResourceCacheEntity();
                entity.setId("megapro-cache-" + UUID.randomUUID());
                entity.setCourseId(course.getId());
                entity.setDiscipline(course.getTitle());
                entity.setDisciplineTagsCsv(course.getDisciplineTagsCsv());
                entity.setExternalId(book.externalId());
                entity.setTitle(book.title());
                entity.setAuthor(book.author());
                entity.setIsbn(book.isbn());
                entity.setPublicationYear(book.year());
                entity.setUrl(book.url());
                entity.setType(book.type());
                entity.setLanguage(book.language());
                entity.setSyncedAt(syncedAt);
                megaProResourceCacheRepository.save(entity);
                booksCached++;
            }
            disciplinesSynchronized++;
        }

        String message = disciplinesFailed == 0
                ? "MegaPro synchronization completed; empty upstream results preserved existing books"
                : "MegaPro synchronization completed with upstream errors; existing books were preserved for failed disciplines";
        return new MegaProSyncReport(
                disciplinesSynchronized,
                disciplinesPreserved,
                disciplinesFailed,
                booksCached,
                megaProResourceCacheRepository.count(),
                syncedAt,
                message
        );
    }

    private MegaProSyncReport synchronizeDatabaseCatalog() {
        var sourceRecords = megaProDatabaseCatalog.loadCatalog();
        var recordsByCacheId = new LinkedHashMap<String, MegaProCatalogRecord>();
        for (var record : sourceRecords) {
            if (record == null || normalized(record.title()) == null) {
                continue;
            }
            recordsByCacheId.putIfAbsent(databaseCacheId(record), record);
        }

        if (recordsByCacheId.isEmpty()) {
            log.warn("megapro_database_sync_empty existingBooksPreserved={}", megaProResourceCacheRepository.count());
            return syncReport(
                    0,
                    databaseDisciplineCount(megaProResourceCacheRepository.findByIdStartingWith(DATABASE_CACHE_ID_PREFIX)),
                    0,
                    0,
                    "MegaPro database returned no valid books; existing catalog was preserved"
            );
        }

        var syncedAt = Instant.now();
        var existing = megaProResourceCacheRepository.findAll();
        var existingById = existing.stream().collect(java.util.stream.Collectors.toMap(
                MegaProResourceCacheEntity::getId,
                item -> item
        ));
        var synchronizedEntities = new ArrayList<MegaProResourceCacheEntity>(recordsByCacheId.size());
        var synchronizedIds = new LinkedHashSet<String>();

        recordsByCacheId.forEach((cacheId, record) -> {
            var entity = existingById.getOrDefault(cacheId, new MegaProResourceCacheEntity());
            var discipline = valueOrDefault(record.discipline(), "MegaPro catalog");
            entity.setId(cacheId);
            entity.setCourseId(databaseCourseId(record.discipline()));
            entity.setDiscipline(bounded(discipline, 1000));
            entity.setDisciplineTagsCsv(bounded(normalizeTags(record.disciplineTagsCsv()), 4000));
            entity.setExternalId(bounded(valueOrDefault(record.externalId(), derivedExternalId(record)), 255));
            entity.setTitle(bounded(record.title().trim(), 2000));
            entity.setAuthor(bounded(normalized(record.author()), 2000));
            entity.setIsbn(bounded(normalized(record.isbn()), 255));
            entity.setPublicationYear(bounded(normalized(record.publicationYear()), 16));
            entity.setUrl(bounded(normalized(record.url()), 2000));
            entity.setType(bounded(normalized(record.resourceType()), 255));
            entity.setLanguage(bounded(normalized(record.language()), 128));
            entity.setSyncedAt(syncedAt);
            synchronizedEntities.add(entity);
            synchronizedIds.add(cacheId);
        });

        megaProResourceCacheRepository.saveAll(synchronizedEntities);
        var stale = existing.stream()
                .filter(item -> !synchronizedIds.contains(item.getId()))
                .toList();
        if (!stale.isEmpty()) {
            megaProResourceCacheRepository.deleteAllInBatch(stale);
        }

        var disciplineCount = recordsByCacheId.values().stream()
                .map(MegaProCatalogRecord::discipline)
                .map(this::normalized)
                .map(value -> value == null ? "MegaPro catalog" : value)
                .distinct()
                .count();
        log.info(
                "megapro_database_sync_completed books={} disciplines={} removed={}",
                synchronizedEntities.size(),
                disciplineCount,
                stale.size()
        );
        return new MegaProSyncReport(
                Math.toIntExact(disciplineCount),
                0,
                0,
                synchronizedEntities.size(),
                megaProResourceCacheRepository.count(),
                syncedAt,
                "MegaPro database catalog synchronized successfully"
        );
    }

    @Transactional(readOnly = true)
    public byte[] exportRequests(CurrentUser user) {
        return libraryRequestService.exportRequestsForLibrary(user);
    }

    private BookSearchResult toBookSearchResult(MegaProResourceCacheEntity item) {
        return new BookSearchResult(
                item.getExternalId(),
                item.getTitle(),
                item.getAuthor(),
                item.getPublicationYear(),
                item.getIsbn(),
                item.getUrl(),
                item.getType(),
                item.getLanguage(),
                item.getDiscipline(),
                CourseMetadataSupport.parseCsv(item.getDisciplineTagsCsv()),
                item.getSyncedAt()
        );
    }

    private List<MegaProBook> deduplicateValidBooks(List<MegaProBook> books) {
        if (books == null || books.isEmpty()) {
            return List.of();
        }

        var uniqueBooks = new LinkedHashMap<String, MegaProBook>();
        for (var book : books) {
            if (book == null || normalized(book.title()) == null) {
                continue;
            }
            var key = normalized(book.externalId());
            if (key == null) {
                key = normalizeForSearch(book.title() + " " + safe(book.author()));
            }
            uniqueBooks.putIfAbsent(key, book);
        }
        return List.copyOf(uniqueBooks.values());
    }

    private String databaseCacheId(MegaProCatalogRecord record) {
        return DATABASE_CACHE_ID_PREFIX + digest(databaseIdentity(record)).substring(0, 40);
    }

    private String databaseCourseId(String discipline) {
        var normalizedDiscipline = normalized(discipline);
        return normalizedDiscipline == null
                ? DATABASE_CATALOG_COURSE_ID
                : "megapro-db-discipline-" + digest(normalizedDiscipline).substring(0, 32);
    }

    private String databaseIdentity(MegaProCatalogRecord record) {
        var externalId = normalized(record.externalId());
        return externalId == null
                ? String.join("|", List.of(
                        safe(normalized(record.title())),
                        safe(normalized(record.author())),
                        safe(normalized(record.isbn())),
                        safe(normalized(record.publicationYear()))
                ))
                : externalId;
    }

    private String derivedExternalId(MegaProCatalogRecord record) {
        return "derived-" + digest(databaseIdentity(record));
    }

    private String digest(String value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String normalizeTags(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return CourseMetadataSupport.toCsv(CourseMetadataSupport.parseCsv(value.replace(';', '|')));
    }

    private String valueOrDefault(String value, String fallback) {
        var result = normalized(value);
        return result == null ? fallback : result;
    }

    private String bounded(String value, int maxLength) {
        return value == null || value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private int databaseDisciplineCount(List<MegaProResourceCacheEntity> items) {
        return Math.toIntExact(items.stream()
                .map(MegaProResourceCacheEntity::getCourseId)
                .distinct()
                .count());
    }

    private MegaProSyncReport syncReport(
            int disciplinesSynchronized,
            int disciplinesPreserved,
            int disciplinesFailed,
            int booksCached,
            String message
    ) {
        return new MegaProSyncReport(
                disciplinesSynchronized,
                disciplinesPreserved,
                disciplinesFailed,
                booksCached,
                megaProResourceCacheRepository.count(),
                Instant.now(),
                message
        );
    }

    private String normalized(String value) {
        if (value == null) {
            return null;
        }
        var result = value.trim();
        return result.isBlank() ? null : result;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String normalizeForSearch(String value) {
        return safe(value)
                .toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String likePattern(String value) {
        return "%" + normalizeForSearch(value)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_") + "%";
    }

    public record BookSearchResult(
            String externalId,
            String title,
            String author,
            String year,
            String isbn,
            String url,
            String type,
            String language,
            String discipline,
            List<String> disciplineTags,
            Instant syncedAt
    ) {
    }

    public record MegaProSyncReport(
            int disciplinesSynchronized,
            int disciplinesPreserved,
            int disciplinesFailed,
            int booksCached,
            long totalBooksCached,
            Instant syncedAt,
            String message
    ) {
    }

    public record MegaProCatalogStatus(
            String state,
            boolean integrationEnabled,
            boolean synchronizationEnabled,
            String source,
            boolean demoDataEnabled,
            long booksCached,
            long disciplinesWithBooks,
            long activeDisciplines,
            Instant lastSyncedAt,
            String message
    ) {
    }
}

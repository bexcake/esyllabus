package kz.iqadam.esyllabus.syllabus.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import kz.iqadam.esyllabus.integration.megapro.MegaProClient;
import kz.iqadam.esyllabus.integration.megapro.MegaProBook;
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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class LibraryService {

    private static final Logger log = LoggerFactory.getLogger(LibraryService.class);

    private final MegaProClient megaProClient;
    private final MegaProProperties megaProProperties;
    private final CourseRepository courseRepository;
    private final MegaProResourceCacheRepository megaProResourceCacheRepository;
    private final LibraryRequestService libraryRequestService;

    public LibraryService(
            MegaProClient megaProClient,
            MegaProProperties megaProProperties,
            CourseRepository courseRepository,
            MegaProResourceCacheRepository megaProResourceCacheRepository,
            LibraryRequestService libraryRequestService
    ) {
        this.megaProClient = megaProClient;
        this.megaProProperties = megaProProperties;
        this.courseRepository = courseRepository;
        this.megaProResourceCacheRepository = megaProResourceCacheRepository;
        this.libraryRequestService = libraryRequestService;
    }

    @Transactional(readOnly = true)
    public List<BookSearchResult> searchBooks(String query, int limit) {
        var normalizedQuery = normalized(query);
        int normalizedLimit = Math.max(1, Math.min(limit, 100));
        var cached = megaProResourceCacheRepository.findAll().stream()
                .filter(item -> normalizedQuery == null || matchesQuery(item, normalizedQuery))
                .sorted(Comparator.comparing(MegaProResourceCacheEntity::getSyncedAt).reversed()
                        .thenComparing(MegaProResourceCacheEntity::getTitle, String.CASE_INSENSITIVE_ORDER))
                .limit(normalizedLimit)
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
        var cachedBooks = megaProResourceCacheRepository.findAll();
        long activeDisciplines = courseRepository.findAll().stream()
                .filter(course -> course.isActive())
                .count();
        long disciplinesWithBooks = cachedBooks.stream()
                .map(MegaProResourceCacheEntity::getCourseId)
                .distinct()
                .count();
        var lastSyncedAt = cachedBooks.stream()
                .map(MegaProResourceCacheEntity::getSyncedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);

        String state;
        String message;
        if (!cachedBooks.isEmpty()) {
            state = "READY";
            message = megaProProperties.demoDataEnabled()
                    ? "MegaPro demo catalog is available from the local database"
                    : "MegaPro catalog is available from the local database";
        } else if (!megaProProperties.enabled()) {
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
                megaProProperties.enabled(),
                megaProProperties.syncEnabled(),
                catalogSource(),
                megaProProperties.demoDataEnabled(),
                cachedBooks.size(),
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
        return megaProProperties.enabled() ? "API_CACHE" : "LOCAL_CACHE";
    }

    @Transactional(readOnly = true)
    public List<DisciplineCatalogItemResponse> getDisciplines(String search) {
        var normalizedSearch = normalized(search);
        var cachedByCourseId = megaProResourceCacheRepository.findAll().stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        MegaProResourceCacheEntity::getCourseId,
                        LinkedHashMap::new,
                        java.util.stream.Collectors.toList()
                ));
        var result = new ArrayList<DisciplineCatalogItemResponse>();
        var representedCourseIds = new LinkedHashSet<String>();

        courseRepository.findAll().stream()
                .filter(course -> course.isActive())
                .forEach(course -> {
                    representedCourseIds.add(course.getId());
                    var cached = cachedByCourseId.getOrDefault(course.getId(), List.of());
                    result.add(new DisciplineCatalogItemResponse(
                            course.getId(),
                            course.getTitle(),
                            course.getCode(),
                            course.getProgram(),
                            course.getSchoolId(),
                            CourseMetadataSupport.parseCsv(course.getDisciplineTagsCsv()),
                            cached.size(),
                            latestSync(cached)
                    ));
                });

        cachedByCourseId.forEach((courseId, cached) -> {
            if (representedCourseIds.contains(courseId) || cached.isEmpty()) {
                return;
            }
            var tags = cached.stream()
                    .flatMap(item -> CourseMetadataSupport.parseCsv(item.getDisciplineTagsCsv()).stream())
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            result.add(new DisciplineCatalogItemResponse(
                    courseId,
                    cached.getFirst().getDiscipline(),
                    "",
                    megaProProperties.demoDataEnabled() ? "MegaPro demo catalog" : "MegaPro catalog",
                    null,
                    List.copyOf(tags),
                    cached.size(),
                    latestSync(cached)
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

        for (var item : megaProResourceCacheRepository.findAll()) {
            for (var tag : CourseMetadataSupport.parseCsv(item.getDisciplineTagsCsv())) {
                var normalizedTag = normalized(tag);
                if (normalizedTag == null) {
                    continue;
                }
                countsByTag.merge(normalizedTag, 1L, Long::sum);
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

    @Transactional(readOnly = true)
    public byte[] exportRequests(CurrentUser user) {
        return libraryRequestService.exportRequestsForLibrary(user);
    }

    private boolean matchesQuery(MegaProResourceCacheEntity entity, String query) {
        var tags = CourseMetadataSupport.parseCsv(entity.getDisciplineTagsCsv());
        var searchable = normalizeForSearch(String.join(" ", List.of(
                safe(entity.getTitle()),
                safe(entity.getAuthor()),
                safe(entity.getIsbn()),
                safe(entity.getLanguage()),
                safe(entity.getDiscipline()),
                String.join(" ", tags)
        )));
        return searchable.contains(normalizeForSearch(query));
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

    private Instant latestSync(List<MegaProResourceCacheEntity> items) {
        return items.stream()
                .map(MegaProResourceCacheEntity::getSyncedAt)
                .max(Comparator.naturalOrder())
                .orElse(null);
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

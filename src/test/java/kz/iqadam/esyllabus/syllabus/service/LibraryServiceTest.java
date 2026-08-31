package kz.iqadam.esyllabus.syllabus.service;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import kz.iqadam.esyllabus.integration.megapro.MegaProBook;
import kz.iqadam.esyllabus.integration.megapro.MegaProClient;
import kz.iqadam.esyllabus.integration.megapro.MegaProProperties;
import kz.iqadam.esyllabus.integration.megapro.MegaProResourceCacheEntity;
import kz.iqadam.esyllabus.integration.megapro.MegaProResourceCacheRepository;
import kz.iqadam.esyllabus.requests.service.LibraryRequestService;
import kz.iqadam.esyllabus.syllabus.persistence.CourseEntity;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LibraryServiceTest {

    @Mock
    private MegaProClient megaProClient;

    @Mock
    private CourseRepository courseRepository;

    @Mock
    private MegaProResourceCacheRepository cacheRepository;

    @Mock
    private LibraryRequestService libraryRequestService;

    private LibraryService libraryService;
    private CourseEntity course;

    @BeforeEach
    void setUp() {
        var properties = new MegaProProperties(
                true,
                URI.create("https://megapro.example"),
                "/api/books/search",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                "X-Api-Key",
                "test",
                true,
                "0 0 3 * * *",
                12,
                false
        );
        libraryService = new LibraryService(
                megaProClient,
                properties,
                courseRepository,
                cacheRepository,
                libraryRequestService
        );

        course = new CourseEntity();
        course.setId("course-1");
        course.setTitle("Software Quality Assurance");
        course.setDisciplineTagsCsv("quality assurance,testing");
        when(courseRepository.findAll()).thenReturn(List.of(course));
    }

    @Test
    void preservesExistingBooksWhenUpstreamReturnsEmptyList() {
        when(megaProClient.searchBooks(course.getTitle(), 12)).thenReturn(List.of());
        when(cacheRepository.count()).thenReturn(7L);

        var report = libraryService.synchronizeAllCoursesFromMegaPro();

        assertThat(report.disciplinesSynchronized()).isZero();
        assertThat(report.disciplinesPreserved()).isEqualTo(1);
        assertThat(report.disciplinesFailed()).isZero();
        assertThat(report.totalBooksCached()).isEqualTo(7);
        verify(cacheRepository, never()).deleteByCourseId(any());
        verify(cacheRepository, never()).save(any());
    }

    @Test
    void preservesExistingBooksWhenUpstreamRequestFails() {
        when(megaProClient.searchBooks(course.getTitle(), 12))
                .thenThrow(new IllegalStateException("upstream unavailable"));
        when(cacheRepository.count()).thenReturn(7L);

        var report = libraryService.synchronizeAllCoursesFromMegaPro();

        assertThat(report.disciplinesSynchronized()).isZero();
        assertThat(report.disciplinesFailed()).isEqualTo(1);
        assertThat(report.totalBooksCached()).isEqualTo(7);
        verify(cacheRepository, never()).deleteByCourseId(any());
        verify(cacheRepository, never()).save(any());
    }

    @Test
    void replacesCourseCacheOnlyAfterReceivingValidBooks() {
        var validBook = new MegaProBook(
                "book-1",
                "Software Testing",
                "Ron Patton",
                "2024",
                "https://megapro.example/books/1",
                "Textbook"
        );
        var duplicateBook = new MegaProBook(
                "book-1",
                "Software Testing duplicate",
                "Ron Patton",
                "2024",
                "https://megapro.example/books/1-copy",
                "Textbook"
        );
        var invalidBook = new MegaProBook("book-2", " ", null, null, null, null);
        when(megaProClient.searchBooks(course.getTitle(), 12))
                .thenReturn(List.of(validBook, duplicateBook, invalidBook));
        when(cacheRepository.count()).thenReturn(1L);

        var report = libraryService.synchronizeAllCoursesFromMegaPro();

        assertThat(report.disciplinesSynchronized()).isEqualTo(1);
        assertThat(report.booksCached()).isEqualTo(1);
        verify(cacheRepository).deleteByCourseId("course-1");
        var entity = ArgumentCaptor.forClass(MegaProResourceCacheEntity.class);
        verify(cacheRepository, times(1)).save(entity.capture());
        assertThat(entity.getValue().getTitle()).isEqualTo("Software Testing");
        assertThat(entity.getValue().getDiscipline()).isEqualTo(course.getTitle());
    }

    @Test
    void buildsDisciplineCatalogWithoutOneDatabaseQueryPerCourse() {
        var cachedBook = new MegaProResourceCacheEntity();
        cachedBook.setCourseId(course.getId());
        cachedBook.setSyncedAt(java.time.Instant.parse("2026-08-29T08:00:00Z"));
        when(cacheRepository.findAll()).thenReturn(List.of(cachedBook));

        var disciplines = libraryService.getDisciplines(null);

        assertThat(disciplines).hasSize(1);
        assertThat(disciplines.getFirst().synchronizedBooks()).isEqualTo(1);
        verify(cacheRepository).findAll();
        verify(cacheRepository, never()).findByCourseId(any());
        verifyNoInteractions(megaProClient);
    }
}

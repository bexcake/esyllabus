package kz.iqadam.esyllabus.integration.megapro;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MegaProResourceCacheRepository extends JpaRepository<MegaProResourceCacheEntity, String> {

    List<MegaProResourceCacheEntity> findByCourseId(String courseId);

    Optional<MegaProResourceCacheEntity> findByExternalId(String externalId);

    List<MegaProResourceCacheEntity> findByExternalIdStartingWith(String prefix);

    List<MegaProResourceCacheEntity> findByIdStartingWith(String prefix);

    void deleteByCourseId(String courseId);

    Optional<MegaProResourceCacheEntity> findFirstByOrderBySyncedAtDesc();

    @Query("select count(distinct item.courseId) from MegaProResourceCacheEntity item")
    long countDistinctCourseIds();

    @Query("""
            select item.disciplineTagsCsv as tagsCsv, count(item) as booksCount
            from MegaProResourceCacheEntity item
            where item.disciplineTagsCsv is not null and item.disciplineTagsCsv <> ''
            group by item.disciplineTagsCsv
            """)
    List<TagSetAggregate> aggregateTagSets();

    @Query("""
            select item from MegaProResourceCacheEntity item
            where replace(lower(coalesce(item.title, '')), 'ё', 'е') like :pattern escape '!'
               or replace(lower(coalesce(item.author, '')), 'ё', 'е') like :pattern escape '!'
               or replace(lower(coalesce(item.isbn, '')), 'ё', 'е') like :pattern escape '!'
               or replace(lower(coalesce(item.language, '')), 'ё', 'е') like :pattern escape '!'
               or replace(lower(coalesce(item.discipline, '')), 'ё', 'е') like :pattern escape '!'
               or replace(lower(coalesce(item.disciplineTagsCsv, '')), 'ё', 'е') like :pattern escape '!'
            order by item.syncedAt desc, lower(item.title)
            """)
    List<MegaProResourceCacheEntity> search(@Param("pattern") String pattern, Pageable pageable);

    @Query("""
            select item.courseId as courseId,
                   min(item.discipline) as discipline,
                   min(item.disciplineTagsCsv) as disciplineTagsCsv,
                   count(item) as bookCount,
                   max(item.syncedAt) as syncedAt
            from MegaProResourceCacheEntity item
            group by item.courseId
            """)
    List<DisciplineAggregate> aggregateByDiscipline();

    interface DisciplineAggregate {
        String getCourseId();

        String getDiscipline();

        String getDisciplineTagsCsv();

        long getBookCount();

        Instant getSyncedAt();
    }

    interface TagSetAggregate {
        String getTagsCsv();

        long getBooksCount();
    }
}

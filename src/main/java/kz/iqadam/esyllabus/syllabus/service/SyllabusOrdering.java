package kz.iqadam.esyllabus.syllabus.service;

import java.util.Comparator;
import kz.iqadam.esyllabus.syllabus.api.CourseCatalogItemResponse;
import kz.iqadam.esyllabus.syllabus.model.SyllabusStatus;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusEntity;

final class SyllabusOrdering {

    private SyllabusOrdering() {
    }

    static Comparator<CourseCatalogItemResponse> courseCatalog() {
        return Comparator
                .comparing((CourseCatalogItemResponse item) -> !isPublished(item.status()))
                .thenComparing(
                        CourseCatalogItemResponse::title,
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                );
    }

    static Comparator<SyllabusEntity> personalSyllabi() {
        return Comparator
                .comparing((SyllabusEntity item) -> item.getStatus() != SyllabusStatus.PUBLISHED)
                .thenComparing(
                        SyllabusEntity::getUpdatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
    }

    private static boolean isPublished(String status) {
        return SyllabusStatus.PUBLISHED.frontendValue().equalsIgnoreCase(status == null ? "" : status.trim());
    }
}

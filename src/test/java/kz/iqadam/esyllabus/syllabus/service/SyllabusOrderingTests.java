package kz.iqadam.esyllabus.syllabus.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import kz.iqadam.esyllabus.syllabus.api.CourseCatalogItemResponse;
import kz.iqadam.esyllabus.syllabus.model.SyllabusStatus;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusEntity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SyllabusOrderingTests {

    @Test
    void putsPublishedCatalogItemsBeforeDraftsAndThenSortsByTitle() {
        var items = new ArrayList<>(List.of(
                course("Alpha draft", "Draft"),
                course("Zulu published", "Published"),
                course("Beta published", "Published")
        ));

        items.sort(SyllabusOrdering.courseCatalog());

        assertThat(items)
                .extracting(CourseCatalogItemResponse::title)
                .containsExactly("Beta published", "Zulu published", "Alpha draft");
    }

    @Test
    void putsPublishedPersonalSyllabiFirstAndKeepsNewestFirstWithinStatus() {
        var items = new ArrayList<>(List.of(
                syllabus("new draft", SyllabusStatus.DRAFT, "2026-08-31T12:00:00Z"),
                syllabus("old published", SyllabusStatus.PUBLISHED, "2026-08-30T12:00:00Z"),
                syllabus("new published", SyllabusStatus.PUBLISHED, "2026-08-31T10:00:00Z")
        ));

        items.sort(SyllabusOrdering.personalSyllabi());

        assertThat(items)
                .extracting(SyllabusEntity::getId)
                .containsExactly("new published", "old published", "new draft");
    }

    private CourseCatalogItemResponse course(String title, String status) {
        return new CourseCatalogItemResponse(
                title,
                title,
                title,
                title,
                title,
                title,
                "Program",
                "school-1",
                "Bachelor",
                "2026-2027",
                "Autumn",
                "English",
                5,
                status,
                List.of(),
                List.of(),
                null
        );
    }

    private SyllabusEntity syllabus(String id, SyllabusStatus status, String updatedAt) {
        var syllabus = new SyllabusEntity();
        syllabus.setId(id);
        syllabus.setStatus(status);
        syllabus.setUpdatedAt(Instant.parse(updatedAt));
        return syllabus;
    }
}

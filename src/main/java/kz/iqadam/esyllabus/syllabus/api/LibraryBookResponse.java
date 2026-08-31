package kz.iqadam.esyllabus.syllabus.api;

import java.time.Instant;
import java.util.List;

public record LibraryBookResponse(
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

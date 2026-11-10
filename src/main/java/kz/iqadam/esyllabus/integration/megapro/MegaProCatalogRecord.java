package kz.iqadam.esyllabus.integration.megapro;

public record MegaProCatalogRecord(
        String externalId,
        String title,
        String author,
        String isbn,
        String publicationYear,
        String language,
        String resourceType,
        String url,
        String discipline,
        String disciplineTagsCsv
) {
}

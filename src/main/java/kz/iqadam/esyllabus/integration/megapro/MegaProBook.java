package kz.iqadam.esyllabus.integration.megapro;

public record MegaProBook(
        String externalId,
        String title,
        String author,
        String year,
        String url,
        String type,
        String isbn,
        String language
) {

    public MegaProBook(String externalId, String title, String author, String year, String url, String type) {
        this(externalId, title, author, year, url, type, null, null);
    }
}

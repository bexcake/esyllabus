package kz.iqadam.esyllabus.integration.megapro;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

@Entity
@Table(name = "megapro_cache", indexes = {
        @Index(name = "idx_megapro_cache_course_id", columnList = "course_id"),
        @Index(name = "idx_megapro_cache_external_id", columnList = "external_id"),
        @Index(name = "idx_megapro_cache_synced_at", columnList = "synced_at")
})
public class MegaProResourceCacheEntity {

    @Id
    @Column(length = 64, nullable = false)
    private String id;

    @Column(length = 128, nullable = false)
    private String courseId;

    @Column(length = 1000, nullable = false)
    private String discipline;

    @Column(length = 4000)
    private String disciplineTagsCsv;

    @Column(length = 255)
    private String externalId;

    @Column(length = 2000, nullable = false)
    private String title;

    @Column(length = 2000)
    private String author;

    @Column(length = 255)
    private String isbn;

    @Column(name = "publication_year", length = 16)
    private String publicationYear;

    @Column(length = 2000)
    private String url;

    @Column(length = 255)
    private String type;

    @Column(length = 128)
    private String language;

    @Column(nullable = false)
    private Instant syncedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCourseId() {
        return courseId;
    }

    public void setCourseId(String courseId) {
        this.courseId = courseId;
    }

    public String getDiscipline() {
        return discipline;
    }

    public void setDiscipline(String discipline) {
        this.discipline = discipline;
    }

    public String getDisciplineTagsCsv() {
        return disciplineTagsCsv;
    }

    public void setDisciplineTagsCsv(String disciplineTagsCsv) {
        this.disciplineTagsCsv = disciplineTagsCsv;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public String getIsbn() {
        return isbn;
    }

    public void setIsbn(String isbn) {
        this.isbn = isbn;
    }

    public String getPublicationYear() {
        return publicationYear;
    }

    public void setPublicationYear(String publicationYear) {
        this.publicationYear = publicationYear;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public Instant getSyncedAt() {
        return syncedAt;
    }

    public void setSyncedAt(Instant syncedAt) {
        this.syncedAt = syncedAt;
    }
}

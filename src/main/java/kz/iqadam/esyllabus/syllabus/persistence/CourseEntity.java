package kz.iqadam.esyllabus.syllabus.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "courses")
public class CourseEntity {

    @Id
    @Column(length = 128, nullable = false)
    private String id;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(length = 255)
    private String titleKk;

    @Column(length = 255)
    private String titleRu;

    @Column(length = 255)
    private String titleEn;

    @Column(nullable = false, length = 64)
    private String code;

    @Column(nullable = false, length = 255)
    private String program;

    @Column(length = 128)
    private String schoolId;

    @Column(nullable = false, length = 255)
    private String degreeLevel;

    @Column(nullable = false, length = 255)
    private String academicYear;

    @Column(nullable = false, length = 255)
    private String trimester;

    @Column(nullable = false, length = 255)
    private String languageOfInstruction;

    @Column(nullable = false)
    private int credits;

    @Column(nullable = false, length = 2000)
    private String instructorsCsv;

    @Column(length = 2000)
    private String disciplineTagsCsv;

    @Column
    private Instant duSyncedAt;

    @Column
    private Instant duDeletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getTitleKk() {
        return titleKk;
    }

    public void setTitleKk(String titleKk) {
        this.titleKk = titleKk;
    }

    public String getTitleRu() {
        return titleRu;
    }

    public void setTitleRu(String titleRu) {
        this.titleRu = titleRu;
    }

    public String getTitleEn() {
        return titleEn;
    }

    public void setTitleEn(String titleEn) {
        this.titleEn = titleEn;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getProgram() {
        return program;
    }

    public void setProgram(String program) {
        this.program = program;
    }

    public String getSchoolId() {
        return schoolId;
    }

    public void setSchoolId(String schoolId) {
        this.schoolId = schoolId;
    }

    public String getDegreeLevel() {
        return degreeLevel;
    }

    public void setDegreeLevel(String degreeLevel) {
        this.degreeLevel = degreeLevel;
    }

    public String getAcademicYear() {
        return academicYear;
    }

    public void setAcademicYear(String academicYear) {
        this.academicYear = academicYear;
    }

    public String getTrimester() {
        return trimester;
    }

    public void setTrimester(String trimester) {
        this.trimester = trimester;
    }

    public String getLanguageOfInstruction() {
        return languageOfInstruction;
    }

    public void setLanguageOfInstruction(String languageOfInstruction) {
        this.languageOfInstruction = languageOfInstruction;
    }

    public int getCredits() {
        return credits;
    }

    public void setCredits(int credits) {
        this.credits = credits;
    }

    public String getInstructorsCsv() {
        return instructorsCsv;
    }

    public void setInstructorsCsv(String instructorsCsv) {
        this.instructorsCsv = instructorsCsv;
    }

    public String getDisciplineTagsCsv() {
        return disciplineTagsCsv;
    }

    public void setDisciplineTagsCsv(String disciplineTagsCsv) {
        this.disciplineTagsCsv = disciplineTagsCsv;
    }

    public Instant getDuSyncedAt() {
        return duSyncedAt;
    }

    public void setDuSyncedAt(Instant duSyncedAt) {
        this.duSyncedAt = duSyncedAt;
    }

    public Instant getDuDeletedAt() {
        return duDeletedAt;
    }

    public void setDuDeletedAt(Instant duDeletedAt) {
        this.duDeletedAt = duDeletedAt;
    }

    public boolean isActive() {
        return duDeletedAt == null;
    }
}

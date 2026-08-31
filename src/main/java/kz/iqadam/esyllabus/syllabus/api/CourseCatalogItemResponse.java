package kz.iqadam.esyllabus.syllabus.api;

public record CourseCatalogItemResponse(
        String id,
        String title,
        String titleKk,
        String titleRu,
        String titleEn,
        String code,
        String program,
        String schoolId,
        String degreeLevel,
        String academicYear,
        String trimester,
        String languageOfInstruction,
        int credits,
        String status,
        java.util.List<String> instructors,
        java.util.List<String> disciplineTags,
        String syllabusId
) {
}

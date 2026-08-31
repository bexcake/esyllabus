package kz.iqadam.esyllabus.directory.api;

public record ProgramDirectoryResponse(
        String id,
        String code,
        String name,
        String nameKk,
        String nameRu,
        String nameEn,
        String degreeLevel,
        String schoolId,
        String schoolName
) {
}

package kz.iqadam.esyllabus.directory.api;

public record StaffAssignmentResponse(
        String id,
        Long organizationId,
        Long departmentTypeId,
        String schoolId,
        String schoolName,
        Long positionId,
        String positionTitle,
        Long statusId,
        String status,
        boolean active
) {
}

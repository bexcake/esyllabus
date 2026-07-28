package kz.iqadam.esyllabus.directory.api;

import java.util.List;

public record StaffPickerOptionResponse(
        String username,
        String fullName,
        String email,
        String positionTitle,
        String schoolId,
        String schoolName,
        String role,
        List<StaffAssignmentResponse> schoolAssignments
) {
}

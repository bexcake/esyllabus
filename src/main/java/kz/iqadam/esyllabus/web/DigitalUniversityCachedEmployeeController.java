package kz.iqadam.esyllabus.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DigitalUniversityCachedEmployeeController {

    private final StaffProfileRepository staffProfileRepository;
    private final StaffAssignmentRepository staffAssignmentRepository;
    private final ObjectMapper objectMapper;

    public DigitalUniversityCachedEmployeeController(
            StaffProfileRepository staffProfileRepository,
            StaffAssignmentRepository staffAssignmentRepository,
            ObjectMapper objectMapper
    ) {
        this.staffProfileRepository = staffProfileRepository;
        this.staffAssignmentRepository = staffAssignmentRepository;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/api/v1/user/employees")
    public Map<String, Object> getCachedEmployees(
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        var normalizedSchoolId = schoolId == null ? null : String.valueOf(schoolId);
        var normalizedSearch = normalized(search);
        var normalizedPage = Math.max(0, page);
        var normalizedSize = Math.max(1, Math.min(size, 500));
        var assignmentsByProfile = staffAssignmentRepository.findAll().stream()
                .filter(StaffAssignmentEntity::isActiveSchoolAssignment)
                .collect(Collectors.groupingBy(
                        StaffAssignmentEntity::getStaffProfileId,
                        LinkedHashMap::new,
                        Collectors.toList()
                ));

        var filtered = staffProfileRepository.findAll().stream()
                .filter(profile -> profile.getDuEmployeeId() != null)
                .filter(StaffProfileEntity::isActive)
                .filter(profile -> normalizedSchoolId == null
                        || hasSchool(
                                profile,
                                normalizedSchoolId,
                                assignmentsByProfile.getOrDefault(profile.getId(), List.of())
                        ))
                .filter(profile -> normalizedSearch == null
                        || searchable(
                                profile,
                                assignmentsByProfile.getOrDefault(profile.getId(), List.of())
                        ).contains(normalizedSearch))
                .sorted(Comparator.comparing(StaffProfileEntity::getFullName, String.CASE_INSENSITIVE_ORDER))
                .toList();

        var fromIndex = Math.min(normalizedPage * normalizedSize, filtered.size());
        var toIndex = Math.min(fromIndex + normalizedSize, filtered.size());
        var data = filtered.subList(fromIndex, toIndex).stream()
                .map(profile -> toEmployeeJson(
                        profile,
                        assignmentsByProfile.getOrDefault(profile.getId(), List.of())
                ))
                .toList();
        var totalPages = (int) Math.ceil(filtered.size() / (double) normalizedSize);

        return Map.of(
                "data", data,
                "items", data,
                "page", normalizedPage,
                "pageSize", normalizedSize,
                "number", normalizedPage,
                "size", normalizedSize,
                "totalElements", filtered.size(),
                "totalPages", totalPages
        );
    }

    private JsonNode toEmployeeJson(
            StaffProfileEntity profile,
            List<StaffAssignmentEntity> assignments
    ) {
        ObjectNode node = objectMapper.createObjectNode();
        if (profile.getDuRawJson() != null && !profile.getDuRawJson().isBlank()) {
            try {
                var raw = objectMapper.readTree(profile.getDuRawJson());
                if (raw.isObject()) {
                    node = (ObjectNode) raw.deepCopy();
                }
            } catch (Exception ignored) {
                node = objectMapper.createObjectNode();
            }
        }

        putIfMissing(node, "employeeId", profile.getDuEmployeeId());
        putIfMissing(node, "userId", profile.getDuUserId());
        putIfMissing(node, "email", profile.getEmail());
        putIfMissing(node, "fullName", profile.getFullName());
        putIfMissing(node, "schoolId", profile.getSchoolId());
        putIfMissing(node, "positionTitle", profile.getPositionTitle());
        putIfMissing(node, "role", profile.getRole() == null ? null : profile.getRole().name());
        node.set("schoolAssignments", objectMapper.valueToTree(assignments.stream()
                .map(assignment -> Map.of(
                        "schoolId", assignment.getSchoolId(),
                        "organizationId", assignment.getDuOrganizationId(),
                        "positionTitle", Objects.toString(assignment.getPositionTitle(), ""),
                        "status", Objects.toString(assignment.getStatusName(), "")
                ))
                .toList()));
        return node;
    }

    private void putIfMissing(ObjectNode node, String fieldName, Long value) {
        if (!node.hasNonNull(fieldName) && value != null) {
            node.put(fieldName, value);
        }
    }

    private void putIfMissing(ObjectNode node, String fieldName, String value) {
        if (!node.hasNonNull(fieldName) && value != null && !value.isBlank()) {
            node.put(fieldName, value);
        }
    }

    private boolean hasSchool(
            StaffProfileEntity profile,
            String schoolId,
            List<StaffAssignmentEntity> assignments
    ) {
        if (assignments.isEmpty()) {
            return schoolId.equals(profile.getSchoolId());
        }
        return assignments.stream().anyMatch(assignment -> schoolId.equals(assignment.getSchoolId()));
    }

    private String searchable(StaffProfileEntity profile, List<StaffAssignmentEntity> assignments) {
        var assignmentText = assignments.stream()
                .map(assignment -> Objects.toString(assignment.getOrganizationName(), "") + " "
                        + Objects.toString(assignment.getPositionTitle(), ""))
                .collect(Collectors.joining(" "));
        return String.join(" ", List.of(
                        Objects.toString(profile.getUsername(), ""),
                        Objects.toString(profile.getFullName(), ""),
                        Objects.toString(profile.getEmail(), ""),
                        Objects.toString(profile.getPositionTitle(), ""),
                        assignmentText
                ))
                .toLowerCase(java.util.Locale.ROOT);
    }

    private String normalized(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase(java.util.Locale.ROOT);
    }
}

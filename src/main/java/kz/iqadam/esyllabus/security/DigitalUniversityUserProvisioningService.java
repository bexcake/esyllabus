package kz.iqadam.esyllabus.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import kz.iqadam.esyllabus.directory.api.StaffAssignmentResponse;
import kz.iqadam.esyllabus.directory.model.StaffRole;
import kz.iqadam.esyllabus.directory.persistence.SchoolEntity;
import kz.iqadam.esyllabus.directory.persistence.SchoolRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileRepository;
import kz.iqadam.esyllabus.integration.digital.DigitalUniversityProperties;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DigitalUniversityUserProvisioningService {

    private static final String NO_SCHOOL_ID = "";

    private static final Set<String> LIBRARIAN_MARKERS = Set.of(
            "librarian", "library", "библиотек", "кітапхан"
    );
    private static final Set<String> TEACHER_MARKERS = Set.of(
            "teacher", "lecturer", "professor", "instructor", "tutor", "teaching assistant",
            "преподав", "лектор", "профессор", "доцент", "тьютор", "ассистент",
            "оқытушы", "дәріскер"
    );
    private static final Set<String> DISMISSED_STATUS_MARKERS = Set.of(
            "dismissed", "terminated", "fired", "\u0443\u0432\u043e\u043b\u0435\u043d",
            "\u0436\u04b1\u043c\u044b\u0441\u0442\u0430\u043d \u0431\u043e\u0441\u0430\u0442"
    );

    private final DigitalUniversityProperties properties;
    private final StaffProfileRepository staffProfileRepository;
    private final StaffAssignmentRepository staffAssignmentRepository;
    private final SchoolRepository schoolRepository;
    private final ObjectMapper objectMapper;

    public DigitalUniversityUserProvisioningService(
            DigitalUniversityProperties properties,
            StaffProfileRepository staffProfileRepository,
            StaffAssignmentRepository staffAssignmentRepository,
            SchoolRepository schoolRepository,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.staffProfileRepository = staffProfileRepository;
        this.staffAssignmentRepository = staffAssignmentRepository;
        this.schoolRepository = schoolRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AuthenticatedUser provision(DigitalUniversityJwtClaims claims, String bearerToken) {
        if (!properties.enabled()) {
            var roles = claims.roles().stream().map(RoleNormalizer::normalizeRole)
                    .filter(role -> !role.isBlank())
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            if (roles.isEmpty()) roles.add("EMPLOYEE");
            return new AuthenticatedUser(
                    claims.principal(),
                    claims.displayName(),
                    Set.copyOf(roles),
                    null,
                    claims.userId(),
                    claims.principal(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    objectMapper.createObjectNode(),
                    List.of(),
                    false
            );
        }

        var existing = findExistingProfile(claims);
        if (existing.isPresent()) {
            var profile = existing.get();
            var courseCatalogReadOnly = profile.getRole() == StaffRole.EMPLOYEE
                    && profile.getDuDeletedAt() == null && profile.getDuEmployeeId() != null
                    && claims.userId() != null && claims.userId().equals(profile.getDuUserId())
                    && staffAssignmentRepository.existsByStaffProfileIdAndEmploymentActiveTrueAndDeletedAtIsNull(profile.getId());
            if (profile.isActive() || courseCatalogReadOnly) {
                var raw = profile.getDuRawJson() == null ? objectMapper.createObjectNode() : readRawJson(profile.getDuRawJson());
                return toAuthenticatedUser(profile, claims, raw, courseCatalogReadOnly);
            }
        }

        return fallbackAuthenticatedUser(claims);
    }

    private Optional<StaffProfileEntity> findExistingProfile(DigitalUniversityJwtClaims claims) {
        return staffProfileRepository.findByDuUserId(claims.userId())
                .or(() -> staffProfileRepository.findByEmailIgnoreCase(claims.principal())
                        .filter(profile -> profile.getDuUserId() == null));
    }

    private AuthenticatedUser fallbackAuthenticatedUser(DigitalUniversityJwtClaims claims) {
        return new AuthenticatedUser(
                claims.principal(),
                claims.displayName(),
                Set.of("EMPLOYEE"),
                null,
                claims.userId(),
                claims.principal(),
                null,
                null,
                null,
                null,
                null,
                objectMapper.createObjectNode(),
                List.of(),
                false
        );
    }

    @Transactional
    public StaffProfileEntity upsertEmployee(JsonNode employee, String bearerToken, Instant cacheExpiresAt, Instant syncedAt) {
        return upsertEmployee(employee, bearerToken, cacheExpiresAt, syncedAt, Set.of());
    }

    @Transactional
    public StaffProfileEntity upsertEmployee(
            JsonNode employee,
            String bearerToken,
            Instant cacheExpiresAt,
            Instant syncedAt,
            Set<Long> teachingEmployeeIds
    ) {
        return upsertEmployee(
                employee,
                bearerToken,
                cacheExpiresAt,
                syncedAt,
                teachingEmployeeIds,
                currentSchoolReferenceData()
        );
    }

    @Transactional
    public StaffProfileEntity upsertEmployee(
            JsonNode employee,
            String bearerToken,
            Instant cacheExpiresAt,
            Instant syncedAt,
            Set<Long> teachingEmployeeIds,
            SchoolReferenceData schoolReferenceData
    ) {
        var employeeId = requiredEmployeeId(employee);
        var userId = userId(employee);
        var email = normalized(employee.path("email").asText(null));
        var username = email == null ? "du-employee-" + employeeId : email;

        var entity = staffProfileRepository.findByDuEmployeeId(employeeId)
                .or(() -> userId == null ? java.util.Optional.empty() : staffProfileRepository.findByDuUserId(userId))
                .or(() -> email == null ? java.util.Optional.empty() : staffProfileRepository.findByEmailIgnoreCase(email))
                .orElseGet(StaffProfileEntity::new);

        if (entity.getId() == null || entity.getId().isBlank()) {
            entity.setId("du-employee-" + employeeId);
        }

        var assignments = assignmentSnapshots(employee, employeeId, schoolReferenceData);
        assignments = withSchoolHeadAssignments(
                employeeId,
                userId,
                username,
                assignments,
                schoolReferenceData
        );
        assignments.stream()
                .filter(AssignmentSnapshot::schoolAssignment)
                .forEach(assignment -> ensureSchool(assignment.raw(), assignment.schoolId()));
        var role = resolveRole(employeeId, username, assignments, teachingEmployeeIds);
        var primaryAssignment = primaryAssignment(employeeId, username, assignments);
        var schoolId = primaryAssignment
                .map(AssignmentSnapshot::schoolId)
                .orElse(NO_SCHOOL_ID);

        entity.setUsername(username);
        entity.setFullName(fullName(employee, username));
        entity.setEmail(email == null ? username : email);
        entity.setWorkplace(primaryAssignment.map(AssignmentSnapshot::organizationName).orElse(null));
        entity.setCabinet(entity.getCabinet());
        entity.setPositionTitle(primaryAssignment.map(AssignmentSnapshot::positionTitle).orElse(null));
        entity.setSchoolId(schoolId);
        entity.setRole(role);
        entity.setDuEmployeeId(employeeId);
        entity.setDuUserId(userId);
        entity.setDuRawJson(writeJson(employee));
        entity.setDuSyncedAt(syncedAt);
        entity.setDuCacheExpiresAt(cacheExpiresAt);
        entity.setDuDeletedAt(null);
        entity.setDuEmploymentActive(isEligibleForEsyllabus(role, assignments));
        entity.setDuTeachingLoad(teachingEmployeeIds.contains(employeeId));
        var saved = staffProfileRepository.save(entity);
        synchronizeAssignments(saved, assignments, syncedAt);
        return saved;
    }

    private AuthenticatedUser toAuthenticatedUser(
            StaffProfileEntity profile, DigitalUniversityJwtClaims claims, JsonNode employee, boolean courseCatalogReadOnly
    ) {
        var schoolId = normalized(profile.getSchoolId());
        var schoolName = schoolId == null
                ? null
                : schoolRepository.findById(schoolId).map(SchoolEntity::getName).orElse(schoolId);
        var assignments = getSchoolAssignmentResponses(profile.getId());
        var roles = Set.of(appRole(profile.getRole()));
        if (profile.getRole() == StaffRole.SCHOOL_DIRECTOR && profile.getDuEmployeeId() != null
                && claims.userId() != null && claims.userId().equals(profile.getDuUserId())
                && !assignments.isEmpty()
                && (profile.hasDuTeachingLoad() || assignments.stream()
                    .map(StaffAssignmentResponse::positionTitle)
                    .anyMatch(DigitalUniversityUserProvisioningService::isTeachingPosition))) {
            roles = Set.of("DIRECTOR", "TEACHER");
        }
        return new AuthenticatedUser(
                profile.getEmail(),
                profile.getFullName(),
                roles,
                profile.getDuEmployeeId(),
                profile.getDuUserId(),
                profile.getUsername(),
                schoolId,
                schoolName,
                profile.getPositionTitle(),
                primaryAssignment(profile).map(StaffAssignmentEntity::getStatusName)
                        .orElseGet(() -> namedRef(employee.path("status"))),
                profile.getDuSyncedAt(),
                employee,
                assignments,
                courseCatalogReadOnly
        );
    }

    @Transactional(readOnly = true)
    public List<StaffAssignmentResponse> getSchoolAssignmentResponses(String staffProfileId) {
        return staffAssignmentRepository.findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(staffProfileId)
                .stream()
                .filter(StaffAssignmentEntity::isActiveSchoolAssignment)
                .map(this::toAssignmentResponse)
                .toList();
    }

    private StaffRole resolveRole(
            Long employeeId,
            String username,
            List<AssignmentSnapshot> assignments,
            Set<Long> teachingEmployeeIds
    ) {
        var activeSchoolAssignments = assignments.stream()
                .filter(AssignmentSnapshot::activeSchoolAssignment)
                .toList();
        if (isSchoolHead(employeeId, username, activeSchoolAssignments)) {
            return StaffRole.SCHOOL_DIRECTOR;
        }

        var activePositions = assignments.stream()
                .filter(AssignmentSnapshot::employmentActive)
                .map(AssignmentSnapshot::searchablePosition)
                .toList();
        if (activePositions.stream()
                .anyMatch(position -> containsAny(position, LIBRARIAN_MARKERS))) {
            return StaffRole.LIBRARIAN;
        }
        if ((!activeSchoolAssignments.isEmpty() && teachingEmployeeIds.contains(employeeId))
                || activeSchoolAssignments.stream()
                .map(AssignmentSnapshot::searchablePosition)
                .anyMatch(position -> containsAny(position, TEACHER_MARKERS))) {
            return StaffRole.TEACHER;
        }
        return StaffRole.EMPLOYEE;
    }

    private boolean isSchoolHead(
            Long employeeId,
            String username,
            List<AssignmentSnapshot> activeSchoolAssignments
    ) {
        return activeSchoolAssignments.stream()
                .map(AssignmentSnapshot::schoolId)
                .map(schoolRepository::findById)
                .flatMap(Optional::stream)
                .anyMatch(school -> employeeId.equals(school.getDuHeadEmployeeId())
                        || username.equalsIgnoreCase(school.getDirectorUsername())
                        || ("du-employee-" + employeeId).equalsIgnoreCase(school.getDirectorUsername()));
    }

    private List<AssignmentSnapshot> assignmentSnapshots(
            JsonNode employee,
            Long employeeId,
            SchoolReferenceData schoolReferenceData
    ) {
        var result = new ArrayList<AssignmentSnapshot>();
        var jobInfo = employee.path("jobInfo");
        if (jobInfo.isArray()) {
            for (var job : jobInfo) {
                var department = job.path("department");
                if (longValue(department.path("id")) == null || !department.isObject()) {
                    continue;
                }
                var assignment = (com.fasterxml.jackson.databind.node.ObjectNode) department.deepCopy();
                copyIfPresent(job, assignment, "departmentType");
                copyIfPresent(job, assignment, "position");
                copyIfPresent(job, assignment, "status");
                result.add(toAssignmentSnapshot(employee, employeeId, assignment, null, schoolReferenceData));
            }
            return List.copyOf(result);
        }

        var departments = employee.path("departments");
        if (departments.isArray()) {
            for (var assignment : departments) {
                result.add(toAssignmentSnapshot(employee, employeeId, assignment, null, schoolReferenceData));
            }
            return List.copyOf(result);
        }

        var school = employee.path("school");
        var schoolId = longValue(school.path("id"));
        if (schoolId != null) {
            result.add(toAssignmentSnapshot(employee, employeeId, school, 2L, schoolReferenceData));
            return List.copyOf(result);
        }

        var department = employee.path("department");
        if (longValue(department.path("id")) != null) {
            result.add(toAssignmentSnapshot(employee, employeeId, department, 1L, schoolReferenceData));
        }
        return List.copyOf(result);
    }

    private void copyIfPresent(JsonNode source, com.fasterxml.jackson.databind.node.ObjectNode target, String field) {
        if (source.has(field)) {
            target.set(field, source.path(field).deepCopy());
        }
    }

    private AssignmentSnapshot toAssignmentSnapshot(
            JsonNode employee,
            Long employeeId,
            JsonNode assignment,
            Long fallbackDepartmentTypeId,
            SchoolReferenceData schoolReferenceData
    ) {
        var organizationId = longValue(assignment.path("id"));
        if (organizationId == null) {
            throw new IllegalStateException(
                    "Digital University employee " + employeeId + " assignment id is missing"
            );
        }
        var departmentTypeId = firstLong(
                assignment.path("departmentType").path("id"),
                assignment.path("departmentTypeId")
        );
        if (departmentTypeId == null) {
            departmentTypeId = fallbackDepartmentTypeId;
        }
        if (departmentTypeId == null && schoolRepository.existsById(String.valueOf(organizationId))) {
            departmentTypeId = 2L;
        }

        var position = assignment.hasNonNull("position")
                ? assignment.path("position")
                : employee.path("position");
        var status = assignment.hasNonNull("status")
                ? assignment.path("status")
                : employee.path("status");
        var schoolId = Long.valueOf(2L).equals(departmentTypeId)
                ? resolveSchoolId(organizationId, assignment, schoolReferenceData)
                : null;
        return new AssignmentSnapshot(
                "du-assignment-" + employeeId + "-" + organizationId,
                organizationId,
                departmentTypeId,
                schoolId,
                namedRef(assignment),
                longValue(position.path("id")),
                namedRef(position),
                searchableNamedRef(position),
                longValue(status.path("id")),
                namedRef(status),
                isAssignmentEmploymentActive(status),
                assignment.deepCopy()
        );
    }

    private String resolveSchoolId(
            Long organizationId,
            JsonNode assignment,
            SchoolReferenceData schoolReferenceData
    ) {
        for (var candidate : localizedNames(assignment)) {
            var resolved = schoolReferenceData.schoolIdsByNormalizedName().get(normalizedSchoolName(candidate));
            if (resolved != null) {
                return resolved;
            }
        }

        var organizationIdValue = String.valueOf(organizationId);
        if (schoolReferenceData.activeSchoolIds().contains(organizationIdValue)
                || schoolRepository.existsById(organizationIdValue)) {
            return organizationIdValue;
        }

        return null;
    }

    private List<AssignmentSnapshot> withSchoolHeadAssignments(
            Long employeeId,
            Long userId,
            String username,
            List<AssignmentSnapshot> assignments,
            SchoolReferenceData schoolReferenceData
    ) {
        var schoolIds = new LinkedHashSet<String>();
        addIfPresent(schoolIds, schoolReferenceData.schoolIdsByHeadEmployeeId().get(employeeId));
        if (userId != null) {
            addIfPresent(schoolIds, schoolReferenceData.schoolIdsByHeadUserId().get(userId));
        }
        addIfPresent(
                schoolIds,
                schoolReferenceData.schoolIdsByDirectorUsername().get(username.toLowerCase(Locale.ROOT))
        );
        if (schoolIds.isEmpty()) {
            return assignments;
        }

        var result = new ArrayList<>(assignments);
        for (var schoolId : schoolIds) {
            var alreadyAssigned = assignments.stream()
                    .anyMatch(assignment -> schoolId.equals(assignment.schoolId()));
            if (!alreadyAssigned) {
                result.add(schoolHeadAssignment(employeeId, schoolId, schoolReferenceData));
            }
        }
        return List.copyOf(result);
    }

    private AssignmentSnapshot schoolHeadAssignment(
            Long employeeId,
            String schoolId,
            SchoolReferenceData schoolReferenceData
    ) {
        var organizationId = Long.parseLong(schoolId);
        var schoolName = schoolReferenceData.schoolNamesById().getOrDefault(schoolId, "School " + schoolId);
        var raw = objectMapper.createObjectNode();
        raw.put("id", organizationId);
        raw.put("nameEn", schoolName);
        raw.putObject("departmentType").put("id", 2L).put("name", "School");
        raw.putObject("position").put("nameEn", "School Director");
        raw.putObject("status").put("id", 1L).put("nameEn", "Working");
        return new AssignmentSnapshot(
                "du-assignment-" + employeeId + "-school-head-" + schoolId,
                organizationId,
                2L,
                schoolId,
                schoolName,
                null,
                "School Director",
                "school director director of school директор школы мектеп директоры",
                1L,
                "Working",
                true,
                raw
        );
    }

    private void synchronizeAssignments(
            StaffProfileEntity profile,
            List<AssignmentSnapshot> snapshots,
            Instant syncedAt
    ) {
        var seenIds = new LinkedHashSet<String>();
        for (var snapshot : snapshots) {
            seenIds.add(snapshot.id());
            var entity = staffAssignmentRepository.findById(snapshot.id())
                    .orElseGet(StaffAssignmentEntity::new);
            entity.setId(snapshot.id());
            entity.setStaffProfileId(profile.getId());
            entity.setDuEmployeeId(profile.getDuEmployeeId());
            entity.setDuOrganizationId(snapshot.organizationId());
            entity.setDepartmentTypeId(snapshot.departmentTypeId());
            entity.setSchoolId(snapshot.schoolId());
            entity.setOrganizationName(snapshot.organizationName());
            entity.setPositionId(snapshot.positionId());
            entity.setPositionTitle(snapshot.positionTitle());
            entity.setStatusId(snapshot.statusId());
            entity.setStatusName(snapshot.statusName());
            entity.setEmploymentActive(snapshot.employmentActive());
            entity.setRawJson(writeJson(snapshot.raw()));
            entity.setSyncedAt(syncedAt);
            entity.setDeletedAt(null);
            staffAssignmentRepository.save(entity);
        }

        staffAssignmentRepository.findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(profile.getId())
                .stream()
                .filter(assignment -> !seenIds.contains(assignment.getId()))
                .filter(assignment -> assignment.getDeletedAt() == null)
                .forEach(assignment -> assignment.setDeletedAt(syncedAt));
    }

    private boolean isEligibleForEsyllabus(StaffRole role, List<AssignmentSnapshot> assignments) {
        var hasActiveSchool = assignments.stream().anyMatch(AssignmentSnapshot::activeSchoolAssignment);
        var hasActiveLibraryAssignment = role == StaffRole.LIBRARIAN
                && assignments.stream().anyMatch(AssignmentSnapshot::employmentActive);
        return hasActiveSchool || hasActiveLibraryAssignment;
    }

    private Optional<AssignmentSnapshot> primaryAssignment(
            Long employeeId,
            String username,
            List<AssignmentSnapshot> assignments
    ) {
        var comparator = Comparator
                .comparing((AssignmentSnapshot assignment) ->
                        !isSchoolHead(employeeId, username, List.of(assignment)))
                .thenComparing(assignment -> Objects.toString(assignment.schoolId(), ""))
                .thenComparing(AssignmentSnapshot::organizationId);
        var primarySchool = assignments.stream()
                .filter(AssignmentSnapshot::activeSchoolAssignment)
                .sorted(comparator)
                .findFirst();
        return primarySchool.or(() -> assignments.stream()
                .filter(AssignmentSnapshot::employmentActive)
                .sorted(Comparator.comparing(AssignmentSnapshot::organizationId))
                .findFirst());
    }

    private Optional<StaffAssignmentEntity> primaryAssignment(StaffProfileEntity profile) {
        var assignments = staffAssignmentRepository
                .findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(profile.getId());
        var matchingPrimarySchool = assignments.stream()
                .filter(StaffAssignmentEntity::isActiveSchoolAssignment)
                .filter(assignment -> profile.getSchoolId().equals(assignment.getSchoolId()))
                .findFirst();
        if (matchingPrimarySchool.isPresent()) {
            return matchingPrimarySchool;
        }
        return assignments.stream()
                .filter(StaffAssignmentEntity::isActiveSchoolAssignment)
                .findFirst()
                .or(() -> assignments.stream().filter(StaffAssignmentEntity::isActive).findFirst());
    }

    private StaffAssignmentResponse toAssignmentResponse(StaffAssignmentEntity assignment) {
        var schoolName = schoolRepository.findById(assignment.getSchoolId())
                .map(SchoolEntity::getName)
                .orElse(assignment.getOrganizationName());
        return new StaffAssignmentResponse(
                assignment.getId(),
                assignment.getDuOrganizationId(),
                assignment.getDepartmentTypeId(),
                assignment.getSchoolId(),
                schoolName,
                assignment.getPositionId(),
                assignment.getPositionTitle(),
                assignment.getStatusId(),
                assignment.getStatusName(),
                assignment.isActive()
        );
    }

    public void upsertSchool(JsonNode item) {
        upsertSchool(item, Instant.now());
    }

    public void upsertSchool(JsonNode item, Instant syncedAt) {
        var id = longValue(item.path("id"));
        if (id == null) {
            return;
        }
        var schoolId = String.valueOf(id);
        var entity = schoolRepository.findById(schoolId).orElseGet(SchoolEntity::new);
        var nameKk = normalized(item.path("schoolNameKk").asText(null));
        var nameRu = normalized(item.path("schoolNameRu").asText(null));
        var nameEn = normalized(item.path("schoolNameEn").asText(null));
        entity.setId(schoolId);
        entity.setCode(defaulted("DU-" + id, entity.getCode()));
        entity.setNameKk(nameKk);
        entity.setNameRu(nameRu);
        entity.setNameEn(nameEn);
        entity.setName(firstNonBlank(nameEn, nameRu, nameKk, "School " + id));
        var head = item.path("schoolHead");
        var headEmployeeId = longValue(head.path("employeeId"));
        entity.setDuHeadEmployeeId(headEmployeeId);
        entity.setDuHeadUserId(longValue(head.path("userId")));
        entity.setDirectorUsername(firstNonBlank(
                normalized(head.path("email").asText(null)),
                headEmployeeId == null ? null : "du-employee-" + headEmployeeId,
                "du-school-" + id + "-director"
        ));
        entity.setActive(!item.has("status") || item.path("status").asBoolean(true));
        entity.setDuSyncedAt(syncedAt);
        entity.setDuDeletedAt(null);
        schoolRepository.save(entity);
    }

    public SchoolReferenceData buildSchoolReferenceData(List<JsonNode> schools) {
        var schoolIdsByNormalizedName = new LinkedHashMap<String, String>();
        var schoolNamesById = new LinkedHashMap<String, String>();
        var schoolIdsByHeadEmployeeId = new LinkedHashMap<Long, String>();
        var schoolIdsByHeadUserId = new LinkedHashMap<Long, String>();
        var schoolIdsByDirectorUsername = new LinkedHashMap<String, String>();
        var activeSchoolIds = new LinkedHashSet<String>();

        for (var school : schools) {
            var id = longValue(school.path("id"));
            var active = !school.has("status") || school.path("status").asBoolean(true);
            if (id == null || !active) {
                continue;
            }
            var schoolId = String.valueOf(id);
            var names = localizedSchoolNames(school);
            activeSchoolIds.add(schoolId);
            schoolNamesById.put(schoolId, names.stream().findFirst().orElse("School " + schoolId));
            names.forEach(name -> schoolIdsByNormalizedName.putIfAbsent(normalizedSchoolName(name), schoolId));

            var head = school.path("schoolHead");
            var headEmployeeId = longValue(head.path("employeeId"));
            var headUserId = longValue(head.path("userId"));
            var headUsername = normalized(head.path("email").asText(null));
            if (headEmployeeId != null) {
                schoolIdsByHeadEmployeeId.put(headEmployeeId, schoolId);
            }
            if (headUserId != null) {
                schoolIdsByHeadUserId.put(headUserId, schoolId);
            }
            if (headUsername != null) {
                schoolIdsByDirectorUsername.put(headUsername.toLowerCase(Locale.ROOT), schoolId);
            }
        }

        return new SchoolReferenceData(
                Map.copyOf(schoolIdsByNormalizedName),
                Map.copyOf(schoolNamesById),
                Map.copyOf(schoolIdsByHeadEmployeeId),
                Map.copyOf(schoolIdsByHeadUserId),
                Map.copyOf(schoolIdsByDirectorUsername),
                Set.copyOf(activeSchoolIds)
        );
    }

    private SchoolReferenceData currentSchoolReferenceData() {
        var schoolIdsByNormalizedName = new LinkedHashMap<String, String>();
        var schoolNamesById = new LinkedHashMap<String, String>();
        var schoolIdsByHeadEmployeeId = new LinkedHashMap<Long, String>();
        var schoolIdsByHeadUserId = new LinkedHashMap<Long, String>();
        var schoolIdsByDirectorUsername = new LinkedHashMap<String, String>();
        var activeSchoolIds = new LinkedHashSet<String>();

        for (var school : schoolRepository.findAll()) {
            if (!school.isActive()) {
                continue;
            }
            activeSchoolIds.add(school.getId());
            schoolNamesById.put(school.getId(), school.getName());
            schoolIdsByNormalizedName.putIfAbsent(normalizedSchoolName(school.getName()), school.getId());
            if (school.getDuHeadEmployeeId() != null) {
                schoolIdsByHeadEmployeeId.put(school.getDuHeadEmployeeId(), school.getId());
            }
            if (school.getDuHeadUserId() != null) {
                schoolIdsByHeadUserId.put(school.getDuHeadUserId(), school.getId());
            }
            var directorUsername = normalized(school.getDirectorUsername());
            if (directorUsername != null) {
                schoolIdsByDirectorUsername.put(directorUsername.toLowerCase(Locale.ROOT), school.getId());
            }
        }

        return new SchoolReferenceData(
                Map.copyOf(schoolIdsByNormalizedName),
                Map.copyOf(schoolNamesById),
                Map.copyOf(schoolIdsByHeadEmployeeId),
                Map.copyOf(schoolIdsByHeadUserId),
                Map.copyOf(schoolIdsByDirectorUsername),
                Set.copyOf(activeSchoolIds)
        );
    }

    private List<String> localizedSchoolNames(JsonNode school) {
        return localizedNames(
                school,
                "schoolNameEn",
                "schoolNameRu",
                "schoolNameKk",
                "nameEn",
                "nameRu",
                "nameKk",
                "name"
        );
    }

    private List<String> localizedNames(JsonNode node) {
        return localizedNames(node, "nameEn", "nameRu", "nameKk", "name");
    }

    private List<String> localizedNames(JsonNode node, String... fields) {
        var result = new LinkedHashSet<String>();
        for (var field : fields) {
            addIfPresent(result, node.path(field).asText(null));
        }
        return List.copyOf(result);
    }

    private String normalizedSchoolName(String value) {
        var normalized = Objects.toString(value, "").trim().toLowerCase(Locale.ROOT);
        return normalized.replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private void ensureSchool(JsonNode schoolRef, String schoolId) {
        if (schoolRepository.existsById(schoolId)) {
            return;
        }
        var entity = new SchoolEntity();
        entity.setId(schoolId);
        entity.setCode("DU-" + schoolId);
        entity.setName(defaulted(namedRef(schoolRef), "School " + schoolId));
        entity.setDirectorUsername("du-school-" + schoolId + "-director");
        entity.setActive(true);
        schoolRepository.save(entity);
    }

    private String appRole(StaffRole role) {
        return switch (role) {
            case SCHOOL_DIRECTOR -> "DIRECTOR";
            case LIBRARIAN -> "LIBRARIAN";
            case LECTURER, TEACHER -> "TEACHER";
            case EMPLOYEE -> "EMPLOYEE";
        };
    }

    private String fullName(JsonNode employee, String fallback) {
        var parts = new LinkedHashSet<String>();
        addIfPresent(parts, employee.path("lastName").asText(null));
        addIfPresent(parts, employee.path("firstName").asText(null));
        addIfPresent(parts, employee.path("patronymic").asText(null));
        var value = String.join(" ", parts);
        return value.isBlank() ? fallback : value;
    }

    private void addIfPresent(Set<String> values, String value) {
        var normalized = normalized(value);
        if (normalized != null) {
            values.add(normalized);
        }
    }

    private JsonNode readRawJson(String rawJson) {
        try {
            return objectMapper.readTree(rawJson);
        } catch (JsonProcessingException exception) {
            throw new BadCredentialsException("Cached Digital University employee profile is invalid", exception);
        }
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to cache Digital University employee profile", exception);
        }
    }

    private Long requiredEmployeeId(JsonNode employee) {
        var value = employeeId(employee);
        if (value == null) {
            throw new BadCredentialsException("Digital University employee employeeId is missing");
        }
        return value;
    }

    private Long employeeId(JsonNode employee) {
        return firstLong(
                employee.path("employeeId"),
                employee.path("employee").path("id"),
                employee.path("id")
        );
    }

    private Long userId(JsonNode employee) {
        return firstLong(
                employee.path("userId"),
                employee.path("user").path("id")
        );
    }

    private Long firstLong(JsonNode... nodes) {
        for (var node : nodes) {
            var value = longValue(node);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Long longValue(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.longValue();
        }
        var text = normalized(node.asText(null));
        if (text == null) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String namedRef(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        return firstNonBlank(
                normalized(node.path("nameEn").asText(null)),
                normalized(node.path("nameRu").asText(null)),
                normalized(node.path("nameKk").asText(null)),
                normalized(node.path("en").asText(null)),
                normalized(node.path("ru").asText(null)),
                normalized(node.path("kk").asText(null)),
                normalized(node.path("name").asText(null))
        );
    }

    private String searchableNamedRef(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        return String.join(" ", List.of(
                Objects.toString(normalized(node.path("nameEn").asText(null)), ""),
                Objects.toString(normalized(node.path("nameRu").asText(null)), ""),
                Objects.toString(normalized(node.path("nameKk").asText(null)), ""),
                Objects.toString(normalized(node.path("en").asText(null)), ""),
                Objects.toString(normalized(node.path("ru").asText(null)), ""),
                Objects.toString(normalized(node.path("kk").asText(null)), ""),
                Objects.toString(normalized(node.path("name").asText(null)), "")
        )).toLowerCase(Locale.ROOT);
    }

    public static boolean isTeachingPosition(String position) {
        return position != null && containsAny(position.toLowerCase(Locale.ROOT), TEACHER_MARKERS);
    }

    private static boolean containsAny(String value, Set<String> markers) {
        return markers.stream().anyMatch(value::contains);
    }

    private boolean isAssignmentEmploymentActive(JsonNode status) {
        var statusId = longValue(status.path("id"));
        if (Long.valueOf(2L).equals(statusId)) {
            return false;
        }
        return !containsAny(searchableNamedRef(status), DISMISSED_STATUS_MARKERS);
    }

    private String defaulted(String value, String fallback) {
        var normalized = normalized(value);
        return normalized == null ? fallback : normalized;
    }

    private String firstNonBlank(String... values) {
        for (var value : values) {
            var normalized = normalized(value);
            if (normalized != null) {
                return normalized;
            }
        }
        return null;
    }

    private String normalized(String value) {
        if (value == null) {
            return null;
        }
        var result = value.trim();
        return result.isBlank() ? null : result;
    }

    private record AssignmentSnapshot(
            String id,
            Long organizationId,
            Long departmentTypeId,
            String schoolId,
            String organizationName,
            Long positionId,
            String positionTitle,
            String searchablePosition,
            Long statusId,
            String statusName,
            boolean employmentActive,
            JsonNode raw
    ) {
        private boolean schoolAssignment() {
            return Long.valueOf(2L).equals(departmentTypeId) && schoolId != null;
        }

        private boolean activeSchoolAssignment() {
            return employmentActive && schoolAssignment();
        }
    }

    public record SchoolReferenceData(
            Map<String, String> schoolIdsByNormalizedName,
            Map<String, String> schoolNamesById,
            Map<Long, String> schoolIdsByHeadEmployeeId,
            Map<Long, String> schoolIdsByHeadUserId,
            Map<String, String> schoolIdsByDirectorUsername,
            Set<String> activeSchoolIds
    ) {
    }
}

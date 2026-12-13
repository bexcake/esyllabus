package kz.iqadam.esyllabus.directory.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.iqadam.esyllabus.directory.api.DirectoryOptionResponse;
import kz.iqadam.esyllabus.directory.api.ProgramDirectoryResponse;
import kz.iqadam.esyllabus.directory.api.SchoolResponse;
import kz.iqadam.esyllabus.directory.api.StaffAssignmentResponse;
import kz.iqadam.esyllabus.directory.api.StaffPickerOptionResponse;
import kz.iqadam.esyllabus.directory.api.StaffProfileResponse;
import kz.iqadam.esyllabus.directory.model.StaffRole;
import kz.iqadam.esyllabus.directory.persistence.SchoolEntity;
import kz.iqadam.esyllabus.directory.persistence.SchoolRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileEntity;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileRepository;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramEntity;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramRepository;
import kz.iqadam.esyllabus.security.DigitalUniversityUserProvisioningService;
import kz.iqadam.esyllabus.syllabus.persistence.CourseEntity;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class DirectoryService {

    private static final List<DirectoryOptionResponse> DEGREE_LEVELS = List.of(
            option("Bachelor"),
            option("Master"),
            option("PhD"),
            option("Certificate")
    );

    private static final List<DirectoryOptionResponse> COURSE_TYPES = List.of(
            option("Compulsory"),
            option("Elective"),
            option("University requirement"),
            option("Program requirement")
    );

    private static final List<DirectoryOptionResponse> ASSESSMENT_STAGES = List.of(
            option("Continuous assessment"),
            option("First attestation"),
            option("Second attestation"),
            option("Final assessment")
    );

    private static final List<String> TRIMESTER_ORDER = List.of("Autumn", "Spring", "Summer", "Winter");
    private static final List<String> LANGUAGE_ORDER = List.of("English", "Kazakh", "Russian");

    private final SchoolRepository schoolRepository;
    private final StaffProfileRepository staffProfileRepository;
    private final StaffAssignmentRepository staffAssignmentRepository;
    private final DigitalUniversityProgramRepository digitalUniversityProgramRepository;
    private final CourseRepository courseRepository;
    private final SyllabusRepository syllabusRepository;
    private final ObjectMapper objectMapper;

    public DirectoryService(
            SchoolRepository schoolRepository,
            StaffProfileRepository staffProfileRepository,
            StaffAssignmentRepository staffAssignmentRepository,
            DigitalUniversityProgramRepository digitalUniversityProgramRepository,
            CourseRepository courseRepository,
            SyllabusRepository syllabusRepository,
            ObjectMapper objectMapper
    ) {
        this.schoolRepository = schoolRepository;
        this.staffProfileRepository = staffProfileRepository;
        this.staffAssignmentRepository = staffAssignmentRepository;
        this.digitalUniversityProgramRepository = digitalUniversityProgramRepository;
        this.courseRepository = courseRepository;
        this.syllabusRepository = syllabusRepository;
        this.objectMapper = objectMapper;
    }

    public List<SchoolResponse> getSchools() {
        var activeProfiles = staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .toList();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        var staffCountBySchoolId = activeProfiles.stream()
                .flatMap(profile -> schoolIds(profile, assignmentsByProfile).stream()
                        .map(schoolId -> Map.entry(schoolId, profile.getId())))
                .distinct()
                .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.counting()));
        var staffByUsername = activeProfiles.stream()
                .collect(Collectors.toMap(StaffProfileEntity::getUsername, Function.identity(), (left, right) -> left));

        return schoolRepository.findAll().stream()
                .filter(SchoolEntity::isActive)
                .sorted(Comparator.comparing(SchoolEntity::getName))
                .map(school -> new SchoolResponse(
                        school.getId(),
                        school.getCode(),
                        school.getName(),
                        defaulted(school.getNameKk(), school.getName()),
                        defaulted(school.getNameRu(), school.getName()),
                        defaulted(school.getNameEn(), school.getName()),
                        school.getDirectorUsername(),
                        Optional.ofNullable(staffByUsername.get(school.getDirectorUsername()))
                                .map(StaffProfileEntity::getFullName)
                                .orElse(school.getDirectorUsername()),
                        staffCountBySchoolId.getOrDefault(school.getId(), 0L).intValue()
                ))
                .toList();
    }

    public List<ProgramDirectoryResponse> getPrograms(String schoolId, String degreeLevel, String search) {
        var schoolNames = getSchoolNames();
        var normalizedSchoolId = normalized(schoolId);
        var normalizedDegreeLevel = normalized(degreeLevel);
        var normalizedSearch = normalized(search);

        return digitalUniversityProgramRepository.findAll().stream()
                .filter(DigitalUniversityProgramEntity::isActive)
                .filter(program -> normalizedSchoolId == null || normalizedSchoolId.equalsIgnoreCase(program.getSchoolId()))
                .map(program -> toDigitalUniversityProgramResponse(program, schoolNames))
                .filter(program -> normalizedDegreeLevel == null || normalizedDegreeLevel.equalsIgnoreCase(program.degreeLevel()))
                .filter(program -> normalizedSearch == null || searchable(program).contains(normalizedSearch.toLowerCase(Locale.ROOT)))
                .sorted(Comparator.comparing(ProgramDirectoryResponse::schoolName).thenComparing(ProgramDirectoryResponse::name))
                .toList();
    }

    public List<DirectoryOptionResponse> getAcademicYears() {
        var values = courseRepository.findAll().stream()
                .filter(CourseEntity::isActive)
                .map(CourseEntity::getAcademicYear)
                .map(this::normalized)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (values.isEmpty()) {
            values.add("2026-2027");
        }
        return values.stream()
                .sorted(Comparator.reverseOrder())
                .map(DirectoryService::option)
                .toList();
    }

    public List<DirectoryOptionResponse> getTrimesters() {
        return orderedOptions(
                courseRepository.findAll().stream()
                        .filter(CourseEntity::isActive)
                        .map(CourseEntity::getTrimester)
                        .toList(),
                TRIMESTER_ORDER
        );
    }

    public List<DirectoryOptionResponse> getLanguages() {
        return orderedOptions(
                courseRepository.findAll().stream()
                        .filter(CourseEntity::isActive)
                        .map(CourseEntity::getLanguageOfInstruction)
                        .toList(),
                LANGUAGE_ORDER
        );
    }

    public List<DirectoryOptionResponse> getDegreeLevels() {
        return DEGREE_LEVELS;
    }

    public List<DirectoryOptionResponse> getCourseTypes() {
        return COURSE_TYPES;
    }

    public List<DirectoryOptionResponse> getAssessmentStages() {
        return ASSESSMENT_STAGES;
    }

    public List<StaffProfileResponse> getStaff(String schoolId, String role) {
        var schoolNames = getSchoolNames();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        var normalizedSchoolId = normalized(schoolId);
        var normalizedRole = normalized(role);

        return staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .filter(item -> normalizedSchoolId == null
                        || hasSchool(item, normalizedSchoolId, assignmentsByProfile))
                .filter(item -> normalizedRole == null
                        || item.getRole().apiValue().equalsIgnoreCase(normalizedRole)
                        || item.getRole().name().equalsIgnoreCase(normalizedRole))
                .sorted(Comparator.comparing(StaffProfileEntity::getFullName))
                .map(item -> toStaffProfileResponse(
                        item,
                        schoolNames,
                        assignmentsByProfile.getOrDefault(item.getId(), List.of()),
                        normalizedSchoolId
                ))
                .toList();
    }

    public StaffProfileResponse getStaffByUsername(String username) {
        var staff = staffProfileRepository.findByUsername(username)
                .filter(StaffProfileEntity::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Staff profile not found"));
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        return toStaffProfileResponse(
                staff,
                getSchoolNames(),
                assignmentsByProfile.getOrDefault(staff.getId(), List.of()),
                staff.getSchoolId()
        );
    }

    public String getStaffSignatureName(String username, String recordedName) {
        var assignedAccount = normalized(username);
        var recorded = normalized(recordedName);
        var recordedAccount = recorded != null && (isStaffAccount(recorded) || recorded.equalsIgnoreCase(assignedAccount));
        var profile = signatureProfile(recordedAccount ? recorded : assignedAccount).orElse(null);
        // A recorded human name can identify a historical signatory outside the current directory.
        if (recorded != null && !recordedAccount
                && (profile == null || !recorded.equalsIgnoreCase(normalized(profile.getFullName())))) {
            return recorded;
        }
        return profile == null ? null : formatStaffSignature(profile);
    }

    public String getSchoolDeanSignatureName(String schoolId) {
        if (normalized(schoolId) == null) return null;
        return schoolRepository.findById(schoolId)
                .filter(SchoolEntity::isActive)
                .flatMap(school -> Optional.ofNullable(school.getDuHeadEmployeeId()).flatMap(staffProfileRepository::findByDuEmployeeId)
                        .or(() -> Optional.ofNullable(school.getDuHeadUserId()).flatMap(staffProfileRepository::findByDuUserId))
                        .or(() -> signatureProfile(school.getDirectorUsername())))
                .filter(StaffProfileEntity::isActive)
                .map(this::formatStaffSignature)
                .orElse(null);
    }

    private Optional<StaffProfileEntity> signatureProfile(String account) {
        return account == null ? Optional.empty() : staffProfileRepository.findByUsername(account)
                .or(() -> staffProfileRepository.findByEmailIgnoreCase(account));
    }

    private boolean isStaffAccount(String value) {
        return value.contains("@") || value.startsWith("du-employee-") || value.startsWith("du-school-");
    }

    private String formatStaffSignature(StaffProfileEntity profile) {
        var fullName = normalized(profile.getFullName());
        var displayName = fullName != null && !isStaffAccount(fullName) && !fullName.equalsIgnoreCase(profile.getUsername())
                ? fullName : null;
        if (profile.getDuRawJson() == null) {
            return displayName;
        }
        try {
            var person = objectMapper.readTree(profile.getDuRawJson());
            var surname = normalized(person.path("lastName").asText(null));
            var firstInitial = initial(person.path("firstName").asText(null));
            if (surname == null || isStaffAccount(surname) || firstInitial == null) {
                return displayName;
            }
            var middleInitial = initial(person.path("patronymic").asText(null));
            return surname + " " + firstInitial + (middleInitial == null ? "" : " " + middleInitial);
        } catch (JsonProcessingException exception) {
            return displayName;
        }
    }

    private String initial(String value) {
        var name = normalized(value);
        if (name == null || !Character.isLetter(name.codePointAt(0))) {
            return null;
        }
        return Character.toString(Character.toUpperCase(name.codePointAt(0))) + ".";
    }

    public List<StaffPickerOptionResponse> getStaffPicker(String schoolId, String role, String search) {
        var schoolNames = getSchoolNames();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        var normalizedSchoolId = normalized(schoolId);
        var normalizedRole = normalized(role);
        var normalizedSearch = normalized(search);

        return staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .filter(item -> normalizedSchoolId == null
                        || hasSchool(item, normalizedSchoolId, assignmentsByProfile))
                .filter(item -> normalizedRole == null
                        || item.getRole().apiValue().equalsIgnoreCase(normalizedRole)
                        || item.getRole().name().equalsIgnoreCase(normalizedRole))
                .filter(item -> normalizedSearch == null
                        || searchable(
                                item,
                                assignmentsByProfile.getOrDefault(item.getId(), List.of())
                        ).contains(normalizedSearch.toLowerCase(Locale.ROOT)))
                .sorted(Comparator.comparing(StaffProfileEntity::getFullName))
                .map(item -> toStaffPickerOption(
                        item,
                        schoolNames,
                        assignmentsByProfile.getOrDefault(item.getId(), List.of()),
                        normalizedSchoolId
                ))
                .toList();
    }

    public List<StaffPickerOptionResponse> getAllowedReviewers(String schoolId, String syllabusId) {
        var resolvedSyllabusId = normalized(syllabusId);
        var resolvedSchoolId = normalized(schoolId);
        String excludedUsername = null;
        String finalApprover = null;

        if (resolvedSyllabusId != null) {
            var syllabus = syllabusRepository.findById(resolvedSyllabusId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Syllabus not found"));
            excludedUsername = syllabus.getOwnerEmail();
            finalApprover = syllabus.getDirectorUsername();
            resolvedSchoolId = getRequiredStaffProfile(syllabus.getOwnerEmail()).getSchoolId();
        }

        final String effectiveSchoolId = resolvedSchoolId;
        final String effectiveExcludedUsername = excludedUsername;
        final String effectiveFinalApprover = finalApprover;
        var schoolNames = getSchoolNames();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        return staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .filter(item -> isTeachingStaff(item, assignmentsByProfile.getOrDefault(item.getId(), List.of())))
                .filter(item -> effectiveExcludedUsername == null || !item.getUsername().equalsIgnoreCase(effectiveExcludedUsername))
                .filter(item -> effectiveFinalApprover == null || !item.getUsername().equalsIgnoreCase(effectiveFinalApprover))
                .sorted(staffPriorityComparator(effectiveSchoolId, assignmentsByProfile))
                .map(item -> toStaffPickerOption(
                        item,
                        schoolNames,
                        assignmentsByProfile.getOrDefault(item.getId(), List.of()),
                        effectiveSchoolId
                ))
                .collect(Collectors.toMap(
                        StaffPickerOptionResponse::username,
                        item -> item,
                        (left, right) -> left,
                        LinkedHashMap::new
                ))
                .values().stream()
                .toList();
    }

    public List<StaffPickerOptionResponse> getAllowedDirectors(String schoolId) {
        var schoolNames = getSchoolNames();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        var normalizedSchoolId = normalized(schoolId);

        return staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .filter(item -> item.getRole() == StaffRole.SCHOOL_DIRECTOR)
                .sorted(staffPriorityComparator(normalizedSchoolId, assignmentsByProfile))
                .map(item -> toStaffPickerOption(
                        item,
                        schoolNames,
                        assignmentsByProfile.getOrDefault(item.getId(), List.of()),
                        normalizedSchoolId
                ))
                .toList();
    }

    public List<StaffPickerOptionResponse> getAllowedInstructors(String schoolId) {
        var schoolNames = getSchoolNames();
        var assignmentsByProfile = getActiveSchoolAssignmentsByProfileId();
        var normalizedSchoolId = normalized(schoolId);

        return staffProfileRepository.findAll().stream()
                .filter(StaffProfileEntity::isActive)
                .filter(item -> normalizedSchoolId == null
                        || hasSchool(item, normalizedSchoolId, assignmentsByProfile))
                .filter(item -> isTeachingStaff(item, assignmentsByProfile.getOrDefault(item.getId(), List.of())))
                .sorted(Comparator.comparing(StaffProfileEntity::getFullName))
                .map(item -> toStaffPickerOption(
                        item,
                        schoolNames,
                        assignmentsByProfile.getOrDefault(item.getId(), List.of()),
                        normalizedSchoolId
                ))
                .toList();
    }

    public boolean isTeachingStaff(StaffProfileEntity profile) {
        return isTeachingStaff(profile, staffAssignmentRepository.findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(profile.getId())
                .stream().filter(StaffAssignmentEntity::isActiveSchoolAssignment).toList());
    }

    private boolean isTeachingStaff(StaffProfileEntity profile, List<StaffAssignmentEntity> assignments) {
        return profile.getRole().isTeachingStaff()
                || (profile.getRole() == StaffRole.SCHOOL_DIRECTOR && profile.getDuUserId() != null
                    && profile.getDuEmployeeId() != null && !assignments.isEmpty()
                    && (profile.hasDuTeachingLoad() || assignments.stream()
                        .map(StaffAssignmentEntity::getPositionTitle)
                        .anyMatch(DigitalUniversityUserProvisioningService::isTeachingPosition)));
    }

    public StaffProfileEntity getRequiredStaffProfile(String username) {
        return staffProfileRepository.findByUsername(username)
                .or(() -> staffProfileRepository.findByEmailIgnoreCase(username))
                .filter(StaffProfileEntity::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Current user is not mapped to staff directory"));
    }

    public SchoolEntity getRequiredSchool(String schoolId) {
        return schoolRepository.findById(schoolId)
                .filter(SchoolEntity::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "School not found"));
    }

    public Map<String, SchoolEntity> getSchoolsById() {
        return schoolRepository.findAll().stream()
                .collect(Collectors.toMap(SchoolEntity::getId, Function.identity(), (left, right) -> left));
    }

    public Map<String, StaffProfileEntity> getStaffByUsername() {
        return staffProfileRepository.findAll().stream()
                .collect(Collectors.toMap(StaffProfileEntity::getUsername, Function.identity(), (left, right) -> left));
    }

    public List<StaffProfileEntity> getStaffByUsernames(List<String> usernames) {
        var requested = usernames == null ? Set.<String>of() : usernames.stream()
                .map(this::normalized)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (requested.isEmpty()) {
            return List.of();
        }
        return staffProfileRepository.findAll().stream()
                .filter(item -> requested.contains(item.getUsername()))
                .sorted(Comparator.comparing(StaffProfileEntity::getFullName))
                .toList();
    }

    private StaffProfileResponse toStaffProfileResponse(
            StaffProfileEntity item,
            Map<String, String> schoolNames,
            List<StaffAssignmentEntity> assignments,
            String preferredSchoolId
    ) {
        var selected = selectAssignment(assignments, preferredSchoolId);
        var schoolId = normalized(selected.map(StaffAssignmentEntity::getSchoolId).orElse(item.getSchoolId()));
        var positionTitle = selected.map(StaffAssignmentEntity::getPositionTitle).orElse(item.getPositionTitle());
        var workplace = selected.map(StaffAssignmentEntity::getOrganizationName).orElse(item.getWorkplace());
        return new StaffProfileResponse(
                item.getId(),
                item.getUsername(),
                item.getFullName(),
                item.getEmail(),
                workplace,
                item.getCabinet(),
                positionTitle,
                schoolId,
                schoolNames.getOrDefault(schoolId, schoolId),
                item.getRole().apiValue(),
                toAssignmentResponses(assignments, schoolNames)
        );
    }

    private ProgramDirectoryResponse toDigitalUniversityProgramResponse(
            DigitalUniversityProgramEntity program,
            Map<String, String> schoolNames
    ) {
        return new ProgramDirectoryResponse(
                program.getId(),
                defaulted(program.getCode(), "DU-" + Objects.toString(program.getExternalProgramId(), "PROGRAM")),
                program.getName(),
                defaulted(program.getNameKk(), program.getName()),
                defaulted(program.getNameRu(), program.getName()),
                defaulted(program.getNameEn(), program.getName()),
                degreeLevelFromProgramCode(program.getCode()),
                program.getSchoolId(),
                schoolNames.getOrDefault(program.getSchoolId(), program.getSchoolId())
        );
    }

    private StaffPickerOptionResponse toStaffPickerOption(
            StaffProfileEntity item,
            Map<String, String> schoolNames,
            List<StaffAssignmentEntity> assignments,
            String preferredSchoolId
    ) {
        var selected = selectAssignment(assignments, preferredSchoolId);
        var schoolId = normalized(selected.map(StaffAssignmentEntity::getSchoolId).orElse(item.getSchoolId()));
        var positionTitle = selected.map(StaffAssignmentEntity::getPositionTitle).orElse(item.getPositionTitle());
        return new StaffPickerOptionResponse(
                item.getUsername(),
                item.getFullName(),
                item.getEmail(),
                positionTitle,
                schoolId,
                schoolNames.getOrDefault(schoolId, schoolId),
                item.getRole().apiValue(),
                toAssignmentResponses(assignments, schoolNames)
        );
    }

    private Map<String, List<StaffAssignmentEntity>> getActiveSchoolAssignmentsByProfileId() {
        return staffAssignmentRepository.findAll().stream()
                .filter(StaffAssignmentEntity::isActiveSchoolAssignment)
                .sorted(Comparator
                        .comparing(StaffAssignmentEntity::getSchoolId)
                        .thenComparing(
                                StaffAssignmentEntity::getPositionTitle,
                                Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)
                        ))
                .collect(Collectors.groupingBy(
                        StaffAssignmentEntity::getStaffProfileId,
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
    }

    private List<String> schoolIds(
            StaffProfileEntity profile,
            Map<String, List<StaffAssignmentEntity>> assignmentsByProfile
    ) {
        var assignments = assignmentsByProfile.getOrDefault(profile.getId(), List.of());
        if (assignments.isEmpty()) {
            var schoolId = normalized(profile.getSchoolId());
            return schoolId == null ? List.of() : List.of(schoolId);
        }
        return assignments.stream()
                .map(StaffAssignmentEntity::getSchoolId)
                .distinct()
                .toList();
    }

    private boolean hasSchool(
            StaffProfileEntity profile,
            String schoolId,
            Map<String, List<StaffAssignmentEntity>> assignmentsByProfile
    ) {
        return schoolIds(profile, assignmentsByProfile).stream()
                .anyMatch(value -> value.equalsIgnoreCase(schoolId));
    }

    private Optional<StaffAssignmentEntity> selectAssignment(
            List<StaffAssignmentEntity> assignments,
            String preferredSchoolId
    ) {
        var preferred = normalized(preferredSchoolId);
        if (preferred != null) {
            var matching = assignments.stream()
                    .filter(assignment -> preferred.equalsIgnoreCase(assignment.getSchoolId()))
                    .findFirst();
            if (matching.isPresent()) {
                return matching;
            }
        }
        return assignments.stream().findFirst();
    }

    private List<StaffAssignmentResponse> toAssignmentResponses(
            List<StaffAssignmentEntity> assignments,
            Map<String, String> schoolNames
    ) {
        return assignments.stream()
                .map(assignment -> new StaffAssignmentResponse(
                        assignment.getId(),
                        assignment.getDuOrganizationId(),
                        assignment.getDepartmentTypeId(),
                        assignment.getSchoolId(),
                        schoolNames.getOrDefault(assignment.getSchoolId(), assignment.getOrganizationName()),
                        assignment.getPositionId(),
                        assignment.getPositionTitle(),
                        assignment.getStatusId(),
                        assignment.getStatusName(),
                        assignment.isActive()
                ))
                .toList();
    }

    private Map<String, String> getSchoolNames() {
        return schoolRepository.findAll().stream()
                .filter(SchoolEntity::isActive)
                .collect(Collectors.toMap(SchoolEntity::getId, SchoolEntity::getName, (left, right) -> left));
    }

    private List<DirectoryOptionResponse> orderedOptions(List<String> rawValues, List<String> preferredOrder) {
        var values = rawValues.stream()
                .map(this::normalized)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (values.isEmpty()) {
            values.addAll(preferredOrder);
        }

        var result = new ArrayList<DirectoryOptionResponse>();
        for (var value : preferredOrder) {
            if (values.remove(value)) {
                result.add(option(value));
            }
        }
        values.stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .map(DirectoryService::option)
                .forEach(result::add);
        return List.copyOf(result);
    }

    private String degreeLevelFromProgramCode(String code) {
        var normalizedCode = normalized(code);
        if (normalizedCode == null) {
            return "Program";
        }
        return switch (normalizedCode.charAt(0)) {
            case '6' -> "Bachelor";
            case '7' -> "Master";
            case '8' -> "PhD";
            default -> "Program";
        };
    }

    private String searchable(ProgramDirectoryResponse program) {
        return (program.code() + " " + program.name() + " " + program.schoolName())
                .toLowerCase(Locale.ROOT);
    }

    private String searchable(StaffProfileEntity staff, List<StaffAssignmentEntity> assignments) {
        var assignmentText = assignments.stream()
                .map(assignment -> Objects.toString(assignment.getOrganizationName(), "") + " "
                        + Objects.toString(assignment.getPositionTitle(), ""))
                .collect(Collectors.joining(" "));
        return (staff.getUsername() + " " + staff.getFullName() + " " + staff.getEmail() + " "
                + Objects.toString(staff.getPositionTitle(), "") + " " + assignmentText)
                .toLowerCase(Locale.ROOT);
    }

    private String defaulted(String value, String fallback) {
        var normalized = normalized(value);
        return normalized == null ? fallback : normalized;
    }

    private Comparator<StaffProfileEntity> staffPriorityComparator(
            String prioritizedSchoolId,
            Map<String, List<StaffAssignmentEntity>> assignmentsByProfile
    ) {
        return Comparator
                .comparing((StaffProfileEntity item) ->
                        isOutsidePrioritizedSchool(item, prioritizedSchoolId, assignmentsByProfile))
                .thenComparing(StaffProfileEntity::getFullName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(StaffProfileEntity::getUsername, String.CASE_INSENSITIVE_ORDER);
    }

    private boolean isOutsidePrioritizedSchool(
            StaffProfileEntity item,
            String prioritizedSchoolId,
            Map<String, List<StaffAssignmentEntity>> assignmentsByProfile
    ) {
        return prioritizedSchoolId != null && !hasSchool(item, prioritizedSchoolId, assignmentsByProfile);
    }

    private String normalized(String value) {
        if (value == null) {
            return null;
        }
        var result = value.trim();
        return result.isBlank() ? null : result;
    }

    private static DirectoryOptionResponse option(String value) {
        return new DirectoryOptionResponse(value, value);
    }

}

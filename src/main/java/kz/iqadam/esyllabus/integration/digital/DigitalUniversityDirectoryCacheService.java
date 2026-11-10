package kz.iqadam.esyllabus.integration.digital;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityCacheEntryEntity;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityCacheEntryRepository;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramEntity;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramRepository;
import kz.iqadam.esyllabus.security.DigitalUniversityUserProvisioningService;
import kz.iqadam.esyllabus.syllabus.persistence.CourseEntity;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import kz.iqadam.esyllabus.syllabus.service.CourseMetadataSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DigitalUniversityDirectoryCacheService {

    private static final Logger log = LoggerFactory.getLogger(DigitalUniversityDirectoryCacheService.class);

    private static final String REFERENCE_DATA_CACHE_KEY = "reference-data-v3";

    private final DigitalUniversityBridgeClient digitalUniversityBridgeClient;
    private final DigitalUniversityProperties properties;
    private final DigitalUniversityUserTokenRegistry userTokenRegistry;
    private final DigitalUniversityCacheEntryRepository cacheEntryRepository;
    private final DigitalUniversityProgramRepository programRepository;
    private final CourseRepository courseRepository;
    private final DigitalUniversityUserProvisioningService userProvisioningService;
    private final ObjectMapper objectMapper;
    private final TaskExecutor taskExecutor;
    private final TransactionTemplate transactionTemplate;
    private Instant refreshFailureCooldownUntil;
    private boolean refreshInProgress;
    private boolean refreshPending;

    public DigitalUniversityDirectoryCacheService(
            DigitalUniversityBridgeClient digitalUniversityBridgeClient,
            DigitalUniversityProperties properties,
            DigitalUniversityUserTokenRegistry userTokenRegistry,
            DigitalUniversityCacheEntryRepository cacheEntryRepository,
            DigitalUniversityProgramRepository programRepository,
            CourseRepository courseRepository,
            DigitalUniversityUserProvisioningService userProvisioningService,
            ObjectMapper objectMapper,
            @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor,
            TransactionTemplate transactionTemplate
    ) {
        this.digitalUniversityBridgeClient = digitalUniversityBridgeClient;
        this.properties = properties;
        this.userTokenRegistry = userTokenRegistry;
        this.cacheEntryRepository = cacheEntryRepository;
        this.programRepository = programRepository;
        this.courseRepository = courseRepository;
        this.userProvisioningService = userProvisioningService;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(cron = "${digital-university.cache.refresh-cron:0 0 3 * * *}")
    public void refreshFromLatestUserTokenIfConfigured() {
        requestRefreshWhenTokenAvailable("scheduled");
    }

    public void requestRefreshWhenTokenAvailable(String trigger) {
        String bearerToken;
        synchronized (this) {
            if (!cacheEnabled()) {
                return;
            }
            var now = Instant.now();
            if (!referenceDataIsStale(now)) {
                refreshPending = false;
                return;
            }
            if (refreshFailureCooldownUntil != null && now.isBefore(refreshFailureCooldownUntil)) {
                refreshPending = true;
                return;
            }
            var token = userTokenRegistry.currentToken();
            if (token.isEmpty()) {
                refreshPending = true;
                if (!"user-token".equals(trigger)) {
                    log.info("digital_university_sync_waiting_for_user_token trigger={}", trigger);
                }
                return;
            }
            if (refreshInProgress) {
                refreshPending = true;
                return;
            }
            bearerToken = token.get();
            refreshInProgress = true;
            refreshPending = false;
        }

        taskExecutor.execute(() -> runRefreshInBackground(bearerToken, trigger));
    }

    private void runRefreshInBackground(String bearerToken, String trigger) {
        try {
            transactionTemplate.executeWithoutResult(status -> refreshReferenceDataIfStale(bearerToken));
            log.info("digital_university_sync_completed trigger={}", trigger);
        } catch (RuntimeException exception) {
            synchronized (this) {
                refreshFailureCooldownUntil = Instant.now().plus(failureCooldown());
                refreshPending = true;
            }
            log.warn("digital_university_sync_failed trigger={} message=\"{}\"", trigger, exception.getMessage());
        } finally {
            synchronized (this) {
                refreshInProgress = false;
            }
        }
    }

    private boolean referenceDataIsStale(Instant now) {
        var marker = cacheEntryRepository.findById(REFERENCE_DATA_CACHE_KEY);
        return marker.isEmpty() || !marker.get().getExpiresAt().isAfter(now)
                || !matchesSource(markerPayload(marker.get()));
    }

    @Transactional(readOnly = true)
    public synchronized SyncStatus getSyncStatus() {
        var marker = cacheEntryRepository.findById(REFERENCE_DATA_CACHE_KEY).orElse(null);
        var payload = marker == null ? objectMapper.createObjectNode() : markerPayload(marker);
        var now = Instant.now();
        var current = marker != null && matchesSource(payload);
        String state;
        if (!cacheEnabled()) {
            state = "DISABLED";
        } else if (refreshInProgress) {
            state = "SYNCING";
        } else if (refreshFailureCooldownUntil != null && now.isBefore(refreshFailureCooldownUntil)) {
            state = "FAILED";
        } else if (current && marker.getExpiresAt().isAfter(now)) {
            state = "READY";
        } else {
            state = userTokenRegistry.currentToken().isEmpty() ? "WAITING_FOR_TOKEN" : "STALE";
        }
        return new SyncStatus(state, properties.baseUrl().toString(), datasetVersion(),
                current ? marker.getRefreshedAt() : null, current ? marker.getExpiresAt() : null,
                current ? payload.path("schools").asInt() : 0,
                current ? payload.path("programs").asInt() : 0,
                current ? payload.path("employees").asInt() : 0,
                current ? payload.path("disciplines").asInt() : 0);
    }

    public record SyncStatus(String state, String sourceUrl, String datasetVersion,
                             Instant refreshedAt, Instant expiresAt,
                             int schools, int programs, int employees, int disciplines) {
    }

    private JsonNode markerPayload(DigitalUniversityCacheEntryEntity marker) {
        try {
            return objectMapper.readTree(Objects.toString(marker.getPayloadJson(), "{}"));
        } catch (JsonProcessingException exception) {
            return objectMapper.createObjectNode();
        }
    }

    private boolean matchesSource(JsonNode payload) {
        return payload != null
                && properties.baseUrl().toString().equals(payload.path("sourceUrl").asText())
                && datasetVersion().equals(payload.path("datasetVersion").asText());
    }

    private String datasetVersion() {
        var value = properties.cache() == null ? null : normalized(properties.cache().datasetVersion());
        return value == null ? "production-v1" : value;
    }

    @Transactional
    public void refreshReferenceDataIfStale(String bearerToken) {
        if (!cacheEnabled() || normalized(bearerToken) == null) {
            return;
        }
        var now = Instant.now();
        if (!referenceDataIsStale(now)) {
            return;
        }
        synchronized (this) {
            if (refreshFailureCooldownUntil != null && now.isBefore(refreshFailureCooldownUntil)) {
                return;
            }
        }
        try {
            refreshReferenceData(bearerToken.trim(), now);
            synchronized (this) {
                refreshFailureCooldownUntil = null;
            }
        } catch (RuntimeException exception) {
            synchronized (this) {
                refreshFailureCooldownUntil = now.plus(failureCooldown());
            }
            throw exception;
        }
    }

    @Transactional
    public void refreshReferenceData(String bearerToken, Instant now) {
        var expiresAt = now.plus(refreshInterval());
        var pageSize = pageSize();
        var maxPages = maxPages();

        var schools = items(digitalUniversityBridgeClient.getSchools(null, bearerToken));
        var programs = items(digitalUniversityBridgeClient.getEducationPrograms(null, bearerToken));
        var teacherDisciplines = collectPaged(
                (page, size) -> digitalUniversityBridgeClient.getTeacherDisciplines(
                        null, null, null, null, page, size, bearerToken), pageSize, maxPages);
        var employees = collectPaged(
                (page, size) -> digitalUniversityBridgeClient.getEmployees(null, page, size, bearerToken),
                pageSize, maxPages);
        if (schools.isEmpty() && programs.isEmpty() && teacherDisciplines.isEmpty() && employees.isEmpty()) {
            throw new IllegalStateException("Digital University returned an empty directory snapshot");
        }
        var seenSchoolIds = new LinkedHashSet<String>();
        for (var school : schools) {
            var schoolId = requiredLong(school.path("id"), "Digital University school id is missing");
            if (!seenSchoolIds.add(String.valueOf(schoolId))) {
                throw new IllegalStateException("Digital University returned duplicate school id " + schoolId);
            }
            userProvisioningService.upsertSchool(school, now);
        }
        var schoolReferenceData = userProvisioningService.buildSchoolReferenceData(schools);

        var seenProgramIds = new LinkedHashSet<Long>();
        for (var program : programs) {
            if (!seenProgramIds.add(upsertProgram(program, now))) {
                throw new IllegalStateException("Digital University returned duplicate program id");
            }
        }

        var teachingEmployeeIds = teachingEmployeeIds(teacherDisciplines);
        var seenCourseIds = new LinkedHashSet<String>();
        for (var item : teacherDisciplines) {
            seenCourseIds.add(upsertCourseFromTeacherDiscipline(item, now));
        }

        var seenEmployeeIds = new LinkedHashSet<Long>();
        for (var employee : employees) {
            var employeeId = requiredLong(employee.path("employeeId"), "Digital University employeeId is missing");
            if (!seenEmployeeIds.add(employeeId)) {
                throw new IllegalStateException("Digital University returned duplicate employeeId " + employeeId);
            }
            userProvisioningService.upsertEmployee(
                    employee,
                    bearerToken,
                    expiresAt,
                    now,
                    teachingEmployeeIds,
                    schoolReferenceData
            );
        }

        reconcileMissingSchools(seenSchoolIds, now);
        reconcileMissingPrograms(seenProgramIds, now);
        reconcileMissingEmployees(seenEmployeeIds, now);
        reconcileMissingCourses(seenCourseIds, now);

        markReferenceDataSynced(now, expiresAt, seenSchoolIds.size(), seenProgramIds.size(),
                seenEmployeeIds.size(), seenCourseIds.size());
        log.info(
                "digital_university_sync_snapshot schools={} programs={} employees={} teachingEmployees={} disciplines={}",
                seenSchoolIds.size(),
                seenProgramIds.size(),
                seenEmployeeIds.size(),
                teachingEmployeeIds.size(),
                seenCourseIds.size()
        );
    }

    private Long upsertProgram(JsonNode item, Instant now) {
        var externalProgramId = requiredLong(item.path("id"), "Digital University program id is missing");
        var entity = programRepository.findByExternalProgramId(externalProgramId)
                .orElseGet(DigitalUniversityProgramEntity::new);
        var nameKk = normalized(item.path("programNameKk").asText(null));
        var nameRu = normalized(item.path("programNameRu").asText(null));
        var nameEn = normalized(item.path("programNameEn").asText(null));
        entity.setId("du-program-" + externalProgramId);
        entity.setExternalProgramId(externalProgramId);
        entity.setCode(normalized(item.path("code").asText(null)));
        entity.setNameKk(nameKk);
        entity.setNameRu(nameRu);
        entity.setNameEn(nameEn);
        entity.setName(firstNonBlank(nameEn, nameRu, nameKk, "Program " + externalProgramId));
        var schoolId = longValue(item.path("schoolId"));
        entity.setSchoolId(schoolId == null ? null : String.valueOf(schoolId));
        entity.setActive(!item.has("status") || item.path("status").asBoolean(true));
        entity.setRawJson(writeJson(item));
        entity.setSyncedAt(now);
        entity.setDeletedAt(null);
        programRepository.save(entity);
        return externalProgramId;
    }

    private String upsertCourseFromTeacherDiscipline(JsonNode item, Instant now) {
        var subjectId = firstLong(item.path("subject").path("id"), item.path("subjectId"));
        if (subjectId == null) {
            throw new IllegalStateException("Digital University teacher discipline subject.id is missing");
        }

        var courseId = "du-subject-" + subjectId;
        var entity = courseRepository.findById(courseId)
                .orElseGet(CourseEntity::new);
        var subject = item.path("subject");
        var discipline = item.path("discipline");
        var titleKk = firstNonBlank(
                localizedRef(subject, "kk"),
                localizedRef(discipline, "kk"),
                normalized(item.path("nameKk").asText(null))
        );
        var titleRu = firstNonBlank(
                localizedRef(subject, "ru"),
                localizedRef(discipline, "ru"),
                normalized(item.path("nameRu").asText(null))
        );
        var titleEn = firstNonBlank(
                localizedRef(subject, "en"),
                localizedRef(discipline, "en"),
                normalized(item.path("nameEn").asText(null))
        );
        entity.setId(courseId);
        entity.setTitleKk(titleKk);
        entity.setTitleRu(titleRu);
        entity.setTitleEn(titleEn);
        entity.setTitle(firstNonBlank(
                titleEn,
                titleRu,
                titleKk,
                normalized(item.path("subjectName").asText(null)),
                normalized(item.path("disciplineName").asText(null)),
                "Subject " + subjectId
        ));
        entity.setCode(firstNonBlank(
                normalized(item.path("subjectCode").asText(null)),
                normalized(item.path("code").asText(null)),
                "DU-" + subjectId
        ));
        entity.setProgram(firstNonBlank(
                namedRef(item.path("program")),
                namedRef(item.path("educationProgram")),
                namedRef(item.path("degree")),
                "Digital University"
        ));
        var schoolId = longValue(item.path("school").path("id"));
        entity.setSchoolId(schoolId == null ? null : String.valueOf(schoolId));
        entity.setDegreeLevel(firstNonBlank(namedRef(item.path("degree")), "Program"));
        entity.setAcademicYear(academicYear(item, now));
        entity.setTrimester(termName(item.path("term")));
        entity.setLanguageOfInstruction(firstNonBlank(langName(item.path("languageName")), "English"));
        entity.setCredits(Math.max(1, integerValue(item.path("credits"), 1)));
        entity.setInstructorsCsv(instructorsCsv(item.path("lessonTypes")));
        entity.setDisciplineTagsCsv(CourseMetadataSupport.toCsv(
                CourseMetadataSupport.defaultTags(entity.getTitle(), entity.getProgram(), entity.getCode())
        ));
        entity.setDuSyncedAt(now);
        entity.setDuDeletedAt(null);
        courseRepository.save(entity);
        return courseId;
    }

    private List<JsonNode> collectPaged(PagedFetch fetchPage, int pageSize, int maxPages) {
        var result = new ArrayList<JsonNode>();
        var firstResponse = fetchPage.fetch(0, pageSize);
        var firstItems = items(firstResponse);
        result.addAll(firstItems);

        if (!hasPaginationMetadata(firstResponse)) {
            return result;
        }

        var totalItems = totalItems(firstResponse);
        var firstTotalPages = totalPages(firstResponse, pageSize);
        if (firstTotalPages != null && firstTotalPages > maxPages) {
            throw new IllegalStateException(
                    "Digital University response requires " + firstTotalPages + " pages, maxPages=" + maxPages
            );
        }
        if (firstTotalPages != null && firstTotalPages <= 1) {
            return requireCompleteSnapshot(result, totalItems);
        }
        if (firstTotalPages == null && firstItems.size() < pageSize) {
            return requireCompleteSnapshot(result, totalItems);
        }

        var seenPages = new LinkedHashSet<List<JsonNode>>();
        seenPages.add(firstItems);
        for (var page = 1; page < maxPages; page++) {
            var response = fetchPage.fetch(page, pageSize);
            var pageItems = items(response);
            if (!pageItems.isEmpty() && !seenPages.add(pageItems)) {
                throw new IllegalStateException("Digital University repeated a directory page");
            }
            if (totalItems != null && !Objects.equals(totalItems, totalItems(response))) {
                throw new IllegalStateException("Digital University snapshot totals changed during pagination");
            }
            result.addAll(pageItems);

            var totalPages = totalPages(response, pageSize);
            if (firstTotalPages != null && !Objects.equals(firstTotalPages, totalPages)) {
                throw new IllegalStateException("Digital University page count changed during pagination");
            }
            if (totalPages != null && page + 1 >= totalPages) {
                return requireCompleteSnapshot(result, totalItems);
            }
            if (totalPages == null && pageItems.size() < pageSize) {
                return requireCompleteSnapshot(result, totalItems);
            }
            if (pageItems.isEmpty()) {
                throw new IllegalStateException("Digital University directory snapshot is incomplete: empty page");
            }
        }
        throw new IllegalStateException("Digital University directory snapshot is incomplete: maxPages=" + maxPages);
    }

    private boolean hasPaginationMetadata(JsonNode response) {
        if (response == null || response.isMissingNode() || response.isNull()) {
            return false;
        }
        return totalItems(response) != null
                || response.has("totalPages")
                || response.has("page")
                || response.has("number");
    }

    private List<JsonNode> requireCompleteSnapshot(List<JsonNode> result, Long totalItems) {
        if (totalItems != null && result.size() != totalItems) {
            throw new IllegalStateException(
                    "Digital University directory snapshot is incomplete: expected " + totalItems + ", received " + result.size()
            );
        }
        return result;
    }

    private Set<Long> teachingEmployeeIds(List<JsonNode> teacherDisciplines) {
        var result = new LinkedHashSet<Long>();
        for (var discipline : teacherDisciplines) {
            var lessonTypes = discipline.path("lessonTypes");
            if (!lessonTypes.isArray()) {
                continue;
            }
            for (var lessonType : lessonTypes) {
                var teacherId = longValue(lessonType.path("teacher").path("id"));
                if (teacherId != null) {
                    result.add(teacherId);
                }
            }
        }
        return Set.copyOf(result);
    }

    private void reconcileMissingSchools(Set<String> seenSchoolIds, Instant now) {
        for (var school : userProvisioningService.getDigitalUniversitySchools()) {
            if (!seenSchoolIds.contains(school.getId()) && school.getDuDeletedAt() == null) {
                school.setDuDeletedAt(now);
            }
        }
    }

    private void reconcileMissingPrograms(Set<Long> seenProgramIds, Instant now) {
        for (var program : programRepository.findAll()) {
            if (!seenProgramIds.contains(program.getExternalProgramId()) && program.getDeletedAt() == null) {
                program.setActive(false);
                program.setDeletedAt(now);
            }
        }
    }

    private void reconcileMissingEmployees(Set<Long> seenEmployeeIds, Instant now) {
        for (var employee : userProvisioningService.getDigitalUniversityEmployees()) {
            if (!seenEmployeeIds.contains(employee.getDuEmployeeId()) && employee.getDuDeletedAt() == null) {
                userProvisioningService.markEmployeeDeleted(employee, now);
            }
        }
    }

    private void reconcileMissingCourses(Set<String> seenCourseIds, Instant now) {
        for (var course : courseRepository.findAll()) {
            if (course.getDuSyncedAt() != null
                    && !seenCourseIds.contains(course.getId())
                    && course.getDuDeletedAt() == null) {
                course.setDuDeletedAt(now);
            }
        }
    }

    @FunctionalInterface
    private interface PagedFetch {
        JsonNode fetch(int page, int size);
    }

    private List<JsonNode> items(JsonNode response) {
        if (response == null || response.isMissingNode() || response.isNull()) {
            throw new IllegalStateException("Digital University returned a missing directory response");
        }
        var array = response.path("items");
        if (!array.isArray()) {
            array = response.path("data");
        }
        if (!array.isArray()) {
            array = response.path("content");
        }
        if (!array.isArray() && response.isArray()) {
            array = response;
        }
        if (!array.isArray()) {
            throw new IllegalStateException("Digital University directory response does not contain an array");
        }
        var result = new ArrayList<JsonNode>();
        array.forEach(result::add);
        return result;
    }

    private Long totalItems(JsonNode response) {
        if (response == null || response.isMissingNode() || response.isNull()) {
            return null;
        }
        return firstLong(
                response.path("totalElements"),
                response.path("totalItems"),
                response.path("total"),
                response.path("count")
        );
    }

    private Integer totalPages(JsonNode response, int pageSize) {
        var explicit = integerValue(response.path("totalPages"));
        if (explicit != null) {
            return explicit;
        }
        var totalItems = totalItems(response);
        if (totalItems == null) {
            return null;
        }
        return (int) Math.ceil(totalItems / (double) Math.max(1, pageSize));
    }

    private void markReferenceDataSynced(Instant refreshedAt, Instant expiresAt,
                                        int schools, int programs, int employees, int disciplines) {
        var entity = cacheEntryRepository.findById(REFERENCE_DATA_CACHE_KEY)
                .orElseGet(DigitalUniversityCacheEntryEntity::new);
        entity.setId(REFERENCE_DATA_CACHE_KEY);
        var payload = objectMapper.createObjectNode();
        payload.put("sourceUrl", properties.baseUrl().toString());
        payload.put("datasetVersion", datasetVersion());
        payload.put("schools", schools);
        payload.put("programs", programs);
        payload.put("employees", employees);
        payload.put("disciplines", disciplines);
        entity.setPayloadJson(writeJson(payload));
        entity.setRefreshedAt(refreshedAt);
        entity.setExpiresAt(expiresAt);
        cacheEntryRepository.save(entity);
    }

    private boolean cacheEnabled() {
        return properties.enabled() && properties.cache() != null && properties.cache().enabled();
    }

    private Duration refreshInterval() {
        var value = properties.cache() == null ? null : properties.cache().refreshInterval();
        return value == null ? Duration.ofHours(24) : value;
    }

    private Duration failureCooldown() {
        var value = properties.cache() == null ? null : properties.cache().failureCooldown();
        return value == null ? Duration.ofMinutes(15) : value;
    }

    private int pageSize() {
        var value = properties.cache() == null ? 100 : properties.cache().pageSize();
        return Math.max(1, value);
    }

    private int maxPages() {
        var value = properties.cache() == null ? 50 : properties.cache().maxPages();
        return Math.max(1, value);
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

    private Long firstLong(JsonNode... nodes) {
        for (var node : nodes) {
            var value = longValue(node);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private Integer integerValue(JsonNode node) {
        var value = longValue(node);
        if (value == null || value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
            return null;
        }
        return value.intValue();
    }

    private int integerValue(JsonNode node, int fallback) {
        var value = integerValue(node);
        return value == null ? fallback : value;
    }

    private String academicYear(JsonNode item, Instant now) {
        var studyYears = item.path("studyYears");
        if (studyYears.isArray() && !studyYears.isEmpty()) {
            var first = normalized(studyYears.get(0).asText(null));
            if (first != null) {
                return first;
            }
        }
        var currentYear = java.time.LocalDate.ofInstant(now, java.time.ZoneId.systemDefault()).getYear();
        return currentYear + "-" + (currentYear + 1);
    }

    private String termName(JsonNode termNode) {
        var term = integerValue(termNode);
        return term == null ? "Term" : "Term " + term;
    }

    private String langName(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        return firstNonBlank(
                normalized(node.path("en").asText(null)),
                normalized(node.path("ru").asText(null)),
                normalized(node.path("kk").asText(null))
        );
    }

    private String instructorsCsv(JsonNode lessonTypes) {
        if (!lessonTypes.isArray()) {
            return "";
        }
        var names = new LinkedHashSet<String>();
        for (var lessonType : lessonTypes) {
            var teacher = lessonType.path("teacher");
            var name = normalized(firstNonBlank(
                    normalized(teacher.path("fullName").asText(null)),
                    String.join(" ", List.of(
                            Objects.toString(normalized(teacher.path("lastName").asText(null)), ""),
                            Objects.toString(normalized(teacher.path("firstName").asText(null)), ""),
                            Objects.toString(normalized(teacher.path("patronymic").asText(null)), "")
                    )).trim()
            ));
            if (name != null) {
                names.add(name);
            }
        }
        return String.join("|", names);
    }

    private Long requiredLong(JsonNode node, String message) {
        var value = longValue(node);
        if (value == null) {
            throw new IllegalStateException(message);
        }
        return value;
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

    private String localizedRef(JsonNode node, String language) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        var suffix = language.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + language.substring(1);
        return firstNonBlank(
                normalized(node.path("name" + suffix).asText(null)),
                normalized(node.path(language).asText(null))
        );
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to cache Digital University payload", exception);
        }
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
        var result = Objects.toString(value, "").trim();
        return result.isBlank() ? null : result;
    }
}

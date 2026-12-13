package kz.iqadam.esyllabus.integration.digital;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import kz.iqadam.esyllabus.directory.model.StaffRole;
import kz.iqadam.esyllabus.directory.persistence.SchoolRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffAssignmentRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileRepository;
import kz.iqadam.esyllabus.directory.service.DirectoryService;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityCacheEntryRepository;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramRepository;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import kz.iqadam.esyllabus.web.DigitalUniversityCachedEmployeeController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:du-directory-sync;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "digital-university.enabled=true",
        "digital-university.jwt.enabled=true",
        "digital-university.jwt.secret=dGVzdC1kdS1zZWNyZXQ=",
        "digital-university.cache.enabled=true",
        "digital-university.cache.page-size=2",
        "digital-university.cache.max-pages=10"
})
class DigitalUniversityDirectorySyncTests {

    @Autowired
    private DigitalUniversityDirectoryCacheService cacheService;

    @Autowired
    private MutableDigitalUniversityBridgeClient bridgeClient;

    @Autowired
    private StaffProfileRepository staffProfileRepository;

    @Autowired
    private StaffAssignmentRepository staffAssignmentRepository;

    @Autowired
    private SchoolRepository schoolRepository;

    @Autowired
    private DigitalUniversityProgramRepository programRepository;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private DigitalUniversityCacheEntryRepository cacheEntryRepository;

    @Autowired
    private DirectoryService directoryService;

    @Autowired
    private DigitalUniversityCachedEmployeeController cachedEmployeeController;

    @Autowired
    private kz.iqadam.esyllabus.syllabus.service.SyllabusService syllabusService;

    @Autowired
    private kz.iqadam.esyllabus.syllabus.persistence.SyllabusRepository syllabusRepository;

    @Autowired
    private WebApplicationContext applicationContext;

    @BeforeEach
    void cleanDatabase() {
        syllabusRepository.deleteAll();
        cacheEntryRepository.deleteAll();
        courseRepository.deleteAll();
        programRepository.deleteAll();
        staffAssignmentRepository.deleteAll();
        staffProfileRepository.deleteAll();
        schoolRepository.deleteAll();
        bridgeClient.reset();
    }

    @Test
    void verifiedDepartmentEmployeeCanReadCatalogWithoutTeachingRights() throws Exception {
        bridgeClient.employees = List.of(
                bridgeClient.employeeWithJobInfo(1001, 5001, "office@example.test",
                        bridgeClient.jobInfoAssignment(7, 1, "Student Services", 1, "Working")),
                bridgeClient.employeeWithJobInfo(1002, 5002, "former@example.test",
                        bridgeClient.jobInfoAssignment(7, 1, "Student Services", 3, "Dismissed")));
        bridgeClient.disciplines = List.of(bridgeClient.discipline(501, 7, 9001, "Algorithms"));
        cacheService.refreshReferenceData("du-token", Instant.now());
        var http = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        var staff = "Bearer " + directoryToken(5001);

        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$.courseCatalogReadOnly").value(true))
                .andExpect(jsonPath("$.roles[0]").value("EMPLOYEE"));
        http.perform(get("/api/courses").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value("du-subject-501"));
        http.perform(get("/api/directory/languages").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isOk());
        http.perform(post("/api/syllabi").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isForbidden());
        http.perform(get("/api/directory/staff").header(HttpHeaders.AUTHORIZATION, staff))
                .andExpect(status().isForbidden());
        for (int userId : new int[]{5002, 9999}) {
            http.perform(get("/api/courses").header(HttpHeaders.AUTHORIZATION, "Bearer " + directoryToken(userId)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void formatsTheVerifiedDeansSurnameAndTwoInitialsWithoutChangingAnUnmatchedHistoricalName() {
        var employee = (com.fasterxml.jackson.databind.node.ObjectNode)
                bridgeClient.employee(1001, 5001, "dean@example.test", 7, "Manager");
        employee.put("lastName", "Садыкова").put("firstName", "Айгүл").put("patronymic", "Маратовна");
        bridgeClient.employees = List.of(employee);
        cacheService.refreshReferenceData("du-token", Instant.now());

        assertThat(directoryService.getStaffSignatureName("dean@example.test", null)).isEqualTo("Садыкова А. М.");
        assertThat(directoryService.getStaffSignatureName("dean@example.test", "DEAN@example.test")).isEqualTo("Садыкова А. М.");
        assertThat(directoryService.getStaffSignatureName(null, "dean@example.test")).isEqualTo("Садыкова А. М.");
        assertThat(directoryService.getStaffSignatureName("former-dean@example.test", null)).isNull();
        assertThat(directoryService.getStaffSignatureName("dean@example.test", "Предыдущий подписант"))
                .isEqualTo("Предыдущий подписант");
    }

    private String directoryToken(int userId) throws Exception {
        var encoder = Base64.getUrlEncoder().withoutPadding();
        var header = encoder.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        var payload = encoder.encodeToString(("{\"sub\":" + userId + "}").getBytes(StandardCharsets.UTF_8));
        var input = header + "." + payload;
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-du-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return input + "." + encoder.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void upsertsSnapshotAndPreservesMissingRecords() {
        bridgeClient.schools = List.of(
                bridgeClient.school(7, 1001, "director@astanait.edu.kz"),
                bridgeClient.school(8, 2001, "second.director@astanait.edu.kz")
        );
        bridgeClient.programs = List.of(
                bridgeClient.program(70, 7, "CS"),
                bridgeClient.program(80, 8, "SE")
        );
        bridgeClient.employees = List.of(
                bridgeClient.employee(1001, 5001, "director@astanait.edu.kz", 7, "Manager"),
                bridgeClient.employee(1002, 5002, "dispatcher@astanait.edu.kz", 7, "Dispatcher Specialist"),
                bridgeClient.employee(1003, 5003, "lecturer@astanait.edu.kz", 7, "Senior Lecturer"),
                bridgeClient.employee(1004, 5004, "manager@astanait.edu.kz", 7, "Manager"),
                bridgeClient.dismissedEmployee(1006, 5006, "former@astanait.edu.kz", 7, "Senior Lecturer")
        );
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(501, 7, 1002, "Algorithms"),
                bridgeClient.discipline(502, 7, 1003, "Databases")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-22T03:00:00Z"));

        assertThat(staffProfileRepository.findByDuEmployeeId(1001L).orElseThrow().getRole())
                .isEqualTo(StaffRole.SCHOOL_DIRECTOR);
        assertThat(staffProfileRepository.findByDuEmployeeId(1002L).orElseThrow().getRole())
                .isEqualTo(StaffRole.TEACHER);
        assertThat(staffProfileRepository.findByDuEmployeeId(1003L).orElseThrow().getRole())
                .isEqualTo(StaffRole.TEACHER);
        assertThat(staffProfileRepository.findByDuEmployeeId(1004L).orElseThrow().getRole())
                .isEqualTo(StaffRole.EMPLOYEE);
        assertThat(staffProfileRepository.findByDuEmployeeId(1006L).orElseThrow().isActive()).isFalse();
        assertThat(courseRepository.findById("du-subject-501")).isPresent();

        var author = new kz.iqadam.esyllabus.security.CurrentUser(
                "lecturer@astanait.edu.kz", java.util.Set.of("TEACHER"));
        var syllabus = syllabusService.createSyllabus(author,
                new kz.iqadam.esyllabus.syllabus.api.SyllabusCreateRequest("du-subject-502"));

        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.programs = List.of(
                bridgeClient.program(70, 7, "CS"),
                bridgeClient.program(90, 7, "AI")
        );
        bridgeClient.employees = List.of(
                bridgeClient.employee(1001, 5001, "director@astanait.edu.kz", 7, "Manager"),
                bridgeClient.employee(1002, 5002, "dispatcher@astanait.edu.kz", 7, "Dispatcher Specialist"),
                bridgeClient.employee(1004, 5004, "manager@astanait.edu.kz", 7, "Manager"),
                bridgeClient.employee(1005, 5005, "instructor@astanait.edu.kz", 7, "Instructor"),
                bridgeClient.dismissedEmployee(1006, 5006, "former@astanait.edu.kz", 7, "Senior Lecturer")
        );
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(501, 7, 1002, "Algorithms"),
                bridgeClient.discipline(503, 7, 1005, "Machine Learning")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-23T03:00:00Z"));

        assertThat(schoolRepository.findById("8").orElseThrow().isActive()).isTrue();
        assertThat(schoolRepository.findById("8").orElseThrow().getDuDeletedAt()).isNull();
        assertThat(programRepository.findByExternalProgramId(80L).orElseThrow().isActive()).isTrue();
        assertThat(programRepository.findByExternalProgramId(80L).orElseThrow().getDeletedAt()).isNull();
        assertThat(staffProfileRepository.findByDuEmployeeId(1003L).orElseThrow().isActive()).isTrue();
        assertThat(courseRepository.findById("du-subject-502").orElseThrow().isActive()).isTrue();
        assertThat(syllabusService.getSyllabus(author, syllabus.id()).content()).isEqualTo(syllabus.content());
        assertThat(syllabusService.getCourses(author, null, null, null, null))
                .anySatisfy(course -> {
                    assertThat(course.id()).isEqualTo("du-subject-502");
                    assertThat(course.syllabusId()).isEqualTo(syllabus.id());
                });

        assertThat(programRepository.findByExternalProgramId(90L).orElseThrow().isActive()).isTrue();
        assertThat(staffProfileRepository.findByDuEmployeeId(1005L).orElseThrow().getRole())
                .isEqualTo(StaffRole.TEACHER);
        assertThat(courseRepository.findById("du-subject-503").orElseThrow().isActive()).isTrue();
        assertThat(directoryService.getSchools()).anyMatch(item -> item.id().equals("8"));
        assertThat(directoryService.getPrograms(null, null, null))
                .anyMatch(item -> item.id().equals("du-program-80"));
        assertThat(directoryService.getStaff(null, null))
                .anyMatch(item -> item.id().equals("du-employee-1003"));
        assertThat(cachedEmployeeController.getCachedEmployees(null, null, 0, 50).get("totalElements"))
                .isEqualTo(5);
    }

    @Test
    void exposesOnlyBridgeProgramsAndDerivesDegreeLevelFromOfficialCode() {
        bridgeClient.schools = List.of(bridgeClient.school(1, 1001, "director@astanait.edu.kz"));
        var softwareEngineering = (com.fasterxml.jackson.databind.node.ObjectNode) bridgeClient.program(
                11,
                1,
                "6B06102",
                "Software Engineering"
        );
        softwareEngineering.put("programNameRu", "Программная инженерия");
        softwareEngineering.put("programNameKk", "Бағдарламалық инженерия");
        bridgeClient.programs = List.of(
                softwareEngineering,
                bridgeClient.program(15, 1, "7M06105", "Computer science and engineering"),
                bridgeClient.program(23, 1, "8D06101", "Computer Science")
        );
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(113, 1, 1002, "Software Quality Assurance")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-08-31T03:00:00Z"));

        var programs = directoryService.getPrograms("1", null, null);
        assertThat(programs).hasSize(3);
        assertThat(programs)
                .extracting(item -> item.id())
                .containsExactlyInAnyOrder("du-program-11", "du-program-15", "du-program-23");
        assertThat(programs)
                .extracting(item -> item.degreeLevel())
                .containsExactlyInAnyOrder("Bachelor", "Master", "PhD");
        assertThat(programs).noneMatch(item -> item.id().startsWith("program-"));
        assertThat(directoryService.getPrograms("1", "Bachelor", null))
                .singleElement()
                .satisfies(program -> {
                    assertThat(program.id()).isEqualTo("du-program-11");
                    assertThat(program.name()).isEqualTo("Software Engineering");
                    assertThat(program.nameRu()).isEqualTo("Программная инженерия");
                    assertThat(program.nameKk()).isEqualTo("Бағдарламалық инженерия");
                    assertThat(program.nameEn()).isEqualTo("Software Engineering");
                });
    }

    @Test
    void rejectsIncompleteEmployeeSnapshotWithoutChangingStoredDirectory() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.programs = List.of(bridgeClient.program(70, 7, "CS"));
        bridgeClient.employees = List.of(
                bridgeClient.employee(1001, 5001, "director@astanait.edu.kz", 7, "Manager")
        );

        var firstSync = Instant.parse("2026-07-22T03:00:00Z");
        cacheService.refreshReferenceData("du-token", firstSync);

        bridgeClient.reportedEmployeeTotal = 2;
        assertThatThrownBy(() -> cacheService.refreshReferenceData(
                "du-token",
                Instant.parse("2026-07-23T03:00:00Z")
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("snapshot is incomplete");

        var employee = staffProfileRepository.findByDuEmployeeId(1001L).orElseThrow();
        assertThat(employee.isActive()).isTrue();
        assertThat(employee.getDuSyncedAt()).isEqualTo(firstSync);
        assertThat(cacheEntryRepository.findById("reference-data-v3").orElseThrow().getRefreshedAt())
                .isEqualTo(firstSync);
    }

    @Test
    void synchronizesEveryTeacherDisciplinePage() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(501, 7, 1001, "Algorithms"),
                bridgeClient.discipline(502, 7, 1002, "Databases"),
                bridgeClient.discipline(503, 7, 1003, "Machine Learning"),
                bridgeClient.discipline(504, 7, 1004, "Computer Networks"),
                bridgeClient.discipline(505, 7, 1005, "Operating Systems")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-22T03:00:00Z"));

        assertThat(courseRepository.findAll())
                .extracting(item -> item.getId())
                .containsExactlyInAnyOrder(
                        "du-subject-501",
                        "du-subject-502",
                        "du-subject-503",
                        "du-subject-504",
                        "du-subject-505"
                );
    }

    @Test
    void importsAllRecordsWhenBridgeAliasesPageZeroToPageOne() {
        bridgeClient.oneBasedPages = true;
        bridgeClient.employees = IntStream.range(1001, 1006)
                .mapToObj(id -> bridgeClient.employee(id, id + 4000, "teacher" + id + "@example.test", 7, "Lecturer"))
                .toList();
        bridgeClient.disciplines = IntStream.range(501, 506)
                .mapToObj(id -> bridgeClient.discipline(id, 7, id + 500, "Discipline " + id))
                .toList();
        var now = Instant.parse("2026-12-14T02:00:00Z");

        cacheService.refreshReferenceData("du-token", now);

        assertThat(staffProfileRepository.findAll()).extracting(profile -> profile.getDuEmployeeId())
                .containsExactlyInAnyOrder(1001L, 1002L, 1003L, 1004L, 1005L);
        assertThat(courseRepository.findAll()).extracting(course -> course.getId())
                .containsExactlyInAnyOrder("du-subject-501", "du-subject-502", "du-subject-503", "du-subject-504", "du-subject-505");
        var marker = cacheEntryRepository.findById("reference-data-v3").orElseThrow();
        assertThat(marker.getRefreshedAt()).isEqualTo(now);
        assertThat(marker.getExpiresAt()).isEqualTo(now.plus(java.time.Duration.ofDays(7)));
    }

    @Test
    void rejectsAnEndpointThatKeepsReturningItsFirstPage() {
        bridgeClient.disciplines = List.of(bridgeClient.discipline(500, 7, 1001, "Existing course"));
        var firstSync = Instant.parse("2026-12-13T02:00:00Z");
        cacheService.refreshReferenceData("du-token", firstSync);
        bridgeClient.disciplines = List.of(bridgeClient.discipline(501, 7, 1001, "Uncommitted course"));
        bridgeClient.employees = IntStream.range(1001, 1006)
                .mapToObj(id -> bridgeClient.employee(id, id + 4000, "teacher" + id + "@example.test", 7, "Lecturer"))
                .toList();
        bridgeClient.employeeResponseOverride = bridgeClient.employeePage(0, 2);

        assertThatThrownBy(() -> cacheService.refreshReferenceData("du-token", firstSync.plusSeconds(60)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("repeated a directory page");
        assertThat(courseRepository.findAll()).extracting(course -> course.getId()).containsExactly("du-subject-500");
        assertThat(staffProfileRepository.findAll()).isEmpty();
        assertThat(cacheEntryRepository.findById("reference-data-v3").orElseThrow().getRefreshedAt()).isEqualTo(firstSync);
    }

    @Test
    void persistsLongDigitalUniversityCourseMetadata() {
        var degreeLevel = "Bachelor of Engineering and Technology academic qualification";
        var academicYear = "2026-2027 extended academic year description";
        var language = "English, Kazakh and Russian multilingual instruction";
        var discipline = (com.fasterxml.jackson.databind.node.ObjectNode) bridgeClient.discipline(
                601,
                7,
                1001,
                "Distributed Systems"
        );
        discipline.set("degree", bridgeClient.namedRef(1, degreeLevel));
        discipline.set("studyYears", JsonNodeFactory.instance.arrayNode().add(academicYear));
        discipline.putObject("languageName").put("en", language);
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.disciplines = List.of(discipline);

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-08-28T03:00:00Z"));

        assertThat(courseRepository.findById("du-subject-601").orElseThrow())
                .satisfies(course -> {
                    assertThat(course.getDegreeLevel()).isEqualTo(degreeLevel);
                    assertThat(course.getAcademicYear()).isEqualTo(academicYear);
                    assertThat(course.getLanguageOfInstruction()).isEqualTo(language);
                });
    }

    @Test
    void synchronizesCurrentEmployeeJobInfoShape() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.employees = List.of(bridgeClient.employeeWithJobInfo(
                1002,
                5002,
                "lecturer@astanait.edu.kz",
                bridgeClient.jobInfoAssignment(7, 2, "Senior Lecturer", 1, "Working")
        ));

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-22T03:00:00Z"));

        var employee = staffProfileRepository.findByDuEmployeeId(1002L).orElseThrow();
        assertThat(employee.getSchoolId()).isEqualTo("7");
        assertThat(employee.getPositionTitle()).isEqualTo("Senior Lecturer");
        assertThat(employee.getRole()).isEqualTo(StaffRole.TEACHER);
        assertThat(staffAssignmentRepository.findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(employee.getId()))
                .singleElement()
                .satisfies(assignment -> {
                    assertThat(assignment.getDepartmentTypeId()).isEqualTo(2L);
                    assertThat(assignment.getStatusName()).isEqualTo("Working");
                    assertThat(assignment.isActiveSchoolAssignment()).isTrue();
                });
    }

    @ParameterizedTest
    @CsvSource({"en, Lecturer", "ru, Старший преподаватель", "kk, Аға оқытушы"})
    void recognizesTeacherWithoutDisciplinesUsingShortLocalizedPosition(String language, String title) {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        var job = (com.fasterxml.jackson.databind.node.ObjectNode)
                bridgeClient.jobInfoAssignment(7, 2, "Staff", 1, "Working");
        job.putObject("position").put("nameEn", "Staff").put(language, title);
        bridgeClient.employees = List.of(bridgeClient.employeeWithJobInfo(
                1002, 5002, "new.teacher@astanait.edu.kz", job));

        cacheService.refreshReferenceData("du-token", Instant.now());

        var teacher = staffProfileRepository.findByDuEmployeeId(1002L).orElseThrow();
        assertThat(teacher.getRole()).isEqualTo(StaffRole.TEACHER);
        assertThat(teacher.isActive()).isTrue();
        assertThat(teacher.getSchoolId()).isEqualTo("7");
    }

    @ParameterizedTest
    @CsvSource({"en, Dismissed", "ru, Уволен", "kk, Жұмыстан босатылған"})
    void excludesDismissedTeacherUsingShortLocalizedStatus(String language, String status) {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        var job = (com.fasterxml.jackson.databind.node.ObjectNode)
                bridgeClient.jobInfoAssignment(7, 2, "Lecturer", 1, "Working");
        job.putObject("status").put(language, status);
        bridgeClient.employees = List.of(bridgeClient.employeeWithJobInfo(
                1002, 5002, "former.teacher@astanait.edu.kz", job));
        bridgeClient.disciplines = List.of(bridgeClient.discipline(22, 7, 1002, "Algorithms"));

        cacheService.refreshReferenceData("du-token", Instant.now());

        var teacher = staffProfileRepository.findByDuEmployeeId(1002L).orElseThrow();
        assertThat(teacher.getRole()).isEqualTo(StaffRole.EMPLOYEE);
        assertThat(teacher.isActive()).isFalse();
    }

    @Test
    void mapsSchoolOrganizationIdsAndProvisionsHeadWithoutJobInfo() {
        bridgeClient.schools = List.of(bridgeClient.school(
                1,
                1065,
                12251,
                "director@astanait.edu.kz",
                "School of Software Engineering"
        ));
        bridgeClient.employees = List.of(
                bridgeClient.employeeWithJobInfo(
                        2,
                        2,
                        "teacher@astanait.edu.kz",
                        bridgeClient.jobInfoAssignment(
                                31,
                                2,
                                "School of Software Engineering",
                                "Senior Lecturer",
                                1,
                                "Working"
                        )
                ),
                bridgeClient.employeeWithJobInfo(
                        1065,
                        12251,
                        "director@astanait.edu.kz"
                ),
                bridgeClient.employeeWithJobInfo(
                        1,
                        1,
                        "employee@astanait.edu.kz",
                        bridgeClient.jobInfoAssignment(
                                46,
                                1,
                                "Department of Academic Affairs",
                                "Dispatcher Specialist",
                                1,
                                "Working"
                        )
                )
        );
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(22, 1, 2, "Cloud Computing")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-08-28T03:00:00Z"));

        var teacher = staffProfileRepository.findByDuEmployeeId(2L).orElseThrow();
        assertThat(teacher.getRole()).isEqualTo(StaffRole.TEACHER);
        assertThat(teacher.getSchoolId()).isEqualTo("1");
        assertThat(staffAssignmentRepository.findByDuEmployeeId(2L))
                .singleElement()
                .satisfies(assignment -> {
                    assertThat(assignment.getDuOrganizationId()).isEqualTo(31L);
                    assertThat(assignment.getSchoolId()).isEqualTo("1");
                });

        var director = staffProfileRepository.findByDuEmployeeId(1065L).orElseThrow();
        assertThat(director.getRole()).isEqualTo(StaffRole.SCHOOL_DIRECTOR);
        assertThat(director.getSchoolId()).isEqualTo("1");
        assertThat(director.isActive()).isTrue();
        assertThat(staffAssignmentRepository.findByDuEmployeeId(1065L))
                .singleElement()
                .satisfies(assignment -> {
                    assertThat(assignment.getSchoolId()).isEqualTo("1");
                    assertThat(assignment.getPositionTitle()).isEqualTo("School Director");
                });

        assertThat(schoolRepository.findById("31")).isEmpty();
        assertThat(schoolRepository.findById("46")).isEmpty();
        var employeeWithoutSchool = staffProfileRepository.findByDuEmployeeId(1L).orElseThrow();
        assertThat(employeeWithoutSchool.getRole()).isEqualTo(StaffRole.EMPLOYEE);
        assertThat(employeeWithoutSchool.getSchoolId()).isEmpty();
        assertThat(employeeWithoutSchool.isActive()).isFalse();
        assertThat(directoryService.getStaff("1", null))
                .extracting(item -> item.id())
                .containsExactlyInAnyOrder("du-employee-2", "du-employee-1065");
    }

    @Test
    void synchronizesMultipleAssignmentsAndUsesOnlyActiveSchoolMemberships() {
        bridgeClient.schools = List.of(
                bridgeClient.school(7, 1001, "director@astanait.edu.kz"),
                bridgeClient.school(8, 2001, "second.director@astanait.edu.kz")
        );
        bridgeClient.employees = List.of(
                bridgeClient.employeeWithSharedAssignmentDetails(
                        1001,
                        5001,
                        "director@astanait.edu.kz",
                        "Director of School",
                        1,
                        "Working",
                        bridgeClient.organizationAssignment(7, 2),
                        bridgeClient.organizationAssignment(8, 2)
                ),
                bridgeClient.employeeWithAssignments(
                        1002,
                        5002,
                        "part.time@astanait.edu.kz",
                        bridgeClient.assignment(7, 2, "Lecturer", 2, "Dismissed"),
                        bridgeClient.assignment(8, 2, "Lecturer", 1, "Working")
                ),
                bridgeClient.employeeWithAssignments(
                        1003,
                        5003,
                        "dispatcher@astanait.edu.kz",
                        bridgeClient.assignment(46, 1, "Dispatcher Specialist", 1, "Working")
                ),
                bridgeClient.employeeWithAssignments(
                        1004,
                        5004,
                        "library@astanait.edu.kz",
                        bridgeClient.assignment(47, 1, "Librarian", 1, "Working")
                ),
                bridgeClient.employeeWithAssignments(
                        1005,
                        5005,
                        "teacher.ru@astanait.edu.kz",
                        bridgeClient.assignment(8, 2, "Старший преподаватель", 1, "Работает")
                ),
                bridgeClient.employeeWithAssignments(
                        1006,
                        5006,
                        "teacher.kk@astanait.edu.kz",
                        bridgeClient.assignment(8, 2, "Аға оқытушы", 1, "Жұмыс істейді")
                )
        );
        bridgeClient.disciplines = List.of(
                bridgeClient.discipline(501, 8, 1002, "Algorithms")
        );

        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-24T03:00:00Z"));

        var director = staffProfileRepository.findByDuEmployeeId(1001L).orElseThrow();
        assertThat(director.getRole()).isEqualTo(StaffRole.SCHOOL_DIRECTOR);
        assertThat(director.getSchoolId()).isEqualTo("7");
        assertThat(staffAssignmentRepository.findByDuEmployeeId(1001L))
                .filteredOn(assignment -> assignment.isActiveSchoolAssignment())
                .hasSize(2)
                .allSatisfy(assignment -> {
                    assertThat(assignment.getPositionTitle()).isEqualTo("Director of School");
                    assertThat(assignment.getStatusName()).isEqualTo("Working");
                });

        var partTimeTeacher = staffProfileRepository.findByDuEmployeeId(1002L).orElseThrow();
        assertThat(partTimeTeacher.isActive()).isTrue();
        assertThat(partTimeTeacher.getSchoolId()).isEqualTo("8");
        assertThat(directoryService.getStaff("7", null))
                .noneMatch(item -> item.id().equals("du-employee-1002"));
        assertThat(directoryService.getStaff("8", null))
                .anyMatch(item -> item.id().equals("du-employee-1002")
                        && item.schoolAssignments().size() == 1);

        assertThat(staffProfileRepository.findByDuEmployeeId(1003L).orElseThrow().isActive()).isFalse();
        assertThat(staffProfileRepository.findByDuEmployeeId(1004L).orElseThrow().getRole())
                .isEqualTo(StaffRole.LIBRARIAN);
        assertThat(staffProfileRepository.findByDuEmployeeId(1004L).orElseThrow().isActive()).isTrue();
        assertThat(staffProfileRepository.findByDuEmployeeId(1005L).orElseThrow().getRole())
                .isEqualTo(StaffRole.TEACHER);
        assertThat(staffProfileRepository.findByDuEmployeeId(1006L).orElseThrow().getRole())
                .isEqualTo(StaffRole.TEACHER);

        bridgeClient.employees = List.of(
                bridgeClient.employeeWithAssignments(
                        1001,
                        5001,
                        "director@astanait.edu.kz",
                        bridgeClient.assignment(7, 2, "Director of School", 1, "Working")
                )
        );
        bridgeClient.disciplines = List.of();
        cacheService.refreshReferenceData("du-token", Instant.parse("2026-07-25T03:00:00Z"));

        assertThat(staffAssignmentRepository.findById("du-assignment-1001-8").orElseThrow().getDeletedAt())
                .isNotNull();
        assertThat(directoryService.getStaffByUsername("director@astanait.edu.kz").schoolAssignments())
                .extracting(item -> item.schoolId())
                .containsExactly("7");
    }

    @Test
    void replacesFreshLegacyOrDifferentSourceMarkerWithoutWaitingForTtl() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.employees = List.of(bridgeClient.employee(1001, 5001, "director@astanait.edu.kz", 7, "Lecturer"));
        cacheService.refreshReferenceData("du-token", Instant.now());
        assertThat(cacheService.getSyncStatus().state()).isEqualTo("READY");
        assertThat(cacheService.getSyncStatus().employees()).isEqualTo(1);
        for (var oldPayload : List.of("{}", "{\"sourceUrl\":\"https://test.invalid\",\"datasetVersion\":\"production-v1\"}",
                "{\"sourceUrl\":\"https://bridge-du.astanait.edu.kz\",\"datasetVersion\":\"test-v1\"}")) {
            var marker = cacheEntryRepository.findById("reference-data-v3").orElseThrow();
            marker.setPayloadJson(oldPayload);
            cacheEntryRepository.save(marker);
            assertThat(cacheService.getSyncStatus().state()).isEqualTo("WAITING_FOR_TOKEN");
            assertThat(cacheService.getSyncStatus().employees()).isZero();
            cacheService.refreshReferenceDataIfStale("du-token");
            assertThat(cacheService.getSyncStatus().state()).isEqualTo("READY");
        }
    }

    @Test
    void rejectsMalformedAndEmptySnapshotsWithoutDeletingExistingDirectory() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        cacheService.refreshReferenceData("du-token", Instant.now());
        var previous = cacheEntryRepository.findById("reference-data-v3").orElseThrow().getRefreshedAt();
        bridgeClient.employeeResponseOverride = JsonNodeFactory.instance.objectNode().put("error", "upstream failure");
        assertThatThrownBy(() -> cacheService.refreshReferenceData("du-token", Instant.now()))
                .hasMessageContaining("does not contain an array");
        bridgeClient.reset();
        assertThatThrownBy(() -> cacheService.refreshReferenceData("du-token", Instant.now()))
                .hasMessageContaining("empty directory snapshot");
        assertThat(schoolRepository.findById("7").orElseThrow().isActive()).isTrue();
        assertThat(cacheEntryRepository.findById("reference-data-v3").orElseThrow().getRefreshedAt()).isEqualTo(previous);
    }

    @Test
    void rejectsPageLimitWithoutTotalsInsteadOfAcceptingTruncatedDirectory() {
        bridgeClient.schools = List.of(bridgeClient.school(7, 1001, "director@astanait.edu.kz"));
        bridgeClient.employees = IntStream.range(1001, 1023)
                .mapToObj(id -> bridgeClient.employee(id, id + 4000, "employee" + id + "@astanait.edu.kz", 7, "Lecturer"))
                .toList();
        bridgeClient.omitEmployeeTotals = true;
        assertThatThrownBy(() -> cacheService.refreshReferenceData("du-token", Instant.now()))
                .hasMessageContaining("maxPages=10");
        assertThat(staffProfileRepository.count()).isZero();
        assertThat(schoolRepository.count()).isZero();
        assertThat(cacheEntryRepository.count()).isZero();
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        @Primary
        MutableDigitalUniversityBridgeClient mutableDigitalUniversityBridgeClient() {
            return new MutableDigitalUniversityBridgeClient();
        }
    }

    static class MutableDigitalUniversityBridgeClient implements DigitalUniversityBridgeClient {

        private final JsonNodeFactory json = JsonNodeFactory.instance;
        private List<JsonNode> schools = List.of();
        private List<JsonNode> programs = List.of();
        private List<JsonNode> employees = List.of();
        private List<JsonNode> disciplines = List.of();
        private Integer reportedEmployeeTotal;
        private JsonNode employeeResponseOverride;
        private boolean omitEmployeeTotals;
        private boolean oneBasedPages;

        void reset() {
            schools = List.of();
            programs = List.of();
            employees = List.of();
            disciplines = List.of();
            reportedEmployeeTotal = null;
            employeeResponseOverride = null;
            omitEmployeeTotals = false;
            oneBasedPages = false;
        }

        @Override
        public JsonNode getStudentByEmail(String email) {
            return json.objectNode();
        }

        @Override
        public JsonNode getStudentByEmail(String email, String bearerToken) {
            return json.objectNode();
        }

        @Override
        public JsonNode getStudents(Integer course, Integer schoolId, Integer programId, int page, int size) {
            return json.objectNode();
        }

        @Override
        public JsonNode getStudents(Integer course, Integer schoolId, Integer programId, int page, int size, String bearerToken) {
            return json.objectNode();
        }

        @Override
        public JsonNode getEmployees() {
            return employeePage(0, 50);
        }

        @Override
        public JsonNode getEmployees(Integer schoolId, int page, int size) {
            return employeePage(page, size);
        }

        @Override
        public JsonNode getEmployees(Integer schoolId, int page, int size, String bearerToken) {
            return employeePage(page, size);
        }

        @Override
        public JsonNode getEmployee(Integer employeeId) {
            return findEmployee(employeeId);
        }

        @Override
        public JsonNode getEmployee(Integer employeeId, String bearerToken) {
            return findEmployee(employeeId);
        }

        @Override
        public JsonNode getSchools() {
            return itemsResponse(schools);
        }

        @Override
        public JsonNode getSchools(Integer schoolId) {
            return itemsResponse(schools);
        }

        @Override
        public JsonNode getSchools(Integer schoolId, String bearerToken) {
            return itemsResponse(schools);
        }

        @Override
        public JsonNode getEducationPrograms() {
            return itemsResponse(programs);
        }

        @Override
        public JsonNode getEducationPrograms(Integer programId) {
            return itemsResponse(programs);
        }

        @Override
        public JsonNode getEducationPrograms(Integer programId, String bearerToken) {
            return itemsResponse(programs);
        }

        @Override
        public JsonNode getTeacherDisciplines() {
            return itemsResponse(disciplines);
        }

        @Override
        public JsonNode getTeacherDisciplines(Integer schoolId, Integer teacherId, Integer academicYear, Integer term) {
            return itemsResponse(disciplines);
        }

        @Override
        public JsonNode getTeacherDisciplines(
                Integer schoolId,
                Integer teacherId,
                Integer academicYear,
                Integer term,
                String bearerToken
        ) {
            return itemsResponse(disciplines);
        }

        @Override
        public JsonNode getTeacherDisciplines(
                Integer schoolId,
                Integer teacherId,
                Integer academicYear,
                Integer term,
                int page,
                int size,
                String bearerToken
        ) {
            return disciplinePage(page, size);
        }

        JsonNode school(int id, int headEmployeeId, String headEmail) {
            return school(id, headEmployeeId, headEmployeeId + 10000, headEmail, "School " + id);
        }

        JsonNode school(int id, int headEmployeeId, int headUserId, String headEmail, String name) {
            var school = json.objectNode();
            school.put("id", id);
            school.put("schoolNameEn", name);
            school.put("status", true);
            var head = school.putObject("schoolHead");
            head.put("employeeId", headEmployeeId);
            head.put("userId", headUserId);
            head.put("email", headEmail);
            return school;
        }

        JsonNode program(int id, int schoolId, String code) {
            return program(id, schoolId, code, "Program " + code);
        }

        JsonNode program(int id, int schoolId, String code, String name) {
            var program = json.objectNode();
            program.put("id", id);
            program.put("schoolId", schoolId);
            program.put("code", code);
            program.put("programNameEn", name);
            program.put("status", true);
            return program;
        }

        JsonNode employee(int employeeId, int userId, String email, int schoolId, String position) {
            var employee = json.objectNode();
            employee.put("employeeId", employeeId);
            employee.put("userId", userId);
            employee.put("email", email);
            employee.put("firstName", "Employee" + employeeId);
            employee.put("lastName", "Test");
            employee.set("position", namedRef(employeeId, position));
            employee.set("department", namedRef(20, "Academic Office"));
            employee.set("school", namedRef(schoolId, "School " + schoolId));
            employee.set("status", namedRef(1, "Working"));
            return employee;
        }

        JsonNode dismissedEmployee(int employeeId, int userId, String email, int schoolId, String position) {
            var employee = (com.fasterxml.jackson.databind.node.ObjectNode) employee(
                    employeeId,
                    userId,
                    email,
                    schoolId,
                    position
            );
            employee.set("status", namedRef(2, "Dismissed"));
            return employee;
        }

        JsonNode employeeWithAssignments(
                int employeeId,
                int userId,
                String email,
                JsonNode... assignments
        ) {
            var employee = json.objectNode();
            employee.put("employeeId", employeeId);
            employee.put("userId", userId);
            employee.put("email", email);
            employee.put("firstName", "Employee" + employeeId);
            employee.put("lastName", "Test");
            var departments = employee.putArray("departments");
            for (var assignment : assignments) {
                departments.add(assignment);
            }
            return employee;
        }

        JsonNode employeeWithJobInfo(
                int employeeId,
                int userId,
                String email,
                JsonNode... jobs
        ) {
            var employee = json.objectNode();
            employee.put("employeeId", employeeId);
            employee.put("userId", userId);
            employee.put("email", email);
            employee.put("firstName", "Employee" + employeeId);
            employee.put("lastName", "Test");
            var jobInfo = employee.putArray("jobInfo");
            for (var job : jobs) {
                jobInfo.add(job);
            }
            return employee;
        }

        JsonNode jobInfoAssignment(
                int organizationId,
                int departmentTypeId,
                String positionName,
                int statusId,
                String statusName
        ) {
            return jobInfoAssignment(
                    organizationId,
                    departmentTypeId,
                    "School " + organizationId,
                    positionName,
                    statusId,
                    statusName
            );
        }

        JsonNode jobInfoAssignment(
                int organizationId,
                int departmentTypeId,
                String organizationName,
                String positionName,
                int statusId,
                String statusName
        ) {
            var job = json.objectNode();
            job.set("department", namedRef(organizationId, organizationName));
            var departmentType = job.putObject("departmentType");
            departmentType.put("id", departmentTypeId);
            departmentType.put("name", departmentTypeId == 2 ? "School" : "Department");
            job.set("position", namedRef(organizationId * 10, positionName));
            job.set("status", namedRef(statusId, statusName));
            return job;
        }

        JsonNode employeeWithSharedAssignmentDetails(
                int employeeId,
                int userId,
                String email,
                String positionName,
                int statusId,
                String statusName,
                JsonNode... assignments
        ) {
            var employee = (com.fasterxml.jackson.databind.node.ObjectNode) employeeWithAssignments(
                    employeeId,
                    userId,
                    email,
                    assignments
            );
            employee.set("position", namedRef(employeeId * 10, positionName));
            employee.set("status", namedRef(statusId, statusName));
            return employee;
        }

        JsonNode organizationAssignment(int organizationId, int departmentTypeId) {
            var assignment = json.objectNode();
            assignment.put("id", organizationId);
            assignment.put("nameEn", departmentTypeId == 2
                    ? "School " + organizationId
                    : "Department " + organizationId);
            var departmentType = assignment.putObject("departmentType");
            departmentType.put("id", departmentTypeId);
            departmentType.put("name", departmentTypeId == 2 ? "School" : "Department");
            return assignment;
        }

        JsonNode assignment(
                int organizationId,
                int departmentTypeId,
                String positionName,
                int statusId,
                String statusName
        ) {
            var assignment = (com.fasterxml.jackson.databind.node.ObjectNode) organizationAssignment(
                    organizationId,
                    departmentTypeId
            );
            var position = assignment.putObject("position");
            position.put("id", organizationId * 10);
            position.put("name", positionName);
            var status = assignment.putObject("status");
            status.put("id", statusId);
            status.put("name", statusName);
            return assignment;
        }

        JsonNode discipline(int subjectId, int schoolId, int teacherId, String name) {
            var discipline = json.objectNode();
            discipline.set("subject", namedRef(subjectId, name));
            discipline.set("school", namedRef(schoolId, "School " + schoolId));
            discipline.set("degree", namedRef(1, "Bachelor"));
            discipline.putArray("studyYears").add("2026-2027");
            discipline.put("term", 1);
            var language = discipline.putObject("languageName");
            language.put("en", "English");
            discipline.put("credits", 5);
            var lessonType = discipline.putArray("lessonTypes").addObject();
            lessonType.put("lessonTypeId", 1);
            lessonType.put("lessonTypeNameEn", "Lecture");
            var teacher = lessonType.putObject("teacher");
            teacher.put("id", teacherId);
            teacher.put("firstName", "Employee" + teacherId);
            teacher.put("lastName", "Test");
            return discipline;
        }

        private JsonNode employeePage(int page, int size) {
            if (employeeResponseOverride != null) {
                return employeeResponseOverride;
            }
            var response = json.objectNode();
            var normalizedSize = Math.max(1, size);
            var total = reportedEmployeeTotal == null ? employees.size() : reportedEmployeeTotal;
            var from = Math.min(Math.max(0, oneBasedPages ? page - 1 : page) * normalizedSize, employees.size());
            var to = Math.min(from + normalizedSize, employees.size());
            response.put("page", oneBasedPages ? Math.max(1, page) : page);
            response.put("pageSize", normalizedSize);
            response.put("number", oneBasedPages ? Math.max(1, page) : page);
            response.put("totalElements", total);
            response.put("totalPages", (int) Math.ceil(total / (double) normalizedSize));
            if (omitEmployeeTotals) {
                response.remove("totalElements");
                response.remove("totalPages");
            }
            var data = response.putArray("data");
            employees.subList(from, to).forEach(data::add);
            return response;
        }

        private JsonNode disciplinePage(int page, int size) {
            var response = json.objectNode();
            var normalizedSize = Math.max(1, size);
            var from = Math.min(Math.max(0, oneBasedPages ? page - 1 : page) * normalizedSize, disciplines.size());
            var to = Math.min(from + normalizedSize, disciplines.size());
            response.put("page", oneBasedPages ? Math.max(1, page) : page);
            response.put("pageSize", normalizedSize);
            response.put("totalElements", disciplines.size());
            response.put("totalPages", (int) Math.ceil(disciplines.size() / (double) normalizedSize));
            var items = response.putArray("items");
            disciplines.subList(from, to).forEach(items::add);
            return response;
        }

        private JsonNode findEmployee(Integer employeeId) {
            return employees.stream()
                    .filter(item -> item.path("employeeId").asInt() == employeeId)
                    .findFirst()
                    .orElseGet(json::objectNode);
        }

        private JsonNode itemsResponse(List<JsonNode> values) {
            var response = json.objectNode();
            ArrayNode items = response.putArray("items");
            values.forEach(items::add);
            return response;
        }

        private JsonNode namedRef(int id, String nameEn) {
            var node = json.objectNode();
            node.put("id", id);
            node.put("nameEn", nameEn);
            return node;
        }
    }
}

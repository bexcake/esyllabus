package kz.iqadam.esyllabus.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import kz.iqadam.esyllabus.security.CurrentUser;
import kz.iqadam.esyllabus.syllabus.api.SyllabusCreateRequest;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusRepository;
import kz.iqadam.esyllabus.syllabus.service.SyllabusService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:syllabus-policy-tests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@Import(WorkflowTestFixturesConfiguration.class)
@Transactional
class SyllabusSectionPolicyIntegrationTests {
    private static final String POLICY = "/api/schools/school-public-policy/syllabus-sections";

    @Autowired ObjectMapper mapper;
    @Autowired WebApplicationContext context;
    @Autowired SyllabusService syllabi;
    @Autowired SyllabusRepository repository;
    @Autowired kz.iqadam.esyllabus.requests.persistence.LibraryRequestRepository libraryRequests;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    void preservesDefaultRequirementsAndExistingContentShape() throws Exception {
        var settings = settings();
        assertThat(settings.path("revision").asLong()).isZero();
        assertThat(settings.path("sections").size()).isEqualTo(17);
        for (var rule : settings.path("sections")) {
            assertThat(rule.path("enabled").asBoolean()).isTrue();
            assertThat(rule.path("required").asBoolean()).isTrue();
        }
        var syllabus = create();
        assertThat(syllabus.path("sectionsTotal").asInt()).isEqualTo(17);
        assertThat(syllabus.path("content").has("workload")).isTrue();
        assertThat(syllabus.path("sectionPolicy").path("schoolId").asText()).isEqualTo("school-public-policy");
    }

    @Test
    void restrictsCreationAtBothHttpAndServiceBoundaries() throws Exception {
        for (var role : Set.of("LIBRARIAN", "STUDENT", "EMPLOYEE", "ADMIN")) {
            mvc.perform(post("/api/syllabi").with(user("librarian").roles(role)))
                    .andExpect(status().isForbidden());
            assertThatThrownBy(() -> syllabi.createSyllabus(new CurrentUser("librarian", Set.of(role)), new SyllabusCreateRequest(null)))
                    .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        }
        mvc.perform(post("/api/syllabi").with(user("director").roles("DIRECTOR")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/syllabi").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/syllabi")) .andExpect(status().isUnauthorized());
    }

    @Test
    void settingsCanOnlyBeChangedByTheSchoolsCurrentDirector() throws Exception {
        var payload = payload(settings());
        for (var role : Set.of("TEACHER", "LIBRARIAN")) {
            mvc.perform(put(POLICY).with(user("director").roles(role)).contentType(MediaType.APPLICATION_JSON).content(payload.toString()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(put(POLICY).with(user("director-computing").roles("DIRECTOR"))
                        .contentType(MediaType.APPLICATION_JSON).content(payload.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/syllabus-section-policies").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/syllabus-section-policies").with(user("director").roles("DIRECTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].schoolId").value("school-public-policy"));
    }

    @Test
    void validatesRulesAndRejectsStaleWrites() throws Exception {
        var initial = settings();
        var badIdentity = payload(initial);
        rule(badIdentity, "core-info").put("enabled", false).put("required", false);
        save(badIdentity, 400);
        var badRequired = payload(initial);
        rule(badRequired, "overview").put("enabled", false);
        save(badRequired, 400);
        var duplicate = payload(initial);
        ((ObjectNode) duplicate.withArray("sections").get(1)).put("key", "core-info");
        save(duplicate, 400);
        var unknown = payload(initial);
        ((ObjectNode) unknown.withArray("sections").get(1)).put("key", "unknown");
        save(unknown, 400);
        var missing = payload(initial);
        missing.withArray("sections").remove(0);
        save(missing, 400);
        save(payload(initial), 200);
        assertThat(settings().path("revision").asLong()).isEqualTo(1);
        save(payload(initial), 409);
    }

    @Test
    void optionalAndHiddenSectionsDoNotBlockReviewAndSubmittedPolicyIsFrozen() throws Exception {
        var settings = minimalPolicy();
        rule(settings, "overview").put("enabled", true).put("required", false);
        save(settings, 200);
        var syllabus = create();
        var id = syllabus.path("id").asText();
        assertThat(syllabus.path("progress").asInt()).isEqualTo(100);
        mvc.perform(post("/api/syllabi/{id}/submit-review", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Pending Director Review"));
        var changed = payload(settings());
        rule(changed, "overview").put("required", true);
        save(changed, 200);
        mvc.perform(get("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sectionPolicy.revision").value(1))
                .andExpect(jsonPath("$.sectionsTotal").value(1));
        assertThat(repository.findById(id).orElseThrow().getSectionPolicyJson()).isNotBlank();
    }

    @Test
    void requiredSectionsAreEnforcedRegardlessOfClientFlags() throws Exception {
        var settings = minimalPolicy();
        rule(settings, "overview").put("enabled", true).put("required", true);
        save(settings, 200);
        var syllabus = create();
        var id = syllabus.path("id").asText();
        var body = (ObjectNode) syllabus.path("content").deepCopy();
        body.putObject("sectionPolicy").put("required", false);
        mvc.perform(put("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/syllabi/{id}/submit-review", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SYLLABUS_INCOMPLETE"))
                .andExpect(jsonPath("$.details.missingSections[0].key").value("overview"));
        body.put("overview", "A complete course overview.");
        mvc.perform(put("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        mvc.perform(post("/api/syllabi/{id}/submit-review", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk());
    }

    @Test
    void draftProgressUsesCurrentSettingsAndOtherSchoolsAreUnaffected() throws Exception {
        var syllabus = create();
        save(minimalPolicy(), 200);
        mvc.perform(get("/api/syllabi/{id}", syllabus.path("id").asText()).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sectionsTotal").value(1));
        mvc.perform(get("/api/my-syllabi").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].sectionsTotal").value(1));
        mvc.perform(get("/api/schools/school-computing/syllabus-sections").with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0))
                .andExpect(jsonPath("$.sections[4].required").value(true));
    }

    @Test
    void keepsOriginalRequirementsForLegacySubmittedDocumentsAndUsesCurrentSettingsAfterReturn() throws Exception {
        var created = create();
        var id = created.path("id").asText();
        var entity = repository.findById(id).orElseThrow();
        entity.setStatus(kz.iqadam.esyllabus.syllabus.model.SyllabusStatus.PENDING_DIRECTOR_REVIEW);
        entity.setSectionPolicyJson(null);
        repository.saveAndFlush(entity);
        save(minimalPolicy(), 200);
        mvc.perform(get("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sectionsTotal").value(17))
                .andExpect(jsonPath("$.sectionPolicy.revision").value(0));
        mvc.perform(post("/api/syllabi/{id}/return-for-fix", id).with(user("director").roles("DIRECTOR"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\":\"Please revise\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Draft"))
                .andExpect(jsonPath("$.sectionsTotal").value(1));
    }

    @Test
    void usesServerCourseSchoolInsteadOfTheSchoolNameProvidedByTheClient() throws Exception {
        save(minimalPolicy(), 200);
        var created = mvc.perform(post("/api/syllabi").with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"courseId\":\"cs-540\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var syllabus = mapper.readTree(created);
        var body = (ObjectNode) syllabus.path("content").deepCopy();
        body.put("school", "School of Public Policy");
        mvc.perform(put("/api/syllabi/{id}", syllabus.path("id").asText()).with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sectionPolicy.schoolId").value("school-computing"))
                .andExpect(jsonPath("$.sectionsTotal").value(17));
    }

    @Test
    void hiddenContentIsRetainedAndCannotBeOverwrittenOrExported() throws Exception {
        var syllabus = create();
        var id = syllabus.path("id").asText();
        var body = (ObjectNode) syllabus.path("content").deepCopy();
        body.put("overview", "HIDDEN_ORIGINAL_CONTENT");
        body.withObject("/translations/ru").put("overview", "HIDDEN_TRANSLATED_CONTENT");
        mvc.perform(put("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER"))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        save(minimalPolicy(), 200);
        body.put("overview", "ATTEMPTED_OVERWRITE");
        body.withObject("/translations/ru").put("overview", "ATTEMPTED_TRANSLATION_OVERWRITE");
        mvc.perform(put("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.overview").value("HIDDEN_ORIGINAL_CONTENT"))
                .andExpect(jsonPath("$.content.translations.ru.overview").value("HIDDEN_TRANSLATED_CONTENT"));
        for (var language : Set.of("en", "ru", "kk")) {
            var pdf = mvc.perform(get("/api/syllabi/{id}/export-pdf", id).param("language", language)
                            .with(user("teacher").roles("TEACHER")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            try (var document = PDDocument.load(new ByteArrayInputStream(pdf))) {
                assertThat(new PDFTextStripper().getText(document)).doesNotContain("HIDDEN_", "ATTEMPTED_");
            }
            // Optional local visual QA output; regular CI runs do not create artifacts.
            var output = System.getProperty("syllabus.policy.pdf.qa.dir");
            if (output != null) {
                Files.createDirectories(Path.of(output));
                Files.write(Path.of(output, "sections-hidden-" + language + ".pdf"), pdf);
            }
        }
        var enabled = payload(settings());
        rule(enabled, "overview").put("enabled", true);
        save(enabled, 200);
        mvc.perform(get("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.overview").value("HIDDEN_ORIGINAL_CONTENT"));
    }

    @Test
    void disabledResourcesCannotBeImportedAndDoNotCreatePurchaseRequests() throws Exception {
        var syllabus = create();
        var id = syllabus.path("id").asText();
        var body = (ObjectNode) syllabus.path("content").deepCopy();
        body.withArray("resources").addObject().put("title", "Previously entered book");
        mvc.perform(put("/api/syllabi/{id}", id).with(user("teacher").roles("TEACHER"))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isOk());
        save(minimalPolicy(), 200);
        mvc.perform(post("/api/syllabi/{id}/resources/import-from-library", id).with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"books\":[{\"title\":\"New book\"}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/syllabi/{id}/submit-review", id).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/syllabi/{id}/approve", id).with(user("director").roles("DIRECTOR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Published"));
        assertThat(libraryRequests.findBySyllabusId(id)).isEmpty();
    }

    private JsonNode create() throws Exception {
        var response = mvc.perform(post("/api/syllabi").with(user("teacher").roles("TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"courseId\":\"syllabus-public-policy-2026\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(response);
    }

    private JsonNode settings() throws Exception {
        return mapper.readTree(mvc.perform(get(POLICY).with(user("teacher").roles("TEACHER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private ObjectNode payload(JsonNode settings) {
        var result = mapper.createObjectNode().put("revision", settings.path("revision").asLong());
        var rules = result.putArray("sections");
        settings.path("sections").forEach(rule -> rules.addObject().put("key", rule.path("key").asText())
                .put("enabled", rule.path("enabled").asBoolean()).put("required", rule.path("required").asBoolean()));
        return result;
    }

    private ObjectNode minimalPolicy() throws Exception {
        var result = payload(settings());
        result.withArray("sections").forEach(rule -> {
            if (!"core-info".equals(rule.path("key").asText())) ((ObjectNode) rule).put("enabled", false).put("required", false);
        });
        return result;
    }

    private ObjectNode rule(ObjectNode payload, String key) {
        for (var rule : payload.path("sections")) if (key.equals(rule.path("key").asText())) return (ObjectNode) rule;
        throw new IllegalArgumentException(key);
    }

    private void save(ObjectNode body, int status) throws Exception {
        mvc.perform(put(POLICY).with(user("director").roles("DIRECTOR"))
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().is(status));
    }
}

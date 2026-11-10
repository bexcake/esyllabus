package kz.iqadam.esyllabus.syllabus.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import kz.iqadam.esyllabus.directory.persistence.SchoolEntity;
import kz.iqadam.esyllabus.directory.persistence.SchoolRepository;
import kz.iqadam.esyllabus.directory.persistence.StaffProfileRepository;
import kz.iqadam.esyllabus.security.CurrentUser;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyResponse;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyResponse.SectionRule;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyUpdateRequest;
import kz.iqadam.esyllabus.syllabus.model.SyllabusSection;
import kz.iqadam.esyllabus.syllabus.model.SyllabusStatus;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusEntity;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusSectionPolicyEntity;
import kz.iqadam.esyllabus.syllabus.persistence.SyllabusSectionPolicyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class SyllabusSectionPolicyService {
    private final SyllabusSectionPolicyRepository policies;
    private final SchoolRepository schools;
    private final StaffProfileRepository profiles;
    private final CourseRepository courses;
    private final ObjectMapper mapper;

    public SyllabusSectionPolicyService(SyllabusSectionPolicyRepository policies, SchoolRepository schools,
            StaffProfileRepository profiles, CourseRepository courses, ObjectMapper mapper) {
        this.policies = policies;
        this.schools = schools;
        this.profiles = profiles;
        this.courses = courses;
        this.mapper = mapper;
    }

    public List<SyllabusSectionPolicyResponse> managedSchools(CurrentUser user) {
        assertDirector(user);
        return schools.findAll().stream()
                .filter(SchoolEntity::isActive)
                .filter(school -> user.email().equalsIgnoreCase(school.getDirectorUsername()))
                .sorted(java.util.Comparator.comparing(SchoolEntity::getName))
                .map(school -> forSchool(school.getId()))
                .toList();
    }

    public SyllabusSectionPolicyResponse forSchool(String schoolId) {
        return policyForSchool(requiredSchool(schoolId));
    }

    private SyllabusSectionPolicyResponse policyForSchool(SchoolEntity school) {
        var schoolId = school.getId();
        var stored = policies.findById(schoolId).orElse(null);
        return new SyllabusSectionPolicyResponse(schoolId, school.getName(), revision(stored),
                stored == null ? null : stored.getUpdatedAt(), stored == null ? defaults() : readRules(stored.getRulesJson()));
    }

    @Transactional
    public SyllabusSectionPolicyResponse update(CurrentUser user, String schoolId, SyllabusSectionPolicyUpdateRequest request) {
        assertDirector(user);
        var school = requiredSchool(schoolId);
        if (!user.email().equalsIgnoreCase(school.getDirectorUsername())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        if (request == null || request.revision() == null || request.sections() == null
                || request.sections().size() != SyllabusSection.ALL.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide revision and all 17 section rules");
        }
        var supplied = new HashMap<String, SyllabusSectionPolicyUpdateRequest.SectionRule>();
        var known = SyllabusSection.ALL.stream().map(SyllabusSection::key).toList();
        for (var rule : request.sections()) {
            if (rule == null || rule.key() == null || !known.contains(rule.key()) || rule.enabled() == null
                    || rule.required() == null || (rule.required() && !rule.enabled())
                    || supplied.putIfAbsent(rule.key(), rule) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Section rules must be unique, known, and required sections must be enabled");
            }
        }
        var identity = supplied.get("core-info");
        if (!identity.enabled() || !identity.required()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Basic course information must remain enabled and required");
        }
        var stored = policies.findById(schoolId).orElse(null);
        if (request.revision() != revision(stored)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Section settings have changed. Reload them before saving");
        }
        if (stored == null) {
            stored = new SyllabusSectionPolicyEntity();
            stored.setSchoolId(schoolId);
        }
        var rules = SyllabusSection.ALL.stream().map(section -> {
            var rule = supplied.get(section.key());
            return new SectionRule(section.key(), section.title(), rule.enabled(), rule.required(), "core-info".equals(section.key()));
        }).toList();
        stored.setRulesJson(write(rules));
        stored.setUpdatedAt(Instant.now());
        stored.setUpdatedBy(user.email());
        policies.saveAndFlush(stored);
        return new SyllabusSectionPolicyResponse(schoolId, school.getName(), revision(stored), stored.getUpdatedAt(), rules);
    }

    /** Drafts follow current school settings; submitted documents retain their server-created snapshot. */
    public SyllabusSectionPolicyResponse effectivePolicy(SyllabusEntity syllabus) {
        if (syllabus.getStatus() != SyllabusStatus.DRAFT) {
            if (syllabus.getSectionPolicyJson() != null) {
                try {
                    return mapper.readValue(syllabus.getSectionPolicyJson(), SyllabusSectionPolicyResponse.class);
                } catch (JsonProcessingException exception) {
                    throw new IllegalStateException("Unable to read stored section policy", exception);
                }
            }
            // Legacy documents were submitted with the original set of required sections.
            return new SyllabusSectionPolicyResponse(null, null, 0, null, defaults());
        }
        var schoolId = syllabus.getCourseId() == null ? null : courses.findById(syllabus.getCourseId())
                .map(course -> course.getSchoolId()).orElse(null);
        if (schoolId == null) {
            schoolId = profiles.findByUsername(syllabus.getOwnerEmail()).map(profile -> profile.getSchoolId()).orElse(null);
        }
        // Previously saved drafts must remain readable if their school is deactivated or removed.
        return schoolId == null ? new SyllabusSectionPolicyResponse(null, null, 0, null, defaults())
                : schools.findById(schoolId).map(this::policyForSchool)
                        .orElseGet(() -> new SyllabusSectionPolicyResponse(null, null, 0, null, defaults()));
    }

    public void snapshot(SyllabusEntity syllabus, SyllabusSectionPolicyResponse policy) {
        syllabus.setSectionPolicyJson(write(policy));
    }

    /** Preserve hidden values in storage, but never expose them in a document or export. */
    public JsonNode visibleContent(JsonNode content, SyllabusSectionPolicyResponse policy) {
        var result = (ObjectNode) content.deepCopy();
        for (var rule : policy.sections()) {
            if (!rule.enabled()) {
                var section = SyllabusSection.ALL.stream().filter(item -> item.key().equals(rule.key())).findFirst().orElseThrow();
                for (var field : section.fields()) {
                    result.remove(field);
                    var translations = result.path("translations");
                    if (translations.isObject()) {
                        translations.elements().forEachRemaining(translation -> {
                            if (translation.isObject()) ((ObjectNode) translation).remove(field);
                        });
                    }
                }
            }
        }
        return result;
    }

    /** An older frontend may omit hidden fields on save. Retain their previous values for future re-enabling. */
    public JsonNode preserveHiddenContent(JsonNode incoming, JsonNode previous, SyllabusSectionPolicyResponse policy) {
        if (incoming == null || !incoming.isObject()) return incoming;
        var result = (ObjectNode) incoming.deepCopy();
        for (var rule : policy.sections()) {
            if (!rule.enabled()) {
                var section = SyllabusSection.ALL.stream().filter(item -> item.key().equals(rule.key())).findFirst().orElseThrow();
                for (var field : section.fields()) {
                    if (previous.has(field)) result.set(field, previous.get(field).deepCopy());
                    else result.remove(field);
                    if (result.path("translations").isObject()) {
                        result.path("translations").elements().forEachRemaining(translation -> {
                            if (translation.isObject()) ((ObjectNode) translation).remove(field);
                        });
                    }
                    var oldTranslations = previous.path("translations");
                    oldTranslations.properties().forEach(entry -> {
                        if (entry.getValue().has(field)) {
                            result.withObject("/translations/" + entry.getKey()).set(field, entry.getValue().get(field).deepCopy());
                        }
                    });
                }
            }
        }
        return result;
    }

    public static List<SectionRule> defaults() {
        return SyllabusSection.ALL.stream().map(section -> new SectionRule(section.key(), section.title(), true, true,
                "core-info".equals(section.key()))).toList();
    }

    private SchoolEntity requiredSchool(String id) {
        return schools.findById(id).filter(SchoolEntity::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "School not found"));
    }

    private void assertDirector(CurrentUser user) {
        if (!user.hasAnyRole("DIRECTOR")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
    }

    private long revision(SyllabusSectionPolicyEntity entity) {
        return entity == null ? 0 : entity.getVersion() + 1;
    }

    private List<SectionRule> readRules(String json) {
        try {
            return mapper.readValue(json, new TypeReference<List<SectionRule>>() {});
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to read stored section settings", exception);
        }
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to write section settings", exception);
        }
    }
}

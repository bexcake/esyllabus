package kz.iqadam.esyllabus.syllabus.api;

import java.util.List;

public record SyllabusSectionPolicyUpdateRequest(Long revision, List<SectionRule> sections) {
    public record SectionRule(String key, Boolean enabled, Boolean required) {
    }
}

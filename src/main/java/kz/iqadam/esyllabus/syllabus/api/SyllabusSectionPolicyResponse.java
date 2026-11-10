package kz.iqadam.esyllabus.syllabus.api;

import java.time.Instant;
import java.util.List;

public record SyllabusSectionPolicyResponse(
        String schoolId,
        String schoolName,
        long revision,
        Instant updatedAt,
        List<SectionRule> sections
) {
    public record SectionRule(String key, String title, boolean enabled, boolean required, boolean locked) {
    }
}

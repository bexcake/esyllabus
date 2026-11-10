package kz.iqadam.esyllabus.web;

import java.util.List;
import kz.iqadam.esyllabus.security.CurrentUserService;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyResponse;
import kz.iqadam.esyllabus.syllabus.api.SyllabusSectionPolicyUpdateRequest;
import kz.iqadam.esyllabus.syllabus.service.SyllabusSectionPolicyService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class SyllabusSectionPolicyController {
    private final CurrentUserService users;
    private final SyllabusSectionPolicyService policies;

    public SyllabusSectionPolicyController(CurrentUserService users, SyllabusSectionPolicyService policies) {
        this.users = users;
        this.policies = policies;
    }

    @GetMapping("/syllabus-section-policies")
    public List<SyllabusSectionPolicyResponse> managedSchools(Authentication authentication) {
        return policies.managedSchools(users.getCurrentUser(authentication));
    }

    @GetMapping("/schools/{schoolId}/syllabus-sections")
    public SyllabusSectionPolicyResponse get(@PathVariable String schoolId) {
        return policies.forSchool(schoolId);
    }

    @PutMapping("/schools/{schoolId}/syllabus-sections")
    public SyllabusSectionPolicyResponse update(Authentication authentication, @PathVariable String schoolId,
            @RequestBody SyllabusSectionPolicyUpdateRequest request) {
        return policies.update(users.getCurrentUser(authentication), schoolId, request);
    }
}

package kz.iqadam.esyllabus.syllabus.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "syllabus_section_policies")
public class SyllabusSectionPolicyEntity {
    @Id
    @Column(length = 64, nullable = false)
    private String schoolId;

    @Version
    private Long version;

    @Column(nullable = false, columnDefinition = "text")
    private String rulesJson;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false, length = 255)
    private String updatedBy;

    public String getSchoolId() { return schoolId; }
    public void setSchoolId(String schoolId) { this.schoolId = schoolId; }
    public Long getVersion() { return version; }
    public String getRulesJson() { return rulesJson; }
    public void setRulesJson(String rulesJson) { this.rulesJson = rulesJson; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
}

package kz.iqadam.esyllabus.directory.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(
        name = "staff_assignments",
        indexes = {
                @Index(name = "idx_staff_assignments_profile", columnList = "staff_profile_id"),
                @Index(name = "idx_staff_assignments_employee", columnList = "du_employee_id"),
                @Index(name = "idx_staff_assignments_school", columnList = "school_id")
        }
)
public class StaffAssignmentEntity {

    @Id
    @Column(length = 160, nullable = false)
    private String id;

    @Column(name = "staff_profile_id", length = 64, nullable = false)
    private String staffProfileId;

    @Column(name = "du_employee_id", nullable = false)
    private Long duEmployeeId;

    @Column(nullable = false)
    private Long duOrganizationId;

    @Column
    private Long departmentTypeId;

    @Column(name = "school_id", length = 64)
    private String schoolId;

    @Column(length = 255)
    private String organizationName;

    @Column
    private Long positionId;

    @Column(length = 255)
    private String positionTitle;

    @Column
    private Long statusId;

    @Column(length = 128)
    private String statusName;

    @Column(nullable = false)
    private boolean employmentActive;

    @Lob
    @Column
    private String rawJson;

    @Column(nullable = false)
    private Instant syncedAt;

    @Column
    private Instant deletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getStaffProfileId() {
        return staffProfileId;
    }

    public void setStaffProfileId(String staffProfileId) {
        this.staffProfileId = staffProfileId;
    }

    public Long getDuEmployeeId() {
        return duEmployeeId;
    }

    public void setDuEmployeeId(Long duEmployeeId) {
        this.duEmployeeId = duEmployeeId;
    }

    public Long getDuOrganizationId() {
        return duOrganizationId;
    }

    public void setDuOrganizationId(Long duOrganizationId) {
        this.duOrganizationId = duOrganizationId;
    }

    public Long getDepartmentTypeId() {
        return departmentTypeId;
    }

    public void setDepartmentTypeId(Long departmentTypeId) {
        this.departmentTypeId = departmentTypeId;
    }

    public String getSchoolId() {
        return schoolId;
    }

    public void setSchoolId(String schoolId) {
        this.schoolId = schoolId;
    }

    public String getOrganizationName() {
        return organizationName;
    }

    public void setOrganizationName(String organizationName) {
        this.organizationName = organizationName;
    }

    public Long getPositionId() {
        return positionId;
    }

    public void setPositionId(Long positionId) {
        this.positionId = positionId;
    }

    public String getPositionTitle() {
        return positionTitle;
    }

    public void setPositionTitle(String positionTitle) {
        this.positionTitle = positionTitle;
    }

    public Long getStatusId() {
        return statusId;
    }

    public void setStatusId(Long statusId) {
        this.statusId = statusId;
    }

    public String getStatusName() {
        return statusName;
    }

    public void setStatusName(String statusName) {
        this.statusName = statusName;
    }

    public boolean isEmploymentActive() {
        return employmentActive;
    }

    public void setEmploymentActive(boolean employmentActive) {
        this.employmentActive = employmentActive;
    }

    public String getRawJson() {
        return rawJson;
    }

    public void setRawJson(String rawJson) {
        this.rawJson = rawJson;
    }

    public Instant getSyncedAt() {
        return syncedAt;
    }

    public void setSyncedAt(Instant syncedAt) {
        this.syncedAt = syncedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }

    public boolean isSchoolAssignment() {
        return Long.valueOf(2L).equals(departmentTypeId) && schoolId != null;
    }

    public boolean isActive() {
        return deletedAt == null && employmentActive;
    }

    public boolean isActiveSchoolAssignment() {
        return isActive() && isSchoolAssignment();
    }
}

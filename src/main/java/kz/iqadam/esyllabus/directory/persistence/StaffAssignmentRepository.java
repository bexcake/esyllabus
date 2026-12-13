package kz.iqadam.esyllabus.directory.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StaffAssignmentRepository extends JpaRepository<StaffAssignmentEntity, String> {

    List<StaffAssignmentEntity> findByStaffProfileIdOrderBySchoolIdAscPositionTitleAsc(String staffProfileId);

    List<StaffAssignmentEntity> findByDuEmployeeId(Long duEmployeeId);

    boolean existsByStaffProfileIdAndEmploymentActiveTrueAndDeletedAtIsNull(String staffProfileId);
}

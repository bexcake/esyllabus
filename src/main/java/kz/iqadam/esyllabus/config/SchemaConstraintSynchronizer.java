package kz.iqadam.esyllabus.config;

import java.util.Arrays;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import kz.iqadam.esyllabus.directory.model.StaffRole;
import kz.iqadam.esyllabus.syllabus.model.SyllabusStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class SchemaConstraintSynchronizer {

    private static final Logger log = LoggerFactory.getLogger(SchemaConstraintSynchronizer.class);

    @Bean
    ApplicationRunner synchronizeSyllabusStatusConstraint(DataSource dataSource) {
        return args -> {
            var jdbcTemplate = new JdbcTemplate(dataSource);
            synchronizeSyllabiStatusConstraint(jdbcTemplate);
            synchronizeStaffRoleConstraint(jdbcTemplate);
            synchronizeCourseMetadataColumns(jdbcTemplate);
        };
    }

    private void synchronizeSyllabiStatusConstraint(JdbcTemplate jdbcTemplate) {
        var allowedStatuses = Arrays.stream(SyllabusStatus.values())
                .map(Enum::name)
                .map(value -> "'" + value + "'")
                .collect(Collectors.joining(", "));

        try {
            jdbcTemplate.execute("alter table syllabi drop constraint if exists syllabi_status_check");
            jdbcTemplate.execute(
                    "alter table syllabi add constraint syllabi_status_check " +
                            "check (status in (" + allowedStatuses + "))"
            );
            log.info("Synchronized syllabi_status_check with current SyllabusStatus enum values");
        } catch (Exception exception) {
            log.warn("Unable to synchronize syllabi_status_check: {}", exception.getMessage());
        }
    }

    private void synchronizeStaffRoleConstraint(JdbcTemplate jdbcTemplate) {
        var allowedRoles = Arrays.stream(StaffRole.values())
                .map(Enum::name)
                .map(value -> "'" + value + "'")
                .collect(Collectors.joining(", "));

        try {
            jdbcTemplate.execute("alter table staff_profiles drop constraint if exists staff_profiles_role_check");
            jdbcTemplate.execute(
                    "alter table staff_profiles add constraint staff_profiles_role_check " +
                            "check (role in (" + allowedRoles + "))"
            );
            log.info("Synchronized staff_profiles_role_check with current StaffRole enum values");
        } catch (Exception exception) {
            log.warn("Unable to synchronize staff_profiles_role_check: {}", exception.getMessage());
        }
    }

    private void synchronizeCourseMetadataColumns(JdbcTemplate jdbcTemplate) {
        var columns = new String[]{
                "degree_level",
                "academic_year",
                "trimester",
                "language_of_instruction"
        };

        for (var column : columns) {
            try {
                jdbcTemplate.execute(
                        "alter table courses alter column " + column + " type varchar(255)"
                );
            } catch (Exception exception) {
                log.warn("Unable to expand courses.{}: {}", column, exception.getMessage());
            }
        }
        log.info("Synchronized course metadata column lengths");
    }
}

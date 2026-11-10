package kz.iqadam.esyllabus.integration.megapro;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "megapro.database")
public record MegaProDatabaseProperties(
        boolean enabled,
        String jdbcUrl,
        String username,
        String password,
        String query,
        Duration queryTimeout,
        int fetchSize,
        int maxRows,
        boolean syncOnStartup
) {
}

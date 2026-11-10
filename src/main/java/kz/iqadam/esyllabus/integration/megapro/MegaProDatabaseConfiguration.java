package kz.iqadam.esyllabus.integration.megapro;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration
public class MegaProDatabaseConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "megapro.database", name = "enabled", havingValue = "true")
    MegaProDatabaseCatalog jdbcMegaProDatabaseCatalog(
            MegaProDatabaseProperties databaseProperties,
            MegaProProperties megaProProperties
    ) {
        if (megaProProperties.enabled()) {
            throw new IllegalStateException("MegaPro HTTP and database integrations cannot be enabled at the same time");
        }
        if (megaProProperties.demoDataEnabled()) {
            throw new IllegalStateException("MegaPro demo data must be disabled when database integration is enabled");
        }
        if (!hasText(databaseProperties.jdbcUrl())) {
            throw new IllegalStateException("MEGAPRO_DB_URL is required when MegaPro database integration is enabled");
        }

        var dataSource = new DriverManagerDataSource();
        dataSource.setUrl(databaseProperties.jdbcUrl().trim());
        if (hasText(databaseProperties.username())) {
            dataSource.setUsername(databaseProperties.username().trim());
        }
        if (databaseProperties.password() != null) {
            dataSource.setPassword(databaseProperties.password());
        }
        return new JdbcMegaProDatabaseCatalog(dataSource, databaseProperties);
    }

    @Bean
    @ConditionalOnMissingBean(MegaProDatabaseCatalog.class)
    MegaProDatabaseCatalog disabledMegaProDatabaseCatalog() {
        return new MegaProDatabaseCatalog() {
            @Override
            public boolean enabled() {
                return false;
            }

            @Override
            public List<MegaProCatalogRecord> loadCatalog() {
                return List.of();
            }
        };
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}

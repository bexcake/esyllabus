package kz.iqadam.esyllabus.integration.megapro;

import java.util.List;

public interface MegaProDatabaseCatalog {

    boolean enabled();

    List<MegaProCatalogRecord> loadCatalog();
}

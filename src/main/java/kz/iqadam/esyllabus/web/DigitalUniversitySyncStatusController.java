package kz.iqadam.esyllabus.web;

import kz.iqadam.esyllabus.integration.digital.DigitalUniversityDirectoryCacheService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DigitalUniversitySyncStatusController {

    private final DigitalUniversityDirectoryCacheService cacheService;

    public DigitalUniversitySyncStatusController(DigitalUniversityDirectoryCacheService cacheService) {
        this.cacheService = cacheService;
    }

    @GetMapping("/api/directory/sync-status")
    public DigitalUniversityDirectoryCacheService.SyncStatus getStatus() {
        return cacheService.getSyncStatus();
    }
}

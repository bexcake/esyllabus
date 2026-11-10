package kz.iqadam.esyllabus.integration.megapro;

import kz.iqadam.esyllabus.syllabus.service.LibraryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class MegaProSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(MegaProSyncScheduler.class);

    private final LibraryService libraryService;
    private final MegaProProperties megaProProperties;
    private final MegaProDatabaseProperties databaseProperties;
    private final TaskExecutor taskExecutor;

    public MegaProSyncScheduler(
            LibraryService libraryService,
            MegaProProperties megaProProperties,
            MegaProDatabaseProperties databaseProperties,
            @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor
    ) {
        this.libraryService = libraryService;
        this.megaProProperties = megaProProperties;
        this.databaseProperties = databaseProperties;
        this.taskExecutor = taskExecutor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void synchronizeOnStartup() {
        if (databaseProperties.enabled() && databaseProperties.syncOnStartup() && megaProProperties.syncEnabled()) {
            taskExecutor.execute(() -> synchronizeSafely("startup"));
        }
    }

    @Scheduled(cron = "${megapro.sync-cron:0 0 3 * * *}")
    public void synchronizeDaily() {
        synchronizeSafely("scheduled");
    }

    private void synchronizeSafely(String trigger) {
        try {
            var report = libraryService.synchronizeAllCoursesFromMegaPro();
            log.info(
                    "megapro_sync_finished trigger={} cachedBooks={} message=\"{}\"",
                    trigger,
                    report.totalBooksCached(),
                    report.message()
            );
        } catch (RuntimeException exception) {
            log.warn("megapro_sync_failed trigger={} message=\"{}\"", trigger, exception.getMessage());
        }
    }
}

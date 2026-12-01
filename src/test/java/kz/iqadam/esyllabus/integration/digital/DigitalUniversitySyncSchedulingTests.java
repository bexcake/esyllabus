package kz.iqadam.esyllabus.integration.digital;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityCacheEntryEntity;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityCacheEntryRepository;
import kz.iqadam.esyllabus.integration.digital.persistence.DigitalUniversityProgramRepository;
import kz.iqadam.esyllabus.security.DigitalUniversityJwtClaims;
import kz.iqadam.esyllabus.security.DigitalUniversityUserProvisioningService;
import kz.iqadam.esyllabus.syllabus.persistence.CourseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DigitalUniversitySyncSchedulingTests {
    private final DigitalUniversityProperties properties = mock(DigitalUniversityProperties.class);
    private final DigitalUniversityCacheEntryRepository markers = mock(DigitalUniversityCacheEntryRepository.class);
    private final DigitalUniversityUserTokenRegistry tokens = new DigitalUniversityUserTokenRegistry();
    private final List<Runnable> queued = new ArrayList<>();
    private DigitalUniversityDirectoryCacheService service;

    @BeforeEach
    void setUp() {
        when(properties.enabled()).thenReturn(true);
        when(properties.baseUrl()).thenReturn(URI.create("https://bridge.example.test"));
        configureCredential(null);
        when(markers.findById(anyString())).thenReturn(Optional.empty());
        var transactions = mock(TransactionTemplate.class);
        doAnswer(call -> {
            Consumer<TransactionStatus> callback = call.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        service = spy(new DigitalUniversityDirectoryCacheService(
                mock(DigitalUniversityBridgeClient.class), properties, tokens, markers,
                mock(DigitalUniversityProgramRepository.class), mock(CourseRepository.class),
                mock(DigitalUniversityUserProvisioningService.class), new ObjectMapper(), queued::add, transactions));
        doNothing().when(service).refreshReferenceDataIfStale(anyString());
    }

    @Test
    void scheduledRefreshUsesDedicatedCredentialWithoutUserLogin() {
        configureCredential(" bridge-service-token ");
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).hasSize(1);
        assertThat(service.getSyncStatus().state()).isEqualTo("SYNCING");
        queued.getFirst().run();
        verify(service).refreshReferenceDataIfStale("bridge-service-token");
    }

    @Test
    void catchesUpAtNextLoginAndQueuesOnlyOneRefresh() {
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).isEmpty();
        assertThat(service.getSyncStatus().state()).isEqualTo("WAITING_FOR_TOKEN");
        rememberToken(Instant.now().plusSeconds(3600));
        service.requestRefreshWhenTokenAvailable("user-token");
        service.requestRefreshWhenTokenAvailable("user-token");
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).hasSize(1);
        queued.getFirst().run();
        verify(service).refreshReferenceDataIfStale("user-token");
    }

    @Test
    void skipsRefreshWithinWeekAndRefreshesExpiredSnapshot() {
        configureCredential("bridge-service-token");
        var marker = new DigitalUniversityCacheEntryEntity();
        marker.setPayloadJson("{\"sourceUrl\":\"https://bridge.example.test\",\"datasetVersion\":\"production-v1\"}");
        marker.setRefreshedAt(Instant.now().minus(Duration.ofDays(6)));
        marker.setExpiresAt(marker.getRefreshedAt().plus(Duration.ofDays(7)));
        when(markers.findById(anyString())).thenReturn(Optional.of(marker));
        service.refreshFromLatestUserTokenIfConfigured();
        service.requestRefreshWhenTokenAvailable("user-token");
        assertThat(queued).isEmpty();
        assertThat(service.getSyncStatus().state()).isEqualTo("READY");
        marker.setExpiresAt(Instant.now().minusSeconds(1));
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).hasSize(1);
    }

    @Test
    void doesNotUseExpiredUserToken() {
        rememberToken(Instant.now().minusSeconds(1));
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).isEmpty();
        assertThat(service.getSyncStatus().state()).isEqualTo("WAITING_FOR_TOKEN");
    }

    @Test
    void backsOffAfterBridgeFailureInsteadOfRetryingOnEveryRequest() {
        configureCredential("bridge-service-token");
        doThrow(new IllegalStateException("Bridge unavailable"))
                .when(service).refreshReferenceDataIfStale(anyString());
        service.refreshFromLatestUserTokenIfConfigured();
        queued.getFirst().run();
        service.requestRefreshWhenTokenAvailable("user-token");
        service.refreshFromLatestUserTokenIfConfigured();
        assertThat(queued).hasSize(1);
        assertThat(service.getSyncStatus().state()).isEqualTo("FAILED");
    }

    private void configureCredential(String token) {
        when(properties.cache()).thenReturn(new DigitalUniversityProperties.Cache(
                true, Duration.ofDays(7), "0 0 * * * *", Duration.ofMinutes(15), 200, 50, "production-v1", token));
    }

    private void rememberToken(Instant expiry) {
        tokens.remember("user-token", new DigitalUniversityJwtClaims(
                "new.teacher@example.test", "Teacher", 5002L, expiry, Set.of(), Map.of()));
    }
}

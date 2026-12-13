package kz.iqadam.esyllabus.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EsyllabusSessionServiceTests {
    @Test
    void activeSessionOutlivesBridgeButHasIdleAndAbsoluteLimits() {
        var start = Instant.parse("2026-12-14T09:00:00Z");
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(start);
        var service = new EsyllabusSessionService(clock);
        var claims = new DigitalUniversityJwtClaims("teacher@example.test", "Teacher", 10L,
                start.plusSeconds(3600), Set.of("TEACHER"), Map.of());
        var active = service.issue(claims, "bridge-bearer");
        var idle = service.issue(claims, "bridge-bearer");

        for (int minutes = 90; minutes < 12 * 60; minutes += 90) {
            when(clock.instant()).thenReturn(start.plus(Duration.ofMinutes(minutes)));
            var session = service.authenticate(active);
            assertThat(session.identity().userId()).isEqualTo(10L);
            assertThat(session.bridgeBearer()).isNull();
        }
        when(clock.instant()).thenReturn(start.plus(Duration.ofHours(12)));
        assertThatThrownBy(() -> service.authenticate(active)).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.authenticate(idle)).isInstanceOf(BadCredentialsException.class);
    }
}

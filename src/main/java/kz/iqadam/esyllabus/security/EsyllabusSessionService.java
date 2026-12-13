package kz.iqadam.esyllabus.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;

@Service
public class EsyllabusSessionService {
    static final String BRIDGE_CLAIMS = "esyllabus.verifiedBridgeClaims";
    static final String PREFIX = "esyl_";

    private static final Duration INACTIVITY_LIMIT = Duration.ofHours(2);
    private static final Duration SESSION_LIMIT = Duration.ofHours(12);
    private static final int RANDOM_BYTES = 32;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    public EsyllabusSessionService() {
        this(Clock.systemUTC());
    }

    EsyllabusSessionService(Clock clock) {
        this.clock = clock;
    }

    public String issue(DigitalUniversityJwtClaims verifiedClaims, String bridgeToken) {
        var bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        var token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var now = clock.instant();
        var identity = new DigitalUniversityJwtClaims(
                verifiedClaims.principal(), verifiedClaims.displayName(), verifiedClaims.userId(),
                verifiedClaims.expiresAt(), verifiedClaims.roles(), Map.of()
        );
        sessions.put(key(token), new Session(identity, bridgeToken, now.plus(SESSION_LIMIT), now.plus(INACTIVITY_LIMIT)));
        return token;
    }

    Session authenticate(String token) {
        if (token.length() != PREFIX.length() + 43) {
            throw new BadCredentialsException("Invalid eSyllabus session");
        }
        var now = clock.instant();
        var session = sessions.computeIfPresent(key(token), (ignored, current) -> current.renew(now));
        if (session == null) {
            throw new BadCredentialsException("Expired eSyllabus session");
        }
        return session;
    }

    public void revoke(String token) {
        if (token.startsWith(PREFIX) && token.length() == PREFIX.length() + 43) {
            sessions.remove(key(token));
        }
    }

    @Scheduled(fixedDelay = 60_000)
    void purgeExpiredSessions() {
        var now = clock.instant();
        sessions.replaceAll((key, session) -> session.withoutExpiredBridgeBearer(now));
        sessions.entrySet().removeIf(entry -> entry.getValue().expired(now));
    }

    private String key(String token) {
        try {
            var hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    record Session(DigitalUniversityJwtClaims identity, String bridgeBearer, Instant expiresAt, Instant idleDeadline) {
        private boolean expired(Instant now) {
            return !now.isBefore(expiresAt) || !now.isBefore(idleDeadline);
        }

        private Session renew(Instant now) {
            if (expired(now)) return null;
            var current = withoutExpiredBridgeBearer(now);
            return new Session(identity, current.bridgeBearer(), expiresAt, now.plus(INACTIVITY_LIMIT));
        }

        private Session withoutExpiredBridgeBearer(Instant now) {
            if (bridgeBearer == null || (identity.expiresAt() != null && identity.expiresAt().isAfter(now))) return this;
            return new Session(identity, null, expiresAt, idleDeadline);
        }
    }
}

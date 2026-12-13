package kz.iqadam.esyllabus.security;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth/session")
public class EsyllabusSessionController {
    private final EsyllabusSessionService sessions;

    public EsyllabusSessionController(EsyllabusSessionService sessions) {
        this.sessions = sessions;
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> create(
            Authentication authentication,
            @RequestAttribute(name = EsyllabusSessionService.BRIDGE_CLAIMS, required = false)
            DigitalUniversityJwtClaims bridgeClaims
    ) {
        if (bridgeClaims == null || !(authentication.getCredentials() instanceof String bridgeToken)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A valid Bridge token is required");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("token", sessions.issue(bridgeClaims, bridgeToken)));
    }

    @DeleteMapping
    public ResponseEntity<Void> logout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        sessions.revoke(authorization.substring(7).trim());
        return ResponseEntity.noContent().build();
    }
}

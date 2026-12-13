package kz.iqadam.esyllabus.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest(properties = {
        "digital-university.jwt.enabled=true",
        "digital-university.jwt.secret=dGVzdC1kdS1zZWNyZXQ="
})
class DigitalUniversityJwtAuthenticationTests {

    private static final String SECRET = "test-du-secret";

    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void exchangesVerifiedBridgeTokenForRevocableEsyllabusSession() throws Exception {
        var bridgeToken = token(Map.of(
                "sub", 1001,
                "email", "teacher@astanait.edu.kz",
                "roles", List.of("lecturer"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));
        var response = mockMvc.perform(post("/api/auth/session").header(HttpHeaders.AUTHORIZATION, "Bearer " + bridgeToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn().getResponse();
        var session = "Bearer " + objectMapper.readTree(response.getContentAsString()).path("token").asText();
        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("TEACHER"));
        mockMvc.perform(post("/api/auth/session").header(HttpHeaders.AUTHORIZATION, session))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/auth/session").header(HttpHeaders.AUTHORIZATION, session))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsDigitalUniversityBearerToken() throws Exception {
        var token = token(Map.of(
                "sub", 1001,
                "email", "teacher@astanait.edu.kz",
                "name", "AITU Teacher",
                "roles", List.of("lecturer"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("teacher@astanait.edu.kz"))
                .andExpect(jsonPath("$.displayName").value("AITU Teacher"))
                .andExpect(jsonPath("$.roles[0]").value("TEACHER"))
                .andExpect(jsonPath("$.userId").value(1001));
    }

    @Test
    void exposesSameProfileOnShortMeEndpoint() throws Exception {
        var token = token(Map.of(
                "sub", 1002,
                "email", "director@astanait.edu.kz",
                "name", "AITU Director",
                "roles", List.of("director"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("director@astanait.edu.kz"))
                .andExpect(jsonPath("$.roles[0]").value("DIRECTOR"))
                .andExpect(jsonPath("$.userId").value(1002));
    }

    @Test
    void acceptsSsoBearerFromUniversityFrontendWithoutCreatingAServerSession() throws Exception {
        var token = token(Map.of(
                "sub", 1005,
                "email", "sso.teacher@astanait.edu.kz",
                "roles", List.of("teacher"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/me")
                        .secure(true)
                        .header(HttpHeaders.ORIGIN, "https://syllabus.astanait.edu.kz")
                        .header(HttpHeaders.REFERER, "https://syllabus.astanait.edu.kz/")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1005))
                .andExpect(jsonPath("$.roles[0]").value("TEACHER"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    @Test
    void acceptsBridgeJwtWithTextSubjectAndServiceClaims() throws Exception {
        var token = token(Map.of("alg", "HS256", "kid", "sample-client"), Map.of(
                "sub", "9021",
                "aud", "sample-client",
                "fio", "staff@example.test",
                "role", "ROLE_TUTOR",
                "clientId", 42,
                "scope", List.of("employees:read", "disciplines:read"),
                "iss", "aitu-bridge",
                "iat", Instant.now().getEpochSecond(),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(9021));
    }

    @Test
    void missingBearerReturnsJsonRatherThanALoginRedirect() throws Exception {
        mockMvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void doesNotAuthenticateUsingTokenQueryParameters() throws Exception {
        var token = token(Map.of(
                "sub", 1005,
                "email", "sso.teacher@astanait.edu.kz",
                "roles", List.of("teacher"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/me").param("token", token).param("access_token", token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
    }

    @Test
    void expiredSsoTokenRequiresReentryThroughDigitalUniversity() throws Exception {
        var token = token(Map.of(
                "sub", 1005,
                "email", "sso.teacher@astanait.edu.kz",
                "roles", List.of("teacher"),
                "exp", Instant.now().minusSeconds(600).getEpochSecond()
        ));

        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION));
    }

    @Test
    void rejectsTokenWithoutUserIdSubject() throws Exception {
        var token = token(Map.of(
                "email", "teacher@astanait.edu.kz",
                "roles", List.of("teacher"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.message").value("Authentication failed"));
    }

    @Test
    void rejectsInvalidDigitalUniversityBearerTokenSignature() throws Exception {
        var token = token(Map.of(
                "sub", 1001,
                "email", "teacher@astanait.edu.kz",
                "roles", List.of("teacher"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token + "broken"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.message").value("Authentication failed"));
    }

    @Test
    void doesNotExposeHttpBasicAuthentication() throws Exception {
        var credentials = Base64.getEncoder()
                .encodeToString("legacy-user:legacy-password".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Basic " + credentials))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Authentication is required"))
                .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE));
    }

    @Test
    void returnsStructuredAccessDeniedForUnsupportedEmployeeRole() throws Exception {
        var token = token(Map.of(
                "sub", 1003,
                "email", "employee@astanait.edu.kz",
                "name", "AITU Employee",
                "roles", List.of("employee"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/courses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message").value("Access denied"));
    }

    @Test
    void returnsStructuredNotFoundForUnknownApiRoute() throws Exception {
        var token = token(Map.of(
                "sub", 1004,
                "email", "teacher@astanait.edu.kz",
                "name", "AITU Teacher",
                "roles", List.of("teacher"),
                "exp", Instant.now().plusSeconds(300).getEpochSecond()
        ));

        mockMvc.perform(get("/api/does-not-exist")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/does-not-exist"));
    }

    @Test
    void exposesActuatorHealthWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void sendsSecurityHeadersOnPublicAndAuthenticationErrorResponses() throws Exception {
        for (var path : List.of("/api/public/health", "/api/courses")) {
            mockMvc.perform(get(path).secure(true))
                    .andExpect(header().string("Strict-Transport-Security", "max-age=31536000"))
                    .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'self'")))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"));
        }
        mockMvc.perform(get("/api/courses").secure(true).header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Authentication failed"))
                .andExpect(header().exists("Content-Security-Policy"))
                .andExpect(header().exists("Strict-Transport-Security"));
    }

    @Test
    void doesNotSendHstsOverPlainHttp() throws Exception {
        mockMvc.perform(get("/api/public/health"))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("Strict-Transport-Security"));
    }

    @Test
    void doesNotGrantTeachingRightsWhenVerifiedTokenHasNoRole() throws Exception {
        var token = token(Map.of("sub", 9010, "email", "employee-without-role@example.test",
                "exp", Instant.now().plusSeconds(300).getEpochSecond()));
        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("EMPLOYEE"));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/syllabi")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void preservesAllVerifiedRolesWhenDirectoryIntegrationIsDisabled() throws Exception {
        var token = token(Map.of("sub", 9011, "email", "multi-role@example.test",
                "roles", List.of("librarian", "teacher"), "exp", Instant.now().plusSeconds(300).getEpochSecond()));
        mockMvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles", org.hamcrest.Matchers.containsInAnyOrder("LIBRARIAN", "TEACHER")));
    }

    private String token(Map<String, Object> claims) throws Exception {
        return token(Map.of("alg", "HS256", "typ", "JWT"), claims);
    }

    private String token(Map<String, String> header, Map<String, Object> claims) throws Exception {
        var signingInput = base64Url(objectMapper.writeValueAsBytes(header))
                + "." + base64Url(objectMapper.writeValueAsBytes(claims));
        return signingInput + "." + signature(signingInput);
    }

    @Test
    void exposesSyncStatusToAuthenticatedUserBeforeDirectoryProvisioning() throws Exception {
        mockMvc.perform(get("/api/directory/sync-status")).andExpect(status().isUnauthorized());
        var bearer = token(Map.of("sub", 9001, "email", "new.employee@astanait.edu.kz",
                "roles", List.of("EMPLOYEE"), "exp", Instant.now().plusSeconds(300).getEpochSecond()));
        mockMvc.perform(get("/api/directory/sync-status").header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DISABLED"))
                .andExpect(jsonPath("$.datasetVersion").value("production-v1"));
    }

    private String signature(String signingInput) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return base64Url(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
    }

    private String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}

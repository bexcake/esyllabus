package kz.iqadam.esyllabus.web;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTests {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void hidesInternalReasonsForAuthenticationAndServerFailures() {
        for (var status : new HttpStatus[] { HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN,
                HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE }) {
            var response = handler.handleResponseStatus(new ResponseStatusException(status,
                    "InternalAuthProvider at http://internal-service:8080/private failed with SQL error"),
                    new MockHttpServletRequest("GET", "/api/courses"));
            assertThat(response.getStatusCode()).isEqualTo(status);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().message()).doesNotContain("InternalAuthProvider", "internal-service", "SQL", "private");
            assertThat(response.getBody().details()).isEmpty();
        }
    }

    @Test
    void keepsActionableBusinessValidationMessages() {
        var response = handler.handleResponseStatus(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Basic course information must remain enabled and required"),
                new MockHttpServletRequest("PUT", "/api/schools/example/syllabus-sections"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Basic course information must remain enabled and required");
    }
}

package kz.iqadam.esyllabus.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class HttpRequestLoggingFilterTest {

    private final HttpRequestLoggingFilter filter = new HttpRequestLoggingFilter();

    @Test
    void preservesSafeClientRequestIdForCorrelation() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/courses");
        request.addHeader(HttpRequestLoggingFilter.REQUEST_ID_HEADER, "frontend-request-42");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(HttpRequestLoggingFilter.REQUEST_ID_HEADER))
                .isEqualTo("frontend-request-42");
        assertThat(HttpRequestLoggingFilter.requestId(request))
                .isEqualTo("frontend-request-42");
    }

    @Test
    void replacesUnsafeClientRequestId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/courses");
        request.addHeader(HttpRequestLoggingFilter.REQUEST_ID_HEADER, "unsafe\nrequest-id");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        var requestId = response.getHeader(HttpRequestLoggingFilter.REQUEST_ID_HEADER);
        assertThat(requestId)
                .matches("[0-9a-f-]{36}")
                .isEqualTo(HttpRequestLoggingFilter.requestId(request));
    }

    @Test
    void keepsAuthenticatedUserAvailableAfterSecurityContextCleanup() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/me");
        request.setAttribute(HttpRequestLoggingFilter.AUTHENTICATED_USER_ATTRIBUTE, "teacher@astanait.edu.kz");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(HttpRequestLoggingFilter.REQUEST_ID_HEADER)).isNotBlank();
        assertThat(request.getAttribute(HttpRequestLoggingFilter.AUTHENTICATED_USER_ATTRIBUTE))
                .isEqualTo("teacher@astanait.edu.kz");
    }
}

package kz.iqadam.esyllabus.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class HttpRequestLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-ID";
    public static final String REQUEST_ID_ATTRIBUTE = HttpRequestLoggingFilter.class.getName() + ".requestId";
    public static final String AUTHENTICATED_USER_ATTRIBUTE = HttpRequestLoggingFilter.class.getName() + ".user";

    private static final Logger log = LoggerFactory.getLogger(HttpRequestLoggingFilter.class);
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern SENSITIVE_QUERY_PARAMETER = Pattern.compile(
            "(?i)(token|password|secret|authorization|api[-_]?key)=([^&]*)"
    );

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        long startedAt = System.nanoTime();
        Exception failure = null;
        var requestId = resolveRequestId(request.getHeader(REQUEST_ID_HEADER));
        request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        try {
            filterChain.doFilter(request, response);
        } catch (Exception exception) {
            failure = exception;
            throw exception;
        } finally {
            logRequest(request, response, startedAt, failure);
        }
    }

    private void logRequest(
            HttpServletRequest request,
            HttpServletResponse response,
            long startedAt,
            Exception failure
    ) {
        var durationMs = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
        var query = redactSensitiveQuery(request.getQueryString());
        var requestTarget = query == null || query.isBlank()
                ? request.getRequestURI()
                : request.getRequestURI() + "?" + query;
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var username = sanitize(resolveUsername(request, authentication), 256);
        var remoteIp = sanitize(request.getRemoteAddr(), 128);
        var forwardedFor = sanitize(request.getHeader("X-Forwarded-For"), 512);
        var userAgent = sanitize(request.getHeader("User-Agent"), 512);
        var referer = sanitize(redactSensitiveQuery(request.getHeader("Referer")), 1024);
        var safeRequestTarget = sanitize(requestTarget, 2048);
        var requestId = requestId(request);

        if (failure == null) {
            log.info(
                    "http_request requestId={} method={} path=\"{}\" status={} durationMs={} user={} remoteIp={} forwardedFor=\"{}\" userAgent=\"{}\" referer=\"{}\"",
                    requestId,
                    request.getMethod(),
                    safeRequestTarget,
                    response.getStatus(),
                    durationMs,
                    username,
                    remoteIp,
                    forwardedFor,
                    userAgent,
                    referer
            );
            return;
        }

        log.warn(
                "http_request requestId={} method={} path=\"{}\" status={} durationMs={} user={} remoteIp={} forwardedFor=\"{}\" userAgent=\"{}\" referer=\"{}\" errorType={} errorMessage=\"{}\"",
                requestId,
                request.getMethod(),
                safeRequestTarget,
                response.getStatus(),
                durationMs,
                username,
                remoteIp,
                forwardedFor,
                userAgent,
                referer,
                failure.getClass().getSimpleName(),
                sanitize(failure.getMessage(), 1024)
        );
    }

    private String resolveUsername(HttpServletRequest request, Authentication authentication) {
        var requestUser = request.getAttribute(AUTHENTICATED_USER_ATTRIBUTE);
        if (requestUser != null && !requestUser.toString().isBlank()) {
            return requestUser.toString();
        }
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return "anonymous";
        }
        return authentication.getName();
    }

    private String sanitize(String value, int maxLength) {
        if (value == null) {
            return "-";
        }
        var sanitized = value
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .replace('"', '\'')
                .trim();
        if (sanitized.isEmpty()) {
            return "-";
        }
        return sanitized.length() <= maxLength
                ? sanitized
                : sanitized.substring(0, maxLength) + "...";
    }

    private String redactSensitiveQuery(String query) {
        if (query == null || query.isBlank()) {
            return query;
        }
        return SENSITIVE_QUERY_PARAMETER.matcher(query).replaceAll("$1=<redacted>");
    }

    private String resolveRequestId(String candidate) {
        if (candidate != null && SAFE_REQUEST_ID.matcher(candidate.trim()).matches()) {
            return candidate.trim();
        }
        return UUID.randomUUID().toString();
    }

    public static String requestId(HttpServletRequest request) {
        var value = request.getAttribute(REQUEST_ID_ATTRIBUTE);
        return value == null ? "-" : value.toString();
    }
}

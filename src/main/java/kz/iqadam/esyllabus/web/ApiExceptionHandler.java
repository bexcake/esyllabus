package kz.iqadam.esyllabus.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import kz.iqadam.esyllabus.config.HttpRequestLoggingFilter;
import kz.iqadam.esyllabus.syllabus.service.SyllabusReviewValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.AccessDeniedException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(SyllabusReviewValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleSyllabusReviewValidation(
            SyllabusReviewValidationException exception,
            HttpServletRequest request
    ) {
        var metrics = exception.metrics();
        var details = new LinkedHashMap<String, Object>();
        details.put("progress", metrics.progress());
        details.put("sectionsCompleted", metrics.sectionsCompleted());
        details.put("sectionsTotal", metrics.sectionsTotal());
        details.put("missingSections", metrics.missingSections());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(error(
                        "SYLLABUS_INCOMPLETE",
                        exception.getMessage(),
                        details,
                        request
                ));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatus(
            ResponseStatusException exception,
            HttpServletRequest request
    ) {
        var status = exception.getStatusCode();
        var message = normalized(exception.getReason());
        if (message == null) {
            message = reasonPhrase(status);
        }
        if (status.value() == 401) message = "Authentication is required";
        if (status.value() == 403) message = "Access denied";
        if (status.is5xxServerError()) {
            log.warn("api_service_failure path={} requestId={} status={}", request.getRequestURI(),
                    HttpRequestLoggingFilter.requestId(request), status.value(), exception);
            message = status.value() == 503 ? "Service is temporarily unavailable" : "Unable to process the request";
        }

        return ResponseEntity.status(status)
                .body(error(errorCode(status), message, Collections.emptyMap(), request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(
            HttpMessageNotReadableException exception,
            HttpServletRequest request
    ) {
        return ResponseEntity.badRequest().body(error(
                "INVALID_REQUEST_BODY",
                "Request body is missing or contains invalid JSON",
                Collections.emptyMap(),
                request
        ));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException exception,
            HttpServletRequest request
    ) {
        return ResponseEntity.badRequest().body(error(
                "MISSING_PARAMETER",
                "Required request parameter is missing: " + exception.getParameterName(),
                Map.of("parameter", exception.getParameterName()),
                request
        ));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException exception,
            HttpServletRequest request
    ) {
        var expectedType = exception.getRequiredType() == null
                ? "unknown"
                : exception.getRequiredType().getSimpleName();
        return ResponseEntity.badRequest().body(error(
                "INVALID_PARAMETER",
                "Invalid value for request parameter: " + exception.getName(),
                Map.of(
                        "parameter", exception.getName(),
                        "expectedType", expectedType
                ),
                request
        ));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException exception,
            HttpServletRequest request
    ) {
        log.warn(
                "api_data_integrity_violation method={} path=\"{}\" requestId={} errorType={}",
                request.getMethod(),
                request.getRequestURI(),
                HttpRequestLoggingFilter.requestId(request),
                exception.getClass().getSimpleName()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error(
                "DATA_CONFLICT",
                "The request conflicts with the current stored data",
                Collections.emptyMap(),
                request
        ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpectedException(
            Exception exception,
            HttpServletRequest request
    ) {
        if (exception instanceof ErrorResponse springError) {
            var status = springError.getStatusCode();
            var message = reasonPhrase(status);
            return ResponseEntity.status(status)
                    .body(error(errorCode(status), message, Collections.emptyMap(), request));
        }

        log.error(
                "unhandled_api_exception method={} path=\"{}\" requestId={} errorType={}",
                request.getMethod(),
                request.getRequestURI(),
                HttpRequestLoggingFilter.requestId(request),
                exception.getClass().getSimpleName(),
                exception
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error(
                "INTERNAL_ERROR",
                "An unexpected server error occurred",
                Collections.emptyMap(),
                request
        ));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(error("ACCESS_DENIED", "Access denied", Collections.emptyMap(), request));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiErrorResponse> handleConcurrentUpdate(OptimisticLockingFailureException exception, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error("CONFLICT",
                "The data has changed. Reload it before saving", Collections.emptyMap(), request));
    }

    private ApiErrorResponse error(
            String code,
            String message,
            Map<String, Object> details,
            HttpServletRequest request
    ) {
        return new ApiErrorResponse(
                code,
                message,
                details,
                java.time.Instant.now().toString(),
                request.getRequestURI(),
                HttpRequestLoggingFilter.requestId(request)
        );
    }

    private String errorCode(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "BAD_REQUEST";
            case 401 -> "AUTH_REQUIRED";
            case 403 -> "ACCESS_DENIED";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 429 -> "RATE_LIMITED";
            case 502, 503, 504 -> "UPSTREAM_UNAVAILABLE";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "REQUEST_FAILED";
        };
    }

    private String reasonPhrase(HttpStatusCode status) {
        var resolved = HttpStatus.resolve(status.value());
        return resolved == null ? "Request failed" : resolved.getReasonPhrase();
    }

    private String normalized(String value) {
        if (value == null) {
            return null;
        }
        var trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

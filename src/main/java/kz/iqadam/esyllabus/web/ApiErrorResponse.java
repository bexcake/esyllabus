package kz.iqadam.esyllabus.web;

import java.util.Map;

public record ApiErrorResponse(
        String code,
        String message,
        Map<String, Object> details,
        String timestamp,
        String path,
        String requestId
) {
}

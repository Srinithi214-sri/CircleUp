package com.example.response;

import java.time.LocalDateTime;
import java.util.Map;

public record ApiErrorResponse(boolean success, String message, Object data, Map<String, String> errors,
                               LocalDateTime timestamp) {
    public static ApiErrorResponse error(String message) {
        return new ApiErrorResponse(false, message, null, null, LocalDateTime.now());
    }

    public static ApiErrorResponse validation(Map<String, String> errors) {
        return new ApiErrorResponse(false, "Validation failed", null, errors, LocalDateTime.now());
    }
}

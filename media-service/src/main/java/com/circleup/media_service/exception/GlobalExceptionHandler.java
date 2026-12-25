package com.circleup.media_service.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import lombok.extern.slf4j.Slf4j;

// Error bodies have the same shape as expense-service: {"status", "error", "message"}.
// Messages for upstream failures are fixed, so no internal detail (hosts, keys, timeouts) leaks.
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(InvalidFileException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidFile(InvalidFileException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(NotGroupMemberException.class)
    public ResponseEntity<Map<String, Object>> handleNotGroupMember(NotGroupMemberException ex) {
        return error(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    // Thrown by Spring when the multipart limits in application.properties are exceeded,
    // and by MediaService as a second check
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(MaxUploadSizeExceededException ex) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "The image must be at most 10 MB");
    }

    @ExceptionHandler(StorageException.class)
    public ResponseEntity<Map<String, Object>> handleStorage(StorageException ex) {
        log.error("SeaweedFS failure: {}", ex.getMessage(), ex);
        return error(HttpStatus.BAD_GATEWAY, "The image could not be stored. Please try again.");
    }

    // group-service could not be asked: fail closed
    @ExceptionHandler(GroupServiceUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleGroupServiceUnavailable(GroupServiceUnavailableException ex) {
        log.warn("{}", ex.getMessage(), ex);
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Group membership could not be checked. Please try again.");
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        return new ResponseEntity<>(body, status);
    }
}

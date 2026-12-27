package com.circleup.location_service.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import lombok.extern.slf4j.Slf4j;

// Error bodies have the same shape as media-service and expense-service: {"status", "error", "message"}.
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(AuthenticationRequiredException.class)
    public ResponseEntity<Map<String, Object>> handleAuthenticationRequired(AuthenticationRequiredException ex) {
        return error(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    @ExceptionHandler(InvalidLocationRequestException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidRequest(InvalidLocationRequestException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    // @Valid request bodies: coordinates out of range, missing groupId, duration outside 1-1440
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
                .sorted()
                .reduce((first, second) -> first + "; " + second)
                .orElse("Invalid request");
        return error(HttpStatus.BAD_REQUEST, message);
    }

    // A path variable that is not a UUID, e.g. /groups/not-a-uuid
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getName() + ": invalid value");
    }

    // Malformed JSON, or a body field of the wrong type (e.g. a groupId that is not a UUID)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return error(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    @ExceptionHandler(NotGroupMemberException.class)
    public ResponseEntity<Map<String, Object>> handleNotGroupMember(NotGroupMemberException ex) {
        return error(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    // Membership could not be checked: refuse (fail closed). Fixed message: no hosts or timeouts leak.
    @ExceptionHandler(GroupServiceUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleGroupServiceUnavailable(GroupServiceUnavailableException ex) {
        log.warn("{}", ex.getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Group membership could not be checked. Please try again.");
    }

    @ExceptionHandler(SessionNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleSessionNotFound(SessionNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(ActiveSessionExistsException.class)
    public ResponseEntity<Map<String, Object>> handleActiveSessionExists(ActiveSessionExistsException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(SessionAlreadyStoppedException.class)
    public ResponseEntity<Map<String, Object>> handleAlreadyStopped(SessionAlreadyStoppedException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(SessionExpiredException.class)
    public ResponseEntity<Map<String, Object>> handleExpired(SessionExpiredException ex) {
        return error(HttpStatus.GONE, ex.getMessage());
    }

    // Valkey unreachable, timed out or refused the command. Fixed message: no hosts or keys leak.
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, Object>> handleStorage(DataAccessException ex) {
        log.error("Valkey operation failed: {}", ex.getMessage(), ex);
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Location storage is unavailable. Please try again.");
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        return new ResponseEntity<>(body, status);
    }
}

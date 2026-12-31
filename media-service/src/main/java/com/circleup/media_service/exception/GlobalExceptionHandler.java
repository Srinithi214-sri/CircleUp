package com.circleup.media_service.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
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

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidRequest(InvalidRequestException ex) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    // @Valid request bodies, e.g. a blank album name
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
                .sorted()
                .reduce((first, second) -> first + "; " + second)
                .orElse("Invalid request");
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(MediaNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleMediaNotFound(MediaNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(AlbumNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleAlbumNotFound(AlbumNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(UpiQrNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleUpiQrNotFound(UpiQrNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(UpiQrConflictException.class)
    public ResponseEntity<Map<String, Object>> handleUpiQrConflict(UpiQrConflictException ex) {
        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(OperationNotPermittedException.class)
    public ResponseEntity<Map<String, Object>> handleOperationNotPermitted(OperationNotPermittedException ex) {
        return error(HttpStatus.FORBIDDEN, ex.getMessage());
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
        return error(HttpStatus.BAD_GATEWAY, "Image storage is unavailable. Please try again.");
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

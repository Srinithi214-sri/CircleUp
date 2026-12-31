
package com.circleup.expense_service.exception;

import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    // Group missing, or the caller is not a member (group-service cannot tell us which)
    @ExceptionHandler(GroupNotAccessibleException.class)
    public ResponseEntity<Map<String, Object>> handleGroupNotAccessible(
            GroupNotAccessibleException ex) {

        return error(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    // The caller may see the group but not do this
    @ExceptionHandler(OperationNotPermittedException.class)
    public ResponseEntity<Map<String, Object>> handleOperationNotPermitted(
            OperationNotPermittedException ex) {

        return error(HttpStatus.FORBIDDEN, ex.getMessage());
    }

    // group-service could not be asked: fail closed. The message is fixed, so no internal
    // detail (hosts, timeouts, upstream bodies) reaches the client.
    @ExceptionHandler(GroupServiceUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleGroupServiceUnavailable(
            GroupServiceUnavailableException ex) {

        return error(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    // The record's group or owner changed between the permission check and the write
    @ExceptionHandler(RecordChangedException.class)
    public ResponseEntity<Map<String, Object>> handleRecordChanged(RecordChangedException ex) {

        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    // A payment status change its current status doesn't allow, or a cancelled attempt's key reused
    @ExceptionHandler(SettlementStateConflictException.class)
    public ResponseEntity<Map<String, Object>> handleSettlementStateConflict(SettlementStateConflictException ex) {

        return error(HttpStatus.CONFLICT, ex.getMessage());
    }

    // A payment retried with the same Idempotency-Key but a different payer, receiver or amount
    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ResponseEntity<Map<String, Object>> handleIdempotencyKeyReused(IdempotencyKeyReusedException ex) {

        return error(HttpStatus.valueOf(422), ex.getMessage());
    }

    // Same body shape as the existing 404 handlers below
    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
        Map<String, Object> error = new HashMap<>();
        error.put("status", status.value());
        error.put("error", status.getReasonPhrase());
        error.put("message", message);

        return new ResponseEntity<>(error, status);
    }

    // Handle expense not found
    @ExceptionHandler(ExpenseNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleExpenseNotFound(
            ExpenseNotFoundException ex) {

        Map<String, Object> error = new HashMap<>();
        error.put("status", 404);
        error.put("error", "Not Found");
        error.put("message", ex.getMessage());

        return new ResponseEntity<>(error, HttpStatus.NOT_FOUND);
    }

    // Handle settlement not found - NEW
    @ExceptionHandler(SettlementNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleSettlementNotFound(
            SettlementNotFoundException ex) {

        Map<String, Object> error = new HashMap<>();
        error.put("status", 404);
        error.put("error", "Not Found");
        error.put("message", ex.getMessage());

        return new ResponseEntity<>(error, HttpStatus.NOT_FOUND);
    }

    // Handle invalid request data
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidationErrors(
            MethodArgumentNotValidException ex) {

        Map<String, String> errors = new HashMap<>();

        ex.getBindingResult().getFieldErrors().forEach(error ->
            errors.put(error.getField(), error.getDefaultMessage())
        );

        return new ResponseEntity<>(errors, HttpStatus.BAD_REQUEST);
    }

    // Handle business logic errors
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(
            IllegalArgumentException ex) {

        Map<String, String> error = new HashMap<>();
        error.put("message", ex.getMessage());

        return new ResponseEntity<>(error, HttpStatus.BAD_REQUEST);
    }
}

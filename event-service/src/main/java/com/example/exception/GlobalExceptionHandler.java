package com.example.exception;

import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(EventNotFoundException.class)
    public ResponseEntity<ProblemDetail> eventNotFound(EventNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(GroupNotFoundException.class)
    public ResponseEntity<ProblemDetail> groupNotFound(GroupNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(UserNotGroupMemberException.class)
    public ResponseEntity<ProblemDetail> notGroupMember(UserNotGroupMemberException ex) {
        return problem(HttpStatus.FORBIDDEN, "NOT_GROUP_MEMBER", ex.getMessage());
    }

    @ExceptionHandler(RSVPNotFoundException.class)
    public ResponseEntity<ProblemDetail> rsvpNotFound(RSVPNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "RSVP_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(UnauthorizedEventOperationException.class)
    public ResponseEntity<ProblemDetail> forbidden(UnauthorizedEventOperationException ex) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> accessDenied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have permission to perform this operation");
    }

    @ExceptionHandler(EventAlreadyCancelledException.class)
    public ResponseEntity<ProblemDetail> cancelled(EventAlreadyCancelledException ex) {
        return problem(HttpStatus.CONFLICT, "EVENT_CANCELLED", ex.getMessage());
    }

    @ExceptionHandler(InvalidEventStateException.class)
    public ResponseEntity<ProblemDetail> invalidState(InvalidEventStateException ex) {
        return problem(HttpStatus.CONFLICT, "INVALID_EVENT_STATE", ex.getMessage());
    }

    @ExceptionHandler(RsvpDeadlinePassedException.class)
    public ResponseEntity<ProblemDetail> deadlinePassed(RsvpDeadlinePassedException ex) {
        return problem(HttpStatus.CONFLICT, "RSVP_DEADLINE_PASSED", ex.getMessage());
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> optimisticConflict(ObjectOptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
                "Event was modified concurrently; please retry");
    }

    @ExceptionHandler(GroupMembershipVerificationUnavailableException.class)
    public ResponseEntity<ProblemDetail> membershipUnavailable(GroupMembershipVerificationUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "GROUP_SERVICE_UNAVAILABLE", ex.getMessage());
    }

    @ExceptionHandler(InvalidEventDateException.class)
    public ResponseEntity<ProblemDetail> badRequest(InvalidEventDateException ex) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_EVENT_DATE", ex.getMessage());
    }

    @ExceptionHandler(InvalidUserIdentityException.class)
    public ResponseEntity<ProblemDetail> invalidIdentity(InvalidUserIdentityException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "INVALID_USER_IDENTITY",
                "Authenticated token does not contain a valid user identity");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> validation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(field ->
                errors.putIfAbsent(field.getField(), field.getDefaultMessage()));
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        detail.setType(URI.create("about:blank"));
        detail.setProperty("code", "VALIDATION_FAILED");
        detail.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(detail);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> constraintViolation(ConstraintViolationException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(violation ->
                errors.put(violation.getPropertyPath().toString(), violation.getMessage()));
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        detail.setType(URI.create("about:blank"));
        detail.setProperty("code", "VALIDATION_FAILED");
        detail.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(detail);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<ProblemDetail> malformedRequest(Exception ex) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request contains invalid or unreadable values");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> dataConflict(DataIntegrityViolationException ex) {
        return problem(HttpStatus.CONFLICT, "DATA_CONFLICT", "The request conflicts with existing event data");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> authentication(AuthenticationException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> methodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return problem(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "HTTP method is not supported for this endpoint");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected(Exception ex) {
        log.error("Unhandled Event Service request failure", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred");
    }

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String message) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setType(URI.create("about:blank"));
        detail.setProperty("code", code);
        return ResponseEntity.status(status).body(detail);
    }
}

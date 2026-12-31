package com.circleup.expense_service.exception;

/**
 * The caller can see the group but is not allowed to do this, e.g. a member who is neither the
 * expense's creator nor the group owner tries to edit it. Answered with 403.
 *
 * <p>Named differently from Spring Security's AccessDeniedException so the two are not confused.
 */
public class OperationNotPermittedException extends RuntimeException {

    public OperationNotPermittedException(String message) {
        super(message);
    }
}

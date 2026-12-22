package com.circleup.expense_service.exception;

/**
 * group-service could not be asked, or did not give a usable answer: a timeout, a refused
 * connection, a 5xx, an authentication failure between the services, or an unreadable body.
 * Answered with 503, so the operation fails closed instead of going ahead unchecked.
 */
public class GroupServiceUnavailableException extends RuntimeException {

    public GroupServiceUnavailableException() {
        super("Group service unavailable");
    }

    /** Keeps the underlying failure for server-side diagnosis; it is never sent to clients. */
    public GroupServiceUnavailableException(Throwable cause) {
        super("Group service unavailable", cause);
    }
}

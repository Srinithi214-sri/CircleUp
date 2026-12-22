package com.circleup.expense_service.exception;

// group-service did not answer the membership check, so we cannot tell whether the user may continue -> 503
public class GroupServiceUnavailableException extends RuntimeException {
    public GroupServiceUnavailableException(Throwable cause) {
        super("Could not check group membership, try again later", cause);
    }
}

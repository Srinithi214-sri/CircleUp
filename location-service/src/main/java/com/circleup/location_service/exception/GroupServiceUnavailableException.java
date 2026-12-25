package com.circleup.location_service.exception;

// group-service could not say whether the caller is a member: unreachable, too slow or failing.
// Maps to 503; access is refused (fail closed).
public class GroupServiceUnavailableException extends RuntimeException {

    public GroupServiceUnavailableException(Throwable cause) {
        super("Group Service unavailable: " + cause.getMessage(), cause);
    }
}

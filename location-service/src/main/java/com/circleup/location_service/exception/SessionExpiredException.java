package com.circleup.location_service.exception;

import java.util.UUID;

// Maps to 410.
public class SessionExpiredException extends RuntimeException {

    public SessionExpiredException(UUID groupId) {
        super("Location sharing in group " + groupId + " has expired");
    }
}

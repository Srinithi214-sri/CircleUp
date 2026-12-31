package com.circleup.location_service.exception;

import java.util.UUID;

// Maps to 409.
public class SessionAlreadyStoppedException extends RuntimeException {

    public SessionAlreadyStoppedException(UUID groupId) {
        super("Location sharing in group " + groupId + " was already stopped");
    }
}

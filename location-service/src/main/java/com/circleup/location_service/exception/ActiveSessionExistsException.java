package com.circleup.location_service.exception;

import java.util.UUID;

// Maps to 409.
public class ActiveSessionExistsException extends RuntimeException {

    public ActiveSessionExistsException(UUID groupId) {
        super("You are already sharing your location with group " + groupId);
    }
}

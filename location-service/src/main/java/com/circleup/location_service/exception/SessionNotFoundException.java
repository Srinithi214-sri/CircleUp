package com.circleup.location_service.exception;

import java.util.UUID;

// Maps to 404 (never started, or already expired).
public class SessionNotFoundException extends RuntimeException {

    public SessionNotFoundException(UUID groupId) {
        super("No active location sharing in group " + groupId + "; it may have expired");
    }
}

package com.example.exception;

import java.util.UUID;

public class RSVPNotFoundException extends RuntimeException {
    public RSVPNotFoundException(UUID eventId, UUID userId) {
        super("No RSVP found for user " + userId + " on event " + eventId);
    }
}

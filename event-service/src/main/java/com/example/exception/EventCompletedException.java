package com.example.exception;

import java.util.UUID;

public class EventCompletedException extends RuntimeException {
    public EventCompletedException(UUID eventId) {
        super("Event is completed and no longer accepts RSVPs: " + eventId);
    }
}

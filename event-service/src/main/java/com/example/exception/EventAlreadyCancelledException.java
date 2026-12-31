package com.example.exception;

public class EventAlreadyCancelledException extends RuntimeException {
    public EventAlreadyCancelledException() {
        super("Cancelled events do not accept RSVP submissions or updates");
    }
}

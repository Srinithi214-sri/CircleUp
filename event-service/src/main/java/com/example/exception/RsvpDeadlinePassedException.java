package com.example.exception;

public class RsvpDeadlinePassedException extends RuntimeException {
    public RsvpDeadlinePassedException() {
        super("The RSVP deadline for this event has passed");
    }

    public RsvpDeadlinePassedException(String message) {
        super(message);
    }
}

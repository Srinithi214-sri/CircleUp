package com.circleup.location_service.exception;

// Coordinates out of range, or a sharing duration outside 1-1440 minutes. Maps to 400.
public class InvalidLocationRequestException extends RuntimeException {

    public InvalidLocationRequestException(String message) {
        super(message);
    }
}

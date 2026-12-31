package com.circleup.media_service.exception;

// The upload is empty, unreadable or not an allowed image type. Maps to 400.
public class InvalidFileException extends RuntimeException {

    public InvalidFileException(String message) {
        super(message);
    }
}

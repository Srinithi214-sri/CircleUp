package com.circleup.media_service.exception;

// The request's parameters do not fit together (for example, an album from another group). Maps to 400.
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}

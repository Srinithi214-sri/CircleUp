package com.circleup.location_service.exception;

// No authenticated user for the request. Maps to 401.
public class AuthenticationRequiredException extends RuntimeException {

    public AuthenticationRequiredException(String message) {
        super(message);
    }
}

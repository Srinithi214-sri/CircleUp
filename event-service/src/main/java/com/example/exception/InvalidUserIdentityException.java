package com.example.exception;

public class InvalidUserIdentityException extends RuntimeException {
    public InvalidUserIdentityException(String message) {
        super(message);
    }
}

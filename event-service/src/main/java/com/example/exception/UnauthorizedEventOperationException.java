package com.example.exception;

public class UnauthorizedEventOperationException extends RuntimeException {
    public UnauthorizedEventOperationException(String message) {
        super(message);
    }
}
